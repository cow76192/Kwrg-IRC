package me.cookie.kwrg.mixin;

import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.manager.AutoLManager;
import me.cookie.kwrg.irc.manager.BroadcastManager;
import net.minecraft.client.Minecraft;
import me.cookie.kwrg.irc.manager.PlayerFinderManager;
import me.cookie.kwrg.module.modules.functions.AutoPurchasePassModule;
import me.cookie.kwrg.module.modules.functions.ChatSuffixModule;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.EmojiUtil; // 导入新工具类
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {

    @Inject(method = "sendChat", at = @At("HEAD"), cancellable = true)
    private void onSendChat(String message, CallbackInfo ci) {
        if (IrcClient.isIrcChatActive) {
            IrcClient.sendMessage(message);
            ci.cancel();
        }
    }

    @ModifyVariable(method = "sendChat", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private String kwrg$appendPublicChatSuffix(String message) {
        if (IrcClient.isIrcChatActive) return message;
        String processed = EmojiUtil.replaceShortcodes(message);
        processed = ChatNotifier.expandCoordsShortcut(processed);
        return ChatSuffixModule.applyPublicSuffixSafely(processed);
    }

    @ModifyVariable(method = "sendCommand", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private String kwrg$appendPublicCommandSuffix(String command) {
        String processed = EmojiUtil.replaceShortcodes(command);
        return ChatSuffixModule.applyPublicCommandSuffixSafely(processed);
    }

    // 在默认顺序的 @ModifyVariable 添加公聊后缀之前处理 IRC 私信。
    @Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true, order = 900)
    private void onSendCommand(String command, CallbackInfo ci) {
        if (IrcClient.trySendPrivateCommand(command)) {
            ci.cancel();
            return;
        }
        PlayerFinderManager.onCommandSent(command);
        if (BroadcastManager.onCommand(command)) {
            ci.cancel();
            return;
        }

        String lower = command.trim().toLowerCase();
        if (lower.equals("ac") || lower.startsWith("ac ") ||
                lower.equals("cc") || lower.startsWith("cc ") ||
                lower.equals("pc") || lower.startsWith("pc ")) {
            return;
        }

        if (lower.startsWith("chat ") || lower.startsWith("message ")) {
            String sub = lower.substring(5).trim();
            if (sub.equals("irc")) {
                IrcClient.isIrcChatActive = true;
                ChatNotifier.sendInChatScreen("§a[IRC] 已切换至 IRC 聊天频道!");
                ci.cancel();
            } else {
                if (IrcClient.isIrcChatActive) {
                    IrcClient.isIrcChatActive = false;
                    ChatNotifier.sendInChatScreen("§e[IRC] 已退出 IRC 频道");
                }
            }
        }
    }

    @Inject(method = "handleSystemChat", at = @At("HEAD"), cancellable = true)
    private void onHandleSystemChat(ClientboundSystemChatPacket packet, CallbackInfo ci) {
        if (packet == null || packet.content() == null) return;

        boolean silent = !packet.overlay() && Minecraft.getInstance().isSameThread()
                && BroadcastManager.onSystemChat(packet.content().getString());

        AutoPurchasePassModule.onSystemChat((ClientPacketListener) (Object) this, packet.content());
        AutoLManager.onSystemChat(packet.content().getString());

        if (PlayerFinderManager.processSystemChat(packet.content().getString()) || silent) {
            ci.cancel();
        }
    }
}
