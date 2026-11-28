package com.relieflink.member2_rescue;
// OWNER: MEMBER 2 - Rescue Team Dispatch & Alerts (UDP)

import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.NetUtil;
import com.relieflink.member1_resident.RequestClient;
import com.relieflink.member5_livehub.Ui;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefException;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Toolkit;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Member 2 - Rescue team client.
 *
 * Urgent alerts and assignment offers arrive as UDP datagrams (fast, best-effort).
 * The authoritative assignment is always fetched over TCP (MY_ASSIGNMENT), and the app
 * also polls it every 5 seconds, so a lost datagram never loses an assignment.
 * Accept / reject / progress updates go over TCP because they must arrive reliably.
 */
public class RescueTeamApp extends JFrame {

    private final RequestClient client;
    private final String teamId;
    private final String teamName;
    private UdpAlertReceiver udp;

    private final DefaultListModel<String> alerts = new DefaultListModel<>();
    private final JLabel availability = new JLabel("OFFLINE");
    private final JTextArea offerText = new JTextArea(5, 30);
    private final JTextArea currentText = new JTextArea(5, 30);
    private final JButton accept = new JButton("Accept");
    private final JButton reject = new JButton("Reject");
    private final JButton enRoute = new JButton("En route");
    private final JButton inProgress = new JButton("In progress");
    private final JButton resolved = new JButton("Resolved");
    private final Ui.LogPanel log = new Ui.LogPanel("Activity (TCP replies)");
    private String offeredId;
    private String currentId;

    public static void main(String[] args) {
        String host = NetUtil.argOr(args, 0, "localhost");
        String team = NetUtil.argOr(args, 1, "TEAM-A");
        String name = NetUtil.argOr(args, 2, "TEAM-A".equals(team) ? "Alpha Boat Rescue"
                : "TEAM-B".equals(team) ? "Bravo Medical Unit" : team);
        Ui.lookAndFeel();
        SwingUtilities.invokeLater(() -> new RescueTeamApp(host, team, name).setVisible(true));
    }

