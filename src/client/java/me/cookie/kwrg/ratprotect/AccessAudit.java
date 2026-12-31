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
    enum Method {
        DIRECT("直接调用"),
        REFLECTION("反射"),
        METHOD_HANDLE("方法句柄"),
        VAR_HANDLE("变量句柄"),
        MIXIN("Mixin注入"),
        UNSAFE("Unsafe"),
        AGENT("Java Agent/Attach"),
        DYNAMIC_PROXY("动态代理"),
        UNKNOWN("未知方式");

        private final String displayName;

        Method(String displayName) {
            this.displayName = displayName;
        }

        String displayName() {
            return displayName;
        }
    }

    record Event(
            Instant time,
            Identity mod,
            Method method,
            String site,
            String caller,
            String location,
            boolean external,
            boolean allowed
    ) {}

    private record Key(Identity mod, Method method, String site, String caller, String location, boolean allowed) {}

    private static final Logger LOGGER = LoggerFactory.getLogger("RatProtect");
    private static final int LIMIT = 256;
    private static final int CALLER_LIMIT = 256;
    private static final int LOCATION_LIMIT = 384;
    private final ArrayDeque<Event> history = new ArrayDeque<>();
    private final Map<Key, Long> logged = new LinkedHashMap<>();

    synchronized List<Event> snapshot() {
        return List.copyOf(history);
    }

    void record(Identity mod, Method method, String site, boolean allowed) {
        record(mod, method, site, null, null, false, allowed);
    }

    void record(Identity mod, Method method, String site, String caller, String location, boolean external, boolean allowed) {
        String safeCaller = sanitize(caller, CALLER_LIMIT);
        String safeLocation = sanitize(location, LOCATION_LIMIT);
        Event event = new Event(Instant.now(), mod, method, site, safeCaller, safeLocation, external, allowed);
        synchronized (this) {
            if (history.size() == LIMIT) history.removeLast();
            history.addFirst(event);
            long now = System.nanoTime();
            logged.values().removeIf(t -> now - t >= TimeUnit.MINUTES.toNanos(1));
            var key = new Key(mod, method, site, safeCaller, safeLocation, allowed);
            if (logged.size() >= LIMIT || logged.putIfAbsent(key, now) != null) return;
        }
        LOGGER.atLevel(allowed ? Level.INFO : Level.WARN)
                .log("[RatProtect] {} {} {} method={} caller={} location={} time={} jar-sha256={}",
                        allowed ? "ALLOWED" : "BLOCKED",
                        mod == null ? (external ? "EXTERNAL" : "UNKNOWN") : mod.label(),
                        site,
                        method,
                        safeCaller == null ? "-" : safeCaller,
                        safeLocation == null ? "-" : safeLocation,
                        event.time(),
                        mod == null ? "-" : mod.sha256());
    }

    private static String sanitize(String value, int maxLen) {
        if (value == null || value.isBlank()) return null;
        StringBuilder sb = new StringBuilder(Math.min(value.length(), maxLen));
        for (int i = 0; i < value.length() && sb.length() < maxLen; i++) {
            char c = value.charAt(i);
            if (c >= 0x20 && c != 0x7F) sb.append(c);
            else if (c == '\t' || c == '\r' || c == '\n') sb.append(' ');
        }
        String result = sb.toString().strip();
        return result.isEmpty() ? null : result;
    }
}
