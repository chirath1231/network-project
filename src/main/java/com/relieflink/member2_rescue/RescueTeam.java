package com.relieflink.member2_rescue;
// OWNER: MEMBER 2 - Rescue Team Dispatch & Alerts (UDP)

import com.relieflink.member1_resident.Message;

/** A rescue team. The UDP address is where urgent alerts are sent. */
public class RescueTeam {

    public enum Availability { AVAILABLE, BUSY, OFFLINE }

    public String id;
    public String name;
    public Availability availability = Availability.OFFLINE;
    public String offeredIncident;   // assignment offered but not yet accepted
    public String assignedIncident;  // assignment accepted and in progress
    public long updatedAt;

    public Message toMessage() {
        return Message.of("TEAM")
                .put("id", id)
                .put("name", name)
                .put("availability", availability)
                .put("offeredIncident", offeredIncident == null ? "" : offeredIncident)
                .put("assignedIncident", assignedIncident == null ? "" : assignedIncident)
                .put("updatedAt", updatedAt);
    }
}
