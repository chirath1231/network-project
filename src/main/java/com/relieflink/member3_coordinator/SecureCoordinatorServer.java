package com.relieflink.member3_coordinator;
// OWNER: MEMBER 3 - Coordinator Console & Secure Actions (TLS/JSSE)

import com.relieflink.member1_resident.ClientHandler;
import com.relieflink.shared.RequestProcessor;
import com.relieflink.shared.Session;
import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

/**
 * Member 3 - Separate TLS endpoint for privileged coordinator actions (JSSE).
 *
 * SSLServerSocket accepts SSLSockets; the TLS handshake authenticates the server with its
 * certificate and encrypts everything that follows (login password, assignments, approvals).
 * The role check itself happens in RequestProcessor after LOGIN.
 */
public class SecureCoordinatorServer implements Runnable, Closeable {

    private final SSLServerSocket serverSocket;
    private final ExecutorService clientPool;
    private final RequestProcessor processor;
    private final Consumer<String> log;
    private volatile boolean running = true;

    public SecureCoordinatorServer(int port, ExecutorService clientPool, RequestProcessor processor,
                                   Consumer<String> log) throws Exception {
        SSLContext ctx = TlsConfig.serverContext();
        this.serverSocket = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(port, 50);
        this.serverSocket.setEnabledProtocols(TlsConfig.PROTOCOLS);
        this.serverSocket.setNeedClientAuth(false); // clients authenticate with username/password instead
        this.clientPool = clientPool;
        this.processor = processor;
        this.log = log;
    }

    public void start() {
        Thread t = new Thread(this, "tls-acceptor");
        t.setDaemon(true);
        t.start();
        log.accept("[TLS] Secure coordinator endpoint listening on TCP port " + serverSocket.getLocalPort()
                + " protocols " + String.join(",", serverSocket.getEnabledProtocols()));
    }

    @Override
    public void run() {
        while (running) {
            try {
                SSLSocket socket = (SSLSocket) serverSocket.accept();
                clientPool.submit(() -> serve(socket));
            } catch (IOException e) {
                if (running) {
                    log.accept("[TLS] accept failed: " + e.getMessage());
                }
            }
        }
    }

    private void serve(SSLSocket socket) {
        Session session = new Session(true, socket.getInetAddress());
        try {
            socket.setSoTimeout(30 * 60_000);
            socket.startHandshake(); // explicit so we can log the negotiated parameters
            SSLSession tls = socket.getSession();
            log.accept("[TLS] handshake OK with " + session.remoteAddress.getHostAddress()
                    + " protocol=" + tls.getProtocol() + " cipher=" + tls.getCipherSuite());
        } catch (IOException e) {
            log.accept("[TLS] handshake FAILED with " + session.remoteAddress.getHostAddress() + ": " + e.getMessage());
            try {
                socket.close();
            } catch (IOException ignored) {
                // already closed
            }
            return;
        }
        new ClientHandler(socket, session, processor, log).run();
    }

    @Override
    public void close() throws IOException {
        running = false;
        serverSocket.close();
    }
}
