package me.cookie.kwrg.util;

import com.google.common.collect.MapMaker;
import me.cookie.kwrg.gui.notification.NotificationManager;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.manager.NickManager;
import me.cookie.kwrg.irc.manager.WaypointManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;
import java.util.regex.Matcher;

public class ChatNotifier {

    public static String expandCoordsShortcut(String content) {
        if (content == null || !content.trim().equalsIgnoreCase("!coords")) return content;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return content;
        var pos = mc.player.blockPosition();
        return WaypointManager.formatCoordMessage(pos.getX(), pos.getY(), pos.getZ());
    }

    private static final Queue<Component> PENDING_MESSAGES = new ConcurrentLinkedQueue<>();

    private record UrlRange(int start, int end, ClickEvent.OpenUrl click, HoverEvent.ShowText hover) {}

    public static void sendInChatScreen(String text) {
        if (text == null || text.isEmpty()) return;
        sendInChatScreen(Component.literal(text));
    }

    public static void sendInChatScreen(Component component) {
        if (component == null) return;
        sendRawInChatScreen(parseUrls(NickManager.protectComponent(component)));
    }

    public static void sendRawInChatScreen(Component component) {
        if (component == null) return;
        PENDING_MESSAGES.offer(component);
        Minecraft.getInstance().execute(ChatNotifier::flush);
    }

    public static Component parseUrls(Component component) {
        return applyLinks(component, links(component.getString()));
    }

    private static List<UrlRange> links(String text) {
        if (!text.contains("://")) return List.of();
        List<UrlRange> ranges = new ArrayList<>();
        Matcher matcher = ChatText.URL.matcher(text);
        while (matcher.find()) {
            UrlRange range = extractUrlRange(text, matcher.start(), matcher.end());
            if (range != null) {
                ranges.add(range);
            }
        }
        return ranges;
    }

    // 渐变色会把同一链接拆成许多组件。按文本偏移顺序遍历，复用解析好的点击和悬停事件，并保留已有按钮与 § 颜色状态。
    private static Component applyLinks(Component component, List<UrlRange> ranges) {
        if (ranges.isEmpty()) return component;
        MutableComponent root = Component.empty();
        component.visit(new FormattedText.StyledContentConsumer<Void>() {
            private int offset;
            private int index;

            @Override
            public Optional<Void> accept(Style baseStyle, String text) {
                Style activeStyle = baseStyle;
                int end = offset + text.length();
                for (int pos = offset; pos < end;) {
                    while (index < ranges.size() && ranges.get(index).end() <= pos) index++;
                    int next = end;
                    Style current = activeStyle;
                    if (index < ranges.size()) {
                        UrlRange range = ranges.get(index);
                        if (pos < range.start()) {
                            next = Math.min(next, range.start());
                        } else {
                            next = Math.min(next, range.end());
                            if (activeStyle.getClickEvent() == null) {
                                current = activeStyle.withClickEvent(range.click()).withHoverEvent(range.hover());
                            }
                        }
                    }
                    String slice = text.substring(pos - offset, next - offset);
                    root.append(Component.literal(slice).setStyle(current));
                    activeStyle = advanceLegacyStyle(activeStyle, baseStyle, slice);
                    pos = next;
                }
                offset = end;
                return Optional.empty();
            }
        }, Style.EMPTY);
        return root;
    }

    private static UrlRange extractUrlRange(String text, int start, int rawEnd) {
        int end = trimUrlEnd(text, start, rawEnd);
        UrlRange range = tryCreateUrlRange(text, start, end);
        if (range != null) return range;

        int schemeEnd = text.indexOf("://", start);
        if (schemeEnd < 0 || schemeEnd + 3 >= end) return null;
        int hostStart = schemeEnd + 3;
        for (char delimiter : new char[]{'[', '('}) {
            for (int i = hostStart; i < end; i++) {
                if (text.charAt(i) == delimiter && (delimiter != '[' || i > hostStart)) {
                    int candidateEnd = trimUrlEnd(text, start, i);
                    range = tryCreateUrlRange(text, start, candidateEnd);
                    if (range != null) return range;
                }
            }
        }
        return null;
    }

