package com.relieflink.member3_coordinator;
// OWNER: MEMBER 3 - Coordinator Console & Secure Actions (TLS/JSSE)

import com.relieflink.member1_resident.Incident;
import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.NetUtil;
import com.relieflink.member1_resident.RequestClient;
import com.relieflink.member2_rescue.UdpAlertReceiver;
import com.relieflink.member5_livehub.EntityTableModel;
import com.relieflink.member5_livehub.LiveFeedClient;
import com.relieflink.member5_livehub.Ui;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.io.IOException;
import java.net.Socket;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * Member 3 - Coordinator console.
 *
 * Connects to the separate TLS endpoint with an {@link SSLSocket} (JSSE). The server's
 * certificate is checked against our truststore during the handshake, then the username
 * and password travel encrypted. Every privileged action (triage, assign, approve, close)
 * is re-checked on the server against the logged-in user's role.
 */
public class CoordinatorApp extends JFrame {

    private final RequestClient client;
    private final String user;
    private final String coordinatorId;
    private UdpAlertReceiver udp;
    private LiveFeedClient feed;

    private final EntityTableModel incidents = new EntityTableModel(
            "id:ID", "incidentType:Type", "location:Location", "people:People", "severity:Reported",
            "priority:Priority", "status:Status", "assignedTeam:Team", "residentId:Resident", "description:Description");
    private final EntityTableModel teams = new EntityTableModel(
            "id:Team", "name:Name", "availability:Availability", "offeredIncident:Offered", "assignedIncident:Working on");
    private final EntityTableModel supplies = new EntityTableModel(
            "id:ID", "residentId:Resident", "item:Item", "quantity:Qty", "location:Location", "status:Status", "note:Note");
    private final EntityTableModel stock = new EntityTableModel(
            "item:Item", "available:Available", "reserved:Reserved", "threshold:Low threshold", "low:LOW?");
    private final JTable incidentTable = Ui.table(incidents);
    private final JTable supplyTable = Ui.table(supplies);
    private final DefaultListModel<String> alerts = new DefaultListModel<>();
    private final JLabel tlsInfo = new JLabel("TLS: not connected");
    private final JLabel liveInfo = new JLabel("Live: connecting...");
    private final Ui.LogPanel log = new Ui.LogPanel("Secure actions (TLS replies)");
    private final JComboBox<String> teamChoice = new JComboBox<>();

    public static void main(String[] args) {
        Ui.lookAndFeel();
        SwingUtilities.invokeLater(() -> showLogin(NetUtil.argOr(args, 0, "localhost")));
    }

    /** Login dialog, then a TLS connection that is authenticated before the console opens. */
    public static void showLogin(String defaultHost) {
        JTextField host = new JTextField(defaultHost);
        JTextField user = new JTextField("coordinator");
        JPasswordField pass = new JPasswordField("relief123");
        JPanel p = Ui.form("Coordinator login (TLS port " + Protocol.TLS_PORT + ")",
                new String[]{"Server host", "Username", "Password"}, new JComponent[]{host, user, pass});
        p.add(new JLabel("<html><small>Demo accounts: coordinator/relief123 (allowed),<br>"
                + "viewer/view123 (logged in but NOT authorized)</small></html>"), Ui.gbc(1, 3));
        if (JOptionPane.showConfirmDialog(null, p, "ReliefLink Coordinator", JOptionPane.OK_CANCEL_OPTION)
                != JOptionPane.OK_OPTION) {
            return;
        }
        String h = host.getText().trim();
        login(h, user.getText().trim(), new String(pass.getPassword()), app -> app.setVisible(true), ex -> {
            Ui.error(null, ex);
            showLogin(h);
        });
    }

    /**
     * Builds the console, connects over TLS and logs in, without showing the window.
     * Used by the login dialog above and by the all-in-one app (which shows it in a tab).
     * Callbacks run on the Swing thread.
     */
    public static void login(String h, String u, String pw,
                             java.util.function.Consumer<CoordinatorApp> onOk,
                             java.util.function.Consumer<Exception> onError) {
        CoordinatorApp app;
        try {
            app = new CoordinatorApp(h, u, pw); // builds the UI on the Swing thread, no network yet
        } catch (Exception ex) {
            onError.accept(ex);
            return;
        }
        Ui.async(() -> {
            app.client.connect(); // TLS handshake + LOGIN happen here, off the Swing thread
            return app;
        }, ok -> {
            app.afterLogin();
            onOk.accept(app);
        }, ex -> {
            app.udp.close();      // never shown, so windowClosed will not clean up
            app.client.close();
            app.dispose();
            onError.accept(new Exception("Login failed: " + ex.getMessage()));
        });
    }

