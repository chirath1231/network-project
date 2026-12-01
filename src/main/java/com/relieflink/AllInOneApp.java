package com.relieflink;
// OWNER: SHARED - single-window mode that hosts every member's app in tabs

import com.relieflink.member1_resident.ResidentApp;
import com.relieflink.member2_rescue.RescueTeamApp;
import com.relieflink.member3_coordinator.CoordinatorApp;
import com.relieflink.member4_inventory.ReliefCenterApp;
import com.relieflink.member5_livehub.LiveBoardApp;
import com.relieflink.member5_livehub.Ui;
import com.relieflink.shared.Protocol;
import com.relieflink.shared.ReliefServer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Container;
import java.awt.FlowLayout;
import java.awt.event.WindowEvent;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * One window, one JVM: starts the server (unless one is already running on this machine)
 * and shows every client app as a tab.
 *
 * Each tab is still a real network client: it talks to the server over TCP, TLS, UDP and
 * NIO exactly as it does when run as a separate app. Only the windows are merged.
 *
 * Each member's app is a JFrame. We build it without showing it and move its content
 * pane into a tab. The hidden frame stays alive as the owner of its dialogs and of its
 * clean-up listener, which we fire ourselves when the window closes.
 */
public final class AllInOneApp {

    private final String host;
    private final JFrame frame = new JFrame("ReliefLink - All-in-one");
    private final JTabbedPane tabs = new JTabbedPane();
    private final JLabel serverInfo = new JLabel("Server: starting...");
    private final List<JFrame> hosted = new ArrayList<>();
    private ReliefServer embedded;
    private int residents;
    private int boards;

    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "localhost";
        Ui.lookAndFeel();
        SwingUtilities.invokeLater(() -> new AllInOneApp(host).show());
    }

    private AllInOneApp(String host) {
        this.host = host;
    }

    private void show() {
        JButton addResident = new JButton("+ Resident");
        addResident.addActionListener(e -> addResident());
        JButton addTeam = new JButton("+ Rescue team");
        addTeam.addActionListener(e -> addTeam());
        JButton addBoard = new JButton("+ Live board");
        addBoard.addActionListener(e -> addBoard());

        JPanel bar = new JPanel(new BorderLayout());
        bar.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        bar.add(serverInfo, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(addResident);
        buttons.add(addTeam);
        buttons.add(addBoard);
        bar.add(buttons, BorderLayout.EAST);

        frame.add(bar, BorderLayout.NORTH);
        frame.add(tabs, BorderLayout.CENTER);
        frame.setSize(1400, 900);
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });
        frame.setVisible(true);

        // The clients need the server's ports, so open the tabs once it is up.
        Ui.async(this::startServerIfNeeded, msg -> {
            serverInfo.setText(msg);
            openDefaultTabs();
        }, ex -> {
            serverInfo.setText("Server failed to start: " + ex.getMessage());
            serverInfo.setForeground(new Color(170, 30, 30));
            Ui.error(frame, ex);
        });
    }

    /** Runs off the Swing thread. Reuses a server that is already listening on this machine. */
    private String startServerIfNeeded() throws Exception {
        boolean local = host.equals("localhost") || host.equals("127.0.0.1");
        if (!local) {
            return "Server: using remote server at " + host;
        }
        if (isListening(Protocol.TCP_PORT)) {
            return "Server: already running on this machine (ports " + Protocol.TCP_PORT + ", "
                    + Protocol.HUB_PORT + ", " + Protocol.TLS_PORT + ") - using it";
        }
        ReliefServer s = new ReliefServer();
        s.start();
        embedded = s;
        return "Server: running inside this window (TCP " + Protocol.TCP_PORT + ", NIO " + Protocol.HUB_PORT
                + ", TLS " + Protocol.TLS_PORT + ", UDP " + Protocol.UDP_PORT + ")";
    }

    private static boolean isListening(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("localhost", port), 500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void openDefaultTabs() {
        addResident();
        addTab("Rescue TEAM-A", new RescueTeamApp(host, "TEAM-A", "Alpha Boat Rescue"));
        addTab("Rescue TEAM-B", new RescueTeamApp(host, "TEAM-B", "Bravo Medical Unit"));
        tabs.addTab("Coordinator", coordinatorTab());
        addTab("Relief center", new ReliefCenterApp(host));
        addBoard();
        tabs.setSelectedIndex(0);
    }

    private void addResident() {
        residents++;
        String id = String.format("RES-%03d", residents);
        addTab("Resident " + id, new ResidentApp(host, id));
    }

    private int extraTeams;

    private void addTeam() {
        extraTeams++;
        String id = "TEAM-" + (char) ('B' + extraTeams);
        addTab("Rescue " + id, new RescueTeamApp(host, id, "Extra Unit " + id));
    }

    private void addBoard() {
        boards++;
        addTab("Live board " + boards, new LiveBoardApp(host, "BOARD-" + boards));
    }

    /** Moves a member's (never shown) frame into a tab. */
    private void addTab(String title, JFrame app) {
        hosted.add(app);
        tabs.addTab(title, detach(app));
        tabs.setSelectedIndex(tabs.getTabCount() - 1);
    }

    private static Container detach(JFrame app) {
        Container content = app.getContentPane();
        app.setContentPane(new JPanel());
        return content;
    }

    /** Coordinator tab: a login form, replaced by the console after the TLS login succeeds. */
    private JComponent coordinatorTab() {
        JPanel holder = new JPanel(new BorderLayout());
        showCoordinatorLogin(holder);
        return holder;
    }

    private void showCoordinatorLogin(JPanel holder) {
        JTextField user = new JTextField("coordinator", 14);
        JPasswordField pass = new JPasswordField("relief123", 14);
        JButton login = new JButton("Log in over TLS");
        JPanel form = Ui.form("Coordinator login (TLS port " + Protocol.TLS_PORT + ")",
                new String[]{"Username", "Password"}, new JComponent[]{user, pass});
        form.add(new JLabel("<html><small>Demo accounts: coordinator/relief123 (allowed),<br>"
                + "viewer/view123 (logged in but NOT authorized)</small></html>"), Ui.gbc(1, 2));
        form.add(login, Ui.gbc(1, 3));

        login.addActionListener(e -> {
            login.setEnabled(false);
            login.setText("Connecting...");
            CoordinatorApp.login(host, user.getText().trim(), new String(pass.getPassword()), app -> {
                hosted.add(app);
                JButton logout = new JButton("Log out / switch user");
                logout.addActionListener(ev -> {
                    hosted.remove(app);
                    closeHosted(app);
                    showCoordinatorLogin(holder);
                });
                JPanel top = new JPanel(new FlowLayout(FlowLayout.RIGHT));
                top.add(logout);
                holder.removeAll();
                holder.add(top, BorderLayout.NORTH);
                holder.add(detach(app), BorderLayout.CENTER);
                holder.revalidate();
                holder.repaint();
            }, ex -> {
                login.setEnabled(true);
                login.setText("Log in over TLS");
                Ui.error(frame, ex);
            });
        });

        JPanel center = new JPanel(new java.awt.GridBagLayout());
        center.add(form);
        holder.removeAll();
        holder.add(center, BorderLayout.CENTER);
        holder.revalidate();
        holder.repaint();
    }

    /** The frames were never shown, so dispose() alone would not run their windowClosed clean-up. */
    private static void closeHosted(JFrame app) {
        app.dispatchEvent(new WindowEvent(app, WindowEvent.WINDOW_CLOSED));
        app.dispose();
    }

    private void shutdown() {
        for (JFrame app : hosted) {
            try {
                closeHosted(app);
            } catch (RuntimeException ignored) {
                // closing anyway
            }
        }
        if (embedded != null) {
            embedded.close();
        }
    }
}
