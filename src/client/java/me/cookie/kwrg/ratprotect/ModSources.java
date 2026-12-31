package me.cookie.kwrg.ratprotect;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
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
    private final Path allowlist;
    private volatile Set<Identity> pins;
    private final Map<String, java.util.Optional<Identity>> mixins = new ConcurrentHashMap<>();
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
        allowlist = loader.getConfigDir().resolve("kwrg/ratprotect.allowlist");
        pins = readPins(allowlist);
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

    Set<Identity> pins() {
        return pins;
    }

    String location(Identity identity) {
        if (identity == null) return null;
        for (var entry : identities.entrySet()) {
            if (identity.equals(entry.getValue())) {
                return entry.getKey().toString();
            }
        }
        return null;
    }

    // Merged code has the target's CodeSource. Only attribute the recorded mixin if exactly
    // one loaded root contains its class. This evidence never conveys permission.
    Identity mixinOwner(String mixin) {
        if (!mixin.matches("[a-zA-Z0-9_.$]+") || mixin.contains("..")) return null;
        return mixins.computeIfAbsent(mixin, name -> {
            String resource = name.replace('.', '/') + ".class";
            Identity found = null;
            for (var entry : owners.entrySet()) {
                ModContainer mod = entry.getValue();
                if (mod == null || mod.findPath(resource).isEmpty()) continue;
                if (found != null) return java.util.Optional.empty();
                found = identities.computeIfAbsent(entry.getKey(), path -> identify(mod, path));
                if (found == null) return java.util.Optional.empty();
            }
            return java.util.Optional.ofNullable(found);
        }).orElse(null);
    }

    Set<Identity> installed() {
        Set<Identity> result = new HashSet<>();
        owners.forEach((path, mod) -> {
            if (mod == null || !Files.isRegularFile(path)) return;
            Identity id = identities.computeIfAbsent(path, jar -> identify(mod, jar));
            if (id != null && !id.sha256().equals("-")) result.add(id);
        });
        return Set.copyOf(result);
    }

    private boolean verified(Identity id) {
        return owners.entrySet().stream().anyMatch(entry -> entry.getValue() != null
                && id.equals(identities.get(entry.getKey()))
                && id.equals(identify(entry.getValue(), entry.getKey())));
    }

    // One process-local writer. Do not grant anything if verification or replacement fails.
    synchronized boolean change(RatProtectScreen screen, Identity id, boolean allow) {
        if (screen == null || !screen.consumePin(id, allow)) return false;
        if (id == null || id.sha256().equals("-") || (allow && !verified(id))) return false;
        Path temp = null;
        try {
            Files.createDirectories(allowlist.getParent());
            if (!readPins(allowlist).equals(pins)) return false;
            var lines = Files.notExists(allowlist) ? new ArrayList<String>() : Files.readAllLines(allowlist);
            var updated = new HashSet<>(pins);
            if (allow) {
                if (!updated.add(id)) return false;
                lines.add(id.id() + " " + id.version() + " " + id.sha256());
            } else {
                if (!updated.remove(id)) return false;
                lines.removeIf(line -> id.equals(parse(line.strip())));
            }
            temp = Files.createTempFile(allowlist.getParent(), "ratprotect-", ".tmp");
            Files.write(temp, lines);
            if (!readPins(temp).equals(updated)) return false;
            try {
                Files.move(temp, allowlist, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, allowlist, StandardCopyOption.REPLACE_EXISTING);
            }
            pins = Set.copyOf(updated);
            return true;
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger("RatProtect").warn("[RatProtect] Failed to update allowlist: {}", e.getClass().getSimpleName());
            return false;
        } finally {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (IOException ignored) {}
            }
        }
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

    private static Identity parse(String line) {
        String[] fields = line.split("\\s+");
        if (fields.length != 3 || !fields[0].matches("[a-z][a-z0-9_-]{1,63}")
                || !fields[1].matches("[A-Za-z0-9._+-]{1,96}") || !fields[2].matches("[a-fA-F0-9]{64}")) return null;
        return new Identity(fields[0], fields[1], fields[2].toLowerCase(Locale.ROOT));
    }

    static Set<Identity> readPins(Path path) {
        if (Files.notExists(path)) return Set.of();
        Set<Identity> result = new HashSet<>();
        boolean malformed = false;
        try (var lines = Files.newBufferedReader(path)) {
            for (String line; (line = lines.readLine()) != null; ) {
                line = line.strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                Identity id = parse(line);
                if (id == null) malformed = true;
                else result.add(id);
            }
        } catch (IOException | RuntimeException ignored) {
            LoggerFactory.getLogger("RatProtect").warn("Cannot read allowlist. No mods approved.");
            return Set.of();
        }
        if (malformed) LoggerFactory.getLogger("RatProtect").warn("Ignoring malformed allowlist entries");
        return Set.copyOf(result);
    }
}
