package me.cookie.kwrg.ratprotect;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static me.cookie.kwrg.ratprotect.AccessAudit.Method;

public final class AuditCheck {
    private AuditCheck() {}

    public static void run(boolean approved) {
        var methods = EnumSet.noneOf(Method.class);
        boolean injected = false;
        boolean directCaller = false;
        boolean reflectionCaller = false;
        boolean handleCaller = false;
        boolean outsiderCaller = false;
        boolean externalReflection = false;
        for (var event : RatProtect.AUDIT.snapshot()) {
            var source = event.mod();
            if (source == null) {
                if (event.external() && !event.allowed() && event.method() == Method.REFLECTION
                        && event.site().equals("User.getAccessToken")
                        && event.caller() != null && event.caller().startsWith("probe.CheckRatProtect#")
                        && event.location() != null && event.location().endsWith("probe.jar")) {
                    externalReflection = true;
                }
                continue;
            }
            if (source.id().equals("ratprotect_outsider")) {
                if (event.caller() != null && event.caller().startsWith("outsider.Outsider#check")) {
                    outsiderCaller = true;
                }
                continue;
            }
            if (!source.id().equals("ratprotect_probe")) continue;
            if (!source.version().equals("1.0.0") || !source.sha256().matches("[0-9a-f]{64}") || event.time() == null)
                throw new AssertionError("audit provenance");
            if (event.method() == Method.MIXIN) {
                if (event.allowed()) throw new AssertionError("merged code gained permission");
                if (event.caller() == null
                        || !event.caller().startsWith("probe.mixin.InjectedReadFixture#probe$checkInjectedPath")
                        || !event.caller().contains("net.minecraft.client.User")) {
                    throw new AssertionError("missing mixin caller precision: " + event.caller());
                }
                injected = true;
            }
            if (event.allowed() == approved && event.site().equals("User.getAccessToken")) {
                methods.add(event.method());
                if (event.caller() != null && event.caller().startsWith("probe.Probe#run")) {
                    if (event.method() == Method.DIRECT) directCaller = true;
                    if (event.method() == Method.REFLECTION) reflectionCaller = true;
                    if (event.method() == Method.METHOD_HANDLE) handleCaller = true;
                }
            }
        }
        if (!injected || !methods.containsAll(EnumSet.of(Method.DIRECT, Method.REFLECTION, Method.METHOD_HANDLE)))
            throw new AssertionError("missing access classification");
        if (!directCaller || !reflectionCaller || !handleCaller || !outsiderCaller)
            throw new AssertionError("missing exact caller method attribution");
        if (!externalReflection)
            throw new AssertionError("missing external reflection caller/jar location");
        if (methods.contains(Method.UNSAFE)) throw new AssertionError("speculative Unsafe attribution");

        checkModListSorting();

        var audit = new AccessAudit();
        IntStream.range(0, 700).parallel().forEach(i -> audit.record(null, Method.UNKNOWN, "fixture", false));
        if (audit.snapshot().size() != 256) throw new AssertionError("history bound");
    }

    private static void checkModListSorting() {
        var authZ = new ModSources.Identity("zeta_auth", "1.0.0", "a".repeat(64));
        var authA = new ModSources.Identity("alpha_auth", "1.0.0", "b".repeat(64));
        var blockedOld = new ModSources.Identity("beta_blocked", "1.0.0", "c".repeat(64));
        var blockedNew = new ModSources.Identity("omega_blocked", "1.0.0", "d".repeat(64));
        var otherA = new ModSources.Identity("aaa_other", "1.0.0", "e".repeat(64));
        var otherM = new ModSources.Identity("mmm_other", "1.0.0", "f".repeat(64));

        var t1 = Instant.ofEpochSecond(100);
        var t2 = Instant.ofEpochSecond(200);
        var history = List.of(
                new AccessAudit.Event(t2, blockedNew, Method.REFLECTION, "User.getAccessToken", "pkg.New#steal", "/new.jar", false, false),
                new AccessAudit.Event(t1, blockedOld, Method.DIRECT, "User.getAccessToken", "pkg.Old#steal", "/old.jar", false, false),
                new AccessAudit.Event(t2, authZ, Method.DIRECT, "User.getAccessToken", "pkg.Auth#ok", "/auth.jar", false, false)
        );
        var sorted = RatProtectScreen.sortModList(
                Set.of(authZ, authA),
                Set.of(authZ, authA, blockedOld, blockedNew, otherA, otherM),
                history
        );
        var ids = sorted.stream().map(e -> e.mod().id()).toList();
        var expected = List.of("alpha_auth", "zeta_auth", "omega_blocked", "beta_blocked", "aaa_other", "mmm_other");
        if (!ids.equals(expected)) {
            throw new AssertionError("unexpected mod list order: " + ids);
        }
        if (!sorted.get(0).pinned() || sorted.get(0).blocked()
                || !sorted.get(2).blocked() || sorted.get(2).pinned()
                || sorted.get(4).pinned() || sorted.get(4).blocked()) {
            throw new AssertionError("unexpected mod list flags");
        }
    }
}
