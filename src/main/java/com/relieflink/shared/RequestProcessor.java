package com.relieflink.shared;
// OWNER: SHARED - integration layer (all members; Member 5 leads integration)

import com.relieflink.member1_resident.Message;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * SHARED (integration) - routes every request to the member handler that owns its type.
 * Used by both the plain TCP endpoint (Member 1) and the TLS endpoint (Member 3).
 */
public class RequestProcessor {

    private final Map<String, RequestHandler> routes = new HashMap<>();
    private final Consumer<String> log;

    public RequestProcessor(Consumer<String> log, RequestHandler... handlers) {
        this.log = log;
        for (RequestHandler h : handlers) {
            for (String type : h.types()) {
                if (routes.put(type, h) != null) {
                    throw new IllegalStateException("Two handlers claim message type " + type);
                }
            }
        }
    }

    public Message handle(Message req, Session session) {
        Message reply;
        try {
            if (Protocol.PING.equals(req.type())) {
                reply = Message.of(Protocol.ACK).put("message", "pong");
            } else {
                RequestHandler h = routes.get(req.type());
                if (h == null) {
                    throw new ReliefException("Unknown request type: " + req.type());
                }
                reply = h.handle(req, session);
            }
        } catch (ReliefException e) {
            reply = Message.of(Protocol.ERROR).put("message", e.getMessage());
            log.accept("[REQ] " + req.type() + " from " + session.describe() + " rejected: " + e.getMessage());
        } catch (RuntimeException e) {
            reply = Message.of(Protocol.ERROR).put("message", "Server error: " + e);
            log.accept("[REQ] " + req.type() + " failed: " + e);
        }
        return reply.put("reqId", req.get("reqId"));
    }

    /** Helper used by all handlers. */
    public static Message ack(String message) {
        return Message.of(Protocol.ACK).put("message", message);
    }
}
