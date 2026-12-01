package com.relieflink.member5_livehub;
// OWNER: MEMBER 5 - Real-Time Event Hub & NIO Dashboard (Selector, channels)

import com.relieflink.member1_resident.Message;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import javax.swing.table.AbstractTableModel;

/**
 * Swing table model holding entity messages keyed by their "id" field.
 * {@link #upsert(Message)} replaces an existing row or appends a new one, which is how
 * live updates from the NIO hub are applied without pressing Refresh.
 * Must only be used on the Swing event thread.
 */
public class EntityTableModel extends AbstractTableModel {

    private final String[] keys;
    private final String[] headers;
    private final List<Message> rows = new ArrayList<>();
    private Predicate<Message> filter = m -> true;

    /** columns: "key:Header" pairs, e.g. "id:ID", "status:Status". */
    public EntityTableModel(String... columns) {
        keys = new String[columns.length];
        headers = new String[columns.length];
        for (int i = 0; i < columns.length; i++) {
            String[] parts = columns[i].split(":", 2);
            keys[i] = parts[0];
            headers[i] = parts.length > 1 ? parts[1] : parts[0];
        }
    }

    public void setFilter(Predicate<Message> filter) {
        this.filter = filter;
    }

    public void upsert(Message m) {
        String id = m.get("id");
        if (id == null || !filter.test(m)) {
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            if (id.equals(rows.get(i).get("id"))) {
                rows.set(i, m);
                fireTableRowsUpdated(i, i);
                return;
            }
        }
        rows.add(m);
        fireTableRowsInserted(rows.size() - 1, rows.size() - 1);
    }

    public void setAll(List<Message> items) {
        rows.clear();
        for (Message m : items) {
            if (m.get("id") != null && filter.test(m)) {
                rows.add(m);
            }
        }
        fireTableDataChanged();
    }

    public void clear() {
        rows.clear();
        fireTableDataChanged();
    }

    public Message rowAt(int index) {
        return index >= 0 && index < rows.size() ? rows.get(index) : null;
    }

    public List<Message> rows() {
        return new ArrayList<>(rows);
    }

    public String keyAt(int column) {
        return keys[column];
    }

    @Override
    public int getRowCount() {
        return rows.size();
    }

    @Override
    public int getColumnCount() {
        return keys.length;
    }

    @Override
    public String getColumnName(int column) {
        return headers[column];
    }

    @Override
    public Object getValueAt(int row, int column) {
        return rows.get(row).get(keys[column], "");
    }
}
