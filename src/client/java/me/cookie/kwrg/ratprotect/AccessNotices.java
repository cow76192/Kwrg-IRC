package me.cookie.kwrg.ratprotect;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;

/** Shared by startup, network and client threads. Holds only public mod metadata. */
final class AccessNotices {
    private static final int CAPACITY = 64;
    private static final long COOLDOWN = Duration.ofMinutes(1).toNanos();
    private static final long INTERVAL = Duration.ofMillis(1500).toNanos();

    record Notice(ModSources.Identity mod, boolean allowed) {
        String label() {
            return mod == null ? "未知来源" : mod.label();
        }
    }

    private final LinkedHashSet<Notice> pending = new LinkedHashSet<>();
    private final Map<Notice, Long> recent = new LinkedHashMap<>();
    private Long lastDelivery;

    synchronized boolean offer(Notice notice, long now) {
        recent.values().removeIf(time -> now - time >= COOLDOWN);
        if (recent.containsKey(notice) || pending.contains(notice)) return false;
        if (recent.size() >= CAPACITY || pending.size() >= CAPACITY) return false;
        recent.put(notice, now);
        pending.add(notice);
        return true;
    }

    synchronized Notice poll(boolean ready, long now) {
        if (!ready || pending.isEmpty() || lastDelivery != null && now - lastDelivery < INTERVAL) return null;
        lastDelivery = now;
        return pending.removeFirst();
    }
}
