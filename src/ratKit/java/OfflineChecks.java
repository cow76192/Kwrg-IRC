import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

/** Offline launcher. Resolve only the build's pinned JARs, never a profile, mods folder or account. */
public final class OfflineChecks {
    private static final String CLIENT_SHA256 = "40896ee9f1e2bec3c934daac7e93d41e9e3d9c2f8ae0ca366d52ffbfd1afa290";

    public static void main(String[] args) throws Exception {
        if (Runtime.version().feature() != 25 || (args.length != 0 && args.length != 3)) {
            throw new IllegalArgumentException("JDK 25: java -jar RunChecks.jar [client.jar libraries-directory fabric-api.jar]");
        }
        Path kit = Path.of(OfflineChecks.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
        Path cache = Path.of(System.getenv().getOrDefault("GRADLE_USER_HOME",
                Path.of(System.getProperty("user.home"), ".gradle").toString()), "caches");
        Path client = args.length == 0 ? cache.resolve("fabric-loom/26.2/minecraft-client.jar") : Path.of(args[0]);
        Path libs = args.length == 0 ? cache.resolve("modules-2/files-2.1") : Path.of(args[1]);
        if (!Files.isRegularFile(client) || !Files.isDirectory(libs) || !hash(client).equals(CLIENT_SHA256))
            throw new IOException("Minecraft 26.2 client or libraries missing/mismatched. See README.md.");

        var required = new HashMap<String, String>();
        for (String line : Files.readAllLines(kit.resolve("libraries.sha256"))) {
            required.put(line.substring(66), line.substring(0, 64));
        }
        var files = new HashMap<String, Path>();
        try (var local = Files.find(libs, 18, (p, attrs) -> attrs.isRegularFile()
                && required.containsKey(p.getFileName().toString()))) {
            for (Path path : local.toList()) {
                String name = path.getFileName().toString();
                if (hash(path).equals(required.get(name))) files.put(name, path.toAbsolutePath());
            }
        }
        String apiName = required.keySet().stream().filter(n -> n.startsWith("fabric-api-")).findFirst().orElseThrow();
        if (args.length == 3) {
            Path api = Path.of(args[2]).toAbsolutePath();
            if (!hash(api).equals(required.get(apiName))) throw new IOException("Expected " + apiName);
            files.put(apiName, api);
        }
        required.keySet().removeAll(files.keySet());
        if (!required.isEmpty()) throw new IOException("Missing or mismatched libraries: " + required.keySet());

        Path api = files.remove(apiName);
        var classpath = new ArrayList<>(files.values().stream().map(Path::toString).sorted().toList());
        classpath.add(client.toAbsolutePath().toString());
        for (boolean allow : new boolean[]{true, false}) {
            Path run = Files.createTempDirectory("ratprotect-offline-");
            try {
                Path mods = Files.createDirectory(run.resolve("mods"));
                Files.createFile(run.resolve(".synthetic-check"));
                Files.copy(api, mods.resolve(apiName));
                for (String jar : List.of("kwrg.jar", "probe.jar", "outsider.jar")) {
                    Files.copy(kit.resolve("fixtures").resolve(jar), mods.resolve(jar));
                }
                runChecks(run, String.join(File.pathSeparator, classpath) + File.pathSeparator + mods.resolve("probe.jar"), allow);
            } finally {
                try (var paths = Files.walk(run)) {
                    for (Path file : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
                }
            }
        }
    }

    private static String hash(Path path) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        try (var in = new DigestInputStream(Files.newInputStream(path), sha)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private static void runChecks(Path run, String classpath, boolean allow) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process test = new ProcessBuilder(java, "-Xmx1G", "-Dfabric.development=false", "-cp", classpath,
                "probe.CheckRatProtect", Boolean.toString(allow)).directory(run.toFile()).redirectErrorStream(true).start();
        boolean checked = false;
        try (var output = test.inputReader()) {
            for (String line; (line = output.readLine()) != null;) {
                if (line.equals("RatProtect Fabric check passed, approved=" + allow)) checked = true;
            }
        }
        if (test.waitFor() != 0 || !checked) throw new IOException("Synthetic Fabric regression failed, approved=" + allow);
        System.out.println((allow ? "Pinned" : "Unapproved")
                + " PASS | getters, reflection, field placeholders, MethodHandle, Mixin, Unsafe canary, auth, audit, notifications");
    }
}
