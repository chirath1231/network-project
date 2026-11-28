package com.relieflink.member5_livehub;
// OWNER: MEMBER 5 - Real-Time Event Hub & NIO Dashboard (Selector, channels)

import com.relieflink.member1_resident.Message;
import com.relieflink.shared.Protocol;
import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Member 5 - NIO client for the live event hub, used by every dashboard.
 *
 * Uses a non-blocking {@link SocketChannel} with its own {@link Selector}. Incoming bytes
 * are framed by '\n'. If the connection drops (server restart, Wi-Fi blip) it reconnects
 * automatically every 2 seconds and re-subscribes, receiving a fresh snapshot.
 */
public class LiveFeedClient implements Closeable {

    private final String host;
    private final int port;
    private final String clientName;
    private final String topics;
    private final Consumer<Message> onMessage;
    private final Consumer<Boolean> onConnection;
    private volatile boolean running = true;
    private volatile Selector selector;

    public LiveFeedClient(String host, int port, String clientName, String topics,
                          Consumer<Message> onMessage, Consumer<Boolean> onConnection) {
        this.host = host;
        this.port = port;
        this.clientName = clientName;
        this.topics = topics;
        this.onMessage = onMessage;
        this.onConnection = onConnection;
    }

    public LiveFeedClient start() {
        Thread t = new Thread(this::loop, "live-feed-" + clientName);
        t.setDaemon(true);
        t.start();
        return this;
    }

    private void loop() {
        while (running) {
            try {
                session();
            } catch (IOException e) {
                // fall through to reconnect
            }
            onConnection.accept(false);
            if (!running) {
                return;
            }
            try {
                Thread.sleep(2000); // reconnect back-off
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** One connection lifetime: connect, subscribe, read events until the channel closes. */
    private void session() throws IOException {
        try (Selector sel = Selector.open(); SocketChannel ch = SocketChannel.open()) {
            selector = sel;
            ch.configureBlocking(false);
            ch.connect(new InetSocketAddress(InetAddress.getByName(host), port));
            ch.register(sel, SelectionKey.OP_CONNECT);
            ByteBuffer readBuf = ByteBuffer.allocate(256 * 1024);
            while (running) {
                sel.select(5000);
                for (SelectionKey key : sel.selectedKeys()) {
                    if (key.isConnectable()) {
                        ch.finishConnect();
                        String sub = Message.of(Protocol.SUBSCRIBE).put("topics", topics)
                                .put("client", clientName).encode() + "\n";
                        ByteBuffer out = ByteBuffer.wrap(sub.getBytes(StandardCharsets.UTF_8));
                        while (out.hasRemaining()) {
                            ch.write(out);
                        }
                        key.interestOps(SelectionKey.OP_READ);
                        onConnection.accept(true);
                    } else if (key.isReadable()) {
                        if (ch.read(readBuf) == -1) {
                            return;
                        }
                        drainFrames(readBuf);
                    }
                }
                sel.selectedKeys().clear();
            }
        }
    }

    private void drainFrames(ByteBuffer buf) throws IOException {
        buf.flip();
        int start = buf.position();
        for (int i = start; i < buf.limit(); i++) {
            if (buf.get(i) == '\n') {
                byte[] frame = new byte[i - start];
                buf.get(start, frame);
                start = i + 1;
                try {
                    onMessage.accept(Message.decode(new String(frame, StandardCharsets.UTF_8)));
                } catch (Exception ignored) {
                    // skip a malformed frame
                }
            }
        }
        buf.position(start);
        buf.compact();
        if (!buf.hasRemaining()) {
            throw new IOException("frame too large");
        }
    }

    @Override
    public void close() {
        running = false;
        Selector s = selector;
        if (s != null) {
            s.wakeup();
        }
    }
}
