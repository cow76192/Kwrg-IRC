package me.cookie.kwrg.ratprotect;

import me.cookie.kwrg.ratprotect.ModSources.Identity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Bounded metadata only. Neither arguments, stack traces nor exception messages enter the history. */
final class AccessAudit {
    enum Method { DIRECT, REFLECTION, METHOD_HANDLE, MIXIN, UNSAFE, UNKNOWN }
    record Event(Instant time, Identity mod, Method method, String site, boolean allowed) {}
    private record Key(Identity mod, Method method, String site, boolean allowed) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("RatProtect");
    private static final int LIMIT = 256;
    private final ArrayDeque<Event> history = new ArrayDeque<>();
    private final Map<Key, Long> logged = new LinkedHashMap<>();

    synchronized List<Event> snapshot() {
        return List.copyOf(history);
    }

    void record(Identity mod, Method method, String site, boolean allowed) {
        Event event = new Event(Instant.now(), mod, method, site, allowed);
        synchronized (this) {
            if (history.size() == LIMIT) history.removeLast();
            history.addFirst(event);
            long now = System.nanoTime();
            logged.values().removeIf(t -> now - t >= TimeUnit.MINUTES.toNanos(1));
            if (logged.size() >= LIMIT || logged.putIfAbsent(new Key(mod, method, site, allowed), now) != null) return;
        }
        LOGGER.atLevel(allowed ? Level.INFO : Level.WARN)
                .log("[RatProtect] {} {} {} method={} time={} jar-sha256={}",
                        allowed ? "ALLOWED" : "BLOCKED", mod == null ? "UNKNOWN" : mod.label(), site,
                        method, event.time(), mod == null ? "-" : mod.sha256());
    }
}
