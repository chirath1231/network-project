package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

import com.relieflink.shared.Protocol;
import com.relieflink.shared.RequestProcessor;
import com.relieflink.shared.Session;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Serves one connected client (plain Socket or SSLSocket) on a pool thread:
 * read a line, process it, write a line - until the client disconnects.
 */
public class ClientHandler implements Runnable {

    private final Socket socket;
    private final Session session;
    private final RequestProcessor processor;
    private final Consumer<String> log;

    public ClientHandler(Socket socket, Session session, RequestProcessor processor, Consumer<String> log) {
        this.socket = socket;
        this.session = session;
        this.processor = processor;
        this.log = log;
    }

    @Override
    public void run() {
        try (Socket s = socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Message reply;
                try {
                    reply = processor.handle(Message.decode(line), session);
                } catch (Exception e) {
                    reply = Message.of(Protocol.ERROR).put("message", "Bad request: " + e.getMessage());
                }
                out.write(reply.encode());
                out.write('\n');
                out.flush();
            }
        } catch (IOException e) {
            log.accept("[CONN] " + session.describe() + " dropped: " + e.getMessage());
            return;
        }
        log.accept("[CONN] " + session.describe() + " disconnected");
    }
}
