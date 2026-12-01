package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.RequestHandler;
import com.relieflink.shared.RequestProcessor;
import com.relieflink.shared.Session;
import java.util.Set;
import java.util.function.Consumer;

/**
 * MEMBER 1 - Server handler for resident requests arriving over TCP:
 * INCIDENT_CREATE, SUPPLY_REQUEST, MY_REQUESTS. Replies with an ACK carrying the new ID.
 */
public class ResidentHandler implements RequestHandler {

    private final IntakeService intake;
    private final Consumer<String> log;

    public ResidentHandler(IntakeService intake, Consumer<String> log) {
        this.intake = intake;
        this.log = log;
    }

    @Override
    public Set<String> types() {
        return Set.of(Protocol.INCIDENT_CREATE, Protocol.SUPPLY_REQUEST, Protocol.MY_REQUESTS);
    }

    @Override
    public Message handle(Message r, Session s) throws ReliefException {
        switch (r.type()) {
            case Protocol.INCIDENT_CREATE: {
                Incident inc = intake.createIncident(r.require("residentId"),
                        Validation.parseEnum(Incident.Type.class, r.require("incidentType"), "incidentType"),
                        r.require("location"),
                        Validation.parseEnum(Incident.Severity.class, r.require("severity"), "severity"),
                        r.getInt("people", 0),
                        r.get("description", "").isBlank() ? "(no description)" : r.get("description"));
                log.accept("[TCP] " + inc.id + " created by " + inc.residentId + " from " + s.describe());
                return RequestProcessor.ack(inc.id + " received").put("id", inc.id).put("status", inc.status);
            }
            case Protocol.SUPPLY_REQUEST: {
                SupplyRequest sr = intake.createSupplyRequest(r.require("residentId"),
                        Validation.parseEnum(SupplyRequest.Item.class, r.require("item"), "item"),
                        r.getInt("quantity", 0), r.require("location"));
                log.accept("[TCP] " + sr.id + " (" + sr.quantity + " " + sr.item + ") requested by " + sr.residentId);
                return RequestProcessor.ack(sr.id + " received").put("id", sr.id).put("status", sr.status);
            }
            case Protocol.MY_REQUESTS: {
                String resident = r.require("residentId");
                return Message.of(Protocol.SNAPSHOT)
                        .putList("incidents", intake.incidentsFor(resident))
                        .putList("supplies", intake.suppliesFor(resident));
            }
            default:
                throw new ReliefException("Unsupported: " + r.type());
        }
    }
}
