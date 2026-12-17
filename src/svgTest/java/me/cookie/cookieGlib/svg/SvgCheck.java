package me.cookie.cookieGlib.svg;

import me.cookie.kwrg.util.svg.SvgChatCheck;
import me.cookie.cookieGlib.svg.render.SvgRenderer;
import me.cookie.cookieGlib.svg.render.SvgDashPath;
import me.cookie.cookieGlib.svg.render.SvgScene;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.style.SvgTransform;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.Arrays;

public final class SvgCheck {
    public static void main(String[] args) {
        xml();
        pathsAndTransforms();
        viewports();
        referencesAndStyles();
        animation();
        cssAnimation();
        strokeAndGlow();
        layers();
        animatedStrokes();
        SvgChatCheck.run();
    }

    private static void xml() {
        var root = SvgParser.parse("\uFEFF<s:svg xmlns:s='http://www.w3.org/2000/svg' xmlns:a='urn:other'>"
                + "<a:path/><s:text a:id='wrong'>A&amp;B<![CDATA[<C>]]></s:text></s:svg>").root();
        check(root.children().size() == 1 && root.index().isEmpty(), "namespace handling");
        check("A&B<C>".equals(root.children().getFirst().text()), "text and CDATA");
        invalid("<svg><g></svg>");
        invalid("<svg xmlns='urn:other'/>");
        invalid("<!DOCTYPE svg><svg/>");
        invalid("<?xml-stylesheet href='test.css'?><svg/>");
        invalid("<svg>" + "<g>".repeat(SvgParser.MAX_DEPTH + 1) + "</g>".repeat(SvgParser.MAX_DEPTH + 1) + "</svg>");
        invalid("<svg>" + "<g/>".repeat(SvgParser.MAX_NODES) + "</svg>");
        invalid("<svg id='" + "a".repeat(SvgParser.MAX_ATTRIBUTE + 1) + "'/>");
        invalid("<svg/>" + " ".repeat(SvgParser.MAX_SOURCE));
    }

    private static void pathsAndTransforms() {
        check(Arrays.equals(SvgNumbers.list("-.5.6, 1e2-7"), new double[]{-.5, .6, 100, -7}), "compact numbers");
        for (String raw : new String[]{"1,,2", "1e+", "1e999", "1 2,", "0x12", "3px"}) {
            check(SvgNumbers.list(raw).length == 0, "invalid number list " + raw);
        }
        check(SvgPath.parse("L4 4").getCurrentPoint() == null, "missing moveto");
        endpoint("m1 2 3-1 5 2", 9, 3);
        endpoint("M1 2L3 4?L5 6", 3, 4);
        endpoint("M1 2L3 4L5,,6", 3, 4);
        endpoint("M1 2L3 4Z5 6", 1, 2);
        endpoint("M1 2L5 7L8 1e999", 5, 7);
        endpoint("M0 0A5 5 0 0110 0", 10, 0);
        endpoint("M1 2A5 5 0 2110 0", 1, 2);
        var transform = SvgTransform.parse("translate(10-5), scale(2)rotate(90 1 1)");
        check(transform.transform(new Point2D.Double(1, 0), null).distance(14, -3) < 1e-6, "transform order");
        for (String raw : new String[]{"rotate(1 2)", "scale()", "translate(2),", "scale(2) bogus(1)", "matrix(1 2)"}) {
            check(SvgTransform.parse(raw) == null, "invalid transform " + raw);
        }
    }

    private static void viewports() {
        check(SvgParser.parse("<svg viewBox='0 0 10 10 20'/>").root().viewBox() == null, "viewBox arity");
        var doc = SvgParser.parse("<svg width='1in' height='36pt' viewBox='0 0 10 10'/>");
        double[] box = SvgRenderer.intrinsicBox(doc);
        check(box[2] == 96 && box[3] == 48, "intrinsic physical dimensions");
        String square = "<rect x='5' y='3' width='100%' height='100%' fill='red'/></svg>";
        String start = "<svg viewBox='5 3 10 10'";
        BufferedImage meet = render(start + ">" + square);
        pixel(meet, 2, 5, 0);
        pixel(meet, 9, 5, 0xffff0000);
        pixel(render(start + " preserveAspectRatio='none'>" + square), 2, 5, 0xffff0000);
        pixel(render(start + " preserveAspectRatio='xMaxYMin meet'>" + square), 17, 5, 0xffff0000);
        pixel(render("<svg viewBox='0 0 10 10' preserveAspectRatio='xMinYMax slice'>"
                + "<rect width='10' height='5'/></svg>"), 6, 3, 0);
        pixel(render("<svg viewBox='0 0 0 10'><rect width='20' height='10'/></svg>"), 5, 5, 0);
        pixel(render("<svg width='0%' viewBox='0 0 20 10'><rect width='20' height='10'/></svg>"), 5, 5, 0);
        pixel(render("<svg viewBox='0 0 20 10'><path d='M0 5H20' stroke='red' stroke-width='2' "
                + "stroke-miterlimit='0'/></svg>"), 5, 5, 0xffff0000);
        BufferedImage nested = render("<svg viewBox='0 0 20 10'><svg x='50%' width='25%' height='100%'"
                + " viewBox='0 0 5 10'><rect width='200%' height='50%'/></svg></svg>");
        pixel(nested, 12, 3, 0xff000000);
        pixel(nested, 12, 7, 0);
        pixel(nested, 17, 3, 0);
    }