    private static UrlRange tryCreateUrlRange(String text, int start, int end) {
        if (end <= start) return null;
        String cleanUrl = text.substring(start, end);
        try {
            URI uri = URI.create(cleanUrl);
            if (uri.getScheme() == null || uri.getRawAuthority() == null || uri.getRawAuthority().isBlank()) return null;
            return new UrlRange(start, end, new ClickEvent.OpenUrl(uri),
                    new HoverEvent.ShowText(Component.literal("点击打开网页:\n" + cleanUrl)));
        } catch (IllegalArgumentException ignored) {
            // 无效地址保留为普通文字。
            return null;
        }
    }

    private static int trimUrlEnd(String text, int start, int end) {
        while (end > start) {
            char last = text.charAt(end - 1);
            if (last == '.' || last == ',' || last == ';' || last == ':' || last == '!'
                    || last == '?' || last == '\'' || last == '"' || last == '(' || last == '[') {
                end--;
                continue;
            }
            if (last == ')' && countChar(text, start, end, ')') > countChar(text, start, end, '(')) {
                end--;
                continue;
            }
            if (last == ']' && countChar(text, start, end, ']') > countChar(text, start, end, '[')) {
                end--;
                continue;
            }
            break;
        }
        return end;
    }

    private static int countChar(String text, int start, int end, char target) {
        int count = 0;
        for (int i = start; i < end; i++) {
            if (text.charAt(i) == target) count++;
        }
        return count;
    }

    private static Style advanceLegacyStyle(Style current, Style base, String slice) {
        Style result = current;
        for (int i = 0; i < slice.length() - 1; i++) {
            if (slice.charAt(i) != '§') continue;
            ChatFormatting fmt = ChatFormatting.getByCode(slice.charAt(++i));
            if (fmt == null) continue;
            result = fmt == ChatFormatting.RESET ? base : result.applyLegacyFormat(fmt);
        }
        return result;
    }

    public static void send(String message, NotificationType type) {
        send(message, type, false);
    }

    public static void send(String message, NotificationType type, boolean isAutoDuration) {
        if (message == null || message.isBlank()) return;

        String[] split = splitTitleAndSubtitle(message);
        NotificationManager.send(type, split[0], split[1], isAutoDuration);
    }

    public static void send(String message, NotificationType type, long durationMs) {
        if (message == null || message.isBlank()) return;

        String[] split = splitTitleAndSubtitle(message);
        NotificationManager.send(type, split[0], split[1], null, durationMs);
    }

    public static void send(Component component, NotificationType type) {
        send(component, type, false);
    }

    public static void send(Component component, NotificationType type, boolean isAutoDuration) {
        if (component == null) return;

        String raw = component.getString().trim();
        if (raw.isBlank()) return;

        String[] split = splitTitleAndSubtitle(raw);

        if (split[1].isEmpty()) {
            NotificationManager.send(type, component, Component.empty(), isAutoDuration);
        } else {
            NotificationManager.send(type, Component.literal(split[0]), Component.literal(split[1]), isAutoDuration);
        }
    }

    public static void send(Component component, NotificationType type, long durationMs) {
        if (component == null) return;

        String raw = component.getString().trim();
        if (raw.isBlank()) return;

        String[] split = splitTitleAndSubtitle(raw);

        if (split[1].isEmpty()) {
            NotificationManager.send(type, component, Component.empty(), null, durationMs);
        } else {
            NotificationManager.send(type, Component.literal(split[0]), Component.literal(split[1]), null, durationMs);
        }
    }

    private static String[] splitTitleAndSubtitle(String rawMessage) {
        String clean = rawMessage.replaceAll("§[0-9a-fk-or]", "").trim();
        clean = clean.replaceFirst("^(?:\\[IRC\\]|\\[Kwrg\\])\\s*", "");

        String title = clean;
        String subtitle = "";

        if (clean.contains(" | ")) {
            String[] parts = clean.split(" \\| ", 2);
            title = parts[0].trim();
            subtitle = parts[1].trim();
        } else if (clean.contains(" -> ")) {
            String[] parts = clean.split(" -> ", 2);
            title = parts[0].trim();
            subtitle = parts[1].trim();
        } else if (clean.contains(": ")) {
            String[] parts = clean.split(": ", 2);
            title = parts[0].trim();
            subtitle = parts[1].trim();
        }

        return new String[]{title, subtitle};
    }

