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
import net.minecraft.client.MouseHandler;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.main.Main;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.chat.Component;
import net.minecraft.util.thread.BlockableEventLoop;
import org.lwjgl.glfw.GLFW;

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
            return audit(null, false, getter, Method.UNKNOWN, null, null, true);
        }
    }

    private static boolean check(Iterator<StackFrame> frames, String getter) {
        Identity reader = null;
        String readerCaller = null;
        boolean readerHidden = false;
        Method method = Method.UNKNOWN;
        Method outerMethod = Method.UNKNOWN;
        boolean vanilla = false;
        Class<?> dispatcher = null;
        while (frames.hasNext()) {
            StackFrame frame = frames.next();
            Class<?> type = frame.getDeclaringClass();
            if (CallEvidence.isJdkFrame(type)) {
                if (reader == null) method = CallEvidence.jdkFrame(frame, method);
                else outerMethod = CallEvidence.jdkFrame(frame, outerMethod);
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
                Identity owner = sources().mixinOwner(mixin);
                String detail = CallEvidence.describeMixin(frame, mixin, owner);
                return audit(owner, false, getter, Method.MIXIN, detail, sources().location(owner), owner == null);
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
            if (caller == null) {
                Method observed = reader == null ? method : (outerMethod != Method.UNKNOWN ? outerMethod : method);
                var origin = CallEvidence.inspectExternal(frame, frames, observed);
                return audit(null, false, getter, origin.method(), origin.caller(), origin.location(), true);
            }
            Method activeMethod = reader == null ? method : (outerMethod != Method.UNKNOWN ? outerMethod : Method.DIRECT);
            if (activeMethod == Method.UNKNOWN) activeMethod = Method.DIRECT;
            if (reader == null) method = activeMethod;
            if (!sources().approved(caller) || activeMethod == Method.UNSAFE || method == Method.UNSAFE) {
                Method reportMethod = activeMethod == Method.UNSAFE ? Method.UNSAFE : (method == Method.UNSAFE ? Method.UNSAFE : activeMethod);
                return audit(caller, false, getter, reportMethod, CallEvidence.describeFrame(frame), sources().location(caller), false);
            }
            if (reader == null) {
                reader = caller;
                readerCaller = CallEvidence.describeFrame(frame);
                readerHidden = type.isHidden();
            } else if (readerHidden && !type.isHidden() && caller.equals(reader)) {
                readerCaller = CallEvidence.describeFrame(frame);
                readerHidden = false;
            }
            outerMethod = Method.UNKNOWN;
        }
        if (reader == null && vanilla && method != Method.UNSAFE) return true;
        if (reader != null) {
            return audit(reader, true, getter, method, readerCaller, sources().location(reader), false);
        }
        var origin = CallEvidence.inspectNoJavaCaller(method);
        return audit(null, false, getter, origin.method(), origin.caller(), origin.location(), true);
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
                    if (CallEvidence.isJdkFrame(type)) {
                        method = CallEvidence.jdkFrame(frame, method);
                        continue;
                    }
                    if (type.getNestHost() == RatProtect.class || ProtectedCredential.internalFrame(type)) continue;
                    String mixin = CallEvidence.mixin(frame);
                    if (mixin != null) {
                        Identity owner = sources().mixinOwner(mixin);
                        String detail = CallEvidence.describeMixin(frame, mixin, owner);
                        return audit(owner, false, "ProtectedCredential", Method.MIXIN, detail, sources().location(owner), owner == null);
                    }
                    Identity caller = sources().owner(type);
                    if (caller == null) {
                        var origin = CallEvidence.inspectExternal(frame, frames, method);
                        return audit(null, false, "ProtectedCredential", origin.method(), origin.caller(), origin.location(), true);
                    }
                    if (method == Method.UNKNOWN) method = Method.DIRECT;
                    return audit(caller, false, "ProtectedCredential", method, CallEvidence.describeFrame(frame), sources().location(caller), false);
                }
                var origin = CallEvidence.inspectNoJavaCaller(method);
                return audit(null, false, "ProtectedCredential", origin.method(), origin.caller(), origin.location(), true);
            });
        } catch (RuntimeException | LinkageError ignored) {
            audit(null, false, "ProtectedCredential", Method.UNKNOWN, null, null, true);
        }
    }

    private static boolean audit(Identity mod, boolean allowed, String getter, Method method,
                                 String caller, String location, boolean external) {
        String site = getter.startsWith("get") ? "User." + getter : getter;
        AUDIT.record(mod, method, site, caller, location, external, allowed);
        NOTICES.offer(new Notice(mod, allowed), System.nanoTime());
        return allowed;
    }

    public static void stopping(Minecraft client) {
        SessionClipboard.expire(client, true);
    }

    /**
     * Verify a genuine local left-click on a button inside {@code expectedScreen}, checking
     * main thread, active window, GLFW button state, real GLFW cursor bounds, and the
     * Minecraft mouse callback stack ({@code MouseHandler.lambda$setup$3} via {@code BlockableEventLoop}).
     */
    public static boolean verifyLocalButtonClick(Screen expectedScreen, Class<?> handlerClass,
                                                 int bx, int by, int bw, int bh) {
        Minecraft mc = Minecraft.getInstance();
        if (expectedScreen == null || handlerClass == null
                || !mc.isSameThread() || mc.gui.screen() != expectedScreen || !mc.isWindowActive()) {
            return false;
        }
        var window = mc.getWindow();
        long handle = window.handle();
        if (GLFW.glfwGetMouseButton(handle, GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS) return false;
        int screenW = window.getScreenWidth();
        int screenH = window.getScreenHeight();
        if (screenW <= 0 || screenH <= 0) return false;
        double[] xs = new double[1];
        double[] ys = new double[1];
        GLFW.glfwGetCursorPos(handle, xs, ys);
        double gx = xs[0] * window.getGuiScaledWidth() / (double) screenW;
        double gy = ys[0] * window.getGuiScaledHeight() / (double) screenH;
        if (gx < bx - 2 || gx > bx + bw + 2 || gy < by - 2 || gy > by + bh + 2) return false;
        Class<?> screenClass = expectedScreen.getClass();
        try {
            return WALKER.walk(frames -> {
                var it = frames.dropWhile(f -> f.getDeclaringClass() != handlerClass
                        || !f.getMethodName().equals("mouseClicked")
                        || CallEvidence.mixin(f) != null).skip(1).iterator();
                if (handlerClass != screenClass) {
                    if (!it.hasNext()) return false;
                    StackFrame hostFrame = it.next();
                    if (hostFrame.getDeclaringClass() != screenClass
                            || !hostFrame.getMethodName().equals("mouseClicked")
                            || CallEvidence.mixin(hostFrame) != null) {
                        return false;
                    }
                }
                return verifyMouseHandlerChain(it);
            });
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    static boolean verifyMouseHandlerChain(Iterator<StackFrame> it) {
        boolean reachedSetupCallback = false;
        int steps = 0;
        while (it.hasNext() && steps++ < 24) {
            StackFrame frame = it.next();
            Class<?> type = frame.getDeclaringClass();
            String method = frame.getMethodName();
            if (type == MouseHandler.class && method.equals("lambda$setup$3") && CallEvidence.mixin(frame) == null) {
                reachedSetupCallback = true;
                break;
            }
            if (type == MouseHandler.class
                    || (type.isHidden() && type.getNestHost() == MouseHandler.class)
                    || type.getName().startsWith("com.llamalad7.mixinextras.")) {
                continue;
            }
            return false;
        }
        if (!reachedSetupCallback || !it.hasNext()) return false;
        StackFrame runnable = it.next();
        if (!runnable.getDeclaringClass().isHidden()
                || runnable.getDeclaringClass().getNestHost() != MouseHandler.class
                || !runnable.getMethodName().equals("run")) {
            return false;
        }
        for (int i = 0; it.hasNext() && i < 8; i++) {
            StackFrame loop = it.next();
            Class<?> type = loop.getDeclaringClass();
            if (BlockableEventLoop.class.isAssignableFrom(type) && CallEvidence.mixin(loop) == null
                    && !loop.getMethodName().startsWith("mixinextras$")) {
                return true;
            }
            if (BlockableEventLoop.class.isAssignableFrom(type)
                    || (type.isHidden() && BlockableEventLoop.class.isAssignableFrom(type.getNestHost()))
                    || type.getName().startsWith("com.llamalad7.mixinextras.")) {
                continue;
            }
            return false;
        }
        return false;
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
        AccessAudit.Event latest = latestEvent(notice);
        String sourceLabel = notice.mod() != null ? notice.label()
                : (latest != null && latest.external() ? "外部Java程序" : notice.label());
        StringBuilder message = new StringBuilder();
        message.append(notice.allowed() ? "§a已允许 " : "§c已拦截 ").append(sourceLabel).append(" 读取登录令牌");
        if (!notice.allowed() && latest != null) {
            message.append(" §7(").append(latest.method().displayName());
            if (latest.caller() != null) message.append(": ").append(latest.caller());
            if (latest.external() && latest.location() != null) message.append(" @ ").append(latest.location());
            message.append(")");
        }
        client.gui.hud.getChat().addClientSystemMessage(Component.literal("§6[RatProtect] " + message));
        if (!notice.allowed()) {
            // The HUD renders both strings side by side. Keep the full version in chat.
            String id = notice.mod() == null ? sourceLabel : notice.mod().id();
            NotificationManager.err("RatProtect · 令牌拦截", id.length() <= 20 ? id : id.substring(0, 19) + "…");
        }
    }

    private static AccessAudit.Event latestEvent(Notice notice) {
        for (var event : AUDIT.snapshot()) {
            if (event.allowed() == notice.allowed() && java.util.Objects.equals(event.mod(), notice.mod())) {
                return event;
            }
        }
        return null;
    }
}
