package me.cookie.kwrg.util;

import me.cookie.kwrg.module.modules.functions.PackDisablerModule;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket.Action;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.Pattern;

public final class ServerPackManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("kwrg");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private static final Pattern MANAGED = Pattern.compile("file/server_(?:[a-f0-9]{40}|[a-f0-9]{64}|default)\\.zip");

    // Only touched on the client thread. Serialize version changes and share consecutive identical requests.
    private static CompletableFuture<Action> pending = CompletableFuture.completedFuture(Action.DISCARDED);
    private static String pendingHash;
    private static Connection pendingConnection;

    private static UUID currentPack;
    private static long session;
    private static boolean localModels;

    public static boolean isManaged(String id) {
        return id.startsWith("file/server_") && MANAGED.matcher(id).matches();
    }

    public static boolean useLocalModels() {
        return localModels;
    }

    public static void disable() {
        localModels = false;
        Minecraft mc = Minecraft.getInstance();
        // Keep the current official assets available until the server pops them or we disconnect.
        if (mc.options.resourcePacks.removeIf(ServerPackManager::isManaged)) mc.options.save();
        if (currentPack == null) deselect(mc);
        mc.reloadResourcePacks();
    }

    private static boolean deselect(Minecraft mc) {
        var repository = mc.getResourcePackRepository();
        var selected = new ArrayList<>(repository.getSelectedIds());
        if (!selected.removeIf(ServerPackManager::isManaged)) return false;
        repository.setSelected(selected);
        return true;
    }

    public static void leave() {
        if (currentPack == null) return;
        currentPack = null;
        session++;
        pendingHash = null;
        Minecraft mc = Minecraft.getInstance();
        if (!localModels && deselect(mc)) mc.reloadResourcePacks();
        localModels = false;
    }

    public static void pop(Optional<UUID> id) {
        if (id.isEmpty() || id.get().equals(currentPack)) leave();
    }

    // A toggle during a vanilla session must not take over a repeated push until the next entry.
    public static boolean intercept(ClientboundResourcePackPushPacket packet) {
        if (!isSkyblockPack(packet.url(), packet.hash())) return false;
        if (!PackDisablerModule.enabled() || (currentPack != null && !localModels)) {
            currentPack = packet.id();
            return false;
        }
        return true;
    }

    private static boolean isSkyblockPack(String url, String hash) {
        if (!SafePaths.isHexId(hash)) return false;
        if (hash.length() != 40 && hash.length() != 64) return false;
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && "resourcepacks.hypixel.net".equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443)
                    && uri.normalize().getPath().startsWith("/SkyBlock/");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static void handlePush(ClientboundResourcePackPushPacket packet, Connection connection) {
        Minecraft mc = Minecraft.getInstance();
        currentPack = packet.id();
        localModels = true;
        String hash = packet.hash().toLowerCase(Locale.ROOT);
        String name = "server_" + hash + ".zip";
        String id = "file/" + name;
        connection.send(new ServerboundResourcePackPacket(packet.id(), Action.ACCEPTED));
        if (pending.isDone() || pendingConnection != connection || !hash.equals(pendingHash)) {
            Path target = mc.getResourcePackDirectory().resolve("kwrg").resolve(name);
            long requestedSession = session;
            pendingConnection = connection;
            pendingHash = hash;
            pending = pending.thenComposeAsync(previous -> {
                if (!connection.isConnected() || requestedSession != session) {
                    return CompletableFuture.completedFuture(Action.DISCARDED);
                }
                if (active(mc, id)) return CompletableFuture.completedFuture(Action.SUCCESSFULLY_LOADED);
                return CompletableFuture.supplyAsync(() -> prepare(target, packet.url(), hash))
                        .thenComposeAsync(ready -> {
                            if (!connection.isConnected() || requestedSession != session) {
                                return CompletableFuture.completedFuture(Action.DISCARDED);
                            }
                            if (!ready) return CompletableFuture.completedFuture(Action.FAILED_DOWNLOAD);
                            return apply(mc, id, target.getParent());
                        }, mc);
            }, mc).exceptionally(error -> {
                LOGGER.error("[Kwrg] SkyBlock 材质包应用失败", error);
                return Action.FAILED_RELOAD;
            });
            pending.thenRunAsync(() -> {
                if (pending.isDone()) pendingConnection = null;
            }, mc);
        }
        pending.thenAcceptAsync(result -> {
            if (connection.isConnected()) connection.send(new ServerboundResourcePackPacket(packet.id(), result));
        }, mc);
    }

    private static boolean active(Minecraft mc, String id) {
        return mc.getResourcePackRepository().getSelectedIds().contains(id)
                && mc.getResourceManager().listPacks().anyMatch(pack -> id.equals(pack.packId()));
    }

    private static boolean prepare(Path target, String url, String hash) {
        try {
            Files.createDirectories(target.getParent());
            if (Files.isRegularFile(target)) {
                try (InputStream in = Files.newInputStream(target)) {
                    if (copyAndVerify(in, OutputStream.nullOutputStream(), hash)) return true;
                }
            }
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(3))
                    .header("User-Agent", "Minecraft Java").build();
            Path temp = Files.createTempFile(target.getParent(), "skyblock-", ".tmp");
            try {
                var response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(temp)) {
                    if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
                    if (!copyAndVerify(in, out, hash)) throw new IOException("SkyBlock 材质包摘要不符");
                }
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[Kwrg] SkyBlock 材质包下载失败", e);
            return false;
        }
    }

    private static boolean copyAndVerify(InputStream in, OutputStream out, String hash) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance(hash.length() == 40 ? "SHA-1" : "SHA-256");
            byte[] buffer = new byte[32768];
            long total = 0;
            for (int n; (n = in.read(buffer)) != -1;) {
                total += n;
                if (total > 250L * 1024 * 1024) throw new IOException("SkyBlock 材质包过大");
                digest.update(buffer, 0, n);
                out.write(buffer, 0, n);
            }
            return total > 0 && HexFormat.of().formatHex(digest.digest()).equals(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static CompletableFuture<Action> apply(Minecraft mc, String id, Path dir) {
        var repository = mc.getResourcePackRepository();
        repository.reload();
        if (!repository.isAvailable(id)) return CompletableFuture.completedFuture(Action.FAILED_RELOAD);
        var previous = new ArrayList<>(repository.getSelectedIds());
        var selected = new ArrayList<>(previous);
        selected.removeIf(ServerPackManager::isManaged);
        selected.add(id);
        repository.setSelected(selected);
        return mc.reloadResourcePacks().handleAsync((ignored, error) -> {
            if (error != null || !active(mc, id)) {
                repository.setSelected(previous);
                if (error != null) throw new CompletionException(error);
                return Action.FAILED_RELOAD;
            }
            if (localModels || (currentPack == null && PackDisablerModule.enabled())) {
                mc.options.resourcePacks.removeIf(ServerPackManager::isManaged);
                mc.options.resourcePacks.add(mc.options.resourcePacks.indexOf("vanilla") + 1, id);
                mc.options.save();
            }
            for (String old : previous) {
                if (MANAGED.matcher(old).matches() && !old.equals(id)) {
                    try {
                        Files.deleteIfExists(dir.resolve(old.substring("file/".length())));
                    } catch (IOException e) {
                        LOGGER.warn("[Kwrg] 无法清理旧缓存 {}", old, e);
                    }
                }
            }
            return Action.SUCCESSFULLY_LOADED;
        }, mc);
    }
}
