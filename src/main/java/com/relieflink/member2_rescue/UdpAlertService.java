package com.relieflink.member2_rescue;
// OWNER: MEMBER 2 - Rescue Team Dispatch & Alerts (UDP)

import com.relieflink.member1_resident.Message;
import com.relieflink.shared.Protocol;
import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Member 2 - Server side of UDP alerts (DatagramSocket / DatagramPacket).
 *
 * Clients register their UDP port over TCP (the reliable source of truth). Alerts are
 * small datagrams sent best-effort. Each alert must be acknowledged with ALERT_ACK; if no
 * ACK arrives the alert is resent up to {@link #MAX_ATTEMPTS} times. If it is still lost,
 * nothing breaks: the full incident/assignment is always retrievable over TCP
 * (MY_ASSIGNMENT), which the rescue app also polls.
 *
 * Packet loss can be simulated with -Drelieflink.udp.dropRate=0.5
 */
public class UdpAlertService implements Closeable {

    public static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_MS = 1500;

    public record Subscriber(String id, String group, InetSocketAddress address) {
    }

    private static final class Pending {
        final byte[] data;
        final Subscriber target;
        int attempts;

        Pending(byte[] data, Subscriber target) {
            this.data = data;
            this.target = target;
        }
    }

    private final DatagramSocket socket;
    private final Map<String, Subscriber> subscribers = new ConcurrentHashMap<>();
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "udp-retry");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger alertSeq = new AtomicInteger();
    private final double dropRate = Double.parseDouble(System.getProperty("relieflink.udp.dropRate", "0"));
    private final Consumer<String> log;
    private volatile boolean running = true;

    public UdpAlertService(int port, Consumer<String> log) throws SocketException {
        this.socket = new DatagramSocket(port);
        this.log = log;
    }

    public void start() {
        Thread t = new Thread(this::receiveLoop, "udp-alert-receiver");
        t.setDaemon(true);
        t.start();
        log.accept("[UDP] Alert service listening on UDP port " + socket.getLocalPort()
                + (dropRate > 0 ? " (simulated drop rate " + dropRate + ")" : ""));
    }

    public void subscribe(String id, String group, InetSocketAddress address) {
        subscribers.put(id, new Subscriber(id, group, address));
        log.accept("[UDP] " + id + " (" + group + ") will receive alerts at " + address);
    }

    public List<Subscriber> subscribers() {
        return new ArrayList<>(subscribers.values());
    }

    /** Sends an alert to one subscriber (targetId) or a whole group. Returns the alertId. */
    public String sendAlert(String group, String targetId, String alertType, String text, Message details) {
        String alertId = "AL-" + alertSeq.incrementAndGet();
        Message m = Message.of(Protocol.ALERT)
                .put("alertId", alertId)
                .put("alertType", alertType)
                .put("text", text)
                .put("sentAt", System.currentTimeMillis());
        if (details != null) {
            details.fields().forEach((k, v) -> {
                if (!"type".equals(k)) {
                    m.put(k, v);
                }
            });
        }
        byte[] data = m.encode().getBytes(StandardCharsets.UTF_8);
        for (Subscriber s : subscribers.values()) {
            boolean match = targetId != null ? s.id().equals(targetId) : s.group().equals(group);
            if (match) {
                Pending p = new Pending(data, s);
                pending.put(alertId + "|" + s.id(), p);
                transmit(alertId, p);
            }
        }
        return alertId;
    }

    private void transmit(String alertId, Pending p) {
        p.attempts++;
        if (ThreadLocalRandom.current().nextDouble() < dropRate) {
            log.accept("[UDP] (simulated packet loss) dropped " + alertId + " to " + p.target.id()
                    + " attempt " + p.attempts);
        } else {
            try {
                socket.send(new DatagramPacket(p.data, p.data.length, p.target.address()));
                log.accept("[UDP] sent " + alertId + " to " + p.target.id() + " attempt " + p.attempts);
            } catch (IOException e) {
                log.accept("[UDP] send failed to " + p.target.id() + ": " + e.getMessage());
            }
        }
        String key = alertId + "|" + p.target.id();
        scheduler.schedule(() -> {
            if (!pending.containsKey(key)) {
                return; // acknowledged
            }
            if (p.attempts < MAX_ATTEMPTS) {
                transmit(alertId, p);
            } else {
                pending.remove(key);
                log.accept("[UDP] no ACK for " + alertId + " from " + p.target.id() + " after " + MAX_ATTEMPTS
                        + " attempts - client will recover the data over TCP");
            }
        }, RETRY_MS, TimeUnit.MILLISECONDS);
    }

    private void receiveLoop() {
        byte[] buf = new byte[2048];
        while (running) {
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            try {
                socket.receive(packet);
                String line = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                Message m = Message.decode(line);
                if (Protocol.ALERT_ACK.equals(m.type())) {
                    String key = m.get("alertId") + "|" + m.get("clientId");
                    if (pending.remove(key) != null) {
                        log.accept("[UDP] ACK " + m.get("alertId") + " from " + m.get("clientId"));
                    }
                }
            } catch (IOException e) {
                if (running) {
                    log.accept("[UDP] receive error: " + e.getMessage());
                }
            } catch (Exception e) {
                log.accept("[UDP] ignored malformed datagram: " + e.getMessage());
            }
        }
    }

    @Override
    public void close() {
        running = false;
        scheduler.shutdownNow();
        socket.close();
    }
}
