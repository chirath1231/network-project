package com.relieflink.member3_coordinator;
// OWNER: MEMBER 3 - Coordinator Console & Secure Actions (TLS/JSSE)

import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import com.relieflink.shared.Session;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Member 3 - Login and role check. TLS protects the connection; this class decides
 * WHO is allowed to do privileged actions. Passwords are stored as salted SHA-256.
 *
 * Demo accounts:
 *   coordinator / relief123  -> COORDINATOR (may assign, approve, close)
 *   viewer      / view123    -> VIEWER      (logged in over TLS but NOT allowed to act)
 */
public class AuthService {

    public static final String ROLE_COORDINATOR = "COORDINATOR";
    public static final String ROLE_VIEWER = "VIEWER";

    private record Account(byte[] salt, byte[] hash, String role) {
    }

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public AuthService() {
        addUser("coordinator", "relief123", ROLE_COORDINATOR);
        addUser("viewer", "view123", ROLE_VIEWER);
    }

    public final void addUser(String user, String password, String role) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        accounts.put(user, new Account(salt, hash(salt, password), role));
    }

    /** @return the user's role */
    public String login(String user, String password) throws ReliefException {
        Account a = user == null ? null : accounts.get(user);
        if (a == null || password == null || !MessageDigest.isEqual(a.hash(), hash(a.salt(), password))) {
            throw new ReliefException("Invalid username or password");
        }
        return a.role();
    }

    /** The session must be TLS and logged in (any role). */
    public static void requireLoggedIn(Session s) throws ReliefException {
        if (!s.secure || s.role == null) {
            throw new ReliefException("FORBIDDEN: log in over the TLS endpoint first");
        }
    }

    /** Authorization: TLS alone is not enough, the user must also have the COORDINATOR role. */
    public static void requireCoordinator(Session s) throws ReliefException {
        if (!s.secure) {
            throw new ReliefException("FORBIDDEN: coordinator actions are only accepted over TLS (port "
                    + Protocol.TLS_PORT + ")");
        }
        if (!ROLE_COORDINATOR.equals(s.role)) {
            throw new ReliefException("FORBIDDEN: user '" + s.user + "' does not have the COORDINATOR role");
        }
    }

    private static byte[] hash(byte[] salt, String password) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            return md.digest(password.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
