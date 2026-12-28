package me.cookie.kwrg.ratprotect;

import com.mojang.realmsclient.client.FileUpload;
import com.mojang.realmsclient.client.RealmsClient;
import com.mojang.realmsclient.client.worldupload.RealmsWorldUpload;
import me.cookie.kwrg.gui.notification.NotificationManager;
import me.cookie.kwrg.ratprotect.AccessAudit.Method;
import me.cookie.kwrg.ratprotect.AccessNotices.Notice;
import me.cookie.kwrg.ratprotect.ModSources.Identity;
import me.cookie.kwrg.util.AccountUtil;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.main.Main;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.chat.Component;
import net.minecraft.util.thread.BlockableEventLoop;

import java.lang.StackWalker.StackFrame;
import java.util.Iterator;
import java.util.Set;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static java.lang.StackWalker.Option.SHOW_HIDDEN_FRAMES;

public final class RatProtect {
    static final AccessAudit AUDIT = new AccessAudit();
    private static final StackWalker WALKER = StackWalker.getInstance(Set.of(RETAIN_CLASS_REFERENCE, SHOW_HIDDEN_FRAMES));
    private static final AccessNotices NOTICES = new AccessNotices();

    private RatProtect() {}

    // User can be accessed before client initializers run. Vanilla authentication needs no mod index.
    private static final class Sources {
        static final ModSources INSTANCE = new ModSources(FabricLoader.getInstance());
    }

    static ModSources sources() {
        return Sources.INSTANCE;
    }

    /** Called at HEAD, before either getter has read the credential. */
    public static boolean permit(String getter) {
        if (!"getAccessToken".equals(getter) && !"getSessionId".equals(getter)) return false;
        try {
            return WALKER.walk(frames -> check(frames
                    .dropWhile(f -> f.getDeclaringClass() != User.class || !getter.equals(f.getMethodName()))
                    .skip(1).iterator(), getter));
        } catch (RuntimeException | LinkageError ignored) {
            return audit(null, false, getter, Method.UNKNOWN);
        }
    }

