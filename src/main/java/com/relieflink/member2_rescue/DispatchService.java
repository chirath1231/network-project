package com.relieflink.member2_rescue;
// OWNER: MEMBER 2 - Rescue Team Dispatch & Alerts (UDP)

import com.relieflink.member1_resident.Incident;
import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.Validation;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.ReliefState;

/**
 * MEMBER 2 - Rescue team availability and the assignment lifecycle (business rules).
 *
 *   offer (by coordinator) -> ACCEPTED -> EN_ROUTE -> IN_PROGRESS -> RESOLVED
 *
 * Every method runs inside {@code synchronized (state)}, so a team can never accept two
 * offers, two teams can never accept the same incident, and status can only move forward.
 */
public class DispatchService {

    private final ReliefState state;

    public DispatchService(ReliefState state) {
        this.state = state;
    }

    public RescueTeam registerTeam(String teamId, String name) throws ReliefException {
        Validation.checkId(teamId, "teamId");
        synchronized (state) {
            RescueTeam t = state.teams.get(teamId);
            if (t == null) {
                t = state.addTeam(teamId, name == null || name.isBlank() ? teamId : name.trim());
            } else if (name != null && !name.isBlank()) {
                t.name = name.trim();
            }
            if (t.availability == RescueTeam.Availability.OFFLINE) {
                t.availability = t.assignedIncident == null
                        ? RescueTeam.Availability.AVAILABLE : RescueTeam.Availability.BUSY;
            }
            state.touch(t);
            return t;
        }
    }

    public RescueTeam setAvailability(String teamId, RescueTeam.Availability a) throws ReliefException {
        synchronized (state) {
            RescueTeam t = state.team(teamId);
            if (a == RescueTeam.Availability.AVAILABLE && t.assignedIncident != null) {
                throw new ReliefException(teamId + " is still working on " + t.assignedIncident
                        + "; resolve it before becoming available");
            }
            t.availability = a;
            state.touch(t);
            return t;
        }
    }

    /** The authoritative assignment (TCP source of truth, used when a UDP alert is lost). */
    public Message assignmentFor(String teamId) throws ReliefException {
        synchronized (state) {
            RescueTeam t = state.team(teamId);
            Message reply = t.toMessage();
            if (t.offeredIncident != null && state.incidents.containsKey(t.offeredIncident)) {
                reply.put("offer", state.incidents.get(t.offeredIncident).toMessage().encode());
            }
            if (t.assignedIncident != null && state.incidents.containsKey(t.assignedIncident)) {
                reply.put("current", state.incidents.get(t.assignedIncident).toMessage().encode());
            }
            return reply;
        }
    }

    public Incident accept(String teamId, String incidentId) throws ReliefException {
        synchronized (state) {
            RescueTeam team = state.team(teamId);
            Incident inc = state.incident(incidentId);
            if (!incidentId.equals(team.offeredIncident)) {
                throw new ReliefException("No pending offer of " + incidentId + " for " + teamId
                        + (incidentId.equals(team.assignedIncident) ? " (already accepted)" : ""));
            }
            team.offeredIncident = null;
            team.assignedIncident = incidentId;
            team.availability = RescueTeam.Availability.BUSY;
            inc.status = Incident.Status.ACCEPTED;
            state.touch(team);
            state.touch(inc);
            return inc;
        }
    }

    public Incident reject(String teamId, String incidentId) throws ReliefException {
        synchronized (state) {
            RescueTeam team = state.team(teamId);
            Incident inc = state.incident(incidentId);
            if (!incidentId.equals(team.offeredIncident)) {
                throw new ReliefException("No pending offer of " + incidentId + " for " + teamId);
            }
            team.offeredIncident = null;
            inc.assignedTeam = null;
            inc.status = Incident.Status.VERIFIED;
            state.touch(team);
            state.touch(inc);
            state.notifier.alert(Protocol.GROUP_COORDINATORS, null, "ASSIGNMENT_REJECTED",
                    teamId + " rejected " + incidentId + " - please reassign",
                    Message.of("REJECT").put("incidentId", incidentId));
            return inc;
        }
    }

    /** Team progress: ACCEPTED -> EN_ROUTE -> IN_PROGRESS -> RESOLVED (forward only). */
    public Incident updateProgress(String teamId, String incidentId, Incident.Status next) throws ReliefException {
        if (next != Incident.Status.EN_ROUTE && next != Incident.Status.IN_PROGRESS
                && next != Incident.Status.RESOLVED) {
            throw new ReliefException("Teams may only set EN_ROUTE, IN_PROGRESS or RESOLVED");
        }
        synchronized (state) {
            RescueTeam team = state.team(teamId);
            Incident inc = state.incident(incidentId);
            if (!incidentId.equals(team.assignedIncident)) {
                throw new ReliefException(teamId + " is not working on " + incidentId);
            }
            if (next.ordinal() <= inc.status.ordinal()) {
                throw new ReliefException("Cannot move " + incidentId + " from " + inc.status + " back to " + next);
            }
            inc.status = next;
            if (next == Incident.Status.RESOLVED) {
                team.assignedIncident = null;
                team.availability = RescueTeam.Availability.AVAILABLE;
                state.touch(team);
                state.notifier.alert(Protocol.GROUP_COORDINATORS, null, "INCIDENT_RESOLVED",
                        incidentId + " resolved by " + teamId, Message.of("RESOLVED").put("incidentId", incidentId));
            }
            state.touch(inc);
            return inc;
        }
    }
}
