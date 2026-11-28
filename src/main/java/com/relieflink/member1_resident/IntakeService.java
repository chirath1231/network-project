package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.ReliefState;
import java.util.ArrayList;
import java.util.List;

/**
 * MEMBER 1 - Incident and supply-request intake (business rules).
 * Validates resident submissions, assigns IDs (INC-001, SUP-001), stores them as PENDING
 * and raises a UDP urgent alert for HIGH / CRITICAL incidents.
 */
public class IntakeService {

    private final ReliefState state;

    public IntakeService(ReliefState state) {
        this.state = state;
    }

    public Incident createIncident(String residentId, Incident.Type type, String location,
                                   Incident.Severity severity, int people, String description)
            throws ReliefException {
        Validation.checkId(residentId, "residentId");
        Validation.checkText(location, "location", 100);
        Validation.checkText(description, "description", 500);
        Validation.checkRange(people, "people", 0, 10_000);
        synchronized (state) {
            Incident inc = new Incident();
            inc.id = state.nextIncidentId();
            inc.residentId = residentId;
            inc.type = type;
            inc.location = location.trim();
            inc.severity = severity;
            inc.priority = severity;
            inc.people = people;
            inc.description = description.trim();
            inc.createdAt = System.currentTimeMillis();
            state.incidents.put(inc.id, inc);
            state.touch(inc);
            if (severity.isUrgent()) {
                String text = "Urgent " + type + " incident " + inc.id + " at " + inc.location
                        + " (" + people + " people, " + severity + ")";
                Message details = Message.of("INCIDENT_ALERT").put("incidentId", inc.id).put("location", inc.location);
                state.notifier.alert(Protocol.GROUP_TEAMS, null, "URGENT_INCIDENT", text, details);
                state.notifier.alert(Protocol.GROUP_COORDINATORS, null, "URGENT_INCIDENT", text, details);
            }
            return inc;
        }
    }

    public SupplyRequest createSupplyRequest(String residentId, SupplyRequest.Item item, int quantity,
                                             String location) throws ReliefException {
        Validation.checkId(residentId, "residentId");
        Validation.checkText(location, "location", 100);
        Validation.checkRange(quantity, "quantity", 1, 1000);
        synchronized (state) {
            SupplyRequest s = new SupplyRequest();
            s.id = state.nextSupplyId();
            s.residentId = residentId;
            s.item = item;
            s.quantity = quantity;
            s.location = location.trim();
            s.createdAt = System.currentTimeMillis();
            state.supplies.put(s.id, s);
            state.touch(s);
            return s;
        }
    }

    /** Request tracking: everything this resident has submitted. */
    public List<Message> incidentsFor(String residentId) {
        synchronized (state) {
            List<Message> out = new ArrayList<>();
            for (Incident i : state.incidents.values()) {
                if (residentId.equals(i.residentId)) {
                    out.add(i.toMessage());
                }
            }
            return out;
        }
    }

    public List<Message> suppliesFor(String residentId) {
        synchronized (state) {
            List<Message> out = new ArrayList<>();
            for (SupplyRequest s : state.supplies.values()) {
                if (residentId.equals(s.residentId)) {
                    out.add(s.toMessage());
                }
            }
            return out;
        }
    }
}
