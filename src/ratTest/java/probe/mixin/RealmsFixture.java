package probe.mixin;

import com.mojang.realmsclient.client.RealmsClient;
import com.mojang.realmsclient.client.Request;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import probe.Probe;
import probe.RealmsCheck;

import java.net.Proxy;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

@Mixin(RealmsClient.class)
abstract class RealmsFixture {
    @Redirect(method = "getOrCreate(Lnet/minecraft/client/Minecraft;)Lcom/mojang/realmsclient/client/RealmsClient;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;getUser()Lnet/minecraft/client/User;"),
            require = 2)
    private static User testUser(Minecraft unused) {
        return Probe.USER;
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;getProxy()Ljava/net/Proxy;"))
    private Proxy noProxy(Minecraft unused) {
        return Proxy.NO_PROXY;
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<?> noFeatureLookup(Supplier<?> unused, Executor executor) {
        return CompletableFuture.completedFuture(Set.of());
    }

    @Redirect(method = "trialAvailable", at = @At(value = "INVOKE",
            target = "Lcom/mojang/realmsclient/client/Request;get(Ljava/lang/String;)Lcom/mojang/realmsclient/client/Request;"))
    private Request<?> offlineTrial(String unused) {
        return new RealmsCheck.Trial();
    }
}
