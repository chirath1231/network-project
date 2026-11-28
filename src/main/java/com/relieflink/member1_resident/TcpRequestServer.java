package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

import com.relieflink.shared.RequestProcessor;
import com.relieflink.shared.Session;
import java.io.Closeable;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * Member 1 - Plain TCP endpoint (ServerSocket) for residents, rescue teams and relief centers.
 * Each accepted Socket is handed to a shared thread pool (ExecutorService), so many residents
 * can submit incidents at the same time.
 */
public class TcpRequestServer implements Runnable, Closeable {

    private final ServerSocket serverSocket;
    private final ExecutorService clientPool;
    private final RequestProcessor processor;
    private final Consumer<String> log;
    private volatile boolean running = true;

    public TcpRequestServer(int port, ExecutorService clientPool, RequestProcessor processor,
                            Consumer<String> log) throws IOException {
        this.serverSocket = new ServerSocket(port, 50); // binds all interfaces, backlog 50
        this.clientPool = clientPool;
        this.processor = processor;
        this.log = log;
    }

    public void start() {
        Thread t = new Thread(this, "tcp-acceptor");
        t.setDaemon(true);
        t.start();
        log.accept("[TCP] Request server listening on TCP port " + serverSocket.getLocalPort());
    }

    @Override
    public void run() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                Session session = new Session(false, socket.getInetAddress());
                log.accept("[CONN] " + session.describe() + " connected");
                clientPool.submit(new ClientHandler(socket, session, processor, log));
            } catch (IOException e) {
                if (running) {
                    log.accept("[TCP] accept failed: " + e.getMessage());
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        running = false;
        serverSocket.close();
    }
}
