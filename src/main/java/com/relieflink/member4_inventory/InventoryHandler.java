package com.relieflink.member4_inventory;
// OWNER: MEMBER 4 - Relief Inventory & Concurrent Fulfillment (threads, locks)

import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.SupplyRequest;
import com.relieflink.member1_resident.Validation;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.ReliefState;
import com.relieflink.shared.RequestHandler;
import com.relieflink.shared.RequestProcessor;
import com.relieflink.shared.Session;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * MEMBER 4 - Server handler for relief-center requests over TCP:
 * INVENTORY_LIST, SUPPLY_LIST, STOCK_RESERVE, STOCK_RESERVE_BATCH, SUPPLY_STATUS, STOCK_ADD.
 */
public class InventoryHandler implements RequestHandler {

    private final ReliefState state;
    private final FulfillmentService fulfillment;
    private final Consumer<String> log;

    public InventoryHandler(ReliefState state, FulfillmentService fulfillment, Consumer<String> log) {
        this.state = state;
        this.fulfillment = fulfillment;
        this.log = log;
    }

    @Override
    public Set<String> types() {
        return Set.of(Protocol.INVENTORY_LIST, Protocol.SUPPLY_LIST, Protocol.STOCK_RESERVE,
                Protocol.STOCK_RESERVE_BATCH, Protocol.SUPPLY_STATUS, Protocol.STOCK_ADD);
    }

    @Override
    public Message handle(Message r, Session s) throws ReliefException {
        switch (r.type()) {
            case Protocol.INVENTORY_LIST:
                return Message.of(Protocol.SNAPSHOT).putList("stock", state.inventory.snapshot());
            case Protocol.SUPPLY_LIST:
                return Message.of(Protocol.SNAPSHOT).putList("supplies", state.allSupplies());
            case Protocol.STOCK_RESERVE: {
                SupplyRequest sr = fulfillment.reserve(r.require("requestId"));
                log.accept("[INV] " + sr.note);
                return RequestProcessor.ack(sr.note).put("status", sr.status);
            }
            case Protocol.STOCK_RESERVE_BATCH: {
                List<String> ids = new ArrayList<>();
                for (String id : r.require("requestIds").split(",")) {
                    if (!id.isBlank()) {
                        ids.add(id.trim());
                    }
                }
                Validation.checkRange(ids.size(), "batch size", 1, 100);
                List<Message> results = fulfillment.reserveConcurrently(ids);
                results.forEach(m -> log.accept("[INV] " + m.get("thread") + " " + m.get("id") + ": " + m.get("message")));
                return RequestProcessor.ack("Processed " + ids.size() + " requests concurrently").putList("results", results);
            }
            case Protocol.SUPPLY_STATUS: {
                SupplyRequest sr = fulfillment.updateStatus(r.require("requestId"),
                        Validation.parseEnum(SupplyRequest.Status.class, r.require("status"), "status"));
                log.accept("[INV] " + sr.id + " -> " + sr.status);
                return RequestProcessor.ack(sr.id + " " + sr.status);
            }
            case Protocol.STOCK_ADD: {
                Message stock = state.inventory.restock(
                        Validation.parseEnum(SupplyRequest.Item.class, r.require("item"), "item"),
                        r.getInt("quantity", 0));
                log.accept("[INV] restocked " + stock.get("item") + ", now " + stock.get("available"));
                return RequestProcessor.ack("Restocked " + stock.get("item") + ": " + stock.get("available") + " available");
            }
            default:
                throw new ReliefException("Unsupported: " + r.type());
        }
    }
}