    public record AnimatedSegment(String text, String styleConfig, boolean isRaw, Style overrideStyle) {
        public AnimatedSegment(String text, String styleConfig, boolean isRaw) {
            this(text, styleConfig, isRaw, null);
        }
    }

    // 以组件身份绑定动画。相同正文、历史重排和异步插入的图片不会串用动画。
    private static final Map<Component, List<Supplier<Component>>> ANIMATIONS = new MapMaker().weakKeys().makeMap();

    private static Component buildSegment(AnimatedSegment segment, String text) {
        Component part = segment.isRaw() ? Component.literal(text) : ColorUtil.applyStyle(text, segment.styleConfig());
        return segment.overrideStyle() == null ? part : part.copy().setStyle(segment.overrideStyle());
    }

    /** 普通消息和图片之间的每一段文字共用这条排版路径。 */
    public static Component composeSegments(List<AnimatedSegment> segments) {
        MutableComponent root = Component.empty();
        List<Supplier<Component>> frames = null;
        for (AnimatedSegment segment : segments) {
            String text = ChatText.outsideLinks(segment.text(), NickManager::protectText);
            Component part = buildSegment(segment, text);
            List<UrlRange> urls = text.contains("://") ? links(part.getString()) : List.of();
            Component initial = applyLinks(part, urls);
            if (!segment.isRaw() && ColorUtil.isAnimatedStyle(segment.styleConfig())) {
                if (frames == null) {
                    frames = new ArrayList<>(segments.size());
                    for (Component fixed : root.getSiblings()) frames.add(() -> fixed);
                }
                frames.add(() -> applyLinks(buildSegment(segment, text), urls));
            } else if (frames != null) {
                frames.add(() -> initial);
            }
            root.append(initial);
        }
        if (frames != null) ANIMATIONS.put(root, frames);
        return root;
    }

    public static Component buildSegmentsComponent(List<AnimatedSegment> segments) {
        return segments == null || segments.isEmpty() ? Component.empty() : composeSegments(segments);
    }

    public static void sendAnimatedInChatScreen(List<AnimatedSegment> segments) {
        if (segments == null || segments.isEmpty()) return;
        sendRawInChatScreen(composeSegments(segments));
    }

    public static boolean hasAnimation(GuiMessage message) {
        return ANIMATIONS.containsKey(message.content());
    }

    public static List<FormattedCharSequence> splitLines(GuiMessage message, Font font, int width) {
        List<FormattedCharSequence> lines = message.splitLines(font, width);
        var frames = ANIMATIONS.get(message.content());
        if (frames == null || lines.isEmpty()) return lines;

        // 每段只在可见时更新，各行共享同一帧。窗口宽度变化时会重新排版并生成新的缓存。
        class FrameLines {
            long updated = System.nanoTime();
            List<FormattedCharSequence> current = lines;

            FormattedCharSequence line(int index) {
                long now = System.nanoTime();
                if (now - updated >= 25_000_000L) {
                    MutableComponent root = Component.empty();
                    for (var frame : frames) root.append(frame.get());
                    current = new GuiMessage(message.addedTime(), root, message.signature(), message.source(), message.tag())
                            .splitLines(font, width);
                    updated = now;
                }
                return index < current.size() ? current.get(index) : lines.get(index);
            }
        }
        FrameLines cache = new FrameLines();
        List<FormattedCharSequence> animated = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            int index = i;
            animated.add(sink -> cache.line(index).accept(sink));
        }
        return animated;
    }

    public static void flush() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.level != null) {
            Component msg;
            while ((msg = PENDING_MESSAGES.poll()) != null) {
                mc.gui.hud.getChat().addClientSystemMessage(msg);
            }
        }
    }
}
