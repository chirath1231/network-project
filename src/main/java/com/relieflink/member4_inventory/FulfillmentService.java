package com.relieflink.member4_inventory;
// OWNER: MEMBER 4 - Relief Inventory & Concurrent Fulfillment (threads, locks)

import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.SupplyRequest;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.ReliefState;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * MEMBER 4 - Supply fulfillment: reserve -> dispatch -> deliver.
 *
 * Reservations run on a dedicated thread pool (ExecutorService), so several can run at
 * the same time. Correctness comes from two locks that are never held together:
 * the shared state lock (claims the request) and InventoryService's ReentrantLock
 * (atomically checks and subtracts stock).
 */
public class FulfillmentService {

    private final ReliefState state;
    private final InventoryService inventory;
    private final ExecutorService pool;

    public FulfillmentService(ReliefState state, int threads) {
        this.state = state;
        this.inventory = state.inventory;
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "fulfillment-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * Reserves stock for an APPROVED request in three steps:
     * 1) claim the request (APPROVED -> RESERVING) - a second caller for the same request fails here;
     * 2) atomically reserve stock under InventoryService's lock;
     * 3) record the outcome (RESERVED, or back to APPROVED with an "insufficient stock" note).
     */
    public SupplyRequest reserveSupply(String requestId) throws ReliefException {
        SupplyRequest.Item item;
        int qty;
        synchronized (state) {
            SupplyRequest s = state.supply(requestId);
            if (s.status != SupplyRequest.Status.APPROVED) {
                throw new ReliefException(requestId + " is " + s.status + "; only APPROVED requests can be reserved");
            }
            s.status = SupplyRequest.Status.RESERVING;
            state.touch(s);
            item = s.item;
            qty = s.quantity;
        }
        InventoryService.ReserveResult r = inventory.reserve(requestId, item, qty);
        synchronized (state) {
            SupplyRequest s = state.supplies.get(requestId);
            s.status = r.ok() ? SupplyRequest.Status.RESERVED : SupplyRequest.Status.APPROVED;
            s.note = r.message();
            state.touch(s);
            if (!r.ok()) {
                throw new ReliefException(r.message());
            }
            return s;
        }
    }

    /** RESERVED -> DISPATCHED (stock leaves the warehouse) -> DELIVERED. */
    public SupplyRequest updateStatus(String requestId, SupplyRequest.Status next) throws ReliefException {
        synchronized (state) {
            SupplyRequest s = state.supply(requestId);
            if (next == SupplyRequest.Status.DISPATCHED && s.status == SupplyRequest.Status.RESERVED) {
                inventory.dispatch(s.item, s.quantity);
                s.note = "Dispatched from " + InventoryService.CENTER_ID;
            } else if (next == SupplyRequest.Status.DELIVERED && s.status == SupplyRequest.Status.DISPATCHED) {
                s.note = "Delivered to " + s.location;
            } else {
                throw new ReliefException("Cannot change " + requestId + " from " + s.status + " to " + next
                        + " (allowed: RESERVED->DISPATCHED->DELIVERED)");
            }
            s.status = next;
            state.touch(s);
            return s;
        }
    }

    /** Reserve one request on the pool and wait for the outcome. */
    public SupplyRequest reserve(String requestId) throws ReliefException {
        Future<SupplyRequest> f = pool.submit(() -> reserveSupply(requestId));
        try {
            return f.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ReliefException re) {
                throw re;
            }
            throw new ReliefException("Reservation failed: " + e.getCause());
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new ReliefException("Reservation timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ReliefException("Interrupted");
        }
    }

    /**
     * Submits all reservations at once so they genuinely compete for stock, then collects
     * a per-request result: {id, ok, message, thread}.
     */
    public List<Message> reserveConcurrently(List<String> requestIds) {
        List<Future<Message>> futures = new ArrayList<>();
        for (String id : requestIds) {
            futures.add(pool.submit(() -> {
                String thread = Thread.currentThread().getName();
                try {
                    SupplyRequest s = reserveSupply(id);
                    return Message.of("RESULT").put("id", id).put("ok", true)
                            .put("message", s.note).put("thread", thread);
                } catch (ReliefException e) {
                    return Message.of("RESULT").put("id", id).put("ok", false)
                            .put("message", e.getMessage()).put("thread", thread);
                }
            }));
        }
        List<Message> results = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            try {
                results.add(futures.get(i).get(10, TimeUnit.SECONDS));
            } catch (Exception e) {
                results.add(Message.of("RESULT").put("id", requestIds.get(i)).put("ok", false)
                        .put("message", "Failed: " + e));
            }
        }
        return results;
    }

    public void shutdown() {
        pool.shutdownNow();
    }
}
