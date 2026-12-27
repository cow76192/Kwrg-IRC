package me.cookie.kwrg.ratprotect;

import net.fabricmc.loader.impl.FabricLoaderImpl;
import org.slf4j.LoggerFactory;

/** Run only after the vanilla option parser has consumed the launch arguments. */
public final class LaunchArguments {
    private LaunchArguments() {}

    public static void discardToken(String[] args) {
        for (int i = 0; i < args.length; i++) {
            if ("--accessToken".equals(args[i]) && i + 1 < args.length) {
                args[++i] = "";
            } else if (args[i].startsWith("--accessToken=")) {
                args[i] = "--accessToken=";
            }
        }
        try {
            // Loader 0.19 keeps a separate parsed copy, even after launch. The public API
            // returns a new array only. Drop these entries without fetching their values.
            var parsed = FabricLoaderImpl.INSTANCE.getGameProvider().getArguments();
            parsed.keys().removeIf(key -> key.equals("accessToken") || key.startsWith("accessToken="));
            // Some non-standard launches leave an inline option in Loader's read-only extras.
            if (parsed.getExtraArgs().stream().anyMatch(arg -> arg.startsWith("--accessToken="))) {
                LoggerFactory.getLogger("RatProtect").warn("[RatProtect] Fabric retained a read-only launch option");
            }
        } catch (RuntimeException | LinkageError ignored) {
            LoggerFactory.getLogger("RatProtect").warn("[RatProtect] Fabric launch argument cleanup unavailable");
        }
    }
}
