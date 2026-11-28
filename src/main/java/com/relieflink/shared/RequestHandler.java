package com.relieflink.shared;
// OWNER: SHARED - integration layer (all members; Member 5 leads integration)

import com.relieflink.member1_resident.Message;
import java.util.Set;

/**
 * SHARED (integration) - contract every member's request handler implements.
 * RequestProcessor routes each incoming message to the handler that owns its type.
 */
public interface RequestHandler {

    /** Message types this handler is responsible for. */
    Set<String> types();

    /** Process one request and return the reply (ACK or SNAPSHOT); throw ReliefException for ERROR. */
    Message handle(Message request, Session session) throws ReliefException;
}
