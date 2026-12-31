package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgNumbers;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.render.SvgRenderer.Viewport;
import me.cookie.cookieGlib.svg.style.SvgStyle;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.font.LineMetrics;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.text.Bidi;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 测量、裁剪、填充和描边共用同一套字符位置与字形。 */
final class SvgTextLayout {
    private static final Pattern GRAPHEME = Pattern.compile("\\X");
    private final FontRenderContext metrics;
    private final SvgParser.Document document;
    private final Viewport viewport;
    private final long timeMs;
    private final Budget budget;
    private final List<Run> runs = new ArrayList<>();
    private final List<Span> spans = new ArrayList<>();
    private final List<Cell> cells = new ArrayList<>();
    private boolean collapsedSpace;
    private Rectangle2D bounds;

    /** 限制字符、独立排版段和系统字体采样次数，避免短片段反复打开不同字重的字体。 */
    static final class Budget {
        int characters;
        int runs = SvgParser.MAX_NODES;
        int fontRuns = 128;
        int glyphs = 4096;
        int colorGlyphs = 32;
        int outlineGlyphs = 128;

        Budget(int characters) {
            this.characters = characters;
        }

        record State(int characters, int runs, int fontRuns, int glyphs, int colorGlyphs, int outlineGlyphs) {}

        State state() {
            return new State(characters, runs, fontRuns, glyphs, colorGlyphs, outlineGlyphs);
        }

        void restore(State state) {
            characters = state.characters;
            runs = state.runs;
            fontRuns = state.fontRuns;
            glyphs = state.glyphs;
            colorGlyphs = state.colorGlyphs;
            outlineGlyphs = state.outlineGlyphs;
        }
    }

    private record Span(SvgNode node, SvgStyle style, int start, int end) {}

    private static final class Cell {
        final SvgStyle style;
        double x = Double.NaN, y = Double.NaN;
        double dx, dy, angle, advance, width, baseline;
        double scale = 1;
        SvgTextPath path;
        boolean hidden;
        byte level;
        boolean resolvedLength, lengthStart;

        Cell(SvgStyle style) {
            this.style = style;
        }

        boolean startsChunk(SvgTextPath previous) {
            return path != previous || Double.isFinite(x) || path == null && Double.isFinite(y);
        }
    }

    private static final class Run {
        final int start;
        final StringBuilder text;
        final Font font;
        final float opacity;
        final double shift;
        GlyphVector glyphs;
        SvgSystemFont.Glyphs system;
        boolean fillOutline;
        int[] indices;
        float[] positions;
        LineMetrics metrics;

        Run(int start, StringBuilder text, Font font, float opacity, double shift) {
            this.start = start;
            this.text = text;
            this.font = font;
            this.opacity = opacity;
            this.shift = shift;
        }
    }

    SvgTextLayout(SvgParser.Document document, Viewport viewport, long timeMs, Budget budget,
                  AffineTransform transform) {
        this.metrics = new FontRenderContext(transform, true, true);
        this.document = document;
        this.viewport = viewport;
        this.timeMs = timeMs;
        this.budget = budget;
    }

    Rectangle2D layout(SvgNode node, SvgStyle style, float opacity, Graphics2D target) {
        collect(node, style, opacity, 0, 0);
        if (collapsedSpace) {
            Run last = runs.getLast();
            last.text.setLength(last.text.length() - 1);
            if (last.text.isEmpty()) runs.removeLast();
            cells.removeLast();
        }
        if (cells.isEmpty()) return null;
        // 先铺父元素的列表，子元素只覆盖自己实际提供的值。祖先列表在子元素内部同样前进。
        for (Span span : spans.reversed()) positionLists(span);
        if (!splitFontsAndDirections()) return null;
        for (Run run : runs) shape(run);
        for (Cell cell : cells) cell.width = cell.advance;
        for (Span span : spans) adjustLength(span);
        position();
        for (Run run : runs) placeGlyphs(run, target);
        if (target != null && bounds != null) paint(target);
        return bounds;
    }

