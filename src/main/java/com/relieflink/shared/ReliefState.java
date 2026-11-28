package com.relieflink.shared;
// OWNER: SHARED - integration layer (all members; Member 5 leads integration)

import com.relieflink.member1_resident.Incident;
import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.SupplyRequest;
import com.relieflink.member2_rescue.RescueTeam;
import com.relieflink.member4_inventory.InventoryService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SHARED (integration) - the server's single source of truth.
 *
 * Holds every incident, rescue team and supply request. Each member's service class
 * (IntakeService, DispatchService, CoordinationService, FulfillmentService) changes this
 * state only inside {@code synchronized (state)}, so all of them use ONE lock. That stops
 * two concurrent client threads from breaking rules such as "a team can only have one
 * assignment". Stock has its own lock inside InventoryService.
 */
public class ReliefState {

    public final Map<String, Incident> incidents = new LinkedHashMap<>();
    public final Map<String, RescueTeam> teams = new LinkedHashMap<>();
    public final Map<String, SupplyRequest> supplies = new LinkedHashMap<>();
    public final InventoryService inventory;
    public final Notifier notifier;
    private int incidentSeq;
    private int supplySeq;

    public ReliefState(InventoryService inventory, Notifier notifier) {
        this.inventory = inventory;
        this.notifier = notifier == null ? Notifier.NONE : notifier;
    }

    /** Dummy data for the demo: two known teams (offline until their app registers) and stock. */
    public synchronized void seedDemoData() {
        addTeam("TEAM-A", "Alpha Boat Rescue");
        addTeam("TEAM-B", "Bravo Medical Unit");
        inventory.seed(SupplyRequest.Item.WATER, 15, 8);
        inventory.seed(SupplyRequest.Item.FOOD, 20, 8);
        inventory.seed(SupplyRequest.Item.MEDICINE, 10, 4);
    }

    public synchronized RescueTeam addTeam(String id, String name) {
        RescueTeam t = new RescueTeam();
        t.id = id;
        t.name = name;
        t.updatedAt = System.currentTimeMillis();
        teams.put(id, t);
        return t;
    }

    public synchronized String nextIncidentId() {
        return String.format("INC-%03d", ++incidentSeq);
    }

    public synchronized String nextSupplyId() {
        return String.format("SUP-%03d", ++supplySeq);
    }

    // ---------------- lookups (throw a client-visible error if unknown) ----------------

    public synchronized Incident incident(String id) throws ReliefException {
        Incident i = id == null ? null : incidents.get(id);
        if (i == null) {
            throw new ReliefException("Unknown incident: " + id);
        }
        return i;
    }

    public synchronized RescueTeam team(String id) throws ReliefException {
        RescueTeam t = id == null ? null : teams.get(id);
        if (t == null) {
            throw new ReliefException("Unknown team: " + id + " (register the team first)");
        }
        return t;
    }

    public synchronized SupplyRequest supply(String id) throws ReliefException {
        SupplyRequest s = id == null ? null : supplies.get(id);
        if (s == null) {
            throw new ReliefException("Unknown supply request: " + id);
        }
        return s;
    }

    // ---------------- change notification -> NIO hub ----------------

    public void touch(Incident i) {
        i.updatedAt = System.currentTimeMillis();
        notifier.entityChanged(Protocol.TOPIC_INCIDENTS, i.toMessage());
    }

    public void touch(RescueTeam t) {
        t.updatedAt = System.currentTimeMillis();
        notifier.entityChanged(Protocol.TOPIC_TEAMS, t.toMessage());
    }

    public void touch(SupplyRequest s) {
        s.updatedAt = System.currentTimeMillis();
        notifier.entityChanged(Protocol.TOPIC_SUPPLIES, s.toMessage());
    }

    // ---------------- snapshots ----------------

    public synchronized List<Message> allIncidents() {
        List<Message> out = new ArrayList<>();
        incidents.values().forEach(i -> out.add(i.toMessage()));
        return out;
    }

    public synchronized List<Message> allTeams() {
        List<Message> out = new ArrayList<>();
        teams.values().forEach(t -> out.add(t.toMessage()));
        return out;
    }

    public synchronized List<Message> allSupplies() {
        List<Message> out = new ArrayList<>();
        supplies.values().forEach(s -> out.add(s.toMessage()));
        return out;
    }
}
