package me.cookie.kwrg.mixin;

import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.manager.ChatTypingManager;
import me.cookie.kwrg.module.modules.functions.SvgInChatModule;
import me.cookie.kwrg.util.svg.SvgImage;
import me.cookie.kwrg.util.svg.SvgMessage;
import me.cookie.kwrg.util.svg.render.SvgChatRenderer;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChatScreen.class)
public class ChatScreenMixin {

    @Shadow
    protected EditBox input;

    @Inject(method = "onEdited", at = @At("HEAD"))
    private void kwrg$onChatEdited(String newText, CallbackInfo ci) {
        SvgImage.Draft.retain(input.getValue());
        ChatTypingManager.onTextChanged(newText);
    }

    @Inject(method = "removed", at = @At("TAIL"))
    private void kwrg$onChatRemoved(CallbackInfo ci) {
        ChatTypingManager.onChatClosed();
        SvgImage.Draft.clear();
    }

    @ModifyArg(method = "handleChatInput", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent;addRecentChat(Ljava/lang/String;)V"))
    private String kwrg$historyText(String text) {
        return SvgImage.Draft.plainText(text);
    }

    @ModifyArg(method = "removed", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent;saveAsDraft(Ljava/lang/String;)V"))
    private String kwrg$savedText(String text) {
        return SvgImage.Draft.plainText(text);
    }

    @Inject(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CommandSuggestions;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V"))
    private void kwrg$drawDraft(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        SvgChatRenderer.drawDraft(graphics, Minecraft.getInstance(), input);
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void kwrg$onKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (event.isConfirmation() && SvgImage.Draft.has()) {
            String value = input.getValue().stripLeading();
            boolean irc = value.startsWith("/") ? value.startsWith("/ic ") || value.startsWith("/icall ")
                    : IrcClient.isIrcChatActive;
            if (!irc) {
                ChatNotifier.send("§e[SVG] 图片仅支持 IRC 频道、/ic 和 /icall", NotificationType.ERR);
                cir.setReturnValue(true);
            }
            return;
        }
        if (!event.isPaste()) return;
        String clipboard = Minecraft.getInstance().keyboardHandler.getClipboard();
        if (!SvgImage.Draft.looksLikeSvg(clipboard)) return;
        cir.setReturnValue(true);
        if (!SvgInChatModule.enabled()) {
            ChatNotifier.send("§e[SVG] 聊天内 SVG 渲染已在功能面板关闭", NotificationType.ERR);
            return;
        }
        String value = input.getValue();
        if (SvgImage.Draft.count(value) - SvgImage.Draft.count(input.getHighlighted()) >= SvgMessage.MAX_IMAGES) {
            ChatNotifier.send("§e[SVG] 每条消息最多粘贴 " + SvgMessage.MAX_IMAGES + " 张图片", NotificationType.ERR);
            return;
        }
        SvgImage image = SvgImage.Draft.fromClipboard(clipboard);
        if (image == null) {
            ChatNotifier.send("§e[SVG] 剪贴板中的 SVG 无法解析", NotificationType.ERR);
            return;
        }
        String marker = SvgImage.Draft.put(image, value);
        input.insertText(marker);
        // 输入框达到长度限制时不会触发编辑回调。
        if (!input.getValue().contains(marker)) {
            SvgImage.Draft.retain(input.getValue());
            ChatNotifier.send("§e[SVG] 输入框已满，无法插入图片", NotificationType.ERR);
        }
    }
}