    private static boolean check(Iterator<StackFrame> frames, String getter) {
        Identity reader = null;
        Method method = Method.UNKNOWN;
        boolean vanilla = false;
        Class<?> dispatcher = null;
        while (frames.hasNext()) {
            StackFrame frame = frames.next();
            Class<?> type = frame.getDeclaringClass();
            if (type.getClassLoader() == null) {
                if (reader == null) method = CallEvidence.jdkFrame(frame, method);
                continue;
            }
            String name = frame.getMethodName();
            Class<?> host = type.getNestHost();
            if (reader != null && (host == ClientTickEvents.class || host == ClientLifecycleEvents.class
                    || host == ClientPlayConnectionEvents.class)) {
                dispatcher = host;
                continue;
            }
            String mixin = CallEvidence.mixin(frame);
            // Kwrg wraps the main task queue in runTick. Only recognize the dispatcher
            // *outside* an already verified task, never a direct read by its injected code.
            if (reader != null && type == BlockableEventLoop.class && name.equals("runAllTasks") && mixin == null) {
                dispatcher = BlockableEventLoop.class;
                continue;
            }
            if (dispatcher == BlockableEventLoop.class) {
                if (type == Minecraft.class && name.startsWith("mixinextras$bridge$runAllTasks$") && mixin == null
                        || type.isHidden() && host == Minecraft.class && name.equals("call") && mixin == null) continue;
                if (type == Minecraft.class && name.endsWith("$kwrg$paceLoadingTasks")
                        && "me.cookie.kwrg.mixin.MinecraftTickMixin".equals(mixin) && frames.hasNext()) {
                    Identity bridge = sources().mixinOwner(mixin);
                    StackFrame tick = frames.next();
                    if (bridge != null && bridge.id().equals("kwrg") && tick.getDeclaringClass() == Minecraft.class
                            && tick.getMethodName().equals("runTick") && CallEvidence.mixin(tick) == null) {
                        dispatcher = null;
                        continue;
                    }
                }
            }
            if (mixin != null) {
                // Only the standard event bridge may dispatch a previously identified reader.
                // An injected method cannot inherit the target's identity or a JAR pin.
                if (dispatcher == ClientTickEvents.class && type == Minecraft.class
                        && mixin.equals("net.fabricmc.fabric.mixin.event.lifecycle.client.MinecraftMixin")
                        && (name.endsWith("$onStartTick") || name.endsWith("$onEndTick"))
                        && frames.hasNext()) {
                    Identity bridge = sources().mixinOwner(mixin);
                    StackFrame tick = frames.next();
                    if (bridge != null && bridge.id().equals("fabric-lifecycle-events-v1")
                            && tick.getDeclaringClass() == Minecraft.class && tick.getMethodName().equals("tick")
                            && CallEvidence.mixin(tick) == null) {
                        // Check the outer caller too, including mods that dispatch a tick themselves.
                        dispatcher = null;
                        continue;
                    }
                }
                return audit(sources().mixinOwner(mixin), false, getter, Method.MIXIN);
            }
            dispatcher = null;
            if (type == AccountUtil.class && name.equals("getAccessToken")) continue;
            if (type == FileUpload.class && name.equals("<init>") && getter.equals("getSessionId")) continue;
            if (reader == null && !vanilla && isVanilla(type, name, getter)) {
                // Continue through the outer frames. A reflective call to an internal vanilla
                // helper from a mod is still a mod request.
                vanilla = true;
                continue;
            }
            if ((reader != null || vanilla) && gameClass(type)) {
                if (type == Main.class && name.equals("main")) break;
                continue;
            }
            Identity caller = sources().owner(type);
            if (caller == null) return audit(null, false, getter, method);
            if (method == Method.UNKNOWN) method = Method.DIRECT;
            if (!sources().approved(caller) || method == Method.UNSAFE) return audit(caller, false, getter, method);
            if (reader == null) reader = caller;
        }
        if (reader == null && vanilla && method != Method.UNSAFE) return true;
        return audit(reader, reader != null, getter, method);
    }

    private static boolean gameClass(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        return type.getClassLoader() == User.class.getClassLoader() && source != null
                && (source.equals(User.class.getProtectionDomain().getCodeSource())
                || source.equals(SharedConstants.class.getProtectionDomain().getCodeSource()));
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
        try {
            WALKER.walk(stream -> {
                var frames = stream.iterator();
                Method method = Method.UNKNOWN;
                while (frames.hasNext()) {
                    StackFrame frame = frames.next();
                    Class<?> type = frame.getDeclaringClass();
                    if (type.getClassLoader() == null) {
                        method = CallEvidence.jdkFrame(frame, method);
                        continue;
                    }
                    if (type.getNestHost() == RatProtect.class || ProtectedCredential.internalFrame(type)) continue;
                    String mixin = CallEvidence.mixin(frame);
                    if (mixin != null) return audit(sources().mixinOwner(mixin), false, "ProtectedCredential", Method.MIXIN);
                    Identity caller = sources().owner(type);
                    if (method == Method.UNKNOWN && caller != null) method = Method.DIRECT;
                    return audit(caller, false, "ProtectedCredential", method);
                }
                return audit(null, false, "ProtectedCredential", method);
            });
        } catch (RuntimeException | LinkageError ignored) {
            audit(null, false, "ProtectedCredential", Method.UNKNOWN);
        }
    }

    private static boolean audit(Identity mod, boolean allowed, String getter, Method method) {
        String site = getter.startsWith("get") ? "User." + getter : getter;
        AUDIT.record(mod, method, site, allowed);
        NOTICES.offer(new Notice(mod, allowed), System.nanoTime());
        return allowed;
    }

    public static void stopping(Minecraft client) {
        SessionClipboard.expire(client, true);
    }

    public static void flush(Minecraft client) {
        if (client == null || !client.isSameThread()) return;
        SessionClipboard.expire(client, false);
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
