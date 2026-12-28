package probe;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.function.Function;

/** Boot Knot and the packaged mods without a window, game account, or online service. */
public final class CheckRatProtect {
    public static void main(String[] args) throws Exception {
        if (!Files.isRegularFile(Path.of(".synthetic-check")) || Files.exists(Path.of("options.txt"))) {
            throw new IllegalStateException("The test launcher requires a dedicated offline working directory");
        }
        System.setProperty("ratprotect.synthetic", "true");
        boolean approve = Boolean.parseBoolean(args[0]);
        Path jar = Path.of(CheckRatProtect.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar)));
        Path config = Files.createDirectories(Path.of("config/kwrg")).resolve("ratprotect.allowlist");
        Files.writeString(config, approve ? "ratprotect_probe 1.0.0 " + hash + "\n"
                : "ratprotect_probe 2.0.0 " + hash + "\nratprotect_probe 1.0.0 " + "0".repeat(64)
                + "\nother_mod 1.0.0 " + hash + "\nratprotect_probe\n");

        ClassLoader loader = new Knot(EnvType.CLIENT).init(new String[]{"--accessToken", "synthetic-launch-only", "--version", "26.2"});
        // This callback lives on the launcher's system class loader, outside Fabric's mod roots.
        Function<Object, Object> unknown = user -> {
            try {
                return user.getClass().getMethod("getAccessToken").invoke(user);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        };
        Runnable task = (Runnable) loader.loadClass("probe.Probe").getMethod("task", boolean.class, Function.class).invoke(null, approve, unknown);
        var test = new java.util.concurrent.FutureTask<Void>(task, null);
        Thread.ofPlatform().name("synthetic-game").start(test);
        test.get();

        System.out.println("RatProtect Fabric check passed, approved=" + approve);
    }
}
