package me.cookie.kwrg.util.svg;

import me.cookie.cookieGlib.svg.SvgParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class SvgImage {

    public static final int MAX_PAYLOAD_CHARS = 262144;

    private final String source;
    private final SvgParser.Document document;
    private volatile long firstSeenMs;

    private SvgImage(String source, SvgParser.Document document) {
        this.source = source;
        this.document = document;
    }

    public static final class Draft {
        // 输入框里每张图只占一个字符，编辑、选区和光标移动都交给原版处理。
        private static final Map<Character, SvgImage> images = new HashMap<>();
        private static char next = '\uE000';

        private Draft() {
        }

        public static String put(SvgImage image, String text) {
            char marker;
            do {
                marker = next;
                next = next == '\uF8FF' ? '\uE000' : (char) (next + 1);
            } while (images.containsKey(marker) || text.indexOf(marker) >= 0);
            images.put(marker, image);
            return String.valueOf(marker);
        }

        public static SvgImage get(char marker) {
            return images.get(marker);
        }

        public static boolean has() {
            return !images.isEmpty();
        }

        public static int count(String text) {
            int count = 0;
            for (int i = 0; i < text.length(); i++) {
                if (get(text.charAt(i)) != null) count++;
            }
            return count;
        }

        public static String plainText(String text) {
            for (char marker : images.keySet()) {
                text = text.replace(String.valueOf(marker), SvgMessage.TOKEN);
            }
            return text;
        }

        public static void retain(String text) {
            images.keySet().removeIf(marker -> text.indexOf(marker) < 0);
        }

        public static void clear() {
            images.clear();
        }

        /** 将历史或暂存消息中的文本与 SVG 图片重新注册为输入框占位符，恢复完整草稿内容。 */
        public static String restore(SvgMessage message) {
            clear();
            List<String> parts = message.text();
            List<SvgImage> list = message.images();
            // 先拼出完整正文，确保新分配的私有区占位字符不与正文内任何字符冲突。
            String existing = String.join("", parts);
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < parts.size(); i++) {
                out.append(parts.get(i));
                if (i < list.size()) {
                    out.append(put(list.get(i), existing));
                }
            }
            return out.toString();
        }

        public static boolean looksLikeSvg(String text) {
            if (text == null) {
                return false;
            }
            String value = text.trim();
            if (value.isEmpty() || value.length() > MAX_PAYLOAD_CHARS) {
                return false;
            }
            String lower = value.toLowerCase(java.util.Locale.ROOT);
            return lower.startsWith("data:image/svg+xml;base64,")
                    || lower.startsWith("data:image/svg+xml,")
                    || lower.contains("<svg")
                    || value.startsWith("v1:");
        }

        public static SvgImage fromClipboard(String text) {
            if (text == null) {
                return null;
            }
            String value = text.trim();
            if (value.isEmpty() || value.length() > MAX_PAYLOAD_CHARS) {
                return null;
            }
            try {
                String lower = value.toLowerCase(java.util.Locale.ROOT);
                if (lower.startsWith("data:image/svg+xml;base64,")) {
                    byte[] bytes = Base64.getDecoder().decode(value.substring("data:image/svg+xml;base64,".length()));
                    return of(new String(bytes, StandardCharsets.UTF_8));
                }
                if (lower.startsWith("data:image/svg+xml,")) {
                    return of(value.substring("data:image/svg+xml,".length()));
                }
                if (lower.contains("<svg")) {
                    return of(value.substring(lower.indexOf("<svg")));
                }
                if (value.startsWith("v1:")) {
                    return decode(value);
                }
            } catch (RuntimeException e) {
                return null;
            }
            return null;
        }

        public static SvgImage fromPath(String rawPath) {
            if (rawPath == null) {
                return null;
            }
            String value = rawPath.trim();
            if (value.isEmpty()) {
                return null;
            }
            if (value.length() > 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1).trim();
            }
            if (!value.toLowerCase(java.util.Locale.ROOT).endsWith(".svg")) {
                return null;
            }
            try {
                java.nio.file.Path path = java.nio.file.Path.of(value).toAbsolutePath().normalize();
                if (!java.nio.file.Files.isRegularFile(path) || !java.nio.file.Files.isReadable(path)) {
                    return null;
                }
                long size = java.nio.file.Files.size(path);
                if (size <= 0L || size > SvgParser.MAX_SOURCE) {
                    return null;
                }
                byte[] bytes = java.nio.file.Files.readAllBytes(path);
                return of(new String(bytes, StandardCharsets.UTF_8));
            } catch (java.io.IOException | RuntimeException e) {
                return null;
            }
        }
    }

    /** 按原版聊天历史队列中保存的字符串对象身份关联 SVG 快照，历史条目被淘汰后自动回收。 */
    public static final class History {
        private static final ReferenceQueue<String> QUEUE = new ReferenceQueue<>();
        private static final Map<WeakIdentityKey, SvgMessage> ENTRIES = new HashMap<>();
        private static SvgMessage pending;

        private History() {
        }

        /** 在写入原版历史前提取 SVG 快照；含图片时返回独立字符串实例，避免与旧的 [svg] 条目引用冲突。 */
        public static String prepare(String draftText) {
            SvgMessage message = SvgMessage.fromDraft(draftText);
            if (message.images().isEmpty()) {
                pending = null;
                return draftText;
            }
            pending = message;
            return new String(message.content());
        }

        /** 在原版 addRecentChat 完成后绑定到队列尾部实际保留的字符串对象（兼容连续相同文本去重）。 */
        public static void commit(String storedEntry) {
            expunge();
            SvgMessage message = pending;
            pending = null;
            if (storedEntry == null) return;
            if (message == null) {
                ENTRIES.remove(new WeakIdentityKey(storedEntry, null));
            } else {
                ENTRIES.put(new WeakIdentityKey(storedEntry, QUEUE), message);
            }
        }

        /** 根据原版 recentChat 中取出的字符串实例查找对应的 SVG 快照。 */
        public static SvgMessage get(String storedEntry) {
            expunge();
            if (storedEntry == null) return null;
            return ENTRIES.get(new WeakIdentityKey(storedEntry, null));
        }

        public static void clear() {
            ENTRIES.clear();
            pending = null;
            while (QUEUE.poll() != null) {
                // 清空引用队列
            }
        }

        private static void expunge() {
            WeakIdentityKey stale;
            while ((stale = (WeakIdentityKey) QUEUE.poll()) != null) {
                ENTRIES.remove(stale);
            }
        }

        private static final class WeakIdentityKey extends WeakReference<String> {
            private final int hash;

            WeakIdentityKey(String referent, ReferenceQueue<String> queue) {
                super(referent, queue);
                this.hash = System.identityHashCode(referent);
            }

            @Override
            public int hashCode() {
                return hash;
            }

            @Override
            public boolean equals(Object other) {
                if (this == other) return true;
                if (!(other instanceof WeakIdentityKey key)) return false;
                String value = get();
                return value != null && value == key.get();
            }
        }
    }

    public static SvgImage decode(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("empty payload");
        }
        String raw = payload.trim();
        if (!raw.startsWith("v1:")) {
            throw new IllegalArgumentException("unsupported payload version");
        }
        String body = raw.substring(3);
        if (body.length() > MAX_PAYLOAD_CHARS) {
            throw new IllegalArgumentException("payload too large");
        }
        byte[] compressed = Base64.getDecoder().decode(body);
        String source;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            int total = 0;
            while ((read = in.read(buffer)) > 0) {
                total += read;
                if (total > SvgParser.MAX_SOURCE) {
                    throw new IllegalArgumentException("svg too large");
                }
                out.write(buffer, 0, read);
            }
            source = out.toString(StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("payload corrupt", e);
        }
        return of(source);
    }

    public static SvgImage of(String source) {
        SvgParser.Document document = SvgParser.parse(source);
        return new SvgImage(source, document);
    }

    public static String encode(String source) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("empty svg");
        }
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (GZIPOutputStream out = new GZIPOutputStream(buffer)) {
                out.write(source.getBytes(StandardCharsets.UTF_8));
            }
            return "v1:" + Base64.getEncoder().encodeToString(buffer.toByteArray());
        } catch (Exception e) {
            throw new IllegalArgumentException("payload encode failed", e);
        }
    }

    public String source() {
        return source;
    }

    public SvgParser.Document document() {
        return document;
    }

    public boolean animated() {
        return document.animated();
    }

    public long elapsed(long now) {
        if (firstSeenMs == 0L) {
            firstSeenMs = now;
        }
        return Math.max(0L, now - firstSeenMs);
    }
}
