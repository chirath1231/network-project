package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

import com.relieflink.shared.ReliefException;
import java.util.regex.Pattern;

/**
 * MEMBER 1 - Server-side field validation used by every module.
 * Nothing a client sends is trusted: IDs, text lengths and enum values are all checked.
 */
public final class Validation {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,30}");

    private Validation() {
    }

    public static void checkId(String v, String field) throws ReliefException {
        if (v == null || !ID.matcher(v).matches()) {
            throw new ReliefException(field + " must be 1-30 letters, digits, '-' or '_'");
        }
    }

    public static void checkText(String v, String field, int max) throws ReliefException {
        if (v == null || v.isBlank()) {
            throw new ReliefException(field + " is required");
        }
        if (v.length() > max) {
            throw new ReliefException(field + " must be at most " + max + " characters");
        }
    }

    public static void checkRange(int v, String field, int min, int max) throws ReliefException {
        if (v < min || v > max) {
            throw new ReliefException(field + " must be between " + min + " and " + max);
        }
    }

    public static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String field) throws ReliefException {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (RuntimeException e) {
            throw new ReliefException("Invalid " + field + ": " + value);
        }
    }
}