    private static void referencesAndStyles() {
        BufferedImage uses = render("""
                <svg viewBox="0 0 20 10" xmlns:l="http://www.w3.org/1999/xlink">
                  <defs>
                    <symbol id="Icon" viewBox="0 0 5 10"><rect width="5" height="10" fill="red"/></symbol>
                    <rect id="icon" width="10" height="10" fill="blue"/>
                  </defs>
                  <use l:href="#Icon" width="10" height="10"/>
                  <use x="10" href="#icon" l:href="#Icon"/>
                </svg>""");
        pixel(uses, 1, 5, 0);
        pixel(uses, 5, 5, 0xffff0000);
        pixel(uses, 15, 5, 0xff0000ff);
        BufferedImage css = render("""
                <svg viewBox="0 0 20 10">
                  <style>.b {fill:blue} .a {fill:green}</style>
                  <style><![CDATA[.a {fill:url('#Color')}]]></style>
                  <defs><linearGradient id="Color"><stop stop-color="#ff000080"/></linearGradient></defs>
                  <path class="a" d="M0 0H20V10H0Z"/>
                </svg>""");
        pixel(css, 10, 5, 0x80ff0000);
    }

    private static void animation() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 20 10"><rect width="4" height="10">
                  <animateTransform attributeName="transform" type="translate" from="0" to="16"
                                    dur="1s" repeatCount="indefinite"/>
                  <animate attributeName="fill" from="red" to="blue" dur="1s" repeatCount="indefinite"/>
                </rect></svg>""");
        check(doc.animated(), "animation detection");
        BufferedImage frame = SvgRenderer.render(doc, 20, 10, 1500, false, false);
        pixel(frame, 2, 5, 0);
        pixel(frame, 10, 5, 0xff800080);
        pixel(SvgRenderer.render(doc, 20, 10, 1500, false, true), 2, 5, 0xff000000);
    }

    private static void cssAnimation() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <defs>
                    <path id="window" d="M0 0H8V10H0Z"/>
                    <clipPath id="clip"><use href="#window" x="6"/></clipPath>
                    <style>
                      .sweep {animation: slide 2s linear -0.5s infinite}
                      @keyframes slide {
                        from {transform: translateX(0px) rotate(0deg); opacity:1}
                        25%, 75% {opacity:0.5}
                        to {transform: translateX(16px) rotate(0deg); opacity:1}
                      }
                    </style>
                  </defs>
                  <g clip-path="url(#clip)"><rect class="sweep" width="4" height="10" fill="red"/></g>
                </svg>""");
        check(doc.animated() && doc.rules().size() == 1, "keyframes must not leak into selectors");
        BufferedImage start = SvgRenderer.render(doc, 20, 10);
        pixel(start, 5, 5, 0);
        pixel(start, 7, 5, 0x80ff0000);
        pixel(SvgRenderer.render(doc, 20, 10, 500, false, false), 9, 5, 0x80ff0000);
        pixel(SvgRenderer.render(doc, 20, 10, 2000, false, false), 7, 5, 0x80ff0000);
        pixel(SvgRenderer.render(doc, 20, 10, 0, false, true), 7, 5, 0);
        var beat = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <style>
                    @keyframes beat {
                      0%, 100% {transform:scale(1)}
                      50% {transform:scale(2)}
                    }
                  </style>
                  <defs><path id="shape" d="M0 0H8V5H0Z"/></defs>
                  <use href="#shape" style="animation:beat 1400ms cubic-bezier(0.25, 0.1, 0.25, 1) infinite"/>
                </svg>""");
        pixel(SvgRenderer.render(beat, 20, 10), 13, 2, 0);
        pixel(SvgRenderer.render(beat, 20, 10, 350, false, false), 13, 2, 0xff000000);
        pixel(SvgRenderer.render(beat, 20, 10, 1400, false, false), 13, 2, 0);
    }

    private static void strokeAndGlow() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <style>
                    .pulse { animation: dash 1s linear infinite }
                    @keyframes dash { from { stroke-dashoffset: 0 } to { stroke-dashoffset: -10 } }
                  </style>
                  <path class="pulse" pathLength="10" d="M0 5H20" stroke="red" stroke-width="2" stroke-dasharray="3 7"/>
                </svg>""");
        pixel(SvgRenderer.render(doc, 20, 10), 4, 5, 0xffff0000);
        pixel(SvgRenderer.render(doc, 20, 10), 11, 5, 0);
        BufferedImage middle = SvgRenderer.render(doc, 20, 10, 500, false, false);
        pixel(middle, 4, 5, 0);
        pixel(middle, 11, 5, 0xffff0000);
        BufferedImage glow = render("""
                <svg viewBox="0 0 20 10">
                  <filter id="light" x="-100%" width="300%" y="-100%" height="300%">
                    <feGaussianBlur stdDeviation="1" result="blur"/>
                    <feMerge><feMergeNode in="blur"/><feMergeNode in="SourceGraphic"/></feMerge>
                  </filter>
                  <rect x="8" y="3" width="4" height="4" fill="red" filter="url(#light)"/>
                </svg>""");
        pixel(glow, 10, 5, 0xffff0000);
        int halo = glow.getRGB(7, 5);
        check((halo >>> 24) > 0 && (halo >>> 24) < 255 && (halo & 0xffffff) == 0xff0000, "premultiplied glow");
    }

    private static void layers() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <style>
                    .move {animation: move 1s linear infinite}
                    .dash {animation: dash 1s linear infinite}
                    @keyframes move {from {transform:translateX(0px)} to {transform:translateX(20px)}}
                    @keyframes dash {from {stroke-dashoffset:0} to {stroke-dashoffset:-10}}
                  </style>
                  <defs>
                    <clipPath id="window"><rect width="20" height="10"/></clipPath>
                    <filter id="light"><feGaussianBlur stdDeviation="2" result="blur"/>
                      <feMerge><feMergeNode in="blur"/><feMergeNode in="SourceGraphic"/></feMerge>
                    </filter>
                  </defs>
                  <rect width="100" height="100"/>
                  <g transform="translate(10 20)">
                    <rect class="move" width="10" height="20" filter="url(#light)"/>
                    <g clip-path="url(#window)"><rect class="move" width="10" height="10"/></g>
                    <path class="dash" d="M0 0H60" stroke="red" stroke-dasharray="5 5"/>
                  </g>
                </svg>""");
        SvgScene scene = SvgScene.compile(doc, 200, 200);
        check(scene != null && scene.layers().size() == 4, "scene splits in document order");
        var layers = scene.layers();
        check(layers.stream().filter(SvgScene.Layer::repaint).count() == 1, "only the dash needs new pixels");
        var moving = layers.get(1);
        check(moving.sigma() == 4 && !moving.repaint(), "local glow in device pixels");
        var center = new Point2D.Double(moving.width() / 2.0, moving.height() / 2.0);
        check(moving.at(500).transform().transform(center, null).distance(50, 60) < .001, "nested sprite transform");
        var clip = layers.get(2);
        var maskCenter = new Point2D.Double(clip.width() / 2.0, clip.height() / 2.0);
        check(clip.at(0).transform().equals(clip.at(250).transform()), "mask stays in group space");
        check(clip.at(250).uv().transform(maskCenter, null).distance(.5, .5) < .001, "moving paint UV");
        pixel(clip.mask(), clip.width() / 2, clip.height() / 2, 0xffffffff);
        var dash = layers.get(3);
        var first = dash.raster(0);
        var second = dash.raster(500);
        check(first.getRGB(first.getWidth() / 2 + 3, first.getHeight() / 2)
                != second.getRGB(second.getWidth() / 2 + 3, second.getHeight() / 2), "dash pixels change");
        var smil = SvgParser.parse("""
                <svg width="30" height="30"><rect width="10" height="10">
                  <animateTransform type="translate" from="0" to="20" dur="1s"/>
                  <animate attributeName="opacity" from="1" to="0" dur="1s"/>
                </rect></svg>""");
        var sprite = SvgScene.compile(smil, 30, 30).layers().getFirst();
        check(!sprite.repaint() && sprite.at(500).opacity() == .5f
                && sprite.at(500).transform().getTranslateX() - sprite.at(0).transform().getTranslateX() == 10,
                "SMIL translation and opacity reuse the same texture");
        var group = SvgParser.parse("<svg viewBox='0 0 10 10'><g opacity='.5'><rect width='8' height='8'>"
                + "<animateTransform type='rotate' from='0' to='90' dur='1s'/></rect></g></svg>");
        check(SvgScene.compile(group, 20, 20) == null, "group opacity requires software compositing");
        check(SvgScene.compile(doc, 8192, 8192) == null, "oversized scene uses fallback");
    }

    private static void animatedStrokes() {
        String source = """
                <svg viewBox="0 0 100 100">
                  <style>
                    .pulse {animation: pulse 1s linear infinite}
                    .flow {animation: flow 1s linear infinite}
                    @keyframes pulse {from {stroke-width:1px} to {stroke-width:4px}}
                    @keyframes flow {from {stroke-dashoffset:0} to {stroke-dashoffset:-10}}
                  </style>
                  <filter id="light">
                    <feGaussianBlur stdDeviation="2" result="blur"/>
                    <feMerge><feMergeNode in="blur"/><feMergeNode in="SourceGraphic"/></feMerge>
                  </filter>
                  <path class="pulse" d="M10 10H50" fill="none" stroke="#ff0080"/>
                  <path class="flow" d="M0 0H40V80" pathLength="10" fill="none" stroke="red"
                        stroke-width="3" stroke-linecap="round" stroke-linejoin="round"
                        stroke-dasharray="3 7" filter="url(#light)"/>
                </svg>""";
        var scene = SvgScene.compile(SvgParser.parse(source), 100, 100);
        check(scene.layers().stream().noneMatch(SvgScene.Layer::repaint), "描边动画应复用纹理");
        var pulse = scene.layers().getFirst();
        check(pulse.strokeColor().getRGB() == 0xffff0080 && pulse.at(500).strokeValue() == 2.5f, "颜色与采样位置");
        var coverage = pulse.texture(0);
        int x = pulse.width() / 2, y = pulse.height() / 2;
        int packed = coverage.getRGB(x, y);
        check((packed >>> 16 & 255) == (pulse.raster(0).getRGB(x, y) >>> 24), "红色通道保存最细描边");
        check((packed >>> 24) == 255 && (packed >>> 16 & 255) < 255, "四档覆盖率独立存储");
        var flow = scene.layers().getLast();
        var buffer = ByteBuffer.allocate(SvgDashPath.BUFFER_SIZE);
        check(flow.dash() != null && flow.at(500).strokeValue() == -5f, "虚线动画相位");
        flow.dash().write(buffer, -5);
        check(buffer.getFloat(0) == 1 && buffer.getFloat(4) == 1.5f, "虚线段数和半径");
        check(buffer.getFloat(28) - buffer.getFloat(20) == 36, "pathLength 换算后的虚线长度");
        flow.dash().write(buffer, 1);
        check(buffer.getFloat(0) == 2 && buffer.getFloat(24) - buffer.getFloat(16) == 24
                && buffer.getFloat(44) - buffer.getFloat(36) == 12, "跨周期时首尾各保留一段");
        flow.dash().write(buffer, -9);
        check(buffer.getFloat(0) == 2, "等效的负相位");
        var fallback = SvgScene.compile(SvgParser.parse(source.replace("H40V80", "Q40 0 40 80")), 200, 200);
        check(fallback.layers().stream().allMatch(SvgScene.Layer::repaint), "宽描边和曲线虚线保留软件绘制");
    }

    private static BufferedImage render(String xml) {
        return SvgRenderer.render(SvgParser.parse(xml), 20, 10);
    }

    private static void pixel(BufferedImage image, int x, int y, int expected) {
        int actual = image.getRGB(x, y);
        check(actual == expected, "pixel (%d,%d) expected %08x, got %08x".formatted(x, y, expected, actual));
    }

    private static void endpoint(String raw, double x, double y) {
        check(SvgPath.parse(raw).getCurrentPoint().distance(x, y) < 1e-6, raw);
    }

    private static void invalid(String xml) {
        try {
            SvgParser.parse(xml);
            throw new AssertionError("unexpectedly accepted " + xml.substring(0, Math.min(40, xml.length())));
        } catch (IllegalArgumentException expected) {
            // XML 格式错误或输入超过解析限制时，预期会抛出此异常。
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
