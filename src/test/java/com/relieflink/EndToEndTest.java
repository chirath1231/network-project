package com.relieflink;

import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.RequestClient;
import com.relieflink.member2_rescue.UdpAlertReceiver;
import com.relieflink.member3_coordinator.TlsConfig;
import com.relieflink.member5_livehub.LiveFeedClient;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.ReliefServer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * Headless end-to-end test of the whole story from the guide, against a real server on
 * test ports (6000-6443) so it does not clash with a running demo server.
 * Run with: test.bat  (or ./test.sh). Exit code 0 = all checks passed.
 */
public class EndToEndTest {

    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        System.setProperty("relieflink.tcpPort", "6000");
        System.setProperty("relieflink.hubPort", "6001");
        System.setProperty("relieflink.udpPort", "6002");
        System.setProperty("relieflink.tlsPort", "6443");

        ReliefServer server = new ReliefServer();
        server.start();
        try {
            run();
        } finally {
            server.close();
        }
        System.out.println();
        System.out.println("==== " + passed + " passed, " + failed + " failed ====");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void run() throws Exception {
        String host = "localhost";

        // ---- Member 5: two live dashboards connected before anything happens ----
        List<Message> board1 = new CopyOnWriteArrayList<>();
        List<Message> board2 = new CopyOnWriteArrayList<>();
        CountDownLatch boardsUp = new CountDownLatch(2);
        LiveFeedClient feed1 = new LiveFeedClient(host, Protocol.HUB_PORT, "board1", "all", board1::add,
                up -> { if (up) boardsUp.countDown(); }).start();
        LiveFeedClient feed2 = new LiveFeedClient(host, Protocol.HUB_PORT, "board2", "incidents", board2::add,
                up -> { if (up) boardsUp.countDown(); }).start();
        check("two NIO dashboards connect", boardsUp.await(5, TimeUnit.SECONDS));
        check("dashboard receives snapshot", waitFor(board1, m -> Protocol.SNAPSHOT_END.equals(m.type())));

        RequestClient resident = RequestClient.tcp(host, Protocol.TCP_PORT);
        RequestClient teamA = RequestClient.tcp(host, Protocol.TCP_PORT);
        RequestClient teamB = RequestClient.tcp(host, Protocol.TCP_PORT);
        RequestClient center = RequestClient.tcp(host, Protocol.TCP_PORT);

        // ---- Member 2: teams register their UDP port over TCP ----
        BlockingQueue<Message> alertsA = new LinkedBlockingQueue<>();
        BlockingQueue<Message> alertsB = new LinkedBlockingQueue<>();
        UdpAlertReceiver udpA = new UdpAlertReceiver("TEAM-A", alertsA::add);
        UdpAlertReceiver udpB = new UdpAlertReceiver("TEAM-B", alertsB::add);
        teamA.send(Message.of(Protocol.TEAM_REGISTER).put("teamId", "TEAM-A").put("udpPort", udpA.port()));
        teamB.send(Message.of(Protocol.TEAM_REGISTER).put("teamId", "TEAM-B").put("udpPort", udpB.port()));

        // ---- Member 1: resident reports a flood over TCP ----
        Message ack = resident.send(Message.of(Protocol.INCIDENT_CREATE).put("residentId", "RES-001")
                .put("incidentType", "FLOOD").put("location", "Galle").put("severity", "CRITICAL")
                .put("people", 4).put("description", "4 people trapped, urgent"));
        check("incident ACK has id INC-001", "INC-001".equals(ack.get("id")));
        check("ACK message says received", "INC-001 received".equals(ack.get("message")));
        expectError("invalid severity rejected", () -> resident.send(Message.of(Protocol.INCIDENT_CREATE)
                .put("residentId", "RES-001").put("incidentType", "FLOOD").put("location", "Galle")
                .put("severity", "APOCALYPTIC")));
        expectError("missing location rejected", () -> resident.send(Message.of(Protocol.INCIDENT_CREATE)
                .put("residentId", "RES-001").put("incidentType", "FLOOD").put("severity", "LOW")));

        // ---- Member 2: urgent alert over UDP ----
        Message alert = alertsA.poll(5, TimeUnit.SECONDS);
        check("TEAM-A gets UDP urgent alert", alert != null && "URGENT_INCIDENT".equals(alert.get("alertType")));
        check("TEAM-B gets UDP urgent alert", alertsB.poll(5, TimeUnit.SECONDS) != null);
        check("NIO board2 sees INC-001", waitFor(board2, m -> "INC-001".equals(m.get("id"))));

        // ---- Member 3: TLS + authorization ----
        expectError("ASSIGN_TEAM over plain TCP is FORBIDDEN", () -> resident.send(Message.of(Protocol.ASSIGN_TEAM)
                .put("incidentId", "INC-001").put("teamId", "TEAM-A")));
        expectError("LOGIN over plain TCP refused", () -> resident.send(Message.of(Protocol.LOGIN)
                .put("username", "coordinator").put("password", "relief123")));

        RequestClient viewer = tls(host);
        viewer.send(Message.of(Protocol.LOGIN).put("username", "viewer").put("password", "view123"));
        expectError("viewer role cannot assign over TLS", () -> viewer.send(Message.of(Protocol.ASSIGN_TEAM)
                .put("incidentId", "INC-001").put("teamId", "TEAM-A")));
        viewer.close();

        RequestClient bad = tls(host);
        expectError("wrong password rejected", () -> bad.send(Message.of(Protocol.LOGIN)
                .put("username", "coordinator").put("password", "nope")));
        bad.close();

        RequestClient coord = tls(host);
        Message login = coord.send(Message.of(Protocol.LOGIN).put("username", "coordinator").put("password", "relief123"));
        check("coordinator TLS login", "COORDINATOR".equals(login.get("role")));
        String proto = ((SSLSocket) coord.socket()).getSession().getProtocol();
        check("TLS protocol negotiated (" + proto + ")", proto.startsWith("TLSv1."));
        coord.send(Message.of(Protocol.INCIDENT_PRIORITY).put("incidentId", "INC-001").put("priority", "CRITICAL"));
        coord.send(Message.of(Protocol.ASSIGN_TEAM).put("incidentId", "INC-001").put("teamId", "TEAM-A"));

        Message offer = pollType(alertsA, Protocol.ASSIGNMENT_OFFER);
        check("TEAM-A gets UDP assignment offer", offer != null && "INC-001".equals(offer.get("incidentId")));
        expectError("duplicate assignment to same team rejected", () -> coord.send(Message.of(Protocol.ASSIGN_TEAM)
                .put("incidentId", "INC-001").put("teamId", "TEAM-A")));

        // ---- Member 2: TCP is the source of truth for the assignment ----
        Message mine = teamA.send(Message.of(Protocol.MY_ASSIGNMENT).put("teamId", "TEAM-A"));
        check("MY_ASSIGNMENT over TCP returns offer", mine.has("offer"));
        expectError("TEAM-B cannot accept TEAM-A's offer", () -> teamB.send(Message.of(Protocol.ASSIGNMENT_ACCEPT)
                .put("teamId", "TEAM-B").put("incidentId", "INC-001")));
        teamA.send(Message.of(Protocol.ASSIGNMENT_ACCEPT).put("teamId", "TEAM-A").put("incidentId", "INC-001"));
        expectError("duplicate accept rejected", () -> teamA.send(Message.of(Protocol.ASSIGNMENT_ACCEPT)
                .put("teamId", "TEAM-A").put("incidentId", "INC-001")));
        resident.send(Message.of(Protocol.INCIDENT_CREATE).put("residentId", "RES-003").put("incidentType", "STORM")
                .put("location", "Matara").put("severity", "MEDIUM").put("people", 2).put("description", "roof damage"));
        expectError("BUSY team cannot take another incident", () -> coord.send(Message.of(Protocol.ASSIGN_TEAM)
                .put("incidentId", "INC-002").put("teamId", "TEAM-A")));
        expectError("cannot close unresolved incident", () -> coord.send(Message.of(Protocol.INCIDENT_CLOSE)
                .put("incidentId", "INC-001")));
        for (String st : new String[]{"EN_ROUTE", "IN_PROGRESS"}) {
            teamA.send(Message.of(Protocol.INCIDENT_STATUS).put("teamId", "TEAM-A").put("incidentId", "INC-001").put("status", st));
        }
        expectError("status cannot go backwards", () -> teamA.send(Message.of(Protocol.INCIDENT_STATUS)
                .put("teamId", "TEAM-A").put("incidentId", "INC-001").put("status", "EN_ROUTE")));
        teamA.send(Message.of(Protocol.INCIDENT_STATUS).put("teamId", "TEAM-A").put("incidentId", "INC-001").put("status", "RESOLVED"));
        coord.send(Message.of(Protocol.INCIDENT_CLOSE).put("incidentId", "INC-001"));
        check("both boards saw EN_ROUTE live",
                waitFor(board1, m -> "INC-001".equals(m.get("id")) && "EN_ROUTE".equals(m.get("status")))
                && waitFor(board2, m -> "INC-001".equals(m.get("id")) && "EN_ROUTE".equals(m.get("status"))));
        check("boards saw CLOSED live",
                waitFor(board1, m -> "INC-001".equals(m.get("id")) && "CLOSED".equals(m.get("status"))));
        check("board2 (incidents only) got no stock events",
                board2.stream().noneMatch(m -> Protocol.TOPIC_STOCK.equals(m.get("topic"))));
        Message teamState = teamA.send(Message.of(Protocol.MY_ASSIGNMENT).put("teamId", "TEAM-A"));
        check("TEAM-A AVAILABLE again after resolve", "AVAILABLE".equals(teamState.get("availability")));

        // ---- Member 4: competing supply requests (water: 15 in stock, threshold 8) ----
        BlockingQueue<Message> centerAlerts = new LinkedBlockingQueue<>();
        UdpAlertReceiver udpCenter = new UdpAlertReceiver("RC-GALLE", centerAlerts::add);
        center.send(Message.of(Protocol.ALERT_REGISTER).put("clientId", "RC-GALLE").put("group", "CENTERS")
                .put("udpPort", udpCenter.port()));
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            ids.add(resident.send(Message.of(Protocol.SUPPLY_REQUEST).put("residentId", "RES-00" + (i + 1))
                    .put("item", "WATER").put("quantity", 10).put("location", "Galle")).get("id"));
        }
        expectError("reserving an unapproved request is rejected", () -> center.send(Message.of(Protocol.STOCK_RESERVE)
                .put("requestId", ids.get(0))));
        expectError("quantity 0 rejected", () -> resident.send(Message.of(Protocol.SUPPLY_REQUEST).put("residentId", "RES-001")
                .put("item", "WATER").put("quantity", 0).put("location", "Galle")));
        for (String id : ids) {
            coord.send(Message.of(Protocol.SUPPLY_APPROVE).put("requestId", id));
        }
        // Two clients fire at the same moment.
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (String id : ids) {
            results.add(pool.submit(() -> {
                try (RequestClient c = RequestClient.tcp(host, Protocol.TCP_PORT)) {
                    c.connect();
                    go.await();
                    c.send(Message.of(Protocol.STOCK_RESERVE).put("requestId", id));
                    return true;
                } catch (ReliefException e) {
                    return false;
                }
            }));
        }
        go.countDown();
        int ok = 0;
        for (Future<Boolean> f : results) {
            ok += f.get(10, TimeUnit.SECONDS) ? 1 : 0;
        }
        pool.shutdown();
        check("exactly one of two competing 10-water requests succeeds (got " + ok + ")", ok == 1);
        Message water = stock(center, "WATER");
        check("water available = 5, reserved = 10 (never negative)",
                "5".equals(water.get("available")) && "10".equals(water.get("reserved")));
        Message low = pollType(centerAlerts, Protocol.STOCK_LOW);
        check("low-stock UDP alert to relief center", low != null && "WATER".equals(low.get("item")));
        check("NIO board saw stock change to 5",
                waitFor(board1, m -> Protocol.TOPIC_STOCK.equals(m.get("topic")) && "5".equals(m.get("available"))));

