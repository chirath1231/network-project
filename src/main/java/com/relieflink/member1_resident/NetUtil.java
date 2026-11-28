package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Addressing helpers (lecture 4: InetAddress, host names, LAN IPs). */
public final class NetUtil {

    private NetUtil() {
    }

    /** Non-loopback IPv4 addresses of this machine, so other laptops know what to connect to. */
    public static List<String> lanAddresses() {
        List<String> result = new ArrayList<>();
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) {
                    continue;
                }
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        result.add(addr.getHostAddress() + " (" + nif.getDisplayName() + ")");
                    }
                }
            }
        } catch (SocketException e) {
            result.add("unavailable: " + e.getMessage());
        }
        return result;
    }

    /** e.g. "localhost -> 127.0.0.1" */
    public static String describe(String host) {
        try {
            InetAddress a = InetAddress.getByName(host);
            return host + " -> " + a.getHostAddress();
        } catch (Exception e) {
            return host + " -> (unresolved: " + e.getMessage() + ")";
        }
    }

    public static String argOr(String[] args, int index, String def) {
        return args != null && args.length > index && !args[index].isBlank() ? args[index] : def;
    }
}
