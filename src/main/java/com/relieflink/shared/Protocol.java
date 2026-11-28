package com.relieflink.shared;
// OWNER: SHARED - integration layer (all members; Member 5 leads integration)

/**
 * Shared protocol constants: ports, message types and topics.
 * Agreed by all five members on "Day 1".
 */
public final class Protocol {

    private Protocol() {
    }

    // ---- Ports (override with -Drelieflink.tcpPort=... etc.) ----
    public static final int TCP_PORT = Integer.getInteger("relieflink.tcpPort", 5000);   // Member 1: plain TCP requests
    public static final int HUB_PORT = Integer.getInteger("relieflink.hubPort", 5001);   // Member 5: NIO live event hub
    public static final int UDP_PORT = Integer.getInteger("relieflink.udpPort", 5002);   // Member 2: UDP alerts / ACKs
    public static final int TLS_PORT = Integer.getInteger("relieflink.tlsPort", 5443);   // Member 3: TLS coordinator endpoint

    // ---- Generic responses ----
    public static final String ACK = "ACK";
    public static final String ERROR = "ERROR";
    public static final String SNAPSHOT = "SNAPSHOT";

    // ---- Member 1: resident ----
    public static final String INCIDENT_CREATE = "INCIDENT_CREATE";
    public static final String SUPPLY_REQUEST = "SUPPLY_REQUEST";
    public static final String MY_REQUESTS = "MY_REQUESTS";

    // ---- Member 2: rescue team ----
    public static final String TEAM_REGISTER = "TEAM_REGISTER";
    public static final String TEAM_AVAILABLE = "TEAM_AVAILABLE";
    public static final String MY_ASSIGNMENT = "MY_ASSIGNMENT";
    public static final String ASSIGNMENT_OFFER = "ASSIGNMENT_OFFER";
    public static final String ASSIGNMENT_ACCEPT = "ASSIGNMENT_ACCEPT";
    public static final String ASSIGNMENT_REJECT = "ASSIGNMENT_REJECT";
    public static final String INCIDENT_STATUS = "INCIDENT_STATUS";

    // ---- Member 3: coordinator (TLS only) ----
    public static final String LOGIN = "LOGIN";
    public static final String INCIDENT_PRIORITY = "INCIDENT_PRIORITY";
    public static final String ASSIGN_TEAM = "ASSIGN_TEAM";
    public static final String INCIDENT_CLOSE = "INCIDENT_CLOSE";
    public static final String SUPPLY_APPROVE = "SUPPLY_APPROVE";
    public static final String SUPPLY_REJECT = "SUPPLY_REJECT";

    // ---- Member 4: relief center / inventory ----
    public static final String INVENTORY_LIST = "INVENTORY_LIST";
    public static final String SUPPLY_LIST = "SUPPLY_LIST";
    public static final String STOCK_RESERVE = "STOCK_RESERVE";
    public static final String STOCK_RESERVE_BATCH = "STOCK_RESERVE_BATCH";
    public static final String SUPPLY_STATUS = "SUPPLY_STATUS";
    public static final String STOCK_ADD = "STOCK_ADD";
    public static final String STOCK_LOW = "STOCK_LOW";

    // ---- Shared ----
    public static final String ALERT_REGISTER = "ALERT_REGISTER";
    public static final String ALERT = "ALERT";
    public static final String ALERT_ACK = "ALERT_ACK";
    public static final String PING = "PING";

    // ---- Member 5: NIO hub ----
    public static final String SUBSCRIBE = "SUBSCRIBE";
    public static final String EVENT = "EVENT";
    public static final String SNAPSHOT_END = "SNAPSHOT_END";

    public static final String TOPIC_INCIDENTS = "incidents";
    public static final String TOPIC_TEAMS = "teams";
    public static final String TOPIC_SUPPLIES = "supplies";
    public static final String TOPIC_STOCK = "stock";
    public static final String TOPIC_ALERTS = "alerts";

    // ---- Alert groups for UDP ----
    public static final String GROUP_TEAMS = "TEAMS";
    public static final String GROUP_COORDINATORS = "COORDINATORS";
    public static final String GROUP_CENTERS = "CENTERS";
}
