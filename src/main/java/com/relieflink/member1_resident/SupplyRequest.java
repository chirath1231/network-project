package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

/** A resident's request for relief items. */
public class SupplyRequest {

    public enum Item { WATER, FOOD, MEDICINE }

    /** PENDING -> APPROVED -> (RESERVING) -> RESERVED -> DISPATCHED -> DELIVERED, or PENDING -> REJECTED */
    public enum Status { PENDING, APPROVED, REJECTED, RESERVING, RESERVED, DISPATCHED, DELIVERED }

    public String id;
    public String residentId;
    public Item item;
    public int quantity;
    public String location;
    public Status status = Status.PENDING;
    public String note = "";
    public long createdAt;
    public long updatedAt;

    public Message toMessage() {
        return Message.of("SUPPLY")
                .put("id", id)
                .put("residentId", residentId)
                .put("item", item)
                .put("quantity", quantity)
                .put("location", location)
                .put("status", status)
                .put("note", note == null ? "" : note)
                .put("createdAt", createdAt)
                .put("updatedAt", updatedAt);
    }
}
