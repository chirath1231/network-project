package com.relieflink.member2_rescue;
// OWNER: MEMBER 2 - Rescue Team Dispatch & Alerts (UDP)

import com.relieflink.member1_resident.Incident;
import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.Validation;
import com.relieflink.member3_coordinator.AuthService;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.RequestHandler;
import com.relieflink.shared.RequestProcessor;
import com.relieflink.shared.Session;
import java.net.InetSocketAddress;
import java.util.Set;
import java.util.function.Consumer;

/**
 * MEMBER 2 - Server handler for rescue-team requests (reliable TCP) and UDP alert registration.
 * The client's UDP port is registered over TCP; the server combines it with the client's
 * IP address (from the TCP socket) to know where to send datagrams.
 */
public class RescueHandler implements RequestHandler {

    private final DispatchService dispatch;
    private final UdpAlertService udp;
    private final Consumer<String> log;

    public RescueHandler(DispatchService dispatch, UdpAlertService udp, Consumer<String> log) {
        this.dispatch = dispatch;
        this.udp = udp;
        this.log = log;
    }

    @Override
    public Set<String> types() {
        return Set.of(Protocol.TEAM_REGISTER, Protocol.TEAM_AVAILABLE, Protocol.MY_ASSIGNMENT,
                Protocol.ASSIGNMENT_ACCEPT, Protocol.ASSIGNMENT_REJECT, Protocol.INCIDENT_STATUS,
                Protocol.ALERT_REGISTER);
    }

    @Override
    public Message handle(Message r, Session s) throws ReliefException {
        switch (r.type()) {
            case Protocol.TEAM_REGISTER: {
                RescueTeam t = dispatch.registerTeam(r.require("teamId"), r.get("name"));
                int udpPort = r.getInt("udpPort", -1);
                if (udpPort > 0 && udpPort < 65536) {
                    udp.subscribe(t.id, Protocol.GROUP_TEAMS, new InetSocketAddress(s.remoteAddress, udpPort));
                }
                log.accept("[TCP] team " + t.id + " registered from " + s.describe());
                return RequestProcessor.ack(t.id + " registered").put("availability", t.availability);
            }
            case Protocol.TEAM_AVAILABLE: {
                RescueTeam t = dispatch.setAvailability(r.require("teamId"),
                        Validation.parseEnum(RescueTeam.Availability.class, r.require("availability"), "availability"));
                return RequestProcessor.ack(t.id + " is now " + t.availability);
            }
            case Protocol.MY_ASSIGNMENT:
                return dispatch.assignmentFor(r.require("teamId")).put("type", Protocol.ACK);
            case Protocol.ASSIGNMENT_ACCEPT: {
                Incident inc = dispatch.accept(r.require("teamId"), r.require("incidentId"));
                log.accept("[TCP] " + r.get("teamId") + " ACCEPTED " + inc.id);
                return RequestProcessor.ack(r.get("teamId") + " accepted " + inc.id);
            }
            case Protocol.ASSIGNMENT_REJECT: {
                Incident inc = dispatch.reject(r.require("teamId"), r.require("incidentId"));
                log.accept("[TCP] " + r.get("teamId") + " REJECTED " + inc.id);
                return RequestProcessor.ack(r.get("teamId") + " rejected " + inc.id);
            }
            case Protocol.INCIDENT_STATUS: {
                Incident inc = dispatch.updateProgress(r.require("teamId"), r.require("incidentId"),
                        Validation.parseEnum(Incident.Status.class, r.require("status"), "status"));
                log.accept("[TCP] " + inc.id + " -> " + inc.status + " by " + r.get("teamId"));
                return RequestProcessor.ack(inc.id + " is now " + inc.status);
            }
            case Protocol.ALERT_REGISTER: {
                String group = r.require("group").toUpperCase();
                if (Protocol.GROUP_COORDINATORS.equals(group)) {
                    AuthService.requireCoordinator(s);
                } else if (!Protocol.GROUP_CENTERS.equals(group)) {
                    throw new ReliefException("Unknown alert group: " + group);
                }
                int port = r.getInt("udpPort", -1);
                Validation.checkRange(port, "udpPort", 1, 65535);
                udp.subscribe(r.require("clientId"), group, new InetSocketAddress(s.remoteAddress, port));
                return RequestProcessor.ack("Registered for " + group + " alerts");
            }
            default:
                throw new ReliefException("Unsupported: " + r.type());
        }
    }
}
