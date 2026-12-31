package me.cookie.kwrg.util.svg.render;

import com.google.common.collect.MapMaker;
import me.cookie.cookieGlib.svg.gpu.SvgCompositor;
import me.cookie.kwrg.mixin.accessor.EditBoxAccessor;
import me.cookie.kwrg.module.modules.functions.SvgInChatModule;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.svg.SvgImage;
import me.cookie.kwrg.util.svg.SvgMessage;
import me.cookie.kwrg.util.svg.SvgMessageQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

public final class SvgChatRenderer {
    private static final int INDENT = 4;
    private static final System.Logger LOGGER = System.getLogger("kwrg-svg");
    private static boolean reportedDrawError;
    private static Boolean lastEnabled;
    // 光栅化可能占满两个线程，收件解码独立执行，仍由消息队列限制在途任务数。
    private static final SvgCompositor COMPOSITOR = new SvgCompositor(Executors.newFixedThreadPool(2,
            Thread.ofPlatform().daemon().name("kwrg-svg-raster-", 0).factory()));
    public static final SvgMessageQueue MESSAGES = new SvgMessageQueue(Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("kwrg-svg-decode").factory()), task -> Minecraft.getInstance().execute(task));
    // 按组件身份关联排版数据，聊天历史淘汰后即可回收。
    private static final Map<Component, Layout> ACTIVE = new MapMaker().weakKeys().makeMap();

    private record Layout(List<Component> parts, List<SvgImage> images) {}

    private record ImageRow(SvgImage image, int row, SvgChatLayout size) implements FormattedCharSequence {
        @Override
        public boolean accept(FormattedCharSink sink) {
            return true;
        }
    }

    private SvgChatRenderer() {}

    public static void clear() {
        MESSAGES.clear();
        ACTIVE.clear();
        SvgImage.Draft.clearSession();
        reportedDrawError = false;
        lastEnabled = null;
        COMPOSITOR.close();
    }

    /** 资源重载时释放 GPU 纹理和管线缓存，保留当前聊天记录中的 SVG 消息。 */
    public static void reloadResources() {
        reportedDrawError = false;
        COMPOSITOR.close();
    }

    public static void sendMessage(SvgMessage message, List<ChatNotifier.AnimatedSegment> segments, int bodyIndex) {
        String style = segments.get(bodyIndex).styleConfig();
        List<Component> parts = new ArrayList<>();
        MutableComponent root = Component.empty();
        for (int i = 0; i < message.text().size(); i++) {
            List<ChatNotifier.AnimatedSegment> part = new ArrayList<>();
            if (i == 0) part.addAll(segments.subList(0, bodyIndex));
            String text = message.text().get(i);
            if (!text.isEmpty()) part.add(new ChatNotifier.AnimatedSegment(text, style, false));
            if (i == message.images().size()) part.addAll(segments.subList(bodyIndex + 1, segments.size()));
            Component component = ChatNotifier.composeSegments(part);
            parts.add(component);
            if (i > 0) root.append(SvgMessage.TOKEN);
            root.append(component);
        }
        ACTIVE.put(root, new Layout(parts, message.images()));
        ChatNotifier.sendRawInChatScreen(root);
    }

    public static boolean hasImages(GuiMessage message) {
        return SvgInChatModule.enabled() && ACTIVE.containsKey(message.content());
    }

    private static SvgChatLayout size(Minecraft mc) {
        return SvgChatLayout.of(ChatComponent.getWidth(mc.options.chatWidth().get()),
                ChatComponent.getHeight(mc.options.chatHeightFocused().get()),
                mc.options.chatScale().get(), mc.options.chatLineSpacing().get());
    }

    public static List<FormattedCharSequence> splitLines(GuiMessage message, Minecraft mc, int maxWidth) {
        Layout layout = ACTIVE.get(message.content());
        SvgChatLayout size = size(mc);
        List<FormattedCharSequence> lines = new ArrayList<>();
        for (int i = 0; i < layout.parts.size(); i++) {
            Component part = layout.parts.get(i);
            if (!part.getString().isEmpty()) {
                GuiMessage text = new GuiMessage(message.addedTime(), part, message.signature(), message.source(), message.tag());
                lines.addAll(ChatNotifier.splitLines(text, mc.font, maxWidth));
            }
            if (i < layout.images.size()) {
                for (int row = 0; row < size.rows(); row++) {
                    lines.add(new ImageRow(layout.images.get(i), row, size));
                }
            }
        }
        return lines;
    }

    /** 聊天记录、灵动岛和输入栏共享上传预算，必须在提交任何一处的绘制指令之前推进。 */
    public static void beginFrame() {
        boolean enabled = SvgInChatModule.enabled();
        if (lastEnabled != null && lastEnabled != enabled) {
            // 开关状态切换时立即释放旧纹理并重排聊天行，避免关闭后残留图片或大段空白占位行。
            if (!enabled && COMPOSITOR.hasWork()) COMPOSITOR.close();
            if (!ACTIVE.isEmpty()) refreshChat();
        }
        lastEnabled = enabled;
        if (!enabled) {
            if (COMPOSITOR.hasWork()) COMPOSITOR.close();
            return;
        }
        if (SvgImage.Draft.has() || !ACTIVE.isEmpty() || COMPOSITOR.hasWork()) COMPOSITOR.beginFrame();
    }

    private static void refreshChat() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gui != null && mc.gui.hud != null) {
            mc.gui.hud.getChat().rescaleChat();
        }
    }

    public static void draw(GuiGraphicsExtractor graphics, Minecraft mc, List<GuiMessage.Line> trimmed,
                            int scrollPos, int linesPerPage, int guiTicks, boolean foreground) {
        if (!SvgInChatModule.enabled() || ACTIVE.isEmpty()) return;
        int visible = Math.min(trimmed.size() - scrollPos, linesPerPage);
        if (visible <= 0) return;
        float scale = mc.options.chatScale().get().floatValue();
        int bottom = Mth.floor((graphics.guiHeight() - 40) / scale);
        SvgChatLayout viewport = size(mc);
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(scale, scale);
        graphics.enableScissor(INDENT, bottom - linesPerPage * viewport.lineHeight(), INDENT + viewport.width(), bottom);
        try {
            long now = System.currentTimeMillis();
            for (int i = visible - 1; i >= 0; i--) {
                GuiMessage.Line line = trimmed.get(i + scrollPos);
                if (!(line.content() instanceof ImageRow row)) continue;
                // 即使第一行滚出了视口，也能从第一条可见行反推出整张图的原点。
                if (i != visible - 1 && row.row != 0) continue;
                int alpha = 255;
                if (!foreground) {
                    float fade = Mth.clamp((200 - (guiTicks - line.addedTime())) / 20f, 0f, 1f);
                    alpha = (int) (255 * fade * fade * (mc.options.chatOpacity().get() * 0.9 + 0.1));
                }
                int top = row.size.imageTop(bottom, i, row.row);
                drawImage(graphics, row.image, INDENT, top, row.size.width(), row.size.height(), alpha, now, scale);
            }
        } finally {
            graphics.disableScissor();
            pose.popMatrix();
        }
    }

    private static void drawImage(GuiGraphicsExtractor graphics, SvgImage image, int x, int y, int width,
                                  int height, int alpha, long now, float scale) {
        if (!SvgInChatModule.enabled()) return;
        try {
            COMPOSITOR.draw(graphics, image.document(), x, y, width, height, alpha,
                    image.animated() ? image.elapsed(now) : 0, scale);
        } catch (RuntimeException error) {
            if (!reportedDrawError) LOGGER.log(System.Logger.Level.WARNING, "绘制聊天图片失败", error);
            reportedDrawError = true;
        }
    }

    public record Preview(SvgImage image, int width, int height) {
        public void draw(GuiGraphicsExtractor graphics, int x, int y, int alpha) {
            drawImage(graphics, image, x, y, width, height, alpha, System.currentTimeMillis(), 1f);
        }
    }

    public static Preview islandPreview(Minecraft mc) {
        if (!SvgImage.Draft.has() || !(mc.gui.screen() instanceof ChatScreen chat)
                || !(chat.getFocused() instanceof EditBox input) || !input.isVisible() || !SvgInChatModule.enabled()) return null;
        return preview(mc, input, size(mc));
    }

    private static Preview preview(Minecraft mc, EditBox input, SvgChatLayout size) {
        SvgImage image = SvgImage.Draft.nearest(input.getValue(), input.getCursorPosition());
        if (image == null) return null;
        float scale = size.previewScale(mc.options.chatScale().get().floatValue());
        return new Preview(image, Math.max(1, Math.round(size.width() * scale)),
                Math.max(1, Math.round(size.height() * scale)));
    }

    public static void drawDraft(GuiGraphicsExtractor graphics, Minecraft mc, EditBox input) {
        if (!SvgInChatModule.enabled() || !SvgImage.Draft.has() || !input.isVisible()) return;
        String value = input.getValue();
        int first = ((EditBoxAccessor) input).kwrg$getDisplayPos();
        var font = mc.fontFilterFishy;
        int end = first + font.plainSubstrByWidth(value.substring(first), input.getInnerWidth()).length();
        SvgChatLayout size = size(mc);
        Preview preview = preview(mc, input, size);
        if (preview == null) return;
        long now = System.currentTimeMillis();
        for (int i = first; i < end; i++) {
            SvgImage image = SvgImage.Draft.get(value.charAt(i));
            if (image == null) continue;

            // 只为光标附近的图片复用预览纹理，其余缩略图按字符实际大小渲染。
            int x = input.getX() + font.width(value.substring(first, i));
            int y = input.getY();
            int width = Math.max(1, font.width(value.substring(i, i + 1)) - 1);
            graphics.fill(x, y, x + width, y + 8, 0xFF202830);
            var pose = graphics.pose();
            pose.pushMatrix();
            try {
                boolean sharePreview = image == preview.image();
                int drawW = sharePreview ? preview.width() : size.width();
                int drawH = sharePreview ? preview.height() : size.height();
                float factor = Math.min((float) width / drawW, 8f / drawH);
                pose.translate(x + (width - drawW * factor) / 2, y + (8 - drawH * factor) / 2);
                pose.scale(factor, factor);
                drawImage(graphics, image, 0, 0, drawW, drawH, 255, now, sharePreview ? 1f : factor);
            } finally {
                pose.popMatrix();
            }
        }
    }
}
