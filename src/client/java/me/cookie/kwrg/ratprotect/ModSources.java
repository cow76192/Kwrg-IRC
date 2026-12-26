package me.cookie.kwrg.ratprotect;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Match a loaded class to a unique Fabric root. Never infer ownership from a package name. */
final class ModSources {
    record Identity(String id, String version, String sha256) {
        String label() {
            return id + "@" + version;
        }
    }

    private final Map<Path, ModContainer> owners = new HashMap<>();
    private final Map<Path, Identity> identities = new ConcurrentHashMap<>();
    private final Set<Identity> pins;
    private final ClassValue<Identity> classes = new ClassValue<>() {
        @Override
        protected Identity computeValue(Class<?> type) {
            if (type.getClassLoader() != ModSources.class.getClassLoader()) return null;
            try {
                var source = type.getProtectionDomain().getCodeSource();
                if (source == null || source.getLocation() == null) return null;
                Path path = file(source.getLocation().toURI());
                ModContainer owner = owners.get(path);
                if (owner == null) return null;
                return identities.computeIfAbsent(path, jar -> identify(owner, jar));
            } catch (IOException | URISyntaxException | RuntimeException ignored) {
                return null;
            }
        }
    };

    ModSources(FabricLoader loader) {
        pins = readPins(loader.getConfigDir().resolve("kwrg/ratprotect.allowlist"));
        for (ModContainer mod : loader.getAllMods()) {
            if ("builtin".equals(mod.getMetadata().getType())) continue;
            try {
                for (Path root : mod.getRootPaths()) {
                    Path path = file(root.toUri());
                    if (owners.containsKey(path) && owners.get(path) != mod) {
                        owners.put(path, null); // Shared roots cannot identify a mod.
                    } else {
                        owners.put(path, mod);
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // Missing or unsupported roots cannot confer access.
            }
        }
    }

    private static Path file(URI uri) throws IOException {
        // Fabric exposes ZIP filesystem roots, while Knot's CodeSource points at the JAR.
        if ("jar".equals(uri.getScheme())) {
            String inner = uri.getRawSchemeSpecificPart();
            if (!inner.endsWith("!/")) throw new IOException();
            uri = URI.create(inner.substring(0, inner.length() - 2));
        }
        if (!"file".equals(uri.getScheme())) throw new IOException();
        return Path.of(uri).toRealPath();
    }

    Identity owner(Class<?> type) {
        return classes.get(type);
    }

    boolean approved(Identity identity) {
        return pins.contains(identity);
    }

    private static Identity identify(ModContainer mod, Path path) {
        var metadata = mod.getMetadata();
        String id = metadata.getId();
        String version = metadata.getVersion().getFriendlyString();
        if (!id.matches("[a-z][a-z0-9_-]{1,63}")) return null;
        if (!version.matches("[A-Za-z0-9._+-]{1,96}")) return new Identity(id, "?", "-");

        if (Files.isRegularFile(path)) {
            try (var stream = new DigestInputStream(Files.newInputStream(path), MessageDigest.getInstance("SHA-256"))) {
                stream.transferTo(OutputStream.nullOutputStream());
                return new Identity(id, version, HexFormat.of().formatHex(stream.getMessageDigest().digest()));
            } catch (IOException | NoSuchAlgorithmException ignored) {
                // An unreadable JAR, like a development directory, can be named but never pinned.
            }
        }
        return new Identity(id, version, "-");
    }

    static Set<Identity> readPins(Path path) {
        if (Files.notExists(path)) return Set.of();
        Set<Identity> result = new HashSet<>();
        boolean malformed = false;
        try (var lines = Files.newBufferedReader(path)) {
            for (String line; (line = lines.readLine()) != null; ) {
                line = line.strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] fields = line.split("\\s+");
                if (fields.length != 3 || !fields[0].matches("[a-z][a-z0-9_-]{1,63}")
                        || !fields[1].matches("[A-Za-z0-9._+-]{1,96}") || !fields[2].matches("[a-fA-F0-9]{64}")) {
                    malformed = true;
                    continue;
                }
                result.add(new Identity(fields[0], fields[1], fields[2].toLowerCase(Locale.ROOT)));
            }
        } catch (IOException | RuntimeException ignored) {
            LoggerFactory.getLogger("RatProtect").warn("Cannot read allowlist. No mods approved.");
            return Set.of();
        }
        if (malformed) LoggerFactory.getLogger("RatProtect").warn("Ignoring malformed allowlist entries");
        return Set.copyOf(result);
    }
}
