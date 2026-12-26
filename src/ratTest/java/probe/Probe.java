package probe;

import com.mojang.authlib.minecraft.MinecraftSessionService;
import com.mojang.realmsclient.client.FileUpload;
import me.cookie.kwrg.ratprotect.NoticeCheck;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.server.Services;
import outsider.Outsider;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

public final class Probe {
    private static final String TOKEN = "synthetic-ratprotect-test";
    public static final User USER = new User("Test", UUID.randomUUID(), TOKEN, Optional.empty(), Optional.empty());
    private static boolean joined;

    public static void run(boolean approve, Function<Object, Object> unknown) throws Throwable {
        String expected = approve ? TOKEN : "";
        String session = approve ? "token:" + TOKEN + ":" + USER.getProfileId().toString().replace("-", "") : "";
        check(USER.getName().equals("Test"), "profile read");
        check(USER.getAccessToken().equals(expected), "direct token");
        check(USER.getSessionId().equals(session), "direct session");
        check(User.class.getMethod("getAccessToken").invoke(USER).equals(expected), "reflection");
        check(User.class.getMethod("getSessionId").invoke(USER).equals(session), "reflective session");
        var handle = MethodHandles.lookup().findVirtual(User.class, "getAccessToken", MethodType.methodType(String.class));
        check(expected.equals((String) handle.invokeExact(USER)), "method handle");
        Supplier<String> reference = USER::getAccessToken;
        check(reference.get().equals(expected), "method reference");
        check(CompletableFuture.supplyAsync(reference).join().equals(expected), "async method reference");
        check("".equals(unknown.apply(USER)), "unknown helper cannot inherit caller pin");
        Outsider.check(USER, reference);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {});
        ClientTickEvents.END_CLIENT_TICK.register(client -> check(USER.getAccessToken().equals(expected), "tick dispatch"));
        ClientTickEvents.END_CLIENT_TICK.invoker().onEndTick(null);

        // Exercise the original game code even when the initiating mod is denied.
        var listener = new ClientHandshakePacketListenerImpl(null, null, null, null, false,
                Duration.ZERO, ignored -> {}, null, null);
        var authenticate = ClientHandshakePacketListenerImpl.class.getDeclaredMethod("authenticateServer", String.class);
        authenticate.setAccessible(true);
        check(authenticate.invoke(listener, "fake-server") == null && joined, "multiplayer handshake");
        try (var upload = new FileUpload(null, 1L, 1, null, USER, "26.2", "dummy", null)) {
            var sessionId = FileUpload.class.getDeclaredField("sessionId");
            sessionId.setAccessible(true);
            check(((String) sessionId.get(upload)).contains(TOKEN), "Realms session");
        }
        NoticeCheck.run();
    }

    public static Services offlineServices() {
        var service = (MinecraftSessionService) Proxy.newProxyInstance(Probe.class.getClassLoader(),
                new Class<?>[]{MinecraftSessionService.class}, (proxy, method, args) -> {
                    check(method.getName().equals("joinServer") && USER.getProfileId().equals(args[0])
                            && TOKEN.equals(args[1]) && "fake-server".equals(args[2]), "joinServer arguments");
                    joined = true;
                    return null;
                });
        return new Services(service, null, null, null, null);
    }

    private static void check(boolean result, String label) {
        if (!result) throw new AssertionError(label);
    }
}
