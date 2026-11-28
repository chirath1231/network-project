package com.relieflink.shared;
// OWNER: SHARED - integration layer (all members; Member 5 leads integration)

import com.relieflink.member1_resident.IntakeService;
import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.NetUtil;
import com.relieflink.member1_resident.ResidentHandler;
import com.relieflink.member1_resident.TcpRequestServer;
import com.relieflink.member2_rescue.DispatchService;
import com.relieflink.member2_rescue.RescueHandler;
import com.relieflink.member2_rescue.UdpAlertService;
import com.relieflink.member3_coordinator.AuthService;
import com.relieflink.member3_coordinator.CoordinationService;
import com.relieflink.member3_coordinator.CoordinatorHandler;
import com.relieflink.member3_coordinator.SecureCoordinatorServer;
import com.relieflink.member4_inventory.EventLog;
import com.relieflink.member4_inventory.FulfillmentService;
import com.relieflink.member4_inventory.InventoryHandler;
import com.relieflink.member4_inventory.InventoryService;
import com.relieflink.member5_livehub.EventHub;
import java.io.Closeable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * SHARED (integration) - the central ReliefLink server. Wires every member's module
 * together and starts four endpoints that share one ReliefState:
 * <pre>
 *   TCP 5000  plain request/response   (Member 1, used by resident / team / center apps)
 *   UDP 5002  urgent alerts + ACKs      (Member 2)
 *   TLS 5443  coordinator endpoint      (Member 3)
 *   TCP 5001  NIO live event hub        (Member 5)
 * </pre>
 * Inventory reservations run on their own ExecutorService (Member 4).
 */
public class ReliefServer implements Closeable {

    private final List<Closeable> closeables = new ArrayList<>();
    private EventLog eventLog;
    private ReliefState state;

    public static void main(String[] args) throws Exception {
        ReliefServer server = new ReliefServer();
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(server::close));
        Thread.currentThread().join(); // run until Ctrl+C
    }

    public void start() throws Exception {
        eventLog = new EventLog(Path.of("logs", "relieflink-server.log"));
        closeables.add(eventLog);
        final EventLog log = eventLog;

        // Notifier wiring: business logic -> NIO hub (reliable state) + UDP (best-effort alerts)
        final EventHub[] hubRef = new EventHub[1];
        final UdpAlertService[] udpRef = new UdpAlertService[1];
        Notifier notifier = new Notifier() {
            @Override
            public void entityChanged(String topic, Message entity) {
                if (hubRef[0] != null) {
                    hubRef[0].publish(EventHub.event(topic, entity));
                }
            }

            @Override
            public void alert(String group, String targetId, String alertType, String text, Message details) {
                String alertId = udpRef[0] == null ? "AL-?" : udpRef[0].sendAlert(group, targetId, alertType, text, details);
                log.log("[ALERT] " + alertType + " -> " + (targetId != null ? targetId : group) + ": " + text);
                if (hubRef[0] != null) {
                    hubRef[0].publish(EventHub.event(Protocol.TOPIC_ALERTS, Message.of("ALERT")
                            .put("id", alertId + ":" + (targetId != null ? targetId : group))
                            .put("alertType", alertType).put("target", targetId != null ? targetId : group)
                            .put("text", text).put("time", System.currentTimeMillis())));
                }
            }
        };

        // Shared state + one service per member
        InventoryService inventory = new InventoryService(notifier);              // Member 4
        state = new ReliefState(inventory, notifier);                            // shared
        state.seedDemoData();
        IntakeService intake = new IntakeService(state);                         // Member 1
        DispatchService dispatch = new DispatchService(state);                   // Member 2
        CoordinationService coordination = new CoordinationService(state);       // Member 3
        FulfillmentService fulfillment = new FulfillmentService(state, 4);       // Member 4
        closeables.add(fulfillment::shutdown);

        UdpAlertService udp = new UdpAlertService(Protocol.UDP_PORT, log::log);
        udpRef[0] = udp;
        udp.start();
        closeables.add(udp);

        EventHub hub = new EventHub(Protocol.HUB_PORT, this::snapshotEvents, log::log);
        hubRef[0] = hub;
        hub.start();
        closeables.add(hub);

        AtomicInteger n = new AtomicInteger();
        ExecutorService clientPool = Executors.newFixedThreadPool(64, r -> {
            Thread t = new Thread(r, "client-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        closeables.add(clientPool::shutdownNow);

        // Each member's handler owns its message types; the processor just routes.
        RequestProcessor processor = new RequestProcessor(log::log,
                new ResidentHandler(intake, log::log),                                  // Member 1
                new RescueHandler(dispatch, udp, log::log),                             // Member 2
                new CoordinatorHandler(coordination, new AuthService(), log::log),      // Member 3
                new InventoryHandler(state, fulfillment, log::log));                    // Member 4

        TcpRequestServer tcp = new TcpRequestServer(Protocol.TCP_PORT, clientPool, processor, log::log);
        tcp.start();
        closeables.add(tcp);

        try {
            SecureCoordinatorServer tls = new SecureCoordinatorServer(Protocol.TLS_PORT, clientPool, processor, log::log);
            tls.start();
            closeables.add(tls);
        } catch (Exception e) {
            log.log("[TLS] Could not start secure endpoint: " + e.getMessage());
        }

        log.log("==============================================================");
        log.log(" ReliefLink server is running (educational simulation)");
        log.log(" Clients on THIS machine:  host = localhost");
        for (String a : NetUtil.lanAddresses()) {
            log.log(" Clients on the LAN:       host = " + a);
        }
        log.log(" Coordinator demo login: coordinator / relief123");
        log.log("==============================================================");
    }

    /** Current state as hub events, sent to each dashboard when it subscribes. */
    private List<Message> snapshotEvents() {
        List<Message> events = new ArrayList<>();
        state.allIncidents().forEach(m -> events.add(EventHub.event(Protocol.TOPIC_INCIDENTS, m)));
        state.allTeams().forEach(m -> events.add(EventHub.event(Protocol.TOPIC_TEAMS, m)));
        state.allSupplies().forEach(m -> events.add(EventHub.event(Protocol.TOPIC_SUPPLIES, m)));
        state.inventory.snapshot().forEach(m -> events.add(EventHub.event(Protocol.TOPIC_STOCK, m)));
        return events;
    }

    public ReliefState state() {
        return state;
    }

    @Override
    public void close() {
        for (int i = closeables.size() - 1; i >= 0; i--) {
            try {
                closeables.get(i).close();
            } catch (Exception ignored) {
                // best effort shutdown
            }
        }
        closeables.clear();
    }
}