    private void paint(Graphics2D g) {
        for (Run run : runs) {
            SvgStyle style = cells.get(run.start).style;
            if (style.visible()) {
                SvgRenderer.paintTextPart(g, document, style, run.glyphs, run.system, run.fillOutline,
                        bounds, viewport, run.opacity, timeMs);
            }
        }
    }

    /** 只在填充时调整字形采样位置，保留排版、裁剪和描边的原始几何坐标。 */
    private AffineTransform prepareFill(Run run, Graphics2D target) {
        SvgStyle style = cells.get(run.start).style;
        if (!style.visible() || run.opacity <= 0 || !"none".equalsIgnoreCase(style.get("stroke", "none"))
                || "none".equalsIgnoreCase(style.get("fill")) || run.system != null && run.system.color()) return null;
        String mode = style.get("text-rendering", "auto");
        if (run.system == null) {
            // 长段落和大量短片段都要有界，避免逐字构造轮廓占满光栅工作线程。
            int count = run.glyphs.getNumGlyphs();
            // 表情字体也含普通字母，只有实际采用彩色图层的字形才跳过轮廓定位。
            if (count > 64 || count > budget.outlineGlyphs) return null;
            budget.outlineGlyphs -= count;
            run.fillOutline = true;
        }
        if ("geometricPrecision".equalsIgnoreCase(mode)) return null;
        AffineTransform tx = target.getTransform();
        return tx.getScaleX() == 0 || tx.getScaleY() == 0 || tx.getShearX() != 0 || tx.getShearY() != 0 ? null : tx;
    }

    Shape outline() {
        Path2D.Double path = new Path2D.Double();
        for (Run run : runs) {
            if (cells.get(run.start).style.visible()) {
                path.append(run.system == null || run.system.color() ? run.glyphs.getOutline() : run.system.outline(), false);
            }
        }
        return path;
    }

