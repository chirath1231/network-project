package com.relieflink.member4_inventory;
// OWNER: MEMBER 4 - Relief Inventory & Concurrent Fulfillment (threads, locks)

import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.NetUtil;
import com.relieflink.member1_resident.RequestClient;
import com.relieflink.member1_resident.SupplyRequest.Item;
import com.relieflink.member3_coordinator.TlsConfig;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * Member 4 - Proves that competing reservations never oversell stock.
 *
 * <pre>
 *   local mode:   java ... ConcurrencyDemo local
 *       10 threads race to reserve 4 WATER each from 15 units, inside one JVM.
 *   network mode: java ... ConcurrencyDemo [host]
 *       creates N supply requests over TCP, approves them over TLS, then fires N
 *       STOCK_RESERVE requests at the same instant from N separate TCP connections.
 * </pre>
 */
public class ConcurrencyDemo {

    public static void main(String[] args) throws Exception {
        if ("local".equalsIgnoreCase(NetUtil.argOr(args, 0, ""))) {
            local();
        } else {
            network(NetUtil.argOr(args, 0, "localhost"), Integer.parseInt(NetUtil.argOr(args, 1, "4")),
                    Integer.parseInt(NetUtil.argOr(args, 2, "6")));
        }
    }

    static void local() throws Exception {
        InventoryService inv = new InventoryService(null);
        inv.seed(Item.WATER, 15, 8);
        inv.setProcessingDelayMs(20); // make the critical section slow so a race WOULD happen without the lock
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<InventoryService.ReserveResult>> results = new ArrayList<>();
        for (int i = 1; i <= threads; i++) {
            String id = "REQ-" + i;
            results.add(pool.submit(() -> {
                go.await(); // all threads start at the same moment
                return inv.reserve(id, Item.WATER, 4);
            }));
        }
        System.out.println("Start: WATER available = 15. " + threads + " threads each try to reserve 4 ...");
        go.countDown();
        int ok = 0;
        for (Future<InventoryService.ReserveResult> f : results) {
            InventoryService.ReserveResult r = f.get();
            System.out.println("  " + (r.ok() ? "OK    " : "FAILED") + " " + r.message());
            if (r.ok()) {
                ok++;
            }
        }
        pool.shutdown();
        int left = inv.available(Item.WATER);
        System.out.println("Successful reservations: " + ok + " x 4 = " + ok * 4 + ", remaining = " + left);
        System.out.println(left >= 0 && ok * 4 + left == 15 ? "PASS: stock never went negative, nothing oversold"
                : "FAIL: inventory inconsistent!");
    }

    static void network(String host, int perRequest, int competitors) throws Exception {
        System.out.println("Network concurrency demo against " + NetUtil.describe(host));
        List<String> ids = new ArrayList<>();
        try (RequestClient resident = RequestClient.tcp(host, Protocol.TCP_PORT)) {
            for (int i = 0; i < competitors; i++) {
                Message ack = resident.send(Message.of(Protocol.SUPPLY_REQUEST).put("residentId", "RES-DEMO-" + i)
                        .put("item", "MEDICINE").put("quantity", perRequest).put("location", "Galle"));
                ids.add(ack.get("id"));
            }
        }
        System.out.println("Created " + ids + " (" + perRequest + " MEDICINE each)");

        SSLContext ctx = TlsConfig.clientContext();
        try (RequestClient coord = new RequestClient(host, Protocol.TLS_PORT, (a, p) -> {
            SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket(a, p);
            s.startHandshake();
            return s;
        })) {
            coord.send(Message.of(Protocol.LOGIN).put("username", "coordinator").put("password", "relief123"));
            for (String id : ids) {
                coord.send(Message.of(Protocol.SUPPLY_APPROVE).put("requestId", id));
            }
        }
        System.out.println("Approved all over TLS. Firing " + competitors + " reservations simultaneously ...");

        ExecutorService pool = Executors.newFixedThreadPool(competitors);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (String id : ids) {
            futures.add(pool.submit(() -> {
                try (RequestClient c = RequestClient.tcp(host, Protocol.TCP_PORT)) {
                    c.connect();
                    go.await();
                    try {
                        return "OK     " + c.send(Message.of(Protocol.STOCK_RESERVE).put("requestId", id)).get("message");
                    } catch (ReliefException e) {
                        return "FAILED " + id + ": " + e.getMessage();
                    }
                }
            }));
        }
        go.countDown();
        for (Future<String> f : futures) {
            System.out.println("  " + f.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();
        try (RequestClient c = RequestClient.tcp(host, Protocol.TCP_PORT)) {
            for (Message s : c.send(Message.of(Protocol.INVENTORY_LIST)).getList("stock")) {
                System.out.println("Stock " + s.get("item") + ": available=" + s.get("available")
                        + " reserved=" + s.get("reserved") + ("true".equals(s.get("low")) ? "  LOW" : ""));
            }
        }
    }
}
