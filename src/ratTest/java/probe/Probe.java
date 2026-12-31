package probe;

import com.mojang.authlib.minecraft.MinecraftSessionService;
import me.cookie.kwrg.ratprotect.AuditCheck;
import me.cookie.kwrg.ratprotect.NoticeCheck;
import me.cookie.kwrg.ratprotect.ProtectedCredential;
import me.cookie.kwrg.util.AccountUtil;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.protocol.login.ClientboundHelloPacket;
import net.minecraft.server.Services;
import net.minecraft.util.Crypt;
import net.minecraft.util.Util;
import outsider.Outsider;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

public final class Probe {
    static final String TOKEN = "synthetic-ratprotect-test";
    public static final User USER = new User("Test", UUID.randomUUID(), TOKEN, Optional.empty(), Optional.empty());
    public static boolean injectionRejected;
    private static boolean joined;
    public static final CompletableFuture<Boolean> vanillaJoin = new CompletableFuture<>();
    private static volatile boolean vanillaAuthenticated;

    private static boolean approved;

    public static Runnable task(boolean approve, Function<Object, Object> unknown) {
        return () -> {
            try {
                run(approve, unknown);
            } catch (Throwable failure) {
                throw new AssertionError("synthetic check failed", failure);
            } finally {
                Util.shutdownExecutors();
            }
        };
    }

    private static void run(boolean approve, Function<Object, Object> unknown) throws Throwable {
        approved = approve;
        check(!AccountUtil.loginWithToken("   ").join().success(), "blank login rejected offline");
        check(!((ProtectedCredential.ClipboardAction) (Object) USER).kwrg$copyConfirmed(null),
                "clipboard action requires explicit confirmation");
        String expected = approve ? TOKEN : "";
        String session = approve ? "token:" + TOKEN + ":" + USER.getProfileId().toString().replace("-", "") : "";
        check(USER.getName().equals("Test"), "profile read");
        check(injectionRejected, "injected reader must not inherit User or the probe pin");
        check(USER.getAccessToken().equals(expected), "direct token");
        check(USER.getSessionId().equals(session), "direct session");
        check(User.class.getMethod("getAccessToken").invoke(USER).equals(expected), "reflection");
        check(User.class.getMethod("getSessionId").invoke(USER).equals(session), "reflective session");
        var handle = MethodHandles.lookup().findVirtual(User.class, "getAccessToken", MethodType.methodType(String.class));
        check(expected.equals((String) handle.invokeExact(USER)), "method handle");
        Supplier<String> reference = USER::getAccessToken;
        check(reference.get().equals(expected), "method reference");
        check(CompletableFuture.supplyAsync(reference).join().equals(expected), "async method reference");
        // Concurrent users must not share keys or return a previous account's token.
        User second = new User("Second", UUID.randomUUID(), "second-synthetic", Optional.empty(), Optional.empty());
        CompletableFuture.allOf(java.util.stream.IntStream.range(0, 16).mapToObj(i ->
                CompletableFuture.runAsync(() -> {
                    check(USER.getAccessToken().equals(expected), "concurrent first account");
                    check(second.getAccessToken().equals(approve ? "second-synthetic" : ""), "concurrent second account");
                })).toArray(CompletableFuture[]::new)).join();
        check("".equals(unknown.apply(USER)), "unknown helper cannot inherit caller pin");
        Outsider.check(USER, reference);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {});
        ClientTickEvents.END_CLIENT_TICK.register(client -> check(USER.getAccessToken().equals(expected), "tick dispatch"));
        ClientTickEvents.END_CLIENT_TICK.invoker().onEndTick(null);

        // An outer mod must not inherit the internal handshake helper’s privilege.
        var listener = new ClientHandshakePacketListenerImpl(null, null, null, null, false,
                Duration.ZERO, ignored -> {}, null, null);
        var authenticate = ClientHandshakePacketListenerImpl.class.getDeclaredMethod("authenticateServer", String.class);
        authenticate.setAccessible(true);
        check(authenticate.invoke(listener, "fake-server") == null && joined, "multiplayer handshake");
        // Exercise vanilla's real async login dispatch with an ephemeral test key pair. The
        // local service fixture verifies the arguments and stops before a packet can be sent.
        listener.handleHello(new ClientboundHelloPacket("", Crypt.generateKeyPair().getPublic().getEncoded(),
                new byte[]{1, 2, 3, 4}, true));
        check(vanillaJoin.get(10, TimeUnit.SECONDS), "vanilla async login");
        RealmsCheck.run(approve);
        StorageCheck.run();
        AuditCheck.run(approve);
        NoticeCheck.run();
        System.out.println("Synthetic checks passed: getters, reflection, fields, handles, Mixin, audit and notifications");
    }

    public static void finishSyntheticJoin() {
        vanillaJoin.complete(vanillaAuthenticated);
    }

    public static Services offlineServices() {
        var service = (MinecraftSessionService) Proxy.newProxyInstance(Probe.class.getClassLoader(),
                new Class<?>[]{MinecraftSessionService.class}, (proxy, method, args) -> {
                    check(method.getName().equals("joinServer") && USER.getProfileId().equals(args[0]), "joinServer profile");
                    if ("fake-server".equals(args[2])) {
                        check((approved ? TOKEN : "").equals(args[1]), "borrowed vanilla access");
                        joined = true;
                    } else {
                        vanillaAuthenticated = TOKEN.equals(args[1]);
                    }
                    return null;
                });
        return new Services(service, null, null, null, null);
    }

    static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }
}
