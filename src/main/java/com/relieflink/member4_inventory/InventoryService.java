package com.relieflink.member4_inventory;
// OWNER: MEMBER 4 - Relief Inventory & Concurrent Fulfillment (threads, locks)

import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.SupplyRequest.Item;
import com.relieflink.shared.Notifier;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Member 4 - Relief inventory for one distribution center.
 *
 * Every read-modify-write of stock happens while holding a single {@link ReentrantLock},
 * so the "check available, then subtract" sequence is atomic. Two requests can never
 * consume the same units and available stock can never go negative.
 */
public class InventoryService {

    public static final String CENTER_ID = "RC-GALLE";

    /** Result of one reservation attempt. */
    public record ReserveResult(boolean ok, Item item, int requested, int remaining, boolean low, String message) {
    }

    private final ReentrantLock lock = new ReentrantLock(true); // fair: requests are served in arrival order
    private final Map<Item, Integer> available = new EnumMap<>(Item.class);
    private final Map<Item, Integer> reserved = new EnumMap<>(Item.class);
    private final Map<Item, Integer> threshold = new EnumMap<>(Item.class);
    private final Notifier notifier;
    /** Artificial work inside the critical section; widens the race window for demos. */
    private volatile long processingDelayMs = Long.getLong("relieflink.inventory.delayMs", 0L);

    public InventoryService(Notifier notifier) {
        this.notifier = notifier == null ? Notifier.NONE : notifier;
        for (Item i : Item.values()) {
            available.put(i, 0);
            reserved.put(i, 0);
            threshold.put(i, 8);
        }
    }

    public void setProcessingDelayMs(long ms) {
        this.processingDelayMs = ms;
    }

    public void seed(Item item, int qty, int lowThreshold) {
        lock.lock();
        try {
            available.put(item, qty);
            threshold.put(item, lowThreshold);
        } finally {
            lock.unlock();
        }
    }

    /** Atomically reserves stock. Returns ok=false (without changing stock) if there is not enough. */
    public ReserveResult reserve(String requestId, Item item, int qty) {
        ReserveResult result;
        Message snapshot;
        lock.lock();
        try {
            int avail = available.get(item);
            simulateWork();
            if (qty <= 0) {
                result = new ReserveResult(false, item, qty, avail, avail < threshold.get(item), "Invalid quantity");
            } else if (avail < qty) {
                result = new ReserveResult(false, item, qty, avail, avail < threshold.get(item),
                        "Insufficient " + item + ": requested " + qty + ", available " + avail);
            } else {
                int left = avail - qty;
                available.put(item, left);
                reserved.put(item, reserved.get(item) + qty);
                result = new ReserveResult(true, item, qty, left, left < threshold.get(item),
                        "Reserved " + qty + " " + item + " for " + requestId + ", " + left + " left");
            }
            snapshot = toMessage(item);
        } finally {
            lock.unlock();
        }
        // Notify outside the lock so slow listeners never block other reservations.
        if (result.ok()) {
            notifier.entityChanged(Protocol.TOPIC_STOCK, snapshot);
        }
        if (result.low()) {
            raiseShortage(item, result.remaining(), result.ok() ? null : requestId);
        }
        return result;
    }

    /** Gives reserved stock back (e.g. if a reservation is cancelled). */
    public void release(Item item, int qty) {
        Message snapshot;
        lock.lock();
        try {
            reserved.put(item, Math.max(0, reserved.get(item) - qty));
            available.put(item, available.get(item) + qty);
            snapshot = toMessage(item);
        } finally {
            lock.unlock();
        }
        notifier.entityChanged(Protocol.TOPIC_STOCK, snapshot);
    }

    /** Reserved units physically leave the warehouse. */
    public void dispatch(Item item, int qty) {
        Message snapshot;
        lock.lock();
        try {
            reserved.put(item, Math.max(0, reserved.get(item) - qty));
            snapshot = toMessage(item);
        } finally {
            lock.unlock();
        }
        notifier.entityChanged(Protocol.TOPIC_STOCK, snapshot);
    }

    public Message restock(Item item, int qty) throws ReliefException {
        if (qty <= 0 || qty > 10_000) {
            throw new ReliefException("Restock quantity must be between 1 and 10000");
        }
        Message snapshot;
        lock.lock();
        try {
            available.put(item, available.get(item) + qty);
            snapshot = toMessage(item);
        } finally {
            lock.unlock();
        }
        notifier.entityChanged(Protocol.TOPIC_STOCK, snapshot);
        return snapshot;
    }

    public int available(Item item) {
        lock.lock();
        try {
            return available.get(item);
        } finally {
            lock.unlock();
        }
    }

    public int reserved(Item item) {
        lock.lock();
        try {
            return reserved.get(item);
        } finally {
            lock.unlock();
        }
    }

    public List<Message> snapshot() {
        lock.lock();
        try {
            List<Message> list = new ArrayList<>();
            for (Item i : Item.values()) {
                list.add(toMessage(i));
            }
            return list;
        } finally {
            lock.unlock();
        }
    }

    private void raiseShortage(Item item, int remaining, String failedRequest) {
        String text = failedRequest == null
                ? "LOW STOCK at " + CENTER_ID + ": only " + remaining + " " + item + " left"
                : "SHORTAGE at " + CENTER_ID + ": cannot fulfil " + failedRequest + ", only " + remaining + " " + item;
        Message details = Message.of(Protocol.STOCK_LOW)
                .put("centerId", CENTER_ID).put("item", item).put("available", remaining);
        notifier.alert(Protocol.GROUP_COORDINATORS, null, Protocol.STOCK_LOW, text, details);
        notifier.alert(Protocol.GROUP_CENTERS, null, Protocol.STOCK_LOW, text, details);
    }

    private void simulateWork() {
        long d = processingDelayMs;
        if (d > 0) {
            try {
                Thread.sleep(d);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Must be called with the lock held. */
    private Message toMessage(Item item) {
        int avail = available.get(item);
        return Message.of("STOCK")
                .put("id", CENTER_ID + ":" + item)
                .put("centerId", CENTER_ID)
                .put("item", item)
                .put("available", avail)
                .put("reserved", reserved.get(item))
                .put("threshold", threshold.get(item))
                .put("low", avail < threshold.get(item));
    }
}
