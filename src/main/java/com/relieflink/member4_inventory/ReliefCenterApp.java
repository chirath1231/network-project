package com.relieflink.member4_inventory;
// OWNER: MEMBER 4 - Relief Inventory & Concurrent Fulfillment (threads, locks)

import com.relieflink.member1_resident.Message;
import com.relieflink.member1_resident.NetUtil;
import com.relieflink.member1_resident.RequestClient;
import com.relieflink.member1_resident.SupplyRequest;
import com.relieflink.member2_rescue.UdpAlertReceiver;
import com.relieflink.member5_livehub.EntityTableModel;
import com.relieflink.member5_livehub.LiveFeedClient;
import com.relieflink.member5_livehub.Ui;
import com.relieflink.shared.Protocol;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;

/**
 * Member 4 - Distribution / relief center client.
 *
 * Shows stock and supply requests live, reserves stock for APPROVED requests, and marks
 * them DISPATCHED / DELIVERED. "Reserve ALL approved concurrently" sends one batch request;
 * the server runs every reservation in parallel on its ExecutorService so they genuinely
 * compete for the same stock - and stock never goes negative.
 */
public class ReliefCenterApp extends JFrame {

    private final RequestClient client;
    private final EntityTableModel stock = new EntityTableModel(
            "item:Item", "available:Available", "reserved:Reserved", "threshold:Low threshold", "low:LOW?");
    private final EntityTableModel supplies = new EntityTableModel(
            "id:ID", "residentId:Resident", "item:Item", "quantity:Qty", "location:Location", "status:Status", "note:Note");
    private final JTable supplyTable = Ui.table(supplies);
    private final DefaultListModel<String> alerts = new DefaultListModel<>();
    private final JLabel liveInfo = new JLabel("Live: connecting...");
    private final Ui.LogPanel log = new Ui.LogPanel("Fulfillment log");
    private UdpAlertReceiver udp;
    private final LiveFeedClient feed;

    public static void main(String[] args) {
        String host = NetUtil.argOr(args, 0, "localhost");
        Ui.lookAndFeel();
        SwingUtilities.invokeLater(() -> new ReliefCenterApp(host).setVisible(true));
    }

