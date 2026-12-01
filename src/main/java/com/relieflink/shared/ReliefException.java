package com.relieflink.shared;
// OWNER: SHARED - integration layer (all members; Member 5 leads integration)

/** A validation or business-rule failure that is reported back to the client as an ERROR message. */
public class ReliefException extends Exception {
    public ReliefException(String message) {
        super(message);
    }
}
