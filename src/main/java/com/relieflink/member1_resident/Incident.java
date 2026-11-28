package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

/** A reported emergency. Only the server mutates incidents (under the shared ReliefState lock). */
public class Incident {

    public enum Type { FLOOD, LANDSLIDE, STORM }

    public enum Severity { LOW, MEDIUM, HIGH, CRITICAL;
        public boolean isUrgent() {
            return this == HIGH || this == CRITICAL;
        }
    }

    /** PENDING -> VERIFIED -> ASSIGNED (offered) -> ACCEPTED -> EN_ROUTE -> IN_PROGRESS -> RESOLVED -> CLOSED */
    public enum Status { PENDING, VERIFIED, ASSIGNED, ACCEPTED, EN_ROUTE, IN_PROGRESS, RESOLVED, CLOSED }

    public String id;
    public Type type;
    public String location;
    public Severity severity;   // reported by resident
    public Severity priority;   // set by coordinator during triage
    public int people;
    public String description;
    public Status status = Status.PENDING;
    public String residentId;
    public String assignedTeam;  // team currently offered / working on it
    public long createdAt;
    public long updatedAt;

    public Message toMessage() {
        return Message.of("INCIDENT")
                .put("id", id)
                .put("incidentType", type)
                .put("location", location)
                .put("severity", severity)
                .put("priority", priority)
                .put("people", people)
                .put("description", description)
                .put("status", status)
                .put("residentId", residentId)
                .put("assignedTeam", assignedTeam == null ? "" : assignedTeam)
                .put("createdAt", createdAt)
                .put("updatedAt", updatedAt);
    }
}
