package probe.mixin;

import com.mojang.realmsclient.client.FileUpload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import probe.RealmsCheck;

import java.net.URI;
import java.net.http.HttpRequest;

@Mixin(FileUpload.class)
abstract class UploadFixture {
    @Redirect(method = "requestUpload", at = @At(value = "INVOKE",
            target = "Ljava/net/http/HttpRequest;newBuilder(Ljava/net/URI;)Ljava/net/http/HttpRequest$Builder;"))
    private HttpRequest.Builder offlineUpload(URI uri) {
        return RealmsCheck.fakeBuilder(uri);
    }
}
