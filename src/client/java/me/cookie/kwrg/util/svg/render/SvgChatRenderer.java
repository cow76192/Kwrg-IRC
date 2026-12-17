package me.cookie.kwrg.util.svg.render;

import com.google.common.collect.MapMaker;
import me.cookie.cookieGlib.svg.gpu.SvgCompositor;
import me.cookie.kwrg.mixin.accessor.EditBoxAccessor;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.svg.SvgImage;
import me.cookie.kwrg.util.svg.SvgMessage;
import me.cookie.kwrg.util.svg.SvgMessageQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SvgChatRenderer {
    private static final int INDENT = 4;
    private static final System.Logger LOGGER = System.getLogger("kwrg-svg");
    private static boolean reportedDrawError;
    private static final ExecutorService WORKER = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "kwrg-svg-raster");
        thread.setDaemon(true);
        return thread;
    });
    private static final SvgCompositor COMPOSITOR = new SvgCompositor(WORKER);
    public static final SvgMessageQueue MESSAGES = new SvgMessageQueue(WORKER, task -> Minecraft.getInstance().execute(task));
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
        SvgImage.Draft.clear();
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
        return ACTIVE.containsKey(message.content());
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
                lines.addAll(text.splitLines(mc.font, maxWidth));
            }
            if (i < layout.images.size()) {
                for (int row = 0; row < size.rows(); row++) {
                    lines.add(new ImageRow(layout.images.get(i), row, size));
                }
            }
        }
        return lines;
    }

    public static void draw(GuiGraphicsExtractor graphics, Minecraft mc, List<GuiMessage.Line> trimmed,
                            int scrollPos, int linesPerPage, int guiTicks, boolean foreground) {
        if (ACTIVE.isEmpty() && !SvgImage.Draft.has()) return;
        COMPOSITOR.beginFrame();
        int visible = Math.min(trimmed.size() - scrollPos, linesPerPage);
        if (visible <= 0 || ACTIVE.isEmpty()) return;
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
                drawImage(graphics, row.image, INDENT, top, row.size.width(), row.size.height(), alpha, now);
            }
        } finally {
            graphics.disableScissor();
            pose.popMatrix();
        }
    }

    private static void drawImage(GuiGraphicsExtractor graphics, SvgImage image, int x, int y, int width,
                                  int height, int alpha, long now) {
        try {
            COMPOSITOR.draw(graphics, image.document(), x, y, width, height, alpha, image.animated() ? image.elapsed(now) : 0);
        } catch (RuntimeException error) {
            if (!reportedDrawError) LOGGER.log(System.Logger.Level.WARNING, "绘制聊天图片失败", error);
            reportedDrawError = true;
        }
    }

    public static void drawDraft(GuiGraphicsExtractor graphics, Minecraft mc, EditBox input) {
        if (!SvgImage.Draft.has() || !input.isVisible()) return;
        String value = input.getValue();
        int cursor = input.getCursorPosition();
        int first = ((EditBoxAccessor) input).kwrg$getDisplayPos();
        var font = mc.fontFilterFishy;
        int end = first + font.plainSubstrByWidth(value.substring(first), input.getInnerWidth()).length();
        SvgChatLayout size = size(mc);
        long now = System.currentTimeMillis();
        int nearest = -1;
        for (int i = 0; i < value.length(); i++) {
            SvgImage image = SvgImage.Draft.get(value.charAt(i));
            if (image == null) continue;
            if (nearest < 0 || Math.abs(i + 1 - cursor) < Math.abs(nearest + 1 - cursor)) nearest = i;
            if (i < first || i >= end) continue;

            // 缩略图复用大图纹理，保持原版字符宽度和鼠标命中位置。
            int x = input.getX() + font.width(value.substring(first, i));
            int y = input.getY();
            int width = Math.max(1, font.width(value.substring(i, i + 1)) - 1);
            graphics.fill(x, y, x + width, y + 8, 0xFF202830);
            var pose = graphics.pose();
            pose.pushMatrix();
            try {
                float factor = Math.min((float) width / size.width(), 8f / size.height());
                pose.translate(x + (width - size.width() * factor) / 2, y + (8 - size.height() * factor) / 2);
                pose.scale(factor, factor);
                drawImage(graphics, image, 0, 0, size.width(), size.height(), 255, now);
            } finally {
                pose.popMatrix();
            }
        }
        if (nearest < 0) return;

        // 光标旁的图片按聊天框完整尺寸预览，空间足够时避开左侧聊天历史。
        float scale = mc.options.chatScale().get().floatValue();
        int screenWidth = Mth.floor(graphics.guiWidth() / scale);
        int x = screenWidth >= size.width() * 2 + 16 ? screenWidth - size.width() - INDENT : INDENT;
        int y = Mth.floor((input.getY() - 6) / scale) - size.height();
        var pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.scale(scale, scale);
            graphics.fill(x - 2, y - 2, x + size.width() + 2, y + size.height() + 2, 0xE0101216);
            drawImage(graphics, SvgImage.Draft.get(value.charAt(nearest)), x, y, size.width(), size.height(), 255, now);
        } finally {
            pose.popMatrix();
        }
    }
}