    private CoordinatorApp(String host, String user, String password) throws Exception {
        super("ReliefLink - Coordinator Console (" + user + ")");
        this.user = user;
        this.coordinatorId = "COORD-" + user;
        SSLContext ctx = TlsConfig.clientContext();
        // SocketOpener: create an SSLSocket and complete the TLS handshake before any data is sent.
        this.client = new RequestClient(host, Protocol.TLS_PORT, (addr, port) -> {
            SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket(addr, port);
            s.setEnabledProtocols(TlsConfig.PROTOCOLS);
            s.startHandshake();
            return s;
        });
        this.udp = new UdpAlertReceiver(coordinatorId, this::onAlert);
        // After every (re)connect: log in, then register for UDP alerts (needs COORDINATOR role).
        client.setConnectHook(c -> {
            Message reply = c.send(Message.of(Protocol.LOGIN).put("username", user).put("password", password));
            log.log("TLS LOGIN ok, role " + reply.get("role"));
            try {
                c.send(Message.of(Protocol.ALERT_REGISTER).put("clientId", coordinatorId)
                        .put("group", Protocol.GROUP_COORDINATORS).put("udpPort", udp.port()));
                log.log("Registered for UDP alerts on port " + udp.port());
            } catch (ReliefException e) {
                log.log("UDP alert registration refused: " + e.getMessage());
            }
            showTlsInfo(c.socket());
        });
        buildUi(host);
    }

    private void buildUi(String host) {
        JPanel top = new JPanel(new BorderLayout());
        top.add(Ui.banner("Coordinator Console  -  " + user + "   (secured with TLS)", new Color(30, 110, 60)),
                BorderLayout.NORTH);
        JPanel info = new JPanel(new FlowLayout(FlowLayout.LEFT));
        info.add(new JLabel("Server " + NetUtil.describe(host) + "  |  "));
        info.add(tlsInfo);
        info.add(new JLabel("  |  "));
        info.add(liveInfo);
        top.add(info, BorderLayout.SOUTH);

        // ---- incident actions ----
        JComboBox<Incident.Severity> priority = new JComboBox<>(Incident.Severity.values());
        JButton setPriority = new JButton("Verify / set priority");
        JButton assign = new JButton("Assign team");
        JButton close = new JButton("Close incident");
        setPriority.addActionListener(e -> withIncident(id -> secure(Message.of(Protocol.INCIDENT_PRIORITY)
                .put("incidentId", id).put("priority", priority.getSelectedItem()))));
        assign.addActionListener(e -> withIncident(id -> {
            Object team = teamChoice.getSelectedItem();
            if (team == null) {
                Ui.info(this, "No team selected");
                return;
            }
            secure(Message.of(Protocol.ASSIGN_TEAM).put("incidentId", id).put("teamId", team.toString().split(" ")[0]));
        }));
        close.addActionListener(e -> withIncident(id -> secure(Message.of(Protocol.INCIDENT_CLOSE).put("incidentId", id))));
        JPanel incActions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        incActions.add(new JLabel("Selected incident:"));
        incActions.add(priority);
        incActions.add(setPriority);
        incActions.add(new JLabel("   Team:"));
        teamChoice.setPrototypeDisplayValue("TEAM-XXXX (AVAILABLE)");
        incActions.add(teamChoice);
        incActions.add(assign);
        incActions.add(close);

        JPanel incPanel = new JPanel(new BorderLayout());
        incPanel.add(Ui.scroll(incidentTable, "Incidents (live)"));
        incPanel.add(incActions, BorderLayout.SOUTH);

        // ---- supply actions ----
        JButton approve = new JButton("Approve supply");
        JButton reject = new JButton("Reject supply");
        approve.addActionListener(e -> withSupply(id -> secure(Message.of(Protocol.SUPPLY_APPROVE).put("requestId", id))));
        reject.addActionListener(e -> withSupply(id -> secure(Message.of(Protocol.SUPPLY_REJECT).put("requestId", id))));
        JPanel supActions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        supActions.add(approve);
        supActions.add(reject);
        JPanel supPanel = new JPanel(new BorderLayout());
        supPanel.add(Ui.scroll(supplyTable, "Supply requests (live)"));
        supPanel.add(supActions, BorderLayout.SOUTH);

        JPanel side = new JPanel(new GridLayout(3, 1));
        side.add(Ui.scroll(Ui.table(teams), "Rescue teams (live)"));
        side.add(Ui.scroll(Ui.table(stock), "Stock at relief center (live)"));
        JList<String> alertList = new JList<>(alerts);
        alertList.setForeground(new Color(170, 20, 20));
        JScrollPane alertScroll = new JScrollPane(alertList);
        alertScroll.setBorder(BorderFactory.createTitledBorder("Alerts (UDP)"));
        side.add(alertScroll);

        JSplitPane left = new JSplitPane(JSplitPane.VERTICAL_SPLIT, incPanel, supPanel);
        left.setResizeWeight(0.55);
        JSplitPane main = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, side);
        main.setResizeWeight(0.7);

