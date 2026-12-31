package me.cookie.kwrg.ratprotect;

import com.mojang.authlib.minecraft.client.MinecraftClient;
import com.mojang.authlib.yggdrasil.YggdrasilFriendsService;
import com.mojang.authlib.yggdrasil.YggdrasilUserApiService;
import com.mojang.authlib.yggdrasil.YggdrassilTelemetrySession;
import com.mojang.realmsclient.client.FileUpload;
import com.mojang.realmsclient.client.RealmsClient;
import me.cookie.kwrg.gui.TokenLoginScreen;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.User;

import java.lang.StackWalker.StackFrame;
import java.lang.module.ModuleFinder;
import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static java.lang.StackWalker.Option.SHOW_HIDDEN_FRAMES;

/** Loaded by Knot. Only the sealed implementation and its private state live in the child layer. */
public final class ProtectedCredential {
    private static final StackWalker WALKER = StackWalker.getInstance(Set.of(RETAIN_CLASS_REFERENCE, SHOW_HIDDEN_FRAMES));
    private static final Method SEAL = loadVault();
    private final Function<Object, Object> sealed;

    private static Method loadVault() {
        String name = "me.cookie.kwrg.vault";
        var root = FabricLoader.getInstance().getModContainer("kwrg").orElseThrow()
                .findPath("META-INF/kwrg-vault").orElseThrow();
        var boot = ModuleLayer.boot();
        var config = boot.configuration().resolve(ModuleFinder.of(root), ModuleFinder.of(), Set.of(name));
        var layer = boot.defineModulesWithOneLoader(config, ClassLoader.getPlatformClassLoader());
        try {
            Class<?> impl = layer.findLoader(name).loadClass(name + ".SealedValue");
            Module module = impl.getModule();
            if (module.getLayer() != layer || module.isOpen(name) || module.isOpen(name, ProtectedCredential.class.getModule())) {
                throw new IllegalStateException("RatProtect requires an encapsulated vault");
            }
            return impl.getMethod("seal", Class.class, Object.class, String.class, Predicate.class, Runnable.class, Predicate.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("RatProtect vault could not load", e);
        }
    }

    @SuppressWarnings("unchecked")
    public ProtectedCredential(Object owner, String value) {
        // A service client must not become a general-purpose authenticated HTTP client.
        // Preserve normal behavior for independent clients created with a mod's own credentials.
        boolean serviceOnly = owner instanceof MinecraftClient && WALKER.walk(frames -> frames
                .dropWhile(f -> f.getDeclaringClass() != MinecraftClient.class || !f.getMethodName().equals("<init>"))
                .skip(1).findFirst().map(f -> isService(f.getDeclaringClass())).orElse(true));
        // Bind the policy and owner to the same immutable handle. Do not capture value.
        Predicate<Iterator<StackFrame>> policy = frames -> validUse(owner, serviceOnly, frames);
        try {
            sealed = (Function<Object, Object>) SEAL.invoke(null, ProtectedCredential.class, owner, value,
                    policy, (Runnable) RatProtect::deniedStorage,
                    owner instanceof User ? (Predicate<byte[]>) SessionClipboard::write : null);
            if (!sealed.getClass().isRecord() || sealed.getClass().getModule() != SEAL.getDeclaringClass().getModule()) {
                throw new IllegalStateException("RatProtect vault integrity check failed");
            }
        } catch (ReflectiveOperationException e) {
            // Never retain the factory exception or fall back to storing plaintext.
            throw new IllegalStateException("RatProtect could not seal credential");
        }
    }

    /** The action can only report success. Its caller must consume a live, one-shot UI confirmation. */
    public interface ClipboardAction {
        boolean kwrg$copyConfirmed(TokenLoginScreen screen);
    }

    @SuppressWarnings("unchecked")
    public boolean copyConfirmed(Object owner, TokenLoginScreen screen) {
        if (!(owner instanceof User user) || screen == null || screen.getClass() != TokenLoginScreen.class
                || !screen.consumeCopyApproval(user)) return false;
        return ((Predicate<Object>) sealed).test(owner);
    }

    public String forUse(Object owner) {
        return (String) sealed.apply(owner);
    }

    // A reflected call to either this bridge or the injected field handler skips a required frame.
    // User's entry checks run before the field read. Internal request builders have no public getter.
    private static boolean validUse(Object owner, boolean serviceOnly, Iterator<StackFrame> frames) {
        if (!frames.hasNext()) return false;
        StackFrame handler = frames.next();
        Class<?> type = handler.getDeclaringClass();
        if (!type.isInstance(owner) || !frames.hasNext()) return false;
        String expected = type == User.class ? "UserTokenMixin" : type == FileUpload.class ? "FileUploadCredentialMixin"
                : type == RealmsClient.class ? "RealmsCredentialMixin" : "AuthlibCredentialMixin";
        if (!("me.cookie.kwrg.mixin." + expected).equals(CallEvidence.mixin(handler))) return false;
        StackFrame use = frames.next();
        if (use.getDeclaringClass() != type || CallEvidence.mixin(use) != null) return false;
        String method = use.getMethodName();
        if (type == User.class) return method.equals("getAccessToken") || method.equals("getSessionId");
        if (!frames.hasNext()) return false;
        StackFrame caller = frames.next();
        if (caller.getDeclaringClass() != type || CallEvidence.mixin(caller) != null) return false;
        if (type == FileUpload.class) return method.equals("uploadCookie") && caller.getMethodName().equals("requestUpload");
        if (type == RealmsClient.class) return method.equals("execute");
        if (type != MinecraftClient.class || !method.equals("prepareRequest")) return false;
        if (!serviceOnly) return true;
        while (frames.hasNext()) {
            StackFrame source = frames.next();
            if (CallEvidence.mixin(source) != null) return false;
            if (source.getDeclaringClass() != MinecraftClient.class) return isService(source.getDeclaringClass());
        }
        return false;
    }

    static boolean internalFrame(Class<?> type) {
        return type.getNestHost() == ProtectedCredential.class || type.getModule() == SEAL.getDeclaringClass().getModule()
                || type == User.class || type == FileUpload.class || type == RealmsClient.class || type == MinecraftClient.class;
    }

    private static boolean isService(Class<?> caller) {
        return caller == YggdrasilUserApiService.class || caller == YggdrasilFriendsService.class
                || caller == YggdrassilTelemetrySession.class;
    }
}
