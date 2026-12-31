package me.cookie.kwrg.util.svg;

import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.kwrg.util.FileUtil;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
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
        private static final String DATA_URL_PREFIX = "data:image/svg+xml";
        private static final int MAX_DATA_URL_META_CHARS = 128;
        // Base64 载荷最大为 ceil(MAX_SOURCE / 3) * 4，额外预留换行空白与 URI 头部空间。
        private static final int MAX_BASE64_DATA_URL_CHARS = DATA_URL_PREFIX.length() + MAX_DATA_URL_META_CHARS
                + SvgParser.MAX_SOURCE * 2;
        // 百分号编码每个 UTF-8 字节最多展开为 3 个字符（%XX），额外预留 URI 头部空间。
        private static final int MAX_PERCENT_DATA_URL_CHARS = DATA_URL_PREFIX.length() + MAX_DATA_URL_META_CHARS
                + SvgParser.MAX_SOURCE * 3;
        private static final int MAX_PATH_ENTRIES = 16;

        // 输入框里每张图只占一个字符，编辑、选区和光标移动都交给原版处理。
        private static final Map<Character, SvgImage> images = new HashMap<>();
        private static char next = '\uE000';
        private static Selection copied;
        private static Selection saved;

        private record Selection(String text, SvgMessage message) {}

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

        public static SvgMessage snapshot(String text) {
            if (!has()) return null;
            SvgMessage message = SvgMessage.fromDraft(text);
            return message.images().isEmpty() ? null : message;
        }

        /** 原版保存草稿和重新打开聊天时传递同一字符串实例，不能按 [svg] 字面值匹配。 */
        public static String saveForReopen(String value) {
            SvgMessage message = snapshot(value);
            if (message == null) {
                saved = null;
                return value;
            }
            // 未编辑就再次关屏时，原版不会重写 latestDraft，继续沿用原来的字符串。
            if (saved == null || !saved.message().equals(message)) {
                saved = new Selection(new String(message.content()), message);
            }
            return saved.text();
        }

        public static String reopen(String initial) {
            return saved != null && saved.text() == initial ? restore(saved.message()) : initial;
        }

        public static void discardSaved() {
            saved = null;
        }

        /** 在原版剪切删除选区前保存图文快照。空选区不会改写系统剪贴板。 */
        public static void copySelection(String text) {
            if (text.isEmpty()) return;
            SvgMessage message = snapshot(text);
            copied = message == null ? null : new Selection(text, message);
        }

        /** 只关联最近一次复制的完整选区，剪贴板改变后释放旧载荷。 */
        public static SvgMessage copiedSelection(String clipboard) {
            if (copied != null && !copied.text().equals(clipboard)) copied = null;
            return copied == null ? null : copied.message();
        }

        public static SvgImage nearest(String text, int cursor) {
            SvgImage nearest = null;
            int distance = Integer.MAX_VALUE;
            for (int i = 0; i < text.length(); i++) {
                SvgImage image = get(text.charAt(i));
                int delta = Math.abs(i + 1 - cursor);
                if (image != null && delta < distance) {
                    nearest = image;
                    distance = delta;
                }
            }
            return nearest;
        }

        public static int count(String text) {
            int count = 0;
            for (int i = 0; i < text.length(); i++) {
                if (get(text.charAt(i)) != null) count++;
            }
            return count;
        }

        public static void retain(String text) {
            images.keySet().removeIf(marker -> text.indexOf(marker) < 0);
        }

        /** 裁剪超出上限的草稿图片占位符，防止输入框内复制粘贴产生超量图片。 */
        public static String clamp(String text) {
            if (text == null || images.isEmpty()) return text;
            int count = 0;
            StringBuilder out = null;
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (get(ch) != null) {
                    if (count >= SvgMessage.MAX_IMAGES) {
                        if (out == null) {
                            out = new StringBuilder(text.length());
                            out.append(text, 0, i);
                        }
                        continue;
                    }
                    count++;
                }
                if (out != null) out.append(ch);
            }
            return out == null ? text : out.toString();
        }

        /** 计算裁剪超量占位符后的光标位置，避免光标漂移或越界。 */
        public static int clampedCursor(String text, int cursor) {
            if (text == null || images.isEmpty()) return Math.max(0, cursor);
            int limit = Math.min(Math.max(0, cursor), text.length());
            int count = 0;
            int kept = 0;
            for (int i = 0; i < limit; i++) {
                if (get(text.charAt(i)) != null) {
                    if (count >= SvgMessage.MAX_IMAGES) continue;
                    count++;
                }
                kept++;
            }
            return kept;
        }

        public static void clear() {
            images.clear();
        }

        /** 切换聊天草稿时保留剪贴板，断开连接时一并释放图片。 */
        public static void clearSession() {
            clear();
            copied = null;
            discardSaved();
        }

        /** 将历史或暂存消息中的文本与 SVG 图片重新注册为输入框占位符，恢复完整草稿内容。 */
        public static String restore(SvgMessage message) {
            clear();
            return insert(message, "");
        }

        /** 为粘贴的每张图分配新标记，保留选区外的图片，避免与原文中的私有区字符冲突。 */
        public static String insert(SvgMessage message, String current) {
            List<String> parts = message.text();
            List<SvgImage> list = message.images();
            String existing = current + String.join("", parts);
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
            if (copied != null && copied.text().equals(text)) return true;

            String value = text.trim();
            if (value.isEmpty() || value.length() > MAX_PERCENT_DATA_URL_CHARS) {
                return false;
            }

            // 不为长按连发复制整份剪贴板，也不要把普通的版本说明或讨论 <svg> 的聊天文本当作图片。
            if (value.startsWith("v1:H4sI")) return value.length() <= MAX_PAYLOAD_CHARS + 3;
            int comma = dataUrlComma(value);
            if (comma >= 0) {
                String meta = value.substring(DATA_URL_PREFIX.length(), comma);
                return value.length() <= (isBase64DataUrl(meta) ? MAX_BASE64_DATA_URL_CHARS : MAX_PERCENT_DATA_URL_CHARS);
            }
            if (value.length() > SvgParser.MAX_SOURCE) {
                return false;
            }
            if (!((value.startsWith("<") || value.startsWith("\uFEFF<")) && value.endsWith(">"))) {
                return false;
            }
            int start = svgStart(value);
            return start >= 0 && hasSvgClose(value, start);
        }

        private static int dataUrlComma(String value) {
            if (!value.regionMatches(true, 0, DATA_URL_PREFIX, 0, DATA_URL_PREFIX.length())) {
                return -1;
            }
            int comma = value.indexOf(',', DATA_URL_PREFIX.length());
            if (comma < 0 || comma - DATA_URL_PREFIX.length() > MAX_DATA_URL_META_CHARS) return -1;
            // data:image/svg+xml 后必须直接跟逗号或以分号开头的媒体参数。
            if (comma > DATA_URL_PREFIX.length() && value.charAt(DATA_URL_PREFIX.length()) != ';') {
                return -1;
            }
            return comma;
        }

        private static boolean isBase64DataUrl(String meta) {
            int start = 0;
            while (start < meta.length()) {
                int next = meta.indexOf(';', start);
                int end = next < 0 ? meta.length() : next;
                if (meta.substring(start, end).trim().equalsIgnoreCase("base64")) {
                    return true;
                }
                if (next < 0) break;
                start = next + 1;
            }
            return false;
        }

        /** 按 UTF-8 解码合法的 %HH 序列，保留 + 号与非编码百分号（如 width="100%"），同时限制解码后字节数。 */
        private static String percentDecode(String value, int maxBytes) {
            if (value.indexOf('%') < 0) {
                if (value.length() > maxBytes) return null;
                return value.getBytes(StandardCharsets.UTF_8).length <= maxBytes ? value : null;
            }
            StringBuilder out = new StringBuilder(Math.min(value.length(), maxBytes));
            ByteArrayOutputStream run = new ByteArrayOutputStream();
            int decodedBytes = 0;
            int i = 0;
            int len = value.length();
            while (i < len) {
                char ch = value.charAt(i);
                if (ch == '%' && i + 2 < len) {
                    int hi = Character.digit(value.charAt(i + 1), 16);
                    int lo = Character.digit(value.charAt(i + 2), 16);
                    if (hi >= 0 && lo >= 0) {
                        run.reset();
                        while (i + 2 < len && value.charAt(i) == '%') {
                            int h = Character.digit(value.charAt(i + 1), 16);
                            int l = Character.digit(value.charAt(i + 2), 16);
                            if (h < 0 || l < 0) break;
                            if (++decodedBytes > maxBytes) return null;
                            run.write((h << 4) | l);
                            i += 3;
                        }
                        out.append(run.toString(StandardCharsets.UTF_8));
                        continue;
                    }
                }
                if (ch <= 0x7F) {
                    decodedBytes += 1;
                } else if (ch <= 0x7FF) {
                    decodedBytes += 2;
                } else if (Character.isHighSurrogate(ch) && i + 1 < len && Character.isLowSurrogate(value.charAt(i + 1))) {
                    decodedBytes += 4;
                    if (decodedBytes > maxBytes) return null;
                    out.append(ch).append(value.charAt(i + 1));
                    i += 2;
                    continue;
                } else {
                    decodedBytes += 3;
                }
                if (decodedBytes > maxBytes) return null;
                out.append(ch);
                i++;
            }
            return out.toString();
        }

        private static String stripAsciiWhitespace(String value) {
            StringBuilder out = null;
            for (int i = 0; i < value.length(); i++) {
                char ch = value.charAt(i);
                if (ch <= ' ') {
                    if (out == null) {
                        out = new StringBuilder(value.length());
                        out.append(value, 0, i);
                    }
                } else if (out != null) {
                    out.append(ch);
                }
            }
            return out == null ? value : out.toString();
        }

        private static boolean hasSvgClose(String value, int start) {
            // 自闭合 <svg .../> 标签。
            int tagEnd = value.indexOf('>', start + 4);
            if (tagEnd > start + 4 && value.charAt(tagEnd - 1) == '/') {
                return true;
            }
            // 闭合标签 </svg>（允许大小写与闭合前空白）。
            for (int i = value.indexOf("</", start + 4); i >= 0; i = value.indexOf("</", i + 2)) {
                if (i + 5 >= value.length() || !value.regionMatches(true, i + 2, "svg", 0, 3)) continue;
                int pos = i + 5;
                while (pos < value.length() && Character.isWhitespace(value.charAt(pos))) pos++;
                if (pos < value.length() && value.charAt(pos) == '>') return true;
            }
            return false;
        }

        private static int svgStart(String value) {
            for (int i = value.indexOf('<'); i >= 0; i = value.indexOf('<', i + 1)) {
                // 跳过根标签前的 XML 注释，防止注释中提及 <svg> 截断正文。
                if (value.startsWith("<!--", i)) {
                    int end = value.indexOf("-->", i + 4);
                    if (end < 0) return -1;
                    i = end + 2;
                    continue;
                }
                if (!value.regionMatches(true, i, "<svg", 0, 4) || i + 4 >= value.length()) continue;
                char next = value.charAt(i + 4);
                if (Character.isWhitespace(next) || next == '>' || next == '/') return i;
            }
            return -1;
        }

        public static boolean isSvgFile(Path path) {
            return FileUtil.hasExtension(path, ".svg");
        }

        /** 仅按语法快速判断剪贴板文本是否像本地 .svg 文件路径（不访问磁盘，可供按键连发拦截复用）。 */
        public static boolean looksLikeSvgPath(String text) {
            return FileUtil.looksLikeLocalFilePaths(text, ".svg", MAX_PATH_ENTRIES);
        }

        /** 从剪贴板路径文本（如资源管理器“复制文件地址”或 file:/// URI）解析存在的本地 .svg 文件列表。 */
        public static List<Path> localSvgPaths(String text) {
            return FileUtil.parseLocalFilePaths(text, ".svg", MAX_PATH_ENTRIES);
        }

        /** 从本地 .svg 文件有界读取并解析 SVG 图像，超出源码上限或非法文件返回 null。 */
        public static SvgImage fromFile(Path path) {
            if (!isSvgFile(path)) return null;
            String content = FileUtil.readUtf8Bounded(path, SvgParser.MAX_SOURCE);
            if (content == null) return null;
            String value = content.trim();
            int start = svgStart(value);
            if (start < 0) return null;
            try {
                return of(value.substring(start));
            } catch (RuntimeException e) {
                return null;
            }
        }

        public static SvgImage fromClipboard(String text) {
            if (text == null) {
                return null;
            }

            String value = text.trim();
            if (value.isEmpty() || value.length() > MAX_PERCENT_DATA_URL_CHARS) {
                return null;
            }

            try {
                int comma = dataUrlComma(value);
                if (comma >= 0) {
                    String meta = value.substring(DATA_URL_PREFIX.length(), comma);
                    String payload = value.substring(comma + 1);
                    if (isBase64DataUrl(meta)) {
                        if (value.length() > MAX_BASE64_DATA_URL_CHARS) return null;
                        // 允许 Base64 中包含换行或空白，解码前先按最大源码字节数拦截超长输入。
                        String cleaned = stripAsciiWhitespace(payload);
                        if (cleaned.length() > ((SvgParser.MAX_SOURCE + 2) / 3) * 4) return null;
                        byte[] bytes = Base64.getDecoder().decode(cleaned);
                        if (bytes.length > SvgParser.MAX_SOURCE) return null;
                        return of(new String(bytes, StandardCharsets.UTF_8));
                    }
                    String decoded = percentDecode(payload, SvgParser.MAX_SOURCE);
                    return decoded == null ? null : of(decoded);
                }

                if (value.startsWith("v1:")) {
                    return decode(value);
                }
                if (value.length() > SvgParser.MAX_SOURCE) {
                    return null;
                }
                int start = svgStart(value);
                if (start >= 0) return of(value.substring(start));
            } catch (RuntimeException e) {
                return null;
            }
            return null;
        }
    }

    /** 按原版聊天历史队列中保存的字符串对象身份关联 SVG 快照，历史条目被淘汰后自动回收。 */
    public static final class History {
        private static final ReferenceQueue<String> QUEUE = new ReferenceQueue<>();
        private static final Map<WeakIdentityKey, SvgMessage> ENTRIES = new HashMap<>();
        private static SvgMessage pending;

        private History() {
        }

        /** 在写入原版历史前提取 SVG 快照；需要保留独立条目时返回独立字符串实例，避免引用冲突。 */
        public static String prepare(String draftText) {
            pending = Draft.snapshot(draftText);
            if (pending != null) return new String(pending.content());
            return ENTRIES.isEmpty() ? draftText : new String(draftText);
        }

        /** 配合原版 addRecentChat 去重：仅当队尾条目与待记录消息的图片载荷也一致时才视为重复。 */
        public static boolean sameAsLast(String lastEntry) {
            return sameMessage(get(lastEntry), pending);
        }

        private static boolean sameMessage(SvgMessage a, SvgMessage b) {
            if (a == b) return true;
            if (a == null || b == null) return false;
            if (!a.text().equals(b.text()) || a.images().size() != b.images().size()) return false;
            for (int i = 0; i < a.images().size(); i++) {
                if (!a.images().get(i).source().equals(b.images().get(i).source())) return false;
            }
            return true;
        }

        /** 在原版 addRecentChat 完成后绑定到队列尾部实际保留的字符串对象（兼容连续相同文本去重）。 */
        public static void commit(String storedEntry) {
            expunge();
            SvgMessage message = pending;
            pending = null;
            if (storedEntry == null || (message == null && ENTRIES.isEmpty())) return;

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
        // 与 decode 解压后的 UTF-8 字节上限保持一致，避免含大量多字节字符的 SVG 发送后被接收端拒收。
        if (source == null || source.getBytes(StandardCharsets.UTF_8).length > SvgParser.MAX_SOURCE) {
            throw new IllegalArgumentException("svg too large");
        }
        SvgParser.Document document = SvgParser.parse(source);
        return new SvgImage(source, document);
    }

    public static String encode(String source) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("empty svg");
        }
        byte[] raw = source.getBytes(StandardCharsets.UTF_8);
        if (raw.length > SvgParser.MAX_SOURCE) {
            throw new IllegalArgumentException("svg too large");
        }

        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (GZIPOutputStream out = new GZIPOutputStream(buffer)) {
                out.write(raw);
            }
            String body = Base64.getEncoder().encodeToString(buffer.toByteArray());
            if (body.length() > MAX_PAYLOAD_CHARS) {
                throw new IllegalArgumentException("payload too large");
            }
            return "v1:" + body;
        } catch (IllegalArgumentException e) {
            throw e;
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
