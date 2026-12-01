package com.relieflink.shared;
// OWNER: SHARED - integration layer (all members; Member 5 leads integration)

import com.relieflink.member1_resident.Message;

/**
 * How business logic tells the outside world that something changed.
 * <ul>
 *   <li>{@link #entityChanged} - reliable state update pushed to dashboards over the NIO hub (TCP).</li>
 *   <li>{@link #alert} - best-effort UDP notification. Never the source of truth.</li>
 * </ul>
 */
public interface Notifier {

    void entityChanged(String topic, Message entity);

    /**
     * @param group    alert group (Protocol.GROUP_*), used when targetId is null
     * @param targetId specific subscriber id (e.g. TEAM-A) or null for the whole group
     */
    void alert(String group, String targetId, String alertType, String text, Message details);

    Notifier NONE = new Notifier() {
        @Override
        public void entityChanged(String topic, Message entity) {
        }

        @Override
        public void alert(String group, String targetId, String alertType, String text, Message details) {
        }
    };
}