        // Batch: 6 approved MEDICINE x 4 vs 10 in stock -> exactly 2 succeed.
        List<String> med = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String id = resident.send(Message.of(Protocol.SUPPLY_REQUEST).put("residentId", "RES-001")
                    .put("item", "MEDICINE").put("quantity", 4).put("location", "Galle")).get("id");
            coord.send(Message.of(Protocol.SUPPLY_APPROVE).put("requestId", id));
            med.add(id);
        }
        Message batch = center.send(Message.of(Protocol.STOCK_RESERVE_BATCH).put("requestIds", String.join(",", med)));
        long okBatch = batch.getList("results").stream().filter(r -> "true".equals(r.get("ok"))).count();
        check("batch of 6 x 4 medicine from 10: exactly 2 succeed (got " + okBatch + ")", okBatch == 2);
        check("medicine available = 2", "2".equals(stock(center, "MEDICINE").get("available")));

        // Reserved -> dispatched -> delivered
        String winner = null;
        for (Message s : center.send(Message.of(Protocol.SUPPLY_LIST)).getList("supplies")) {
            if ("RESERVED".equals(s.get("status")) && "WATER".equals(s.get("item"))) {
                winner = s.get("id");
            }
        }
        String w = winner;
        center.send(Message.of(Protocol.SUPPLY_STATUS).put("requestId", w).put("status", "DISPATCHED"));
        expectError("cannot dispatch twice", () -> center.send(Message.of(Protocol.SUPPLY_STATUS)
                .put("requestId", w).put("status", "DISPATCHED")));
        center.send(Message.of(Protocol.SUPPLY_STATUS).put("requestId", w).put("status", "DELIVERED"));
        check("water reserved back to 0 after dispatch", "0".equals(stock(center, "WATER").get("reserved")));

        // Resident tracking
        Message my = resident.send(Message.of(Protocol.MY_REQUESTS).put("residentId", "RES-001"));
        check("resident tracks own incident and supplies",
                my.getList("incidents").size() == 1 && my.getList("supplies").size() >= 7);

        // ---- Member 5: reconnect behaviour - a client drop does not affect others ----
        feed2.close();
        resident.send(Message.of(Protocol.INCIDENT_CREATE).put("residentId", "RES-002").put("incidentType", "LANDSLIDE")
                .put("location", "Kandy").put("severity", "LOW").put("people", 1).put("description", "road blocked"));
        check("board1 still live after board2 disconnects", waitFor(board1, m -> "INC-003".equals(m.get("id"))));
        check("LOW severity incident does not raise UDP alert", alertsA.poll(1, TimeUnit.SECONDS) == null);

        feed1.close();
        udpA.close();
        udpB.close();
        udpCenter.close();
        resident.close();
        teamA.close();
        teamB.close();
        center.close();
        coord.close();
    }

    // ------------------------------------------------------------------ helpers

    private static RequestClient tls(String host) throws Exception {
        SSLContext ctx = TlsConfig.clientContext();
        return new RequestClient(host, Protocol.TLS_PORT, (a, p) -> {
            SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket(a, p);
            s.startHandshake();
            return s;
        });
    }

    private static Message stock(RequestClient c, String item) throws Exception {
        for (Message s : c.send(Message.of(Protocol.INVENTORY_LIST)).getList("stock")) {
            if (item.equals(s.get("item"))) {
                return s;
            }
        }
        return Message.of("NONE");
    }

    private static Message pollType(BlockingQueue<Message> q, String alertType) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            Message m = q.poll(200, TimeUnit.MILLISECONDS);
            if (m != null && alertType.equals(m.get("alertType"))) {
                return m;
            }
        }
        return null;
    }

    private static boolean waitFor(List<Message> list, Predicate<Message> p) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            if (list.stream().anyMatch(p)) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }

    @FunctionalInterface
    interface Call {
        void run() throws Exception;
    }

    private static void expectError(String name, Call call) {
        try {
            call.run();
            check(name + " (expected ERROR, got ACK)", false);
        } catch (ReliefException e) {
            check(name + "  <- \"" + e.getMessage() + "\"", true);
        } catch (Exception e) {
            check(name + " (unexpected " + e + ")", false);
        }
    }

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("PASS  " + name);
        } else {
            failed++;
            System.out.println("FAIL  " + name);
        }
    }
}
