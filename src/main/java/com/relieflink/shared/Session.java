package com.relieflink.shared;
// OWNER: SHARED - integration layer (all members; Member 5 leads integration)

import java.net.InetAddress;

/** Per-connection state: where the client is, whether the channel is TLS, and who logged in. */
public class Session {

    public final boolean secure;
    public final InetAddress remoteAddress;
    public volatile String user;
    public volatile String role;

    public Session(boolean secure, InetAddress remoteAddress) {
        this.secure = secure;
        this.remoteAddress = remoteAddress;
    }

    public String describe() {
        return (secure ? "TLS " : "TCP ") + remoteAddress.getHostAddress() + (user != null ? " user=" + user : "");
    }
}
