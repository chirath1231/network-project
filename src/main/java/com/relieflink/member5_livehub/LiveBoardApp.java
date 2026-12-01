package com.relieflink.member5_livehub;
// OWNER: MEMBER 5 - Real-Time Event Hub & NIO Dashboard (Selector, channels)

import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.NetUtil;
import com.relieflink.shared.Protocol;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridLayout;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Member 5 - Live incident / stock board. Read-only: it only listens to the NIO hub.
 * Open two of these (on one or two laptops) and change something from another client -
 * both boards update at the same time without pressing Refresh.
 */
public class LiveBoardApp extends JFrame {

    private final EntityTableModel incidents = new EntityTableModel(
            "id:ID", "incidentType:Type", "location:Location", "priority:Priority", "status:Status", "assignedTeam:Team");
    private final EntityTableModel teams = new EntityTableModel(
            "id:Team", "name:Name", "availability:Availability", "assignedIncident:Working on");
    private final EntityTableModel supplies = new EntityTableModel(
            "id:ID", "item:Item", "quantity:Qty", "status:Status", "note:Note");
    private final EntityTableModel stock = new EntityTableModel(
            "item:Item", "available:Available", "reserved:Reserved", "low:LOW?");
    private final Ui.LogPanel ticker = new Ui.LogPanel("Live event ticker");
    private final JLabel status;
    private final AtomicInteger events = new AtomicInteger();
    private final LiveFeedClient feed;

    public static void main(String[] args) {
        String host = NetUtil.argOr(args, 0, "localhost");
        String name = NetUtil.argOr(args, 1, "BOARD-" + (System.currentTimeMillis() % 1000));
        Ui.lookAndFeel();
        SwingUtilities.invokeLater(() -> new LiveBoardApp(host, name).setVisible(true));
    }

    public LiveBoardApp(String host, String name) {
        super("ReliefLink - Live Board " + name);
        status = Ui.banner("Live Board " + name + "  -  connecting to " + host + ":" + Protocol.HUB_PORT + " ...",
                Color.GRAY);

        JPanel grid = new JPanel(new GridLayout(2, 2, 6, 6));
        grid.add(Ui.scroll(Ui.table(incidents), "Incidents"));
        grid.add(Ui.scroll(Ui.table(teams), "Rescue teams"));
        grid.add(Ui.scroll(Ui.table(supplies), "Supply requests"));
        grid.add(Ui.scroll(Ui.table(stock), "Stock"));

        add(status, BorderLayout.NORTH);
        add(grid, BorderLayout.CENTER);
        add(ticker, BorderLayout.SOUTH);
        setSize(1150, 760);
        setLocationByPlatform(true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        feed = new LiveFeedClient(host, Protocol.HUB_PORT, name, "all",
                m -> Ui.onUi(() -> onMessage(m)),
                up -> Ui.onUi(() -> {
                    status.setText("Live Board " + name + "  -  " + (up
                            ? "CONNECTED to NIO hub " + host + ":" + Protocol.HUB_PORT
                            : "DISCONNECTED - reconnecting every 2 s ..."));
                    status.setBackground(up ? new Color(20, 120, 60) : new Color(170, 30, 30));
                    if (!up) {
                        ticker.log("connection lost, retrying");
                    }
                }))
                .start();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                feed.close();
            }
        });
    }

    private void onMessage(Message m) {
        if (Protocol.SNAPSHOT_END.equals(m.type())) {
            ticker.log("snapshot received - now streaming live updates");
            return;
        }
        if (!Protocol.EVENT.equals(m.type())) {
            return;
        }
        boolean live = !m.has("snapshot");
        switch (m.get("topic", "")) {
            case Protocol.TOPIC_INCIDENTS -> {
                incidents.upsert(m);
                if (live) {
                    ticker.log(m.get("id") + " " + m.get("status") + " @ " + m.get("location")
                            + (m.get("assignedTeam", "").isEmpty() ? "" : " team " + m.get("assignedTeam")));
                }
            }
            case Protocol.TOPIC_TEAMS -> {
                teams.upsert(m);
                if (live) {
                    ticker.log(m.get("id") + " is " + m.get("availability"));
                }
            }
            case Protocol.TOPIC_SUPPLIES -> {
                supplies.upsert(m);
                if (live) {
                    ticker.log(m.get("id") + " " + m.get("quantity") + " " + m.get("item") + " " + m.get("status"));
                }
            }
            case Protocol.TOPIC_STOCK -> {
                stock.upsert(m);
                if (live) {
                    ticker.log("stock " + m.get("item") + " available " + m.get("available")
                            + ("true".equals(m.get("low")) ? "  ** LOW **" : ""));
                }
            }
            case Protocol.TOPIC_ALERTS -> ticker.log("ALERT " + m.get("text"));
            default -> { }
        }
        if (live) {
            events.incrementAndGet();
        }
    }
}
