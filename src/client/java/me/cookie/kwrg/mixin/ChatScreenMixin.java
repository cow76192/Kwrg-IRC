package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.manager.ChatTypingManager;
import me.cookie.kwrg.mixin.accessor.EditBoxAccessor;
import me.cookie.kwrg.module.modules.functions.SvgInChatModule;
import me.cookie.kwrg.util.FileUtil;
import me.cookie.kwrg.util.svg.SvgImage;
import me.cookie.kwrg.util.svg.SvgMessage;
import me.cookie.kwrg.util.svg.render.SvgChatRenderer;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin extends Screen {

    protected ChatScreenMixin(Component title) {
        super(title);
    }

    @Shadow
    protected EditBox input;

    @Shadow
    private int historyPos;

    @Shadow
    private CommandSuggestions commandSuggestions;

    // 浏览聊天历史前暂存当前尚未发送的 SVG 草稿，按下方向键返回时完整恢复。
    @Unique
    private SvgMessage kwrg$draftBuffer;

    @Unique
    private boolean kwrg$historyMoved;

    @Inject(method = "onEdited", at = @At("HEAD"), cancellable = true)
    private void kwrg$onChatEdited(String newText, CallbackInfo ci) {
        String value = input.getValue();
        String clamped = SvgImage.Draft.clamp(value);
        if (!clamped.equals(value)) {
            int cursor = SvgImage.Draft.clampedCursor(value, input.getCursorPosition());
            input.setValue(clamped);
            input.moveCursorTo(cursor, false);
            ChatNotifier.send("§e[SVG] 每条消息最多包含 " + SvgMessage.MAX_IMAGES + " 张图片", NotificationType.ERR);
            ci.cancel();
            return;
        }
        SvgImage.Draft.retain(value);
        ChatTypingManager.onTextChanged(newText);
    }

    @Inject(method = "removed", at = @At("TAIL"))
    private void kwrg$onChatRemoved(CallbackInfo ci) {
        ChatTypingManager.onChatClosed();
        this.kwrg$draftBuffer = null;
        this.kwrg$historyMoved = false;
        SvgImage.Draft.clear();
    }

    @ModifyArg(method = "handleChatInput", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent;addRecentChat(Ljava/lang/String;)V"))
    private String kwrg$historyText(String text) {
        return SvgImage.History.prepare(text);
    }

    @Inject(method = "handleChatInput", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent;addRecentChat(Ljava/lang/String;)V",
            shift = At.Shift.AFTER))
    private void kwrg$recordHistory(String text, boolean addToHistory, CallbackInfo ci) {
        var recent = Minecraft.getInstance().gui.hud.getChat().getRecentChat();
        SvgImage.History.commit(recent.peekLast());
    }

    @Inject(method = "moveInHistory", at = @At("HEAD"))
    private void kwrg$beforeMoveInHistory(int offset, CallbackInfo ci) {
        var recent = Minecraft.getInstance().gui.hud.getChat().getRecentChat();
        int size = recent.size();
        int next = Mth.clamp(this.historyPos + offset, 0, size);
        this.kwrg$historyMoved = next != this.historyPos;
        if (this.kwrg$historyMoved && this.historyPos == size) {
            // 首次离开当前输入草稿进入历史记录时，保存其中的 SVG 图片快照。
            this.kwrg$draftBuffer = SvgImage.Draft.snapshot(this.input.getValue());
        }
    }

    @Inject(method = "moveInHistory", at = @At("RETURN"))
    private void kwrg$afterMoveInHistory(int offset, CallbackInfo ci) {
        if (!this.kwrg$historyMoved) return;
        this.kwrg$historyMoved = false;
        // 功能关闭时保留原版纯文本 [svg]，避免输入框出现无法渲染的私有区占位符。
        if (!SvgInChatModule.enabled()) return;
        var recent = Minecraft.getInstance().gui.hud.getChat().getRecentChat();
        int size = recent.size();
        if (this.historyPos == size) {
            // 按下方向键回到未发送草稿时，恢复之前暂存的 SVG 图片。
            if (this.kwrg$draftBuffer != null) {
                this.input.setValue(SvgImage.Draft.restore(this.kwrg$draftBuffer));
            }
            return;
        }
        if (this.historyPos >= 0 && this.historyPos < size) {
            SvgMessage snapshot = SvgImage.History.get(recent.get(this.historyPos));
            if (snapshot != null) {
                this.input.setValue(SvgImage.Draft.restore(snapshot));
                // 与原版 moveInHistory 保持一致，恢复历史条目后不自动弹出命令补全。
                this.commandSuggestions.setAllowSuggestions(false);
            }
        }
    }

    // 同时覆盖原版保存的 latestDraft 与临时保留的 ChatScreen.initial。
    @ModifyExpressionValue(method = "removed", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/EditBox;getValue()Ljava/lang/String;"))
    private String kwrg$savedText(String text) {
        return SvgImage.Draft.saveForReopen(text);
    }

    @ModifyArg(method = "init", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/EditBox;setValue(Ljava/lang/String;)V"))
    private String kwrg$reopenDraft(String initial) {
        return SvgInChatModule.enabled() ? SvgImage.Draft.reopen(initial) : initial;
    }

    @Inject(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CommandSuggestions;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V"))
    private void kwrg$drawDraft(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        SvgChatRenderer.drawDraft(graphics, Minecraft.getInstance(), input);
    }

    @Inject(method = "keyPressed", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/ChatScreen;handleChatInput(Ljava/lang/String;Z)V"),
            cancellable = true)
    private void kwrg$validateSvgSubmit(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        // 在命令补全处理完回车后、真正提交聊天前校验发送目标，避免阻断补全候选确认。
        if (!SvgImage.Draft.has()) return;
        String value = input.getValue().stripLeading();
        if (SvgImage.Draft.count(value) <= 0) return;
        boolean irc = value.startsWith("/") ? value.startsWith("/ic ") || value.startsWith("/icall ")
                : IrcClient.isIrcChatActive;
        if (!irc) {
            ChatNotifier.send("§e[SVG] 图片仅支持 IRC 频道、/ic 和 /icall", NotificationType.ERR);
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void kwrg$onKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (event.isCopy() || event.isCut()) {
            if (input.isFocused()) SvgImage.Draft.copySelection(input.getHighlighted());
            return;
        }
        if (!event.isPaste()) return;
        String clipboard = Minecraft.getInstance().keyboardHandler.getClipboard();
        SvgMessage copied = SvgImage.Draft.copiedSelection(clipboard);
        if (copied == null) {
            // 优先识别系统剪贴板直接复制的 .svg 文件（CF_HDROP），其次识别本地 .svg 文件路径文本。
            List<Path> files = FileUtil.readClipboardFiles(".svg", SvgMessage.MAX_IMAGES + 1);
            if (files.isEmpty() && !SvgImage.Draft.looksLikeSvg(clipboard)) {
                files = SvgImage.Draft.localSvgPaths(clipboard);
            }
            if (!files.isEmpty()) {
                cir.setReturnValue(true);
                kwrg$insertSvgFiles(files);
                return;
            }
        }
        if (copied == null && !SvgImage.Draft.looksLikeSvg(clipboard)) return;
        cir.setReturnValue(true);
        if (!SvgInChatModule.enabled()) {
            ChatNotifier.send("§e[SVG] 聊天内 SVG 渲染已在功能面板关闭", NotificationType.ERR);
            return;
        }
        String value = input.getValue();
        String selected = input.getHighlighted();
        int added = copied == null ? 1 : copied.images().size();
        if (SvgImage.Draft.count(value) - SvgImage.Draft.count(selected) + added > SvgMessage.MAX_IMAGES) {
            ChatNotifier.send("§e[SVG] 每条消息最多粘贴 " + SvgMessage.MAX_IMAGES + " 张图片", NotificationType.ERR);
            return;
        }
        if (copied != null) {
            // 原版 insertText 会截断超长内容，先确保整个图文选区都能放下。
            int available = ((EditBoxAccessor) input).kwrg$getMaxLength() - value.length() + selected.length();
            if (clipboard.length() > available) {
                ChatNotifier.send("§e[SVG] 输入框剩余空间不足，无法粘贴完整选区", NotificationType.ERR);
                return;
            }
            input.insertText(SvgImage.Draft.insert(copied, value));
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

    @Override
    public void onFilesDrop(List<Path> paths) {
        super.onFilesDrop(paths);
        if (paths == null || paths.isEmpty() || input == null || !input.isVisible()) return;
        List<Path> svgFiles = FileUtil.filterLocalFiles(paths, ".svg", SvgMessage.MAX_IMAGES + 1);
        if (!svgFiles.isEmpty()) {
            kwrg$insertSvgFiles(svgFiles);
        }
    }

    @Unique
    private void kwrg$insertSvgFiles(List<Path> files) {
        if (!SvgInChatModule.enabled()) {
            ChatNotifier.send("§e[SVG] 聊天内 SVG 渲染已在功能面板关闭", NotificationType.ERR);
            return;
        }
        String value = input.getValue();
        String selected = input.getHighlighted();
        if (SvgImage.Draft.count(value) - SvgImage.Draft.count(selected) + files.size() > SvgMessage.MAX_IMAGES) {
            ChatNotifier.send("§e[SVG] 每条消息最多粘贴 " + SvgMessage.MAX_IMAGES + " 张图片", NotificationType.ERR);
            return;
        }
        int available = ((EditBoxAccessor) input).kwrg$getMaxLength() - value.length() + selected.length();
        if (files.size() > available) {
            ChatNotifier.send("§e[SVG] 输入框已满，无法插入图片", NotificationType.ERR);
            return;
        }
        List<SvgImage> parsed = new ArrayList<>(files.size());
        int failed = 0;
        for (Path path : files) {
            SvgImage image = SvgImage.Draft.fromFile(path);
            if (image != null) parsed.add(image);
            else failed++;
        }
        if (parsed.isEmpty()) {
            ChatNotifier.send("§e[SVG] SVG 文件过大或无法解析", NotificationType.ERR);
            return;
        }
        String existing = value;
        StringBuilder markers = new StringBuilder(parsed.size());
        for (SvgImage image : parsed) {
            String marker = SvgImage.Draft.put(image, existing);
            markers.append(marker);
            existing += marker;
        }
        input.insertText(markers.toString());
        SvgImage.Draft.retain(input.getValue());
        if (failed > 0) {
            ChatNotifier.send("§e[SVG] 部分 SVG 文件过大或无法解析", NotificationType.ERR);
        }
    }
}