        add(top, BorderLayout.NORTH);
        add(main, BorderLayout.CENTER);
        add(log, BorderLayout.SOUTH);
        setSize(1350, 860);
        setLocationByPlatform(true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                if (feed != null) {
                    feed.close();
                }
                udp.close();
                client.close();
            }
        });
    }

    private void afterLogin() {
        // Initial state over TLS, then live updates from the NIO hub.
        Ui.async(() -> client.send(Message.of(Protocol.SNAPSHOT)), snap -> {
            incidents.setAll(snap.getList("incidents"));
            teams.setAll(snap.getList("teams"));
            supplies.setAll(snap.getList("supplies"));
            stock.setAll(snap.getList("stock"));
            refreshTeamChoice();
        }, ex -> log.log("Snapshot failed: " + ex.getMessage()));
        feed = new LiveFeedClient(client.host(), Protocol.HUB_PORT, coordinatorId, "all",
                m -> Ui.onUi(() -> onEvent(m)),
                up -> Ui.onUi(() -> liveInfo.setText(up ? "Live: connected (NIO hub)" : "Live: reconnecting...")))
                .start();
    }

    private void onEvent(Message m) {
        if (!Protocol.EVENT.equals(m.type())) {
            return;
        }
        switch (m.get("topic", "")) {
            case Protocol.TOPIC_INCIDENTS -> incidents.upsert(m);
            case Protocol.TOPIC_TEAMS -> {
                teams.upsert(m);
                refreshTeamChoice();
            }
            case Protocol.TOPIC_SUPPLIES -> supplies.upsert(m);
            case Protocol.TOPIC_STOCK -> stock.upsert(m);
            default -> { }
        }
    }

    private void onAlert(Message m) {
        Ui.onUi(() -> alerts.add(0, "[" + m.get("alertType") + "] " + m.get("text")));
    }

    private void refreshTeamChoice() {
        Object selected = teamChoice.getSelectedItem();
        teamChoice.removeAllItems();
        for (Message t : teams.rows()) {
            String label = t.get("id") + " (" + t.get("availability") + ")";
            teamChoice.addItem(label);
            if (selected != null && selected.toString().startsWith(t.get("id") + " ")) {
                teamChoice.setSelectedItem(label);
            }
        }
    }

    private void withIncident(java.util.function.Consumer<String> action) {
        Message m = Ui.selected(incidentTable, incidents);
        if (m == null) {
            Ui.info(this, "Select an incident first");
        } else {
            action.accept(m.get("id"));
        }
    }

    private void withSupply(java.util.function.Consumer<String> action) {
        Message m = Ui.selected(supplyTable, supplies);
        if (m == null) {
            Ui.info(this, "Select a supply request first");
        } else {
            action.accept(m.get("id"));
        }
    }

    /** Sends a privileged command over the TLS connection. */
    private void secure(Message req) {
        Ui.async(() -> client.send(req), reply -> log.log("ACK " + req.type() + ": " + reply.get("message")),
                ex -> {
                    log.log("DENIED " + req.type() + ": " + ex.getMessage());
                    Ui.error(this, ex);
                });
    }

    private void showTlsInfo(Socket s) throws IOException {
        if (s instanceof SSLSocket ssl) {
            SSLSession session = ssl.getSession();
            String text = "TLS: " + session.getProtocol() + " / " + session.getCipherSuite()
                    + "  peer " + session.getPeerPrincipal().getName().split(",")[0];
            Ui.onUi(() -> tlsInfo.setText(text));
            log.log("TLS handshake: " + session.getProtocol() + " " + session.getCipherSuite());
        }
    }
}
