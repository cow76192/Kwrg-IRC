package me.cookie.kwrg.util.svg.render;

import me.cookie.cookieGlib.svg.gpu.SvgCompositor;
import me.cookie.kwrg.util.svg.SvgImage;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;

import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SvgChatRenderer {

    private static final int HUD_VISIBLE_TICKS = 200;
    private static final int MESSAGE_INDENT = 4;
    private static final int HUD_FADE_TICKS = 20;
    private static final int MAX_ACTIVE = 100;
    private static final int MAX_DECODES = 8;
    private static final java.util.concurrent.atomic.AtomicInteger DECODES = new java.util.concurrent.atomic.AtomicInteger();

    private static final Map<Component, SvgImage> ACTIVE = new IdentityHashMap<>();
    private static final ExecutorService WORKER = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "kwrg-svg-raster");
        thread.setDaemon(true);
        return thread;
    });

    private static final SvgCompositor COMPOSITOR = new SvgCompositor(WORKER);

    private SvgChatRenderer() {
    }

    public static void bind(Component component, SvgImage image) {
        if (component == null || image == null) {
            return;
        }
        ACTIVE.put(component, image);
        while (ACTIVE.size() > MAX_ACTIVE) {
            Component first = ACTIVE.keySet().iterator().next();
            ACTIVE.remove(first);
        }
    }

    public static void clear() {
        COMPOSITOR.close();
        ACTIVE.clear();
    }

    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("kwrg-svg");
    private static final java.util.Map<String, Integer> FAIL_COUNTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int FAIL_LIMIT = 20;

    private static void fail(String key, String message, Throwable error) {
        int count = FAIL_COUNTS.merge(key, 1, Integer::sum);
        if (count <= FAIL_LIMIT) {
            LOGGER.error("[SVG] {} {}", key, message, error);
        } else if (count == FAIL_LIMIT + 1) {
            LOGGER.error("[SVG] {} further messages suppressed", key);
        }
    }

    public static void decodeAsync(String payload, java.util.function.Consumer<SvgImage> onDone) {
        decodeAsync(payload, onDone, () -> {
        });
    }

    public static void decodeAsync(String payload, java.util.function.Consumer<SvgImage> onDone, Runnable onFail) {
        if (DECODES.get() >= MAX_DECODES) {
            Minecraft.getInstance().execute(onFail);
            return;
        }
        DECODES.incrementAndGet();
        WORKER.submit(() -> {
            try {
                SvgImage image;
                try {
                    image = SvgImage.decode(payload);
                } catch (RuntimeException e) {
                    fail("decode", "payload rejected: " + e.getMessage(), e);
                    Minecraft.getInstance().execute(onFail);
                    return;
                }
                Minecraft.getInstance().execute(() -> onDone.accept(image));
            } finally {
                DECODES.decrementAndGet();
            }
        });
    }

    public static void sendMessage(SvgImage image, Component prefix) {
        if (image == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        int lines = reservedLines(image, mc);
        image.blockLines(lines);
        MutableComponent component = prefix == null ? Component.empty() : prefix.copy();
        for (int i = 0; i < lines; i++) {
            component.append("\n ");
        }
        bind(component, image);
        ChatNotifier.sendRawInChatScreen(component);
    }

    private static int reservedLines(SvgImage image, Minecraft mc) {
        double scale = Math.max(0.1, mc.options.chatScale().get());
        int lineHeight = Math.max(1, (int) (9.0 * (mc.options.chatLineSpacing().get() + 1.0)));
        int maxWidth = Mth.ceil(ChatComponent.getWidth(mc.options.chatWidth().get()) / scale);
        int maxHeight = Mth.ceil(ChatComponent.getHeight(mc.options.chatHeightFocused().get()) / scale) - lineHeight * 2;
        if (maxHeight < lineHeight * 2) {
            maxHeight = lineHeight * 2;
        }
        float baseWidth = Math.max(1.0f, image.baseWidth());
        float baseHeight = Math.max(1.0f, image.baseHeight());
        double fit = Math.min(maxWidth / (double) baseWidth, maxHeight / (double) baseHeight);
        int displayWidth = Math.max(1, (int) Math.round(baseWidth * fit));
        int displayHeight = Math.max(1, (int) Math.round(baseHeight * fit));
        int lines = Math.max(1, (int) Math.ceil(displayHeight / (double) lineHeight));
        return lines;
    }

    public static void draw(GuiGraphicsExtractor graphics, Minecraft mc, List<GuiMessage.Line> trimmed,
                            int scrollPos, int linesPerPage, int guiTicks, boolean foreground) {
        try {
            drawInternal(graphics, mc, trimmed, scrollPos, linesPerPage, guiTicks, foreground);
        } catch (RuntimeException e) {
            fail("draw-crash", "draw failed: " + e.getClass().getSimpleName() + " " + e.getMessage(), e);
        }
    }

    private static void drawInternal(GuiGraphicsExtractor graphics, Minecraft mc, List<GuiMessage.Line> trimmed,
                                     int scrollPos, int linesPerPage, int guiTicks, boolean foreground) {
        if (trimmed == null || trimmed.isEmpty()) {
            clear();
            return;
        }
        if (ACTIVE.isEmpty()) {
            return;
        }
        COMPOSITOR.beginFrame();
        double scale = Math.max(0.1, mc.options.chatScale().get());
        int lineHeight = Math.max(1, (int) (9.0 * (mc.options.chatLineSpacing().get() + 1.0)));
        int chatBottom = Mth.floor((graphics.guiHeight() - 40) / scale);
        int maxWidth = Mth.ceil(ChatComponent.getWidth(mc.options.chatWidth().get()) / scale);
        org.joml.Matrix3x2fStack pose = graphics.pose();
        boolean needPose = Math.abs(pose.m00() - (float) scale) > 0.001f;
        boolean scissored = false;
        pose.pushMatrix();
        try {
            if (needPose) {
                pose.scale((float) scale, (float) scale);
            }

            int visible = Math.min(trimmed.size() - scrollPos, Math.max(0, linesPerPage));
            if (!foreground) {
                int screenBottom = Mth.floor(graphics.guiHeight() - 40.0f);
                int screenTop = Mth.floor((chatBottom - visible * (float) lineHeight) * (float) scale);
                if (screenBottom > screenTop && graphics.guiWidth() > 0) {
                    graphics.enableScissor(0, screenTop, graphics.guiWidth(), screenBottom);
                    scissored = true;
                }
            }
            Map<GuiMessage, int[]> groups = new LinkedHashMap<>();
            Map<GuiMessage, SvgImage> images = new LinkedHashMap<>();
            for (int i = visible - 1; i >= 0; i--) {
                int index = i + scrollPos;
                if (index < 0 || index >= trimmed.size()) {
                    continue;
                }
                GuiMessage.Line line = trimmed.get(index);
                if (line == null || line.parent() == null) {
                    continue;
                }
                GuiMessage parent = line.parent();
                SvgImage image = ACTIVE.get(parent.content());
                if (image == null) {
                    continue;
                }
                images.put(parent, image);
                int[] span = groups.get(parent);
                if (span == null) {
                    groups.put(parent, new int[]{i, i});
                } else {
                    span[0] = Math.min(span[0], i);
                    span[1] = Math.max(span[1], i);
                }
            }
            if (groups.isEmpty()) {
                return;
            }

            long now = System.currentTimeMillis();
            for (Map.Entry<GuiMessage, int[]> entry : groups.entrySet()) {
                int[] span = entry.getValue();
                SvgImage image = images.get(entry.getKey());
                if (image == null) {
                    continue;
                }
                int alpha = 255;
                if (!foreground) {
                    int age = guiTicks - entry.getKey().addedTime();
                    if (age > HUD_VISIBLE_TICKS) {
                        continue;
                    }
                    float fade = Mth.clamp((float) (HUD_VISIBLE_TICKS - age) / (float) HUD_FADE_TICKS, 0.0f, 1.0f);
                    double opacity = mc.options.chatOpacity().get();
                    alpha = (int) Math.round(255.0 * fade * opacity);
                    if (alpha < 8) {
                        continue;
                    }
                }
                int imageTop = chatBottom - (span[0] + Math.max(1, image.blockLines())) * lineHeight;
                int top = Math.max(imageTop, chatBottom - (span[1] + 1) * lineHeight);
                int bottom = chatBottom - span[0] * lineHeight;
                int rectHeight = Math.max(lineHeight, bottom - top);
                float aspect = Math.max(0.05f, image.aspect());
                int width = Math.min(maxWidth, Math.max(1, Math.round(rectHeight / aspect)));
                int blockHeight = Math.max(1, Math.round(width * aspect));
                if (blockHeight > rectHeight) {
                    blockHeight = rectHeight;
                    width = Math.min(maxWidth, Math.max(1, Math.round(blockHeight / aspect)));
                }
                int drawTop = bottom - blockHeight;
                COMPOSITOR.draw(graphics, image.document(), MESSAGE_INDENT, drawTop, width, blockHeight,
                        alpha, image.animated() ? image.elapsed(now) : 0L);
            }
        } finally {
            if (scissored) {
                graphics.disableScissor();
            }
            pose.popMatrix();
        }
    }
}
