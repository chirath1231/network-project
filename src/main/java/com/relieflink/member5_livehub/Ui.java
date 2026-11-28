package com.relieflink.member5_livehub;
// OWNER: MEMBER 5 - Real-Time Event Hub & NIO Dashboard (Selector, channels)

import com.relieflink.member1_resident.Message;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableCellRenderer;

/** Small Swing helpers shared by all client apps. */
public final class Ui {

    /** Network calls never run on the Swing thread; they run here. */
    private static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ui-io");
        t.setDaemon(true);
        return t;
    });

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static final Set<String> RED = Set.of("CRITICAL", "true", "REJECTED", "OFFLINE");
    private static final Set<String> ORANGE = Set.of("HIGH", "PENDING", "ASSIGNED", "BUSY", "RESERVING");
    private static final Set<String> GREEN = Set.of("AVAILABLE", "RESOLVED", "CLOSED", "DELIVERED", "false");
    private static final Set<String> BLUE = Set.of("VERIFIED", "ACCEPTED", "EN_ROUTE", "IN_PROGRESS",
            "APPROVED", "RESERVED", "DISPATCHED");

    private Ui() {
    }

    public static void lookAndFeel() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // default look and feel is fine
        }
    }

    /** Runs a network task in the background and delivers the result on the Swing thread. */
    public static <T> void async(Callable<T> task, Consumer<T> onSuccess, Consumer<Exception> onError) {
        IO.submit(() -> {
            try {
                T result = task.call();
                SwingUtilities.invokeLater(() -> onSuccess.accept(result));
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> onError.accept(e));
            }
        });
    }

    public static void onUi(Runnable r) {
        if (SwingUtilities.isEventDispatchThread()) {
            r.run();
        } else {
            SwingUtilities.invokeLater(r);
        }
    }

    public static JTable table(EntityTableModel model) {
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.setRowHeight(22);
        table.setDefaultRenderer(Object.class, new StatusRenderer());
        return table;
    }

    public static JScrollPane scroll(JComponent c, String title) {
        JScrollPane sp = new JScrollPane(c);
        if (title != null) {
            sp.setBorder(BorderFactory.createTitledBorder(title));
        }
        return sp;
    }

    public static Message selected(JTable table, EntityTableModel model) {
        int row = table.getSelectedRow();
        return row < 0 ? null : model.rowAt(table.convertRowIndexToModel(row));
    }

    public static void error(Component parent, Exception e) {
        String msg = e.getMessage() == null ? e.toString() : e.getMessage();
        JOptionPane.showMessageDialog(parent, msg, "ReliefLink", JOptionPane.ERROR_MESSAGE);
    }

    public static void info(Component parent, String msg) {
        JOptionPane.showMessageDialog(parent, msg, "ReliefLink", JOptionPane.INFORMATION_MESSAGE);
    }

    public static JLabel banner(String text, Color color) {
        JLabel l = new JLabel(text);
        l.setOpaque(true);
        l.setBackground(color);
        l.setForeground(Color.WHITE);
        l.setFont(l.getFont().deriveFont(Font.BOLD, 16f));
        l.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        return l;
    }

    /** Two-column label/field form inside a titled border. */
    public static JPanel form(String title, String[] labels, JComponent[] fields) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createTitledBorder(title));
        for (int i = 0; i < labels.length; i++) {
            p.add(new JLabel(labels[i]), gbc(0, i));
            GridBagConstraints c = gbc(1, i);
            c.fill = GridBagConstraints.HORIZONTAL;
            c.weightx = 1;
            p.add(fields[i], c);
        }
        return p;
    }

    public static GridBagConstraints gbc(int x, int y) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.insets = new Insets(3, 6, 3, 6);
        c.anchor = GridBagConstraints.WEST;
        return c;
    }

    /** Colors status-like cells so changes are easy to spot during the demo. */
    static final class StatusRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (isSelected) {
                return c;
            }
            String key = ((EntityTableModel) table.getModel()).keyAt(table.convertColumnIndexToModel(column));
            String v = String.valueOf(value);
            Color fg = Color.BLACK;
            if (Set.of("status", "severity", "priority", "availability", "low").contains(key)) {
                if (RED.contains(v)) {
                    fg = new Color(190, 20, 20);
                } else if (ORANGE.contains(v)) {
                    fg = new Color(200, 110, 0);
                } else if (GREEN.contains(v)) {
                    fg = new Color(20, 130, 40);
                } else if (BLUE.contains(v)) {
                    fg = new Color(20, 70, 180);
                }
            }
            c.setForeground(fg);
            return c;
        }
    }

    /** Scrolling, timestamped activity log. */
    public static final class LogPanel extends JPanel {
        private final JTextArea area = new JTextArea();

        public LogPanel(String title) {
            super(new BorderLayout());
            area.setEditable(false);
            area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            area.setLineWrap(true);
            JScrollPane sp = new JScrollPane(area);
            sp.setPreferredSize(new Dimension(400, 140));
            sp.setBorder(BorderFactory.createTitledBorder(title));
            add(sp);
        }

        public void log(String text) {
            onUi(() -> {
                area.append("[" + LocalTime.now().format(TIME) + "] " + text + "\n");
                area.setCaretPosition(area.getDocument().getLength());
            });
        }
    }
}
