package probe;

import com.mojang.realmsclient.client.FileUpload;
import com.mojang.realmsclient.client.RealmsClient;
import com.mojang.realmsclient.client.Request;
import com.mojang.realmsclient.client.UploadStatus;
import com.mojang.realmsclient.dto.UploadInfo;

import java.io.File;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.file.Files;

import static probe.Probe.TOKEN;
import static probe.Probe.USER;
import static probe.Probe.check;

public final class RealmsCheck {
    private static final String SESSION = "token:" + TOKEN + ":" + USER.getProfileId().toString().replace("-", "");
    private static boolean approved;

    // Both fixtures stop at request construction. Nothing connects, even on assertion failure.
    private static final class Finished extends RuntimeException {}

    public static final class Trial extends Request<Trial> {
        public Trial() {
            super("https://fixture.invalid/trial", 1, 1);
        }

        @Override public void cookie(String name, String value) {
            check("sid".equals(name) && (approved ? SESSION : "").equals(value), "vanilla Realms session");
            throw new Finished();
        }

        @Override protected Trial doConnect() {
            throw new AssertionError("no network");
        }
    }

    public static HttpRequest.Builder fakeBuilder(URI uri) {
        check("fixture.invalid".equals(uri.getHost()), "test upload destination");
        return (HttpRequest.Builder) Proxy.newProxyInstance(RealmsCheck.class.getClassLoader(),
                new Class<?>[]{HttpRequest.Builder.class}, (proxy, method, args) -> {
                    if (method.getName().equals("timeout")) return proxy;
                    check(method.getName().equals("setHeader") && "Cookie".equals(args[0]), "upload fixture");
                    check(((String) args[1]).contains(SESSION) == approved, "mod-originated Realms upload");
                    throw new Finished();
                });
    }

    static void run(boolean approve) throws Exception {
        approved = approve;
        var client = RealmsClient.getOrCreate(null);
        var session = RealmsClient.class.getDeclaredField("sessionId");
        check(session.trySetAccessible() && "".equals(session.get(client)), "Realms placeholder");
        try {
            client.trialAvailable();
            throw new AssertionError("missing trial fixture");
        } catch (Finished expected) {}

        File dummy = Files.writeString(Files.createTempFile("upload", ".test"), "offline").toFile();
        var info = new UploadInfo(true, "placeholder", URI.create("https://fixture.invalid/"));
        try (var upload = new FileUpload(dummy, 1L, 1, info, USER, "26.2", "dummy", new UploadStatus())) {
            var field = FileUpload.class.getDeclaredField("sessionId");
            check(field.trySetAccessible() && "".equals(field.get(upload)), "Realms upload placeholder");
            upload.startUpload();
            throw new AssertionError("missing upload fixture");
        } catch (Finished expected) {
        } finally {
            Files.deleteIfExists(dummy.toPath());
        }
    }
}