    public ReliefCenterApp(String host) {
        super("ReliefLink - Relief Center " + InventoryService.CENTER_ID);
        client = RequestClient.tcp(host, Protocol.TCP_PORT);

        JPanel top = new JPanel(new BorderLayout());
        top.add(Ui.banner("Relief Center  -  " + InventoryService.CENTER_ID, new Color(120, 60, 150)),
                BorderLayout.NORTH);
        JPanel info = new JPanel(new FlowLayout(FlowLayout.LEFT));
        info.add(new JLabel("Server " + NetUtil.describe(host) + "  TCP:" + Protocol.TCP_PORT + "  |  "));
        info.add(liveInfo);
        top.add(info, BorderLayout.SOUTH);

        JButton reserve = new JButton("Reserve selected");
        JButton reserveAll = new JButton("Reserve ALL approved concurrently");
        JButton dispatch = new JButton("Mark DISPATCHED");
        JButton deliver = new JButton("Mark DELIVERED");
        reserve.addActionListener(e -> withSupply(id -> send(Message.of(Protocol.STOCK_RESERVE).put("requestId", id))));
        reserveAll.addActionListener(e -> reserveAllApproved());
        dispatch.addActionListener(e -> withSupply(id -> send(Message.of(Protocol.SUPPLY_STATUS)
                .put("requestId", id).put("status", "DISPATCHED"))));
        deliver.addActionListener(e -> withSupply(id -> send(Message.of(Protocol.SUPPLY_STATUS)
                .put("requestId", id).put("status", "DELIVERED"))));
        JPanel supActions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        supActions.add(reserve);
        supActions.add(reserveAll);
        supActions.add(dispatch);
        supActions.add(deliver);
        JPanel supPanel = new JPanel(new BorderLayout());
        supPanel.add(Ui.scroll(supplyTable, "Supply requests (live) - coordinator must APPROVE before reserving"));
        supPanel.add(supActions, BorderLayout.SOUTH);

        JComboBox<SupplyRequest.Item> item = new JComboBox<>(SupplyRequest.Item.values());
        JSpinner qty = new JSpinner(new SpinnerNumberModel(10, 1, 10000, 1));
        JButton restock = new JButton("Restock");
        restock.addActionListener(e -> send(Message.of(Protocol.STOCK_ADD)
                .put("item", item.getSelectedItem()).put("quantity", qty.getValue())));
        JPanel stockActions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        stockActions.add(item);
        stockActions.add(qty);
        stockActions.add(restock);
        JPanel stockPanel = new JPanel(new BorderLayout());
        stockPanel.add(Ui.scroll(Ui.table(stock), "Stock (live)"));
        stockPanel.add(stockActions, BorderLayout.SOUTH);

        JList<String> alertList = new JList<>(alerts);
        alertList.setForeground(new Color(170, 20, 20));
        JScrollPane alertScroll = new JScrollPane(alertList);
        alertScroll.setBorder(BorderFactory.createTitledBorder("Shortage alerts (UDP)"));

        JPanel right = new JPanel(new GridLayout(2, 1));
        right.add(stockPanel);
        right.add(alertScroll);

        JPanel center = new JPanel(new BorderLayout(8, 0));
        center.add(supPanel);
        right.setPreferredSize(new java.awt.Dimension(380, 400));
        center.add(right, BorderLayout.EAST);

        add(top, BorderLayout.NORTH);
        add(center, BorderLayout.CENTER);
        add(log, BorderLayout.SOUTH);
        setSize(1200, 720);
        setLocationByPlatform(true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        feed = new LiveFeedClient(host, Protocol.HUB_PORT, InventoryService.CENTER_ID, "supplies,stock",
                m -> Ui.onUi(() -> onEvent(m)),
                up -> Ui.onUi(() -> liveInfo.setText(up ? "Live: connected (NIO hub)" : "Live: reconnecting...")))
                .start();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                feed.close();
                if (udp != null) {
                    udp.close();
                }
                client.close();
            }
        });
        registerAlerts();
    }

    private void registerAlerts() {
        Ui.async(() -> {
            udp = new UdpAlertReceiver(InventoryService.CENTER_ID,
                    m -> Ui.onUi(() -> alerts.add(0, "[" + m.get("alertType") + "] " + m.get("text"))));
            return client.send(Message.of(Protocol.ALERT_REGISTER).put("clientId", InventoryService.CENTER_ID)
                    .put("group", Protocol.GROUP_CENTERS).put("udpPort", udp.port()));
        }, reply -> log.log("ACK " + reply.get("message") + " (UDP port " + udp.port() + ")"),
           ex -> log.log("Alert registration failed: " + ex.getMessage()));
    }

    private void reserveAllApproved() {
        List<String> ids = new ArrayList<>();
        for (Message m : supplies.rows()) {
            if ("APPROVED".equals(m.get("status"))) {
                ids.add(m.get("id"));
            }
        }
        if (ids.isEmpty()) {
            Ui.info(this, "No APPROVED requests to reserve");
            return;
        }
        log.log("Submitting " + ids.size() + " competing reservations: " + ids);
        Ui.async(() -> client.send(Message.of(Protocol.STOCK_RESERVE_BATCH).put("requestIds", String.join(",", ids))),
                reply -> {
                    log.log("ACK " + reply.get("message"));
                    for (Message r : reply.getList("results")) {
                        log.log("  " + r.get("id") + " on " + r.get("thread") + ": "
                                + ("true".equals(r.get("ok")) ? "OK " : "FAILED ") + r.get("message"));
                    }
                },
                ex -> {
                    log.log("ERROR " + ex.getMessage());
                    Ui.error(this, ex);
                });
    }

    private void onEvent(Message m) {
        if (!Protocol.EVENT.equals(m.type())) {
            return;
        }
        if (Protocol.TOPIC_STOCK.equals(m.get("topic"))) {
            stock.upsert(m);
        } else if (Protocol.TOPIC_SUPPLIES.equals(m.get("topic"))) {
            supplies.upsert(m);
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

    private void send(Message req) {
        Ui.async(() -> client.send(req), reply -> log.log("ACK " + reply.get("message")),
                ex -> {
                    log.log("ERROR " + req.type() + ": " + ex.getMessage());
                    Ui.error(this, ex);
                });
    }
}
