package me.cookie.kwrg.ratprotect;

import java.util.EnumSet;
import java.util.stream.IntStream;

import static me.cookie.kwrg.ratprotect.AccessAudit.Method;

public final class AuditCheck {
    private AuditCheck() {}

    public static void run(boolean approved) {
        var methods = EnumSet.noneOf(Method.class);
        boolean injected = false;
        for (var event : RatProtect.AUDIT.snapshot()) {
            var source = event.mod();
            if (source == null || !source.id().equals("ratprotect_probe")) continue;
            if (!source.version().equals("1.0.0") || !source.sha256().matches("[0-9a-f]{64}") || event.time() == null)
                throw new AssertionError("audit provenance");
            if (event.method() == Method.MIXIN) {
                if (event.allowed()) throw new AssertionError("merged code gained permission");
                injected = true;
            }
            if (event.allowed() == approved && event.site().equals("User.getAccessToken")) methods.add(event.method());
        }
        if (!injected || !methods.containsAll(EnumSet.of(Method.DIRECT, Method.REFLECTION, Method.METHOD_HANDLE)))
            throw new AssertionError("missing access classification");
        if (methods.contains(Method.UNSAFE)) throw new AssertionError("speculative Unsafe attribution");

        var audit = new AccessAudit();
        IntStream.range(0, 700).parallel().forEach(i -> audit.record(null, Method.UNKNOWN, "fixture", false));
        if (audit.snapshot().size() != 256) throw new AssertionError("history bound");
    }
}
