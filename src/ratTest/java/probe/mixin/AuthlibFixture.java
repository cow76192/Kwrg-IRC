package probe.mixin;

import com.mojang.authlib.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import probe.StorageCheck;

import java.net.Proxy;
import java.net.URL;
import java.net.URLConnection;

/** Supply an in-memory transport to authlib, including requests made by the user service. */
@Mixin(value = MinecraftClient.class, remap = false)
abstract class AuthlibFixture {
    @Redirect(method = "createUrlConnection", at = @At(value = "INVOKE",
            target = "Ljava/net/URL;openConnection(Ljava/net/Proxy;)Ljava/net/URLConnection;"))
    private URLConnection offline(URL target, Proxy proxy) {
        return StorageCheck.fakeConnection(target);
    }
}
