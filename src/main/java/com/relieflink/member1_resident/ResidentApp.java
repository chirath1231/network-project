package com.relieflink.member1_resident;
// OWNER: MEMBER 1 - Resident Portal & Incident Intake (TCP, InetAddress)

import com.relieflink.member5_livehub.EntityTableModel;
import com.relieflink.member5_livehub.LiveFeedClient;
import com.relieflink.member5_livehub.Ui;
import com.relieflink.shared.Protocol;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;

/**
 * Member 1 - Resident portal.
 * Report an incident and request supplies over TCP (Socket); every request gets an
 * acknowledgement with its server-assigned ID. "My requests" updates live via the NIO hub.
 */
public class ResidentApp extends JFrame {

    private final RequestClient client;
    private final String residentId;
    private final EntityTableModel incidents = new EntityTableModel(
            "id:ID", "incidentType:Type", "location:Location", "severity:Severity", "priority:Priority",
            "status:Status", "assignedTeam:Team");
    private final EntityTableModel supplies = new EntityTableModel(
            "id:ID", "item:Item", "quantity:Qty", "location:Location", "status:Status", "note:Note");
    private final Ui.LogPanel log = new Ui.LogPanel("Server acknowledgements");
    private final JLabel liveStatus = new JLabel("Live updates: connecting...");

    public static void main(String[] args) {
        String host = NetUtil.argOr(args, 0, "localhost");
        String resident = NetUtil.argOr(args, 1, "RES-001");
        Ui.lookAndFeel();
        SwingUtilities.invokeLater(() -> new ResidentApp(host, resident).setVisible(true));
    }

