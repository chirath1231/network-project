package com.relieflink.member5_livehub;
// OWNER: MEMBER 5 - Real-Time Event Hub & NIO Dashboard (Selector, channels)

import com.relieflink.member1_resident.Message;
import com.relieflink.shared.Protocol;
import java.io.Closeable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Member 5 - Real-time event hub built on Java NIO.
 *
 * ONE thread and ONE {@link Selector} serve every dashboard connection:
 * <ul>
 *   <li>{@link ServerSocketChannel} accepts new dashboards (OP_ACCEPT)</li>
 *   <li>each {@link SocketChannel} is non-blocking; incoming bytes are read into a
 *       {@link ByteBuffer} and split into newline-framed messages (OP_READ)</li>
 *   <li>outgoing events are queued per client and written when the channel is writable (OP_WRITE)</li>
 * </ul>
 * Other threads call {@link #publish(Message)}; that only enqueues and wakes the selector,
 * so business logic never blocks on a slow dashboard.
 *
 * Client protocol: send "type=SUBSCRIBE&topics=incidents,stock" (or topics=all). The hub
 * replies with a snapshot of current state, then SNAPSHOT_END, then live EVENTs.
 */
public class EventHub implements Runnable, Closeable {

    private static final int MAX_FRAME = 64 * 1024;
    private static final int MAX_QUEUED = 5000;

    /** Per-connection state attached to the SelectionKey. */
    private static final class Client {
        final ByteBuffer readBuf = ByteBuffer.allocate(MAX_FRAME);
        final Queue<ByteBuffer> writeQueue = new ArrayDeque<>();
        final Set<String> topics = new HashSet<>();
        String name = "?";
        boolean subscribed;

        boolean wants(String topic) {
            return subscribed && (topics.contains("all") || topics.contains(topic));
        }
    }

    private final Selector selector;
    private final ServerSocketChannel server;
    private final Queue<Message> outbox = new ConcurrentLinkedQueue<>();
    private final Supplier<List<Message>> snapshotSupplier;
    private final Consumer<String> log;
    private volatile boolean running = true;

    public EventHub(int port, Supplier<List<Message>> snapshotSupplier, Consumer<String> log) throws IOException {
        this.snapshotSupplier = snapshotSupplier;
        this.log = log;
        selector = Selector.open();
        server = ServerSocketChannel.open();
        server.bind(new InetSocketAddress(port));
        server.configureBlocking(false);
        server.register(selector, SelectionKey.OP_ACCEPT);
    }

    /** Wraps an entity as a hub event: same fields, type=EVENT, plus its topic. */
    public static Message event(String topic, Message entity) {
        Message e = Message.of(Protocol.EVENT).put("topic", topic).put("kind", entity.type());
        entity.fields().forEach((k, v) -> {
            if (!"type".equals(k)) {
                e.put(k, v);
            }
        });
        return e;
    }

    /** Thread-safe: queue an event for every subscribed dashboard. */
    public void publish(Message event) {
        outbox.add(event);
        selector.wakeup();
    }

    public void start() {
        Thread t = new Thread(this, "nio-event-hub");
        t.setDaemon(true);
        t.start();
        log.accept("[NIO] Event hub listening on TCP port " + server.socket().getLocalPort());
    }

    @Override
    public void run() {
        while (running) {
            try {
                selector.select();
                flushOutbox();
                Iterator<SelectionKey> it = selector.selectedKeys().iterator();
                while (it.hasNext()) {
                    SelectionKey key = it.next();
                    it.remove();
                    try {
                        if (!key.isValid()) {
                            continue;
                        }
                        if (key.isAcceptable()) {
                            accept();
                        }
                        if (key.isValid() && key.isReadable()) {
                            read(key);
                        }
                        if (key.isValid() && key.isWritable()) {
                            write(key);
                        }
                    } catch (IOException e) {
                        disconnect(key, e.getMessage());
                    }
                }
            } catch (IOException e) {
                log.accept("[NIO] selector error: " + e.getMessage());
            } catch (RuntimeException e) {
                if (running) {
                    log.accept("[NIO] unexpected error: " + e);
                }
            }
        }
    }

    private void accept() throws IOException {
        SocketChannel ch = server.accept();
        if (ch == null) {
            return;
        }
        ch.configureBlocking(false);
        Client c = new Client();
        c.name = String.valueOf(ch.getRemoteAddress());
        ch.register(selector, SelectionKey.OP_READ, c);
        log.accept("[NIO] dashboard connected: " + c.name + " (" + (selector.keys().size() - 1) + " connected)");
    }

    private void read(SelectionKey key) throws IOException {
        SocketChannel ch = (SocketChannel) key.channel();
        Client c = (Client) key.attachment();
        int n = ch.read(c.readBuf);
        if (n == -1) {
            disconnect(key, "closed by client");
            return;
        }
        // Message framing: extract every complete '\n'-terminated line from the buffer.
        c.readBuf.flip();
        int start = c.readBuf.position();
        for (int i = c.readBuf.position(); i < c.readBuf.limit(); i++) {
            if (c.readBuf.get(i) == '\n') {
                byte[] frame = new byte[i - start];
                c.readBuf.get(start, frame);
                handleFrame(key, c, new String(frame, StandardCharsets.UTF_8).trim());
                start = i + 1;
            }
        }
        c.readBuf.position(start);
        c.readBuf.compact(); // keep any partial line for the next read
        if (!c.readBuf.hasRemaining()) {
            disconnect(key, "frame too large");
        }
    }

    private void handleFrame(SelectionKey key, Client c, String line) {
        if (line.isEmpty()) {
            return;
        }
        try {
            Message m = Message.decode(line);
            switch (m.type()) {
                case Protocol.SUBSCRIBE -> {
                    c.topics.clear();
                    c.topics.addAll(Arrays.asList(m.get("topics", "all").split(",")));
                    c.name = m.get("client", c.name);
                    c.subscribed = true;
                    log.accept("[NIO] " + c.name + " subscribed to " + c.topics);
                    for (Message e : snapshotSupplier.get()) {
                        if (c.wants(e.get("topic"))) {
                            enqueue(key, c, e.put("snapshot", true));
                        }
                    }
                    enqueue(key, c, Message.of(Protocol.SNAPSHOT_END));
                }
                case Protocol.PING -> enqueue(key, c, Message.of("PONG"));
                default -> enqueue(key, c, Message.of(Protocol.ERROR).put("message", "Unknown hub command"));
            }
        } catch (Exception e) {
            enqueue(key, c, Message.of(Protocol.ERROR).put("message", "Bad frame: " + e.getMessage()));
        }
    }

    /** Moves events published by other threads into each interested client's write queue. */
    private void flushOutbox() {
        Message event;
        while ((event = outbox.poll()) != null) {
            String topic = event.get("topic", "");
            for (SelectionKey key : selector.keys()) {
                if (key.isValid() && key.attachment() instanceof Client c && c.wants(topic)) {
                    enqueue(key, c, event);
                }
            }
        }
    }

    private void enqueue(SelectionKey key, Client c, Message m) {
        if (c.writeQueue.size() >= MAX_QUEUED) {
            disconnect(key, "too slow, " + MAX_QUEUED + " events queued");
            return;
        }
        c.writeQueue.add(ByteBuffer.wrap((m.encode() + "\n").getBytes(StandardCharsets.UTF_8)));
        key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
    }

    private void write(SelectionKey key) throws IOException {
        SocketChannel ch = (SocketChannel) key.channel();
        Client c = (Client) key.attachment();
        while (!c.writeQueue.isEmpty()) {
            ByteBuffer buf = c.writeQueue.peek();
            ch.write(buf);
            if (buf.hasRemaining()) {
                return; // socket send buffer full; try again on next OP_WRITE
            }
            c.writeQueue.poll();
        }
        key.interestOps(SelectionKey.OP_READ);
    }

    private void disconnect(SelectionKey key, String reason) {
        Object att = key.attachment();
        key.cancel();
        try {
            key.channel().close();
        } catch (IOException ignored) {
            // already closed
        }
        if (att instanceof Client c) {
            log.accept("[NIO] dashboard disconnected: " + c.name + " (" + reason + ")");
        }
    }

    public int connectedClients() {
        return Math.max(0, selector.keys().size() - 1);
    }

    @Override
    public void close() throws IOException {
        running = false;
        selector.wakeup();
        server.close();
        selector.close();
    }
}
