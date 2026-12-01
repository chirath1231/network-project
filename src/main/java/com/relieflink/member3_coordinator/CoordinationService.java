package com.relieflink.member3_coordinator;
// OWNER: MEMBER 3 - Coordinator Console & Secure Actions (TLS/JSSE)

import com.relieflink.member1_resident.Incident;
import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.SupplyRequest;
import com.relieflink.member2_rescue.RescueTeam;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.ReliefState;

/**
 * MEMBER 3 - Coordinator business rules: triage, (re)assignment, closing incidents and
 * approving supply requests. Only reachable through CoordinatorHandler, which first
 * checks the TLS session and the COORDINATOR role.
 */
public class CoordinationService {

    private final ReliefState state;

    public CoordinationService(ReliefState state) {
        this.state = state;
    }

    /** Triage: set priority; a PENDING incident becomes VERIFIED. */
    public Incident setPriority(String incidentId, Incident.Severity priority) throws ReliefException {
        synchronized (state) {
            Incident inc = state.incident(incidentId);
            if (inc.status == Incident.Status.CLOSED) {
                throw new ReliefException(incidentId + " is closed");
            }
            inc.priority = priority;
            if (inc.status == Incident.Status.PENDING) {
                inc.status = Incident.Status.VERIFIED;
            }
            state.touch(inc);
            return inc;
        }
    }

    /** Offers an incident to an AVAILABLE team. Synchronized: prevents duplicate assignment. */
    public Incident assignTeam(String incidentId, String teamId) throws ReliefException {
        synchronized (state) {
            Incident inc = state.incident(incidentId);
            RescueTeam team = state.team(teamId);
            if (inc.status == Incident.Status.RESOLVED || inc.status == Incident.Status.CLOSED) {
                throw new ReliefException(incidentId + " is already " + inc.status);
            }
            if (teamId.equals(inc.assignedTeam)) {
                throw new ReliefException(incidentId + " is already assigned to " + teamId);
            }
            if (team.availability != RescueTeam.Availability.AVAILABLE) {
                throw new ReliefException(teamId + " is " + team.availability + ", not AVAILABLE");
            }
            if (team.offeredIncident != null) {
                throw new ReliefException(teamId + " already has a pending offer for " + team.offeredIncident);
            }
            if (inc.assignedTeam != null) {
                releasePreviousTeam(inc, teamId);
            }
            inc.assignedTeam = teamId;
            inc.status = Incident.Status.ASSIGNED;
            team.offeredIncident = incidentId;
            state.touch(inc);
            state.touch(team);
            state.notifier.alert(Protocol.GROUP_TEAMS, teamId, Protocol.ASSIGNMENT_OFFER,
                    "New assignment " + incidentId + ": " + inc.type + " at " + inc.location
                            + " (priority " + inc.priority + ")",
                    Message.of(Protocol.ASSIGNMENT_OFFER).put("incidentId", incidentId));
            return inc;
        }
    }

    /** Reassignment: free the old team and tell it (UDP) that the job moved. Caller holds the lock. */
    private void releasePreviousTeam(Incident inc, String newTeamId) {
        RescueTeam old = state.teams.get(inc.assignedTeam);
        if (old == null) {
            return;
        }
        if (inc.id.equals(old.offeredIncident)) {
            old.offeredIncident = null;
        }
        if (inc.id.equals(old.assignedIncident)) {
            old.assignedIncident = null;
            old.availability = RescueTeam.Availability.AVAILABLE;
        }
        state.touch(old);
        state.notifier.alert(Protocol.GROUP_TEAMS, old.id, "ASSIGNMENT_CANCELLED",
                inc.id + " was reassigned to " + newTeamId, Message.of("CANCEL").put("incidentId", inc.id));
    }

    public Incident closeIncident(String incidentId) throws ReliefException {
        synchronized (state) {
            Incident inc = state.incident(incidentId);
            if (inc.status == Incident.Status.CLOSED) {
                throw new ReliefException(incidentId + " is already closed");
            }
            if (inc.assignedTeam != null && inc.status != Incident.Status.RESOLVED) {
                throw new ReliefException(incidentId + " is " + inc.status + " with " + inc.assignedTeam
                        + "; it must be RESOLVED before closing");
            }
            inc.status = Incident.Status.CLOSED;
            state.touch(inc);
            return inc;
        }
    }

    public SupplyRequest decideSupply(String requestId, boolean approve) throws ReliefException {
        synchronized (state) {
            SupplyRequest s = state.supply(requestId);
            if (s.status != SupplyRequest.Status.PENDING) {
                throw new ReliefException(requestId + " is " + s.status + ", only PENDING requests can be decided");
            }
            s.status = approve ? SupplyRequest.Status.APPROVED : SupplyRequest.Status.REJECTED;
            s.note = approve ? "Approved by coordinator" : "Rejected by coordinator";
            state.touch(s);
            return s;
        }
    }

    /** Full dashboard snapshot for the console. */
    public Message snapshot() {
        return Message.of(Protocol.SNAPSHOT)
                .putList("incidents", state.allIncidents())
                .putList("teams", state.allTeams())
                .putList("supplies", state.allSupplies())
                .putList("stock", state.inventory.snapshot());
    }
}