    private void collect(SvgNode node, SvgStyle style, float opacity, double shift, int depth) {
        if (depth > SvgRenderer.MAX_NESTING || !style.displayed() || budget.characters <= 0 || budget.runs <= 0) return;
        Font font = SvgRenderer.textFont(style);
        int start = cells.size();
        if (font != null) {
            String raw = style.get("baseline-shift", "0");
            shift += switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "sub" -> font.getSize2D() * 0.5;
                case "super" -> -font.getSize2D() * 0.5;
                default -> -style.length(raw, font.getSize2D(), 0);
            };
        }
        append(style, font, opacity, node.text(), shift);
        for (SvgNode child : node.children()) {
            if (child.isTextElement()) {
                SvgStyle nested = SvgRenderer.sample(document, style, child, timeMs, viewport);
                SvgRenderer.applyCssProperties(document, nested, timeMs, viewport);
                collect(child, nested, opacity * nested.opacity("opacity", 1), shift, depth + 1);
            }
            append(style, font, opacity, child.tail(), shift);
        }
        if (cells.size() > start) spans.add(new Span(node, style, start, cells.size()));
    }

    private void append(SvgStyle style, Font font, float opacity, String raw, double shift) {
        if (font == null || raw == null || raw.isEmpty() || (budget.characters -= raw.length()) < 0) return;
        boolean preserve = switch (style.get("white-space", "normal").trim().toLowerCase(Locale.ROOT)) {
            case "pre", "pre-wrap", "break-spaces" -> true;
            default -> false;
        };
        int start = cells.size();
        StringBuilder text = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length();) {
            int ch = raw.codePointAt(i);
            i += Character.charCount(ch);
            boolean space = ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r';
            if (space && !preserve && (cells.isEmpty() || collapsedSpace)) continue;
            collapsedSpace = space && !preserve;
            text.appendCodePoint(space ? ' ' : ch);
            cells.add(new Cell(style));
        }
        if (text.isEmpty()) return;
        if (!runs.isEmpty()) {
            Run last = runs.getLast();
            if (last.opacity == opacity && last.shift == shift && cells.get(last.start).style.sameTextStyle(style)) {
                last.text.append(text);
                return;
            }
        }
        runs.add(new Run(start, text, font, opacity, shift));
    }

    private void positionLists(Span span) {
        int size = Math.min(span.end, cells.size()) - span.start;
        if (size <= 0) return;
        if ("textpath".equals(span.node.tag())) {
            SvgTextPath path = new SvgTextPath(document, span.node, span.style, viewport, timeMs);
            for (int i = 0; i < size; i++) cells.get(span.start + i).path = path;
        }
        double em = span.style.number("font-size", 16);
        for (String key : List.of("x", "y", "dx", "dy", "rotate")) {
            String raw = span.style.get(key, span.node.attribute(key));
            if (raw == null) continue;
            boolean rotate = "rotate".equals(key);
            double[] values = rotate ? SvgNumbers.list(raw, true) : SvgNumbers.lengths(raw, viewport.lengthBasis(key), em);
            if (values.length == 0) continue;
            int count = rotate ? size : Math.min(values.length, size);
            for (int i = 0; i < count; i++) {
                Cell cell = cells.get(span.start + i);
                switch (key) {
                    case "x" -> cell.x = values[i];
                    case "y" -> cell.y = values[i];
                    case "dx" -> cell.dx = values[i];
                    case "dy" -> cell.dy = values[i];
                    case "rotate" -> cell.angle = Math.toRadians(values[Math.min(i, values.length - 1)] % 360);
                }
            }
        }
    }

    // 变体选择符、肤色和零宽连接符必须跟随基础字符交给同一个排版器。
    private static boolean emojiCluster(String text, int start, int end, int ch) {
        if (!Character.isEmoji(ch)) return false;
        int next = start + Character.charCount(ch);
        if (next < end) {
            int modifier = text.codePointAt(next);
            if (modifier == 0xfe0e) return false;
            if (modifier == 0xfe0f || modifier == 0x20e3 || Character.isEmojiModifier(modifier)) return true;
        }
        return Character.isEmojiPresentation(ch);
    }

    /** 混排时只为缺字的部分换字体，双向文本先按逻辑顺序取坐标，再按视觉顺序排列。 */
    private boolean splitFontsAndDirections() {
        List<Run> split = new ArrayList<>(runs.size());
        for (Run run : runs) {
            if (--budget.runs < 0) return false;
            String text = run.text.toString();
            SvgStyle style = cells.get(run.start).style;
            boolean rtl = "rtl".equalsIgnoreCase(style.get("direction"));
            boolean ascii = !rtl && text.chars().allMatch(c -> c < 128) && run.font.canDisplayUpTo(text) < 0;
            Bidi bidi = ascii ? null : new Bidi(text, rtl ? Bidi.DIRECTION_RIGHT_TO_LEFT : Bidi.DIRECTION_LEFT_TO_RIGHT);
            SvgRenderer.FallbackFonts fallbacks = null;
            Font emoji = null, symbols = null, previous = null;
            var clusters = ascii ? null : GRAPHEME.matcher(text);
            int clusterEnd = 0;
            boolean useEmoji = false, textVariant = false;
            int start = 0, offset = run.start, index = run.start;
            byte level = 0;
            for (int i = 0; i < text.length(); index++) {
                int ch = text.codePointAt(i);
                Font font = run.font;
                if (clusters != null && i == clusterEnd && clusters.find()) {
                    clusterEnd = clusters.end();
                    useEmoji = emojiCluster(text, i, clusterEnd, ch);
                    textVariant = !useEmoji && text.charAt(clusterEnd - 1) == 0xfe0e
                            && "SegoeUIEmoji".equals(font.getPSName());
                    if (useEmoji) {
                        if (emoji == null) emoji = new Font("Segoe UI Emoji", Font.PLAIN, 1).deriveFont(font.getSize2D());
                        useEmoji = emoji.canDisplay(ch);
                    }
                }
                if (useEmoji) {
                    font = emoji;
                } else if (textVariant) {
                    if (symbols == null) symbols = new Font("Segoe UI Symbol", Font.PLAIN, 1).deriveFont(font.getSize2D());
                    font = symbols;
                } else if (!ascii && !font.canDisplay(ch)) {
                    if (fallbacks == null) fallbacks = new SvgRenderer.FallbackFonts(style, run.font);
                    font = fallbacks.forCharacter(ch);
                }
                byte next = bidi == null ? 0 : (byte) bidi.getLevelAt(i);
                Cell cell = cells.get(index);
                cell.level = next;
                // 绝对定位会开启独立文字段，字偶间距和连字不能跨段改变两边的锚点。
                if (i > start && (!font.equals(previous) || next != level || cell.startsChunk(cells.get(index - 1).path)
                        || (font == emoji) != (previous == emoji))) {
                    if (--budget.runs < 0) return false;
                    split.add(new Run(offset, new StringBuilder(text.substring(start, i)), previous, run.opacity, run.shift));
                    start = i;
                    offset = index;
                }
                level = next;
                previous = font;
                i += Character.charCount(ch);
            }
            if (start == 0 && run.font == previous) split.add(run);
            else split.add(new Run(offset, new StringBuilder(text.substring(start)), previous, run.opacity, run.shift));
        }
        runs.clear();
        runs.addAll(split);
        return true;
    }

    private void shape(Run run) {
        SvgStyle style = cells.get(run.start).style;
        char[] chars = new char[run.text.length()];
        run.text.getChars(0, chars.length, chars, 0);
        run.metrics = run.font.getLineMetrics(chars, 0, chars.length, metrics);
        double baseline = run.shift + baseline(style, run.font, run.metrics);
        double spacing = style.length(style.get("letter-spacing"), viewport.diagonal(), 0);
        double words = style.length(style.get("word-spacing"), viewport.diagonal(), 0);
        // AWT 的字符索引按 UTF-16 计数，SVG 位置列表按折叠空白后的 Unicode 码点计数。
        int[] offsets = new int[chars.length];
        int index = run.start;
        for (int i = 0; i < chars.length; index++) {
            Cell cell = cells.get(index);
            cell.baseline = baseline;
            cell.advance = spacing + (chars[i] == ' ' ? words : 0);
            int n = Character.charCount(Character.codePointAt(chars, i));
            while (n-- > 0) offsets[i++] = index;
        }
        int direction = (cells.get(run.start).level & 1) == 0 ? Font.LAYOUT_LEFT_TO_RIGHT : Font.LAYOUT_RIGHT_TO_LEFT;
        Font font = run.font;
        // 字母间距在字形排版后叠加，不会关掉字体自己的字偶距。
        boolean kerning = !"none".equalsIgnoreCase(style.get("font-kerning"));
        if (kerning) {
            font = font.deriveFont(Map.of(TextAttribute.KERNING, TextAttribute.KERNING_ON));
        }
        run.glyphs = font.layoutGlyphVector(metrics, chars, 0, chars.length, direction);
        SvgSystemFont source = SvgSystemFont.forFont(font);
        int count = run.glyphs.getNumGlyphs();
        if (source != null) {
            int weight = "bold".equalsIgnoreCase(style.get("font-weight")) ? 700 : Math.round(style.number("font-weight", 400));
            run.system = source.resolve(run.glyphs, weight, SvgRenderer.italic(style), kerning, budget);
        }
        run.positions = run.glyphs.getGlyphPositions(0, count + 1, null);
        run.indices = run.glyphs.getGlyphCharIndices(0, count, null);
        for (int i = 0; i < count; i++) {
            int offset = offsets[run.indices[i]];
            run.indices[i] = offset;
            // 组合字形的首个可见部分可能偏离原点，保留该偏移且只计入一次总宽度。
            double advance = run.positions[2 * i + 2] - (i == 0 ? 0 : run.positions[2 * i]);
            cells.get(offset).advance += run.system == null ? advance : run.system.advance(i, advance);
        }
    }

    private double baseline(SvgStyle style, Font font, LineMetrics metrics) {
        String name = style.get("alignment-baseline", "auto");
        if ("auto".equalsIgnoreCase(name) || "baseline".equalsIgnoreCase(name)) {
            name = style.get("dominant-baseline", "alphabetic");
        }
        return switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "middle" -> font.createGlyphVector(this.metrics, "x").getVisualBounds().getHeight() / 2;
            case "central" -> (metrics.getAscent() - metrics.getDescent()) / 2;
            case "hanging" -> metrics.getAscent() * 0.8;
            case "text-before-edge", "text-top" -> metrics.getAscent();
            case "text-after-edge", "text-bottom", "ideographic" -> -metrics.getDescent();
            default -> 0;
        };
    }

    private void adjustLength(Span span) {
        String value = span.style.get("textLength", span.node.attribute("textLength"));
        if (value == null) return;
        double target = span.style.length(value, viewport.width(), 0);
        if (target <= 0) return;
        int end = Math.min(span.end, cells.size());
        double width = 0;
        int gaps = -1;
        for (int i = span.start; i < end; i++) {
            Cell cell = cells.get(i);
            width += (i + 1 == end ? cell.width : cell.advance) + (i == span.start ? 0 : cell.dx);
            if (!cell.resolvedLength || cell.lengthStart) gaps++;
        }
        boolean scale = "spacingAndGlyphs".equalsIgnoreCase(span.node.attribute("lengthAdjust"));
        if (width <= 0 || !scale && gaps <= 0) return;
        double factor = target / width;
        for (int i = span.start; i < end; i++) {
            Cell cell = cells.get(i);
            if (scale) {
                if (i > span.start) cell.dx *= factor;
                cell.advance *= factor;
                if (!cell.resolvedLength) {
                    cell.scale *= factor;
                    cell.width *= factor;
                }
            } else if (!cell.resolvedLength || cell.lengthStart) {
                cell.advance += (target - width) / gaps;
            }
            // 已处理的子段在外层的字距分配中只计算一次。
            cell.resolvedLength = true;
            cell.lengthStart = i == span.start;
        }
    }

    private void position() {
        double x = 0, y = 0;
        int start = 0;
        SvgTextPath path = null;
        for (int i = 0; i < cells.size(); i++) {
            Cell cell = cells.get(i);
            if (cell.startsChunk(path)) {
                anchor(start, i);
                start = i;
                if (cell.path != path) {
                    var end = path != null && cell.path == null ? path.end() : null;
                    path = cell.path;
                    x = end != null ? end.x() : 0;
                    y = end != null ? end.y() : 0;
                }
                if (Double.isFinite(cell.x)) x = cell.x;
                if (path == null && Double.isFinite(cell.y)) y = cell.y;
            }
            cell.x = x += cell.dx;
            cell.y = (y += cell.dy) + cell.baseline;
            x += cell.advance;
        }
        anchor(start, cells.size());
        for (Cell cell : cells) {
            if (cell.path == null) continue;
            double half = cell.width / 2;
            var point = cell.path.at(cell.x + half);
            if (point == null) {
                cell.hidden = true;
                continue;
            }
            cell.angle += point.angle();
            double cos = Math.cos(cell.angle), sin = Math.sin(cell.angle);
            cell.x = point.x() - half * cos - cell.y * sin;
            cell.y = point.y() - half * sin + cell.y * cos;
        }
    }

    private void anchor(int start, int end) {
        if (start == end) return;
        Cell first = cells.get(start);
        double origin = first.x;
        for (int i = start; i < end; i++) {
            if ((cells.get(i).level & 1) == 0) continue;
            Cell[] visual = cells.subList(start, end).toArray(Cell[]::new);
            byte[] levels = new byte[visual.length];
            // dx 列表按逻辑顺序累加，双向重排只改变字形自身的排版位置。
            double cursor = 0;
            for (int j = 0; j < visual.length; j++) {
                Cell cell = visual[j];
                levels[j] = cell.level;
                cell.x -= cursor;
                cursor += cell.advance;
            }
            Bidi.reorderVisually(levels, 0, visual, 0, levels.length);
            cursor = 0;
            for (Cell cell : visual) {
                cell.x += cursor;
                cursor += cell.advance;
            }
            break;
        }
        String anchor = first.style.get("text-anchor", "start");
        boolean rtl = "rtl".equalsIgnoreCase(first.style.get("direction"));
        // 负 dx 可能让后续字符越过首字符，起始锚点也需要使用整段的边界。
        double left = Double.POSITIVE_INFINITY, right = Double.NEGATIVE_INFINITY;
        for (int i = start; i < end; i++) {
            Cell cell = cells.get(i);
            if (cell.width < 0) continue;
            left = Math.min(left, cell.x);
            right = Math.max(right, cell.x + cell.width);
        }
        if (left > right) return;
        boolean alignLeft = (rtl ? "end" : "start").equalsIgnoreCase(anchor);
        double offset = origin - (alignLeft ? left : "middle".equalsIgnoreCase(anchor) ? (left + right) / 2 : right);
        if (offset == 0) return;
        for (int i = start; i < end; i++) cells.get(i).x += offset;
    }

    private void placeGlyphs(Run run, Graphics2D target) {
        AffineTransform grid = target == null ? null : prepareFill(run, target);
        int first = 0;
        for (int i = 0; i < run.indices.length; i++) {
            if (run.indices[first] != run.indices[i]) first = i;
            Cell cell = cells.get(run.indices[i]);
            if (cell.hidden) {
                run.glyphs.setGlyphTransform(i, AffineTransform.getScaleInstance(0, 0));
                continue;
            }
            AffineTransform matrix = null;
            if (cell.angle != 0 || cell.scale != 1) {
                matrix = AffineTransform.getRotateInstance(cell.angle);
                matrix.scale(cell.scale, 1);
                run.glyphs.setGlyphTransform(i, matrix);
            }
            double origin = first == 0 ? 0 : run.positions[2 * first];
            Point2D p = new Point2D.Double(run.positions[2 * i] - origin, run.positions[2 * i + 1]);
            if (matrix != null) matrix.transform(p, p);
            p.setLocation(p.getX() + cell.x, p.getY() + cell.y);
            // 写入单精度字形位置前，横向保留四档子像素位置，基线对齐设备整像素。
            if (grid != null && matrix == null) {
                double x = p.getX() * grid.getScaleX() + grid.getTranslateX();
                double y = p.getY() * grid.getScaleY() + grid.getTranslateY();
                p.setLocation((Math.floor(x * 4 + .5) / 4 - grid.getTranslateX()) / grid.getScaleX(),
                        (Math.floor(y + .5) - grid.getTranslateY()) / grid.getScaleY());
            }
            run.glyphs.setGlyphPosition(i, p);
            if (first != i) continue;
            Rectangle2D box = new Rectangle2D.Double(cell.x, cell.y - run.metrics.getAscent(),
                    Math.max(0, cell.width), run.metrics.getAscent() + run.metrics.getDescent());
            if (cell.angle != 0) {
                box = AffineTransform.getRotateInstance(cell.angle, cell.x, cell.y)
                        .createTransformedShape(box).getBounds2D();
            }
            if (bounds == null) bounds = box;
            else bounds.add(box);
        }
    }
}