    public ResidentApp(String host, String residentId) {
        super("ReliefLink - Resident Portal (" + residentId + ")");
        this.residentId = residentId;
        this.client = RequestClient.tcp(host, Protocol.TCP_PORT);
        incidents.setFilter(m -> residentId.equals(m.get("residentId")));
        supplies.setFilter(m -> residentId.equals(m.get("residentId")));

        JPanel top = new JPanel(new BorderLayout());
        top.add(Ui.banner("Resident Portal  -  " + residentId, new Color(25, 100, 160)), BorderLayout.NORTH);
        JLabel addr = new JLabel("  Server " + NetUtil.describe(host) + "  TCP:" + Protocol.TCP_PORT
                + "  |  ");
        JPanel info = new JPanel(new FlowLayout(FlowLayout.LEFT));
        info.add(addr);
        info.add(liveStatus);
        top.add(info, BorderLayout.SOUTH);

        JPanel forms = new JPanel(new GridLayout(1, 2, 8, 0));
        forms.add(incidentForm());
        forms.add(supplyForm());

        JPanel tables = new JPanel(new GridLayout(2, 1));
        tables.add(Ui.scroll(Ui.table(incidents), "My incidents"));
        tables.add(Ui.scroll(Ui.table(supplies), "My supply requests"));

        JButton refresh = new JButton("Refresh over TCP");
        refresh.addActionListener(e -> refresh());
        JPanel center = new JPanel(new BorderLayout());
        center.add(tables);
        center.add(refresh, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, forms, center);
        split.setResizeWeight(0.35);

        add(top, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        add(log, BorderLayout.SOUTH);
        setSize(980, 760);
        setLocationByPlatform(true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        // Live updates (Member 5's hub): resident sees status changes without pressing Refresh.
        LiveFeedClient feed = new LiveFeedClient(host, Protocol.HUB_PORT, residentId, "incidents,supplies",
                m -> Ui.onUi(() -> onEvent(m)),
                up -> Ui.onUi(() -> liveStatus.setText(up ? "Live updates: connected (NIO)" : "Live updates: reconnecting...")))
                .start();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                feed.close();
                client.close();
            }
        });
        refresh();
    }

    private JComponent incidentForm() {
        JComboBox<Incident.Type> type = new JComboBox<>(Incident.Type.values());
        JTextField location = new JTextField("Galle");
        JComboBox<Incident.Severity> severity = new JComboBox<>(Incident.Severity.values());
        severity.setSelectedItem(Incident.Severity.CRITICAL);
        JSpinner people = new JSpinner(new SpinnerNumberModel(4, 0, 10000, 1));
        JTextArea description = new JTextArea("4 people trapped on a rooftop, water rising", 3, 20);
        description.setLineWrap(true);
        JButton submit = new JButton("Report incident");

        submit.addActionListener(e -> {
            Message req = Message.of(Protocol.INCIDENT_CREATE)
                    .put("residentId", residentId)
                    .put("incidentType", type.getSelectedItem())
                    .put("location", location.getText())
                    .put("severity", severity.getSelectedItem())
                    .put("people", people.getValue())
                    .put("description", description.getText());
            submit.setEnabled(false);
            Ui.async(() -> client.send(req), reply -> {
                submit.setEnabled(true);
                log.log("ACK " + reply.get("message") + "  (reqId " + reply.get("reqId") + ")");
                Ui.info(this, reply.get("message"));
                refresh();
            }, ex -> {
                submit.setEnabled(true);
                log.log("ERROR " + ex.getMessage());
                Ui.error(this, ex);
            });
        });

        JPanel p = Ui.form("Report an incident",
                new String[]{"Type", "Location", "Severity", "People affected", "Description"},
                new JComponent[]{type, location, severity, people, new javax.swing.JScrollPane(description)});
        p.add(submit, Ui.gbc(1, 5));
        return p;
    }

    private JComponent supplyForm() {
        JComboBox<SupplyRequest.Item> item = new JComboBox<>(SupplyRequest.Item.values());
        JSpinner qty = new JSpinner(new SpinnerNumberModel(10, 1, 1000, 1));
        JTextField location = new JTextField("Galle");
        JButton submit = new JButton("Request supplies");

        submit.addActionListener(e -> {
            Message req = Message.of(Protocol.SUPPLY_REQUEST)
                    .put("residentId", residentId)
                    .put("item", item.getSelectedItem())
                    .put("quantity", qty.getValue())
                    .put("location", location.getText());
            submit.setEnabled(false);
            Ui.async(() -> client.send(req), reply -> {
                submit.setEnabled(true);
                log.log("ACK " + reply.get("message") + "  (reqId " + reply.get("reqId") + ")");
                refresh();
            }, ex -> {
                submit.setEnabled(true);
                log.log("ERROR " + ex.getMessage());
                Ui.error(this, ex);
            });
        });

        JPanel p = Ui.form("Request relief supplies",
                new String[]{"Item", "Quantity", "Deliver to"},
                new JComponent[]{item, qty, location});
        p.add(submit, Ui.gbc(1, 3));
        return p;
    }

    private void refresh() {
        Message req = Message.of(Protocol.MY_REQUESTS).put("residentId", residentId);
        Ui.async(() -> client.send(req), reply -> {
            incidents.setAll(reply.getList("incidents"));
            supplies.setAll(reply.getList("supplies"));
        }, ex -> log.log("Cannot reach server: " + ex.getMessage()));
    }

    private void onEvent(Message m) {
        if (!Protocol.EVENT.equals(m.type())) {
            return;
        }
        String topic = m.get("topic", "");
        if (Protocol.TOPIC_INCIDENTS.equals(topic)) {
            incidents.upsert(m);
            if (!m.has("snapshot") && residentId.equals(m.get("residentId"))) {
                log.log("LIVE " + m.get("id") + " is now " + m.get("status")
                        + (m.get("assignedTeam", "").isEmpty() ? "" : " (team " + m.get("assignedTeam") + ")"));
            }
        } else if (Protocol.TOPIC_SUPPLIES.equals(topic)) {
            supplies.upsert(m);
            if (!m.has("snapshot") && residentId.equals(m.get("residentId"))) {
                log.log("LIVE " + m.get("id") + " is now " + m.get("status"));
            }
        }
    }
}
