package com.relieflink;
// OWNER: SHARED - entry point for every app

import com.relieflink.member1_resident.NetUtil;
import com.relieflink.member1_resident.ResidentApp;
import com.relieflink.member2_rescue.RescueTeamApp;
import com.relieflink.member3_coordinator.CoordinatorApp;
import com.relieflink.member4_inventory.ConcurrencyDemo;
import com.relieflink.member4_inventory.ReliefCenterApp;
import com.relieflink.member5_livehub.LiveBoardApp;
import com.relieflink.member5_livehub.Ui;
import com.relieflink.shared.ReliefServer;
import java.awt.Color;
import java.awt.GridLayout;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * Entry point for the jar.
 * <pre>
 *   java -jar relieflink.jar                      -> launcher window
 *   java -jar relieflink.jar all         [host]   -> server + every app as tabs in one window
 *   java -jar relieflink.jar server
 *   java -jar relieflink.jar resident    [host] [residentId]
 *   java -jar relieflink.jar rescue      [host] [teamId] [name]
 *   java -jar relieflink.jar coordinator [host]
 *   java -jar relieflink.jar center      [host]
 *   java -jar relieflink.jar board       [host] [boardName]
 *   java -jar relieflink.jar concurrency [host | local]
 * </pre>
 */
public class Launcher {

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0].toLowerCase() : "";
        String[] rest = args.length > 1 ? java.util.Arrays.copyOfRange(args, 1, args.length) : new String[0];
        switch (mode) {
            case "all", "one" -> AllInOneApp.main(rest);
            case "server" -> ReliefServer.main(rest);
            case "resident" -> ResidentApp.main(rest);
            case "rescue", "team" -> RescueTeamApp.main(rest);
            case "coordinator" -> CoordinatorApp.main(rest);
            case "center", "inventory" -> ReliefCenterApp.main(rest);
            case "board", "live" -> LiveBoardApp.main(rest);
            case "concurrency" -> ConcurrencyDemo.main(rest);
            default -> {
                Ui.lookAndFeel();
                SwingUtilities.invokeLater(Launcher::showLauncher);
            }
        }
    }

    private static ReliefServer embedded;

    private static void showLauncher() {
        JFrame f = new JFrame("ReliefLink Launcher");
        JTextField host = new JTextField("localhost");
        JPanel p = new JPanel(new GridLayout(0, 1, 6, 6));
        p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        p.add(Ui.banner("ReliefLink - Disaster Response & Relief", new Color(20, 60, 100)));
        p.add(new JLabel("Server host (localhost, LAN IP or hostname):"));
        p.add(host);

        JButton server = new JButton("Start server in this window's JVM");
        server.addActionListener(e -> {
            server.setEnabled(false);
            Ui.async(() -> {
                ReliefServer s = new ReliefServer();
                s.start();
                return s;
            }, s -> {
                embedded = s;
                server.setText("Server running (see console / logs)");
            }, ex -> {
                server.setEnabled(true);
                Ui.error(f, ex);
            });
        });
        p.add(server);
        p.add(button("All apps in ONE window (tabs)", () -> {
            f.dispose();
            AllInOneApp.main(new String[]{host.getText().trim()});
        }));
        p.add(button("1. Resident portal (RES-001)", () -> new ResidentApp(host.getText().trim(), "RES-001").setVisible(true)));
        p.add(button("2. Rescue team TEAM-A", () -> new RescueTeamApp(host.getText().trim(), "TEAM-A", "Alpha Boat Rescue").setVisible(true)));
        p.add(button("2. Rescue team TEAM-B", () -> new RescueTeamApp(host.getText().trim(), "TEAM-B", "Bravo Medical Unit").setVisible(true)));
        p.add(button("3. Coordinator console (TLS)", () -> CoordinatorApp.showLogin(host.getText().trim())));
        p.add(button("4. Relief center RC-GALLE", () -> new ReliefCenterApp(host.getText().trim()).setVisible(true)));
        p.add(button("5. Live board (NIO)", () -> new LiveBoardApp(host.getText().trim(),
                "BOARD-" + (System.currentTimeMillis() % 1000)).setVisible(true)));
        p.add(new JLabel("Lookup: " + NetUtil.describe("localhost")));

        f.setContentPane(p);
        f.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        f.pack();
        f.setLocationRelativeTo(null);
        f.setVisible(true);
        f.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                if (embedded != null) {
                    embedded.close();
                }
            }
        });
    }

    private static JButton button(String text, Runnable action) {
        JButton b = new JButton(text);
        b.addActionListener(e -> action.run());
        return b;
    }
}
