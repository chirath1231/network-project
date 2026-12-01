package com.relieflink.member2_rescue;
// OWNER: MEMBER 2 - Rescue Team Dispatch & Alerts (UDP)

import com.relieflink.member1_resident.Message;
import com.relieflink.shared.Protocol;
import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Member 2 - Client side of UDP alerts. Binds a DatagramSocket on a free port,
 * receives ALERT datagrams, replies with ALERT_ACK and ignores duplicates caused by
 * server retries. Used by the rescue team, coordinator and relief center apps.
 *
 * Incoming loss can be simulated with -Drelieflink.udp.clientDropRate=0.5
 */
public class UdpAlertReceiver implements Closeable {

    private final DatagramSocket socket;
    private final String clientId;
    private final Consumer<Message> onAlert;
    private final double dropRate = Double.parseDouble(System.getProperty("relieflink.udp.clientDropRate", "0"));
    private final Set<String> seen = Collections.newSetFromMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > 500;
        }
    });
    private volatile boolean running = true;

    public UdpAlertReceiver(String clientId, Consumer<Message> onAlert) throws SocketException {
        this.socket = new DatagramSocket(0); // any free port, all interfaces
        this.clientId = clientId;
        this.onAlert = onAlert;
        Thread t = new Thread(this::loop, "udp-alerts-" + clientId);
        t.setDaemon(true);
        t.start();
    }

    public int port() {
        return socket.getLocalPort();
    }

    private void loop() {
        byte[] buf = new byte[2048];
        while (running) {
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            try {
                socket.receive(packet);
                if (ThreadLocalRandom.current().nextDouble() < dropRate) {
                    continue; // simulated loss: no ACK, server will retry
                }
                String line = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                Message m = Message.decode(line);
                if (!Protocol.ALERT.equals(m.type())) {
                    continue;
                }
                String alertId = m.get("alertId", "");
                byte[] ack = Message.of(Protocol.ALERT_ACK).put("alertId", alertId).put("clientId", clientId)
                        .encode().getBytes(StandardCharsets.UTF_8);
                socket.send(new DatagramPacket(ack, ack.length, packet.getSocketAddress()));
                boolean firstTime;
                synchronized (seen) {
                    firstTime = seen.add(alertId);
                }
                if (firstTime) {
                    onAlert.accept(m);
                }
            } catch (IOException e) {
                if (!running) {
                    return;
                }
            } catch (Exception ignored) {
                // malformed datagram - UDP gives no guarantees, just skip it
            }
        }
    }

    @Override
    public void close() {
        running = false;
        socket.close();
    }
}