    public RescueTeamApp(String host, String teamId, String teamName) {
        super("ReliefLink - Rescue Team " + teamId);
        this.teamId = teamId;
        this.teamName = teamName;
        this.client = RequestClient.tcp(host, Protocol.TCP_PORT);

        JPanel top = new JPanel(new BorderLayout());
        top.add(Ui.banner("Rescue Team  -  " + teamId + "  (" + teamName + ")", new Color(200, 90, 20)),
                BorderLayout.NORTH);
        JPanel statusBar = new JPanel(new GridLayout(1, 4, 6, 0));
        statusBar.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        availability.setFont(availability.getFont().deriveFont(Font.BOLD, 14f));
        JButton available = new JButton("Set AVAILABLE");
        JButton busy = new JButton("Set BUSY");
        JButton fetch = new JButton("Fetch assignment (TCP)");
        available.addActionListener(e -> setAvailability("AVAILABLE"));
        busy.addActionListener(e -> setAvailability("BUSY"));
        fetch.addActionListener(e -> fetchAssignment());
        statusBar.add(availability);
        statusBar.add(available);
        statusBar.add(busy);
        statusBar.add(fetch);
        top.add(statusBar, BorderLayout.CENTER);
        top.add(new JLabel("  Server " + NetUtil.describe(host) + "  TCP:" + Protocol.TCP_PORT
                + "  alerts via UDP"), BorderLayout.SOUTH);

        offerText.setEditable(false);
        currentText.setEditable(false);
        JPanel offer = new JPanel(new BorderLayout());
        offer.setBorder(BorderFactory.createTitledBorder("Assignment offer"));
        offer.add(new JScrollPane(offerText));
        JPanel offerButtons = new JPanel(new GridLayout(1, 2, 6, 0));
        offerButtons.add(accept);
        offerButtons.add(reject);
        offer.add(offerButtons, BorderLayout.SOUTH);

        JPanel current = new JPanel(new BorderLayout());
        current.setBorder(BorderFactory.createTitledBorder("Current rescue"));
        current.add(new JScrollPane(currentText));
        JPanel progress = new JPanel(new GridLayout(1, 3, 6, 0));
        progress.add(enRoute);
        progress.add(inProgress);
        progress.add(resolved);
        current.add(progress, BorderLayout.SOUTH);

        JPanel work = new JPanel(new GridLayout(2, 1, 0, 6));
        work.add(offer);
        work.add(current);

        JList<String> alertList = new JList<>(alerts);
        alertList.setForeground(new Color(170, 20, 20));
        JScrollPane alertScroll = new JScrollPane(alertList);
        alertScroll.setBorder(BorderFactory.createTitledBorder("Urgent alerts received over UDP"));

        JPanel center = new JPanel(new GridLayout(1, 2, 8, 0));
        center.add(work);
        center.add(alertScroll);

        accept.addActionListener(e -> respond(Protocol.ASSIGNMENT_ACCEPT));
        reject.addActionListener(e -> respond(Protocol.ASSIGNMENT_REJECT));
        enRoute.addActionListener(e -> progress("EN_ROUTE"));
        inProgress.addActionListener(e -> progress("IN_PROGRESS"));
        resolved.addActionListener(e -> progress("RESOLVED"));

        add(top, BorderLayout.NORTH);
        add(center, BorderLayout.CENTER);
        add(log, BorderLayout.SOUTH);
        setSize(1000, 680);
        setLocationByPlatform(true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        updateButtons();

        // TCP fallback: poll the authoritative assignment every 5 s in case a UDP alert was lost.
        Timer poll = new Timer(5000, e -> fetchAssignmentQuietly());
        poll.start();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                poll.stop();
                if (udp != null) {
                    udp.close();
                }
                client.close();
            }
        });
        register();
    }

    /** Opens the UDP socket, then tells the server its port over TCP. */
    private void register() {
        Ui.async(() -> {
            if (udp == null) {
                udp = new UdpAlertReceiver(teamId, this::onAlert);
            }
            return client.send(Message.of(Protocol.TEAM_REGISTER)
                    .put("teamId", teamId).put("name", teamName).put("udpPort", udp.port()));
        }, reply -> {
            log.log("ACK " + reply.get("message") + " - listening for UDP alerts on port " + udp.port());
            fetchAssignment();
        }, ex -> {
            log.log("Register failed: " + ex.getMessage() + " (retrying in 3 s)");
            new Timer(3000, e -> {
                ((Timer) e.getSource()).stop();
                register();
            }).start();
        });
    }

    /** Called on the UDP thread. The datagram is only a hint; details are fetched over TCP. */
    private void onAlert(Message m) {
        Ui.onUi(() -> {
            String line = "[" + m.get("alertType") + "] " + m.get("text");
            alerts.add(0, line);
            log.log("UDP alert " + m.get("alertId") + " received and ACKed");
            Toolkit.getDefaultToolkit().beep();
            if (Protocol.ASSIGNMENT_OFFER.equals(m.get("alertType"))
                    || "ASSIGNMENT_CANCELLED".equals(m.get("alertType"))) {
                fetchAssignment();
            }
        });
    }

    private void setAvailability(String a) {
        Ui.async(() -> client.send(Message.of(Protocol.TEAM_AVAILABLE).put("teamId", teamId).put("availability", a)),
                reply -> {
                    log.log("ACK " + reply.get("message"));
                    fetchAssignment();
                },
                ex -> {
                    log.log("ERROR " + ex.getMessage());
                    Ui.error(this, ex);
                });
    }

    private void respond(String type) {
        if (offeredId == null) {
            return;
        }
        String id = offeredId;
        Ui.async(() -> client.send(Message.of(type).put("teamId", teamId).put("incidentId", id)),
                reply -> {
                    log.log("ACK " + reply.get("message"));
                    fetchAssignment();
                },
                ex -> {
                    log.log("ERROR " + ex.getMessage());
                    Ui.error(this, ex);
                    fetchAssignment();
                });
    }

    private void progress(String status) {
        if (currentId == null) {
            return;
        }
        String id = currentId;
        Ui.async(() -> client.send(Message.of(Protocol.INCIDENT_STATUS)
                        .put("teamId", teamId).put("incidentId", id).put("status", status)),
                reply -> {
                    log.log("ACK " + reply.get("message"));
                    fetchAssignment();
                },
                ex -> {
                    log.log("ERROR " + ex.getMessage());
                    Ui.error(this, ex);
                });
    }

    private void fetchAssignment() {
        Ui.async(() -> client.send(Message.of(Protocol.MY_ASSIGNMENT).put("teamId", teamId)),
                this::showAssignment, ex -> log.log("Fetch failed: " + ex.getMessage()));
    }

    private void fetchAssignmentQuietly() {
        Ui.async(() -> client.send(Message.of(Protocol.MY_ASSIGNMENT).put("teamId", teamId)),
                reply -> {
                    String before = offeredId;
                    showAssignment(reply);
                    if (offeredId != null && !offeredId.equals(before)) {
                        log.log("Offer " + offeredId + " discovered by TCP poll (UDP alert may have been lost)");
                    }
                }, ex -> { });
    }

    private void showAssignment(Message reply) {
        availability.setText(teamId + ": " + reply.get("availability"));
        offeredId = null;
        currentId = null;
        offerText.setText("No pending offer.");
        currentText.setText("No active rescue.");
        try {
            if (reply.has("offer")) {
                Message inc = Message.decode(reply.get("offer"));
                offeredId = inc.get("id");
                offerText.setText(describe(inc));
            }
            if (reply.has("current")) {
                Message inc = Message.decode(reply.get("current"));
                currentId = inc.get("id");
                currentText.setText(describe(inc));
            }
        } catch (ReliefException e) {
            log.log("Bad assignment data: " + e.getMessage());
        }
        updateButtons();
    }

    private static String describe(Message inc) {
        return inc.get("id") + "  " + inc.get("incidentType") + "  [" + inc.get("status") + "]\n"
                + "Location: " + inc.get("location") + "\n"
                + "People: " + inc.get("people") + "   Priority: " + inc.get("priority") + "\n"
                + "Details: " + inc.get("description");
    }

    private void updateButtons() {
        accept.setEnabled(offeredId != null);
        reject.setEnabled(offeredId != null);
        enRoute.setEnabled(currentId != null);
        inProgress.setEnabled(currentId != null);
        resolved.setEnabled(currentId != null);
    }
}
