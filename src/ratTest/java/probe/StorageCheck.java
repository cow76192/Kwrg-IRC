package probe;

import com.mojang.authlib.Environment;
import com.mojang.authlib.minecraft.client.MinecraftClient;
import com.mojang.authlib.yggdrasil.YggdrasilUserApiService;
import me.cookie.kwrg.ratprotect.LaunchArguments;
import me.cookie.kwrg.ratprotect.ProtectedCredential;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.minecraft.client.User;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.util.Objects;
import java.util.function.Function;

import static probe.Probe.TOKEN;
import static probe.Probe.USER;
import static probe.Probe.check;

/** Only synthetic objects created by this test, with an in-memory transport. */
public final class StorageCheck {
    private static int requests;

    static void run() throws Exception {
        var parsed = FabricLoaderImpl.INSTANCE.getGameProvider().getArguments();
        check(parsed.containsKey("accessToken"), "synthetic launch option");
        String[] args = {"--accessToken", TOKEN, "--version", "26.2", "--accessToken=" + TOKEN};
        LaunchArguments.discardToken(args);
        check(!parsed.containsKey("accessToken") && parsed.containsKey("version"), "Fabric launch cleanup");
        check(args[1].isEmpty() && args[3].equals("26.2") && args[4].equals("--accessToken="), "game launch cleanup");

        var accessToken = User.class.getDeclaredField("accessToken");
        check(accessToken.trySetAccessible() && "".equals(accessToken.get(USER)), "User placeholder");
        checkHandle();
        RecordCheck.run();
        var authenticated = new MinecraftClient(TOKEN, Proxy.NO_PROXY);
        var anonymous = MinecraftClient.unauthenticated(Proxy.NO_PROXY);
        var authField = MinecraftClient.class.getDeclaredField("accessToken");
        check(authField.trySetAccessible() && "".equals(authField.get(authenticated)), "authlib placeholder");
        check(authField.get(anonymous) == null, "anonymous client");
        String host = "https://fixture.invalid";
        authenticated.get(URI.create(host + "/test").toURL(), Void.class);
        anonymous.get(URI.create(host + "/anonymous").toURL(), Void.class);
        var env = new Environment(host, host, host, "offline");
        new YggdrasilUserApiService(TOKEN, Proxy.NO_PROXY, env).getKeyPair();
        check(requests == 3, "authlib request count");
    }

    @SuppressWarnings("unchecked")
    private static void checkHandle() throws Exception {
        Object owner = new Object();
        var credential = new ProtectedCredential(owner, TOKEN);
        check(credential.forUse(owner).isEmpty(), "no direct bridge access");
        var bridge = ProtectedCredential.class.getMethod("forUse", Object.class);
        check("".equals(bridge.invoke(credential, owner)), "no reflective bridge access");

        var field = ProtectedCredential.class.getDeclaredField("sealed");
        check(field.trySetAccessible(), "test handle fixture");
        var handle = (Function<Object, Object>) field.get(credential);
        Class<?> type = handle.getClass();
        check(type.isRecord() && type.getModule().isNamed()
                && !type.getModule().isOpen(type.getPackageName(), StorageCheck.class.getModule()), "module boundary");
        for (var member : type.getDeclaredFields()) {
            check(!member.trySetAccessible(), "private state cannot be opened");
        }
        check("[sealed]".equals(handle.toString()), "redacted representation");
        check("".equals(handle.apply(owner)), "no direct handle access");
    }

    public static URLConnection fakeConnection(URL target) {
        check("fixture.invalid".equals(target.getHost()), "test authlib destination");
        String expected = "/anonymous".equals(target.getPath()) ? null : "Bearer " + TOKEN;
        return new HttpURLConnection(target) {
            @Override public void connect() { throw new AssertionError("no network"); }
            @Override public void disconnect() {}
            @Override public boolean usingProxy() { return false; }
            @Override public int getResponseCode() {
                check(Objects.equals(expected, getRequestProperty("Authorization")), "authlib header");
                requests++;
                return HTTP_OK;
            }
            @Override public InputStream getInputStream() { return InputStream.nullInputStream(); }
            @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
        };
    }
}
