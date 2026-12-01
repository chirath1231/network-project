package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Blocking request/response client used over plain TCP (Member 1) and TLS (Member 3).
 * One request is in flight at a time: write one line, read one line.
 *
 * The server address is resolved with {@link InetAddress#getByName(String)}, so the
 * user can type "localhost", a LAN IP such as 192.168.1.20, or a hostname.
 */
public class RequestClient implements Closeable {

    /** Opens the underlying socket (plain Socket for TCP, SSLSocket for TLS). */
    @FunctionalInterface
    public interface SocketOpener {
        Socket open(InetAddress address, int port) throws IOException;
    }

    /** Called right after a (re)connect, e.g. to log in again over TLS. */
    @FunctionalInterface
    public interface ConnectHook {
        void onConnected(RequestClient client) throws IOException, ReliefException;
    }

    private static final AtomicInteger SEQ = new AtomicInteger();

    private final String host;
    private final int port;
    private final SocketOpener opener;
    private ConnectHook connectHook;

    private InetAddress address;
    private Socket socket;
    private BufferedReader in;
    private BufferedWriter out;

    public RequestClient(String host, int port, SocketOpener opener) {
        this.host = host;
        this.port = port;
        this.opener = opener;
    }

    /** Plain TCP client: java.net.Socket. */
    public static RequestClient tcp(String host, int port) {
        return new RequestClient(host, port, Socket::new);
    }

    public void setConnectHook(ConnectHook hook) {
        this.connectHook = hook;
    }

    /** DNS / host lookup using InetAddress (lecture 4). */
    public synchronized InetAddress resolve() throws UnknownHostException {
        if (address == null) {
            address = InetAddress.getByName(host);
        }
        return address;
    }

    public synchronized boolean isConnected() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    public synchronized Socket socket() {
        return socket;
    }

    public synchronized void connect() throws IOException, ReliefException {
        if (isConnected()) {
            return;
        }
        Socket s = opener.open(resolve(), port);
        s.setSoTimeout(15_000);
        s.setTcpNoDelay(true);
        socket = s;
        in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
        out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
        if (connectHook != null) {
            try {
                connectHook.onConnected(this);
            } catch (IOException | ReliefException | RuntimeException e) {
                closeQuietly();
                throw e;
            }
        }
    }

    /**
     * Sends a request and waits for the reply. ERROR replies are thrown as ReliefException.
     * On a network failure the socket is closed so the next call reconnects.
     */
    public synchronized Message send(Message request) throws IOException, ReliefException {
        connect();
        if (!request.has("reqId")) {
            request.put("reqId", "R-" + SEQ.incrementAndGet());
        }
        try {
            out.write(request.encode());
            out.write('\n');
            out.flush();
            String line = in.readLine();
            if (line == null) {
                throw new IOException("Server closed the connection");
            }
            Message reply = Message.decode(line);
            if (Protocol.ERROR.equals(reply.type())) {
                throw new ReliefException(reply.get("message", "Unknown server error"));
            }
            return reply;
        } catch (IOException e) {
            closeQuietly();
            throw e;
        }
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    private void closeQuietly() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // nothing to do
        }
        socket = null;
        in = null;
        out = null;
    }

    @Override
    public synchronized void close() {
        closeQuietly();
    }
}
