package me.cookie.kwrg.ratprotect;

import com.mojang.realmsclient.client.FileUpload;
import com.mojang.realmsclient.client.RealmsClient;
import com.mojang.realmsclient.client.worldupload.RealmsWorldUpload;
import me.cookie.kwrg.gui.notification.NotificationManager;
import me.cookie.kwrg.ratprotect.AccessNotices.Notice;
import me.cookie.kwrg.ratprotect.ModSources.Identity;
import me.cookie.kwrg.util.AccountUtil;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

import java.lang.StackWalker.StackFrame;
import java.util.Iterator;
import java.util.Set;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static java.lang.StackWalker.Option.SHOW_HIDDEN_FRAMES;

public final class RatProtect {
    private static final Logger LOGGER = LoggerFactory.getLogger("RatProtect");
    private static final StackWalker WALKER = StackWalker.getInstance(Set.of(RETAIN_CLASS_REFERENCE, SHOW_HIDDEN_FRAMES));
    private static final AccessNotices NOTICES = new AccessNotices();

    private RatProtect() {}

    // User can be accessed before client initializers run. Vanilla authentication needs no mod index.
    private static final class Sources {
        static final ModSources INSTANCE = new ModSources(FabricLoader.getInstance());
    }

    /** Called at HEAD, before either getter has read the credential. */
    public static boolean permit(String getter) {
        if (!"getAccessToken".equals(getter) && !"getSessionId".equals(getter)) return false;
        try {
            return WALKER.walk(frames -> check(frames
                    .dropWhile(f -> f.getDeclaringClass() != User.class || !getter.equals(f.getMethodName()))
                    .skip(1).iterator(), getter));
        } catch (RuntimeException | LinkageError ignored) {
            return audit(null, false, getter);
        }
    }

    private static boolean check(Iterator<StackFrame> frames, String getter) {
        Identity reader = null;
        while (frames.hasNext()) {
            StackFrame frame = frames.next();
            Class<?> type = frame.getDeclaringClass();
            // Skip JDK reflection / method handles, never an arbitrary "trusted" package prefix.
            if (type.getClassLoader() == null) continue;
            String method = frame.getMethodName();
            // A mod may construct FileUpload with its own endpoint. Check who requested the upload.
            if (type == FileUpload.class && method.equals("<init>") && getter.equals("getSessionId")) continue;
            if (reader == null && isVanilla(type, method, getter)) return true;
            if (type == AccountUtil.class && method.equals("getAccessToken")) continue;

            ModSources sources = Sources.INSTANCE;
            if (reader == null) {
                reader = sources.owner(type);
                // An unknown direct reader must not inherit the identity of a deeper frame.
                if (reader == null) return audit(null, false, getter);
                if (!sources.approved(reader)) return audit(reader, false, getter);
                continue;
            }

            // A pinned helper must not launder a request made by a different mod. Event
            // dispatchers cannot grant access and do not end the search for an outer caller.
            Class<?> host = type.getNestHost();
            if (host == ClientTickEvents.class || host == ClientLifecycleEvents.class
                    || host == ClientPlayConnectionEvents.class) continue;
            Identity outer = sources.owner(type);
            if (outer != null && !sources.approved(outer)) return audit(outer, false, getter);
        }
        return audit(reader, reader != null, getter);
    }

    private static boolean isVanilla(Class<?> type, String method, String getter) {
        if ("getSessionId".equals(getter)) {
            return type == RealmsClient.class && method.equals("getOrCreate")
                    || type == RealmsWorldUpload.class && method.equals("lambda$packAndUpload$0");
        }
        return type == Minecraft.class && (method.equals("<init>") || method.equals("createUserApiService"))
                || type == ClientHandshakePacketListenerImpl.class && method.equals("authenticateServer");
    }

    static void deniedStorage() {
        Identity reader = null;
        try {
            reader = WALKER.walk(frames -> frames.map(StackFrame::getDeclaringClass)
                    .filter(type -> type.getClassLoader() != null && type.getNestHost() != RatProtect.class)
                    .filter(type -> !ProtectedCredential.internalFrame(type))
                    .findFirst().map(Sources.INSTANCE::owner).orElse(null));
        } catch (RuntimeException | LinkageError ignored) {
            // Failed attribution never grants access.
        }
        audit(reader, false, "ProtectedCredential");
    }

    private static boolean audit(Identity mod, boolean allowed, String getter) {
        Notice notice = new Notice(mod, allowed);
        if (NOTICES.offer(notice, System.nanoTime())) {
            String site = getter.startsWith("get") ? "User." + getter : getter;
            LOGGER.atLevel(allowed ? Level.INFO : Level.WARN)
                    .log("[RatProtect] {} {} {} jar-sha256={}", allowed ? "ALLOWED" : "BLOCKED", notice.label(),
                            site, mod == null ? "-" : mod.sha256());
        }
        return allowed;
    }

    public static void flush(Minecraft client) {
        if (client == null || !client.isSameThread()) return;
        // A level and player may already exist behind the loading screen. Do not expire
        // a toast while the player still cannot see the HUD.
        boolean ready = client.player != null && client.level != null && client.gui != null && client.gui.hud != null
                && client.gui.overlay() == null && (client.gui.screen() == null || client.gui.screen() instanceof ChatScreen);
        Notice notice = NOTICES.poll(ready, System.nanoTime());
        if (notice == null) return;
        String message = (notice.allowed() ? "§a已允许 " : "§c已拦截 ") + notice.label() + " 读取登录令牌";
        client.gui.hud.getChat().addClientSystemMessage(Component.literal("§6[RatProtect] " + message));
        if (!notice.allowed()) {
            // The HUD renders both strings side by side. Keep the full version in chat.
            String id = notice.mod() == null ? notice.label() : notice.mod().id();
            NotificationManager.err("RatProtect · 令牌拦截", id.length() <= 20 ? id : id.substring(0, 19) + "…");
        }
    }
}
