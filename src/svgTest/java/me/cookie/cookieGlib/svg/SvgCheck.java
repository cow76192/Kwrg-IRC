package me.cookie.cookieGlib.svg;

import me.cookie.kwrg.util.svg.SvgChatCheck;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgFilter;
import me.cookie.cookieGlib.svg.render.SvgAtlas;
import me.cookie.cookieGlib.svg.render.SvgRenderer;
import me.cookie.cookieGlib.svg.render.SvgDashPath;
import me.cookie.cookieGlib.svg.render.SvgScene;
import me.cookie.cookieGlib.svg.render.SvgVectorPlan;
import me.cookie.cookieGlib.svg.shape.SvgPath;
import me.cookie.cookieGlib.svg.style.SvgMedia;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class SvgCheck {
    public static void main(String[] args) {
        xml();
        pathsAndTransforms();
        viewports();
        referencesAndStyles();
        relativeGeometryLengths();
        directChildSelectors();
        structuralSelectors();
        instanceSelectors();
        instanceBudget();
        mediaQueries();
        nonScalingStrokes();
        zeroLengthStrokes();
        automaticEllipseRadii();
        customProperties();
        computedTransforms();
        transformOrigins();
        textSpaceAndSize();
        computedAnimationBases();
        additiveNumericAnimations();
        implicitSmilTransforms();
        implicitCssTransforms();
        animation();
        animatedGeometry();
        rectangleRadii();
        cssAnimation();
        cssAnimationListsAndLengths();
        strokeAndGlow();
        glowColorSpaces();
        basicShapePathLengths();
        animatedDashPercentages();
        dashBudget();
        filterBudget();
        hslColors();
        modernColors();
        cssColors();
        paintDeclarations();
        paintOrder();
        markers();
        gradientColorSpaces();
        gradientSampling();
        radialStartRadius();
        gradientBoundaries();
        gpuGradients();
        gradientTransforms();
        gradientReferences();
        gradientPercentages();
        patternPercentages();
        patternViewBox();
        objectBoxPatterns();
        patternTileOrigin();
        patternTransforms();
        largePatternWindows();
        smilEndTimes();
        smilKeyframes();
        motionPaths();
        animatedPaths();
        animationTargets();
        animatedGradientStops();
        animatedGradientCoordinates();
        objectBoxClips();
        basicClipsAndBlend();
        vectorClips();
        fractionalClips();
        instanceEffectCoordinates();
        nestedClips();
        textClips();
        animatedClips();
        maskAnimationAndColor();
        objectBoxMasks();
        maskRegions();
        symbolEffects();
        instanceViewports();
        cyclicReferences();
        nestedOpacityBudget();
        embeddedImages();
        rootCompositingEffects();
        textOpacity();
        percentageFontSizes();
        mixedTextRuns();
        visibleTextSpans();
        textPaintBounds();
        positionedTextAnchors();
        textPositionsAndPaths();
        textRendering();
        textKerningAndEmoji();
        animatedTextRuns();
        styleAndVariableGuards();
        numericAndGradientEdges();
        filterRegionsAndPrimitives();
        filterPresentationStyles();
        filterColorSpaces();
        filterComposition();
        transferAndMorphology();
        fractionalFilterOffsets();
        chainedFilterOffsets();
        filterTiles();
        displacementMaps();
        filterSamplingBudget();
        filterBuffers();
        verticalFilterStrips();
        animatedFilterPrimitives();
        primitiveSubregions();
        primitiveDistances();
        smilAndCssAnimationDetails();
        replaceTransformCompilation();
        clipRuleEvenOdd();
        shapeOpacityAndFilterMaskOrder();
        filterClipAndTransformSpace();
        textStrokes();
        percentageStrokeAndAnimatedPatterns();
        switchConditionalSelection();
        filterShadowAndSmilEdges();
        cumulativeSmilAnimations();
        cssImportantKeywordsColorAndLetterSpacing();
        textStartAnchorFontFamilyAndSmilPriority();
        layers();
        gpuSubtrees();
        extendedPartialRepaint();
        atlasAndFrameCache();
        rotationSamplingBudget();
        subtreeSecurityAndScale();
        softwarePlayback();
        animatedStrokes();
        unifiedMixedPipeline();
        largeVectorPathsAndBudget();
        gpuVectorRasterPlan();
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
        invalid("<svg><rect d='" + "a".repeat(SvgParser.MAX_ATTRIBUTE + 1) + "'/></svg>");
        invalid("<svg><path style='" + " ".repeat(SvgParser.MAX_ATTRIBUTE + 1) + "'/></svg>");
        invalid("<svg><path d='M0 0" + " L1 1".repeat(SvgParser.MAX_PATH_ATTRIBUTE / 5 + 2) + "'/></svg>");
        invalid("<svg><style>" + " ".repeat(SvgParser.MAX_STYLE_CHARS + 1) + "</style></svg>");
        invalid("<svg><text>" + "a".repeat(SvgParser.MAX_TEXT_CHARS + 1) + "</text></svg>");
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
        check(SvgRenderer.rasterSize(320, 180, 3, 1).equals(new SvgRenderer.RasterSize(960, 540)),
                "三倍界面缩放按实际像素绘制");
        check(SvgRenderer.rasterSize(640, 180, 3, .5).equals(new SvgRenderer.RasterSize(960, 270)),
                "聊天缩放和界面缩放共同决定纹理尺寸");
        check(SvgRenderer.rasterSize(320, 180, 3, 200f / 324).equals(new SvgRenderer.RasterSize(593, 333)),
                "预览按实际显示尺寸渲染");
        check(SvgRenderer.rasterSize(320, 180, 5, 1).equals(new SvgRenderer.RasterSize(1024, 576)),
                "超出纹理上限时保持宽高比");
        check(SvgRenderer.rasterSize(320, 180, 3, 5f / 320).equals(new SvgRenderer.RasterSize(15, 8)),
                "非预览缩略图按字符尺寸缩放");
        var oversized = SvgRenderer.render(SvgParser.parse("<svg viewBox='0 0 1200 800'/>"), 1200, 800);
        check(oversized.getWidth() == 1024 && oversized.getHeight() == 683, "直接光栅化超过上限时按比例缩小两边");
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
        BufferedImage masked = render("""
                <svg viewBox="0 0 20 10">
                  <defs><mask id="m"><rect width="12" height="10" fill="white"/></mask></defs>
                  <g mask="url(#m)" opacity=".5" fill="red">
                    <rect width="10" height="10"/><rect x="5" width="15" height="10"/>
                  </g>
                </svg>""");
        pixel(masked, 2, 5, 0x80ff0000);
        pixel(masked, 7, 5, 0x80ff0000);
        pixel(masked, 17, 5, 0);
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

    private static void customProperties() {
        BufferedImage art = render("""
                <svg viewBox="0 0 20 10" class="scope" style="--Ink:#16323b;--ink:red;--line:3px;--sky:#4a2a5e">
                  <style>
                    .scope .body {fill:var(--Ink)}
                    .scope .rim {stroke:var(--ink);stroke-width:calc(1px + var(--line) * 1)}
                    .scope stop {stop-color:var(--sky)}
                  </style>
                  <defs>
                    <linearGradient id="sky"><stop offset="0"/><stop offset="1"/></linearGradient>
                  </defs>
                  <g style="--sky:black">
                    <rect width="20" height="10" fill="url(#sky)"/>
                    <rect class="body" x="2" width="5" height="10"/>
                    <path class="rim" d="M9 5H20"/>
                  </g>
                </svg>""");
        pixel(art, 1, 1, 0xff4a2a5e);
        pixel(art, 4, 5, 0xff16323b);
        pixel(art, 12, 3, 0xffff0000);
        pixel(art, 12, 2, 0xff4a2a5e);

        BufferedImage dots = render("""
                <svg viewBox="0 0 20 10">
                  <style>:root {--dot:var(--shade);--shade:blue;--alpha:.5;--a:var(--b);--b:var(--a)}</style>
                  <defs><pattern id="dots" width="5" height="5" patternUnits="userSpaceOnUse">
                    <circle cx="2.5" cy="2.5" r="1.5" fill="var(--dot)"/>
                  </pattern></defs>
                  <rect width="10" height="10" opacity="var(--alpha)" fill="url(#dots)"/>
                  <rect x="10" width="10" height="10" style="--shade:lime" fill="var(--a,var(--shade))"/>
                </svg>""");
        pixel(dots, 2, 2, 0x800000ff);
        pixel(dots, 7, 7, 0x800000ff);
        pixel(dots, 0, 0, 0);
        pixel(dots, 12, 2, 0xff00ff00);
        check(SvgNumbers.length("calc(9px + 3px * .9)", 100, -1) == 11.7, "描边乘法优先");
        check(SvgNumbers.length("calc((50% - 2px) / 2)", 20, -1) == 4, "百分比和括号");
        check(SvgNumbers.length("calc(1px / 0)", 100, -1) == -1, "除零回退");
    }

    private static void transformOrigins() {
        String rect = "<rect x='40' y='40' width='10' height='10' %s/>";
        var doc = SvgParser.parse("<svg viewBox='0 0 100 100'>"
                + rect.formatted("style='transform:scale(2);transform-origin:50px 50px'") + "</svg>");
        var image = SvgRenderer.render(doc, 100, 100);
        pixel(image, 30, 30, 0xff000000);
        pixel(image, 49, 49, 0xff000000);
        pixel(image, 50, 50, 0);
        var box = SvgRenderer.measure(doc);
        check(box != null && box.getX() == 30 && box.getY() == 30 && box.getWidth() == 20,
                "测量与渲染使用同一变换原点");
        var plan = SvgVectorPlan.compile(doc, 100, 100);
        check(plan != null && plan.covers()[0] == 30 && plan.covers()[2] == 50, "矢量计划应以指定原点缩放");
        pixel(renderSquare(rect.formatted("transform='scale(2)' transform-origin='50% 50%'")), 31, 31, 0xff000000);
        pixel(renderSquare(rect.formatted("transform='scale(2)' transform-origin='calc(50% - 5px) 45px'")), 36, 36, 0xff000000);
        var fillBox = renderSquare("<g style='transform:scale(2);transform-origin:center;transform-box:fill-box'>"
                + rect.formatted("") + "</g>");
        pixel(fillBox, 35, 35, 0xff000000);
        pixel(fillBox, 55, 55, 0);

        var animated = SvgParser.parse("""
                <svg viewBox="0 0 100 100"><rect x="40" y="40" width="10" height="10" transform-origin="center">
                  <animateTransform attributeName="transform" type="scale" from="1" to="3" dur="1s"/>
                </rect></svg>""");
        pixel(SvgRenderer.render(animated, 100, 100, 500, false, false), 31, 31, 0xff000000);
        var scene = SvgScene.compile(animated, 100, 100);
        check(scene != null, "固定变换原点的缩放动画应支持 GPU 合成");
        var layer = scene.layers().getFirst();
        Point2D center = new Point2D.Double(layer.width() / 2.0, layer.height() / 2.0);
        check(layer.at(500).transform().transform(center, null).distance(40, 40) < 1,
                "GPU 动画先采样缩放再应用原点");
        var group = SvgParser.parse("""
                <svg viewBox="0 0 100 100"><g style="transform-origin:center;transform-box:fill-box">
                  <animateTransform attributeName="transform" type="scale" from="1" to="3" dur="1s"/>
                  <rect x="40" y="40" width="10" height="10"/>
                </g></svg>""");
        var grouped = SvgScene.compile(group, 100, 100);
        check(grouped != null, "参考框固定的组应保留 GPU 合成");
        var moving = grouped.layers().getFirst();
        Point2D mid = new Point2D.Double(moving.width() / 2.0, moving.height() / 2.0);
        check(moving.at(500).transform().transform(mid, null).distance(45, 45) < 1,
                "缩放组的原点应使用子图形的局部边界");
    }

    private static void textSpaceAndSize() {
        var zero = renderSquare("<text x='10' y='50' font-size='0'>X<tspan dx='5' font-size='20'>A</tspan>Y</text>");
        var direct = renderSquare("<text x='15' y='50' font-size='20'>A</text>");
        check(inkLeft(direct) >= 0 && Arrays.equals(zero.getRGB(0, 0, 100, 100, null, 0, 100),
                direct.getRGB(0, 0, 100, 100, null, 0, 100)), "零字号父节点应保留位置并允许子节点恢复字号");
        String spaced = "<text y='50' font-size='20' %s>A    B</text>";
        int normal = inkRight(renderSquare(spaced.formatted("")));
        int preserved = inkRight(renderSquare(spaced.formatted("xml:space='preserve'")));
        check(preserved > normal + 8, "保留连续空格");
        check(inkRight(renderSquare("<g xml:space='preserve'>" + spaced.formatted("") + "</g>")) == preserved,
                "保留模式应从祖先继承");
        check(inkRight(renderSquare("<g xml:space='preserve'>" + spaced.formatted("xml:space='default'") + "</g>")) == normal,
                "default 应恢复空格折叠");
        String clip = "<clipPath id='t'><text y='50' font-size='0' xml:space='preserve'>"
                + "<tspan font-size='20'>A    B</tspan></text></clipPath><rect width='100' height='100' clip-path='url(#t)'/>";
        check(inkRight(renderSquare(clip)) > normal + 5, "文字裁剪与直接绘制共享空格处理和字号恢复");
    }

    private static void computedTransforms() {
        String rotation = "<rect width='20' height='10' style='transform:translateX(40px) rotate(%s)'/>";
        for (String angle : new String[]{"90deg", "100grad", ".25turn", "1.5707963267948966rad"}) {
            pixel(renderSquare(rotation.formatted(angle)), 35, 15, 0xff000000);
        }
        var matrix = render("""
                <svg viewBox="0 0 20 10">
                  <rect width="6" height="10" fill="red" style="transform:matrix(1,0,0,1,10,0)"/>
                </svg>""");
        pixel(matrix, 2, 5, 0);
        pixel(matrix, 12, 5, 0xffff0000);

        var cascade = SvgParser.parse("""
                <svg viewBox="0 0 100 20" style="transform:translateX(2px)">
                  <style>.shift { transform: translate(var(--dx), 0) } #box {transform:translateX(30px)}</style>
                  <g class="shift" transform="translate(60)" style="--dx:3px">
                    <rect id="box" width="10" height="10" fill="red" transform="translate(70)"
                          style="transform:translateX(10px)">
                      <animateTransform attributeName='transform' type="translate" from="0" to="20" dur="1s" additive="sum"/>
                    </rect>
                  </g>
                </svg>""");
        var scene = SvgScene.compile(cascade, 100, 20);
        check(scene != null && scene.layers().size() == 1, "级联变换与叠加动画应保留 GPU 合成");
        var layer = scene.layers().getFirst();
        var center = new Point2D.Double(layer.width() / 2.0, layer.height() / 2.0);
        for (int time : new int[]{0, 500, 1500}) {
            int x = 20;
            pixel(SvgRenderer.render(cascade, 100, 20, time, false, false), x, 5, 0xffff0000);
            check(layer.at(time).transform().transform(center, null).distance(x, 5) < .001,
                    "GPU 合成应与根节点、组和叶节点的级联变换一致");
        }
        pixel(SvgRenderer.render(cascade, 100, 20, 500, false, true), 20, 5, 0xffff0000);

        var clipped = render("""
                <svg viewBox="0 0 20 10">
                  <defs><rect id="source" width="4" height="10" style="transform:translateX(8px)"/></defs>
                  <clipPath id="c"><use href="#source"/></clipPath>
                  <rect width="20" height="10" fill="red" transform="translate(15)" style="transform:none"
                        clip-path="url(#c)"/>
                </svg>""");
        pixel(clipped, 1, 5, 0);
        pixel(clipped, 9, 5, 0xffff0000);
        var bounds = SvgRenderer.measure(SvgParser.parse("""
                <svg><style>g {transform:translateX(12px)}</style><g><rect width="5" height="8"/></g></svg>"""));
        check(bounds.getX() == 12 && bounds.getWidth() == 5, "缺省视口的包围盒应包含 CSS 变换");
    }

    private static void computedAnimationBases() {
        var fade = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <rect width="20" height="10" fill="red" style="opacity:.2">
                    <animate attributeName="opacity" to="1" dur="1s"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(fade, 20, 10, 500, false, false), 10, 5, 0x99ff0000);
        var scene = SvgScene.compile(fade, 20, 10);
        check(scene != null, "透明度动画使用 GPU 合成");
        var layer = scene.layers().getFirst();
        check(Math.abs(layer.at(500).opacity() - .6) < .001 && Math.abs(layer.at(1500).opacity() - .2) < .001,
                "GPU 透明度轨道使用内联样式作为起点并在动画结束后恢复");

        var inherited = SvgParser.parse("""
                <svg viewBox="0 0 20 10" style="opacity:20%">
                  <animate attributeName="opacity" by=".8" dur="1s"/>
                  <style>g {fill:red} rect {x:20%}</style>
                  <g><rect width="4" height="10" x="0">
                    <animate attributeName="fill" to="blue" dur="1s"/>
                    <animate attributeName="x" by="40%" dur="1s"/>
                  </rect></g>
                </svg>""");
        var middle = SvgRenderer.render(inherited, 20, 10, 500, false, false);
        pixel(middle, 5, 5, 0x99800080);
        pixel(middle, 9, 5, 0);

        var text = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <text y="36" font-size="28" style="fill-opacity:.2"><tspan><tspan>Hi
                    <animate attributeName="fill-opacity" to="1" dur="1s"/>
                  </tspan></tspan></text>
                </svg>""");
        int alpha = maxAlpha(SvgRenderer.render(text, 100, 50, 500, false, false), 0, 0, 100, 50);
        check(Math.abs(alpha - 153) <= 1, "嵌套文字动画从继承的填充透明度开始");

        // 动画轨道用错起点时，局部纹理会在到达终点前裁掉图形。
        var translated = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <style>.moving {x:20%; transform:translateX(10px)}</style>
                  <rect width="100" height="50" fill="black"/>
                  <rect class="moving" x="0" y="10" width="10" height="10" fill="red">
                    <animate attributeName="x" by="40%" dur="1s" fill="freeze"/>
                  </rect>
                </svg>""");
        var tiles = SvgScene.compile(translated, 100, 50);
        check(tiles != null && tiles.layers().size() == 2 && tiles.needsUpdate(0, 500),
                "从 XML 属性位置开始的几何动画应触发局部重绘");
        var moving = tiles.layers().getLast();
        var center = new Point2D.Double(moving.width() / 2.0, moving.height() / 2.0);
        check(moving.at(1000).transform().transform(center, null).distance(35, 15) < .001,
                "局部纹理边界应覆盖 CSS 变换后的完整运动范围");
        pixel(moving.texture(1000), moving.width() / 2 + 20, moving.height() / 2, 0xffff0000);
    }

    private static void additiveNumericAnimations() {
        var moving = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <rect width="100" height="50" fill="black"/>
                  <rect x="20" y="10" width="10" height="10" fill="red">
                    <animate attributeName="x" from="0" to="40" additive="sum" dur="1s" fill="freeze"/>
                    <animate attributeName="width" values="0px;10%" additive="sum" dur="1s" fill="freeze"/>
                  </rect>
                </svg>""");
        var middle = SvgRenderer.render(moving, 100, 50, 500, false, false);
        pixel(middle, 25, 15, 0xff000000);
        pixel(middle, 40, 15, 0xffff0000);
        pixel(middle, 54, 15, 0xffff0000);
        pixel(middle, 55, 15, 0xff000000);
        var scene = SvgScene.compile(moving, 100, 50);
        check(scene != null && scene.layers().size() == 2, "叠加几何动画应支持局部重绘");
        var tile = scene.layers().getLast();
        var center = new Point2D.Double(tile.width() / 2.0, tile.height() / 2.0);
        check(tile.at(1000).transform().transform(center, null).distance(50, 15) < .001,
                "局部纹理应覆盖叠加后的完整范围 [20, 80]");
        pixel(tile.texture(1000), tile.width() / 2 + 29, tile.height() / 2, 0xffff0000);

        var fade = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <rect width="20" height="10" fill="red" style="opacity:20%">
                    <animate attributeName="opacity" from=".1" by=".4" additive="sum" dur="1s"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(fade, 20, 10, 500, false, false), 10, 5, 0x80ff0000);
        var opacity = SvgScene.compile(fade, 20, 10);
        check(opacity != null && Math.abs(opacity.layers().getFirst().at(500).opacity() - .5) < .001,
                "透明度轨道应将 from/by 的贡献叠加到计算样式上");

        var stacked = SvgParser.parse("""
                <svg viewBox="0 0 100 10">
                  <rect x="5" width="10" height="10" fill="red">
                    <animate attributeName="x" from="10" to="30" dur="1s"/>
                    <animate attributeName="x" values="5;15" additive="sum" dur="1s"/>
                    <animate attributeName="x" by="20" additive="sum" dur="1s"/>
                    <animate attributeName="width" to="20" additive="sum" dur="1s"/>
                  </rect>
                </svg>""");
        var frame = SvgRenderer.render(stacked, 100, 10, 500, false, false);
        // x = 20 + 10 + 10。仅有 by 或 to 时，起点已包含底层值。
        pixel(frame, 39, 5, 0);
        pixel(frame, 40, 5, 0xffff0000);
        pixel(frame, 54, 5, 0xffff0000);
        pixel(frame, 55, 5, 0);
    }

    private static void implicitSmilTransforms() {
        String move = """
                <svg viewBox="0 0 100 20">
                  <rect width="10" height="10" fill="red" %s>
                    <animateTransform attributeName='transform' type="translate" to="40 0" dur="1s" fill="freeze" %s/>
                  </rect>
                </svg>""";
        checkTranslation(move.formatted("", ""), 0, 20, 40);
        checkTranslation(move.formatted("style='transform:translateX(10px)'", ""), 10, 10, 10);
        checkTranslation(move.formatted("transform='translate(10)'", "calcMode='discrete'"), 10, 40, 40);
        checkTranslation(move.formatted("transform='translate(10)'", "additive='sum'"), 10, 25, 40);
        checkTranslation(move.formatted("transform='matrix(1 0 0 1 10 0)'", ""), 0, 20, 40);
        var noTarget = SvgParser.parse(move.formatted("", "").replace("attributeName='transform'", ""));
        check(!noTarget.animated(), "缺少目标属性的变换不触发连续重绘");
        pixel(SvgRenderer.render(noTarget, 100, 20, 500, false, false), 5, 5, 0xffff0000);

        var scale = SvgParser.parse("""
                <svg viewBox="0 0 100 20"><rect x="10" width="10" height="6" fill="red">
                  <animateTransform attributeName='transform' type="scale" to="3" dur="1s" fill="freeze"/>
                </rect></svg>""");
        var half = SvgRenderer.render(scale, 100, 20, 500, false, false);
        pixel(half, 16, 5, 0xffff0000);
        pixel(half, 35, 5, 0);
        var scene = SvgScene.compile(scale, 100, 20);
        check(scene != null, "省略起点的缩放保留 GPU 合成");
        var layer = scene.layers().getFirst();
        var center = new Point2D.Double(layer.width() / 2.0, layer.height() / 2.0);
        check(layer.at(500).transform().transform(center, null).distance(22.5, 4.5) < .001,
                "缺少同类型底层变换时缩放从零开始插值");

        var rotate = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <rect x="65" y="45" width="10" height="10" fill="red">
                    <animateTransform attributeName='transform' type="rotate" to="180 50 50" dur="1s" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(rotate, 100, 100, 500, false, false), 2, 70, 0xffff0000);
        var rotation = SvgScene.compile(rotate, 100, 100);
        check(rotation != null, "指定旋转中心的 to 动画保留 GPU 合成");
        var rotating = rotation.layers().getFirst();
        var pivot = new Point2D.Double(rotating.width() / 2.0, rotating.height() / 2.0);
        check(rotating.at(500).transform().transform(pivot, null).distance(0, 70) < .001,
                "旋转动画同时插值角度和旋转中心");
    }

    private static void implicitCssTransforms() {
        String move = """
                <svg viewBox="0 0 100 20">
                  <style>@keyframes move { %s }</style>
                  <rect width="10" height="10" fill="red" transform="translate(20 0)"
                        style="animation:move 1s linear forwards"/>
                </svg>""";
        checkTranslation(move.formatted("to {transform:translateX(60px)}"), 20, 40, 60);
        checkTranslation(move.formatted("from {transform:translateX(60px)}"), 60, 40, 20);
        checkTranslation(move.formatted("50% {transform:translateX(60px)}"), 20, 60, 20);
        checkTranslation(move.formatted("from {transform:none} to {transform:translateX(60px)}"), 0, 30, 60);
        checkTranslation(move.replace("translate(20 0)", "matrix(1 0 0 1 20 0)")
                .formatted("to {transform:translateX(60px)}"), 20, 40, 60);
        checkTranslation(move.replace("animation:move", "transform:translateX(25%%);animation:move")
                .formatted("to {transform:translateX(65px)}"), 25, 45, 65);
        checkTranslation(move.replace("animation:move", "transform-box:fill-box;transform:translateX(50%%);animation:move")
                .formatted("to {transform:translateX(45px)}"), 5, 25, 45);
        checkTranslation("""
                <svg viewBox="0 0 100 20">
                  <g style="transform:translateX(50%)">
                    <rect width="10" height="10" fill="red">
                      <animateTransform attributeName="transform" type="translate" from="0" to="20" dur="1s" fill="freeze"/>
                    </rect>
                  </g>
                </svg>""", 50, 60, 70);

        var turn = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <style>@keyframes turn {to {transform:translate(50px,50px)}}</style>
                  <rect x="15" y="-5" width="10" height="10" fill="red" transform="matrix(-1 0 0 -1 50 50)"
                        style="animation:turn 1s linear forwards"/>
                </svg>""");
        pixel(SvgRenderer.render(turn, 100, 100, 500, false, false), 50, 70, 0xffff0000);
        var turnScene = SvgScene.compile(turn, 100, 100);
        check(turnScene != null, "矩阵与函数之间的补间保留 GPU 合成");
        var turnLayer = turnScene.layers().getFirst();
        var point = new Point2D.Double(turnLayer.width() / 2.0, turnLayer.height() / 2.0);
        check(turnLayer.at(500).transform().transform(point, null).distance(50, 70) < .001,
                "从半圈旋转矩阵补间至平移时保持中点图形大小和方向");

        var shared = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <style>.move {animation:move 1s linear forwards}
                    @keyframes move {to {transform:translateX(60px)}}</style>
                  <g transform="translate(5)">
                    <rect class="move" width="10" height="10" transform="translate(10)" fill="red"/>
                    <rect class="move" y="10" width="10" height="10" style="transform:translateX(30px)" fill="blue"/>
                  </g>
                </svg>""");
        var image = SvgRenderer.render(shared, 100, 20, 500, false, false);
        pixel(image, 45, 5, 0xffff0000);
        pixel(image, 55, 15, 0xff0000ff);
        var scene = SvgScene.compile(shared, 100, 20);
        check(scene != null && scene.layers().size() == 2, "共享关键帧的不同元素保留各自的底层变换");
        for (int i = 0; i < 2; i++) {
            var layer = scene.layers().get(i);
            var center = new Point2D.Double(layer.width() / 2.0, layer.height() / 2.0);
            check(layer.at(500).transform().transform(center, null).distance(45 + 10 * i, 5 + 10 * i) < .001,
                    "图层从各自的局部位置插值，祖先变换只应用一次");
        }
    }

    private static void checkTranslation(String xml, int start, int middle, int end) {
        var doc = SvgParser.parse(xml);
        int[] positions = {start, middle, end};
        for (int i = 0; i < positions.length; i++) {
            var image = SvgRenderer.render(doc, 100, 20, i * 500L, false, false);
            int x = positions[i];
            pixel(image, x, 5, 0xffff0000);
            pixel(image, x + 10, 5, 0);
        }
        var scene = SvgScene.compile(doc, 100, 20);
        check(scene != null && scene.layers().size() == 1, "省略变换端点的动画应保留 GPU 合成");
        var layer = scene.layers().getFirst();
        var center = new Point2D.Double(layer.width() / 2.0, layer.height() / 2.0);
        var frame = scene.newFrame();
        for (int i = 0; i < positions.length; i++) {
            frame.begin(i * 500L);
            frame.evaluate(layer);
            check(frame.transform().transform(center, null).distance(positions[i] + 5, 5) < .001,
                    "编译图层与软件渲染的变换位置一致");
        }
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

    private static void rectangleRadii() {
        String rect = """
                <svg viewBox="0 0 100 100">
                  <rect width="100" height="100" fill="red" %s/>
                </svg>""";
        for (String radii : new String[]{"rx='0' ry='20'", "rx='20' ry='0'", ""}) {
            pixel(SvgRenderer.render(SvgParser.parse(rect.formatted(radii)), 100, 100), 3, 3, 0xffff0000);
        }
        for (String radius : new String[]{"rx='20'", "ry='20'"}) {
            pixel(SvgRenderer.render(SvgParser.parse(rect.formatted(radius)), 100, 100), 3, 3, 0);
        }
        var animated = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <rect width="100" height="100" fill="red" ry="20">
                    <animate attributeName="rx" from="20" to="0" dur="1s" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(animated, 100, 100, 0, false, false), 3, 3, 0);
        pixel(SvgRenderer.render(animated, 100, 100, 1000, false, false), 3, 3, 0xffff0000);
        pixel(SvgRenderer.render(animated, 100, 100, 1000, false, true), 3, 3, 0);
    }

    private static void animatedGeometry() {
        var moving = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <rect x="0" width="20" height="100" fill="red">
                    <animate attributeName="x" from="0" to="100" dur="1s"/>
                  </rect>
                </svg>""");
        check(SvgScene.compile(moving, 100, 100) == null, "几何动画不能复用静态图层");
        BufferedImage frame = SvgRenderer.render(moving, 100, 100, 500, false, false);
        pixel(frame, 10, 50, 0);
        pixel(frame, 49, 50, 0);
        pixel(frame, 50, 50, 0xffff0000);
        pixel(SvgRenderer.render(moving, 100, 100, 500, false, true), 10, 50, 0xffff0000);
        pixel(SvgRenderer.render(moving, 100, 100, 1100, false, false), 10, 50, 0xffff0000);

        var lengths = SvgParser.parse("""
                <svg viewBox="0 0 200 100">
                  <filter id="blur"><feGaussianBlur stdDeviation="1"/></filter>
                  <rect width="10" height="20" fill="blue" filter="url(#blur)">
                    <animate attributeName="x" from="0%" to="50%" dur="1s"/>
                    <animate attributeName="y" from="0" to="50%" dur="1s"/>
                    <animate attributeName="width" values="10px;35%" dur="1s"/>
                  </rect>
                  <circle cx="150" cy="50" r="1" fill="red">
                    <animate attributeName="r" from="0%" to="20%" dur="1s"/>
                  </circle>
                </svg>""");
        frame = SvgRenderer.render(lengths, 200, 100, 500, false, false);
        // 矩形从 (50,25) 开始，宽 40，滤镜裁剪区也要跟随动画。
        pixel(frame, 80, 35, 0xff0000ff);
        pixel(frame, 100, 35, 0);
        pixel(frame, 80, 15, 0);
        // 百分比半径采用归一化对角线，半径约为 15.81。
        pixel(frame, 163, 50, 0xffff0000);
        pixel(frame, 168, 50, 0);

        var lines = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <svg width="50" height="50">
                    <line y1="10" y2="10" x2="10" stroke="red" stroke-width="2">
                      <animate attributeName="x2" by="80%" dur="1s"/>
                    </line>
                  </svg>
                </svg>""");
        frame = SvgRenderer.render(lines, 100, 100, 500, false, false);
        pixel(frame, 29, 10, 0xffff0000);
        pixel(frame, 30, 10, 0);
    }

    private static void cssAnimationListsAndLengths() {
        String xml = """
                <svg viewBox="0 0 100 50">
                  <style>
                    @keyframes tint { from { fill:red } to { fill:blue } }
                    @keyframes fade { from { opacity:0 } to { opacity:1 } }
                    rect { animation-duration:1s, 2s }
                    #b { --name:tint; %s }
                  </style>
                  <rect id="b" width="100" height="50" fill="lime"/>
                </svg>""";
        for (String css : new String[]{
                "animation-name:var(--name),fade;animation-timing-function:linear",
                "animation:var(--name) 1s linear, fade 2s linear",
                "animation:tint 4s,fade 4s;animation-duration:1s,2s;animation-timing-function:linear"}) {
            var doc = SvgParser.parse(xml.formatted(css));
            check(doc.animated(), "动画列表在变量替换和样式层叠后编译");
            var playback = new SvgRenderer.Playback(doc, 100, 50);
            pixel(playback.frame(0), 50, 25, 0);
            pixel(playback.frame(500), 50, 25, 0x40800080);
            pixel(playback.frame(2000), 50, 25, 0xff00ff00);
            pixel(SvgRenderer.render(doc, 100, 50, 500, false, true), 50, 25, 0xff00ff00);
        }
        var steps = SvgParser.parse(xml.formatted("animation:tint 1s steps(4, jump-end) forwards"));
        pixel(SvgRenderer.render(steps, 100, 50, 249, false, false), 50, 25, 0xffff0000);
        pixel(SvgRenderer.render(steps, 100, 50, 250, false, false), 50, 25, 0xffbf0040);
        pixel(SvgRenderer.render(steps, 100, 50, 1000, false, false), 50, 25, 0xff0000ff);
        pixel(SvgRenderer.render(SvgParser.parse(xml.formatted("animation:tint 0s forwards")), 100, 50),
                50, 25, 0xff0000ff);
        String animated = """
                <svg viewBox="0 0 100 50">
                  <style>@keyframes move { from { width:20px; transform:translateX(10px); opacity:var(--from) }
                                           to { width:80px; transform:translateX(calc(50% - 5px)); opacity:1 } }</style>
                  <rect width="10" height="50" style="--from:0; transform-box:fill-box; animation:move 1s linear -.5s paused"/>
                </svg>""";
        samePixels(animated, "<svg viewBox='0 0 100 50'><rect x='15' width='50' height='50' opacity='.5'/></svg>",
                "先采样几何尺寸，再按当前填充框换算百分比位移");
        var doc = SvgParser.parse(animated);
        check(SvgScene.compile(doc, 100, 50) == null && SvgVectorPlan.compile(doc, 100, 50, 500) != null,
                "尺寸动画不能被缓存成静态图层，仍可按帧生成 GPU 矢量数据");
        samePixels("""
                <svg viewBox="0 0 100 50">
                  <style>@keyframes turn { from { transform:matrix(1,0,0,1,0,0) }
                                           to { transform:matrix(-1,0,0,-1,0,0) } }</style>
                  <rect x="20" y="20" width="60" height="10" style="transform-origin:50% 50%;animation:turn 1s linear -.5s"/>
                </svg>""", "<svg viewBox='0 0 100 50'><rect x='45' width='10' height='50'/></svg>",
                "矩阵旋转中点不应退化为零面积");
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

        checkPausedOpacity("paused", 0);
        checkPausedOpacity("-0.5s paused", .5f);
        checkPausedOpacity("0.5s paused", 1);
        checkPausedOpacity("0.5s backwards paused", 0);
        checkPausedOpacity("-1.25s 2 alternate paused", .75f);
        checkPausedOpacity("-2s reverse forwards paused", 0);
    }

    private static void checkPausedOpacity(String timing, float expected) {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 10 10">
                  <style>@keyframes fade {from {opacity:0} to {opacity:1}}</style>
                  <rect width="10" height="10" style="animation:fade 1s linear %s"/>
                </svg>""".formatted(timing));
        var scene = SvgScene.compile(doc, 10, 10);
        check(scene != null, "暂停的透明度动画应支持 GPU 合成");
        for (int time : new int[]{0, 750, 2500}) {
            int alpha = SvgRenderer.render(doc, 10, 10, time, false, false).getRGB(5, 5) >>> 24;
            check(alpha == Math.round(expected * 255), timing + " 在 " + time + "ms 的 Alpha 为 " + alpha);
            check(scene.layers().getFirst().at(time).opacity() == expected, "GPU 图层暂停位置错误 " + timing);
        }
    }

    private static void glowColorSpaces() {
        String source = """
                <svg viewBox="0 0 100 100">
                  <defs>
                    <linearGradient id="g"><stop stop-color="red"/><stop offset="1" stop-color="blue"/></linearGradient>
                    <filter id="f" color-interpolation-filters="%s">
                      <feGaussianBlur stdDeviation="2" result="b"/>
                      <feMerge style="color-interpolation-filters:%s">
                        <feMergeNode in="b"/><feMergeNode in="SourceGraphic"/>
                      </feMerge>
                    </filter>
                  </defs>
                  <rect width="40" height="30" fill="url(#g)" filter="url(#f)">
                    <animateMotion path="M20 20H50" dur="1s"/>
                  </rect>
                </svg>""";
        for (String blur : new String[]{"linearRGB", "sRGB"}) {
            for (String merge : new String[]{"linearRGB", "sRGB"}) {
                var scene = SvgScene.compile(SvgParser.parse(source.formatted(blur, merge)), 100, 100);
                check(scene != null, "混合色域辉光应可编译为合成图层");
                var layer = scene.layers().getFirst();
                check(layer.sigma() > 0 && layer.linearBlur() == blur.equals("linearRGB")
                                && layer.linearMerge() == merge.equals("linearRGB"),
                        "分别继承模糊和合并的工作色域");
            }
        }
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

    private static void basicShapePathLengths() {
        String line = """
                <svg viewBox="0 0 100 50">
                  <line x1="10" x2="90%" y1="25" y2="25" pathLength="1"
                        stroke="red" stroke-width="4" stroke-dasharray=".5 .5"/>
                </svg>""";
        samePixels(line, line.replace("line x1=\"10\" x2=\"90%\" y1=\"25\" y2=\"25\"", "path d='M10 25H90'"),
                "按解析后的直线长度缩放虚线");
        String offset = line.replace("pathLength", "stroke-dashoffset='.25' pathLength");
        samePixels(offset, offset.replace("pathLength=\"1\"", "").replace(".5 .5", "40 40").replace(".25", "20"),
                "虚线偏移和长度使用相同的换算比例");
        String mixed = offset.replace(".5 .5", ".5 20%").replace(".25", "10%");
        samePixels(mixed, mixed.replace("pathLength=\"1\"", "").replace(".5 20%", "40 20%"),
                "pathLength 不改变视口百分比虚线或偏移");
        String animated = line.replace("/>", "><animate attributeName='x2' from='30' to='90' dur='1s'/></line>");
        BufferedImage frame = SvgRenderer.render(SvgParser.parse(animated), 100, 50, 500, false, false);
        pixel(frame, 33, 25, 0xffff0000);
        pixel(frame, 36, 25, 0);

        for (String geometry : new String[]{"rect x='10' y='5' width='80' height='40'",
                "rect x='10' y='5' width='80' height='40' rx='8'",
                "circle cx='50' cy='25' r='20'", "ellipse cx='50' cy='25' rx='40' ry='20'"}) {
            String shape = "<svg viewBox='0 0 100 50'><" + geometry
                    + " pathLength='1' fill='none' stroke='red' stroke-width='4' stroke-dasharray='.5 .5'/></svg>";
            BufferedImage image = SvgRenderer.render(SvgParser.parse(shape), 100, 50);
            // 椭圆从右侧向下描边，矩形从上边左端开始。
            boolean rect = geometry.startsWith("rect");
            pixel(image, 50, rect ? 5 : 45, 0xffff0000);
            pixel(image, 50, rect ? 45 : 5, 0);
        }
    }

    private static void animatedDashPercentages() {
        String template = """
                <svg viewBox="0 0 100 100">
                  %s
                  <line x1="10" x2="90" y1="50" y2="50" pathLength="1" stroke="red"
                        stroke-width="4" stroke-dasharray=".5 .5" %s>%s</line>
                </svg>""";
        String css = "<style>@keyframes flow {to {stroke-dashoffset: 20%}}</style>";
        String smil = "<animate attributeName='stroke-dashoffset' to='20%' dur='1s'/>";
        for (String from : new String[]{"0%", ".25"}) {
            String base = "stroke-dashoffset='" + from + "'";
            // 80 个用户单位的直线，.25 对应 20，20% 始终按 100 的视口对角线基准计算。
            String expected = "0%".equals(from) ? "10%" : "20%";
            var still = SvgRenderer.render(SvgParser.parse(template.formatted("", "stroke-dashoffset='" + expected + "'", "")), 100, 100);
            for (String source : new String[]{template.formatted("", base, smil),
                    template.formatted(css, base + " style='animation: flow 1s linear infinite'", "")}) {
                var frame = SvgRenderer.render(SvgParser.parse(source), 100, 100, 500, false, false);
                check(Arrays.equals(frame.getRGB(0, 0, 100, 100, null, 0, 100),
                        still.getRGB(0, 0, 100, 100, null, 0, 100)), "动画虚线偏移只对绝对长度应用 pathLength");
            }
        }
    }

    private static void dashBudget() {
        String path = "<svg viewBox='0 0 100 100'><path d='M0 50H100' stroke='red' ";
        int solid = SvgRenderer.render(SvgParser.parse(path + "/></svg>"), 100, 100).getRGB(15, 50);
        check(solid != 0, "实线参照像素应可见");
        // 回归时避免等待 AWT 展开数千万段虚线。
        CompletableFuture.runAsync(() -> {
            for (String attrs : new String[]{"stroke-dasharray='0.000001 0.000001'",
                    "pathLength='100000000' stroke-dasharray='1'",
                    "stroke-dasharray='0 0.000001 0 0.000001'"}) {
                var doc = SvgParser.parse(path + attrs + "/></svg>");
                pixel(SvgRenderer.render(doc, 100, 100), 15, 50, solid);
            }
            var normal = SvgParser.parse(path + "stroke-dasharray='10'/></svg>");
            var image = SvgRenderer.render(normal, 100, 100);
            pixel(image, 5, 50, solid);
            pixel(image, 15, 50, 0);
            // 一条长曲线反复折返，首尾位置相同，不能只按端点距离估算。
            String curve = "<path d='M0 50C100000 50 -100000 50 0 50' fill='none' stroke='red' stroke-dasharray='1'/>";
            var curved = SvgParser.parse("<svg viewBox='0 0 100 100'>" + curve + "</svg>");
            pixel(SvgRenderer.render(curved, 100, 100), 15, 50, solid);

            // 前八条路径耗尽当前帧预算，下一帧的普通虚线仍应有间隙。
            String line = "<path d='M0 5H8190' stroke='red' stroke-dasharray='1 1'/>";
            var many = SvgParser.parse("<svg viewBox='0 0 100 100'>" + line.repeat(8)
                    + "<path d='M0 50H100' stroke='red' stroke-dasharray='10'/></svg>");
            pixel(SvgRenderer.render(many, 100, 100), 15, 50, solid);
            pixel(SvgRenderer.render(normal, 100, 100), 15, 50, 0);
        }).orTimeout(3, TimeUnit.SECONDS).join();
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
                  <animateTransform attributeName='transform' type="translate" from="0" to="20" dur="1s"/>
                  <animate attributeName="opacity" from="1" to="0" dur="1s"/>
                </rect></svg>""");
        var sprite = SvgScene.compile(smil, 30, 30).layers().getFirst();
        check(!sprite.repaint() && sprite.at(500).opacity() == .5f
                && sprite.at(500).transform().getTranslateX() - sprite.at(0).transform().getTranslateX() == 10,
                "SMIL translation and opacity reuse the same texture");
        var group = SvgParser.parse("<svg viewBox='0 0 10 10'><g opacity='.5'><rect width='8' height='8'>"
                + "<animateTransform attributeName='transform' type='rotate' from='0' to='90' dur='1s'/></rect></g></svg>");
        check(SvgScene.compile(group, 20, 20) == null, "group opacity requires software compositing");
        check(SvgScene.compile(doc, 8192, 8192) == null, "oversized scene uses fallback");
    }

    private static void gpuSubtrees() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <defs>
                    <mask id="fade"><rect width="100" height="50" fill="white"/></mask>
                    <clipPath id="window"><rect x="5" y="5" width="90" height="40"/></clipPath>
                  </defs>
                  <rect width="100" height="50" fill="blue" mask="url(#fade)"/>
                  <g clip-path="url(#window)">
                    <g>
                      <animateTransform attributeName='transform' type="translate" values="0 0;10 0;0 0" dur="1s" repeatCount="indefinite"/>
                      <g><rect x="10" y="10" width="10" height="10" fill="red"/></g>
                      <circle cx="30" cy="20" r="6" fill="yellow"/>
                      <ellipse cx="30" cy="20" rx="4" ry="0" fill="white">
                        <animate attributeName="ry" values="0;0;4;0" keyTimes="0;.4;.5;1" dur="1s"/>
                      </ellipse>
                      <circle cx="70" cy="20" r="4" fill="red"/>
                    </g>
                  </g>
                </svg>""");
        var scene = SvgScene.compile(doc, 200, 100);
        check(scene != null && scene.layers().size() == 4, "连续静态子树合并，几何动画两侧分别保留图层");
        var layers = scene.layers();
        var moving = layers.get(1);
        check(!moving.repaint() && moving.clip().equals(new SvgScene.Clip(10, 10, 190, 90)),
                "矩形裁剪固定在父视口");
        check(Math.abs(moving.at(500).transform().getTranslateX() - moving.at(0).transform().getTranslateX()
                - 20) < .001, "父组平移映射到实际像素");
        check(!scene.needsUpdate(0, 300) && scene.needsUpdate(300, 500), "只有几何变化才触发局部绘制");
        BufferedImage[] textures = new BufferedImage[layers.size()];
        scene.forEachUpdate(true, 0, 0, (index, layer) -> textures[index] = layer.texture(0));
        pixel(textures[2], textures[2].getWidth() / 2, textures[2].getHeight() / 2, 0);
        int[] count = new int[1];
        scene.forEachUpdate(false, 0, 500, (index, layer) -> {
            check(index == 2 && layer.width() * layer.height() < 500, "只上传变化的局部纹理");
            count[0]++;
            textures[index] = layer.texture(500);
        });
        check(count[0] == 1, "静态、平移和前景图层均不重复上传");
        pixel(textures[2], textures[2].getWidth() / 2, textures[2].getHeight() / 2, 0xffffffff);
        scene.forEachUpdate(false, 500, 1000, (index, layer) -> textures[index] = layer.texture(1000));
        pixel(textures[2], textures[2].getWidth() / 2, textures[2].getHeight() / 2, 0);

        var capped = SvgParser.parse("<svg viewBox='0 0 20 20'>"
                + ("<g><animateTransform attributeName='transform' type='rotate' from='0' to='360' dur='1s'/>"
                + "<circle cx='10' cy='10' r='3'/></g>").repeat(65) + "</svg>");
        check(SvgScene.compile(capped, 20, 20) == null, "独立运动图层超限时保留软件回退");
    }

    private static void extendedPartialRepaint() {
        // rect 的 x/width 百分比动画和 line 的 by 动画在存在静态背景时走局部重绘。
        var bar = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <defs><mask id="m"><rect width="100" height="50" fill="white"/></mask></defs>
                  <rect width="100" height="50" fill="#102030" mask="url(#m)"/>
                  <rect x="10" y="10" width="10" height="10" fill="red" filter="none" mask="none" clip-path="none">
                    <animate attributeName="x" from="10%" to="30%" dur="1s"/>
                    <animate attributeName="width" values="10;20" dur="1s"/>
                  </rect>
                  <line x1="10" y1="35" x2="20" y2="35" stroke="lime" stroke-width="2">
                    <animate attributeName="x2" by="30%" dur="1s"/>
                  </line>
                </svg>""");
        var scene = SvgScene.compile(bar, 200, 100);
        check(scene != null && scene.layers().size() == 3, "静态背景与两个局部几何动画分别分层");
        var layers = scene.layers();
        check(!layers.get(0).repaint() && layers.get(1).repaint() && layers.get(2).repaint(),
                "仅几何动画图层标记为重绘");
        check(scene.needsUpdate(0, 500), "百分比几何属性变化触发局部更新");
        var rectImg0 = layers.get(1).texture(0);
        var rectImg5 = layers.get(1).texture(500);
        check(!Arrays.equals(rectImg0.getRGB(0, 0, rectImg0.getWidth(), rectImg0.getHeight(), null, 0, rectImg0.getWidth()),
                rectImg5.getRGB(0, 0, rectImg5.getWidth(), rectImg5.getHeight(), null, 0, rectImg5.getWidth())),
                "矩形宽度与位置变化产生新局部纹理");

        // CSS 变换与透明度动画和蒙版共存时可在子树路径走 GPU 合成。
        var mixedCss = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <style>
                    .drift { animation: drift 1s linear infinite }
                    .blink { animation: blink 1s linear infinite }
                    @keyframes drift { from { transform: translate(0px, 0px) } to { transform: translate(20px, 0px) } }
                    @keyframes blink { from { opacity: 1 } to { opacity: 0 } }
                  </style>
                  <defs>
                    <mask id="m"><rect width="100" height="50" fill="white"/></mask>
                    <clipPath id="outer"><rect x="0" y="0" width="100" height="50"/></clipPath>
                    <clipPath id="innerA"><rect x="10" y="5" width="60" height="40"/></clipPath>
                    <clipPath id="innerB"><rect x="20" y="10" width="60" height="30"/></clipPath>
                  </defs>
                  <g clip-path="url(#outer)">
                    <rect width="100" height="50" fill="blue" mask="url(#m)"/>
                    <g clip-path="url(#innerA)">
                      <g clip-path="url(#innerB)">
                        <g class="drift"><circle cx="25" cy="25" r="5" fill="yellow"/></g>
                        <rect class="blink" x="30" y="15" width="8" height="8" fill="red"/>
                      </g>
                    </g>
                  </g>
                </svg>""");
        var cssScene = SvgScene.compile(mixedCss, 200, 100);
        check(cssScene != null && cssScene.layers().size() == 3, "CSS 变换与透明度动画可与蒙版及嵌套裁剪共存");
        check(cssScene.layers().get(0).clip() == null, "覆盖全画布的冗余裁剪自动省略");
        check(cssScene.layers().get(1).clip().equals(new SvgScene.Clip(40, 20, 140, 80)), "嵌套固定矩形裁剪求交");
        check(!cssScene.layers().get(1).repaint() && !cssScene.layers().get(2).repaint(), "CSS 变换与透明度无需重绘纹理");
        check(Math.abs(cssScene.layers().get(2).at(500).opacity() - 0.5f) < 0.01f, "叶节点 CSS 透明度走顶点 Alpha");

        // 组级 CSS 透明度动画必须回退软件合成。
        var groupCssOpacity = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <style>
                    .fade { animation: fade 1s linear infinite }
                    @keyframes fade { from { opacity: 1 } to { opacity: 0 } }
                  </style>
                  <defs><mask id="m"><rect width="100" height="50" fill="white"/></mask></defs>
                  <rect width="100" height="50" fill="blue" mask="url(#m)"/>
                  <g class="fade"><rect width="20" height="20" fill="red"/><rect x="10" width="20" height="20" fill="green"/></g>
                </svg>""");
        check(SvgScene.compile(groupCssOpacity, 200, 100) == null, "组级 CSS 透明度动画保留软件回退");
    }

    private static void rotationSamplingBudget() {
        String layer = "<rect x='202' y='226' width='470' height='470'><animateTransform attributeName='transform' "
                + "type='rotate' from='0 500 500' to='90 500 500' dur='3s'/></rect>";
        String svg = "<svg viewBox='0 0 1024 1024'>%s</svg>";
        for (int count : new int[]{8, 10, 14, 19}) {
            var scene = SvgScene.compile(SvgParser.parse(svg.formatted(layer.repeat(count))), 1024, 1024);
            if (count == 19) {
                check(scene == null, "原倍率仍超过像素预算时回退软件渲染");
                continue;
            }
            check(scene != null && scene.layers().size() == count && scene.pixels() <= 4 * 1024 * 1024,
                    "超采样降级保留全部图层并遵守总预算");
            int expected = count == 8 ? 709 : count == 10 ? 592 : 474;
            for (var item : scene.layers()) {
                check(item.width() == expected && item.height() == expected && !item.repaint(),
                        "超预算前后加入的旋转图层应使用相同的倍率");
            }
        }
    }

    private static void atlasAndFrameCache() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 200 100">
                  <defs><mask id="m"><rect width="200" height="100" fill="white"/></mask></defs>
                  <rect width="200" height="100" fill="#223344" mask="url(#m)"/>
                  <g>
                    <animateTransform attributeName='transform' type="translate" values="0 0;10 0;0 0" dur="1s" repeatCount="indefinite"/>
                    <g><circle cx="30" cy="30" r="12" fill="red"/></g>
                    <g><circle cx="35" cy="35" r="10" fill="yellow"/></g>
                    <g>
                      <animateTransform attributeName='transform' type="rotate" values="0 60 50;90 60 50" dur="1s" repeatCount="indefinite"/>
                      <rect x="50" y="40" width="20" height="20" fill="lime"/>
                    </g>
                    <g>
                      <animateTransform attributeName='transform' type="rotate" values="0 120 50;-90 120 50" dur="1s" repeatCount="indefinite"/>
                      <rect x="110" y="40" width="20" height="20" fill="cyan"/>
                    </g>
                    <ellipse cx="160" cy="50" rx="8" ry="0" fill="white">
                      <animate attributeName="ry" values="0;8;0" dur="1s" repeatCount="indefinite"/>
                    </ellipse>
                  </g>
                </svg>""");
        var scene = SvgScene.compile(doc, 200, 100);
        check(scene != null, "多静态与旋转图层编译成功");
        // 同一父变换下的相邻重叠静态子组合并为一层：背景 + 合并圆 + 旋转矩形1 + 旋转矩形2 + 重绘椭圆 = 5 层。
        check(scene.layers().size() == 5, "相邻重叠静态子组合并后共 5 层");

        SvgAtlas atlas = scene.atlas();
        check(!atlas.pages().isEmpty(), "静态小图层打包进纹理图集");
        check(atlas.slotOf(4) == null, "局部重绘图层不打入静态图集");
        for (SvgAtlas.Page page : atlas.pages()) {
            check(page.width() <= 1024 && page.height() <= 1024, "图集页尺寸受限");
            var slots = page.slots();
            for (int i = 0; i < slots.size(); i++) {
                SvgAtlas.Slot a = slots.get(i);
                check(a.x() >= 1 && a.y() >= 1 && a.x() + a.width() + 1 <= page.width()
                        && a.y() + a.height() + 1 <= page.height(), "图集槽位四周保留透明留边");
                for (int j = i + 1; j < slots.size(); j++) {
                    SvgAtlas.Slot b = slots.get(j);
                    boolean disjoint = a.x() + a.width() + 1 <= b.x() || b.x() + b.width() + 1 <= a.x()
                            || a.y() + a.height() + 1 <= b.y() || b.y() + b.height() + 1 <= a.y();
                    check(disjoint, "同页图集槽位互不重叠且保留间隙");
                }
            }
        }
        // 验证 blitAbgr 写入正确且不污染留边透明像素。
        SvgAtlas.Page firstPage = atlas.pages().getFirst();
        int[] buf = new int[firstPage.width() * firstPage.height()];
        SvgAtlas.Slot slot0 = firstPage.slots().getFirst();
        BufferedImage tileImg = scene.layers().get(slot0.layerIndex()).texture(0);
        SvgAtlas.blitAbgr(tileImg, buf, firstPage.width(), slot0.x(), slot0.y());
        check(buf[(slot0.y() - 1) * firstPage.width() + slot0.x()] == 0, "图集上方留边保持完全透明");
        check(buf[slot0.y() * firstPage.width() + (slot0.x() - 1)] == 0, "图集左侧留边保持完全透明");

        var edges = new BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB);
        edges.setRGB(0, 0, 0x0000ffff);
        edges.setRGB(1, 0, 0x80ff8040);
        edges.setRGB(2, 0, 0xffaabbcc);
        int[] premultiplied = {0, 0x80204080, 0xffccbbaa};
        int[] row = new int[3];
        SvgAtlas.blitAbgr(edges, row, 3, 0, 0, true);
        check(Arrays.equals(row, premultiplied) && Arrays.equals(SvgAtlas.toAbgr(edges, true), row),
                "单图和图集必须在双线性采样前预乘，透明像素不能残留颜色");
        edges.setRGB(0, 0, 0x04030201);
        check(SvgAtlas.toAbgr(edges)[0] == 0x04010203, "线宽采样的四通道覆盖率不能预乘");

        // 验证 Frame 单帧矩阵缓存与 Layer.at(time) 在不同时刻及重复求值时完全一致。
        SvgScene.Frame frame = scene.newFrame();
        double[] mExpected = new double[6], mActual = new double[6];
        for (long t : new long[]{0, 250, 250, 750}) {
            frame.begin(t);
            for (SvgScene.Layer layer : scene.layers()) {
                SvgScene.Placement p = layer.at(t);
                frame.evaluate(layer);
                check(Math.abs(p.opacity() - frame.opacity()) < 1e-6f, "Frame 透明度与 at() 一致");
                p.transform().getMatrix(mExpected);
                frame.transform().getMatrix(mActual);
                for (int k = 0; k < 6; k++) {
                    check(Math.abs(mExpected[k] - mActual[k]) < 1e-9, "Frame 缓存矩阵与 at() 一致");
                }
            }
        }
    }

    private static void subtreeSecurityAndScale() {
        // 嵌套放大组应按实际像素倍率生成清晰纹理，圆角描边不应按 miterlimit 过度膨胀。
        var scaled = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs><mask id="m"><rect width="100" height="100" fill="white"/></mask></defs>
                  <rect width="100" height="100" fill="black" mask="url(#m)"/>
                  <g transform="scale(4)">
                    <g>
                      <animateTransform attributeName='transform' type="rotate" from="0 10 10" to="90 10 10" dur="1s"/>
                      <path d="M5 10H15" stroke="red" stroke-width="4" stroke-linecap="round" stroke-linejoin="round" fill="none"/>
                    </g>
                  </g>
                </svg>""");
        var scaledScene = SvgScene.compile(scaled, 100, 100);
        check(scaledScene != null && scaledScene.layers().size() == 2, "嵌套放大组可编译为高清图层");
        SvgScene.Layer strokeLayer = scaledScene.layers().get(1);
        check(strokeLayer.width() > 50 && strokeLayer.height() < 50, "按实际缩放倍率采样且圆角描边未按 miterlimit 膨胀");

        // 恶意超大几何动画和极端缩放必须安全回退，不能突破纹理与像素预算。
        var hugeGeo = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs><mask id="m"><rect width="100" height="100" fill="white"/></mask></defs>
                  <rect width="100" height="100" fill="black" mask="url(#m)"/>
                  <rect x="0" y="0" width="10" height="10" fill="red">
                    <animate attributeName="width" from="10" to="1000000" dur="1s"/>
                  </rect>
                </svg>""");
        check(SvgScene.compile(hugeGeo, 100, 100) == null, "超大几何动画安全回退软件渲染");

        var hugeScale = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs><mask id="m"><rect width="100" height="100" fill="white"/></mask></defs>
                  <rect width="100" height="100" fill="black" mask="url(#m)"/>
                  <g transform="scale(100000)">
                    <g><animateTransform attributeName='transform' type="rotate" from="0" to="90" dur="1s"/><rect width="1" height="1" fill="red"/></g>
                  </g>
                </svg>""");
        check(SvgScene.compile(hugeScale, 100, 100) == null, "极端缩放安全回退软件渲染");

        var zeroScale = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs><mask id="m"><rect width="100" height="100" fill="white"/></mask></defs>
                  <rect width="100" height="100" fill="black" mask="url(#m)"/>
                  <g transform="scale(0)">
                    <g><animateTransform attributeName='transform' type="rotate" from="0" to="90" dur="1s"/><rect width="10" height="10" fill="red"/></g>
                  </g>
                </svg>""");
        check(SvgScene.compile(zeroScale, 100, 100) == null, "退化零缩放安全回退软件渲染");

        // 大面积重绘超过单帧重绘像素上限时安全回退软件渲染。
        var fullRepaint = SvgParser.parse("""
                <svg viewBox="0 0 1000 1000">
                  <defs><mask id="m"><rect width="1000" height="1000" fill="white"/></mask></defs>
                  <rect width="1000" height="1000" fill="black" mask="url(#m)"/>
                  <rect x="0" y="0" width="800" height="800" fill="red">
                    <animate attributeName="width" from="700" to="900" dur="1s"/>
                  </rect>
                </svg>""");
        check(SvgScene.compile(fullRepaint, 800, 800) == null, "大面积局部重绘超过预算时安全回退软件渲染");
    }

    private static void softwarePlayback() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 40 20">
                  <defs>
                    <filter id="blur"><feGaussianBlur stdDeviation="1"/></filter>
                    <mask id="left"><rect width="32" height="20" fill="white"/></mask>
                    <rect id="instance" width="4" height="4" filter="url(#blur)" fill="red"/>
                  </defs>
                  <rect width="40" height="20" fill="blue" mask="url(#left)"/>
                  <g>
                    <animateTransform attributeName='transform' type="translate" begin=".2s" dur="1s" from="0 0" to="20 0"/>
                    <rect width="6" height="6" filter="url(#blur)" fill="red"/>
                    <use href="#instance" y="12"/>
                  </g>
                  <g opacity=".5">
                    <circle cy="10" r="4" fill="lime">
                      <animate attributeName="cx" from="0" to="40" dur="1s"/>
                    </circle>
                  </g>
                  <rect x="12" y="8" width="4" height="4" fill="white" filter="url(#blur)"/>
                </svg>""");
        for (int width : new int[]{40, 120}) {
            int height = width / 2;
            var playback = new SvgRenderer.Playback(doc, width, height);
            for (int t : new int[]{0, 500, 900, 1300, 0}) {
                var expected = SvgRenderer.render(doc, width, height, t, false, false);
                var actual = playback.frame(t);
                check(Arrays.equals(expected.getRGB(0, 0, width, height, null, 0, width),
                        actual.getRGB(0, 0, width, height, null, 0, width)), "缓存不能改变动画像素或图层顺序");
                // 模拟上传前原地转换像素，下一帧必须完整清除上次写入的内容。
                actual.setRGB(width - 1, height - 1, 0xff123456);
            }
            check(playback.cachedPixels() > 2 * width * height && playback.cachedPixels() <= 3 * width * height,
                    "画布、静态蒙版和模糊图层按播放尺寸缓存");
        }

        String masked = "<rect width='4' height='4' fill='red' mask='url(#empty)'/>";
        var limits = SvgParser.parse("<svg viewBox='0 0 4 4'><defs><mask id='empty'/></defs>"
                + masked.repeat(65) + "<circle r='0'><animate attributeName='cx' to='1' dur='1s'/></circle></svg>");
        var playback = new SvgRenderer.Playback(limits, 4, 4);
        pixel(playback.frame(0), 2, 2, 0xffff0000);
        pixel(playback.frame(250), 2, 2, 0xffff0000);
        check(playback.cachedPixels() == 48, "达到缓存上限后继续正常绘制并保留蒙版预算");

        var css = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <style>
                    .slide {animation: slide 1s linear infinite}
                    @keyframes slide {from {transform:translateX(0px)} to {transform:translateX(20px)}}
                  </style>
                  <g opacity=".5"><rect class="slide" width="6" height="10" fill="red"/></g>
                </svg>""");
        var sliding = new SvgRenderer.Playback(css, 20, 10);
        pixel(sliding.frame(0), 2, 5, 0x80ff0000);
        BufferedImage moved = sliding.frame(500);
        pixel(moved, 2, 5, 0);
        pixel(moved, 12, 5, 0x80ff0000);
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
        String diagonal = source.replace("path class=\"flow\" d=\"M0 0H40V80\"", "line class='flow' x2='60%' y2='80%'");
        var line = SvgScene.compile(SvgParser.parse(diagonal), 100, 100).layers().getLast();
        check(line.dash() != null, "带 pathLength 的直线可编译为虚线批次");
        line.dash().write(buffer, line.at(500).strokeValue());
        check(buffer.getFloat(0) == 1 && buffer.getFloat(24) - buffer.getFloat(16) == 18
                && buffer.getFloat(28) - buffer.getFloat(20) == 24, "编译后的直线使用实际长度缩放虚线和偏移");
        String percent = diagonal.replace("stroke-dashoffset:-10", "stroke-dashoffset:-10%");
        var scaled = SvgScene.compile(SvgParser.parse(percent), 100, 100).layers().getLast();
        scaled.dash().write(buffer, scaled.at(500).strokeValue());
        check(buffer.getFloat(0) == 1 && Math.abs(scaled.at(500).strokeValue() + .5) < 1e-5,
                "编译后的百分比虚线偏移按视口解析，避免被 pathLength 二次缩放");
        var fallback = SvgScene.compile(SvgParser.parse(source.replace("H40V80", "Q40 0 40 80")), 200, 200);
        check(fallback.layers().stream().allMatch(SvgScene.Layer::repaint), "宽描边和曲线虚线保留软件绘制");
    }

    private static void unifiedMixedPipeline() {
        // 统一管线应能在同一文档内混排静态蒙版、非矩形 svg_clip、svg_stroke、虚线辉光与 SMIL 局部重绘。
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <style>
                    .move { animation: move 1s linear infinite }
                    .pulse { animation: pulse 1s linear infinite }
                    .flow { animation: flow 1s linear infinite }
                    @keyframes move { from { transform: translateX(0px) } to { transform: translateX(10px) } }
                    @keyframes pulse { from { stroke-width: 1px } to { stroke-width: 4px } }
                    @keyframes flow { from { stroke-dashoffset: 0 } to { stroke-dashoffset: -10 } }
                  </style>
                  <defs>
                    <mask id="bgMask"><rect width="100" height="100" fill="white"/></mask>
                    <clipPath id="roundWin"><circle cx="20" cy="20" r="10"/></clipPath>
                    <filter id="glow">
                      <feGaussianBlur stdDeviation="2" result="b"/>
                      <feMerge><feMergeNode in="b"/><feMergeNode in="SourceGraphic"/></feMerge>
                    </filter>
                  </defs>
                  <rect width="100" height="100" fill="#112233" mask="url(#bgMask)"/>
                  <g clip-path="url(#roundWin)"><rect class="move" x="10" y="10" width="10" height="20" fill="yellow"/></g>
                  <path class="pulse" d="M10 50H50" fill="none" stroke="#ff0080"/>
                  <path class="flow" d="M10 70H50V90" pathLength="10" fill="none" stroke="cyan"
                        stroke-width="3" stroke-linecap="round" stroke-linejoin="round"
                        stroke-dasharray="3 7" filter="url(#glow)"/>
                  <ellipse cx="80" cy="50" rx="6" ry="0" fill="white">
                    <animate attributeName="ry" values="0;6;0" dur="1s" repeatCount="indefinite"/>
                  </ellipse>
                </svg>""");
        var scene = SvgScene.compile(doc, 100, 100);
        check(scene != null && scene.layers().size() == 5, "混合特性文档应在统一管线编译为 5 层");
        var layers = scene.layers();
        check(!layers.get(0).repaint() && layers.get(0).mask() == null, "蒙版背景缓存为静态层");
        check(layers.get(1).mask() != null && !layers.get(1).repaint(), "非矩形裁剪走 svg_clip 蒙版");
        check(layers.get(2).strokeColor() != null && !layers.get(2).repaint(), "细描边动画走 svg_stroke");
        check(layers.get(3).dash() != null && layers.get(3).sigma() == 2 && !layers.get(3).repaint(),
                "虚线加辉光走 SvgDashPath + SvgGlow");
        check(layers.get(4).repaint(), "仅 SMIL 几何动画层标记为局部重绘");

        // 校验 Frame 与 Layer.at 在全部特殊层（含 UV 与 strokeValue）上完全一致。
        var frame = scene.newFrame();
        double[] expectedM = new double[6], actualM = new double[6];
        double[] expectedUv = new double[6], actualUv = new double[6];
        frame.begin(500);
        for (SvgScene.Layer layer : layers) {
            var p = layer.at(500);
            frame.evaluate(layer);
            check(Math.abs(p.opacity() - frame.opacity()) < 1e-6f, "统一管线透明度一致");
            check(Math.abs(p.strokeValue() - frame.strokeValue()) < 1e-6f, "统一管线描边参数一致");
            p.transform().getMatrix(expectedM);
            frame.transform().getMatrix(actualM);
            for (int k = 0; k < 6; k++) check(Math.abs(expectedM[k] - actualM[k]) < 1e-9, "统一管线矩阵一致");
            check((p.uv() == null) == (frame.uv() == null), "统一管线 UV 存在性一致");
            if (p.uv() != null) {
                p.uv().getMatrix(expectedUv);
                frame.uv().getMatrix(actualUv);
                for (int k = 0; k < 6; k++) check(Math.abs(expectedUv[k] - actualUv[k]) < 1e-9, "统一管线 UV 矩阵一致");
            }
        }

        // 验证 SvgAnimation 复用 SvgStyle 颜色解析后的 transparent 与命名色插值。
        var fadeColor = SvgParser.parse("""
                <svg viewBox="0 0 10 10">
                  <rect width="10" height="10" fill="red">
                    <animate attributeName="fill" from="red" to="transparent" dur="1s"/>
                  </rect>
                </svg>""");
        int mid = SvgRenderer.render(fadeColor, 10, 10, 500, false, false).getRGB(5, 5);
        int midA = (mid >>> 24) & 0xff, midR = (mid >>> 16) & 0xff;
        check(midA >= 126 && midA <= 129 && midR >= 126 && midR <= 129, "transparent 颜色插值正常");
    }

    private static void filterBudget() {
        CompletableFuture.runAsync(() -> {
            // 单滤镜链含 1500 个高斯模糊原语时，渲染级预算应及时截断，避免 512×512 画布长时间阻塞。
            String blurChain = "<feGaussianBlur stdDeviation='1'/>".repeat(1500);
            var heavy = SvgParser.parse("<svg viewBox='0 0 512 512'><defs><filter id='f'>"
                    + blurChain + "</filter></defs><rect width='512' height='512' fill='red' filter='url(#f)'/></svg>");
            BufferedImage heavyImg = SvgRenderer.render(heavy, 512, 512);
            check((heavyImg.getRGB(256, 256) >>> 24) > 200, "超长滤镜链在预算内截断并返回有效图像");

            // 跨节点重复应用滤镜也受同一帧渲染预算约束，不能通过拆分多个节点绕过限制。
            var repeated = SvgParser.parse("<svg viewBox='0 0 512 512'><defs>"
                    + "<filter id='b'><feGaussianBlur stdDeviation='1'/></filter></defs>"
                    + "<rect width='512' height='512' fill='blue' filter='url(#b)'/>".repeat(120) + "</svg>");
            BufferedImage repImg = SvgRenderer.render(repeated, 512, 512);
            check((repImg.getRGB(256, 256) >>> 24) > 200, "多节点重复滤镜在渲染级预算内完成");

            // feMerge 含大量子节点时同样按原语数量受预算拦截。
            String mergeNodes = "<feMergeNode in='SourceGraphic'/>".repeat(1500);
            var hugeMerge = SvgParser.parse("<svg viewBox='0 0 256 256'><defs><filter id='m'><feMerge>"
                    + mergeNodes + "</feMerge></filter></defs><rect width='256' height='256' fill='lime' filter='url(#m)'/></svg>");
            BufferedImage mergeImg = SvgRenderer.render(hugeMerge, 256, 256);
            pixel(mergeImg, 128, 128, 0xff00ff00);

            // Playback 缓存命中时同步扣除滤镜预算，保证首帧与后续帧逐像素一致。
            var anim = SvgParser.parse("<svg viewBox='0 0 256 256'><defs>"
                    + "<filter id='b'><feGaussianBlur stdDeviation='1'/></filter></defs>"
                    + "<rect width='256' height='256' fill='#204060' filter='url(#b)'/>"
                    + "<rect width='20' height='20' fill='red'><animate attributeName='x' from='0' to='100' dur='1s'/></rect>"
                    + "</svg>");
            var playback = new SvgRenderer.Playback(anim, 256, 256);
            for (int t : new int[]{0, 500}) {
                BufferedImage expected = SvgRenderer.render(anim, 256, 256, t, false, false);
                BufferedImage actual = playback.frame(t);
                check(Arrays.equals(expected.getRGB(0, 0, 256, 256, null, 0, 256),
                        actual.getRGB(0, 0, 256, 256, null, 0, 256)), "含滤镜缓存的软件播放帧与直接绘制一致");
            }
        }).orTimeout(3, TimeUnit.SECONDS).join();
    }

    private static void gradientReferences() {
        String svg = """
                <svg xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 20 10">
                  <defs>
                    <linearGradient id="base" gradientUnits="userSpaceOnUse" x2="0" y2="6"
                            gradientTransform="translate(0 1)">
                      <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
                    </linearGradient>
                    <linearGradient id="middle" xlink:href="#base" y2="8"/>
                    <linearGradient id="derived" href="#middle"/>
                    <linearGradient id="local" href="#base"><stop stop-color="lime"/></linearGradient>
                    <linearGradient id="a" href="#b"/><linearGradient id="b" href="#a"/>
                    <radialGradient id="radial" cx=".275" cy=".55" r=".2" href="#base"
                            gradientUnits="objectBoundingBox" gradientTransform="translate(0 0)"/>
                    <radialGradient id="center" href="#radial"/>
                  </defs>
                  <rect width="20" height="10" fill="url(#derived)"/>
                </svg>""";
        BufferedImage inherited = render(svg);
        BufferedImage explicit = render(svg.replace("href=\"#middle\"", """
                href="#base" gradientUnits="userSpaceOnUse" gradientTransform="translate(0 1)" x2="0" y2="8"
                """));
        for (int y = 0; y < 10; y++) pixel(inherited, 12, y, explicit.getRGB(12, y));
        pixel(inherited, 12, 0, 0xffff0000);
        pixel(inherited, 12, 9, 0xff0000ff);
        pixel(render(svg.replace("#derived", "#local")), 5, 5, 0xff00ff00);
        pixel(render(svg.replace("#derived", "#a")), 5, 5, 0);
        // 把圆心放在第 (5, 5) 个像素中心，即 (5.5 / 20, 5.5 / 10)。
        pixel(render(svg.replace("#derived", "#center")), 5, 5, 0xffff0000);
    }

    private static void gradientPercentages() {
        String template = """
                <svg viewBox="0 0 200 100">
                  <linearGradient id="base" gradientUnits="userSpaceOnUse">
                    <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
                  </linearGradient>
                  <%s id="g" href="#base" %s/>
                  <rect x="20" width="160" height="100" fill="url(#g)"/>
                </svg>""";
        String horizontal = template.formatted("linearGradient", "x2='100%'");
        samePixels(horizontal, template.formatted("linearGradient", "x2='200'"), "水平百分比以视口宽度为基准");
        samePixels(template.formatted("linearGradient", ""), horizontal, "线性渐变默认终点为 100%");
        samePixels(template.formatted("linearGradient", "x2='0' y2='100%'"),
                template.formatted("linearGradient", "x2='0' y2='100'"), "垂直百分比以视口高度为基准");
        samePixels(template.formatted("radialGradient", ""),
                template.formatted("radialGradient", "cx='100' cy='50' r='79.0569415'"),
                "径向渐变默认半径为归一化对角线的一半");
        samePixels(template.formatted("radialGradient", "fr='25%'"),
                template.formatted("radialGradient", "fr='39.52847075'"), "起始半径与外半径使用相同的百分比基准");
        samePixels(template.formatted("radialGradient", "cx='40%' cy='60%' fx='30%' fy='50%' r='40%'"),
                template.formatted("radialGradient", "cx='80' cy='60' fx='60' fy='50' r='63.2455532'"),
                "径向渐变的焦点和半径使用各自的基准");
        String nested = horizontal.replace("<rect x=\"20\"", "<svg viewBox='0 0 40 20'><rect")
                .replace("</svg>", "</svg></svg>");
        samePixels(nested, nested.replace("100%", "200"), "外部渐变使用定义处的视口");
        String inside = horizontal.replace("<linearGradient id=\"base\"", "<svg viewBox='0 0 40 20'><linearGradient id=\"base\"")
                .replace("<rect x=\"20\"", "</svg><rect x=\"20\"");
        samePixels(inside, inside.replace("100%", "40"), "内部定义的渐变保留所在视口");
    }

    private static void patternPercentages() {
        String pattern = """
                <svg viewBox="0 0 100 100">
                  <pattern id="p" patternUnits="userSpaceOnUse" width="10" height="10">
                    <rect width="50%" height="10" fill="red"/>
                  </pattern>
                  <rect width="100" height="100" fill="url(#p)"/>
                </svg>""";
        pixel(SvgRenderer.render(SvgParser.parse(pattern), 100, 100), 98, 95, 0xffff0000);
        samePixels(pattern, pattern.replace("50%", "50"), "图案内的百分比宽度使用定义处的 SVG 视口");
        String local = pattern.replace("<pattern ", "<pattern viewBox='0 0 10 10' ");
        samePixels(local, local.replace("50%", "50"), "图案的 viewBox 仅映射子坐标，百分比仍以定义处视口为准");

        // 图案的子元素以定义处视口为基准，两处引用的动画中点均为 10×10。
        var nested = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <pattern id="p" patternUnits="userSpaceOnUse" patternContentUnits="userSpaceOnUse" width="10" height="10">
                    <g><rect height="20%" fill="red">
                      <animate attributeName="width" from="0" to="20%" dur="1s"/>
                    </rect></g>
                  </pattern>
                  <rect width="20" height="10" fill="url(#p)"/>
                  <svg x="20" width="40" height="10" viewBox="0 0 40 10">
                    <rect width="40" height="10" fill="url(#p)"/>
                  </svg>
                </svg>""");
        BufferedImage frame = SvgRenderer.render(nested, 100, 50, 500, false, false);
        pixel(frame, 8, 8, 0xffff0000);
        pixel(frame, 33, 1, 0xffff0000);
        pixel(frame, 34, 1, 0xffff0000);
        pixel(frame, 33, 9, 0xffff0000);
        pixel(frame, 60, 9, 0);
    }

    private static void patternViewBox() {
        String square = """
                <svg viewBox="0 0 20 20">
                  <pattern id="p" patternUnits="userSpaceOnUse" width="20" height="20" viewBox="0 0 10 10">
                    <rect width="10" height="10" fill="red"/>
                  </pattern>
                  <rect width="20" height="20" fill="url(#p)"/>
                </svg>""";
        pixel(SvgRenderer.render(SvgParser.parse(square), 20, 20), 15, 15, 0xffff0000);
        pixel(SvgRenderer.render(SvgParser.parse(square.replace("0 0 10 10", "0 0 0 10")), 20, 20), 5, 5, 0);

        // 宽度超过纹理上限时，居中的正方形仍应占用 20 个用户单位。
        String large = square.replace("0 0 20 20", "0 0 512 20").replace("width=\"20\"", "width=\"512\"");
        BufferedImage capped = SvgRenderer.render(SvgParser.parse(large), 512, 20);
        pixel(capped, 240, 10, 0);
        pixel(capped, 256, 10, 0xffff0000);

        // 非零原点的正方形 viewBox 映射到宽图块，子元素的宽高分别为 10 和 5。
        String wide = """
                <svg viewBox="0 0 20 10">
                  <pattern id="p" patternUnits="userSpaceOnUse" width="20" height="10" viewBox="5 3 10 10" %s>
                    <rect x="5" y="3" width="50%%" height="50%%" fill="red"/>
                    <rect x="5" y="8" width="50%%" height="50%%" fill="blue"/>
                  </pattern>
                  <rect width="20" height="10" fill="url(#p)"/>
                </svg>""";
        BufferedImage meet = render(wide.formatted(""));
        pixel(meet, 4, 2, 0);
        pixel(meet, 6, 2, 0xffff0000);
        pixel(meet, 11, 2, 0xffff0000);
        pixel(meet, 15, 2, 0);
        pixel(render(wide.formatted("preserveAspectRatio='xMaxYMin meet'")), 12, 2, 0xffff0000);
        pixel(render(wide.formatted("preserveAspectRatio='none'")), 2, 2, 0xffff0000);
        pixel(render(wide.formatted("preserveAspectRatio='xMinYMax slice'")), 2, 2, 0xff0000ff);
    }

    private static void objectBoxPatterns() {
        String svg = """
                <svg viewBox="0 0 100 50">
                  <pattern id="p" patternUnits="userSpaceOnUse" patternContentUnits="objectBoundingBox"
                           width="10" height="10">
                    <rect width=".5" height="50%" fill="red"/>
                  </pattern>
                  <rect width="100" height="20" fill="url(#p)"/>
                  <rect x="20" y="30" width="8" height="12" fill="url(#p)"/>
                </svg>""";
        BufferedImage image = SvgRenderer.render(SvgParser.parse(svg), 100, 50);
        pixel(image, 95, 15, 0xffff0000);
        pixel(image, 23, 35, 0xffff0000);
        pixel(image, 24, 35, 0);
        pixel(image, 23, 36, 0xffff0000);
        var relativeHeight = SvgRenderer.render(SvgParser.parse(svg.replace("50%", ".5")), 100, 50);
        pixel(relativeHeight, 23, 35, 0xffff0000);
        pixel(relativeHeight, 23, 36, 0);
        String viewBox = svg.replace("<pattern ", "<pattern viewBox='0 0 1 1' ");
        samePixels(viewBox, viewBox.replace("objectBoundingBox", "userSpaceOnUse"),
                "viewBox 优先于 patternContentUnits");

        String relative = """
                <svg viewBox="0 0 100 50">
                  <pattern id="p" x=".1" y="25%" width="50%" height=".5" patternContentUnits="objectBoundingBox">
                    <rect width=".25" height=".25" fill="red"/>
                  </pattern>
                  <rect x="7" y="3" width="40" height="40" fill="url(#p)"/>
                  <rect x="50" y="5" width="40" height="40" fill="url(#p)"/>
                </svg>""";
        samePixels(relative, relative.replace("<pattern ", "<pattern patternUnits='objectBoundingBox' "),
                "图块默认使用目标包围盒");
        BufferedImage repeated = SvgRenderer.render(SvgParser.parse(relative), 100, 50);
        pixel(repeated, 12, 14, 0xffff0000);
        pixel(repeated, 22, 14, 0);
        pixel(repeated, 55, 16, 0xffff0000);
        pixel(repeated, 53, 16, 0);
    }

    private static void patternTileOrigin() {
        String template = """
                <svg viewBox="0 0 100 50">
                  <pattern id="p" patternUnits="userSpaceOnUse" width="20" height="20" %s>
                    <rect %s fill="red"/>
                  </pattern>
                  <rect width="100" height="50" fill="url(#p)"/>
                </svg>""";
        String child = "x='10' width='10' height='20'";
        String shifted = template.formatted("x='10'", child);
        BufferedImage image = SvgRenderer.render(SvgParser.parse(shifted), 100, 50);
        pixel(image, 15, 5, 0);
        pixel(image, 25, 5, 0xffff0000);
        samePixels(shifted, template.formatted("patternTransform='translate(10 0)'", child),
                "平移图块与移动锚点等效，子图形在图块内的坐标保持不变");
        String offset = template.formatted("x='10' y='10'", "x='5' y='5' width='10' height='10'");
        BufferedImage both = SvgRenderer.render(SvgParser.parse(offset), 100, 50);
        pixel(both, 11, 11, 0);
        pixel(both, 16, 16, 0xffff0000);
        pixel(both, 36, 36, 0xffff0000);
    }

    private static void largePatternWindows() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <defs><pattern id="p" patternContentUnits="objectBoundingBox" width="30" height="20">
                    <rect width=".1" height="1" fill="red">
                      <animate attributeName="width" from="0" to=".2" dur="1s" fill="freeze"/>
                    </rect>
                  </pattern></defs>
                  <svg x="5" width="40" height="20"><rect width="40" height="20" fill="url(#p)"/></svg>
                </svg>""");
        for (int time : new int[]{250, 500, 750}) {
            var image = SvgRenderer.render(doc, 100, 20, time, false, false);
            int edge = 5 + time / 125;
            pixel(image, 5, 10, 0xffff0000);
            pixel(image, edge - 1, 10, 0xffff0000);
            pixel(image, edge, 10, 0);
        }
        // 一个窗口跨越图块末尾和开头。相同图案换到不同的用户坐标后不能复用错误的裁取范围。
        var wrapped = SvgParser.parse("""
                <svg viewBox="0 0 100 30">
                  <pattern id="p" patternUnits="userSpaceOnUse" x="8" width="1000" height="600">
                    <rect width="5" height="30" fill="red"/>
                    <rect x="995" width="5" height="30" fill="blue"/>
                  </pattern>
                  <rect width="30" height="10" fill="url(#p)"/>
                  <rect transform="translate(40 10)" width="30" height="10" fill="url(#p)"/>
                  <rect transform="translate(997 20)" x="-997" width="30" height="10" fill="url(#p)"/>
                </svg>""");
        var tile = SvgRenderer.render(wrapped, 100, 30);
        for (int row = 0; row < 3; row++) {
            int x = new int[]{8, 48, 5}[row], y = row * 10 + 5;
            pixel(tile, x - 5, y, 0xff0000ff);
            pixel(tile, x - 1, y, 0xff0000ff);
            pixel(tile, x, y, 0xffff0000);
            pixel(tile, x + 4, y, 0xffff0000);
            pixel(tile, x + 5, y, 0);
        }
        var scaled = SvgParser.parse("""
                <svg viewBox="0 0 16 8">
                  <pattern id="p" patternUnits="userSpaceOnUse" width="2" height="2">
                    <rect width=".5" height="2" fill="red"/>
                  </pattern>
                  <rect width="16" height="8" fill="url(#p)"/>
                </svg>""");
        tile = SvgRenderer.render(scaled, 64, 32);
        pixel(tile, 0, 5, 0xffff0000);
        pixel(tile, 1, 5, 0xffff0000);
        pixel(tile, 2, 5, 0);
        pixel(tile, 8, 5, 0xffff0000);
    }

    private static void patternTransforms() {
        String stripes = """
                <svg viewBox="0 0 100 50">
                  <pattern id="p" patternUnits="userSpaceOnUse" width="10" height="10" %s>
                    <rect width="5" height="10" fill="red"/>
                  </pattern>
                  <rect width="100" height="50" fill="url(#p)"/>
                </svg>""";
        String scaled = stripes.formatted("patternTransform='scale(2)'");
        BufferedImage image = SvgRenderer.render(SvgParser.parse(scaled), 100, 50);
        pixel(image, 7, 5, 0xffff0000);
        pixel(image, 12, 5, 0);
        pixel(image, 27, 5, 0xffff0000);
        String doubled = stripes.formatted("").replace("\"10\"", "\"20\"").replace("\"5\"", "\"10\"");
        samePixels(scaled, doubled, "缩放同时改变图块、内容和重复间距");
        BufferedImage subpixel = SvgRenderer.render(SvgParser.parse(
                stripes.formatted("patternTransform='scale(.1)'")), 100, 50);
        for (int x = 0; x < 100; x++) {
            check(Math.abs((subpixel.getRGB(x, 20) >>> 24) - 128) <= 1,
                    "单像素周期的条纹按覆盖率采样，避免缩小时产生明暗条带");
        }
        StringBuilder copies = new StringBuilder("""
                <pattern id="p" patternUnits="userSpaceOnUse" width="4" height="4">
                  <rect width="4" height="4" fill="red"/>
                </pattern>
                """);
        for (int i = 0; i < 48; i++) {
            copies.append("<rect width='2' height='4' fill='url(#p)' transform='translate(")
                    .append(i * 2).append(" 0) scale(").append(1 + i / 1000.0).append(")'/>");
        }
        BufferedImage repeated = renderSquare(copies.toString());
        for (int i = 0; i < 48; i++) pixel(repeated, 2 * i + 1, 1, 0xffff0000);
        samePixels(stripes.formatted("patternTransform='scale(2)' style='transform: none'"),
                stripes.formatted(""), "CSS transform 覆盖 patternTransform");
        BufferedImage rotated = SvgRenderer.render(SvgParser.parse(
                stripes.formatted("patternTransform='translate(0 3) rotate(90)'")), 100, 50);
        pixel(rotated, 7, 5, 0xffff0000);
        pixel(rotated, 2, 10, 0);
        BufferedImage skewed = SvgRenderer.render(SvgParser.parse(
                stripes.formatted("patternTransform='skewX(45)'")), 100, 50);
        pixel(skewed, 7, 5, 0xffff0000);
        pixel(skewed, 7, 9, 0);
        String relative = """
                <svg viewBox="0 0 100 50">
                  <pattern id="p" width=".5" height="1" patternContentUnits="objectBoundingBox"
                           patternTransform="translate(10 0)">
                    <rect width=".25" height="1" fill="red"/>
                  </pattern>
                  <rect x="7" y="3" width="40" height="20" fill="url(#p)"/>
                </svg>""";
        samePixels(relative, relative.replace("patternTransform=\"translate(10 0)\"", "x='.25'"),
                "图块平移量按用户坐标计算，10 个单位等于目标宽度的四分之一");
        String animated = stripes.formatted("").replace("</pattern>", """
                <animateTransform attributeName="patternTransform" type="scale" from="1" to="3" dur="1s"/>
                </pattern>""");
        BufferedImage frame = SvgRenderer.render(SvgParser.parse(animated), 100, 50, 500, false, false);
        pixel(frame, 7, 5, 0xffff0000);
        pixel(frame, 12, 5, 0);
        // 缩放 0.0004 后图块仍宽 2 个像素，采样时不能把微小比例舍入为零。
        String tiny = animated.replace("\"10\"", "\"5000\"").replace("\"5\"", "\"2500\"")
                .replace("from=\"1\" to=\"3\"", "from='.0002' to='.0006'");
        BufferedImage fine = SvgRenderer.render(SvgParser.parse(tiny), 100, 50, 500, false, false);
        pixel(fine, 0, 5, 0xffff0000);
        pixel(fine, 1, 5, 0);
        pixel(SvgRenderer.render(SvgParser.parse(stripes.formatted("patternTransform='scale(0)'")),
                100, 50), 2, 5, 0);
    }

    private static void samePixels(String first, String second, String message) {
        BufferedImage a = SvgRenderer.render(SvgParser.parse(first), 100, 50);
        BufferedImage b = SvgRenderer.render(SvgParser.parse(second), 100, 50);
        check(Arrays.equals(a.getRGB(0, 0, 100, 50, null, 0, 100),
                b.getRGB(0, 0, 100, 50, null, 0, 100)), message);
    }

    private static void basicClipsAndBlend() {
        String rect = "<rect width='100' height='100' fill='red' %s/>";
        String clipped = rect.formatted("style='clip-path:%s'");
        var circle = renderSquare(clipped.formatted("circle(30% at 40% 50%)"));
        pixel(circle, 40, 50, 0xffff0000);
        pixel(circle, 80, 50, 0);
        var ellipse = renderSquare(clipped.formatted("ellipse(40% 20%)"));
        pixel(ellipse, 20, 50, 0xffff0000);
        pixel(ellipse, 50, 25, 0);
        var rounded = renderSquare(clipped.formatted("inset(20% round 10px)"));
        pixel(rounded, 20, 20, 0);
        pixel(rounded, 20, 50, 0xffff0000);
        String polygon = clipped.formatted("polygon(0 0, 100% 100%, 0 100%)");
        pixel(renderSquare(polygon), 50, 50, 0x80ff0000);
        pixel(renderSquare(rect.formatted("style=\"clip-path:path('M0 0L100 100H0Z')\"")), 50, 50, 0x80ff0000);
        var doc = SvgParser.parse("<svg viewBox='0 0 100 100'>" + polygon + "</svg>");
        check(SvgVectorPlan.compile(doc, 100, 100) == null, "矢量计划不能静默丢弃非矩形裁剪");
        String target = rect.formatted("clip-path='url(#c)'");
        String clip = "<clipPath id='c' %s>%s</clipPath>" + target;
        String half = "<rect width='50' height='100'/>";
        pixel(renderSquare(clip.formatted("display='none'", half)), 80, 50, 0xffff0000);
        pixel(renderSquare(clip.formatted("", "<g>" + half + "</g>")), 10, 50, 0);
        pixel(renderSquare(clip.formatted("clip-path='url(#c)'", half)), 10, 50, 0xffff0000);
        pixel(renderSquare(clip.formatted("clip-path='url(#c)'", half)), 80, 50, 0);
        String mask = "<mask id='m' %s>" + rect.formatted("") + "</mask>";
        pixel(renderSquare(mask.formatted("") + rect.formatted("style='mask:url(#m) alpha'")), 50, 50, 0xffff0000);
        pixel(renderSquare(mask.formatted("") + rect.formatted("style='mask:url(#m);mask-mode:luminance'")), 50, 50, 0x36ff0000);
        pixel(renderSquare(mask.formatted("display='none'") + rect.formatted("mask='url(#m)'")), 50, 50, 0xffff0000);
        String dark = mask.formatted("color-interpolation='linearRGB'").replace("red", "#808080");
        pixel(renderSquare(dark + rect.formatted("mask='url(#m)'")), 50, 50, 0x37ff0000);
        String bg = rect.formatted("").replace("red", "blue");
        String top = rect.formatted("style='mix-blend-mode:multiply'");
        pixel(renderSquare(bg + top), 50, 50, 0xff000000);
        pixel(renderSquare(bg + "<g style='isolation:isolate'>" + top + "</g>"), 50, 50, 0xffff0000);
        String group = "<g opacity='.5'><g style='mix-blend-mode:multiply'>" + rect.formatted("") + "</g></g>";
        pixel(renderSquare(bg + group), 50, 50, 0xff80007f);
        var shifted = renderSquare(bg + "<g transform='translate(20 10)'>" + top + "</g>");
        pixel(shifted, 19, 15, 0xff0000ff);
        pixel(shifted, 20, 15, 0xff000000);
        pixel(renderSquare(bg + top.replace("multiply", "difference")), 50, 50, 0xffff00ff);
        pixel(renderSquare(bg + top.replace("multiply", "plus-lighter")), 50, 50, 0xffff00ff);
    }

    private static void vectorClips() {
        var moving = SvgParser.parse("""
                <svg viewBox="0 0 100 100" style="clip-path: inset(10px) view-box">
                  <clipPath id="c"><rect width="32" height="96">
                    <animate attributeName="x" from="0" to="50" dur="1s"/>
                  </rect></clipPath>
                  <defs><rect id="tile" width="90" height="100"/></defs>
                  <g transform="translate(4 0)"><use x="6" href="#tile" clip-path="url(#c)"/></g>
                  <rect x="50" width="40" height="50" fill="blue"/>
                </svg>""");
        var plan = SvgVectorPlan.compile(moving, 100, 100, 500);
        check(plan != null && plan.shapeCount() == 2, "整像素矩形裁剪应进入矢量计划");
        check(Arrays.equals(plan.covers(), 4, 8, new float[]{35, 10, 67, 90}, 0, 4),
                "实例的动态裁剪随实例和父组一起平移，再与根裁剪求交");
        int offset = SvgVectorPlan.COVER_FLOATS + 4;
        check(Arrays.equals(plan.covers(), offset, offset + 4, new float[]{10, 10, 90, 90}, 0, 4),
                "离开裁剪组后恢复外层矩形");

        var nested = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <clipPath id="c"><rect x="2" y="4" width="10" height="8"/></clipPath>
                  <svg x="12" y="8" width="40" height="40" viewBox="0 0 20 20" clip-path="url(#c)">
                    <rect width="20" height="20"/>
                  </svg>
                </svg>""");
        var mapped = SvgVectorPlan.compile(nested, 100, 100);
        check(mapped != null && mapped.shapeCount() == 1
                && Arrays.equals(mapped.covers(), 4, 8, new float[]{16, 16, 36, 32}, 0, 4),
                "子视口映射完成后再解析本地裁剪坐标");
        String group = "<svg viewBox='0 0 100 100'><g %s><rect width='100' height='100'/>"
                + "<rect width='100' height='100' fill='red'/></g></svg>";
        var fractional = SvgVectorPlan.compile(SvgParser.parse(group.formatted("clip-path='inset(10.5px)'")), 100, 100);
        check(fractional != null && fractional.shapeCount() == 2
                && fractional.covers()[4] == 10.5f && fractional.covers()[offset + 2] == 89.5f,
                "未隔离图形的裁剪边缘保留分数像素，逐次计算覆盖率");
        for (String attrs : List.of("clip-path='inset(10.5px)' opacity='.5'", "clip-path='inset(10px round 3px)'",
                "clip-path='inset(10px)' transform='rotate(23)'")) {
            check(SvgVectorPlan.compile(SvgParser.parse(group.formatted(attrs)), 100, 100) == null,
                    "半透明组、圆角或倾斜裁剪需要回退");
        }
        var empty = SvgVectorPlan.compile(SvgParser.parse(group.formatted("clip-path='inset(60%)'")), 100, 100);
        check(empty != null && empty.shapeCount() == 0, "空裁剪跳过子树，不能按无裁剪处理");
    }

    private static void fractionalClips() {
        String pair = "<rect width='20' height='10' fill='red'/><rect width='20' height='10' fill='blue'/>";
        String sample = "<svg viewBox='0 0 20 10'><g %s><g clip-path='inset(0 0 0 4.5px)' %s>"
                + pair + "</g></g></svg>";
        // 两个独立图形的半覆盖叠加为 75%，同组透明度则在合成后只应用一次。
        BufferedImage overlap = render(sample.formatted("", ""));
        pixel(overlap, 3, 4, 0);
        pixel(overlap, 5, 4, 0xff0000ff);
        int color = overlap.getRGB(4, 4);
        check((color >>> 24) == 192 && (color >> 16 & 255) > 80 && (color & 255) > 165,
                "分数裁剪边缘保留先画的红色和后画的蓝色");
        check(render(sample.formatted("", "opacity='.5'")).getRGB(4, 4) >>> 24 == 64,
                "裁剪组自身的透明度作用于整个合成层");
        check(render(sample.formatted("opacity='.5'", "")).getRGB(4, 4) >>> 24 == 96,
                "父组透明度不能改变子组裁剪覆盖率");
        String thin = "<svg viewBox='0 0 20 10'><clipPath id='c'><rect x='4.25' y='3.25' width='.5' height='.5'/>"
                + "</clipPath><g clip-path='url(#c)'>" + pair + "</g></svg>";
        check(render(thin).getRGB(4, 3) >>> 24 == 112, "单像素图层的四个角不能重复混合");
        pixel(render(thin), 5, 3, 0);
        var nested = render("<svg viewBox='0 0 20 10'><svg x='4.5' width='10' height='10'>"
                + "<rect x='-2' width='15' height='10'/></svg></svg>");
        check(nested.getRGB(4, 3) >>> 24 == 128 && nested.getRGB(14, 3) >>> 24 == 128,
                "嵌套视口两侧均保留亚像素覆盖率");
    }

    private static void instanceEffectCoordinates() {
        String source = "<svg viewBox='0 0 20 10'><defs><rect id='t' width='16' height='10' fill='red'/>"
                + "%s</defs><use href='#t' x='4' %s='url(#c)'/></svg>";
        String region = " x='2' y='1' width='6' height='8'";
        for (String effect : List.of("clip-path", "mask", "filter")) {
            String definition = switch (effect) {
                case "clip-path" -> "<clipPath id='c'><rect" + region + "/></clipPath>";
                case "mask" -> "<mask id='c' maskUnits='userSpaceOnUse'" + region
                        + "><rect width='20' height='10' fill='white'/></mask>";
                default -> "<filter id='c' filterUnits='userSpaceOnUse'" + region + "><feOffset/></filter>";
            };
            BufferedImage image = render(source.formatted(definition, effect));
            pixel(image, 5, 5, 0);
            pixel(image, 6, 5, 0xffff0000);
            pixel(image, 11, 5, 0xffff0000);
            pixel(image, 12, 5, 0);
        }
        var root = SvgParser.parse("""
                <svg width="20" height="10" viewBox="2 1 10 5" clip-path="url(#c)">
                  <clipPath id="c" clipPathUnits="objectBoundingBox"><rect x=".25" width=".5" height="1"/></clipPath>
                  <rect x="1" y="0" width="15" height="10" fill="red"/>
                </svg>""");
        var image = SvgRenderer.render(root, 40, 20);
        pixel(image, 9, 10, 0);
        pixel(image, 10, 10, 0xffff0000);
        pixel(image, 29, 10, 0xffff0000);
        pixel(image, 30, 10, 0);
        var plan = SvgVectorPlan.compile(root, 40, 20);
        check(plan != null && plan.covers()[4] == 10 && plan.covers()[6] == 30,
                "外层图像盒裁剪仅跟随最终分辨率缩放一次");
    }

    private static void objectBoxClips() {
        String svg = """
                <svg viewBox="0 0 20 10">
                  <clipPath id="half" clipPathUnits="objectBoundingBox">
                    <rect width=".5" height="1"/>
                  </clipPath>
                  <rect x="2" y="2" width="12" height="6" transform="translate(2 0)"
                        fill="red" clip-path="url(#half)"/>
                </svg>""";
        BufferedImage clipped = render(svg);
        pixel(clipped, 4, 2, 0xffff0000);
        pixel(clipped, 9, 7, 0xffff0000);
        pixel(clipped, 10, 4, 0);
        var plan = SvgVectorPlan.compile(SvgParser.parse(svg), 20, 10);
        check(plan != null && plan.shapeCount() == 1
                && Arrays.equals(plan.covers(), 4, 8, new float[]{4, 2, 10, 8}, 0, 4),
                "矢量裁剪跟随局部包围盒和目标变换");
        samePixels(svg, svg.replace("width=\".5\" height=\"1\"", "width='2.5%' height='10%'"),
                "裁剪子元素先按定义处视口解析百分比，再映射到目标包围盒");
        samePixels(svg, svg.replace("objectBoundingBox", "userSpaceOnUse")
                .replace("width=\".5\" height=\"1\"", "x='2' y='2' width='6' height='6'"),
                "归一化裁剪与用户坐标裁剪等价");
        BufferedImage instance = render("""
                <svg viewBox="0 0 20 10">
                  <symbol id="icon" viewBox="0 0 6 5"><rect width="100%" height="100%" fill="red"/></symbol>
                  <clipPath id="right" clipPathUnits="objectBoundingBox" transform="translate(.5 0)">
                    <rect width=".5" height="1"/>
                  </clipPath>
                  <use href="#icon" x="4" width="12" height="10" clip-path="url(#right)"/>
                </svg>""");
        // 资源自身的 .5 平移作用于用户坐标，裁剪区为 [4.5, 10.5]。
        pixel(instance, 9, 5, 0xffff0000);
        pixel(instance, 15, 5, 0);
        BufferedImage text = render("""
                <svg viewBox="0 0 20 10">
                  <clipPath id="left" clipPathUnits="objectBoundingBox"><rect width=".5" height="1"/></clipPath>
                  <text x="10" y="9" text-anchor="middle" font-size="10" clip-path="url(#left)">HH</text>
                </svg>""");
        check(Arrays.stream(text.getRGB(0, 0, 10, 10, null, 0, 10)).anyMatch(pixel -> pixel != 0)
                && Arrays.stream(text.getRGB(10, 0, 10, 10, null, 0, 10)).allMatch(pixel -> pixel == 0),
                "居中文字只保留左半边");
        var moving = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <clipPath id="half" clipPathUnits="objectBoundingBox"><rect width=".5" height="1"/></clipPath>
                  <g clip-path="url(#half)">
                    <rect width="10" height="10" fill="red">
                      <animate attributeName="x" from="0" to="10" dur="1s"/>
                    </rect>
                  </g>
                </svg>""");
        BufferedImage frame = SvgRenderer.render(moving, 20, 10, 500, false, false);
        pixel(frame, 5, 5, 0xffff0000);
        pixel(frame, 9, 5, 0xffff0000);
        pixel(frame, 10, 5, 0);
        check(SvgScene.compile(moving, 20, 10) == null, "不能固定随子节点改变的包围盒裁剪");

        var group = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <linearGradient id="g" gradientUnits="userSpaceOnUse" x2="100%">
                    <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
                  </linearGradient>
                  <clipPath id="half" clipPathUnits="objectBoundingBox"><rect width=".5" height="1"/></clipPath>
                  <g clip-path="url(#half)">
                    <animateTransform attributeName='transform' type="translate" values="0 0;10 0" dur="1s"/>
                    <rect x="20" y="5" width="60" height="40" fill="url(#g)"/>
                  </g>
                </svg>""");
        SvgScene scene = SvgScene.compile(group, 200, 100);
        check(scene != null && scene.layers().size() == 1, "仅组整体平移时仍可用 GPU 合成");
        var layer = scene.layers().getFirst();
        var center = new Point2D.Double(layer.width() / 2.0, layer.height() / 2.0);
        check(layer.mask() != null && layer.at(500).transform().transform(center, null).distance(80, 50) < .01,
                "裁剪蒙版的中心随组变换移动");
        BufferedImage texture = layer.texture(0);
        int rgb = texture.getRGB(texture.getWidth() / 2, texture.getHeight() / 2);
        check((rgb >>> 24) == 255 && Math.abs((rgb >> 16 & 255) - (rgb & 255)) < 8,
                "图层渐变以 SVG 视口而非纹理宽度为基准");
    }

    private static void animatedGradientCoordinates() {
        String linear = """
                <svg viewBox="0 0 100 50">
                  <g display="none">
                    <linearGradient id="base" gradientUnits="userSpaceOnUse" x2="100">
                      <animate attributeName="x2" from="100%" to="20" dur="1s" fill="freeze"/>
                      <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
                    </linearGradient>
                    <linearGradient id="g" href="#base"/>
                  </g>
                  <g opacity=".5"><rect width="100" height="20" fill="url(#g)"/></g>
                  <g opacity=".5"><rect y="25" width="100" height="20" fill="url(#g)"/></g>
                </svg>""";
        var doc = SvgParser.parse(linear);
        var playback = new SvgRenderer.Playback(doc, 100, 50);
        int initial = playback.frame(0).getRGB(50, 10);
        pixel(playback.frame(1000), 50, 10, 0x800000ff);
        var middle = playback.frame(500);
        var expected = SvgRenderer.render(SvgParser.parse(linear.replace("x2=\"100\"", "x2=\"60\"")), 100, 50, 0, false, true);
        check(initial != expected.getRGB(50, 10), "渐变起点和中点应不同");
        pixel(middle, 50, 10, expected.getRGB(50, 10));
        pixel(middle, 50, 35, expected.getRGB(50, 35));
        pixel(SvgRenderer.render(doc, 100, 50, 1000, false, true), 50, 10, initial);
        check(SvgScene.compile(doc, 100, 50) == null, "隐藏的渐变坐标动画不能烘焙进静态图层");
        var local = SvgParser.parse(linear.replace("href=\"#base\"", "href=\"#base\" x2=\"100\""));
        pixel(SvgRenderer.render(local, 100, 50, 1000, false, false), 50, 10, initial);
        var viewport = SvgParser.parse(linear.replace("</svg>", """
                <svg y="25" width="100" height="20" viewBox="0 0 200 20" preserveAspectRatio="none">
                  <rect width="200" height="20" fill="url(#g)"/>
                </svg></svg>"""));
        var nested = SvgRenderer.render(viewport, 100, 50, 500, false, false);
        check((nested.getRGB(57, 10) & 0xff0000) != 0, "外层视口的渐变中点应为 60");
        pixel(nested, 57, 35, 0xff0000ff);

        var linked = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <linearGradient id="blue"><stop stop-color="blue"/></linearGradient>
                  <linearGradient id="g" href="#g"><set attributeName="href" to="#blue" begin="1s"/></linearGradient>
                  <g opacity=".5"><rect width="100" height="50" fill="url(#g) red"/></g>
                </svg>""");
        playback = new SvgRenderer.Playback(linked, 100, 50);
        // 引用到的渐变存在但暂时没有色标，首帧透明。后续帧仍要重新采样 href。
        pixel(playback.frame(0), 50, 10, 0);
        pixel(playback.frame(1000), 50, 10, 0x800000ff);

        String shifted = """
                <svg viewBox="0 0 100 50">
                  <linearGradient id="g" %s>
                    <stop stop-color="red"/><stop offset="1" stop-color="blue"/>%s
                  </linearGradient>
                  <rect width="100" height="50" fill="url(#g)"/>
                </svg>""";
        samePixels(shifted.formatted("", """
                        <set attributeName="gradientUnits" to="userSpaceOnUse"/>
                        <animateTransform attributeName="gradientTransform" type="translate" from="0 0" to="20 0" begin="-.5s" dur="1s"/>
                        <animate attributeName="x2" to="20" begin="-.5s" dur="1s"/>"""),
                shifted.formatted("gradientUnits='userSpaceOnUse' gradientTransform='translate(10 0)' x2='60'", ""),
                "切换渐变单位后，默认起点、坐标和渐变变换应按当前帧解析");

        String radial = """
                <svg viewBox="0 0 100 50">
                  <radialGradient id="r" %s>
                    <stop stop-color="red"/><stop offset="1" stop-color="blue"/>%s
                  </radialGradient>
                  <rect width="80" height="40" fill="url(#r)"/>
                </svg>""";
        samePixels(radial.formatted("", """
                        <animate attributeName="cx" to="0%" begin="-.5s" dur="1s"/>
                        <animate attributeName="r" from="50%" to="10%" begin="-.5s" dur="1s"/>"""),
                radial.formatted("cx='25%' r='.3'", ""), "包围盒渐变按归一化坐标插值，焦点跟随圆心");

        var tiled = SvgParser.parse("""
                <svg viewBox="0 0 40 20">
                  <linearGradient id="g">
                    <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
                    <animate attributeName="x2" to="25%" begin=".5s" dur="1s" fill="freeze"/>
                  </linearGradient>
                  <pattern id="p" width="20" height="20" patternUnits="userSpaceOnUse">
                    <rect width="20" height="20" fill="url(#g)"/>
                    <rect width="20" height="20" fill="url(#p)"/>
                  </pattern>
                  <g opacity=".5"><rect width="20" height="20" fill="url(#p)"/></g>
                  <g opacity=".5"><rect x="20" width="20" height="20" fill="url(#p)"/></g>
                </svg>""");
        playback = new SvgRenderer.Playback(tiled, 40, 20);
        int purple = playback.frame(0).getRGB(10, 10);
        check((purple >>> 24) == 128 && (purple >> 16 & 255) > 110 && (purple & 255) > 110,
                "延迟开始前图案应使用原始渐变");
        var end = playback.frame(1500);
        pixel(end, 10, 10, 0x800000ff);
        pixel(end, 30, 10, 0x800000ff);
    }

    private static void animatedGradientStops() {
        var invalidNumbers = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <linearGradient id="g">
                    <stop stop-color="red" offset="50%">
                      <animate attributeName="offset" from="0%" to="0" dur="1s"/>
                      <animate attributeName="stop-opacity" to="0%" dur="1s"/>
                    </stop>
                    <stop offset="1" stop-color="blue"/>
                  </linearGradient>
                  <rect width="20" height="10" fill="url(#g)" opacity="50%">
                    <animate attributeName="opacity" values="0;50%;1" dur="1s"/>
                  </rect>
                </svg>""");
        check(!invalidNumbers.animated(), "数字端点不能使用百分比，无效轨道不应触发光栅化");
        pixel(SvgRenderer.render(invalidNumbers, 20, 10, 500, false, false), 7, 5, 0x80ff0000);

        var document = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <defs>
                    <linearGradient id="base">
                      <stop offset="0" stop-color="red">
                        <animate attributeName="stop-color" from="red" to="blue" dur="1s" fill="freeze"/>
                      </stop>
                      <stop offset="1" stop-color="red">
                        <animate attributeName="stop-color" from="red" to="blue" dur="1s" fill="freeze"/>
                      </stop>
                    </linearGradient>
                    <linearGradient id="g" href="#base"/>
                  </defs>
                  <g opacity=".5"><rect width="20" height="10" fill="url(#g)"/></g>
                </svg>""");
        check(SvgScene.compile(document, 20, 10) == null, "引用动态色标的渐变不能烘焙进静态纹理");
        var playback = new SvgRenderer.Playback(document, 20, 10);
        pixel(playback.frame(0), 10, 5, 0x80ff0000);
        pixel(playback.frame(1000), 10, 5, 0x800000ff);
        pixel(playback.frame(500), 10, 5, 0x80800080);
        pixel(SvgRenderer.render(document, 20, 10, 1000, false, true), 10, 5, 0x80ff0000);

        var radial = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <radialGradient id="g">
                    <stop stop-color="red">
                      <animate attributeName="offset" from="0" to="1" dur="1s"/>
                      <animate attributeName="stop-opacity" to="0" dur="1s"/>
                    </stop>
                    <stop offset="100%" stop-color="blue"/>
                  </radialGradient>
                  <rect width="20" height="10" fill="url(#g)"/>
                </svg>""");
        var middle = SvgRenderer.render(radial, 20, 10, 500, false, false);
        pixel(middle, 10, 5, 0x80ff0000);
        pixel(middle, 14, 5, 0x80ff0000);
        pixel(middle, 0, 0, 0xff0000ff);
        check(Math.abs((middle.getRGB(0, 5) & 255) - 232) <= 2, "边界像素中心仍在径向渐变内");

        var delayed = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <g display="none">
                    <linearGradient id="g"><stop stop-color="red">
                      <set attributeName="stop-color" to="blue" begin=".2s" dur="1s"/>
                    </stop></linearGradient>
                  </g>
                  <g opacity=".5"><rect width="6" height="10" fill="url(#g)"/></g>
                  <g opacity=".5"><rect x="7" width="6" height="10" fill="url(#g)"/></g>
                  <g opacity=".5"><rect x="14" width="6" height="10" fill="lime"/></g>
                </svg>""");
        check(SvgScene.compile(delayed, 20, 10) == null, "隐藏祖先不能屏蔽外部引用的色标动画");
        playback = new SvgRenderer.Playback(delayed, 20, 10);
        pixel(playback.frame(0), 10, 5, 0x80ff0000);
        check(playback.cachedPixels() > 200, "动态色标不影响无关静态图层的缓存");
        var active = playback.frame(500);
        pixel(active, 3, 5, 0x800000ff);
        pixel(active, 10, 5, 0x800000ff);
        pixel(active, 17, 5, 0x8000ff00);
        pixel(playback.frame(1300), 10, 5, 0x80ff0000);

        var styled = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <linearGradient id="g">
                    <stop style="stop-color:red;stop-opacity:60%">
                      <animate attributeName="stop-color" to="blue" dur="1s"/>
                      <animate attributeName="stop-opacity" to=".4" dur="1s"/>
                    </stop>
                  </linearGradient>
                  <rect width="20" height="10" fill="url(#g)"/>
                </svg>""");
        pixel(SvgRenderer.render(styled, 20, 10, 500, false, false), 10, 5, 0x80800080);
    }

    private static void nestedClips() {
        var image = render("""
                <svg viewBox="0 0 20 10">
                  <clipPath id="left"><rect width="10" height="10"/></clipPath>
                  <clipPath id="top"><rect width="20" height="6"/></clipPath>
                  <clipPath id="c" clip-path="url(#top)">
                    <rect x="18" width="2" height="10"/>
                    <rect width="20" height="10" clip-path="url(#left)"/>
                  </clipPath>
                  <rect width="20" height="10" fill="red" clip-path="url(#c)"/>
                </svg>""");
        pixel(image, 5, 5, 0xffff0000);
        pixel(image, 15, 5, 0);
        pixel(image, 19, 5, 0xffff0000);
        pixel(image, 5, 8, 0);

        image = render("""
                <svg viewBox="0 0 20 10">
                  <defs>
                    <clipPath id="half" clipPathUnits="objectBoundingBox"><rect width=".5" height="1"/></clipPath>
                    <clipPath id="top"><rect width="20" height="5"/></clipPath>
                    <rect id="shape" transform="translate(2 0)" width="10" height="10" clip-path="url(#half)"/>
                    <clipPath id="c"><use href="#shape" x="4" clip-path="url(#top)"/></clipPath>
                  </defs>
                  <rect width="20" height="10" fill="red" clip-path="url(#c)"/>
                </svg>""");
        pixel(image, 5, 2, 0);
        pixel(image, 10, 2, 0xffff0000);
        pixel(image, 11, 2, 0);
        pixel(image, 8, 6, 0);

        image = render("""
                <svg viewBox="0 0 20 10">
                  <clipPath id="a"><rect width="20" height="10" clip-path="url(#b)"/></clipPath>
                  <clipPath id="b"><rect width="20" height="10" clip-path="url(#a)"/></clipPath>
                  <clipPath id="unit"><rect width="2" height="10"/></clipPath>
                  <clipPath id="c">
                    <rect width="20" height="10" clip-path="url(#a)"/>
                    <rect width="20" height="10" clip-path="url(#unit)"/>
                    <g transform="translate(8 0)" clip-path="url(#unit)"><rect width="12" height="10"/></g>
                  </clipPath>
                  <rect width="20" height="10" fill="red" clip-path="url(#c)"/>
                </svg>""");
        pixel(image, 1, 5, 0xffff0000);
        pixel(image, 9, 5, 0xffff0000);
        pixel(image, 11, 5, 0xffff0000);

        var scene = SvgScene.compile(SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <clipPath id="edges"><rect width="5" height="10"/><rect x="15" width="5" height="10"/></clipPath>
                  <clipPath id="c"><rect width="20" height="10" clip-path="url(#edges)"/></clipPath>
                  <g clip-path="url(#c)">
                    <rect width="20" height="10" fill="red">
                      <animateTransform attributeName='transform' type="translate" from="0 0" to="2 0" dur="1s"/>
                    </rect>
                  </g>
                </svg>"""), 20, 10);
        check(scene != null && scene.layers().getFirst().mask() != null, "静态嵌套裁剪保留 GPU 蒙版");
        var mask = scene.layers().getFirst().mask();
        pixel(mask, mask.getWidth() / 2, mask.getHeight() / 2, 0);
        pixel(mask, mask.getWidth() / 8, mask.getHeight() / 2, 0xffffffff);

        // 无环引用也可能逐层放大，所有分支必须共享一次裁剪的预算。
        CompletableFuture.runAsync(() -> {
            var xml = new StringBuilder("<svg viewBox='0 0 20 10'>"
                    + "<clipPath id='c0'><rect width='10' height='10'/></clipPath>");
            for (int i = 1; i <= 12; i++) {
                xml.append("<clipPath id='c").append(i).append("'>")
                        .append(("<rect width='20' height='10' clip-path='url(#c" + (i - 1) + ")'/>").repeat(4))
                        .append("</clipPath>");
            }
            var clipped = render(xml.append("<rect width='20' height='10' fill='red' clip-path='url(#c12)'/></svg>").toString());
            pixel(clipped, 5, 5, 0xffff0000);
            pixel(clipped, 15, 5, 0);
        }).orTimeout(3, TimeUnit.SECONDS).join();
    }

    private static void textClips() {
        String template = """
                <svg viewBox="0 0 100 50">
                  <defs>%s<clipPath id="c">%s</clipPath></defs>
                  <rect width="100" height="50" fill="red" clip-path="url(#c)"/>
                </svg>""";
        String label = "<text x='5' y='40' font-size='40'>Hi</text>";
        String direct = template.formatted("", label);
        BufferedImage glyphs = SvgRenderer.render(SvgParser.parse(direct), 100, 50);
        long red = Arrays.stream(glyphs.getRGB(0, 0, 100, 50, null, 0, 100)).filter(p -> p == 0xffff0000).count();
        check(red > 100 && red < 1200, "文字裁剪应保留字形而非整块边界，实测 " + red);
        pixel(glyphs, 90, 25, 0);
        samePixels(direct, template.formatted("", label.replace("<text ",
                "<text fill='none' stroke='black' stroke-width='10' opacity='0' ")), "裁剪只取文字几何轮廓");
        String square = direct.replace("0 0 100 50", "0 0 100 100").replace("height=\"50\"", "height='100'");
        String relative = square.replace("<clipPath ", "<clipPath clipPathUnits='objectBoundingBox' ")
                .replace(label, "<text x='.05' y='.4' font-size='.4'>Hi</text>");
        // 小数字号和等比变换在不同字体引擎中有亚像素舍入差异，比较实际覆盖率。
        for (int size : new int[]{50, 100, 200}) {
            BufferedImage absolute = SvgRenderer.render(SvgParser.parse(square), size, size);
            BufferedImage scaled = SvgRenderer.render(SvgParser.parse(relative), size, size);
            long coverage = 0, error = 0;
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    int alpha = absolute.getRGB(x, y) >>> 24;
                    coverage += alpha;
                    error += Math.abs(alpha - (scaled.getRGB(x, y) >>> 24));
                }
            }
            check(coverage > 0 && error * 50 < coverage, "相对包围盒的文字裁剪须保留小数字号和字符间距");
        }

        String spans = "<text id='label' y='35' font-size='20' text-anchor='middle'>"
                + "<tspan x='20' font-weight='bold'>Hi</tspan><tspan x='60' dy='-5' font-size='150%'>O</tspan>"
                + "<tspan x='85' visibility='hidden'>X</tspan></text>";
        String expanded = "<text x='25' y='38' text-anchor='middle' font-weight='bold' font-size='20'>Hi</text>"
                + "<text x='65' y='33' text-anchor='middle' font-size='30'>O</text>";
        String used = template.formatted(spans, "<use href='#label' x='3' y='2' transform='translate(2 1)'/>");
        samePixels(used, template.formatted("", expanded), "use 引用的文字保留分段定位、锚点、样式和可见性");
        BufferedImage positioned = SvgRenderer.render(SvgParser.parse(used), 100, 50);
        check(maxAlpha(positioned, 0, 0, 45, 50) == 255 && maxAlpha(positioned, 50, 0, 80, 50) == 255
                && maxAlpha(positioned, 82, 0, 100, 50) == 0, "隐藏的文字段不贡献裁剪区域");

        var moving = SvgParser.parse(template.formatted("", "<text y='40' font-size='30'><tspan>H"
                + "<animate attributeName='x' from='0' to='100%' dur='1s'/></tspan></text>"));
        var playback = new SvgRenderer.Playback(moving, 100, 50);
        check(maxAlpha(playback.frame(0), 0, 0, 40, 50) == 255, "文字裁剪首帧");
        BufferedImage mid = playback.frame(500);
        check(maxAlpha(mid, 0, 0, 40, 50) == 0 && maxAlpha(mid, 50, 0, 90, 50) == 255,
                "裁剪路径中的 tspan 动画按当前帧采样");
    }

    private static void animatedClips() {
        String svg = """
                <svg viewBox="0 0 20 10">
                  <defs>
                    <rect id="window" width="0" height="100%">
                      <animate attributeName="width" from="0%" to="5%" dur="1s"/>
                    </rect>
                    <clipPath id="c" clipPathUnits="objectBoundingBox">
                      <use href="#window"/>
                      <rect width="1" height="1" visibility="hidden"/>
                    </clipPath>
                  </defs>
                  <g opacity=".5"><rect x="4" width="12" height="10" fill="red" clip-path="url(#c)"/></g>
                </svg>""";
        var document = SvgParser.parse(svg);
        check(SvgScene.compile(document, 20, 10) == null, "动态裁剪不能烘焙进静态纹理");
        var playback = new SvgRenderer.Playback(document, 20, 10);
        pixel(playback.frame(0), 6, 5, 0);
        BufferedImage frame = playback.frame(500);
        pixel(frame, 9, 5, 0x80ff0000);
        pixel(frame, 10, 5, 0);
        var moving = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <clipPath id="c">
                    <animateTransform attributeName='transform' type="translate" from="0 0" to="10 0" dur="1s"/>
                    <rect width="5" height="10"/>
                  </clipPath>
                  <rect width="20" height="10" fill="red" clip-path="url(#c)"/>
                </svg>""");
        frame = SvgRenderer.render(moving, 20, 10, 500, false, false);
        pixel(frame, 4, 5, 0);
        pixel(frame, 5, 5, 0xffff0000);
        pixel(frame, 10, 5, 0);
    }

    private static void objectBoxMasks() {
        String svg = """
                <svg viewBox="0 0 20 10">
                  <mask id="half" maskContentUnits="objectBoundingBox">
                    <rect width=".5" height="1" fill="white"/>
                  </mask>
                  <rect x="2" y="2" width="12" height="6" transform="translate(2 0)"
                        fill="red" mask="url(#half)"/>
                </svg>""";
        BufferedImage half = render(svg);
        pixel(half, 4, 2, 0xffff0000);
        pixel(half, 9, 7, 0xffff0000);
        pixel(half, 10, 4, 0);
        samePixels(svg, svg.replace("width=\".5\" height=\"1\"", "width='2.5%' height='10%'"),
                "蒙版子元素先按定义处视口解析百分比，再映射到目标包围盒");
        samePixels(svg, svg.replace("objectBoundingBox", "userSpaceOnUse")
                .replace("width=\".5\" height=\"1\"", "x='2' y='2' width='6' height='6'"),
                "目标局部坐标和单位包围盒蒙版等价");
        var moving = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <mask id="m" maskContentUnits="objectBoundingBox">
                    <rect width=".5" height="1" fill="white"/>
                  </mask>
                  <g mask="url(#m)">
                    <rect width="10" height="10" fill="blue">
                      <animate attributeName="x" from="0" to="10" dur="1s"/>
                    </rect>
                  </g>
                </svg>""");
        var playback = new SvgRenderer.Playback(moving, 20, 10);
        pixel(playback.frame(0), 2, 5, 0xff0000ff);
        BufferedImage frame = playback.frame(500);
        pixel(frame, 2, 5, 0);
        pixel(frame, 9, 5, 0xff0000ff);
        pixel(frame, 10, 5, 0);
    }

    private static void maskRegions() {
        String svg = """
                <svg viewBox="0 0 20 10">
                  <mask id="m" maskUnits="userSpaceOnUse" x="0" y="0" width="50%" height="10">
                    <rect width="100%" height="100%" fill="white"/>
                  </mask>
                  <rect x="2" y="1" width="12" height="8" transform="translate(3 0)" fill="red" mask="url(#m)"/>
                </svg>""";
        BufferedImage half = render(svg);
        pixel(half, 12, 5, 0xffff0000);
        pixel(half, 13, 5, 0);
        String relative = svg.replace("maskUnits=\"userSpaceOnUse\"", "maskContentUnits=\"objectBoundingBox\"")
                .replace("height=\"10\"", "height=\".5\"");
        BufferedImage corner = render(relative);
        pixel(corner, 10, 4, 0xffff0000);
        pixel(corner, 11, 4, 0);
        pixel(corner, 10, 5, 0);
        pixel(render(relative.replace("height=\".5\"", "height=\"0\"")), 6, 2, 0);
        var playback = new SvgRenderer.Playback(SvgParser.parse(relative.replace("</mask>",
                "<animate attributeName='width' from='0%' to='100%' dur='1s'/></mask>")), 20, 10);
        pixel(playback.frame(0), 6, 2, 0);
        pixel(playback.frame(500), 10, 2, 0xffff0000);
        pixel(playback.frame(500), 11, 2, 0);
    }

    private static void symbolEffects() {
        String svg = """
                <svg viewBox="0 0 20 10">
                  <clipPath id="c"><rect width="5" height="10"/></clipPath>
                  <symbol id="s" viewBox="0 0 10 10" opacity=".5" clip-path="url(#c)">
                    <rect width="10" height="10" fill="red"/>
                    <rect width="3" height="10" fill="red"/>
                  </symbol>
                  <use href="#s" width="10" height="10"/>
                  <use href="#s" x="10" width="10" height="10" opacity=".5"/>
                </svg>""";
        BufferedImage image = render(svg);
        pixel(image, 1, 5, 0x80ff0000);
        pixel(image, 4, 5, 0x80ff0000);
        pixel(image, 5, 5, 0);
        pixel(image, 11, 5, 0x40ff0000);
        pixel(image, 15, 5, 0);
        var playback = new SvgRenderer.Playback(SvgParser.parse(svg.replace("</symbol>",
                "<animate attributeName='opacity' from='1' to='0' dur='1s'/></symbol>")), 20, 10);
        pixel(playback.frame(0), 1, 5, 0xffff0000);
        pixel(playback.frame(500), 1, 5, 0x80ff0000);
    }

    private static void instanceViewports() {
        String instances = """
                <svg viewBox="0 0 20 10">
                  <defs>
                    <symbol id="s" width="4" height="10" viewBox="0 0 4 10" preserveAspectRatio="none">
                      <rect width="100%" height="100%" fill="red"/>
                    </symbol>
                    <clipPath id="c" clipPathUnits="objectBoundingBox"><rect width=".5" height="1"/></clipPath>
                  </defs>
                  <use href="#s" x="1"/>
                  <use href="#s" x="8" width="50%" clip-path="url(#c)"/>
                </svg>""";
        for (String tag : new String[]{"svg", "symbol"}) {
            BufferedImage image = render(instances.replace("symbol", tag));
            pixel(image, 4, 5, 0xffff0000);
            pixel(image, 5, 5, 0);
            pixel(image, 12, 5, 0xffff0000);
            pixel(image, 13, 5, 0);
        }
        BufferedImage nested = render("""
                <svg viewBox="0 0 20 10">
                  <mask id="m" maskUnits="userSpaceOnUse" x="0" y="0" width="2" height="5">
                    <rect width="100%" height="100%" fill="white"/>
                  </mask>
                  <svg x="8" width="10" height="10" viewBox="0 0 5 5" mask="url(#m)" opacity=".5">
                    <rect width="100%" height="100%" fill="red"/>
                  </svg>
                </svg>""");
        pixel(nested, 11, 5, 0x80ff0000);
        pixel(nested, 12, 5, 0);

        // 嵌套 <svg> 与 <use> 引用的 <svg>/<symbol> 在 overflow='visible'/'auto' 或经 CSS/inherit 设为可见时不应裁掉视口外内容。
        BufferedImage visibleNested = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <svg x="10" y="10" width="20" height="20" overflow="visible">
                    <rect width="80" height="80" fill="red"/>
                  </svg>
                </svg>"""), 100, 100);
        pixel(visibleNested, 15, 15, 0xffff0000);
        pixel(visibleNested, 35, 15, 0xffff0000);

        // 缺省或显式 overflow='hidden' 仍按视口边界裁剪。
        BufferedImage clippedNested = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <svg x="10" y="10" width="20" height="20">
                    <rect width="80" height="80" fill="red"/>
                  </svg>
                </svg>"""), 100, 100);
        pixel(clippedNested, 15, 15, 0xffff0000);
        pixel(clippedNested, 35, 15, 0);

        // <use> 引用的 <svg>/<symbol> 均遵循自身的 overflow='visible'。
        String visibleInstance = """
                <svg viewBox="0 0 100 100">
                  <defs>
                    <symbol id="s" viewBox="0 0 20 20" overflow="visible">
                      <rect width="80" height="80" fill="lime"/>
                    </symbol>
                  </defs>
                  <use href="#s" x="10" y="10" width="20" height="20"/>
                </svg>""";
        for (String tag : new String[]{"svg", "symbol"}) {
            BufferedImage inst = SvgRenderer.render(SvgParser.parse(visibleInstance.replace("symbol", tag)), 100, 100);
            pixel(inst, 35, 15, 0xff00ff00);
        }

        // CSS 规则与 overflow='inherit' 生效，且父级 overflow='visible' 不会隐式继承到未声明 inherit 的嵌套 <svg>。
        BufferedImage cssInherit = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <style>.open { overflow: visible; }</style>
                  <g class="open">
                    <svg x="10" y="10" width="20" height="20" overflow="inherit">
                      <rect width="80" height="20" fill="blue"/>
                    </svg>
                    <svg x="10" y="50" width="20" height="20">
                      <rect width="80" height="20" fill="red"/>
                    </svg>
                  </g>
                </svg>"""), 100, 100);
        pixel(cssInherit, 35, 15, 0xff0000ff);
        pixel(cssInherit, 15, 55, 0xffff0000);
        pixel(cssInherit, 35, 55, 0);
    }

    private static void cyclicReferences() {
        // 循环引用只截断当前分支。后续实例仍需按自己的位置绘制。
        BufferedImage image = render("""
                <svg viewBox="0 0 20 10">
                  <symbol id="s" opacity=".5">
                    <rect width="2" height="10" fill="red"/>
                    <use href="#s" x="4"/>
                  </symbol>
                  <use href="#s" width="10" height="10"/>
                  <use href="#s" x="10" width="10" height="10"/>
                </svg>""");
        pixel(image, 1, 5, 0x80ff0000);
        pixel(image, 5, 5, 0);
        pixel(image, 11, 5, 0x80ff0000);
        pixel(image, 15, 5, 0);
        image = render("""
                <svg viewBox="0 0 20 10">
                  <mask id="a"><rect width="20" height="10" fill="white" mask="url(#b)"/></mask>
                  <mask id="b"><rect width="20" height="10" fill="white" mask="url(#a)"/></mask>
                  <rect width="20" height="10" fill="red" mask="url(#a)"/>
                  <rect width="5" height="10" color="blue" fill="url(#missing) currentColor"/>
                </svg>""");
        pixel(image, 2, 5, 0xff0000ff);
        pixel(image, 10, 5, 0xffff0000);
    }

    private static void nestedOpacityBudget() {
        String start = "<svg viewBox='0 0 100 100'>";
        String group = "<g opacity='.97'>";
        String rect = "<rect width='100' height='100' fill='red'/>";
        String end = "</g>".repeat(28);
        var chain = SvgParser.parse(start + group.repeat(28) + rect + end + "</svg>");
        int alpha = SvgRenderer.render(chain, 1000, 1000).getRGB(500, 500) >>> 24;
        check(alpha == Math.round(255 * Math.pow(.97, 28)), "连续透明度在最内层统一合成");

        // 多子节点不能折叠。超过嵌套预算后，后续兄弟层仍能申请缓冲并绘制。
        String sibling = "<g opacity='.5'><rect width='50' height='100' fill='blue'/></g>";
        var groups = SvgParser.parse(start + (group + rect).repeat(28) + end + sibling + "</svg>");
        BufferedImage image = SvgRenderer.render(groups, 1000, 1000);
        check((image.getRGB(100, 500) & 255) >= 127, "深层离屏缓冲不能耗尽后续图层的预算");
        check((image.getRGB(900, 500) >> 16 & 255) == 255, "外层有效内容继续显示");
    }

    private static void embeddedImages() {
        // 1 × 1 的不透明红色 PNG，用非方形视口检查图像对齐与裁剪。
        String red = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAAXNSR0IArs4c6Q"
                + "AAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAADsMAAA7DAcdvqGQAAAANSURBVBhXY/jPwPAfAAUAAf+mXJtdAAAAAElFTkSuQmCC";
        String svg = "<svg viewBox='0 0 20 10'><image width='20' height='10' href='" + red + "'/></svg>";
        BufferedImage image = render(svg);
        pixel(image, 4, 5, 0);
        pixel(image, 5, 5, 0xffff0000);
        pixel(image, 15, 5, 0);
        pixel(render(svg.replace("<image", "<image preserveAspectRatio='none'")), 1, 5, 0xffff0000);
        image = render(svg.replace("width='20'", "x='3' width='5' preserveAspectRatio='xMidYMid slice'"));
        pixel(image, 2, 5, 0);
        pixel(image, 3, 5, 0xffff0000);
        pixel(image, 8, 5, 0);
        image = render("<svg viewBox='0 0 20 10'><defs><image id='i' href='" + red + "'/></defs>"
                + "<use href='#i' x='1'/><use href='#i' x='3' opacity='.5'/></svg>");
        pixel(image, 1, 0, 0xffff0000);
        pixel(image, 3, 0, 0x80ff0000);
    }

    private static void maskAnimationAndColor() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs><mask id="m"><rect width="100" height="100" fill="white">
                    <animate attributeName="x" from="0" to="100" dur="1s"/>
                  </rect></mask></defs>
                  <g opacity=".5"><rect width="100" height="100" fill="red" mask="url(#m)"/></g>
                </svg>""");
        var playback = new SvgRenderer.Playback(doc, 100, 100);
        pixel(playback.frame(0), 25, 50, 0x80ff0000);
        BufferedImage moved = playback.frame(500);
        pixel(moved, 25, 50, 0);
        pixel(moved, 75, 50, 0x80ff0000);
        pixel(SvgRenderer.render(doc, 100, 100, 500, false, false), 25, 50, 0);
        pixel(playback.frame(0), 25, 50, 0x80ff0000);
        String colors = """
                <svg viewBox="0 0 20 10">
                  <mask id="m">
                    <rect width="5" height="10" fill="red"/>
                    <rect x="5" width="5" height="10" fill="lime"/>
                    <rect x="10" width="5" height="10" fill="blue"/>
                    <rect x="15" width="5" height="10" fill="red" opacity=".5"/>
                  </mask>
                  <rect width="20" height="10" fill="black" mask="url(#m)"/>
                </svg>""";
        BufferedImage image = render(colors);
        pixel(image, 2, 5, 54 << 24);
        pixel(image, 7, 5, 182 << 24);
        pixel(image, 12, 5, 18 << 24);
        pixel(image, 17, 5, 27 << 24);
        pixel(render(colors.replace("<mask ", "<mask mask-type='alpha' ")), 2, 5, 0xff000000);
    }

    private static void hslColors() {
        String rect = "<rect width='100' height='100' fill='%s'/>";
        pixel(renderSquare(rect.formatted("hsl(120,100%,50%)")), 50, 50, 0xff00ff00);
        pixel(renderSquare(rect.formatted("hsla(-120,100%,50%,.5)")), 50, 50, 0x800000ff);
        pixel(renderSquare(rect.formatted("hsl(1.5turn 100% 50% / 25%)")), 50, 50, 0x4000ffff);
        pixel(renderSquare(rect.formatted("hsl(0deg 100% 75%)")), 50, 50, 0xffff8080);
        pixel(renderSquare(rect.formatted("hsl(0rad 0% 50%)")), 50, 50, 0xff808080);
        pixel(renderSquare(rect.formatted("hsl(200grad 100 50)")), 50, 50, 0xff00ffff);
    }

    private static void modernColors() {
        String rect = "<g fill='lime'><rect width='100' height='100' fill='%s'/></g>";
        pixel(renderSquare(rect.formatted("RebeccaPurple")), 50, 50, 0xff663399);
        pixel(renderSquare(rect.formatted("hwb(60 40% 60%)")), 50, 50, 0xff666666);
        pixel(renderSquare(rect.formatted("hwb(20 15% 7%)")), 50, 50, 0xffed6926);
        pixel(renderSquare(rect.formatted("oklab(50% 20% 20%)")), 50, 50, 0xff974b26);
        pixel(renderSquare(rect.formatted("lab(50% 0 0)")), 50, 50, 0xff777777);
        pixel(renderSquare(rect.formatted("color(srgb-linear .5 0 0)")), 50, 50, 0xffbc0000);
        pixel(renderSquare(rect.formatted("color(rec2020 .35 .7 45%)")), 50, 50, 0xff00c278);
        pixel(renderSquare(rect.formatted("color-mix(in srgb-linear, red, blue)")), 50, 50, 0xffbc00bc);
        pixel(renderSquare(rect.formatted("color-mix(in oklab, red, blue)")), 50, 50, 0xff8c53a2);
        pixel(renderSquare(rect.formatted("color-mix(in hsl longer hue, red, blue)")), 50, 50, 0xff00ff00);
        pixel(renderSquare(rect.formatted("color-mix(in srgb, transparent 80%, blue)")), 50, 50, 0x330000ff);
        pixel(renderSquare(rect.formatted("color-mix(in srgb, red 0%, blue 0%)")), 50, 50, 0xff00ff00);
        pixel(renderSquare(rect.formatted("color(missing 0 0 1)")), 50, 50, 0xff00ff00);
        pixel(renderSquare(rect.formatted("hwb(200,20%,20%)")), 50, 50, 0xff00ff00);
        var animated = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <style>@keyframes tone{from{fill:color(display-p3 1 0 0)} to{fill:color(display-p3 0 0 1)}}</style>
                  <rect width="100" height="100" style="animation:tone 1s linear"/>
                </svg>""");
        pixel(SvgRenderer.render(animated, 100, 100, 500, false, false), 50, 50, 0xff9a53a5);
    }

    private static void cssColors() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 100"><style>
                  @keyframes tint { from {color:red; fill:transparent; stroke:red}
                    to {color:blue; fill:var(--end); stroke:currentColor} }
                  @keyframes other { to {fill:blue; stroke:red!important} }
                  .a {animation:tint 1s linear forwards; --end:lime}
                </style>
                <rect x="10" y="10" width="40" height="80" class="a" stroke-width="8"/>
                <g class="a"><rect x="60" width="20" height="100" style="fill:currentColor!important"/></g>
                <rect x="80" width="20" height="100" fill="red" style="animation:other 1s linear"/>
                </svg>""");
        var frame = SvgRenderer.render(doc, 100, 100, 500, false, false);
        pixel(frame, 30, 50, 0x8000ff00);
        pixel(frame, 9, 50, 0xffc00040);
        pixel(frame, 70, 50, 0xff800080);
        pixel(frame, 90, 50, 0xff800080);
        pixel(SvgRenderer.render(doc, 100, 100, 1200, false, false), 30, 50, 0xff00ff00);
        var vector = SvgVectorPlan.compile(doc, 100, 100, 500);
        check(vector != null && vector.covers()[9] == 1 && Math.abs(vector.covers()[11] - .5) < .01,
                "矢量计划应采用本帧的预乘插值结果");

        var resources = SvgParser.parse("""
                <svg viewBox="0 0 100 100"><style>
                @keyframes tint {from {stop-color:red; flood-color:lime} to {stop-color:blue; flood-color:blue}}
                stop, feFlood {animation:tint 1s linear}
                </style>
                <linearGradient id="g"><stop/><stop offset="1"/></linearGradient>
                <filter id="f"><feFlood/></filter>
                <rect width="50" height="100" fill="url(#g)"/>
                <rect x="50" width="50" height="100" filter="url(#f)"/></svg>""");
        frame = SvgRenderer.render(resources, 100, 100, 500, false, false);
        pixel(frame, 20, 50, 0xff800080);
        pixel(frame, 80, 50, 0xff008080);
        check(SvgScene.compile(resources, 100, 100) == null, "不能把动态色标和滤镜固化在静态图层");

        var outline = SvgParser.parse("""
                <svg viewBox="0 0 100 100"><style>
                  @keyframes border {from {stroke:inherit; fill:red!important} to {stroke:blue}}
                </style>
                <g stroke="red"><rect x="20" y="20" width="60" height="60" fill="lime" stroke="none"
                    stroke-width="16" style="animation:border 1s linear"/></g></svg>""");
        frame = SvgRenderer.render(outline, 100, 100, 500, false, false);
        pixel(frame, 14, 50, 0xff800080);
        pixel(frame, 50, 50, 0xff00ff00);
        check(SvgScene.compile(outline, 100, 100) == null, "没有静态描边的图层不能裁掉动画中新增的描边");
        var border = SvgVectorPlan.compile(outline, 100, 100, 500);
        check(border != null && border.shapeCount() == 2 && border.covers()[SvgVectorPlan.COVER_FLOATS] == 12,
                "动画中新增的描边应使用完整的矢量范围");
    }

    private static void paintDeclarations() {
        String base = "<g fill='lime'><rect width='100' height='100' fill='%s'/></g>";
        for (String invalid : new String[]{"hsl(0,100%,50% / .5)", "hsl(0px 100% 50%)",
                "rgb(255px,0,0)", "rgb(255 0 0 .5)", "rgb(255,0%,0)", "rgb(0 0 / 1)"}) {
            pixel(renderSquare(base.formatted(invalid)), 50, 50, 0xff00ff00);
        }
        pixel(renderSquare(base.formatted("rgb(none 0 255)")), 50, 50, 0xff0000ff);
        pixel(renderSquare(base.formatted("rgb(100% 0 0 / 50%)")), 50, 50, 0x80ff0000);
        pixel(renderSquare("<rect width='100' height='100' style='fill:blue;fill:rgb(0,0px,0)!important'/>"),
                50, 50, 0xff0000ff);
        pixel(renderSquare("<g fill='lime'><rect width='100' height='100' style='--c:rgb(1px,0,0);fill:var(--c)'/></g>"),
                50, 50, 0xff00ff00);
    }

    private static void paintOrder() {
        String rect = "<rect x='10' y='10' width='80' height='80' fill='red' stroke='blue' stroke-width='20' %s/>";
        pixel(renderSquare(rect.formatted("")), 15, 50, 0xff0000ff);
        pixel(renderSquare(rect.formatted("paint-order='stroke stroke'")), 15, 50, 0xff0000ff);
        for (String invalid : new String[]{"paint-order='stroke stroke'", "style='paint-order:bad!important'",
                "style='--order:stroke stroke;paint-order:var(--order)'"}) {
            pixel(renderSquare("<g paint-order='stroke'>" + rect.formatted(invalid) + "</g>"), 15, 50, 0xffff0000);
        }
        pixel(renderSquare(rect.formatted("style='paint-order:stroke;paint-order:bad'")), 15, 50, 0xffff0000);
        var reversed = renderSquare(rect.formatted("paint-order='stroke fill'"));
        pixel(reversed, 15, 50, 0xffff0000);
        pixel(reversed, 5, 50, 0xff0000ff);
        String group = "<style>g { paint-order: markers stroke }</style><g>" + rect.formatted("") + "</g>";
        pixel(renderSquare(group), 15, 50, 0xffff0000);
        var plan = SvgVectorPlan.compile(SvgParser.parse("<svg viewBox='0 0 100 100'>" + group + "</svg>"), 100, 100);
        check(plan != null && plan.shapeCount() == 2 && plan.covers()[10] == 1
                && plan.covers()[SvgVectorPlan.COVER_FLOATS + 8] == 1, "矢量计划也应先绘制蓝色描边，再绘制红色填充");

        var text = renderSquare("""
                <text x="20" y="75" font-size="70" fill="red" stroke="blue" stroke-width="20"
                      opacity=".5" style="paint-order:stroke">H</text>""");
        check(Arrays.stream(text.getRGB(0, 0, 100, 100, null, 0, 100)).anyMatch(p -> p == 0x80ff0000),
                "半透明文字应在合成前按指定顺序绘制描边和填充");
    }

    private static void markers() {
        String arrow = """
                <marker id="a" markerWidth="10" markerHeight="8" markerUnits="userSpaceOnUse"
                        refY="8" orient="auto-start-reverse" viewBox="0 0 20 16">
                  <g><path fill="context-stroke" d="M0 0L30 8 0 16Z"/></g>
                </marker>""";
        String path = "<g style='marker:url(#a)'><path d='M20 20H60V65' stroke='red' fill='none'/></g>";
        var frame = renderSquare(arrow + path);
        pixel(frame, 13, 20, 0xffff0000);
        pixel(frame, 8, 20, 0);
        pixel(frame, 65, 25, 0xffff0000);
        pixel(frame, 60, 72, 0xffff0000);
        pixel(frame, 60, 77, 0);
        pixel(renderSquare(arrow.replace("orient=", "overflow='visible' orient=") + path), 60, 75, 0xffff0000);

        String dot = """
                <marker id="dot" viewBox="0 0 6 6" refX="3" refY="3">
                  <rect width="6" height="6" fill="blue"/>
                </marker>""";
        String line = "<line x1='10' y1='50' x2='60' y2='50' stroke='red' stroke-width='6' marker-end='url(#dot)' %s/>";
        frame = renderSquare(dot + line.formatted("opacity='.5'"));
        pixel(frame, 59, 50, 0x800000ff);
        pixel(frame, 66, 50, 0x800000ff);
        pixel(renderSquare(dot + line.formatted("paint-order='markers'")), 59, 50, 0xffff0000);
        String multi = dot + "<path fill='none' stroke-width='4' d='M10 40A20 20 0 0 1 50 40M60 40H90' "
                + "style='marker:url(#dot);marker-end:none'/>";
        frame = renderSquare(multi);
        pixel(frame, 10, 40, 0xff0000ff);
        pixel(frame, 30, 20, 0);
        pixel(frame, 50, 40, 0xff0000ff);
        pixel(frame, 60, 40, 0xff0000ff);
        pixel(frame, 90, 40, 0);
        var plan = SvgVectorPlan.compile(SvgParser.parse("<svg viewBox='0 0 100 100'>" + multi + "</svg>"), 100, 100);
        check(plan != null && plan.shapeCount() == 3, "圆弧内部接缝不应产生标记，子路径两端仍是顶点");

        String curve = "<path d='M30 20 C30 20 50 40 50 70 L50 70' stroke='lime' marker-end='url(#a)'/>";
        pixel(renderSquare(arrow + curve), 57, 70, 0xff00ff00);
        String loop = dot.replace("<rect ", "<rect marker-start='url(#dot)' ") +
                "<polygon points='20 20 80 20 80 80' stroke-width='4' marker-mid='url(#dot)' fill='none'/>";
        pixel(renderSquare(loop), 80, 80, 0xff0000ff);
        String animated = dot.replace("fill=\"blue\"", "style='animation:tint 1s linear'");
        var doc = SvgParser.parse("<svg viewBox='0 0 100 100'><style>@keyframes tint{from{fill:red}to{fill:blue}}</style>"
                + animated + line.formatted("") + "</svg>");
        pixel(SvgRenderer.render(doc, 100, 100, 500, false, false), 60, 50, 0xff800080);

        String painted = """
                <linearGradient id="g" gradientUnits="userSpaceOnUse" x2="100">
                  <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
                </linearGradient>
                <marker id="m" markerUnits="userSpaceOnUse" refY="5" markerWidth="20" markerHeight="10" %s>
                  <g><rect width="20" height="10" fill="context-fill"/></g>
                </marker>
                <path d="M10 50H60" fill="url(#g)" marker-end="url(#m)"/>""";
        int direct = renderSquare(painted.formatted("")).getRGB(70, 50);
        int layered = renderSquare(painted.formatted("opacity='.5'")).getRGB(70, 50);
        check((direct & 255) > 175 && (layered >>> 24) == 128 && Math.abs((layered & 255) - (direct & 255)) <= 1,
                "标记进入离屏层后，context-fill 的渐变仍以引用图形为坐标系");
        var rotated = arrow.replace("auto-start-reverse", ".25turn").replace("context-stroke", "lime");
        pixel(renderSquare(rotated + "<polyline points='10,20 70,20' marker-end='url(#a)'/>"), 70, 26, 0xff00ff00);
        pixel(renderSquare(dot + "<rect x='20' y='20' width='60' height='60' fill='none' stroke-width='4' marker-mid='url(#dot)'/>"),
                20, 20, 0);
        pixel(renderSquare(dot + "<circle cx='50' cy='50' r='30' fill='none' stroke-width='4' marker-start='url(#dot)'/>"),
                80, 50, 0);
        String dotted = "<path fill='none' d='M20 30M45 30H80' stroke-width='4' %s/>";
        var distinct = renderSquare(dot + dotted.formatted("style='marker:url(#dot)'"));
        for (int x : new int[]{20, 45, 80}) pixel(distinct, x, 30, 0xff0000ff);
        check(inkLeft(renderSquare(dot + dotted.formatted("marker='url(#dot)'"))) == -1,
                "marker 简写只用于 CSS，展示属性需指定起点、中间或终点");
        pixel(renderSquare(dot.replace("refX=\"3\"", "refX=\"3%\" display=\"none\"")
                + line.formatted("")), 55, 50, 0xff0000ff);
        pixel(renderSquare(arrow + "<path d='M20 30H70H20' stroke='red' marker-mid='url(#a)'/>"),
                70, 23, 0xffff0000);
    }

    private static void gradientColorSpaces() {
        String gradient = """
                <defs %s>
                  <linearGradient id="gray" %s><stop/><stop offset="1" stop-color="white"/></linearGradient>
                  <radialGradient id="radial" href="#gray"/>
                </defs>
                <rect width="100" height="100" fill="url(#%s)"/>""";
        int normal = renderSquare(gradient.formatted("", "", "gray")).getRGB(50, 50) & 255;
        int linear = renderSquare(gradient.formatted("", "color-interpolation='linearRGB'", "gray")).getRGB(50, 50) & 255;
        int radial = renderSquare(gradient.formatted("style='color-interpolation:linearRGB'",
                "color-interpolation='sRGB'", "radial")).getRGB(75, 50) & 255;
        check(normal >= 126 && normal <= 129, "默认按 sRGB 插值");
        check(linear >= 186 && linear <= 190, "线性渐变的 linearRGB 黑白中点应约为 188，实际为 " + linear);
        check(radial >= 186 && radial <= 190, "径向渐变从定义处继承插值空间，实际为 " + radial);
    }

    private static void gradientSampling() {
        String body = "<%1$s id='g' %2$s>%3$s</%1$s><rect width='100' height='100' fill='url(#g)'/>";
        String gray = "<stop/><stop offset='.125' stop-color='white'/>";
        var diagonal = renderSquare(body.formatted("linearGradient", "x2='1' y2='1'", gray));
        var radial = renderSquare(body.formatted("radialGradient", "fr='.1' r='.5'",
                "<stop stop-opacity='0'/><stop offset='1'/>"));
        var row = renderSquare(body.formatted("linearGradient", "x2='1'", gray));
        var column = renderSquare(body.formatted("linearGradient", "x2='0' y2='1'", gray));
        for (int y = 0; y < 100; y++) {
            for (int x = 0; x < 100; x++) {
                int value = diagonal.getRGB(x, y);
                long channel = Math.min(255, Math.round(255 * (x + y + 1) / 25.0));
                check(value >>> 24 == 255 && Math.abs((value & 255) - channel) <= 1, "斜向渐变查表误差超过一个色阶");
                double distance = Math.hypot(x - 49.5, y - 49.5);
                int alpha = Math.clamp(Math.round(255 * (distance - 10) / 40), 0, 255);
                check(Math.abs((radial.getRGB(x, y) >>> 24) - alpha) <= 1, "同心渐变的起始半径和透明度");
                check(row.getRGB(x, y) == column.getRGB(y, x), "按行和按列复用的采样点一致");
            }
        }
        for (String start : List.of(".5001", ".50001")) {
            var edge = renderSquare(body.formatted("linearGradient", "x2='1' y2='1'",
                    "<stop offset='" + start + "'/><stop offset='.5001' stop-color='white'/>"));
            pixel(edge, 49, 50, 0xff000000);
            pixel(edge, 50, 50, 0xffffffff);
        }
    }

    private static void gradientBoundaries() {
        String body = """
                <%1$s id="g" %2$s><stop stop-color="red"/>%3$s<stop offset="1" stop-color="blue"/></%1$s>
                <rect width="100" height="100" fill="url(#g)"/>""";
        for (String spread : new String[]{"repeat", "reflect"}) {
            String cycle = " spreadMethod='" + spread + "'";
            pixel(renderSquare(body.formatted("linearGradient", "x2='.00002'" + cycle, "")), 80, 80, 0xff800080);
            pixel(renderSquare(body.formatted("radialGradient", "r='.00002'" + cycle, "")), 80, 80, 0xff800080);
            // 周期虽短但尚未退化，每个像素直接取模，不能依赖 AWT 按半径分配的下标表。
            var tiny = renderSquare(body.formatted("radialGradient", "r='.00004'" + cycle, ""));
            check(tiny.getRGB(80, 80) >>> 24 == 255 && tiny.getRGB(80, 80) != tiny.getRGB(10, 20),
                    "极小半径的渐变仍应按周期着色");
        }
        var ring = renderSquare(body.formatted("radialGradient", "fr='.500001'", ""));
        pixel(ring, 20, 50, 0xffff0000);
        pixel(ring, 5, 5, 0xff0000ff);
        var zero = renderSquare(body.formatted("radialGradient", "r='0' fx='.6'", ""));
        pixel(zero, 55, 70, 0);
        // 两圆接近内切时，第二个根会趋于无穷。焦点另一侧不能用这个根铺满背景。
        String tangent = body.formatted("radialGradient", "fx='.499' r='.001'", "");
        var half = renderSquare(tangent);
        pixel(half, 45, 50, 0);
        pixel(half, 60, 50, 0xff0000ff);
        var reversed = renderSquare(body.formatted("radialGradient", "fx='.1' fr='.4' r='0'", ""));
        pixel(reversed, 49, 0, 0xffff0000);
        pixel(reversed, 50, 0, 0);
        var near = renderSquare(body.formatted("radialGradient", "fx='.4' fr='.40001' r='.5'", ""));
        pixel(near, 0, 0, 0xff0000ff);
        var tangentPlan = SvgVectorPlan.compile(SvgParser.parse("<svg viewBox='0 0 100 100'>" + tangent + "</svg>"),
                100, 100);
        check(tangentPlan != null && tangentPlan.gradients()[15] == 4, "片元着色器也应采用相切圆的求值方式");
        String duplicate = body.formatted("radialGradient", "fr='.2'", "<stop stop-color='lime'/>");
        pixel(renderSquare(duplicate), 50, 50, 0xffff0000);
        var plan = SvgVectorPlan.compile(SvgParser.parse("<svg width='100' height='100'>" + duplicate + "</svg>"), 100, 100);
        check(plan != null && plan.gradients()[16] == 0 && plan.gradients()[24] == 0
                        && plan.gradients()[20] == 1 && plan.gradients()[29] == 1,
                "显卡应保留起点处的重合色标和内侧颜色");
        var repeated = renderSquare(body.formatted("linearGradient", "x2='.005' spreadMethod='repeat'", ""));
        for (int x = 0; x < 100; x++) pixel(repeated, x, 50, 0xffff0000);
        var diagonal = renderSquare(body.formatted("linearGradient",
                "x1='.15' y1='.5' x2='.44999999999999996' y2='.2' spreadMethod='repeat'", ""));
        pixel(diagonal, 25, 0, 0xffff0000);
    }

    private static void radialStartRadius() {
        String gradient = """
                <radialGradient id="base" %s>
                  <stop stop-color="red"/><stop offset="1" stop-color="blue"/>%s
                </radialGradient>
                <radialGradient id="g" href="#base"/>
                <rect width="100" height="100" fill="url(#g)"/>""";
        var image = renderSquare(gradient.formatted("fr='25%'", ""));
        pixel(image, 65, 50, 0xffff0000);
        int blue = image.getRGB(88, 50) & 255;
        // 像素中心位于 (88.5, 50.5)，对应蓝色通道约为 (38.5 - 25) / 25 × 255。
        check(Math.abs(blue - 138) <= 2, "径向色标应按像素中心映射到两圆之间");
        var offset = renderSquare(gradient.formatted("fx='40%' fr='20%'", ""));
        pixel(offset, 22, 50, 0xffff0000);
        check(Math.abs((offset.getRGB(80, 50) & 255) - 131) <= 2, "偏心起始圆的右侧中点应位于两圆边界之间");
        pixel(renderSquare(gradient.formatted("fr='75%'", "")), 65, 50, 0xff0000ff);
        var coincident = renderSquare(gradient.formatted("fr='50%'", ""));
        pixel(coincident, 65, 50, 0xffff0000);
        pixel(coincident, 90, 90, 0xff0000ff);
        pixel(renderSquare(gradient.formatted("fr='49.99999%'", "<stop offset='1'/>")), 65, 50, 0xffff0000);
        // 渐变重复的是两圆之间的区间，起始圆内同样要按周期取色。
        var repeat = renderSquare(gradient.formatted("r='30%' fr='10%' spreadMethod='repeat'", ""));
        var reflect = renderSquare(gradient.formatted("r='30%' fr='10%' spreadMethod='reflect'", ""));
        check(Math.abs((repeat.getRGB(85, 50) & 255) - 71) <= 2, "第二轮 35.5 像素处应混入蓝色");
        check(Math.abs((repeat.getRGB(89, 50) & 255) - 121) <= 2, "重复周期应为外半径减去起始半径");
        check(Math.abs((repeat.getRGB(55, 50) & 255) - 198) <= 2, "起始圆内按反向延伸的周期取色");
        check(Math.abs((reflect.getRGB(89, 50) & 255) - 134) <= 2, "反射渐变应每隔两圆半径之差反向");
        var collapsed = renderSquare(gradient.formatted("r='30%' fr='30%' spreadMethod='repeat'", ""));
        check(Math.abs((collapsed.getRGB(55, 50) & 255) - 128) <= 2, "周期为零时使用色带均值");
        var inward = renderSquare(gradient.formatted("r='0' fr='25%'", ""));
        check(Math.abs((inward.getRGB(65, 50) & 255) - 97) <= 2, "外半径为零的渐变应向内收缩");
        pixel(renderSquare(gradient.formatted("r='30%' fx='95%' fr='20%'", "")), 55, 50, 0xff0000ff);
        pixel(renderSquare(gradient.formatted("r='30%' fx='95%' fr='20%' cy='0' fy='0'", "")), 1, 50, 0);
        var animated = renderSquare(gradient.formatted("", """
                <animate attributeName="fr" from="0" to="50%" begin="-.5s" dur="1s"/>"""));
        pixel(animated, 65, 50, 0xffff0000);
        pixel(animated, 88, 50, image.getRGB(88, 50));
    }

    private static void gpuGradients() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 100"><style>
                  @keyframes tint {from {stop-color:red} to {stop-color:blue}}
                </style>
                <linearGradient id="base"><stop style="animation:tint 1s linear"/><stop offset="1" stop-color="white"/></linearGradient>
                <radialGradient id="g" href="#base" fx=".75" fy=".5" cx=".25" cy=".5" r=".3" spreadMethod="reflect">
                  <animate attributeName="fr" from=".1" to=".3" dur="1s"/>
                </radialGradient>
                <rect x="10" y="20" width="80" height="60" fill="url(#g)" fill-opacity=".5"/>
                <rect width="30" height="100" fill="url(#base)"/></svg>""");
        var plan = SvgVectorPlan.compile(doc, 100, 100, 500);
        check(plan != null && plan.shapeCount() == 2, "双圆渐变与线性渐变应走同一条矢量管线");
        float[] data = plan.gradients(), covers = plan.covers();
        check(covers[14] == 1 && covers[SvgVectorPlan.COVER_FLOATS + 14] == 9 && covers[11] == .5f,
                "渐变地址以纹素为单位，元素透明度独立传入");
        check(Math.abs(data[0] * 150 + data[2]) < 1e-5 && Math.abs(data[5] * 50 + data[6]) < 1e-6,
                "像素坐标经逆变换后以本帧双圆的焦点为原点");
        check(Math.abs(data[8] - 5) < 1e-5 && data[9] == 1 && Math.abs(data[10] + 2) < 1e-5
                        && data[12] == 2 && data[13] == 2 && data[15] == 6 && data[47] == 0,
                "保留本帧圆锥参数、色标数量、反射模式和渐变类型");
        check(data[20] == 128 / 255f && data[21] == 0 && data[22] == 128 / 255f && data[23] == 1,
                "引用渐变的色标也要按当前 CSS 时间采样");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 140; i++) many.append("<stop offset='").append(i / 139.0).append("'/>");
        String head = "<svg viewBox='0 0 100 100'><radialGradient id='g' fr='.25' r='.2' spreadMethod='repeat'>"
                + many + "</radialGradient>";
        String rect = "<rect width='5' height='5' fill='url(#g)'/>";
        var rows = SvgVectorPlan.compile(SvgParser.parse(head + rect + "</svg>"), 100, 100);
        check(rows != null && rows.gradients().length == 8 * SvgVectorPlan.GRADIENT_WIDTH
                        && rows.gradients()[16 + 139 * 8] == 1, "色标跨纹理行后仍应保持连续");
        check(SvgVectorPlan.compile(SvgParser.parse(head + rect.repeat(240) + "</svg>"), 100, 100) == null,
                "超过渐变表预算时不应提交被截断的矢量计划");
        var solid = SvgVectorPlan.compile(SvgParser.parse("<svg width='5' height='5'><rect width='5' height='5'/></svg>"), 5, 5);
        check(solid != null && solid.gradients().length == 0 && solid.covers()[14] == 0, "纯色计划无需渐变纹理");
    }

    private static void gradientTransforms() {
        // 默认 objectBoundingBox 下的 linearGradient + gradientTransform 必须在归一化 [0,1] 空间求值。
        var linearTransformed = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <linearGradient id="g" gradientTransform="translate(.5 0)">
                      <stop offset="0" stop-color="red"/>
                      <stop offset="1" stop-color="blue"/>
                    </linearGradient>
                  </defs>
                  <rect width="100" height="100" fill="url(#g)"/>
                </svg>""");
        var linearEquivalent = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <linearGradient id="g" x1="50%" x2="150%">
                      <stop offset="0" stop-color="red"/>
                      <stop offset="1" stop-color="blue"/>
                    </linearGradient>
                  </defs>
                  <rect width="100" height="100" fill="url(#g)"/>
                </svg>""");
        BufferedImage linImg = SvgRenderer.render(linearTransformed, 100, 100);
        BufferedImage linRef = SvgRenderer.render(linearEquivalent, 100, 100);
        pixel(linImg, 25, 50, 0xffff0000);
        for (int x : new int[]{10, 25, 50, 75, 95}) {
            pixel(linImg, x, 50, linRef.getRGB(x, 50));
        }

        // objectBoundingBox 下旋转 90 度后，水平红→蓝渐变变为自上而下的红→蓝渐变。
        var rotated = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <linearGradient id="g" gradientTransform="rotate(90 .5 .5)">
                      <stop offset="0" stop-color="red"/>
                      <stop offset="1" stop-color="blue"/>
                    </linearGradient>
                  </defs>
                  <rect width="100" height="100" fill="url(#g)"/>
                </svg>""");
        BufferedImage rotImg = SvgRenderer.render(rotated, 100, 100);
        int topPx = rotImg.getRGB(50, 5), botPx = rotImg.getRGB(50, 95);
        check(((topPx >> 16) & 0xff) > 220 && (topPx & 0xff) < 35, "旋转后的线性渐变顶部偏红");
        check((botPx & 0xff) > 220 && ((botPx >> 16) & 0xff) < 35, "旋转后的线性渐变底部偏蓝");

        // objectBoundingBox 下的 radialGradient + gradientTransform 同样在归一化空间复合包围盒映射。
        var radialTransformed = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <radialGradient id="rg" cx=".5" cy=".5" r=".5" gradientTransform="translate(.5 0)">
                      <stop offset="0" stop-color="red"/>
                      <stop offset="1" stop-color="blue"/>
                    </radialGradient>
                  </defs>
                  <rect width="100" height="100" fill="url(#rg)"/>
                </svg>""");
        var radialEquivalent = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <radialGradient id="rg" cx="100%" cy="50%" r="50%">
                      <stop offset="0" stop-color="red"/>
                      <stop offset="1" stop-color="blue"/>
                    </radialGradient>
                  </defs>
                  <rect width="100" height="100" fill="url(#rg)"/>
                </svg>""");
        BufferedImage radImg = SvgRenderer.render(radialTransformed, 100, 100);
        BufferedImage radRef = SvgRenderer.render(radialEquivalent, 100, 100);
        pixel(radImg, 25, 50, 0xff0000ff);
        for (int x : new int[]{25, 60, 80, 95}) {
            pixel(radImg, x, 50, radRef.getRGB(x, 50));
        }

        // userSpaceOnUse 下 gradientTransform 直接在用户坐标系生效。
        var userSpace = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <linearGradient id="ug" gradientUnits="userSpaceOnUse" x1="0" y1="0" x2="100" y2="0"
                                    gradientTransform="translate(50 0)">
                      <stop offset="0" stop-color="red"/>
                      <stop offset="1" stop-color="blue"/>
                    </linearGradient>
                  </defs>
                  <rect width="100" height="100" fill="url(#ug)"/>
                </svg>""");
        pixel(SvgRenderer.render(userSpace, 100, 100), 25, 50, 0xffff0000);

        // 退化情形（零高水平线描边、奇异 scale(0) 变换）不应抛出 AWT 异常。
        var degenerate = SvgParser.parse("""
                <svg viewBox="0 0 100 40">
                  <defs>
                    <linearGradient id="lineG">
                      <stop offset="0" stop-color="red"/><stop offset="1" stop-color="blue"/>
                    </linearGradient>
                    <linearGradient id="singular" gradientTransform="scale(0)">
                      <stop offset="0" stop-color="lime"/><stop offset="1" stop-color="blue"/>
                    </linearGradient>
                  </defs>
                  <line x1="0" y1="10" x2="100" y2="10" stroke="url(#lineG)" stroke-width="6"/>
                  <rect y="20" width="100" height="20" fill="url(#singular)"/>
                </svg>""");
        BufferedImage degImg = SvgRenderer.render(degenerate, 100, 40);
        pixel(degImg, 5, 10, 0);
        pixel(degImg, 95, 10, 0);
        pixel(degImg, 50, 30, 0);
        String stops = "<stop stop-color='red'/><stop offset='1' stop-color='blue'/>";
        String linear = "<linearGradient id='g' %s>" + stops + "</linearGradient>";
        String box = "<rect width='100' height='100' fill='url(#g) lime'/>";
        pixel(renderSquare(linear.formatted("gradientTransform='scale(0)'") + box), 50, 30, 0xff00ff00);
        pixel(renderSquare("<linearGradient id='g'/>" + box), 50, 30, 0);
        pixel(renderSquare(linear.formatted("x2='0' spreadMethod='repeat'") + box), 50, 30, 0xff800080);
        pixel(renderSquare(linear.formatted("gradientUnits='userSpaceOnUse' font-size='10' x2='5em'") + box),
                60, 50, 0xff0000ff);
        String line = "<path d='M0 50H100' stroke='url(#g) lime' stroke-width='10'/>";
        pixel(renderSquare(linear.formatted("") + line), 50, 50, 0xff00ff00);
        var userLine = renderSquare(linear.formatted("gradientUnits='userSpaceOnUse'") + line);
        check((userLine.getRGB(5, 50) >> 16 & 255) > 200 && (userLine.getRGB(95, 50) & 255) > 200,
                "零高度描边只支持用户坐标系下的渐变");
        String svg = "<svg viewBox='0 0 100 50'>%s" + box + "</svg>";
        samePixels(svg.formatted(linear.formatted("gradientTransform='translate(.3)' style='transform:rotate(90deg)'")),
                svg.formatted(linear.formatted("gradientTransform='rotate(90)'")), "渐变 CSS 变换应覆盖展示属性");
        samePixels(svg.formatted(linear.formatted("").replace("offset='1'", "offset='1' style='offset: .25'")),
                svg.formatted(linear.formatted("")), "色标位置不受 CSS 运动路径简写影响");
    }

    private static void rootCompositingEffects() {
        // 根 <svg> 的 opacity 应按整图组透明度合成，与外包 <g opacity='.5'> 完全一致。
        var rootOpacity = SvgParser.parse("""
                <svg viewBox="0 0 100 100" opacity=".5">
                  <rect width="100" height="100" fill="red"/>
                  <rect width="50" height="100" fill="blue"/>
                </svg>""");
        var groupOpacity = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <g opacity=".5">
                    <rect width="100" height="100" fill="red"/>
                    <rect width="50" height="100" fill="blue"/>
                  </g>
                </svg>""");
        BufferedImage rootOpImg = SvgRenderer.render(rootOpacity, 100, 100);
        BufferedImage groupOpImg = SvgRenderer.render(groupOpacity, 100, 100);
        pixel(rootOpImg, 25, 50, 0x800000ff);
        pixel(rootOpImg, 75, 50, 0x80ff0000);
        check(Arrays.equals(rootOpImg.getRGB(0, 0, 100, 100, null, 0, 100),
                groupOpImg.getRGB(0, 0, 100, 100, null, 0, 100)), "根 opacity 与组 opacity 逐像素一致");

        // 根 <svg> 支持 userSpaceOnUse 与 objectBoundingBox 两种 clip-path。
        var rootUserClip = SvgParser.parse("""
                <svg viewBox="0 0 100 100" clip-path="url(#c)">
                  <defs><clipPath id="c"><rect x="20" y="20" width="60" height="60"/></clipPath></defs>
                  <rect width="100" height="100" fill="red"/>
                </svg>""");
        BufferedImage userClipImg = SvgRenderer.render(rootUserClip, 100, 100);
        pixel(userClipImg, 50, 50, 0xffff0000);
        pixel(userClipImg, 10, 10, 0);

        var rootObbClip = SvgParser.parse("""
                <svg viewBox="0 0 100 100" clip-path="url(#c)">
                  <defs><clipPath id="c" clipPathUnits="objectBoundingBox"><rect x=".25" y=".25" width=".5" height=".5"/></clipPath></defs>
                  <rect width="100" height="100" fill="red"/>
                </svg>""");
        BufferedImage obbClipImg = SvgRenderer.render(rootObbClip, 100, 100);
        pixel(obbClipImg, 50, 50, 0xffff0000);
        pixel(obbClipImg, 10, 10, 0);

        // 根 <svg> 的 mask 与 filter 均应作用于整幅合成结果。
        var rootMask = SvgParser.parse("""
                <svg viewBox="0 0 100 100" mask="url(#m)">
                  <defs><mask id="m"><rect x="0" y="0" width="50" height="100" fill="white"/></mask></defs>
                  <rect width="100" height="100" fill="red"/>
                </svg>""");
        BufferedImage maskImg = SvgRenderer.render(rootMask, 100, 100);
        pixel(maskImg, 25, 50, 0xffff0000);
        pixel(maskImg, 75, 50, 0);

        var rootFilter = SvgParser.parse("""
                <svg viewBox="0 0 100 100" filter="url(#swap)">
                  <defs>
                    <filter id="swap">
                      <feColorMatrix type="matrix" values="0 0 1 0 0  0 1 0 0 0  1 0 0 0 0  0 0 0 1 0"/>
                    </filter>
                  </defs>
                  <rect width="100" height="100" fill="red"/>
                </svg>""");
        pixel(SvgRenderer.render(rootFilter, 100, 100), 50, 50, 0xff0000ff);

        // 含根合成效果的动画文档应回退软件合成，防止 GPU 场景丢失根效果。
        var animRootOpacity = SvgParser.parse("""
                <svg viewBox="0 0 40 40" opacity=".5">
                  <rect width="10" height="10" fill="red">
                    <animateTransform attributeName='transform' type="translate" from="0 0" to="20 0" dur="1s"/>
                  </rect>
                </svg>""");
        check(SvgScene.compile(animRootOpacity, 40, 40) == null, "根 opacity 动画回退软件合成");
    }

    private static void percentageFontSizes() {
        String label = """
                <svg viewBox="0 0 100 50">
                  <g font-size="20"><text x="5" y="35" font-size="50%">Hello</text></g>
                </svg>""";
        samePixels(label, label.replace("50%", "10"), "百分比字号以父元素的计算字号为基准");

        String nested = """
                <svg viewBox="0 0 100 50" font-size="20px">
                  <style>.label {font-size:var(--scale)}</style>
                  <clipPath id="left" clipPathUnits="objectBoundingBox"><rect width=".7" height="1"/></clipPath>
                  <g style="--scale:75%" class="label">
                    <text x="50" y="32" text-anchor="middle" clip-path="url(#left)">A<tspan>B</tspan><tspan
                        style="font-size:calc(100% + 5px)">CD</tspan></text>
                  </g>
                </svg>""";
        samePixels(nested, nested.replace("75%", "15").replace("calc(100% + 5px)", "20"),
                "文字测量和绘制继承计算后的字号，嵌套百分比只换算一次");

        String expected = label.replace("50%", "15");
        samePixels(label.replace("Hello", "Hello<animate attributeName='font-size' to='100%' begin='-.5s' dur='1s'/>"),
                expected, "字号动画按父级字号插值");
        samePixels(label.replace("Hello", "Hello<set attributeName='font-size' to='75%' dur='1s'/>"),
                expected, "离散动画返回的百分比字号也要换算");
    }

    private static void mixedTextRuns() {
        String text = "<svg viewBox='0 0 100 50'><text x='5' y='30' font-size='14' dx='2'>%s</text></svg>";
        samePixels(text.formatted("A<tspan>B</tspan>C"), text.formatted("ABC"),
                "直接文本保留在 tspan 两侧，dx 只应用一次");
        samePixels(text.formatted("A <tspan fill='red'>B<tspan>C</tspan>D</tspan> E"),
                text.formatted("A <tspan fill='red'>BCD</tspan> E"), "嵌套 tspan 按顺序继承样式");
        samePixels(text.formatted("A <tspan>B</tspan> <tspan>C</tspan> D"),
                text.formatted("A B C D"), "相邻文字片段间保留空格");
        samePixels(text.formatted("<tspan x='11'>A<tspan>B</tspan><![CDATA[C]]></tspan>D"),
                text.formatted("<tspan x='11'>ABCD</tspan>"), "嵌套片段之后继续排版，不重复定位");
    }

    private static void visibleTextSpans() {
        String label = "<svg viewBox='0 0 100 50'><text x='5' y='38' font-size='30'%s>%s</text></svg>";
        String visible = "<tspan visibility='visible'>Hi</tspan>";
        String hidden = " visibility='hidden'";
        samePixels(label.formatted(hidden, visible), label.formatted("", "Hi"),
                "隐藏 text 中显式可见的 tspan 仍应绘制");
        samePixels(label.formatted(hidden, "A<tspan>" + visible + "</tspan>B"),
                label.formatted("", "<tspan visibility='hidden'>A</tspan>Hi"),
                "隐藏的文字保留字宽但不绘制，嵌套子段可覆盖可见性");
        BufferedImage none = SvgRenderer.render(SvgParser.parse(label.formatted(" display='none'", visible)), 100, 50);
        check(maxAlpha(none, 0, 0, 100, 50) == 0, "display:none 仍应隐藏整段文字");

        String animated = label.formatted(hidden, "<tspan visibility='visible'>Hi"
                + "<animate attributeName='x' from='5' to='55' dur='1s'/></tspan>")
                .replace("</svg>", "<rect width='2' height='2'/></svg>");
        var doc = SvgParser.parse(animated);
        check(SvgScene.compile(doc, 100, 50) == null, "不能在分层编译时丢弃隐藏文字的可见动画子段");
        BufferedImage frame = SvgRenderer.render(doc, 100, 50, 500, false, false);
        check(maxAlpha(frame, 30, 10, 75, 45) > 0, "可见子段保留动画定位");
    }

    private static void textPaintBounds() {
        String template = """
                <svg viewBox="0 0 100 50">
                  <linearGradient id="g"><stop stop-color="red"/><stop offset="1" stop-color="blue"/></linearGradient>
                  <text x="50" y="38" text-anchor="middle" font-size="40" %s>%s</text>
                </svg>""";
        for (String paint : new String[]{"fill='url(#g)'", "fill='none' stroke='url(#g)' stroke-width='2'"}) {
            samePixels(template.formatted(paint, "HH"), template.formatted(paint, "H<tspan>H</tspan>"),
                    "无样式的 tspan 不应重启文字渐变 " + paint);
        }
        String spaced = template.formatted("fill='url(#g)'", "<tspan x='20'>H</tspan><tspan x='80'>H</tspan>");
        BufferedImage frame = SvgRenderer.render(SvgParser.parse(spaced), 100, 50);
        int left = 0, right = 0;
        for (int y = 0; y < 50; y++) {
            for (int x = 0; x < 100; x++) {
                int pixel = frame.getRGB(x, y);
                if ((pixel >>> 24) < 200) continue;
                int red = (pixel >>> 16) & 255, blue = pixel & 255;
                if (x < 50) left++;
                else right++;
                check(x < 50 ? red > blue : blue > red, "独立定位和居中的文字段共享完整包围盒");
            }
        }
        check(left > 0 && right > 0, "两个文字段均应可见");
    }

    private static void positionedTextAnchors() {
        String text = "<svg viewBox='0 0 100 50' font-size='16'>%s</svg>";
        samePixels(text.formatted("<text><tspan x='90' y='30' text-anchor='end'>Hello</tspan></text>"),
                text.formatted("<text x='90' y='30' text-anchor='end'>Hello</text>"),
                "独立定位的 tspan 与同位置的 text 使用相同的末端锚点");

        String mixed = "<text x='20' y='18' text-anchor='middle'>AB"
                + "<tspan x='75%' dx='2'>C<tspan dx='4' font-size='12'>D</tspan></tspan>E"
                + "<tspan x='90' y='42' style='text-anchor:end'>FG</tspan></text>";
        String separate = "<text x='20' y='18' text-anchor='middle'>AB</text>"
                + "<text x='77' y='18' text-anchor='middle'>C<tspan dx='4' font-size='12'>D</tspan>E</text>"
                + "<text x='90' y='42' text-anchor='end'>FG</text>";
        samePixels(text.formatted(mixed), text.formatted(separate),
                "绝对定位独立分段，继承锚点、相对偏移、内嵌文字和尾文本参与同一段排版");

        samePixels(text.formatted("<text x='30' y='16' text-anchor='end'>A<tspan y='40'>A</tspan></text>"),
                text.formatted("<text x='30' y='16' text-anchor='end'>A</text><text x='30' y='40'>A</text>"),
                "仅指定 y 也开启新段，上一段的对齐偏移不改变下一段的原始光标");

        var moving = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <clipPath id="left" clipPathUnits="objectBoundingBox"><rect width=".5" height="1"/></clipPath>
                  <text y="35" font-size="24" clip-path="url(#left)"><tspan text-anchor="middle">HH<animate
                    attributeName="x" from="40%" to="80%" dur="1s"/></tspan></text>
                </svg>""");
        var frame = SvgRenderer.render(moving, 100, 50, 500, false, false);
        check(maxAlpha(frame, 0, 0, 60, 50) > 0 && maxAlpha(frame, 60, 0, 100, 50) == 0,
                "动画定位的 tspan 在测量和绘制时都以当前锚点居中，裁剪后仅保留左半边");
    }

    private static void textPositionsAndPaths() {
        String svg = "<svg viewBox='0 0 100 50' font-size='15'>%s</svg>";
        String list = "<text x='10 80' y='35'>AB</text>";
        String split = "<text x='10' y='35'>A</text><text x='80' y='35'>B</text>";
        samePixels(svg.formatted(list), svg.formatted(split), "坐标列表中的每个绝对位置单独开始文字段");
        samePixels(svg.formatted("<text x='10%, 3em, 80' y='30% 70% 40%' dx='0,5,-1' dy='1 2 3'>"
                        + "  A<tspan dx='2' fill='blue'>B</tspan><a href='#x'>C</a>  </text>"),
                svg.formatted("<text x='10' y='16'>A</text><text x='47' y='37' fill='blue'>B</text>"
                        + "<text x='79' y='23'>C</text>"), "子元素覆盖自己的相对偏移，尾文本继续消耗父列表");
        samePixels(svg.formatted("<text x='10 35 60 80' y='35' rotate='0 90'>A   <tspan>B</tspan>C</text>"),
                svg.formatted("<text x='10' y='35'>A</text><text x='60' y='35' rotate='90'>B</text>"
                        + "<text x='80' y='35' rotate='90'>C</text>"), "空白折叠后计数，末尾旋转角持续生效");
        String clip = "<clipPath id='c'>%s</clipPath><rect width='100' height='50' clip-path='url(#c)'/>";
        samePixels(svg.formatted(clip.formatted(list)), svg.formatted(clip.formatted(split)),
                "文字裁剪共用逐字符坐标");

        var moving = SvgParser.parse(svg.formatted("<text y='35'>AB<animate attributeName='x' "
                + "from='0 70%' to='20% 90' dur='1s'/></text>"));
        var frame = SvgRenderer.render(moving, 100, 50, 500, false, false);
        var expected = SvgRenderer.render(SvgParser.parse(svg.formatted(list)), 100, 50);
        check(Arrays.equals(expected.getRGB(0, 0, 100, 50, null, 0, 100),
                frame.getRGB(0, 0, 100, 50, null, 0, 100)), "坐标列表按各自的单位逐项插值");
        for (String adjust : new String[]{"spacing", "spacingAndGlyphs"}) {
            var sized = renderSquare("<text x='5' y='50' font-size='15' textLength='85' lengthAdjust='"
                    + adjust + "'>HHH</text>");
            check(inkLeft(sized) < 12 && inkRight(sized) >= 82 && inkRight(sized) <= 91, "文字长度调整 " + adjust);
        }
        String path = "<defs><path id='p' transform='translate(10 35)' d='M0 0 H80' pathLength='100'/></defs>"
                + "<text><textPath href='#p' startOffset='%s'>AB</textPath></text>";
        for (String offset : new String[]{"50%", "50"}) {
            samePixels(svg.formatted(path.formatted(offset)), svg.formatted("<text x='50' y='35'>AB</text>"),
                    "路径长度换算、变换和百分比偏移 " + offset);
        }
        var missing = renderSquare("<text x='10' y='30'><textPath href='#absent'>AB</textPath></text>");
        check(inkLeft(missing) == -1, "无效的路径引用不应在普通基线上显示文字");
        var partial = renderSquare(path.formatted("94%"));
        check(inkLeft(partial) == -1, "中点超过路径长度的字形不显示");
        var vertical = renderSquare("<defs><path id='p' d='M50 10V90'/></defs>"
                + "<text font-size='16'><textPath href='#p'>HH</textPath></text>");
        check(inkLeft(vertical) >= 49 && inkRight(vertical) > 55, "竖直路径上的文字按切线旋转");
    }

    private static void textRendering() {
        String label = "<svg viewBox='0 0 50 25' font-family='monospace' font-size='10' %s>"
                + "<text x='%s' y='%s' %s>H</text></svg>";
        samePixels(label.formatted("", "4.14", "16.14", ""), label.formatted("", "4.125", "16", ""),
                "横排字形在设备坐标中对齐四分之一像素和整像素基线");
        samePixels(label.formatted("text-rendering='optimizeSpeed'", "4.14", "16.14", ""),
                label.formatted("", "4.14", "16.14", ""), "短标签在速度提示下仍保留相同的子像素位置");
        samePixels(label.formatted("text-rendering='geometricPrecision'", "4.14", "16.14", ""),
                label.formatted("", "4.14", "16.14", "style='text-rendering:geometricPrecision'"),
                "几何精度提示在父元素上设置时应继承到文字");
        var manual = SvgParser.parse(label.formatted("", "4.14", "16.14", "text-rendering='geometricPrecision'"));
        var automatic = SvgParser.parse(label.formatted("", "4.14", "16.14", ""));
        check(!Arrays.equals(SvgRenderer.render(manual, 100, 50).getRGB(0, 0, 100, 50, null, 0, 100),
                SvgRenderer.render(automatic, 100, 50).getRGB(0, 0, 100, 50, null, 0, 100)),
                "几何精度模式保留非整数基线");

        String row = "<text y='12'>" + "H".repeat(64) + "</text>";
        var doc = SvgParser.parse("<svg viewBox='0 0 100 50' font-family='monospace' font-size='12'>"
                + "<g opacity='.5'>" + row.repeat(2) + "</g><text x='5.25' y='40'>AVATAR"
                + "<animate attributeName='x' from='5.25' to='25.25' dur='1s'/></text></svg>");
        var playback = new SvgRenderer.Playback(doc, 100, 50);
        playback.frame(0);
        check(playback.cachedPixels() > 5000, "静态文字组应能缓存");
        for (int t : new int[]{250, 500, 0}) {
            var expected = SvgRenderer.render(doc, 100, 50, t, false, false);
            check(Arrays.equals(expected.getRGB(0, 0, 100, 50, null, 0, 100),
                    playback.frame(t).getRGB(0, 0, 100, 50, null, 0, 100)), "缓存复用后恢复同一份字形轮廓预算");
        }
    }

    private static void textKerningAndEmoji() {
        String text = "<svg viewBox='0 0 100 50'><text x='4' y='32' font-size='20' %s>AVATAR</text></svg>";
        samePixels(text.formatted("font-kerning='none'"), text.formatted(""),
                "font-kerning 只接受 CSS 声明，同名 XML 属性不关闭字偶距");
        for (String css : List.of("", "style='font-kerning:none'")) {
            samePixels(text.formatted(css + " letter-spacing='2'"), text.formatted(css + " dx='0 2 2 2 2 2'"),
                    "字母间距应叠加在排版后的字形位置上 " + css);
        }

        String glyph = "<svg viewBox='0 0 100 50'><text x='5' y='37' font-size='34' %s>😄</text></svg>";
        var input = SvgParser.parse(glyph.formatted(""));
        BufferedImage plain = SvgRenderer.render(input, 100, 50);
        SvgRenderer.render(input, 240, 120);
        var again = SvgRenderer.render(input, 100, 50);
        int[] pixels = plain.getRGB(0, 0, 100, 50, null, 0, 100);
        check(Arrays.equals(pixels, again.getRGB(0, 0, 100, 50, null, 0, 100)), "缩放后的表情不污染原始尺寸的字形缓存");
        // 无彩色系统字体的环境仍应能用普通字形排版。
        if (Arrays.stream(pixels).anyMatch(p -> (p >>> 24) > 128 && (p >> 16 & 255) != (p & 255))) {
            samePixels(glyph.formatted("fill='none' stroke='black'"), glyph.formatted(""),
                    "彩色表情的描边绘制保留字库颜色");
            samePixels(glyph.formatted("fill='rgba(255,0,0,0.5)'"), glyph.formatted("fill-opacity='0.5019608'"),
                    "彩色表情使用指定颜色的透明度");
        }
    }

    private static void animatedTextRuns() {
        var fade = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <text x="5" y="35" font-size="30"><tspan>Hi<animate attributeName="opacity"
                    from="1" to="0" dur="1s" fill="freeze"/></tspan></text>
                </svg>""");
        var playback = new SvgRenderer.Playback(fade, 100, 50);
        check(maxAlpha(playback.frame(0), 0, 0, 100, 50) == 255, "tspan 动画首帧可见");
        int half = maxAlpha(playback.frame(500), 0, 0, 100, 50);
        check(half >= 126 && half <= 129, "tspan 动画中途半透明");
        check(maxAlpha(playback.frame(1000), 0, 0, 100, 50) == 0, "tspan 动画结束后保持透明");
        check(maxAlpha(SvgRenderer.render(fade, 100, 50, 1000, false, true), 0, 0, 100, 50) == 255,
                "跳过动画时仍使用 tspan 静态样式");

        // 图形包围盒和绘制必须使用同一时刻的位置，否则裁剪会遮住移动后的文字。
        var moving = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <clipPath id="box" clipPathUnits="objectBoundingBox"><rect width="1" height="1"/></clipPath>
                  <text y="35" font-size="24" clip-path="url(#box)"><tspan opacity=".5"><tspan>Hi<animate
                    attributeName="x" from="0" to="80%" dur="1s"/></tspan></tspan></text>
                </svg>""");
        BufferedImage middle = SvgRenderer.render(moving, 100, 50, 500, false, false);
        int moved = maxAlpha(middle, 40, 0, 80, 50);
        check(maxAlpha(middle, 0, 0, 35, 50) == 0 && moved >= 126 && moved <= 129,
                "嵌套 tspan 依据视口宽度插值并更新裁剪包围盒");

        var css = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <style>.fade {animation: fade 1s linear infinite}
                    @keyframes fade {from {opacity:1} to {opacity:0}}</style>
                  <text x="5" y="35" font-size="24"><tspan class="fade">Hi</tspan><tspan x="55">Hi</tspan></text>
                </svg>""");
        BufferedImage faded = SvgRenderer.render(css, 100, 50, 750, false, false);
        int quarter = maxAlpha(faded, 0, 0, 50, 50);
        check(quarter >= 62 && quarter <= 66 && maxAlpha(faded, 50, 0, 100, 50) == 255,
                "tspan CSS 动画不应影响相邻文字");
    }

    private static void textOpacity() {
        // 文字节点自身的 opacity、fill-opacity 及二者叠加均应正确作用于字形，且不影响后续节点。
        var textOp = SvgParser.parse("""
                <svg viewBox="0 0 120 100">
                  <text x="10" y="50" font-size="30" opacity=".5" fill="red">Hello</text>
                  <rect x="0" y="70" width="20" height="20" fill="blue"/>
                </svg>""");
        BufferedImage textOpImg = SvgRenderer.render(textOp, 120, 100);
        int maxOp = maxAlpha(textOpImg, 0, 0, 120, 65);
        check(maxOp >= 120 && maxOp <= 132, "text opacity='.5' 字形透明度约 128，实测 " + maxOp);
        pixel(textOpImg, 10, 80, 0xff0000ff);

        var overlap = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <text x="5" y="60" font-size="50" opacity=".5">A<tspan x="5" y="60">A</tspan></text>
                </svg>""");
        int maxOverlap = maxAlpha(SvgRenderer.render(overlap, 100, 100), 0, 0, 100, 100);
        check(maxOverlap == 128, "重叠文字只应用一次 text 透明度，实测 " + maxOverlap);

        String runs = "<text x='5' y='35' font-size='30' fill='red'%s>A"
                + "<tspan x='5' y='35' fill='blue' opacity='.5'>A</tspan>B</text>";
        String svg = "<svg viewBox='0 0 100 50'>%s</svg>";
        samePixels(svg.formatted(runs.formatted(" opacity='.5'")),
                svg.formatted("<g opacity='.5'>" + runs.formatted("") + "</g>"),
                "先按顺序合成文字、半透明 tspan 和尾文本，再应用 text 透明度");

        var fillOp = SvgParser.parse("""
                <svg viewBox="0 0 120 70">
                  <text x="10" y="50" font-size="30" fill-opacity=".5" fill="red">Hello</text>
                </svg>""");
        int maxFillOp = maxAlpha(SvgRenderer.render(fillOp, 120, 70), 0, 0, 120, 70);
        check(maxFillOp >= 120 && maxFillOp <= 132, "text fill-opacity='.5' 字形透明度约 128，实测 " + maxFillOp);

        var combinedOp = SvgParser.parse("""
                <svg viewBox="0 0 120 70">
                  <text x="10" y="50" font-size="30" opacity=".5" fill-opacity=".5" fill="red">Hello</text>
                </svg>""");
        int maxCombined = maxAlpha(SvgRenderer.render(combinedOp, 120, 70), 0, 0, 120, 70);
        check(maxCombined >= 58 && maxCombined <= 68, "opacity 与 fill-opacity 叠加约 64，实测 " + maxCombined);

        // 带滤镜离屏层的文字不应重复乘以节点 opacity。
        var filteredText = SvgParser.parse("""
                <svg viewBox="0 0 120 70">
                  <defs><filter id="id"><feOffset dx="0" dy="0"/></filter></defs>
                  <text x="10" y="50" font-size="30" opacity=".5" fill="red" filter="url(#id)">Hello</text>
                </svg>""");
        int maxFiltered = maxAlpha(SvgRenderer.render(filteredText, 120, 70), 0, 0, 120, 70);
        check(maxFiltered >= 120 && maxFiltered <= 132, "带滤镜的半透明文字不重复衰减，实测 " + maxFiltered);

        // tspan 自身声明的 opacity 也应生效。
        var tspanOp = SvgParser.parse("""
                <svg viewBox="0 0 120 70">
                  <text x="10" y="50" font-size="30" fill="red"><tspan opacity=".5">Hello</tspan></text>
                </svg>""");
        int maxTspan = maxAlpha(SvgRenderer.render(tspanOp, 120, 70), 0, 0, 120, 70);
        check(maxTspan >= 120 && maxTspan <= 132, "tspan opacity='.5' 字形透明度约 128，实测 " + maxTspan);
    }

    private static void styleAndVariableGuards() {
        CompletableFuture.runAsync(() -> {
            // 未闭合 CSS 注释应吞掉直至结尾的内容，且大量 "/*" 保持线性解析。
            var unclosed = SvgParser.parse("<svg viewBox='0 0 10 10'><style>/* 未闭合注释 rect { fill: red; }</style>"
                    + "<rect width='10' height='10'/></svg>");
            pixel(SvgRenderer.render(unclosed, 10, 10), 5, 5, 0xff000000);
            SvgParser.parse("<svg viewBox='0 0 10 10'><style>" + "/*".repeat(15000) + "</style><rect width='10' height='10'/></svg>");

            // 巨量重复选择器 × 声明 × 节点经去重和预算封顶后不产生立方级卡顿。
            String manySelectors = String.join(",", java.util.Collections.nCopies(6000, "*"));
            StringBuilder manyDecls = new StringBuilder();
            for (int i = 0; i < 800; i++) manyDecls.append("--v").append(i).append(":1;");
            var cubic = SvgParser.parse("<svg viewBox='0 0 10 10'><style>" + manySelectors + "{" + manyDecls + "}</style>"
                    + "<g/>".repeat(40) + "</svg>");
            SvgRenderer.render(cubic, 10, 10);

            // 深层嵌套自定义属性经同作用域记忆化和预算封顶后不产生堆放大。
            StringBuilder varBomb = new StringBuilder();
            varBomb.append("--a:").append("x".repeat(128)).append(";");
            varBomb.append("--b:").append("var(--a)".repeat(60)).append(";");
            for (int i = 0; i < 300; i++) varBomb.append("--p").append(i).append(":var(--b);");
            var nestedVars = SvgParser.parse("<svg viewBox='0 0 10 10'><style>g{" + varBomb + "}</style>"
                    + "<g>".repeat(35) + "<rect width='10' height='10'/>" + "</g>".repeat(35) + "</svg>");
            pixel(SvgRenderer.render(nestedVars, 10, 10), 5, 5, 0xff000000);
        }).orTimeout(3, TimeUnit.SECONDS).join();

        // 循环引用的自定义属性内部回退值不能打破环，外层回退值可生效。
        var cyclicVar = SvgParser.parse("""
                <svg viewBox="0 0 20 10" style="--a:var(--b, red); --b:var(--a)">
                  <rect width="10" height="10" fill="var(--a)"/>
                  <rect x="10" width="10" height="10" fill="var(--a, lime)"/>
                </svg>""");
        BufferedImage cyclicImg = SvgRenderer.render(cyclicVar, 20, 10);
        pixel(cyclicImg, 5, 5, 0xff000000);
        pixel(cyclicImg, 15, 5, 0xff00ff00);

        // @charset/@import、伪类、通配符优先级、大小写标签、! important、inherit、visibility、currentcolor 与回退色。
        pixel(render("<svg viewBox='0 0 20 10'><style>@charset \"UTF-8\"; @import url('x.css'); rect{fill:red}</style>"
                + "<rect width='20' height='10'/></svg>"), 5, 5, 0xffff0000);
        pixel(render("<svg viewBox='0 0 20 10'><style>.b{fill:blue}.b:hover,.b:not(.x){fill:red}</style>"
                + "<rect class='b' width='20' height='10'/></svg>"), 5, 5, 0xffff0000);
        pixel(render("<svg viewBox='0 0 20 10'><style>rect{fill:red}*{fill:blue}</style>"
                + "<rect width='20' height='10'/></svg>"), 5, 5, 0xffff0000);
        pixel(render("<svg viewBox='0 0 20 10'><style>*.hi{fill:lime}rect{fill:red}</style>"
                + "<rect class='hi' width='20' height='10'/></svg>"), 5, 5, 0xff00ff00);
        pixel(render("<svg viewBox='0 0 20 10'><style>RECT{fill:blue ! important}rect{fill:red}</style>"
                + "<rect width='20' height='10'/></svg>"), 5, 5, 0xffff0000);
        pixel(render("<svg viewBox='0 0 20 10'><g fill='red'><rect fill='inherit' width='20' height='10'/></g></svg>"),
                5, 5, 0xffff0000);
        pixel(render("<svg viewBox='0 0 20 10'><g visibility='hidden'><rect visibility='visible' width='20' height='10' fill='red'/></g></svg>"),
                5, 5, 0xffff0000);
        pixel(render("<svg viewBox='0 0 20 10'><g display='none'><rect visibility='visible' width='20' height='10' fill='red'/></g></svg>"),
                5, 5, 0);
        pixel(render("<svg viewBox='0 0 20 10' color='red'><rect width='20' height='10' fill='currentcolor'/></svg>"),
                5, 5, 0xffff0000);
        pixel(render("<svg viewBox='0 0 20 10'><rect width='20' height='10' fill='url(#missing) red'/></svg>"),
                5, 5, 0xffff0000);

        // transparent 在渐变停点、currentColor、feFlood 中均为完全透明而非不透明黑。
        BufferedImage gradTrans = render("<svg viewBox='0 0 20 10'><defs><linearGradient id='g'>"
                + "<stop offset='0' stop-color='red'/><stop offset='1' stop-color='transparent'/>"
                + "</linearGradient></defs><rect width='20' height='10' fill='url(#g)'/></svg>");
        check((gradTrans.getRGB(19, 5) >>> 24) < 32, "transparent 渐变终点接近全透明");
        pixel(render("<svg viewBox='0 0 20 10' color='transparent'><rect width='20' height='10' fill='currentColor'/></svg>"),
                5, 5, 0);
        pixel(render("<svg viewBox='0 0 20 10'><defs><filter id='f'><feFlood flood-color='transparent'/></filter></defs>"
                + "<rect width='20' height='10' fill='red' filter='url(#f)'/></svg>"), 5, 5, 0);

        // stroke-width="0" 不应回退为 1px 描边。
        pixel(render("<svg viewBox='0 0 20 10'><rect x='2' y='2' width='16' height='6' fill='none' stroke='red' stroke-width='0'/></svg>"),
                2, 5, 0);
    }

    private static void numericAndGradientEdges() {
        // 连续极大缩放下 maxScale 不得溢出为 0。
        var huge = SvgTransform.parse("scale(1e38) scale(1e38) scale(1e38) scale(1e38) scale(1e38)");
        check(huge != null && SvgTransform.maxScale(huge) > 1e100, "极端缩放 maxScale 不应下溢为 0");

        // 极小椭圆弧半径应规范化放缩，不因下溢产生 NaN 导致路径消失。
        var tinyArc = SvgPath.parse("M 0 0 A 1e-170 1e-170 0 0 1 10 10");
        check(!tinyArc.getBounds2D().isEmpty() && tinyArc.getCurrentPoint().distance(10, 10) < 1e-6, "极小弧半径正常闭合");

        // 合法的尾部小数点数字应正确解析。
        endpoint("M 0. 0. L 10. 20.", 10, 20);

        // 极小 viewBox 尺寸不得产生 Infinity/NaN 变换矩阵。
        var tinyVb = SvgViewBox.parse("0 0 1e-308 1e-308", "xMinYMin meet").transform(100, 100);
        double[] m = new double[6];
        tinyVb.getMatrix(m);
        for (double v : m) check(Double.isFinite(v), "极端 viewBox 矩阵保持有限值");

        // float 精度碰撞的渐变停点不得触发 AWT Keyframe fractions must be increasing 异常。
        var colliding = SvgParser.parse("""
                <svg viewBox="0 0 10 10">
                  <defs>
                    <linearGradient id="g">
                      <stop offset="0.5029762" stop-color="red"/>
                      <stop offset="0.50297624" stop-color="green"/>
                      <stop offset="1" stop-color="blue"/>
                      <stop offset="1" stop-color="yellow"/>
                    </linearGradient>
                  </defs>
                  <rect width="10" height="10" fill="url(#g)"/>
                </svg>""");
        pixel(SvgRenderer.render(colliding, 10, 10), 0, 5, 0xffff0000);

        // 焦点位于终止圆外时按双圆模型选取较大的有效解，不能把焦点移回圆内。
        var focal = SvgParser.parse("""
                <svg viewBox="0 0 20 20">
                  <defs>
                    <radialGradient id="rg" cx=".5" cy=".5" r=".5" fx="2" fy=".5">
                      <stop offset="0" stop-color="red"/><stop offset="1" stop-color="blue"/>
                    </radialGradient>
                  </defs>
                  <rect width="20" height="20" fill="url(#rg)"/>
                </svg>""");
        BufferedImage focalImg = SvgRenderer.render(focal, 20, 20);
        pixel(focalImg, 18, 10, 0xff0000ff);
    }

    private static BufferedImage renderSquare(String body) {
        return SvgRenderer.render(SvgParser.parse("<svg viewBox='0 0 100 100'>" + body + "</svg>"), 100, 100);
    }

    private static void relativeGeometryLengths() {
        pixel(renderSquare("<g font-size='20'><rect width='2em' height='40'/></g>"), 20, 20, 0xff000000);
        samePixels("""
                <svg viewBox="0 0 100 50" font-size="10px">
                  <g style="font-size:2em"><rect x=".5em" y="0.25em" width="calc(60% - 1em)" height="1em"/></g>
                  <circle font-size="150%" cx="5em" cy="2em" r="1em"/>
                </svg>""", """
                <svg viewBox="0 0 100 50">
                  <rect x="10" y="5" width="40" height="20"/><circle cx="75" cy="30" r="15"/>
                </svg>""", "几何长度按当前字号解析，字号自身相对于父级");
        var doc = SvgParser.parse("<svg viewBox='0 0 100 100'><g font-size='20'><rect width='2em' height='40'/></g></svg>");
        var plan = SvgVectorPlan.compile(doc, 100, 100);
        check(plan != null && plan.shapeCount() == 1 && plan.covers()[2] == 40, "矢量计划使用继承字号");
        var moving = SvgParser.parse("""
                <svg viewBox="0 0 100 50" font-size="20">
                  <rect width="100" height="50" fill="black"/>
                  <rect x="1em" width="1em" height="1em" fill="red">
                    <animate attributeName="x" to="60%" dur="1s"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(moving, 100, 50, 500, false, false), 45, 10, 0xffff0000);
        var scene = SvgScene.compile(moving, 100, 50);
        check(scene != null && scene.needsUpdate(0, 500), "混合 em 和百分比的动画要参与局部重绘");
    }

    private static void directChildSelectors() {
        for (String selector : new String[]{"g > rect", "g>rect", "g >rect", "g> rect"}) {
            var image = renderSquare("<style>" + selector + "{fill:red}</style>"
                    + "<g><rect width='40' height='80'/><a><rect x='50' width='40' height='80'/></a></g>");
            pixel(image, 20, 20, 0xffff0000);
            pixel(image, 70, 20, 0xff000000);
        }
        var mixed = renderSquare("""
                <style>
                  :root > g > .branch rect { fill:blue }
                  g > circle { fill:yellow } g circle { fill:red }
                </style>
                <g><g class="branch"><g class="branch"><rect width="40" height="40"/></g></g>
                  <circle cx="70" cy="20" r="10"/></g>""");
        pixel(mixed, 20, 20, 0xff0000ff);
        pixel(mixed, 70, 20, 0xffff0000);
    }

    private static void structuralSelectors() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 100" xmlns:l="http://www.w3.org/1999/xlink" lang="en">
                  <style>
                    :where(#one,.b) {fill:lime}
                    .a {fill:blue}
                    :is(#absent,.b):not(.x) {fill:red}
                    .b {fill:purple}
                    .a, :unknown {fill:yellow !important}
                    .b:not(.x,:unknown) {fill:yellow !important}
                    .x:has(+ rect[data-k="ab>,{z}"]) {fill:orange}
                    rect:nth-last-child(1 of :is(.a,.b)) {fill:cyan}
                  </style>
                  <script/>
                  <rect id="one" class="a" width="25" height="100"/>
                  <g/>
                  <rect id="two" class="b" x="25" width="25" height="100"> </rect>
                  <rect id="three" class="b x" x="50" width="25" height="100"/>
                  <rect id="a.b" data-k="ab&gt;,{z}" data-K="v" class="a n:m" xml:lang="zh-CN" x="75" width="25" height="100"/>
                  <a id="link" l:href="#one"/>
                </svg>""");
        var image = SvgRenderer.render(doc, 100, 100);
        pixel(image, 12, 50, 0xff0000ff);
        pixel(image, 37, 50, 0xffff0000);
        pixel(image, 62, 50, 0xffffa500);
        pixel(image, 87, 50, 0xff00ffff);
        SvgNode one = doc.root().resolve("#one"), two = doc.root().resolve("#two");
        SvgNode last = doc.root().resolve("#a.b"), link = doc.root().resolve("#link");
        check(SvgStyle.matches(one, "style + script + rect:nth-child(3):first-of-type:lang(en)"),
                "样式和脚本计入兄弟顺序，脚本内容不参与渲染");
        check(SvgStyle.matches(one, ":has(+ g ~ rect.x + .a):has(~ #two)") && !SvgStyle.matches(one, ":has(+ .b)"),
                "相对选择器要区分相邻兄弟与后续兄弟");
        check(SvgStyle.matches(two, "rect:nth-of-type(-2n + 4):nth-last-of-type(odd):not(:empty)"),
                "空白文本影响空元素判断，同类型计数跳过其他元素");
        check(SvgStyle.matches(last, "#a\\.b.n\\:m[data-K=v][data-k^='AB>' i]:lang(zh)"),
                "转义名称、XML 属性大小写和语言继承");
        check(SvgStyle.matches(last, "[class~=a][data-k$='}'][data-k*=',{']:is(:unknown,.a)"),
                "属性值内的括号和逗号不分割选择器，is 忽略非法分支");
        check(!SvgStyle.matches(link, "[href]") && SvgStyle.matches(link, "[*|href='#one']"),
                "兼容链接不能伪造无命名空间属性");
        check(!SvgStyle.matches(one, ":has(+ g:has(rect))") && !SvgStyle.matches(one, ".a >"),
                "嵌套的 has 或悬空的组合符使整个选择器失效");
        check(!SvgStyle.matches(one, ":not(".repeat(1000) + "g" + ")".repeat(1000)),
                "嵌套深度设限，不递归处理超深选择器");
        pixel(renderSquare("""
                <style>[data-v='a/*b*/c']/**/.x {fill:red} [data-v='a/*b*/c'] .x {fill:blue}</style>
                <rect data-v="a/*b*/c" class="x" width="100" height="100"/>"""), 50, 50, 0xffff0000);
    }

    private static void instanceSelectors() {
        var doc = SvgParser.parse("""
                <svg viewBox="0 0 100 40">
                  <style>
                    @keyframes colorize {from {fill:red} to {fill:blue}}
                    defs rect, use rect {fill:yellow !important}
                    rect:only-child {animation:colorize var(--speed) linear both}
                    .tile > rect:is(:first-child,:last-child) {fill:var(--ink)}
                  </style>
                  <defs>
                    <g id="tile" class="tile"><rect width="10" height="40"/><rect x="10" width="10" height="40"/></g>
                    <rect id="icon" width="30" height="40"/>
                  </defs>
                  <use href="#tile" style="--ink:lime"/>
                  <use href="#tile" x="20" style="--ink:blue"/>
                  <use href="#icon" x="40" style="--speed:1s"/>
                  <use href="#icon" x="70" style="--speed:2s"/>
                </svg>""");
        check(doc.animated() && doc.animations().size() == 2, "实例的动画时长在各自变量作用域内计算");
        var playback = new SvgRenderer.Playback(doc, 100, 40);
        pixel(playback.frame(0), 52, 10, 0xffff0000);
        var half = playback.frame(500);
        pixel(half, 8, 10, 0xff00ff00);
        pixel(half, 32, 10, 0xff0000ff);
        pixel(half, 52, 10, 0xff800080);
        pixel(half, 88, 10, 0xffbf0040);
        pixel(playback.frame(1000), 52, 10, 0xff0000ff);
        pixel(playback.frame(500), 52, 10, 0xff800080);
        check(SvgScene.compile(doc, 100, 40) == null && SvgVectorPlan.compile(doc, 100, 40, 500) != null,
                "引用实例内部的动画不能固化在静态纹理上，仍能逐帧生成矢量计划");
        var cycle = SvgParser.parse("""
                <svg><style>@keyframes spin {to{opacity:0}}</style>
                <g id="a"><use href="#b"/></g><g id="b"><use href="#a"/></g></svg>""");
        check(!cycle.animated(), "存在关键帧时循环引用也必须终止");
        var repeated = SvgParser.parse("<svg><style>@keyframes dim {to{opacity:0}}"
                + ".row > rect:last-child {animation:dim 1s linear infinite}</style><defs><g id='r' class='row'>"
                + "<rect width='1' height='1'/>".repeat(128) + "</g></defs>"
                + "<use href='#r'/>".repeat(300) + "</svg>");
        check(repeated.animations().size() == 1 && repeated.root().children().getLast().animatedInstance(),
                "相同上下文反复引用同一子树时共用解析结果");
    }

    private static void instanceBudget() {
        String group = "<g id='large'><rect width='4' height='10' fill='red'/>" + "<title/>".repeat(999) + "</g>";
        int count = SvgParser.MAX_INSTANCE_NODES / 1001;
        var doc = SvgParser.parse("<svg viewBox='0 0 20 10'><defs>" + group
                + "<rect id='small' width='4' height='10' fill='blue'/></defs>"
                + "<use href='#large'/>".repeat(count) + "<use href='#large' x='5'/>"
                + "<use href='#small' x='10'/><rect x='15' width='4' height='10' fill='lime'/></svg>");
        check(doc.root().resolve("#large").subtreeNodes() == 1001, "只在文档解析时统计实例的原始子树大小");
        var playback = new SvgRenderer.Playback(doc, 20, 10);
        for (int t : new int[]{0, 500, 0}) {
            var image = playback.frame(t);
            pixel(image, 2, 5, 0xffff0000);
            pixel(image, 7, 5, 0);
            pixel(image, 12, 5, 0xff0000ff);
            pixel(image, 17, 5, 0xff00ff00);
            var plan = SvgVectorPlan.compile(doc, 20, 10, t);
            check(plan != null && plan.shapeCount() == count + 2, "矢量与软件使用相同的逐帧实例预算");
        }

        // 蒙版不应提前耗尽实例预算。反复覆盖整张画布达到上限后，普通兄弟图形仍需绘制。
        var overdraw = SvgParser.parse("<svg viewBox='0 0 256 256'><defs>"
                + "<rect id='tile' width='256' height='256'/>"
                + "<mask id='m'><rect width='256' height='256' fill='white'/></mask></defs>"
                + "<rect width='256' height='256' mask='url(#m)'/>"
                + "<use href='#tile' fill='blue'/>".repeat(1023)
                + "<use href='#tile' fill='orange'/>"
                + "<use href='#tile' fill='red'/><rect width='8' height='8' fill='lime'/></svg>");
        var limited = SvgRenderer.render(overdraw, 256, 256);
        pixel(limited, 128, 128, 0xffffa500);
        pixel(limited, 4, 4, 0xff00ff00);
    }

    private static void mediaQueries() {
        var doc = SvgParser.parse("""
                <svg width="96" height="36" viewBox="0 0 48 18">
                  <style type="text/plain">rect {fill:orange !important}</style>
                  <style media="print">rect {fill:red !important}</style>
                  <style media="screen and (orientation:landscape)">
                    @media (min-width:6em) and (aspect-ratio:8/3) {
                      rect {fill:blue}
                      @media (prefers-color-scheme:dark) {
                        rect[Width] {fill:lime}
                      }
                    }
                    @media (width > 96px) {rect {fill:yellow}}
                  </style>
                  <rect width="24" height="18" fill="red" FILL="yellow" Width="48"/>
                  <rect x="24" width="24" height="18"/>
                  <G><rect width="48" height="18" style="fill:red"/></G>
                  <RECT width="48" height="18" style="fill:red"/>
                </svg>""");
        for (int scale : new int[]{1, 3}) {
            var image = SvgRenderer.render(doc, 96 * scale, 36 * scale);
            pixel(image, 12 * scale, 12 * scale, 0xff00ff00);
            pixel(image, 72 * scale, 12 * scale, 0xff0000ff);
        }
        var light = new SvgMedia(240, 120, false, true);
        check(light.matches("print, only screen and (120px < width <= 240px)")
                && light.matches("(prefers-color-scheme: light) and (prefers-reduced-motion: reduce)")
                && !light.matches("not (unknown-feature: true)") && !light.matches("(height: 30px)"),
                "按指定逻辑视口和显示偏好匹配媒体查询，未知条件不能取反生效");
        String svg = """
                <svg width="96" height="36">
                  <style>
                    @media (prefers-reduced-motion:no-preference) {
                      @keyframes fade {from {fill:red} to {fill:blue}}
                    }
                    @media (width >= 200px) {rect {fill:lime}}
                    rect {animation:fade 1s linear both}
                  </style>
                  <rect width="96" height="36"/>
                </svg>""";
        var motion = SvgParser.parse(svg);
        var still = SvgParser.parse(svg, light);
        check(motion.animated() && !still.animated(), "未命中的关键帧不能启动动画任务");
        pixel(SvgRenderer.render(motion, 96, 36, 500, false, false), 15, 15, 0xff800080);
        pixel(SvgRenderer.render(still, 96, 36, 500, false, false), 15, 15, 0xff00ff00);
        pixel(render("<svg viewbox='0 0 10 5' width='20' height='10'><rect width='10' height='10'"
                + " fill='lime' FILL='red'/></svg>"), 14, 5, 0);
        pixel(render("<svg viewBox='0 0 20 10'><rect width='20' height='10' fill='lime' FILL='red'/></svg>"),
                4, 5, 0xff00ff00);
    }

    private static void nonScalingStrokes() {
        String line = "<path transform='scale(4)' d='M0 10H20' stroke='red' stroke-width='2' vector-effect='non-scaling-stroke'/>";
        var image = renderSquare(line);
        pixel(image, 20, 42, 0);
        pixel(image, 20, 40, 0xffff0000);
        pixel(renderSquare(line.replace("non-scaling-stroke", "none")), 20, 42, 0xffff0000);
        String shape = """
                <svg viewBox="0 0 100 50">
                  <g transform="translate(10 5)">
                    <path d="M0 10H20V30" transform="scale(3 .5)" stroke-width="2" stroke="red"
                          style="vector-effect:non-scaling-stroke" fill="none"/>
                  </g>
                </svg>""";
        samePixels(shape, "<svg viewBox='0 0 100 50'><path d='M10 10H70V20' stroke='red' stroke-width='2' fill='none'/></svg>",
                "非等比缩放后两个方向的描边宽度都应保持不变");
        var plan = SvgVectorPlan.compile(SvgParser.parse("<svg viewBox='0 0 100 100'>" + line + "</svg>"), 100, 100);
        check(plan != null && plan.shapeCount() == 1 && plan.covers()[1] == 39 && plan.covers()[3] == 41,
                "GPU 矢量描边应在视口空间展开");
        var animated = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <g><animateTransform attributeName='transform' type="scale" from="1" to="3" dur="1s"/>
                    <path d="M5 10H40" style="vector-effect:non-scaling-stroke;stroke:red;stroke-width:2"/>
                  </g>
                </svg>""");
        check(SvgScene.compile(animated, 100, 100) == null, "缩放图层不能预烘焙固定宽度的描边");
        var frame = SvgVectorPlan.compile(animated, 100, 100, 500);
        check(frame != null && frame.shapeCount() == 1 && frame.covers()[1] == 19 && frame.covers()[3] == 21,
                "父组缩放动画中仍应保持两像素线宽");
        var isolated = renderSquare("""
                <rect transform="scale(.1)" x="200" y="200" width="400" height="400" opacity=".5"
                      vector-effect="non-scaling-stroke" stroke="red" stroke-width="10" stroke-linejoin="round"/>""");
        pixel(isolated, 16, 40, 0x80ff0000);
        pixel(isolated, 14, 40, 0);
    }

    private static void zeroLengthStrokes() {
        String template = "<path d='M28 18%s' stroke='red' stroke-width='16' stroke-linecap='%s' fill='none'/>";
        String svg = "<svg viewBox='0 0 100 50'>%s</svg>";
        for (String cap : List.of("butt", "square", "round")) {
            String straight = svg.formatted(template.formatted("V44", cap));
            for (String prefix : List.of("V18", "h0v0", "C28 18 28 18 28 18", "Q28 18 28 18")) {
                samePixels(straight, svg.formatted(template.formatted(prefix + "V44", cap)),
                        "起点重合的边不应改变后续描边的起笔方向 " + cap + prefix);
            }
            for (String tail : List.of("h0", "h0z", "Z", "h0M50 18H90")) {
                var image = renderSquare(template.formatted(tail, cap));
                pixel(image, 28, 18, cap.equals("butt") ? 0 : 0xffff0000);
                pixel(image, 21, 11, cap.equals("square") ? 0xffff0000 : 0);
            }
        }
        var marked = renderSquare("""
                <defs><marker id='m' refX='2' refY='2' markerWidth='4' markerHeight='4'
                  markerUnits='userSpaceOnUse'><rect width='4' height='4' fill='blue'/></marker></defs>
                <path d='M28 18V18V72' fill='none' marker-mid='url(#m)'/>
                """);
        pixel(marked, 28, 18, 0xff0000ff);
    }

    private static void automaticEllipseRadii() {
        for (String radii : new String[]{"rx='20'", "ry='20'", "rx='auto' ry='20'", "rx='20' ry='auto'"}) {
            var image = renderSquare("<ellipse cx='50' cy='50' " + radii + "/>");
            pixel(image, 50, 50, 0xff000000);
            pixel(image, 50, 71, 0);
        }
        for (String radii : new String[]{"", "rx='0' ry='20'", "rx='20' ry='0'", "rx='auto' ry='auto'"}) {
            pixel(renderSquare("<ellipse cx='50' cy='50' " + radii + "/>"), 50, 50, 0);
        }
        samePixels("<svg viewBox='0 0 100 50'><ellipse cx='50' cy='25' rx='20%'/></svg>",
                "<svg viewBox='0 0 100 50'><circle cx='50' cy='25' r='20'/></svg>", "先换算百分比再补齐另一轴");
        var changing = SvgParser.parse("""
                <svg viewBox="0 0 100 50">
                  <rect width="100" height="50" fill="black"/>
                  <ellipse cx="50" cy="25" rx="5" fill="red"><animate attributeName="rx" to="25" dur="1s"/></ellipse>
                </svg>""");
        pixel(SvgRenderer.render(changing, 100, 50, 500, false, false), 50, 37, 0xffff0000);
        var scene = SvgScene.compile(changing, 100, 50);
        check(scene != null && scene.needsUpdate(0, 500), "单轴半径动画的重绘区域必须覆盖另一轴");
        var ellipse = scene.layers().getLast();
        Point2D origin = ellipse.at(500).transform().transform(new Point2D.Double(), null);
        pixel(ellipse.texture(500), (int) (50 - origin.getX()), (int) (37 - origin.getY()), 0xffff0000);
    }

    private static void filterColorSpaces() {
        String gray = """
                <filter id="f" %s><feColorMatrix type="luminanceToAlpha" %s/></filter>
                <rect width="100" height="100" fill="#808080" filter="url(#f)"/>""";
        pixel(renderSquare(gray.formatted("color-interpolation-filters='linearRGB'", "")), 50, 50, 0x37000000);
        pixel(renderSquare(gray.formatted("color-interpolation-filters='sRGB'", "")), 50, 50, 0x80000000);
        pixel(renderSquare(gray.formatted("", "")), 50, 50, 0x37000000);
        pixel(renderSquare(gray.formatted("", "style='color-interpolation-filters:sRGB'")), 50, 50, 0x80000000);
        pixel(renderSquare("<style>filter > feColorMatrix {color-interpolation-filters:sRGB}</style>"
                + gray.formatted("color-interpolation-filters='linearRGB'", "")), 50, 50, 0x80000000);
    }

    private static void filterComposition() {
        String base = "<filter id='f' color-interpolation-filters='%s'>%s</filter>"
                + "<rect width='100' height='100' fill='blue' filter='url(#f)'/>";
        String pair = "<feFlood result='b'/><feFlood flood-color='white' flood-opacity='.5' result='w'/>";
        String composite = "<feComposite in2='b'/>";
        String merge = "<feMerge><feMergeNode in='b'/><feMergeNode in='w'/></feMerge>";
        for (String op : new String[]{composite, merge, "<feBlend in2='b' mode='normal'/>"}) {
            pixel(renderSquare(base.formatted("linearRGB", pair + op)), 50, 50, 0xffbcbcbc);
            pixel(renderSquare(base.formatted("sRGB", pair + op)), 50, 50, 0xff808080);
        }
        pixel(renderSquare("<style>feComposite{color-interpolation-filters:linearRGB}</style>"
                + base.formatted("sRGB", pair + composite)), 50, 50, 0xffbcbcbc);
        String red = "<feFlood flood-color='red' result='r'/>";
        String plus = "<feComposite in2='SourceGraphic' operator='lighter'/>";
        pixel(renderSquare(base.formatted("sRGB", red + plus)), 50, 50, 0xffff00ff);
        pixel(renderSquare(base.formatted("sRGB", red + plus).replace("<feFlood ", "<feFlood flood-opacity='.5' ")
                .replace("fill='blue'", "fill='blue' fill-opacity='.5'")), 50, 50, 0xff800080);
        pixel(renderSquare(base.formatted("sRGB", red + "<feBlend in='SourceGraphic' in2='r' mode='difference'/>")),
                50, 50, 0xffff00ff);
        String blend = "<feFlood flood-color='#fa7182' result='b'/><feBlend in='SourceGraphic' in2='b' mode='%s'/>";
        String[] modes = {"overlay", "color-dodge", "color-burn", "hard-light", "soft-light", "difference",
                "exclusion", "hue", "saturation", "color", "luminosity"};
        int[] expected = {0xfff788f3, 0xffffffff, 0xffdf127c, 0xff4e8df3, 0xfff77cb1, 0xffd22871,
                0xffd4827d, 0xff60ace9, 0xffff6f81, 0xff4fb1ff, 0xffdf5667};
        for (int i = 0; i < modes.length; i++) {
            pixel(renderSquare(base.formatted("sRGB", blend.formatted(modes[i])).replace("fill='blue'", "fill='#2899f3'")),
                    50, 50, expected[i]);
        }
        pixel(renderSquare(base.formatted("sRGB", red + "<feOffset in='missing'/>")), 50, 50, 0xffff0000);
        pixel(renderSquare(base.formatted("sRGB", "<feMerge/>")), 50, 50, 0);
        String erase = "<feColorMatrix values='1 0 0 0 0 0 1 0 0 0 0 0 1 0 0 0 0 0 0 0'/>";
        pixel(renderSquare(base.formatted("linearRGB", erase + "<feColorMatrix type='luminanceToAlpha'/>")), 50, 50, 0);
        var moved = renderSquare(base.formatted("sRGB", red + "<feOffset dx='15'/>"));
        pixel(moved, 4, 50, 0);
        pixel(moved, 5, 50, 0xffff0000);
        String blurred = """
                <filter id="f" color-interpolation-filters="%s"><feGaussianBlur stdDeviation="4"/></filter>
                <g filter="url(#f)"><rect width="50" height="100"/><rect x="50" width="50" height="100" fill="white"/></g>""";
        int gray = renderSquare(blurred.formatted("sRGB")).getRGB(50, 50) & 255;
        int light = renderSquare(blurred.formatted("linearRGB")).getRGB(50, 50) & 255;
        check(Math.abs(gray - 139) <= 1 && Math.abs(light - 195) <= 1, "模糊应在图元指定的色域中处理预乘颜色");
    }

    private static void transferAndMorphology() {
        String base = """
                <filter id="f" color-interpolation-filters="sRGB" filterUnits="userSpaceOnUse"
                        x="0" y="0" width="100" height="100">%s</filter>
                <rect x="20" y="10" width="60" height="80" fill="#4080ff" filter="url(#f)"/>""";
        String functions = """
                <feComponentTransfer>
                  <feFuncR type="table" tableValues="1 0"/>
                  <feFuncG type="gamma" amplitude="1" exponent="2"/>
                  <feFuncB type="discrete" tableValues=".1 .3 .5"/>
                  <feFuncA type="linear" slope=".2" intercept=".8"/>
                </feComponentTransfer>""";
        var image = renderSquare(base.formatted(functions));
        pixel(image, 50, 50, 0xffbf407f);
        pixel(image, 2, 2, 0xccff0019);
        var erode = renderSquare(base.formatted("<feMorphology radius='2.5 4'/>"));
        pixel(erode, 22, 20, 0);
        pixel(erode, 23, 13, 0);
        pixel(erode, 23, 14, 0xff4080ff);
        pixel(renderSquare(base.formatted("<feMorphology operator='dilate' radius='100000'/>")), 0, 0, 0xff4080ff);
        String animated = """
                <feMorphology operator="dilate">
                  <animate attributeName="radius" to="8 4" dur="1s"/>
                </feMorphology>
                <feComponentTransfer>
                  <feFuncR type="table" tableValues="0 1">
                    <animate attributeName="tableValues" to="1 0" dur="1s"/>
                  </feFuncR>
                </feComponentTransfer>""";
        var doc = SvgParser.parse("<svg viewBox='0 0 100 100'>" + base.formatted(animated) + "</svg>");
        var playback = new SvgRenderer.Playback(doc, 100, 100);
        pixel(playback.frame(0), 16, 8, 0);
        var half = playback.frame(500);
        pixel(half, 16, 8, 0xff7f80ff);
        pixel(half, 15, 8, 0);
        pixel(half, 16, 7, 0);
    }

    private static void chainedFilterOffsets() {
        String body = """
                <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100">
                  %s
                </filter>
                <rect x="10" y="10" width="20" height="24" fill="red" filter="url(#f)"/>""";
        // 两次相反的小数偏移仍有各自的边缘覆盖率，直接相加会漏掉两侧的半透明像素。
        var reversed = renderSquare(body.formatted("<feOffset dx='-.5'/><feOffset dx='.5'/>"));
        pixel(reversed, 9, 15, 0x40ff0000);
        pixel(reversed, 10, 15, 0x80ff0000);
        pixel(reversed, 11, 15, 0xffff0000);
        pixel(reversed, 30, 15, 0x40ff0000);
        var cropped = renderSquare(body.formatted("""
                <feOffset x="14" y="8" width="13" height="20" dx="2"/>
                <feOffset dx="-.5" x="0" width="100"/>"""));
        pixel(cropped, 12, 15, 0);
        pixel(cropped, 13, 15, 0x80ff0000);
        pixel(cropped, 26, 15, 0x80ff0000);
        pixel(cropped, 27, 15, 0);
        String move = "<feOffset dx='.5' result='a'/>";
        var eroded = renderSquare(body.formatted(move + "<feMorphology radius='1'/>"));
        pixel(eroded, 11, 15, 0x80ff0000);
        pixel(eroded, 29, 15, 0x80ff0000);
        var dilated = renderSquare(body.formatted(move + "<feMorphology operator='dilate' radius='1'/>"));
        pixel(dilated, 9, 15, 0);
        pixel(dilated, 10, 15, 0xffff0000);
        // 同一命名输入既参与平铺又参与合成。平铺区域更宽时不能把输入外沿重复混入。
        String tile = move + "<feTile in='a' result='t'/>";
        var merged = renderSquare(body.formatted(tile + "<feMerge><feMergeNode in='t'/><feMergeNode in='a'/></feMerge>"));
        pixel(merged, 10, 15, 0);
        pixel(merged, 11, 15, 0xffff0000);
        var alone = renderSquare(body.formatted(tile + "<feMerge><feMergeNode in='a'/></feMerge>"));
        pixel(alone, 10, 15, 0x80ff0000);
    }

    private static void filterTiles() {
        String body = """
                <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100">
                  <feOffset x="%s" y="0" width="%s" height="12" result="tile"/>
                  <feFlood flood-color="lime"/>
                  <feTile in="tile" %s/>
                </filter>
                <rect x="1" width="4" height="6" fill="red" filter="url(#f)"/>""";
        var clipped = renderSquare(body.formatted("0", "8", "x='8' width='19'"));
        pixel(clipped, 1, 2, 0);
        pixel(clipped, 8, 2, 0);
        pixel(clipped, 9, 2, 0xffff0000);
        pixel(clipped, 9, 8, 0);
        pixel(clipped, 25, 14, 0xffff0000);
        pixel(clipped, 27, 14, 0);
        var outside = renderSquare(body.formatted("-3", "8", ""));
        pixel(outside, 6, 1, 0);
        pixel(outside, 9, 1, 0xffff0000);
        // 源图块取整时只保留完整像素，极小的坐标舍入误差不改变重复周期。
        pixel(renderSquare(body.formatted(".0001", "3", "")), 3, 1, 0);
        pixel(renderSquare(body.formatted(".002", "3", "")), 3, 1, 0xffff0000);
        pixel(renderSquare(body.formatted("1.2", ".6", "")), 1, 1, 0);
        pixel(renderSquare(body.formatted("1", "0", "")), 1, 1, 0);

        String padded = """
                <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100">
                  <feFlood x="%s" y="0" width="24" height="12" flood-color="#9420ba"/>
                  <feTile %s/>
                </filter>
                <rect x="10" y="8" width="20" height="24" filter="url(#f)"/>""";
        // 完整的越界像素会形成透明间隔，并使图块在工作色域中量化。
        var margin = renderSquare(padded.formatted("-1", ""));
        pixel(margin, 22, 3, 0xff9422ba);
        pixel(margin, 23, 3, 0);
        pixel(margin, 24, 3, 0xff9422ba);
        pixel(renderSquare(padded.formatted("-.9", "")), 23, 3, 0xff9420ba);
        pixel(renderSquare(padded.formatted("-1", "x='16' y='8' width='6' height='2'")), 16, 8, 0xff9420ba);
        pixel(renderSquare(padded.formatted("-1", "color-interpolation-filters='sRGB'")), 22, 3, 0xff9420ba);
        // 图块原点不在零点，末行和末列只覆盖部分周期。
        var partial = renderSquare("""
                <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100">
                  <feOffset dx="2.5" dy="-1.25" x="10" y="15" width="7" height="9"/>
                  <feTile/>
                </filter>
                <rect x="9" y="17" width="2" height="4" fill="red" filter="url(#f)"/>""");
        pixel(partial, 12, 16, 0xffff0000);
        pixel(partial, 95, 97, 0);
        pixel(partial, 96, 96, 0);
        pixel(partial, 96, 97, 0xffff0000);
        pixel(partial, 97, 99, 0xffff0000);
        pixel(partial, 98, 99, 0);

        var thin = SvgParser.parse("""
                <svg><filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="8" height="8">
                  <feOffset dx=".5" x="1.1" width=".2"/><feTile/>
                </filter></svg>""").root().index().get("f");
        var bounds = new Rectangle2D.Double(0, 0, 8, 8);
        var source = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(1, 1, 0xffff0000);
        var empty = SvgFilter.applyLayer(thin, source, bounds, bounds, bounds, 1, 1, List.of(), null,
                AffineTransform.getRotateInstance(.4));
        check(!empty.linear(), "空图块不应触发回贴时的颜色转换");
        pixel(empty.image(), 1, 1, 0);
    }

    private static void displacementMaps() {
        String body = """
                <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100">
                  %s
                  <feDisplacementMap in="SourceGraphic" in2="map" %s/>
                </filter>
                <rect x="20" y="30" width="20" height="10" fill="red" filter="url(#f)"/>""";
        String red = "<feFlood result='map' flood-color='red'/>";
        String channels = "xChannelSelector='R' yChannelSelector='G'";
        var shifted = renderSquare(body.formatted(red, channels + " scale='5'"));
        pixel(shifted, 17, 33, 0);
        pixel(shifted, 18, 32, 0);
        pixel(shifted, 18, 33, 0xffff0000);
        pixel(shifted, 38, 33, 0);
        pixel(renderSquare(body.formatted(red, channels + " scale='-5'")), 23, 28, 0xffff0000);
        pixel(renderSquare(body.formatted(red, "scale='1e30'")), 22, 32, 0);
        pixel(renderSquare(body.formatted(red, "scale='12px'")), 20, 30, 0xffff0000);
        String mid = "<feFlood result='map' flood-color='#808080' flood-opacity='.1'/>";
        var linear = renderSquare(body.formatted(mid, channels + " scale='16'"));
        pixel(linear, 25, 35, 0xffff0000);
        pixel(linear, 24, 34, 0);
        pixel(renderSquare(body.formatted(mid, channels + " scale='16' color-interpolation-filters='sRGB'")), 20, 30, 0xffff0000);
        // 图块收缩到零后没有采样区域，透明色的有效图块则仍按零通道值取样。
        String empty = "<feFlood width='0'/><feTile result='map'/>";
        var missing = renderSquare(body.formatted(empty, "scale='6'"));
        var clear = renderSquare(body.formatted("<feFlood result='map' flood-opacity='0'/>", "scale='6'"));
        pixel(missing, 17, 27, 0xffff0000);
        pixel(clear, 17, 27, 0);
        pixel(clear, 23, 33, 0xffff0000);
        var animated = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100">
                    <feFlood result="map" flood-color="red"/>
                    <feDisplacementMap in="SourceGraphic" in2="map" xChannelSelector="R" yChannelSelector="G">
                      <animate attributeName="scale" from="0" to="20" dur="1s"/>
                    </feDisplacementMap>
                  </filter>
                  <rect x="20" y="30" width="20" height="10" fill="red" filter="url(#f)"/>
                </svg>""");
        pixel(SvgRenderer.render(animated, 100, 100, 500, false, false), 15, 35, 0xffff0000);
    }

    private static void filterSamplingBudget() {
        var index = SvgParser.parse("""
                <svg>
                  <filter id="tile"><feTile/></filter>
                  <filter id="map"><feDisplacementMap scale="5"/></filter>
                  <filter id="reuse" filterUnits="userSpaceOnUse" x="0" y="0" width="32" height="16">
                    <feOffset dx=".5" result="a"/>
                    <feTile in="a"/>
                    <feMerge><feMergeNode in="a"/><feMergeNode in="a"/></feMerge>
                  </filter>
                </svg>""").root().index();
        var budget = SvgFilter.beginFrame();
        try {
            for (String id : List.of("tile", "map")) {
                var filter = index.get(id);
                long threshold = SvgFilter.Budget.MAX_PIXEL_OPS - ("map".equals(id) ? 2L : 1L) * 128 * 64;
                for (int delta : new int[] {-1, 0, 1}) {
                    budget.restore(0, threshold + delta);
                    check(SvgFilter.canStart(filter, 128, 64, 1) == (delta <= 0), "滤镜采样的像素预算边界");
                }
            }
            var buffer = new Rectangle2D.Double(0, 0, 32, 16);
            var bounds = new Rectangle2D.Double(10, 4, 20, 8);
            var source = new BufferedImage(32, 16, BufferedImage.TYPE_INT_ARGB);
            source.setRGB(10, 5, 0xffff0000);
            for (int passes : new int[] {4, 5, 6}) {
                long start = SvgFilter.Budget.MAX_PIXEL_OPS - passes * 32L * 16;
                budget.restore(0, start);
                var output = SvgFilter.apply(index.get("reuse"), source, bounds, buffer, 1);
                check(budget.pixelOps() - start == Math.min(5, passes) * 32L * 16,
                        "同一采样范围复用已有位图，不同范围只在预算内重算一次");
                if (passes >= 5) pixel(output, 10, 5, 0xc0ff0000);
                pixel(source, 10, 5, 0xffff0000);
            }

            // 仅声明或覆盖结果名，不能改变实际位移，也不应重复消耗前缀的像素预算。
            for (String name : List.of("", " result='step%d'", " result='same'")) {
                var chain = new StringBuilder();
                for (int i = 0; i < 12; i++) {
                    chain.append("<feOffset dx='1'").append(name.formatted(i)).append("/>");
                }
                var filter = SvgParser.parse("""
                        <svg><filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="32" height="16">
                          %s
                        </filter></svg>""".formatted(chain)).root().index().get("f");
                budget.restore(0, SvgFilter.Budget.MAX_PIXEL_OPS - 12L * 32 * 16);
                var output = SvgFilter.apply(filter, source, bounds, buffer, 1);
                pixel(output, 22, 5, 0xffff0000);
                check(budget.primitives() == 12 && budget.pixelOps() == SvgFilter.Budget.MAX_PIXEL_OPS,
                        "单次读取的连续偏移每步只消耗一遍像素预算");
            }
        } finally {
            SvgFilter.endFrame();
        }
    }

    private static void filterBuffers() {
        var filter = SvgParser.parse("""
                <svg><filter id="f">
                  <feOffset result="saved"/>
                  <feColorMatrix type="saturate" values="0" width="1"/>
                  <feDropShadow in="saved" dx="0" dy="0" stdDeviation="1"/>
                  <feOffset in="saved" dx="1"/>
                </filter></svg>""").root().index().get("f");
        var bounds = new Rectangle2D.Double(0, 0, 4, 2);
        for (int type : new int[] {BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_ARGB_PRE}) {
            for (boolean cropped : new boolean[] {false, true}) {
                var base = new BufferedImage(cropped ? 8 : 4, cropped ? 6 : 2, type);
                var source = cropped ? base.getSubimage(2, 2, 4, 2) : base;
                source.setRGB(0, 0, 0xffd82060);
                source.setRGB(1, 1, 0x803455ef);
                source.setRGB(3, 1, 0xff208830);
                int[] before = source.getRGB(0, 0, 4, 2, null, 0, 4);
                var result = SvgFilter.apply(filter, source, bounds, 1);
                int[] expected = {0, before[0], 0, 0, 0, 0, before[5], 0};
                check(Arrays.equals(expected, result.getRGB(0, 0, 4, 2, null, 0, 4)), "命名结果被覆盖或读取错行");
                result.setRGB(0, 0, 0);
                check(Arrays.equals(before, source.getRGB(0, 0, 4, 2, null, 0, 4)), "滤镜改写了源图");
            }
        }
    }

    private static void verticalFilterStrips() {
        // 把竖向输入转置为横向输入，检查分块路径与连续路径的边界、颜色和透明度。
        int w = 1024, h = 257;
        var source = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        var transposed = new BufferedImage(h, w, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = (x * 17 + y * 29) << 24 | (x * 0x3151 ^ y * 0x13a4) & 0xffffff;
                source.setRGB(x, y, argb);
                transposed.setRGB(y, x, argb);
            }
        }
        for (String primitive : new String[] {"feGaussianBlur stdDeviation", "feDropShadow dx='0' dy='0' stdDeviation",
                "feMorphology operator='dilate' radius", "feMorphology operator='erode' radius"}) {
            var nodes = SvgParser.parse(("<svg><filter id='v'><%s='0 3'/></filter>"
                    + "<filter id='h'><%s='3 0'/></filter></svg>").formatted(primitive, primitive)).root().index();
            var vertical = SvgFilter.apply(nodes.get("v"), source, new Rectangle2D.Double(0, 0, w, h), 1);
            var horizontal = SvgFilter.apply(nodes.get("h"), transposed, new Rectangle2D.Double(0, 0, h, w), 1);
            boolean changed = false;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int value = vertical.getRGB(x, y);
                    check(value == horizontal.getRGB(y, x), primitive);
                    changed |= value != source.getRGB(x, y);
                }
            }
            check(changed, primitive);
        }
    }

    private static void fractionalFilterOffsets() {
        String shifted = """
                <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100">
                  <feOffset %s/>
                </filter>
                <rect x="10" y="10" width="40" height="40" fill="red" filter="url(#f)"/>""";
        var half = renderSquare(shifted.formatted("dx='.5'"));
        pixel(half, 10, 20, 0x80ff0000);
        pixel(half, 11, 20, 0xffff0000);
        pixel(half, 50, 20, 0xffff0000);
        pixel(half, 51, 20, 0);
        var diagonal = renderSquare(shifted.formatted("dx='-.5' dy='.5'"));
        pixel(diagonal, 9, 10, 0);
        pixel(diagonal, 10, 10, 0x80ff0000);
        pixel(diagonal, 49, 10, 0x40ff0000);
        pixel(diagonal, 49, 15, 0x80ff0000);
        pixel(renderSquare(shifted.formatted("dx='-1'")), 9, 10, 0xffff0000);
        pixel(renderSquare(shifted.formatted("dx='-1e30'")), 10, 20, 0);
        var edge = renderSquare(shifted.formatted("dx='-49.5' dy='-49.5'"));
        pixel(edge, 0, 0, 0x40ff0000);
        pixel(edge, 1, 0, 0);
        var colors = renderSquare("""
                <filter id="f"><feOffset dx=".5"/></filter>
                <g filter="url(#f)">
                  <rect x="10" y="10" width="20" height="20" fill="red"/>
                  <rect x="30" y="10" width="20" height="20" fill="blue" fill-opacity=".5"/>
                </g>""");
        // 偏移只对输入外沿应用覆盖率，内部颜色交界不应混成紫色。
        pixel(colors, 30, 20, 0xffff0000);
        pixel(colors, 31, 20, 0x800000ff);
    }

    private static void filterPresentationStyles() {
        String flood = """
                <svg viewBox="0 0 20 10">
                  <style>.f {flood-color:red;flood-opacity:.5}</style>
                  <filter id="f"><feFlood class="f" flood-color="blue"/></filter>
                  <rect width="20" height="10" fill="lime" filter="url(#f)" %s>%s</rect>
                </svg>""";
        pixel(render(flood.formatted("", "")), 10, 5, 0x80ff0000);
        pixel(render(flood.formatted("transform='scale(.8 1)'", "")), 10, 5, 0x80ff0000);

        String shadow = """
                <svg viewBox="0 0 20 10">
                  <style>.shadow {flood-color:currentColor; flood-opacity:var(--alpha) !important}</style>
                  <defs style="--alpha:50%;color:blue">
                    <filter id="s" x="0" y="0" width="300%" height="100%">
                      <feDropShadow class="shadow" dx="8" dy="0" stdDeviation="0" style="flood-opacity:1"/>
                    </filter>
                  </defs>
                  <rect width="5" height="10" fill="red" style="--alpha:1;color:lime" filter="url(#s)"/>
                </svg>""";
        var image = render(shadow);
        pixel(image, 2, 5, 0xffff0000);
        pixel(image, 10, 5, 0x800000ff);

        var animated = SvgParser.parse(flood.formatted("opacity='.5'",
                "<animate attributeName='opacity' to='1' dur='1s'/>"));
        var scene = SvgScene.compile(animated, 20, 10);
        check(scene != null && scene.layers().size() == 1, "滤镜图层保留 GPU 透明度动画");
        var texture = scene.layers().getFirst().texture(0);
        pixel(texture, texture.getWidth() / 2, texture.getHeight() / 2, 0x80ff0000);
    }

    private static void animatedFilterPrimitives() {
        var offset = SvgParser.parse("""
                <svg viewBox="0 0 120 20">
                  <g display="none">
                    <filter id="move" filterUnits="userSpaceOnUse" x="0" y="0" width="120" height="20">
                      <feOffset dx="0"><animate attributeName="dx" from="0" to="80" dur="1s" fill="freeze"/></feOffset>
                    </filter>
                  </g>
                  <g opacity=".5"><rect x="10" width="20" height="20" fill="red" filter="url(#move)"/></g>
                  <g opacity=".5"><rect width="5" height="5" fill="blue"/></g>
                </svg>""");
        pixel(SvgRenderer.render(offset, 120, 20, 1000, false, false), 100, 10, 0x80ff0000);
        pixel(SvgRenderer.render(offset, 120, 20, 1000, false, true), 20, 10, 0x80ff0000);
        var playback = new SvgRenderer.Playback(offset, 120, 20);
        pixel(playback.frame(0), 20, 10, 0x80ff0000);
        pixel(playback.frame(500), 60, 10, 0x80ff0000);
        var end = playback.frame(1000);
        pixel(end, 20, 10, 0);
        pixel(end, 100, 10, 0x80ff0000);
        check(playback.cachedPixels() == 2 * 120 * 20, "只缓存与动态滤镜无关的静态组");
        check(SvgScene.compile(offset, 120, 20) == null, "隐藏组内的动态滤镜不能固化到 GPU 静态纹理");

        var flood = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <filter id="color" primitiveUnits="objectBoundingBox" x="0" y="0" width="100%" height="100%">
                    <feFlood flood-color="red" width="100%">
                      <animate attributeName="flood-color" to="blue" dur="1s" fill="freeze"/>
                      <animate attributeName="flood-opacity" to="0" dur="1s" fill="freeze"/>
                      <animate attributeName="width" from="100%" to="0%" dur="1s" fill="freeze"/>
                    </feFlood>
                  </filter>
                  <rect width="100" height="20" transform="scale(.8 1)" filter="url(#color)"/>
                </svg>""");
        var middle = SvgRenderer.render(flood, 100, 20, 500, false, false);
        pixel(middle, 20, 10, 0x80800080);
        pixel(middle, 60, 10, 0);
        var mixedUnits = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <filter id="g" primitiveUnits="objectBoundingBox" x="0" y="0" width="100%" height="100%">
                    <feFlood flood-color="red">
                      <animate attributeName="width" from="20%" to="0" dur="1s"/>
                      <animate attributeName="flood-opacity" to="0%" dur="1s"/>
                    </feFlood>
                  </filter>
                  <rect width="40" height="20" filter="url(#g)"/>
                </svg>""");
        pixel(SvgRenderer.render(mixedUnits, 100, 20, 250, false, false), 10, 5, 0);
        pixel(SvgRenderer.render(mixedUnits, 100, 20, 500, false, false), 30, 5, 0xffff0000);

        var shared = SvgParser.parse("""
                <svg viewBox="0 0 120 20">
                  <filter id="shift" filterUnits="userSpaceOnUse" x="0" y="0" width="100%" height="100%">
                    <feOffset><animate attributeName="dx" to="60" begin=".5s" dur="1s" fill="freeze"/></feOffset>
                  </filter>
                  <g opacity=".5">
                    <rect width="6" height="10" fill="red" filter="url(#shift)"/>
                    <rect y="10" width="6" height="10" fill="red" filter="url(#shift)"/>
                    <svg x="80" width="40" height="20" viewBox="0 0 40 20">
                      <rect width="6" height="20" fill="blue" filter="url(#shift)"/>
                    </svg>
                  </g>
                </svg>""");
        var delayed = new SvgRenderer.Playback(shared, 120, 20);
        pixel(delayed.frame(0), 2, 5, 0x80ff0000);
        var shifted = delayed.frame(1000);
        pixel(shifted, 32, 5, 0x80ff0000);
        pixel(shifted, 32, 15, 0x80ff0000);
        pixel(shifted, 92, 10, 0);
        pixel(shifted, 112, 10, 0x800000ff);

        String blur = """
                <svg viewBox="0 0 100 50">
                  <filter id="blur" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="50">
                    <feGaussianBlur stdDeviation="%s">%s</feGaussianBlur>
                  </filter>
                  <rect x="40" y="15" width="20" height="20" fill="red" filter="url(#blur)"/>
                </svg>""";
        samePixels(blur.formatted("0", "<animate attributeName='stdDeviation' to='8 4' begin='-.25s' dur='1s'/>"),
                blur.formatted("2 1", ""), "双轴模糊半径分别插值");

        var matrix = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <filter id="mix">
                    <feColorMatrix values="1 0 0 0 0  0 1 0 0 0  0 0 1 0 0  0 0 0 1 0">
                      <animate attributeName="values" dur="1s" to="0 0 1 0 0  0 1 0 0 0  1 0 0 0 0  0 0 0 1 0"/>
                    </feColorMatrix>
                  </filter>
                  <rect width="20" height="10" fill="red" filter="url(#mix)"/>
                </svg>""");
        // 默认在线性空间各取一半红蓝分量，回写 sRGB 后两个通道均为 188。
        pixel(SvgRenderer.render(matrix, 20, 10, 500, false, false), 10, 5, 0xffbc00bc);
    }

    private static void filterRegionsAndPrimitives() {
        // 第一层超出滤镜区的像素不能在第二层通过偏移重新移入，空区域也不应露出原图。
        String cropped = """
                <svg viewBox="0 0 20 10">
                  <filter id="f" x="0" y="0" width="50%" height="100%">
                    <feFlood flood-color="red" result="red"/>
                    <feOffset in="red" dx="-5"/>
                  </filter>
                  <rect width="20" height="10" fill="blue" filter="url(#f)"/>
                </svg>""";
        BufferedImage shifted = render(cropped);
        pixel(shifted, 4, 5, 0xffff0000);
        pixel(shifted, 5, 5, 0);
        pixel(render(cropped.replace("50%", "0%")), 4, 5, 0);

        // 前置 <title/> 等零成本节点不能绕过 canStart() 滤镜预算检查。
        CompletableFuture.runAsync(() -> {
            String xml = "<svg viewBox='0 0 1024 1024'><defs><filter id='f'><title/><feGaussianBlur stdDeviation='1'/></filter></defs>"
                    + "<rect width='1024' height='1024' fill='red' filter='url(#f)'/>".repeat(60) + "</svg>";
            BufferedImage img = SvgRenderer.render(SvgParser.parse(xml), 1024, 1024);
            check((img.getRGB(512, 512) >>> 24) > 200, "含前置 title 的重复大尺寸滤镜仍受预算约束");
        }).orTimeout(3, TimeUnit.SECONDS).join();

        // 窄 objectBoundingBox 滤镜区域应按对象自身包围盒裁剪，而非按整张离屏缓冲比例裁剪。
        var narrowObb = SvgParser.parse("""
                <svg width="200" height="200" viewBox="0 0 200 200">
                  <defs><filter id="f" x="0%" y="0%" width="50%" height="100%"><feOffset/></filter></defs>
                  <rect x="110" y="50" width="80" height="100" fill="red" filter="url(#f)"/>
                </svg>""");
        BufferedImage narrowImg = SvgRenderer.render(narrowObb, 200, 200);
        pixel(narrowImg, 120, 100, 0xffff0000);
        pixel(narrowImg, 170, 100, 0);

        // 非零原点 viewBox 下的 userSpaceOnUse 滤镜区域应正确映射到缓冲坐标。
        var nonZeroVb = SvgParser.parse("""
                <svg width="200" height="200" viewBox="100 100 200 200">
                  <defs><filter id="f" filterUnits="userSpaceOnUse" x="100" y="100" width="200" height="200">
                    <feGaussianBlur stdDeviation="1"/>
                  </filter></defs>
                  <rect x="120" y="120" width="60" height="60" fill="red" filter="url(#f)"/>
                </svg>""");
        pixel(SvgRenderer.render(nonZeroVb, 200, 200), 50, 50, 0xffff0000);

        // feDropShadow 默认 dx=2, dy=2, stdDeviation=2 应在默认滤镜区域内产生可见阴影。
        var dropShadow = SvgParser.parse("""
                <svg viewBox="0 0 50 50">
                  <defs><filter id="f"><feDropShadow flood-color="blue"/></filter></defs>
                  <rect x="10" y="10" width="20" height="20" fill="red" filter="url(#f)"/>
                </svg>""");
        int shadowPx = SvgRenderer.render(dropShadow, 50, 50).getRGB(31, 20);
        check((shadowPx >>> 24) > 30 && (shadowPx & 0xff) > 200, "feDropShadow 默认参数生成蓝色阴影");

        // flood-opacity="0" 的 feFlood 在 luminanceToAlpha 后不应泄漏 RGB 亮度。
        var zeroFlood = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <defs><filter id="f">
                    <feFlood flood-color="white" flood-opacity="0"/>
                    <feColorMatrix type="luminanceToAlpha"/>
                  </filter></defs>
                  <rect width="20" height="10" fill="red" filter="url(#f)"/>
                </svg>""");
        pixel(SvgRenderer.render(zeroFlood, 20, 10), 10, 5, 0);
    }

    private static void primitiveSubregions() {
        String template = """
                <svg viewBox="0 0 100 100">
                  <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100" %s>
                    <feFlood flood-color="red" %s result="left"/>%s
                  </filter>
                  <rect x="20" y="10" width="60" height="80" fill="blue" filter="url(#f)"/>
                </svg>""";
        String left = "x='0' y='0' width='50' height='100'";
        String flood = template.formatted("", left, "");
        BufferedImage half = SvgRenderer.render(SvgParser.parse(flood), 100, 100);
        pixel(half, 25, 50, 0xffff0000);
        pixel(half, 75, 50, 0);

        // 命名结果与隐式的前一图元结果都必须已经裁剪。
        for (String input : new String[]{"", "in='left'"}) {
            String shifted = template.formatted("", left, "<feOffset " + input + " dx='-25'/>");
            BufferedImage result = SvgRenderer.render(SvgParser.parse(shifted), 100, 100);
            pixel(result, 24, 50, 0xffff0000);
            pixel(result, 25, 50, 0);
            String moveRight = shifted.replace("dx='-25'", "dx='25'");
            pixel(SvgRenderer.render(SvgParser.parse(moveRight), 100, 100), 60, 50, 0);
            String override = moveRight.replace("dx='25'", "dx='25' x='15'");
            BufferedImage extended = SvgRenderer.render(SvgParser.parse(override), 100, 100);
            pixel(extended, 64, 50, 0xffff0000);
            pixel(extended, 65, 50, 0);
        }

        String right = "<feFlood x='60' width='20' height='100' flood-color='lime' result='right'/>";
        for (String combine : List.of("<feComposite in='left' in2='right'/>", "<feBlend in='left' in2='right'/>",
                "<feMerge><feMergeNode in='left'/><feMergeNode in='right'/></feMerge>")) {
            String merged = template.formatted("", left, right + combine + "<feOffset dx='10'/>");
            BufferedImage layers = SvgRenderer.render(SvgParser.parse(merged), 100, 100);
            pixel(layers, 55, 50, 0xffff0000);
            pixel(layers, 79, 50, 0xff00ff00);
            pixel(layers, 80, 50, 0);
        }
        // 标准输入不受之前命名图元的范围约束，无输入的 feFlood 也要重置缺省区域。
        String standard = template.formatted("", left, "<feOffset in='SourceGraphic' dx='10'/>");
        pixel(SvgRenderer.render(SvgParser.parse(standard), 100, 100), 85, 50, 0xff0000ff);
        String reset = template.formatted("", left, "<feFlood flood-color='lime'/>");
        pixel(SvgRenderer.render(SvgParser.parse(reset), 100, 100), 90, 50, 0xff00ff00);

        // filterUnits 与 primitiveUnits 独立，子区域按目标图形的原点和尺寸解析。
        String relative = template.formatted("primitiveUnits='objectBoundingBox'",
                "x='.25' y='25%' width='50%' height='.5'", "");
        BufferedImage box = SvgRenderer.render(SvgParser.parse(relative), 100, 100);
        pixel(box, 34, 50, 0);
        pixel(box, 35, 30, 0xffff0000);
        pixel(box, 64, 69, 0xffff0000);
        pixel(box, 65, 50, 0);
        pixel(box, 50, 70, 0);
        String exact = template.formatted("primitiveUnits='objectBoundingBox'", "x='0' width='70%'", "");
        BufferedImage precise = SvgRenderer.render(SvgParser.parse(exact), 100, 100);
        pixel(precise, 61, 50, 0xffff0000);
        pixel(precise, 62, 50, 0);

        // 默认图元单位下百分比以视口为基准，未指定的维度沿用滤镜区域。
        String partial = """
                <svg viewBox="0 0 20 10">
                  <filter id="f" x="0" y="0" width="1" height="1">
                    <feOffset width="50%"/>
                  </filter>
                  <rect x="4" y="2" width="12" height="6" fill="red" filter="url(#f)"/>
                </svg>""";
        pixel(render(partial), 13, 4, 0xffff0000);
        pixel(render(partial), 14, 4, 0);
        pixel(render(partial.replace("width=\"50%\"", "x='5.5' width='0'")), 5, 4, 0);

        // 即使图元范围更大也不能超出外层滤镜。
        String bounded = flood.replace("width=\"100\"", "width='30'");
        pixel(SvgRenderer.render(SvgParser.parse(bounded), 100, 100), 35, 50, 0);

        // 声明子区域的模糊合并不能走忽略图元裁剪的 GPU 光晕捷径。
        var glow = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <filter id="f"><feGaussianBlur stdDeviation="2" result="b"/>
                    <feMerge width="50%"><feMergeNode in="b"/><feMergeNode in="SourceGraphic"/></feMerge>
                  </filter>
                  <rect x="20" y="20" width="60" height="60" fill="red" filter="url(#f)">
                    <animateTransform attributeName='transform' type="translate" from="0" to="10" dur="1s"/>
                  </rect>
                </svg>""");
        SvgScene scene = SvgScene.compile(glow, 100, 100);
        check(scene != null && scene.layers().getFirst().sigma() == 0, "编译场景保留合并图元的子区域");
        BufferedImage sprite = scene.layers().getFirst().raster(0);
        pixel(sprite, sprite.getWidth() / 2, sprite.getHeight() / 2, 0xffff0000);
        pixel(sprite, sprite.getWidth() * 3 / 4, sprite.getHeight() / 2, 0);
    }

    private static void primitiveDistances() {
        String template = """
                <svg viewBox="0 0 100 50">
                  <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="50" %s>
                    %s
                  </filter>
                  <rect x="12" y="12" width="40" height="20" fill="red" filter="url(#f)"/>
                </svg>""";
        String relative = "primitiveUnits='objectBoundingBox'";
        String offset = template.formatted(relative, "<feOffset dx='.5' dy='-.25'/>");
        BufferedImage shifted = SvgRenderer.render(SvgParser.parse(offset), 100, 50);
        pixel(shifted, 31, 7, 0);
        pixel(shifted, 32, 7, 0xffff0000);
        pixel(shifted, 71, 26, 0xffff0000);
        pixel(shifted, 72, 26, 0);
        pixel(shifted, 32, 27, 0);
        samePixels(offset, template.formatted("", "<feOffset dx='20' dy='-5'/>"),
                "图元距离按对象宽高换算，不包含包围盒原点");
        samePixels(offset, template.formatted(relative, "<feOffset dx='50%' dy='-25%'/>"),
                "包围盒偏移的百分比与小数等价");

        // 先将单值标准差展开到两个轴，再分别乘对象宽高和实际栅格倍率。
        String scaled = template.replace("<rect ", "<rect transform='scale(.75 1.5)' ");
        samePixels(scaled.formatted(relative, "<feGaussianBlur stdDeviation='.1'/>"),
                scaled.formatted("", "<feGaussianBlur stdDeviation='4 2'/>"), "非方形对象的单值模糊");
        samePixels(scaled.formatted(relative, "<feDropShadow dx='.25' dy='.2' stdDeviation='.05 .15'/>"),
                scaled.formatted("", "<feDropShadow dx='10' dy='4' stdDeviation='2 3'/>"), "投影偏移和双轴模糊");
        String small = template.replace("width=\"40\" height=\"20\"", "width='6' height='3'");
        samePixels(small.formatted(relative, "<feDropShadow/>"),
                small.formatted("", "<feDropShadow dx='12' dy='6' stdDeviation='12 6'/>"), "投影默认值沿用图元单位");

        // 光晕着色器只支持两个方向相同的像素标准差。
        String glow = """
                <svg viewBox="0 0 100 50">
                  <filter id="f" primitiveUnits="objectBoundingBox" x="-1" y="-1" width="3" height="3">
                    <feGaussianBlur stdDeviation=".5" result="b"/>
                    <feMerge><feMergeNode in="b"/><feMergeNode in="SourceGraphic"/></feMerge>
                  </filter>
                  <rect x="20" y="10" width="8" height="%d" filter="url(#f)">
                    <animateTransform attributeName='transform' type="translate" from="0" to="10" dur="1s"/>
                  </rect>
                </svg>""";
        var square = SvgScene.compile(SvgParser.parse(glow.formatted(8)), 200, 100);
        check(square != null && square.layers().getFirst().sigma() == 8, "正方形对象的 GPU 光晕使用实际像素标准差");
        var rectangle = SvgScene.compile(SvgParser.parse(glow.formatted(4)), 100, 50);
        check(rectangle != null && rectangle.layers().getFirst().sigma() == 0
                && !rectangle.layers().getFirst().repaint(), "双轴光晕预绘入静态纹理，保留 GPU 变换");
        BufferedImage texture = rectangle.layers().getFirst().raster(0);
        check((texture.getRGB(texture.getWidth() / 2 - 9, texture.getHeight() / 2) >>> 24) > 0,
                "双轴模糊的预绘纹理在矩形左侧保留光晕");
    }

    private static void smilAndCssAnimationDetails() {
        // SMIL fill="freeze" 在动画结束后保持终值。
        var freeze = SvgParser.parse("""
                <svg viewBox="0 0 10 10">
                  <rect width="10" height="10" fill="red" opacity="0">
                    <animate attributeName="opacity" from="0" to="1" dur="1s" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(freeze, 10, 10, 1500, false, false), 5, 5, 0xffff0000);

        // SMIL calcMode="discrete" 默认按 i/n 均分，显式 keyTimes 不被覆盖为 1.0。
        var discrete = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <rect width="10" height="10">
                    <animate attributeName="fill" values="red;blue" calcMode="discrete" dur="2s" repeatCount="indefinite"/>
                  </rect>
                  <rect x="10" width="10" height="10">
                    <animate attributeName="fill" values="red;blue" keyTimes="0;0.25" calcMode="discrete" dur="2s" repeatCount="indefinite"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(discrete, 20, 10, 600, false, false), 5, 5, 0xffff0000);
        pixel(SvgRenderer.render(discrete, 20, 10, 1500, false, false), 5, 5, 0xff0000ff);
        pixel(SvgRenderer.render(discrete, 20, 10, 600, false, false), 15, 5, 0xff0000ff);

        // SMIL 负 begin 偏移与无 dur 的 <set>。
        var negAndSet = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <rect width="10" height="10" fill="red" opacity="0">
                    <animate attributeName="opacity" values="0;1;0" dur="2s" begin="-1s" repeatCount="indefinite"/>
                  </rect>
                  <rect x="10" width="10" height="10" fill="red">
                    <set attributeName="fill" to="blue" begin="0.5s"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(negAndSet, 20, 10, 0, false, false), 5, 5, 0xffff0000);
        pixel(SvgRenderer.render(negAndSet, 20, 10, 400, false, false), 15, 5, 0xffff0000);
        pixel(SvgRenderer.render(negAndSet, 20, 10, 5000, false, false), 15, 5, 0xff0000ff);

        // 多个 additive="sum" 的 <animateTransform> 正确叠加。
        var stacked = SvgParser.parse("""
                <svg viewBox="0 0 30 30">
                  <rect width="10" height="10" fill="red">
                    <animateTransform attributeName="transform" type="translate" from="0 0" to="10 0" dur="1s" fill="freeze" additive="sum"/>
                    <animateTransform attributeName="transform" type="translate" from="0 0" to="0 10" dur="1s" fill="freeze" additive="sum"/>
                  </rect>
                </svg>""");
        BufferedImage stackedImg = SvgRenderer.render(stacked, 30, 30, 1000, false, false);
        pixel(stackedImg, 5, 5, 0);
        pixel(stackedImg, 15, 15, 0xffff0000);

        // CSS animation-direction: alternate、fill-mode: forwards、缺省 0% 的 @keyframes 与 transform: none。
        var cssAlt = SvgParser.parse("""
                <svg viewBox="0 0 10 10">
                  <style>
                    @keyframes p { 0% { opacity: 0 } 100% { opacity: 1 } }
                    rect { animation: p 2s linear infinite alternate; }
                  </style>
                  <rect width="10" height="10" fill="red"/>
                </svg>""");
        check(cssAlt.animated(), "含 alternate 的 CSS 动画应被识别");
        int altMid = SvgRenderer.render(cssAlt, 10, 10, 2500, false, false).getRGB(5, 5) >>> 24;
        check(altMid >= 180 && altMid <= 200, "alternate 反向周期 t=2.5s 透明度约为 0.75，实测 " + altMid);

        var cssForwards = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <style>
                    @keyframes fadeOut { to { opacity: 0 } }
                    @keyframes slideIn { from { transform: none } to { transform: translateX(10px) } }
                    .a { animation: fadeOut 1s linear forwards; }
                    .b { animation: slideIn 1s linear forwards; }
                  </style>
                  <rect class="a" width="10" height="10" fill="red"/>
                  <rect class="b" width="10" height="10" fill="blue"/>
                </svg>""");
        BufferedImage cssHalf = SvgRenderer.render(cssForwards, 20, 10, 500, false, false);
        pixel(cssHalf, 2, 5, 0x80ff0000);
        pixel(cssHalf, 12, 5, 0xff0000ff);
        BufferedImage cssEnd = SvgRenderer.render(cssForwards, 20, 10, 2000, false, false);
        pixel(cssEnd, 2, 5, 0);
        pixel(cssEnd, 15, 5, 0xff0000ff);
    }

    private static void replaceTransformCompilation() {
        // 叶节点带静态 transform 与 additive="replace" 时，编译路径生效期内应替代局部变换并保留祖先变换，结束后恢复静态局部变换。
        var leafReplace = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <g transform="translate(5 0)">
                    <rect transform="translate(50 0)" width="10" height="10" fill="red">
                      <animateTransform attributeName="transform" type="translate"
                                        from="0 0" to="20 0" dur="1s" additive="replace"/>
                    </rect>
                  </g>
                </svg>""");
        SvgScene leafScene = SvgScene.compile(leafReplace, 100, 20);
        check(leafScene != null && leafScene.layers().size() == 1, "叶节点 replace 变换应可编译为单图层场景");
        SvgScene.Layer leafLayer = leafScene.layers().getFirst();
        Point2D leafCenter = new Point2D.Double(leafLayer.width() / 2.0, leafLayer.height() / 2.0);
        SvgScene.Frame leafFrame = leafScene.newFrame();

        // t=500ms 生效中：祖先 +5 与动画 +10 叠加，矩形位于 [15,25]，中心在 x=20。
        check(leafLayer.at(500).transform().transform(leafCenter, null).distance(20, 5) < 1e-3,
                "叶节点 replace 在 500ms 抑制静态 translate(50 0) 并保留祖先 translate(5 0)");
        leafFrame.begin(500);
        leafFrame.evaluate(leafLayer);
        check(leafFrame.transform().transform(leafCenter, null).distance(20, 5) < 1e-3,
                "叶节点 Frame 缓存求值在 500ms 与 at() 一致");
        BufferedImage leafSw500 = SvgRenderer.render(leafReplace, 100, 20, 500, false, false);
        pixel(leafSw500, 20, 5, 0xffff0000);
        pixel(leafSw500, 60, 5, 0);

        // t=1500ms 动画结束（未 freeze）：恢复静态 translate(50 0)，矩形位于 [55,65]，中心在 x=60。
        check(leafLayer.at(1500).transform().transform(leafCenter, null).distance(60, 5) < 1e-3,
                "叶节点 replace 动画结束后恢复静态 translate(50 0)");
        leafFrame.begin(1500);
        leafFrame.evaluate(leafLayer);
        check(leafFrame.transform().transform(leafCenter, null).distance(60, 5) < 1e-3,
                "叶节点 Frame 缓存求值在 1500ms 与 at() 一致");
        BufferedImage leafSw1500 = SvgRenderer.render(leafReplace, 100, 20, 1500, false, false);
        pixel(leafSw1500, 20, 5, 0);
        pixel(leafSw1500, 60, 5, 0xffff0000);

        // 容器 <g> 带延迟 begin 与 fill="freeze" 的 additive="replace"：未开始走静态、生效与冻结期替换静态，均保留祖先变换。
        var groupReplace = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <g transform="translate(5 0)">
                    <g transform="translate(50 0)">
                      <animateTransform attributeName="transform" type="translate"
                                        from="0 0" to="20 0" begin="0.2s" dur="1s" fill="freeze" additive="replace"/>
                      <rect width="10" height="10" fill="blue"/>
                    </g>
                  </g>
                </svg>""");
        SvgScene groupScene = SvgScene.compile(groupReplace, 100, 20);
        check(groupScene != null && groupScene.layers().size() == 1, "容器 replace 变换应可编译为单图层场景");
        SvgScene.Layer groupLayer = groupScene.layers().getFirst();
        Point2D groupCenter = new Point2D.Double(groupLayer.width() / 2.0, groupLayer.height() / 2.0);
        check(groupLayer.at(0).transform().transform(groupCenter, null).distance(60, 5) < 1e-3,
                "begin 之前使用静态 translate(50 0)");
        check(groupLayer.at(700).transform().transform(groupCenter, null).distance(20, 5) < 1e-3,
                "容器 replace 生效期替代局部变换并保留祖先变换");
        check(groupLayer.at(2000).transform().transform(groupCenter, null).distance(30, 5) < 1e-3,
                "容器 replace + fill='freeze' 冻结期继续抑制静态局部变换");

        // 省略 additive 时默认按 replace 替换静态局部变换（软件与编译路径一致），仅显式 additive="sum" 才叠加。
        var omittedAdditive = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect transform="translate(50 0)" width="10" height="10" fill="red">
                    <animateTransform attributeName="transform" type="translate" from="0 0" to="20 0" dur="1s"/>
                  </rect>
                </svg>""");
        BufferedImage omittedSw = SvgRenderer.render(omittedAdditive, 100, 20, 500, false, false);
        pixel(omittedSw, 15, 5, 0xffff0000);
        pixel(omittedSw, 65, 5, 0);
        SvgScene omittedScene = SvgScene.compile(omittedAdditive, 100, 20);
        SvgScene.Layer omittedLayer = omittedScene.layers().getFirst();
        Point2D omittedCenter = new Point2D.Double(omittedLayer.width() / 2.0, omittedLayer.height() / 2.0);
        check(omittedLayer.at(500).transform().transform(omittedCenter, null).distance(15, 5) < 1e-3,
                "省略 additive 在编译路径默认按 replace 替代静态局部变换");

        var explicitSum = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <g transform="translate(50 0)">
                    <animateTransform attributeName="transform" type="translate"
                                      from="0 0" to="20 0" dur="1s" additive="sum"/>
                    <rect width="10" height="10" fill="lime"/>
                  </g>
                </svg>""");
        BufferedImage sumSw = SvgRenderer.render(explicitSum, 100, 20, 500, false, false);
        pixel(sumSw, 65, 5, 0xff00ff00);
        pixel(sumSw, 15, 5, 0);
        SvgScene sumScene = SvgScene.compile(explicitSum, 100, 20);
        SvgScene.Layer sumLayer = sumScene.layers().getFirst();
        Point2D sumCenter = new Point2D.Double(sumLayer.width() / 2.0, sumLayer.height() / 2.0);
        check(sumLayer.at(500).transform().transform(sumCenter, null).distance(65, 5) < 1e-3,
                "显式 additive='sum' 组合静态局部变换与动画变换");
    }

    private static void clipRuleEvenOdd() {
        // 两个同向嵌套正方形子路径：nonzero 实心填充中心，evenodd 掏空中心孔洞。
        String nestedSquares = "M0 0H20V20H0ZM5 5H15V15H5Z";
        var nonzero = SvgParser.parse("""
                <svg viewBox="0 0 20 20">
                  <defs><clipPath id="c"><path d="%s"/></clipPath></defs>
                  <rect width="20" height="20" fill="red" clip-path="url(#c)"/>
                </svg>""".formatted(nestedSquares));
        BufferedImage nonzeroImg = SvgRenderer.render(nonzero, 20, 20);
        pixel(nonzeroImg, 2, 10, 0xffff0000);
        pixel(nonzeroImg, 10, 10, 0xffff0000);

        var directEvenOdd = SvgParser.parse("""
                <svg viewBox="0 0 20 20">
                  <defs><clipPath id="c"><path d="%s" clip-rule="evenodd"/></clipPath></defs>
                  <rect width="20" height="20" fill="red" clip-path="url(#c)"/>
                </svg>""".formatted(nestedSquares));
        BufferedImage directImg = SvgRenderer.render(directEvenOdd, 20, 20);
        pixel(directImg, 2, 10, 0xffff0000);
        pixel(directImg, 10, 10, 0);

        // 从 clipPath / CSS / 祖先继承 clip-rule="evenodd"。
        var inheritedCss = SvgParser.parse("""
                <svg viewBox="0 0 20 20">
                  <style>#c { clip-rule: evenodd; }</style>
                  <defs><clipPath id="c"><path d="%s"/></clipPath></defs>
                  <rect width="20" height="20" fill="red" clip-path="url(#c)"/>
                </svg>""".formatted(nestedSquares));
        BufferedImage inheritedImg = SvgRenderer.render(inheritedCss, 20, 20);
        pixel(inheritedImg, 2, 10, 0xffff0000);
        pixel(inheritedImg, 10, 10, 0);

        // 通过 <use> 引用路径时，目标自身 clip-rule、从 clipPath/use 继承的 clip-rule 以及显式 nonzero 覆盖均生效，且不污染原路径缓存。
        var viaUse = SvgParser.parse("""
                <svg viewBox="0 0 80 20">
                  <defs>
                    <path id="plain" d="%s"/>
                    <path id="tagged" d="%s" clip-rule="evenodd"/>
                    <path id="forceNz" d="%s" clip-rule="nonzero"/>
                    <clipPath id="fromTarget"><use href="#tagged"/></clipPath>
                    <clipPath id="fromParent" clip-rule="evenodd"><use href="#plain"/></clipPath>
                    <clipPath id="overrideNz" clip-rule="evenodd"><use href="#forceNz"/></clipPath>
                  </defs>
                  <rect width="20" height="20" fill="red" clip-path="url(#fromTarget)"/>
                  <g transform="translate(20 0)"><rect width="20" height="20" fill="blue" clip-path="url(#fromParent)"/></g>
                  <g transform="translate(40 0)"><rect width="20" height="20" fill="lime" clip-path="url(#overrideNz)"/></g>
                  <g transform="translate(60 0)"><use href="#plain" fill="red"/></g>
                </svg>""".formatted(nestedSquares, nestedSquares, nestedSquares));
        BufferedImage useImg = SvgRenderer.render(viaUse, 80, 20);
        pixel(useImg, 2, 10, 0xffff0000);
        pixel(useImg, 10, 10, 0);
        pixel(useImg, 22, 10, 0xff0000ff);
        pixel(useImg, 30, 10, 0);
        pixel(useImg, 42, 10, 0xff00ff00);
        pixel(useImg, 50, 10, 0xff00ff00);
        pixel(useImg, 70, 10, 0xffff0000);

        // GPU 编译路径面对 evenodd 孔洞裁剪时不得误判为实心矩形裁剪，生成的蒙版中心保持透明。
        var gpuDonut = SvgParser.parse("""
                <svg viewBox="0 0 20 20">
                  <defs><clipPath id="c" clip-rule="evenodd"><path d="%s"/></clipPath></defs>
                  <g clip-path="url(#c)">
                    <rect width="20" height="20" fill="red">
                      <animateTransform attributeName="transform" type="translate" from="0 0" to="2 0" dur="1s"/>
                    </rect>
                  </g>
                </svg>""".formatted(nestedSquares));
        SvgScene donutScene = SvgScene.compile(gpuDonut, 20, 20);
        check(donutScene != null && donutScene.layers().size() == 1, "evenodd 孔洞裁剪的动画矩形走蒙版裁剪图层");
        BufferedImage donutMask = donutScene.layers().getFirst().mask();
        check(donutMask != null, "孔洞裁剪必须生成 svg_clip 蒙版而非实心矩形裁剪");
        pixel(donutMask, donutMask.getWidth() / 2, donutMask.getHeight() / 2, 0);
        pixel(donutMask, 3, donutMask.getHeight() / 2, 0xffffffff);
    }

    private static void shapeOpacityAndFilterMaskOrder() {
        // 同时含填充与描边的半透明图形应先合并填充与描边再应用元素 opacity，与外包 <g opacity='.5'> 逐像素一致。
        var directShape = SvgParser.parse("""
                <svg viewBox="0 0 40 40">
                  <rect x="10" y="10" width="20" height="20" fill="red" stroke="blue" stroke-width="6" opacity=".5"/>
                </svg>""");
        var groupedShape = SvgParser.parse("""
                <svg viewBox="0 0 40 40">
                  <g opacity=".5">
                    <rect x="10" y="10" width="20" height="20" fill="red" stroke="blue" stroke-width="6"/>
                  </g>
                </svg>""");
        BufferedImage directImg = SvgRenderer.render(directShape, 40, 40);
        BufferedImage groupImg = SvgRenderer.render(groupedShape, 40, 40);
        pixel(directImg, 20, 20, 0x80ff0000);
        pixel(directImg, 10, 20, 0x800000ff);
        check(Arrays.equals(directImg.getRGB(0, 0, 40, 40, null, 0, 40),
                groupImg.getRGB(0, 0, 40, 40, null, 0, 40)), "填充描边重叠区与组透明度逐像素一致");

        // pattern 图案内部的填充+描边半透明图形同样应先合并再应用元素 opacity。
        var patternShape = SvgParser.parse("""
                <svg viewBox="0 0 40 40">
                  <defs>
                    <pattern id="p" width="40" height="40" patternUnits="userSpaceOnUse">
                      <rect x="10" y="10" width="20" height="20" fill="red" stroke="blue" stroke-width="6" opacity=".5"/>
                    </pattern>
                  </defs>
                  <rect width="40" height="40" fill="url(#p)"/>
                </svg>""");
        pixel(SvgRenderer.render(patternShape, 40, 40), 10, 20, 0x800000ff);

        // 同时声明 filter 与 mask 时必须先执行滤镜再应用蒙版：模糊不能扩散回蒙版之外。
        var blurAndMask = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <filter id="b"><feGaussianBlur stdDeviation="5"/></filter>
                    <mask id="m"><rect width="50" height="100" fill="white"/></mask>
                  </defs>
                  <rect width="100" height="100" fill="red" filter="url(#b)" mask="url(#m)"/>
                </svg>""");
        var outerMaskBlur = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <filter id="b"><feGaussianBlur stdDeviation="5"/></filter>
                    <mask id="m"><rect width="50" height="100" fill="white"/></mask>
                  </defs>
                  <g mask="url(#m)"><rect width="100" height="100" fill="red" filter="url(#b)"/></g>
                </svg>""");
        BufferedImage bmImg = SvgRenderer.render(blurAndMask, 100, 100);
        BufferedImage omImg = SvgRenderer.render(outerMaskBlur, 100, 100);
        pixel(bmImg, 25, 50, 0xffff0000);
        pixel(bmImg, 52, 50, 0);
        check(Arrays.equals(bmImg.getRGB(0, 0, 100, 100, null, 0, 100),
                omImg.getRGB(0, 0, 100, 100, null, 0, 100)), "同元素 filter+mask 与外层 mask 包裹滤镜逐像素一致");

        // 位于离屏组内的模糊可能直接返回预乘缓冲，半透明蒙版不应使颜色变亮。
        BufferedImage nested = render("""
                <svg viewBox="0 0 20 10">
                  <filter id="b"><feGaussianBlur stdDeviation=".5"/></filter>
                  <mask id="m"><rect width="20" height="10" fill="white" opacity=".5"/></mask>
                  <g opacity=".5">
                    <rect width="20" height="10" fill="#404040" filter="url(#b)" mask="url(#m)"/>
                  </g>
                </svg>""");
        pixel(nested, 10, 5, 0x40404040);

        // feFlood + mask + opacity=".5"：flood 结果受蒙版裁剪后再整体应用元素透明度。
        var floodAndMask = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <filter id="fl"><feFlood flood-color="lime"/></filter>
                    <mask id="m"><rect width="50" height="100" fill="white"/></mask>
                  </defs>
                  <rect width="100" height="100" fill="red" filter="url(#fl)" mask="url(#m)" opacity=".5"/>
                </svg>""");
        BufferedImage fmImg = SvgRenderer.render(floodAndMask, 100, 100);
        pixel(fmImg, 25, 50, 0x8000ff00);
        pixel(fmImg, 75, 50, 0);
    }

    private static void filterClipAndTransformSpace() {
        // 裁剪路径不能在滤镜执行前裁掉源图形：x=60 宽 20 的矩形经 feOffset dx='-30' 移入 x=0..50 裁剪区后应在 (35,30) 可见。
        var clipAfterFilter = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <clipPath id="left50"><rect x="0" y="0" width="50" height="100"/></clipPath>
                    <clipPath id="left40"><rect x="0" y="0" width="40" height="100"/></clipPath>
                    <filter id="shift" x="-200%" y="-50%" width="400%" height="200%">
                      <feOffset dx="-30" dy="0"/>
                    </filter>
                  </defs>
                  <rect x="60" y="20" width="20" height="20" fill="red" filter="url(#shift)" clip-path="url(#left50)"/>
                </svg>""");
        BufferedImage clipImg = SvgRenderer.render(clipAfterFilter, 100, 100);
        pixel(clipImg, 35, 30, 0xffff0000);
        pixel(clipImg, 65, 30, 0);

        // 更窄的裁剪区应只保留移入裁剪区内的部分，截断超出裁剪边界的偏移结果。
        var tightClip = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <clipPath id="left40"><rect x="0" y="0" width="40" height="100"/></clipPath>
                    <filter id="shift" x="-200%" y="-50%" width="400%" height="200%">
                      <feOffset dx="-30" dy="0"/>
                    </filter>
                  </defs>
                  <g clip-path="url(#left40)">
                    <rect x="60" y="20" width="20" height="20" fill="red" filter="url(#shift)"/>
                  </g>
                </svg>""");
        BufferedImage tightImg = SvgRenderer.render(tightClip, 100, 100);
        pixel(tightImg, 35, 30, 0xffff0000);
        pixel(tightImg, 45, 30, 0);

        // 旋转 90 度下的 feOffset dx='10' 必须沿元素局部 X 轴（即旋转后的向下方向）偏移，而非设备右向。
        var rotatedFilter = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <filter id="off" x="-50%" y="-50%" width="200%" height="200%">
                      <feOffset dx="10" dy="0"/>
                    </filter>
                  </defs>
                  <rect x="20" y="20" width="20" height="20" fill="red" transform="rotate(90 50 50)" filter="url(#off)"/>
                </svg>""");
        BufferedImage rotImg = SvgRenderer.render(rotatedFilter, 100, 100);
        pixel(rotImg, 70, 45, 0xffff0000);
        pixel(rotImg, 85, 25, 0);

        // 非等比缩放 scale(2, 0.5) 下的 feOffset(10, 10) 应映射为设备偏移 (20, 5)。
        var nonuniformFilter = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <filter id="off" x="-50%" y="-50%" width="300%" height="300%">
                      <feOffset dx="10" dy="10"/>
                    </filter>
                  </defs>
                  <rect x="10" y="10" width="10" height="10" fill="blue" transform="scale(2 0.5)" filter="url(#off)"/>
                </svg>""");
        BufferedImage nonUniImg = SvgRenderer.render(nonuniformFilter, 100, 100);
        pixel(nonUniImg, 50, 12, 0xff0000ff);
        pixel(nonUniImg, 30, 12, 0);
        pixel(nonUniImg, 50, 18, 0);

        // 旋转 + 滤镜 + 蒙版 + 裁剪 + 透明度同元素组合：先局部滤镜、再旋转、再蒙版、最后裁剪与透明度。
        var combined = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <filter id="off" x="-50%" y="-50%" width="200%" height="200%">
                      <feOffset dx="10" dy="0"/>
                    </filter>
                    <mask id="m"><rect x="30" y="20" width="10" height="20" fill="white"/></mask>
                    <clipPath id="c"><rect x="30" y="20" width="20" height="15"/></clipPath>
                  </defs>
                  <rect x="20" y="20" width="20" height="20" fill="red" opacity=".5"
                        transform="rotate(90 50 50)" filter="url(#off)" mask="url(#m)" clip-path="url(#c)"/>
                </svg>""");
        // 偏移后局部 [30..50, 20..40]，蒙版保留局部 [30..40, 20..40]，裁剪保留局部 [30..50, 20..35] -> 交集 [30..40, 20..35]
        // 经 rotate(90 50 50): (u,v) -> (100-v, u) 落在设备 x=[65..80], y=[30..40]。
        BufferedImage combImg = SvgRenderer.render(combined, 100, 100);
        pixel(combImg, 72, 35, 0x80ff0000);
        pixel(combImg, 62, 35, 0);
        pixel(combImg, 72, 45, 0);
    }

    private static void textStrokes() {
        // fill='none' 且带可见描边的文字应绘制红色字形轮廓，不能整段消失。
        var strokeOnly = SvgParser.parse("""
                <svg viewBox="0 0 100 80">
                  <text x="5" y="60" font-size="40" fill="none" stroke="red" stroke-width="2">Hi</text>
                </svg>""");
        BufferedImage strokeOnlyImg = SvgRenderer.render(strokeOnly, 100, 80);
        int redStrokePixels = 0;
        for (int y = 0; y < 80; y++) {
            for (int x = 0; x < 100; x++) {
                int argb = strokeOnlyImg.getRGB(x, y);
                if ((argb >>> 24) > 180 && ((argb >> 16) & 255) > 220 && ((argb >> 8) & 255) < 30 && (argb & 255) < 30) {
                    redStrokePixels++;
                }
            }
        }
        check(redStrokePixels > 40, "fill='none' 描边文字应产生足够可见红色轮廓像素，实测 " + redStrokePixels);

        // 同时带填充与描边的文字应同时出现蓝色填充与红色描边。
        var fillAndStroke = SvgParser.parse("""
                <svg viewBox="0 0 100 80">
                  <text x="5" y="60" font-size="40" font-weight="bold" fill="blue" stroke="red" stroke-width="3">H</text>
                </svg>""");
        BufferedImage bothImg = SvgRenderer.render(fillAndStroke, 100, 80);
        int blueFill = 0, redOutline = 0;
        for (int y = 0; y < 80; y++) {
            for (int x = 0; x < 100; x++) {
                int argb = bothImg.getRGB(x, y);
                if ((argb >>> 24) > 200) {
                    int r = (argb >> 16) & 255, b = argb & 255;
                    if (b > 200 && r < 40) blueFill++;
                    if (r > 200 && b < 40) redOutline++;
                }
            }
        }
        check(blueFill > 10 && redOutline > 40, "填充加描边文字应同时保留填充与描边，实测 fill=" + blueFill + " stroke=" + redOutline);

        // 半透明填充+描边文字先合并字形填充与描边再应用元素 opacity，最大不透明度保持约 128 而非叠高到 192。
        var translucentBoth = SvgParser.parse("""
                <svg viewBox="0 0 100 80">
                  <text x="5" y="60" font-size="40" font-weight="bold" fill="blue" stroke="red" stroke-width="4" opacity=".5">H</text>
                </svg>""");
        int maxBothOp = maxAlpha(SvgRenderer.render(translucentBoth, 100, 80), 0, 0, 100, 80);
        check(maxBothOp >= 120 && maxBothOp <= 132, "半透明填充加描边文字最大透明度约 128，实测 " + maxBothOp);

        // stroke-opacity 与 stroke-width='0' 均独立生效。
        var halfStroke = SvgParser.parse("""
                <svg viewBox="0 0 100 80">
                  <text x="5" y="60" font-size="40" fill="none" stroke="red" stroke-width="3" stroke-opacity=".5">H</text>
                </svg>""");
        int maxStrokeOp = maxAlpha(SvgRenderer.render(halfStroke, 100, 80), 0, 0, 100, 80);
        check(maxStrokeOp >= 120 && maxStrokeOp <= 132, "文字 stroke-opacity='.5' 最大透明度约 128，实测 " + maxStrokeOp);

        var zeroStroke = SvgParser.parse("""
                <svg viewBox="0 0 100 80">
                  <text x="5" y="60" font-size="40" fill="none" stroke="red" stroke-width="0">H</text>
                </svg>""");
        check(maxAlpha(SvgRenderer.render(zeroStroke, 100, 80), 0, 0, 100, 80) == 0, "fill='none' 且 stroke-width='0' 不绘制描边");
    }

    private static void percentageStrokeAndAnimatedPatterns() {
        // 百分比 stroke-width 应按当前视口归一化对角线计算：200×200 视口下 10% 等价于 20。
        var swPct = SvgParser.parse("""
                <svg viewBox="0 0 200 200">
                  <line x1="20" y1="100" x2="180" y2="100" stroke="red" stroke-width="10%"/>
                </svg>""");
        var swAbs = SvgParser.parse("""
                <svg viewBox="0 0 200 200">
                  <line x1="20" y1="100" x2="180" y2="100" stroke="red" stroke-width="20"/>
                </svg>""");
        BufferedImage swPctImg = SvgRenderer.render(swPct, 200, 200);
        BufferedImage swAbsImg = SvgRenderer.render(swAbs, 200, 200);
        pixel(swPctImg, 100, 92, 0xffff0000);
        pixel(swPctImg, 100, 108, 0xffff0000);
        pixel(swPctImg, 100, 88, 0);
        check(swPctImg.getRGB(100, 92) == swAbsImg.getRGB(100, 92), "百分比描边宽度应与等价用户单位描边一致");

        // 百分比 stroke-dasharray 与 stroke-dashoffset 同样按当前视口归一化对角线解析。
        var dashPct = SvgParser.parse("""
                <svg viewBox="0 0 200 200">
                  <line x1="0" y1="100" x2="200" y2="100" stroke="red" stroke-width="10" stroke-dasharray="10% 10%"/>
                </svg>""");
        BufferedImage dashPctImg = SvgRenderer.render(dashPct, 200, 200);
        pixel(dashPctImg, 15, 100, 0xffff0000);
        pixel(dashPctImg, 25, 100, 0);

        var offPct = SvgParser.parse("""
                <svg viewBox="0 0 200 200">
                  <line x1="0" y1="100" x2="200" y2="100" stroke="red" stroke-width="10" stroke-dasharray="20 20" stroke-dashoffset="10%"/>
                </svg>""");
        BufferedImage offPctImg = SvgRenderer.render(offPct, 200, 200);
        pixel(offPctImg, 5, 100, 0);
        pixel(offPctImg, 25, 100, 0xffff0000);

        // GPU 编译图层边界须使用与软件一致的百分比描边外扩量，不能截断描边。
        var gpuSwPct = SvgParser.parse("""
                <svg viewBox="0 0 200 200">
                  <g>
                    <animateTransform attributeName="transform" type="translate" from="0 0" to="0 10" dur="1s"/>
                    <line x1="20" y1="100" x2="180" y2="100" stroke="red" stroke-width="10%" stroke-linecap="butt"/>
                  </g>
                </svg>""");
        var gpuSwAbs = SvgParser.parse("""
                <svg viewBox="0 0 200 200">
                  <g>
                    <animateTransform attributeName="transform" type="translate" from="0 0" to="0 10" dur="1s"/>
                    <line x1="20" y1="100" x2="180" y2="100" stroke="red" stroke-width="20" stroke-linecap="butt"/>
                  </g>
                </svg>""");
        SvgScene sPct = SvgScene.compile(gpuSwPct, 200, 200);
        SvgScene sAbs = SvgScene.compile(gpuSwAbs, 200, 200);
        check(sPct != null && sAbs != null && sPct.layers().getFirst().height() == sAbs.layers().getFirst().height(),
                "GPU 编译层百分比描边瓦片高度应与绝对宽度等价");

        // SMIL 与 CSS 百分比 stroke-width 动画均按当前视口对角线平滑插值。
        var smilSw = SvgParser.parse("""
                <svg viewBox="0 0 200 200">
                  <line x1="20" y1="100" x2="180" y2="100" stroke="red" stroke-width="5%">
                    <animate attributeName="stroke-width" from="5%" to="15%" dur="1s" fill="freeze"/>
                  </line>
                </svg>""");
        pixel(SvgRenderer.render(smilSw, 200, 200, 400, false, false), 100, 92, 0xffff0000);

        var cssSw = SvgParser.parse("""
                <svg viewBox="0 0 200 200">
                  <style>
                    @keyframes w { from { stroke-width: 10%; } to { stroke-width: 10%; } }
                    line { animation: w 1s linear forwards; }
                  </style>
                  <line x1="20" y1="100" x2="180" y2="100" stroke="red" stroke-width="2"/>
                </svg>""");
        pixel(SvgRenderer.render(cssSw, 200, 200, 500, false, false), 100, 92, 0xffff0000);

        // 用户空间图案中的动画子节点（SMIL 与 CSS）必须按当前播放时间采样，且支持百分比宽高。
        var animPat = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <pattern id="p" patternUnits="userSpaceOnUse" width="20%" height="20%">
                      <g>
                        <rect width="20" height="20" fill="red">
                          <animate attributeName="fill" from="red" to="blue" dur="1s" fill="freeze"/>
                        </rect>
                      </g>
                    </pattern>
                  </defs>
                  <rect width="100" height="100" fill="url(#p)"/>
                </svg>""");
        pixel(SvgRenderer.render(animPat, 100, 100, 0, false, false), 50, 50, 0xffff0000);
        pixel(SvgRenderer.render(animPat, 100, 100, 1000, false, false), 50, 50, 0xff0000ff);

        // Playback 缓存含动态图案的半透明组时不得冻结首帧。
        var pbPat = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <pattern id="p" patternUnits="userSpaceOnUse" width="20" height="20">
                      <rect width="20" height="20" fill="red">
                        <animate attributeName="fill" from="red" to="blue" dur="1s" fill="freeze"/>
                      </rect>
                    </pattern>
                  </defs>
                  <g opacity="0.8">
                    <rect width="100" height="100" fill="url(#p)"/>
                  </g>
                </svg>""");
        var playback = new SvgRenderer.Playback(pbPat, 100, 100);
        int f0 = playback.frame(0).getRGB(50, 50);
        int f1 = playback.frame(1000).getRGB(50, 50);
        check(((f0 >> 16) & 255) > 200 && (f0 & 255) < 20, "动态图案首帧应为红色");
        check((f1 & 255) > 200 && ((f1 >> 16) & 255) < 20, "Playback 不得缓存并冻结含动态图案的半透明组");

        // 隐藏组内定义的动画 pattern 或 mask 不能被 SvgScene 编译固化到静态瓦片。
        var hiddenPat = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <g display="none">
                    <pattern id="p" patternUnits="userSpaceOnUse" width="20" height="20">
                      <rect width="20" height="20" fill="red">
                        <animate attributeName="fill" from="red" to="blue" dur="1s" fill="freeze"/>
                      </rect>
                    </pattern>
                  </g>
                  <rect width="100" height="100" fill="url(#p)"/>
                </svg>""");
        check(SvgScene.compile(hiddenPat, 100, 100) == null, "隐藏组内的动画 pattern 应安全回退软件渲染");

        var hiddenMask = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <g display="none">
                    <mask id="m">
                      <rect width="100" height="100" fill="white">
                        <animate attributeName="fill" from="white" to="black" dur="1s" fill="freeze"/>
                      </rect>
                    </mask>
                  </g>
                  <rect width="100" height="100" fill="red" mask="url(#m)"/>
                </svg>""");
        check(SvgScene.compile(hiddenMask, 100, 100) == null, "隐藏组内的动画 mask 应安全回退软件渲染");

        // pattern 通过 href / xlink:href 继承缺省属性与最近子内容，支持逐级覆写、循环保护与动态引用失效。
        var inheritedPat = SvgParser.parse("""
                <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 80 20">
                  <defs>
                    <pattern id="base" patternUnits="userSpaceOnUse" width="10" height="10" viewBox="0 0 10 10">
                      <rect x="0" y="0" width="5" height="10" fill="red"/>
                    </pattern>
                    <pattern id="alias" href="#base"/>
                    <pattern id="scaled" xlink:href="#base" width="20" height="20"/>
                    <pattern id="shifted" href="#scaled" patternTransform="translate(5 0)"/>
                    <pattern id="ownChild" href="#base">
                      <rect x="0" y="0" width="10" height="10" fill="lime"/>
                    </pattern>
                    <pattern id="cycA" href="#cycB"/>
                    <pattern id="cycB" href="#cycA"/>
                  </defs>
                  <rect x="0" y="0" width="20" height="20" fill="url(#alias)"/>
                  <rect x="20" y="0" width="20" height="20" fill="url(#shifted)"/>
                  <rect x="40" y="0" width="20" height="20" fill="url(#ownChild)"/>
                  <rect x="60" y="0" width="20" height="20" fill="url(#cycA)"/>
                </svg>""");
        BufferedImage inhImg = SvgRenderer.render(inheritedPat, 80, 20);
        // alias 完整继承 base：每 10 像素左半红、右半透明。
        pixel(inhImg, 2, 10, 0xffff0000);
        pixel(inhImg, 7, 10, 0);
        // shifted 继承 viewBox 与子元素、从 scaled 继承 20×20 尺寸并叠加平移 +5：[25..35) 为红、[20..25) 透明。
        pixel(inhImg, 22, 10, 0);
        pixel(inhImg, 30, 10, 0xffff0000);
        // ownChild 自带图形子元素覆盖 base 的内容，同时继承 base 的尺寸与单位。
        pixel(inhImg, 50, 10, 0xff00ff00);
        // 循环引用安全终止，绘制透明。
        pixel(inhImg, 70, 10, 0);

        // 当前图案没有任何子元素时才继承基图案的动画内容，缓存半透明组不得固化首帧。
        String source = """
                <svg viewBox="0 0 40 40">
                  <defs>
                    <pattern id="base" patternUnits="userSpaceOnUse" width="20" height="20">
                      <rect width="10" height="20" fill="red">
                        <animate attributeName="fill" from="red" to="blue" dur="1s" fill="freeze"/>
                      </rect>
                    </pattern>
                    <pattern id="p" href="#base">%s</pattern>
                  </defs>
                  <g opacity="0.8">
                    <rect width="40" height="40" fill="url(#p)"/>
                  </g>
                </svg>""";
        var animInheritedPat = SvgParser.parse(source.formatted(""));
        var inhPlayback = new SvgRenderer.Playback(animInheritedPat, 40, 40);
        int inhF0 = inhPlayback.frame(0).getRGB(5, 20);
        int inhF1Left = inhPlayback.frame(1000).getRGB(5, 20);
        int inhF1Right = inhPlayback.frame(1000).getRGB(15, 20);
        check(((inhF0 >> 16) & 255) > 200 && (inhF0 & 255) < 20, "继承动画图案首帧左半应为红色");
        check((inhF1Right >>> 24) == 0, "继承动画图案右半应保持透明");
        check((inhF1Left & 255) > 200 && ((inhF1Left >> 16) & 255) < 20, "Playback 不得缓存并冻结通过 href 引用的动画图案");
        var local = SvgParser.parse(source.formatted("<animate attributeName='x' from='0' to='10' dur='1s'/>"));
        pixel(SvgRenderer.render(local, 40, 40, 500, false, false), 8, 10, 0);
    }

    private static void switchConditionalSelection() {
        // 无条件属性时，描述元素同样会成为被选中的第一个分支。
        var basic = SvgParser.parse("""
                <svg viewBox="0 0 20 20">
                  <switch>
                    <title>ignored metadata</title>
                    <rect width="20" height="20" fill="red"/>
                    <rect width="20" height="20" fill="blue"/>
                  </switch>
                </svg>""");
        pixel(SvgRenderer.render(basic, 20, 20), 10, 10, 0);

        // 条件处理属性同样过滤独立节点，已废弃的 requiredFeatures 不再阻止绘制。
        String currentLang = Locale.getDefault().toLanguageTag();
        var conditional = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <switch>
                    <rect x="0" width="20" height="20" fill="blue" requiredExtensions="http://example.com/ext"/>
                    <rect x="0" width="10" height="20" fill="red"/>
                  </switch>
                  <switch>
                    <rect x="20" width="20" height="20" fill="blue" requiredFeatures="http://www.w3.org/TR/SVG11/feature#Extensibility"/>
                    <rect x="20" width="10" height="20" fill="lime"/>
                  </switch>
                  <switch>
                    <rect x="40" width="20" height="20" fill="blue" systemLanguage="zz-INVALID"/>
                    <rect x="40" width="10" height="20" fill="yellow"/>
                  </switch>
                  <switch>
                    <rect x="60" width="20" height="20" fill="cyan" systemLanguage="%s"/>
                    <rect x="60" width="20" height="20" fill="blue"/>
                  </switch>
                  <rect x="80" width="20" height="20" fill="red" requiredExtensions="http://example.com/ext"/>
                </svg>""".formatted(currentLang));
        BufferedImage condImg = SvgRenderer.render(conditional, 100, 20);
        pixel(condImg, 5, 10, 0xffff0000);
        pixel(condImg, 15, 10, 0);
        pixel(condImg, 25, 10, 0xff0000ff);
        pixel(condImg, 35, 10, 0xff0000ff);
        pixel(condImg, 45, 10, 0xffffff00);
        pixel(condImg, 55, 10, 0);
        pixel(condImg, 70, 10, 0xff00ffff);
        pixel(condImg, 90, 10, 0);
        String languages = """
                <svg viewBox="0 0 20 10">
                  <rect width="10" height="10" fill="red" systemLanguage="zz, %s-x-svg"/>
                  <rect x="10" width="10" height="10" fill="blue" systemLanguage="%sxyz"/>
                </svg>""".formatted(currentLang.toUpperCase(Locale.ROOT), currentLang);
        var languageImage = render(languages);
        pixel(languageImage, 5, 5, 0xffff0000);
        pixel(languageImage, 15, 5, 0);

        // display='none' 不影响 <switch> 选择：首个满足条件的子元素即使隐藏，也不应穿透到后续备选分支。
        var hiddenFirst = SvgParser.parse("""
                <svg viewBox="0 0 20 20">
                  <switch>
                    <rect width="20" height="20" fill="red" display="none"/>
                    <rect width="20" height="20" fill="blue"/>
                  </switch>
                </svg>""");
        pixel(SvgRenderer.render(hiddenFirst, 20, 20), 10, 10, 0);

        // 测量（measure）、对象包围盒裁剪（objectBounds）与 GPU 子树编译均只计入选中的 <switch> 分支。
        var measureDoc = SvgParser.parse("""
                <svg>
                  <switch>
                    <rect x="0" y="0" width="20" height="20" fill="red"/>
                    <rect x="0" y="0" width="200" height="200" fill="blue"/>
                  </switch>
                </svg>""");
        var measured = SvgRenderer.measure(measureDoc);
        check(measured != null && Math.abs(measured.getWidth() - 20.0) < 0.01
                && Math.abs(measured.getHeight() - 20.0) < 0.01, "measure 应只计算 <switch> 选中分支，实测 " + measured);

        var obbClipDoc = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <clipPath id="half" clipPathUnits="objectBoundingBox">
                      <rect x="0" y="0" width="0.5" height="1"/>
                    </clipPath>
                  </defs>
                  <switch clip-path="url(#half)">
                    <rect x="0" y="0" width="40" height="40" fill="red"/>
                    <rect x="0" y="0" width="100" height="100" fill="blue"/>
                  </switch>
                </svg>""");
        BufferedImage obbImg = SvgRenderer.render(obbClipDoc, 100, 100);
        pixel(obbImg, 10, 20, 0xffff0000);
        pixel(obbImg, 30, 20, 0);

        var gpuSwitchStatic = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <g>
                    <animateTransform attributeName="transform" type="translate" from="0 0" to="10 0" dur="1s"/>
                    <switch>
                      <rect x="0" y="0" width="20" height="20" fill="red"/>
                      <rect x="0" y="0" width="80" height="80" fill="blue"/>
                    </switch>
                  </g>
                </svg>""");
        SvgScene staticScene = SvgScene.compile(gpuSwitchStatic, 100, 100);
        check(staticScene != null && staticScene.layers().size() == 1
                && staticScene.layers().getFirst().width() <= 30, "静态 <switch> 子树应按选中分支尺寸编译进 GPU 图层");

        var gpuSwitchAnim = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <switch>
                    <rect x="0" y="0" width="20" height="20" fill="red">
                      <animateTransform attributeName="transform" type="translate" from="0 0" to="10 0" dur="1s"/>
                    </rect>
                    <rect x="0" y="0" width="80" height="80" fill="blue"/>
                  </switch>
                </svg>""");
        SvgScene animScene = SvgScene.compile(gpuSwitchAnim, 100, 100);
        check(animScene != null && animScene.layers().size() == 1
                && animScene.layers().getFirst().width() <= 30, "含动画选中分支的 <switch> 应只编译选中分支");
    }

    private static void filterShadowAndSmilEdges() {
        // feDropShadow 全透明像素不得残留白色 RGB，避免下游 luminanceToAlpha 将背景变为不透明。
        var dropLum = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <filter id="f" filterUnits="userSpaceOnUse" x="0" y="0" width="100" height="100">
                      <feDropShadow dx="0" dy="0" stdDeviation="0" flood-color="white" flood-opacity="1"/>
                      <feColorMatrix type="luminanceToAlpha"/>
                    </filter>
                  </defs>
                  <rect x="40" y="40" width="20" height="20" fill="black" filter="url(#f)"/>
                </svg>""");
        pixel(SvgRenderer.render(dropLum, 100, 100), 5, 5, 0);

        // animateTransform 必须同时支持 from+by 与隐式叠加的独立 by（软件与 GPU 轨道一致）。
        var fromBy = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <rect x="0" y="40" width="20" height="20" fill="red">
                    <animateTransform attributeName="transform" type="translate" from="10 0" by="40 0" dur="1s" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(fromBy, 100, 100, 0, false, false), 20, 50, 0xffff0000);
        pixel(SvgRenderer.render(fromBy, 100, 100, 1000, false, false), 60, 50, 0xffff0000);
        SvgScene fromByScene = SvgScene.compile(fromBy, 100, 100);
        check(fromByScene != null, "animateTransform from+by 应支持 GPU 编译");
        Point2D pEnd = fromByScene.layers().getFirst().at(1000).transform().transform(new Point2D.Double(2, 2), null);
        check(Math.abs(pEnd.getX() - 50.0) < 1.0, "GPU 轨道 from+by 终值平移应为 50，实测 " + pEnd.getX());

        var byOnly = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <rect x="0" y="40" width="20" height="20" fill="red" transform="translate(10 0)">
                    <animateTransform attributeName="transform" type="translate" by="40 0" dur="1s" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(byOnly, 100, 100, 0, false, false), 20, 50, 0xffff0000);
        pixel(SvgRenderer.render(byOnly, 100, 100, 1000, false, false), 60, 50, 0xffff0000);
        SvgScene byOnlyScene = SvgScene.compile(byOnly, 100, 100);
        check(byOnlyScene != null, "animateTransform 独立 by 应支持 GPU 编译");
        Point2D pByEnd = byOnlyScene.layers().getFirst().at(1000).transform().transform(new Point2D.Double(2, 2), null);
        check(Math.abs(pByEnd.getX() - 50.0) < 1.0, "GPU 轨道独立 by 叠加基底终值应为 50，实测 " + pByEnd.getX());

        // SMIL calcMode='discrete' 使用 from/to 与 by 时必须遵守显式 keyTimes。
        var discFromTo = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <rect width="100" height="100" fill="red">
                    <animate attributeName="fill" from="red" to="blue" dur="1s" calcMode="discrete" keyTimes="0;0.2" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(discFromTo, 100, 100, 150, false, false), 50, 50, 0xffff0000);
        pixel(SvgRenderer.render(discFromTo, 100, 100, 300, false, false), 50, 50, 0xff0000ff);

        var discBy = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <rect x="0" y="40" width="20" height="20" fill="red">
                    <animate attributeName="x" from="0" by="50" dur="1s" calcMode="discrete" keyTimes="0;0.2" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(discBy, 100, 100, 150, false, false), 10, 50, 0xffff0000);
        pixel(SvgRenderer.render(discBy, 100, 100, 300, false, false), 60, 50, 0xffff0000);
    }

    private static void motionPaths() {
        String moving = """
                <svg viewBox="0 0 100 100">
                  <rect width="12" height="6" fill="red">%s</rect>
                </svg>""";
        String along = "<animateMotion path='M15 20H45V80H90' rotate='auto' dur='1s' fill='freeze' %s/>";
        var doc = SvgParser.parse(moving.formatted(along.formatted("")));
        check(doc.animated(), "路径运动应标记文档为动态");
        pixel(SvgRenderer.render(doc, 100, 100, 0, false, false), 25, 22, 0xffff0000);
        pixel(SvgRenderer.render(doc, 100, 100, 500, false, false), 42, 67, 0xffff0000);
        pixel(SvgRenderer.render(doc, 100, 100, 1100, false, false), 95, 83, 0xffff0000);
        var scene = SvgScene.compile(doc, 100, 100);
        check(scene != null && scene.layers().size() == 1 && !scene.layers().getFirst().repaint(),
                "沿路径平移和旋转应复用同一张静态纹理");
        var layer = scene.layers().getFirst();
        var center = new Point2D.Double(layer.width() / 2.0, layer.height() / 2.0);
        check(layer.at(500).transform().transform(center, null).distance(42, 63.5) < .01,
                "合成图层按弧长定位，并绕路径上的点旋转");
        var reversed = SvgParser.parse(moving.formatted(along.formatted(
                "calcMode='linear' keyPoints='0;1;0' keyTimes='0;.25;1'")));
        pixel(SvgRenderer.render(reversed, 100, 100, 500, false, false), 42, 90, 0xffff0000);
        var discrete = SvgParser.parse(moving.formatted(along.formatted("calcMode='discrete'")));
        pixel(SvgRenderer.render(discrete, 100, 100, 500, false, false), 55, 82, 0xffff0000);

        var referenced = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <animateMotion href="#box" path="M0 0V90" dur="1s"><mpath href="#route"/></animateMotion>
                  <rect id="box" width="12" height="6" fill="red" transform="scale(1.5)"/>
                  <defs><path id="route" transform="translate(0 40)" d="M10 20H50"/></defs>
                </svg>""");
        var playback = new SvgRenderer.Playback(referenced, 100, 100);
        pixel(playback.frame(0), 12, 25, 0xffff0000);
        var half = playback.frame(500);
        pixel(half, 12, 25, 0);
        pixel(half, 31, 25, 0xffff0000);
        pixel(half, 47, 25, 0xffff0000);
        check(SvgVectorPlan.compile(referenced, 100, 100, 500) != null, "前向引用的路径运动应支持矢量计划");

        var values = SvgParser.parse(moving.formatted("<animateMotion values='10 10;10 30;70 30' dur='1s'/>"));
        pixel(SvgRenderer.render(values, 100, 100, 500, false, false), 32, 32, 0xffff0000);
        var accumulated = SvgParser.parse(moving.formatted(
                "<animateMotion path='M5 15H35' accumulate='sum' repeatCount='2' dur='1s'/>"));
        pixel(SvgRenderer.render(accumulated, 100, 100, 1500, false, false), 57, 32, 0xffff0000);
        for (String bad : new String[]{"values='1 2;3'", "path='M5 5H60' keyPoints='0;1'", "path='bad'"}) {
            check(!SvgParser.parse(moving.formatted("<animateMotion dur='1s' " + bad + "/>")).animated(),
                    "错误路径或时间表不得触发反复重绘 " + bad);
        }
    }

    private static void animatedPaths() {
        String svg = "<svg viewBox='0 0 100 50'>%s</svg>";
        String path = "<path d='M5 5H35V25Z' fill='red' %s>%s</path>";
        String mid = "<path d='M25 15H55V35Z' fill='red' %s/>";
        String track = "<animate attributeName='d' to='m45 25h30v20z' dur='1s' begin='-.5s'/>";
        samePixels(svg.formatted(path.formatted("", track)), svg.formatted(mid.formatted("")),
                "相对和绝对命令在同一坐标系插值");
        String marker = "<marker id='m' markerUnits='userSpaceOnUse' refX='2' refY='2' markerWidth='4' markerHeight='4'>"
                + "<circle cx='2' cy='2' r='2' fill='blue'/></marker>";
        String stroke = "marker-mid='url(#m)' stroke='black' pathLength='25' stroke-dasharray='3 2'";
        samePixels(svg.formatted(marker + path.formatted(stroke, track)), svg.formatted(marker + mid.formatted(stroke)),
                "标记和虚线的测长随路径一起更新");
        String clip = "<clipPath id='c'>%s</clipPath><rect width='100' height='50' clip-path='url(#c)'/>";
        samePixels(svg.formatted(clip.formatted(path.formatted("", track))), svg.formatted(clip.formatted(mid.formatted(""))),
                "裁剪不能沿用首帧的路径");
        samePixels(svg.formatted("<polygon points='5 5 35 5 35 25'><animate attributeName='points' "
                        + "to='45 25 75 25 75 45 20' dur='1s' begin='-.5s'/></polygon>"),
                svg.formatted("<polygon points='25 15 55 15 55 35'/>"), "点列表只提交完整的坐标对");
        samePixels(svg.formatted("<path d='M5 5H35V25Z'><animate attributeName='d' "
                        + "to='M45 25L75 25 75 45Z' dur='1s' begin='-.5s'/></path>"),
                svg.formatted("<path d='M45 25L75 25 75 45Z'/>"), "不兼容的路径命令在中点离散切换");
        samePixels(svg.formatted("<style>@keyframes move{to{d:path('M45 25H75V45Z')}}"
                        + "path{animation:move 1s -.5s linear}</style>" + path.formatted("", "")),
                svg.formatted(mid.formatted("")), "CSS 路径从底层 d 属性起算");
        samePixels(svg.formatted("<style>path{d:path('M25 15H55V35Z')}</style>" + path.formatted("", track)),
                svg.formatted(mid.formatted("")), "样式表中的 d 覆盖 SMIL 展示属性");
        var doc = SvgParser.parse(svg.formatted(path.formatted("", track)));
        check(SvgVectorPlan.compile(doc, 100, 50, 0) != null, "路径动画可逐帧编译为 GPU 矢量计划");
        var playback = new SvgRenderer.Playback(doc, 100, 50);
        pixel(playback.frame(0), 45, 20, 0xffff0000);
        pixel(playback.frame(510), 45, 20, 0);
        pixel(playback.frame(0), 45, 20, 0xffff0000);
    }

    private static void animationTargets() {
        String rect = "<rect id='r' x='5' y='5' width='18' height='10' fill='red'/>";
        String move = "<animate href='#r' attributeName='x' from='5' to='65' dur='1s'/>";
        String use = "<use href='#r' y='20'/>";
        var doc = SvgParser.parse("<svg viewBox='0 0 100 50'>" + move + rect + use + "</svg>");
        var playback = new SvgRenderer.Playback(doc, 100, 50);
        pixel(playback.frame(0), 10, 10, 0xffff0000);
        var half = playback.frame(500);
        pixel(half, 10, 10, 0);
        pixel(half, 40, 10, 0xffff0000);
        pixel(half, 10, 30, 0xffff0000);
        pixel(half, 40, 30, 0);
        var group = SvgParser.parse("<svg viewBox='0 0 100 50'><defs><g id='a'>" + move + rect
                + "</g></defs><use href='#a' y='20'/></svg>");
        pixel(SvgRenderer.render(group, 100, 50, 500, false, false), 40, 30, 0xffff0000);
        var missing = SvgParser.parse("<svg>" + rect.replace("/>", ">" + move.replace("#r", "#missing") + "</rect>") + "</svg>");
        check(!missing.animated(), "未解析的引用不能改动父元素或触发持续重绘");
    }

    private static void smilKeyframes() {
        String xml = """
                <svg viewBox="0 0 100 20">
                  <rect width="10" height="20" fill="red">
                    <animate attributeName="x" dur="1s" %s/>
                  </rect>
                </svg>""";
        String spline = "calcMode='spline' keySplines='.25 .1 .25 1'";
        String[] modes = {
                "values='0;10;80%' calcMode='paced' keyTimes='0;.8;1'",
                "values='0;0;40;40;80' calcMode='paced'",
                "values='0;80' " + spline,
                "from='0' to='80' keyTimes='0;1' " + spline,
                "from='0' to='80' " + spline,
                "values='0;30;65;80' keyTimes='0;.5;.5;1'"
        };
        double[] expected = {40, 40, 64.192, 64.192, 40, 65};
        for (int i = 0; i < modes.length; i++) {
            var doc = SvgParser.parse(xml.formatted(modes[i]));
            var rect = doc.root().children().getFirst();
            var track = SvgAnimation.Track.compile(rect, rect.children().getFirst(), 100);
            check(track != null && Math.abs(track.value(500) - expected[i]) < .01, "动画时间表应一致 " + modes[i]);
            var frame = SvgRenderer.render(doc, 100, 20, 500, false, false);
            pixel(frame, (int) expected[i] - 1, 10, 0);
            pixel(frame, (int) expected[i] + 5, 10, 0xffff0000);
        }
        for (String invalid : new String[]{"calcMode='spline'", spline, "keyTimes='0;1'",
                "keyTimes='0;.1;.9'", "keyTimes='.2;.7;1'", "keyTimes='0;1.1;1'",
                "calcMode='spline' keySplines='0 0 1 2;0 0 1 1'"}) {
            var doc = SvgParser.parse(xml.formatted("values='0;50;75' " + invalid));
            check(!doc.animated(), "无效的关键帧不应触发持续重绘 " + invalid);
            pixel(SvgRenderer.render(doc, 100, 20, 500, false, false), 5, 10, 0xffff0000);
        }
        String transform = xml.replace("height=\"20\"", "height=\"10\"")
                .replace("<animate attributeName=\"x\"", "<animateTransform type='translate' attributeName='transform'");
        checkTranslation(transform.formatted("values='0;80' fill='freeze' calcMode='spline' keySplines='.25 1 .75 1'"),
                0, 70, 80);
        var color = SvgParser.parse(xml.replace("attributeName=\"x\"", "attributeName=\"fill\"")
                .formatted("values='#ff000000;#ff0000;#0000ff' calcMode='paced'"));
        pixel(SvgRenderer.render(color, 100, 20, 500, false, false), 5, 10, 0xff800080);
    }

    private static void smilEndTimes() {
        String xml = """
                <svg viewBox="0 0 100 20">
                  <rect width="10" height="20" fill="red">%s</rect>
                </svg>""";
        String move = "<animate attributeName='x' from='0' to='80' dur='2s' %s/>";
        var doc = SvgParser.parse(xml.formatted(move.formatted("end='1s' fill='freeze'")));
        var rect = doc.root().children().getFirst();
        var track = SvgAnimation.Track.compile(rect, rect.children().getFirst(), 100);
        for (int ms : new int[]{500, 1000, 1500, 3000}) {
            int x = ms < 1000 ? 20 : 40;
            pixel(SvgRenderer.render(doc, 100, 20, ms, false, false), x + 5, 10, 0xffff0000);
            check(track != null && Math.abs(track.value(ms) - x) < 1.e-6, "编译轨道应在显式终点冻结");
        }
        var remove = SvgParser.parse(xml.formatted(move.formatted("begin='500ms' end='.2s;1s;3s'")));
        pixel(SvgRenderer.render(remove, 100, 20, 750, false, false), 15, 10, 0xffff0000);
        pixel(SvgRenderer.render(remove, 100, 20, 1000, false, false), 5, 10, 0xffff0000);
        var set = SvgParser.parse(xml.formatted("<set attributeName='fill' to='blue' end='1s'/>"));
        pixel(SvgRenderer.render(set, 100, 20, 999, false, false), 5, 10, 0xff0000ff);
        pixel(SvgRenderer.render(set, 100, 20, 1000, false, false), 5, 10, 0xffff0000);
        var stopped = SvgParser.parse(xml.formatted(move.formatted("begin='1s' end='500ms' fill='freeze'")));
        pixel(SvgRenderer.render(stopped, 100, 20, 1500, false, false), 5, 10, 0xffff0000);
        var transform = SvgParser.parse(xml.formatted("""
                <animateTransform attributeName='transform' type="translate" from="0 0" to="40 0" dur=".1s" repeatCount="indefinite"
                                  end="00:00.3" fill="freeze"/>"""));
        var scene = SvgScene.compile(transform, 100, 20);
        check(scene != null && scene.layers().size() == 1, "有限终点的变换应能分层合成");
        var layer = scene.layers().getFirst();
        double start = layer.at(0).transform().getTranslateX();
        check(Math.abs(layer.at(301).transform().getTranslateX() - start - 40) < 1e-6,
                "终点位于整周期边界时应冻结在上一轮的末帧");
        pixel(SvgRenderer.render(transform, 100, 20, 301, false, false), 45, 10, 0xffff0000);
        for (String timing : new String[]{"repeatCount='indefinite' end='2.5s'", "repeatDur='2.5s' end='4s'",
                "repeatCount='2.5' end='4s'", "begin='-.5s' repeatCount='4' end='2s'"}) {
            var repeated = SvgParser.parse(xml.formatted("""
                    <animate attributeName="x" from="0" to="20" dur="1s" accumulate="sum" fill="freeze" %s/>
                    """.formatted(timing)));
            rect = repeated.root().children().getFirst();
            track = SvgAnimation.Track.compile(rect, rect.children().getFirst(), 100);
            check(track != null && Math.abs(track.value(5000) - 50) < 1.e-6, "冻结时保留累计偏移 " + timing);
            pixel(SvgRenderer.render(repeated, 100, 20, 5000, false, false), 55, 10, 0xffff0000);
        }
    }

    private static void cumulativeSmilAnimations() {
        // 1. 复现审查用例：软件路径在重复周期与冻结终点保留已完成轮次的累计偏移。
        var swAccum = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect x="0" y="5" width="10" height="10" fill="red">
                    <animate attributeName="x" from="0" to="20" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                </svg>""");
        int[][] expectedX = {{500, 10}, {1500, 30}, {2500, 50}, {3000, 60}, {4500, 60}};
        for (int[] pair : expectedX) {
            BufferedImage frame = SvgRenderer.render(swAccum, 100, 20, pair[0], false, false);
            int x = pair[1];
            pixel(frame, x + 5, 10, 0xffff0000);
            pixel(frame, x - 2, 10, 0);
            pixel(frame, x + 12, 10, 0);
        }

        // 2. GPU 局部重绘路径：轨道范围覆盖累计全包络，增量检测与瓦片光栅化均与软件路径一致。
        var gpuAccum = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect width="100" height="20" fill="black"/>
                  <rect x="0" y="5" width="10" height="10" fill="red">
                    <animate attributeName="x" from="0" to="20" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                </svg>""");
        SvgScene accumScene = SvgScene.compile(gpuAccum, 100, 20);
        check(accumScene != null && accumScene.layers().size() == 2, "有限重复的累计几何动画应支持 GPU 局部重绘");
        check(accumScene.needsUpdate(500, 1500) && accumScene.needsUpdate(1500, 2500)
                && accumScene.needsUpdate(2500, 3000) && !accumScene.needsUpdate(3000, 4500),
                "累计轨道应在跨周期时触发更新并在冻结后停止上传");
        SvgScene.Layer accumTile = accumScene.layers().getLast();
        check(accumTile.width() >= 70, "累计几何瓦片应覆盖全周期范围 [0, 70]，实测宽 " + accumTile.width());
        for (int[] pair : expectedX) {
            BufferedImage tileImg = accumTile.texture(pair[0]);
            Point2D p = accumTile.at(pair[0]).transform().transform(new Point2D.Double(0, 0), null);
            int localX = (int) Math.round(pair[1] + 5 - p.getX());
            int localY = (int) Math.round(10 - p.getY());
            pixel(tileImg, localX, localY, 0xffff0000);
        }

        // 3. 小数 repeatCount 冻结终点（2.5 轮 -> 2 * 20 + 10 = 50）。
        var frac = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect x="0" y="5" width="10" height="10" fill="red">
                    <animate attributeName="x" from="0" to="20" dur="1s" repeatCount="2.5" accumulate="sum" fill="freeze"/>
                  </rect>
                </svg>""");
        SvgNode fracRect = frac.root().children().getFirst();
        SvgAnimation.Track fracTrack = SvgAnimation.Track.compile(fracRect, fracRect.children().getFirst(), 100.0);
        check(fracTrack != null && Math.abs(fracTrack.value(2500) - 50.0) < 1e-6
                && Math.abs(fracTrack.value(5000) - 50.0) < 1e-6, "小数 repeatCount 冻结终点应保留已完成轮次");
        pixel(SvgRenderer.render(frac, 100, 20, 5000, false, false), 55, 10, 0xffff0000);
        pixel(SvgRenderer.render(frac, 100, 20, 5000, false, false), 15, 10, 0);

        // 4. animateTransform（translate、rotate、scale）的累计叠加在软件与 GPU 编译轨道保持一致。
        var trAccum = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect x="0" y="5" width="10" height="10" fill="red">
                    <animateTransform attributeName="transform" type="translate"
                                      from="0 0" to="20 0" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                </svg>""");
        SvgScene trScene = SvgScene.compile(trAccum, 100, 20);
        check(trScene != null && trScene.layers().size() == 1, "累计平移变换应保留 GPU 合成");
        SvgScene.Layer trLayer = trScene.layers().getFirst();
        Point2D trCenter = new Point2D.Double(trLayer.width() / 2.0, trLayer.height() / 2.0);
        SvgScene.Frame trFrame = trScene.newFrame();
        for (int[] pair : expectedX) {
            pixel(SvgRenderer.render(trAccum, 100, 20, pair[0], false, false), pair[1] + 5, 10, 0xffff0000);
            trFrame.begin(pair[0]);
            trFrame.evaluate(trLayer);
            check(trFrame.transform().transform(trCenter, null).distance(pair[1] + 5, 10) < 1e-3,
                    "GPU 累计平移在 " + pair[0] + "ms 应位于 x=" + (pair[1] + 5));
        }

        var rotAccum = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <g transform="translate(50 50)">
                    <rect x="15" y="-5" width="10" height="10" fill="red">
                      <animateTransform attributeName="transform" type="rotate"
                                        from="0" to="90" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                    </rect>
                  </g>
                </svg>""");
        // 冻结在 270°：(20, 0) 旋转 270° 后落到 (0, -20)，加上父平移 (50, 50) 后位于 (50, 30)。
        pixel(SvgRenderer.render(rotAccum, 100, 100, 4000, false, false), 50, 30, 0xffff0000);
        SvgScene rotScene = SvgScene.compile(rotAccum, 100, 100);
        check(rotScene != null, "累计旋转变换应保留 GPU 合成");
        SvgScene.Layer rotLayer = rotScene.layers().getFirst();
        Point2D rotCenter = new Point2D.Double(rotLayer.width() / 2.0, rotLayer.height() / 2.0);
        check(rotLayer.at(4000).transform().transform(rotCenter, null).distance(50, 30) < 1e-3,
                "GPU 累计旋转冻结在 270° 时应落于 (50, 30)");

        var scaleAccum = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect x="0" y="0" width="10" height="4" fill="red">
                    <animateTransform attributeName="transform" type="scale"
                                      from="1" to="1.5" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                </svg>""");
        SvgNode scaleRect = scaleAccum.root().children().getFirst();
        SvgAnimation.Track scaleTrack = SvgAnimation.Track.compile(scaleRect, scaleRect.children().getFirst(), Double.NaN);
        check(scaleTrack != null && Math.abs(scaleTrack.maxScale() - 4.5) < 1e-6,
                "有限累计缩放轨道的 maxScale 应包含全部轮次最大倍率 4.5");
        // t=4000ms 冻结倍率为 1.5 + 2*1.5 = 4.5，宽 45、高 18。
        pixel(SvgRenderer.render(scaleAccum, 100, 20, 4000, false, false), 42, 15, 0xffff0000);
        pixel(SvgRenderer.render(scaleAccum, 100, 20, 4000, false, false), 48, 15, 0);

        // 5. values 列表、additive+accumulate、独立 by+accumulate、透明度、颜色，以及 to-only 忽略 accumulate。
        var valuesAndAdditive = SvgParser.parse("""
                <svg viewBox="0 0 100 30">
                  <rect width="100" height="30" fill="black"/>
                  <rect x="0" y="0" width="10" height="8" fill="red">
                    <animate attributeName="x" values="0;30;20" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                  <rect x="10" y="10" width="10" height="8" fill="lime">
                    <animate attributeName="x" from="0" to="20" dur="1s" repeatCount="3"
                             additive="sum" accumulate="sum" fill="freeze"/>
                  </rect>
                  <rect x="10" y="20" width="10" height="8" fill="blue">
                    <animate attributeName="x" by="20" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                </svg>""");
        BufferedImage mid = SvgRenderer.render(valuesAndAdditive, 100, 30, 1500, false, false);
        pixel(mid, 55, 4, 0xffff0000);  // values: 30 + 1*20 = 50
        pixel(mid, 45, 14, 0xff00ff00); // additive+accumulate: 10 + (10 + 1*20) = 40
        pixel(mid, 45, 24, 0xff0000ff); // by-only+accumulate: 10 + (10 + 1*20) = 40（基底不重复累加）
        BufferedImage frozen = SvgRenderer.render(valuesAndAdditive, 100, 30, 4000, false, false);
        pixel(frozen, 65, 4, 0xffff0000);  // 20 + 2*20 = 60
        pixel(frozen, 75, 14, 0xff00ff00); // 10 + 60 = 70
        pixel(frozen, 75, 24, 0xff0000ff); // 10 + 60 = 70
        SvgScene vaScene = SvgScene.compile(valuesAndAdditive, 100, 30);
        check(vaScene != null && vaScene.layers().size() == 4, "additive 与独立 by 的累计几何动画均支持 GPU 局部重绘");
        check(vaScene.layers().get(2).width() >= 70 && vaScene.layers().get(3).width() >= 70,
                "additive 与独立 by 的瓦片包络应覆盖完整累计范围");

        var toOnly = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect x="0" y="5" width="10" height="10" fill="red">
                    <animate attributeName="x" to="20" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(toOnly, 100, 20, 1500, false, false), 15, 10, 0xffff0000);
        pixel(SvgRenderer.render(toOnly, 100, 20, 4000, false, false), 25, 10, 0xffff0000);
        pixel(SvgRenderer.render(toOnly, 100, 20, 4000, false, false), 65, 10, 0);

        var opAndColor = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <rect width="10" height="10" fill="red">
                    <animate attributeName="opacity" from="0" to="0.3" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                  <rect x="10" width="10" height="10" fill="#000000">
                    <animate attributeName="fill" from="#000000" to="#200000" dur="1s" repeatCount="3" accumulate="sum" fill="freeze"/>
                  </rect>
                </svg>""");
        pixel(SvgRenderer.render(opAndColor, 20, 10, 1500, false, false), 5, 5, 0x73ff0000); // round(0.45 * 255) = 115 = 0x73
        pixel(SvgRenderer.render(opAndColor, 20, 10, 4000, false, false), 5, 5, 0xe6ff0000); // round(0.90 * 255) = 230 = 0xe6
        pixel(SvgRenderer.render(opAndColor, 20, 10, 4000, false, false), 15, 5, 0xff600000);
        SvgNode opRect = opAndColor.root().children().getFirst();
        SvgAnimation.Track opTrack = SvgAnimation.Track.compile(opRect, opRect.children().getFirst(), 1.0);
        check(opTrack != null && Math.abs(opTrack.value(1500) - 0.45) < 1e-6
                && Math.abs(opTrack.value(4000) - 0.90) < 1e-6, "透明度编译轨道应正确累计");

        // 6. 无限重复累计动画的安全边界：无界几何重绘/缩放/错切回退软件，无限平移仍保持 GPU 合成。
        var infGeo = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect width="100" height="20" fill="black"/>
                  <rect x="0" y="5" width="10" height="10" fill="red">
                    <animate attributeName="x" from="0" to="20" dur="1s" repeatCount="indefinite" accumulate="sum"/>
                  </rect>
                </svg>""");
        check(SvgScene.compile(infGeo, 100, 20) == null, "无限累计的几何重绘无固定包络，应安全回退软件渲染");
        pixel(SvgRenderer.render(infGeo, 100, 20, 2500, false, false), 55, 10, 0xffff0000);

        var infScale = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect width="10" height="10" fill="red">
                    <animateTransform attributeName="transform" type="scale"
                                      from="1" to="1.5" dur="1s" repeatCount="indefinite" accumulate="sum"/>
                  </rect>
                </svg>""");
        check(SvgScene.compile(infScale, 100, 20) == null, "无限累计缩放应安全回退软件渲染");

        var infTranslate = SvgParser.parse("""
                <svg viewBox="0 0 100 20">
                  <rect x="0" y="5" width="10" height="10" fill="red">
                    <animateTransform attributeName="transform" type="translate"
                                      from="0 0" to="20 0" dur="1s" repeatCount="indefinite" accumulate="sum"/>
                  </rect>
                </svg>""");
        SvgScene infTrScene = SvgScene.compile(infTranslate, 100, 20);
        check(infTrScene != null, "无限累计平移不膨胀瓦片，应继续保留 GPU 合成");
        SvgScene.Layer infTrLayer = infTrScene.layers().getFirst();
        Point2D infCenter = new Point2D.Double(infTrLayer.width() / 2.0, infTrLayer.height() / 2.0);
        check(infTrLayer.at(2500).transform().transform(infCenter, null).distance(55, 10) < 1e-3,
                "无限累计平移在 2500ms 应位于 x=55");
    }

    private static void cssImportantKeywordsColorAndLetterSpacing() {
        // 1. CSS 动画不得覆盖层叠中胜出的 !important 声明（覆盖软件与 GPU 编译路径）。
        var impOpacity = SvgParser.parse("""
                <svg viewBox="0 0 20 10">
                  <style>
                    @keyframes fade { from { opacity: 0 } to { opacity: 1 } }
                    rect { opacity: 1 !important; animation: fade 1s linear }
                  </style>
                  <rect width="20" height="10" fill="red"/>
                </svg>""");
        pixel(SvgRenderer.render(impOpacity, 20, 10, 500, false, false), 10, 5, 0xffff0000);
        SvgScene impOpScene = SvgScene.compile(impOpacity, 20, 10);
        check(impOpScene != null && impOpScene.layers().size() == 1
                && Math.abs(impOpScene.layers().getFirst().at(500).opacity() - 1.0f) < 1e-6f,
                "GPU 编译路径应保留 opacity !important，不被 @keyframes 覆盖");

        // 同一个动画中仅部分属性带 !important：被锁定属性保持静态，其余属性仍正常播放。
        var partialImp = SvgParser.parse("""
                <svg viewBox="0 0 40 10">
                  <style>
                    @keyframes moveFade {
                      from { transform: translateX(0px); opacity: 0 }
                      to { transform: translateX(20px); opacity: 1 }
                    }
                    rect { opacity: 1 !important; animation: moveFade 1s linear }
                  </style>
                  <rect width="10" height="10" fill="red"/>
                </svg>""");
        BufferedImage partialImg = SvgRenderer.render(partialImp, 40, 10, 500, false, false);
        pixel(partialImg, 5, 5, 0);
        pixel(partialImg, 15, 5, 0xffff0000);
        SvgScene partialScene = SvgScene.compile(partialImp, 40, 10);
        check(partialScene != null && partialScene.layers().size() == 1, "部分属性被 !important 锁定时其余动画仍可走 GPU 合成");
        SvgScene.Layer partialLayer = partialScene.layers().getFirst();
        Point2D partialCenter = new Point2D.Double(partialLayer.width() / 2.0, partialLayer.height() / 2.0);
        check(Math.abs(partialLayer.at(500).opacity() - 1.0f) < 1e-6f
                && partialLayer.at(500).transform().transform(partialCenter, null).distance(15, 5) < 1e-3,
                "GPU 合成应仅跳过 !important 的 opacity 并继续执行 transform 动画");

        var impTransform = SvgParser.parse("""
                <svg viewBox="0 0 40 10">
                  <style>
                    @keyframes slide { from { transform: translateX(0px) } to { transform: translateX(20px) } }
                    rect { transform: translateX(25px) !important; animation: slide 1s linear }
                  </style>
                  <rect width="10" height="10" fill="blue"/>
                </svg>""");
        BufferedImage impTrImg = SvgRenderer.render(impTransform, 40, 10, 500, false, false);
        pixel(impTrImg, 15, 5, 0);
        pixel(impTrImg, 30, 5, 0xff0000ff);
        SvgScene impTrScene = SvgScene.compile(impTransform, 40, 10);
        check(impTrScene != null && impTrScene.layers().size() == 1, "transform !important 保持静态图层位置");
        SvgScene.Layer impTrLayer = impTrScene.layers().getFirst();
        Point2D impTrCenter = new Point2D.Double(impTrLayer.width() / 2.0, impTrLayer.height() / 2.0);
        check(impTrLayer.at(500).transform().transform(impTrCenter, null).distance(30, 5) < 1e-3,
                "GPU 编译路径应保留 transform !important 的固定位移");

        // 2. CSS 全局关键字 initial 与 unset（含直接声明与 var() 展开后得到关键字）。
        var keywords = render("""
                <svg viewBox="0 0 20 10">
                  <g fill="red">
                    <rect x="0" width="4" height="10" fill="unset"/>
                    <rect x="4" width="4" height="10" fill="initial"/>
                    <rect x="8" width="4" height="10" style="--k: unset; fill: var(--k)"/>
                    <rect x="12" width="4" height="10" style="--k: initial; fill: var(--k)"/>
                    <rect x="16" width="4" height="10" fill="lime" opacity="0.2" style="opacity: unset"/>
                  </g>
                </svg>""");
        pixel(keywords, 2, 5, 0xffff0000);  // fill: unset -> 继承父级 red
        pixel(keywords, 6, 5, 0xff000000);  // fill: initial -> 默认黑色
        pixel(keywords, 10, 5, 0xffff0000); // var() -> unset -> 继承 red
        pixel(keywords, 14, 5, 0xffff0000); // 自定义属性为 initial，引用无效，填充色继承父级红色
        pixel(keywords, 18, 5, 0xff00ff00); // opacity: unset -> 非继承属性重置为初始值 1

        // 3. color 自身为 currentColor 时按规范继承父级计算色（含直接声明与 var() 展开）。
        var currentColorSelf = render("""
                <svg viewBox="0 0 20 10">
                  <g color="red">
                    <rect x="0" width="10" height="10" color="currentColor" fill="currentColor"/>
                    <rect x="10" width="10" height="10" style="--c: currentColor; color: var(--c)" fill="currentColor"/>
                  </g>
                </svg>""");
        pixel(currentColorSelf, 5, 5, 0xffff0000);
        pixel(currentColorSelf, 15, 5, 0xffff0000);

        // 4. letter-spacing 继承并同时作用于文字测量、text-anchor、嵌套 tspan、填充、描边与裁剪。
        var tight = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 160 40">
                  <text x="5" y="30" font-size="20" letter-spacing="0" fill="red">ABCD</text>
                </svg>"""), 160, 40);
        var wide = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 160 40">
                  <text x="5" y="30" font-size="20" letter-spacing="20" fill="red">ABCD</text>
                </svg>"""), 160, 40);
        int tightRight = inkRight(tight);
        int wideRight = inkRight(wide);
        check(wideRight - tightRight >= 55 && wideRight - tightRight <= 65,
                "letter-spacing=20 应使 4 字符文本增宽约 60px，实测 tight=" + tightRight + " wide=" + wideRight);

        // 嵌套 tspan 应继承 letter-spacing，且居中对齐位置与同文本单段完全一致。
        var centeredFlat = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 200 40">
                  <text x="100" y="30" font-size="20" letter-spacing="20" text-anchor="middle"
                        fill="red" stroke="blue" stroke-width="1">ABCD</text>
                </svg>"""), 200, 40);
        var centeredTspan = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 200 40">
                  <g letter-spacing="20">
                    <text x="100" y="30" font-size="20" text-anchor="middle"
                          fill="red" stroke="blue" stroke-width="1">AB<tspan>CD</tspan></text>
                  </g>
                </svg>"""), 200, 40);
        int flatLeft = inkLeft(centeredFlat), flatRight = inkRight(centeredFlat);
        int tspanLeft = inkLeft(centeredTspan), tspanRight = inkRight(centeredTspan);
        // 末字符后的 20 单位字距也参与锚点计算，因此可见字形中心比锚点靠左约半个字距。
        check(Math.abs((flatLeft + flatRight) / 2.0 - 90.0) <= 5.0,
                "附加字距的居中文本视觉中心应接近 x=90，实测 [" + flatLeft + "," + flatRight + "]");
        check(Math.abs(flatLeft - tspanLeft) <= 1 && Math.abs(flatRight - tspanRight) <= 1,
                "继承 letter-spacing 的嵌套 tspan 应与整段居中位置一致，实测 flat=[" + flatLeft + "," + flatRight
                        + "] tspan=[" + tspanLeft + "," + tspanRight + "]");
    }

    private static void textStartAnchorFontFamilyAndSmilPriority() {
        // 1. 隐藏填充不会取消排版。后面的字符移到首字符左侧时，整段左边界对齐起始锚点。
        var plainH = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 140 80">
                  <text x="50" y="50" font-size="30" fill="red">H</text>
                </svg>"""), 140, 80);
        var negDxH = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 140 80">
                  <text x="50" y="50" font-size="30" fill="red">H<tspan dx="-60" fill="none">H</tspan></text>
                </svg>"""), 140, 80);
        int shift = inkLeft(negDxH) - inkLeft(plainH);
        check(shift >= 25 && shift <= 50 && Math.abs(inkRight(negDxH) - inkRight(plainH) - shift) <= 1,
                "负 dx 应使首字符右移 60 减去一个 H 的排版宽度，实测偏移 " + shift);

        // 2. SMIL 同属性多动画按开始时间决定优先级（较晚开始者优先），同开始时间按文档顺序。
        var smilPriority = SvgParser.parse("""
                <svg viewBox="0 0 140 20">
                  <rect x="0" y="5" width="10" height="10" fill="red">
                    <animate attributeName="x" from="100" to="100" begin="1s" dur="2s"/>
                    <animate attributeName="x" from="20" to="20" begin="0s" dur="2s"/>
                  </rect>
                </svg>""");
        BufferedImage at500 = SvgRenderer.render(smilPriority, 140, 20, 500, false, false);
        pixel(at500, 25, 10, 0xffff0000);
        pixel(at500, 105, 10, 0);
        BufferedImage at1500 = SvgRenderer.render(smilPriority, 140, 20, 1500, false, false);
        pixel(at1500, 105, 10, 0xffff0000);
        pixel(at1500, 25, 10, 0);

        // 相同 begin 时保持文档顺序（后声明胜出），叠加动画也按优先级栈序合成。
        var sameBeginAndAdditive = SvgParser.parse("""
                <svg viewBox="0 0 140 30">
                  <rect x="0" y="0" width="10" height="10" fill="red">
                    <animate attributeName="x" from="100" to="100" begin="1s" dur="2s"/>
                    <animate attributeName="x" from="40" to="40" begin="1s" dur="2s"/>
                  </rect>
                  <rect x="0" y="15" width="10" height="10" fill="blue">
                    <animate attributeName="x" by="30" begin="1s" dur="2s"/>
                    <animate attributeName="x" from="20" to="20" begin="0s" dur="3s"/>
                  </rect>
                </svg>""");
        BufferedImage stackAt2000 = SvgRenderer.render(sameBeginAndAdditive, 140, 30, 2000, false, false);
        pixel(stackAt2000, 45, 5, 0xffff0000);  // 同 begin=1s：后声明 x=40 胜出
        pixel(stackAt2000, 40, 20, 0xff0000ff); // begin=0s (x=20) 先执行，begin=1s (by=30 @ 0.5 -> +15) 叠加到 x=35

        var trPriority = SvgParser.parse("""
                <svg viewBox="0 0 140 20">
                  <rect x="0" y="5" width="10" height="10" fill="lime">
                    <animateTransform attributeName="transform" type="translate" from="80 0" to="80 0" begin="1s" dur="2s"/>
                    <animateTransform attributeName="transform" type="translate" from="10 0" to="10 0" begin="0s" dur="2s"/>
                  </rect>
                </svg>""");
        BufferedImage trAt1500 = SvgRenderer.render(trPriority, 140, 20, 1500, false, false);
        pixel(trAt1500, 85, 10, 0xff00ff00);
        pixel(trAt1500, 15, 10, 0);

        // 3. font-family 逗号回退列表、引号与通用字体族解析应与直接声明的目标字体一致。
        var serifDirect = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 140 50">
                  <text x="0" y="38" font-size="32" font-family="Serif" fill="black">WWW</text>
                </svg>"""), 140, 50);
        int[] serifPixels = serifDirect.getRGB(0, 0, 140, 50, null, 0, 140);
        for (String family : new String[]{
                "Serif, sans-serif",
                "'Serif', serif",
                "\"Serif\", serif",
                "'NonExistent Font, Inc.', Serif, sans-serif",
                "NonExistentFont, serif"}) {
            var candidate = SvgRenderer.render(SvgParser.parse("""
                    <svg viewBox="0 0 140 50">
                      <text x="0" y="38" font-size="32" font-family=%s fill="black">WWW</text>
                    </svg>""".formatted(family.contains("\"") ? "'" + family + "'" : "\"" + family + "\"")), 140, 50);
            check(Arrays.equals(serifPixels, candidate.getRGB(0, 0, 140, 50, null, 0, 140)),
                    "font-family=" + family + " 应解析为 Serif 并与直接声明像素一致");
        }
        var monoDirect = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 140 50">
                  <text x="0" y="38" font-size="32" font-family="monospace" fill="black">WWW</text>
                </svg>"""), 140, 50);
        var monoFallback = SvgRenderer.render(SvgParser.parse("""
                <svg viewBox="0 0 140 50">
                  <text x="0" y="38" font-size="32" font-family="'NoSuchFont', monospace" fill="black">WWW</text>
                </svg>"""), 140, 50);
        check(Arrays.equals(monoDirect.getRGB(0, 0, 140, 50, null, 0, 140),
                monoFallback.getRGB(0, 0, 140, 50, null, 0, 140)),
                "首选字体缺失时应继续匹配通用等宽字体");

        String unknown = "<svg viewBox='0 0 100 50'><text y='30' font-family=\"%s\">WWW</text></svg>";
        samePixels(unknown.formatted("Monospaced"), unknown.formatted("Missing Font"),
                "Java 内部逻辑字体名称不应覆盖浏览器的默认回退");
        samePixels(unknown.formatted("'Serif'"), unknown.formatted("Missing Font"),
                "带引号的通用字体名只匹配真实字库");
    }

    private static int inkLeft(BufferedImage image) {
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                if ((image.getRGB(x, y) >>> 24) > 0) return x;
            }
        }
        return -1;
    }

    private static int inkRight(BufferedImage image) {
        for (int x = image.getWidth() - 1; x >= 0; x--) {
            for (int y = 0; y < image.getHeight(); y++) {
                if ((image.getRGB(x, y) >>> 24) > 0) return x;
            }
        }
        return -1;
    }

    private static void largeVectorPathsAndBudget() {
        // 1. 超过旧 64KiB 源码上限和旧 8KiB 属性上限的 VTracer 风格大型矢量化 SVG（无 viewBox，仅 width/height）。
        StringBuilder longPath = new StringBuilder(12000);
        longPath.append("M0 0 C50 0 150 0 200 0 C200 50 200 150 200 200 C150 200 50 200 0 200");
        for (int i = 0; i < 600; i++) {
            longPath.append(" C0 ").append(200 - (i % 10)).append(" 0 ").append(100 + (i % 10)).append(" 0 0");
        }
        longPath.append(" Z ");
        check(longPath.length() > SvgParser.MAX_ATTRIBUTE && longPath.length() < SvgParser.MAX_PATH_ATTRIBUTE,
                "测试路径长度应介于通用属性上限与路径属性上限之间");

        StringBuilder vector = new StringBuilder(140_000);
        vector.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!-- Generator: visioncortex VTracer -->\n");
        vector.append("<svg version=\"1.1\" xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"200\">\n");
        vector.append("<path d=\"").append(longPath).append("\" fill=\"#F2E6C3\" transform=\"translate(0,0)\"/>\n");
        String tile = "M0 0 C20 0 40 0 60 0 C60 20 60 40 60 60 C40 60 20 60 0 60 C0 40 0 20 0 0 Z ";
        for (int i = 0; i < 1200; i++) {
            String fill = i == 1199 ? "#FF0000" : "#112233";
            int tx = i == 1199 ? 70 : (i % 10);
            int ty = i == 1199 ? 70 : (i % 10);
            vector.append("<path d=\"").append(tile).append("\" fill=\"").append(fill)
                    .append("\" transform=\"translate(").append(tx).append(",").append(ty).append(")\"/>\n");
        }
        vector.append("</svg>");
        check(vector.length() > 130_000 && vector.length() < SvgParser.MAX_SOURCE, "大型矢量化文档超过 128KiB");

        var doc = SvgParser.parse(vector.toString());
        double[] box = SvgRenderer.intrinsicBox(doc);
        check(box[2] == 200 && box[3] == 200, "无 viewBox 的矢量化 SVG 使用固定宽高作为逻辑视口");
        BufferedImage rendered = SvgRenderer.render(doc, 200, 200);
        pixel(rendered, 100, 100, 0xffff0000);
        pixel(rendered, 190, 190, 0xfff2e6c3);

        // 2. <polygon points> 同样允许超过 8KiB。
        StringBuilder poly = new StringBuilder(10000);
        poly.append("0,0 100,0 ");
        for (int i = 0; i < 1200; i++) {
            poly.append("100,").append(i % 100).append(" ");
        }
        poly.append("100,100 0,100");
        check(poly.length() > SvgParser.MAX_ATTRIBUTE, "多边形 points 测试超过 8KiB");
        var polyDoc = SvgParser.parse("<svg viewBox='0 0 100 100'><polygon points='" + poly + "' fill='#00ff00'/></svg>");
        pixel(SvgRenderer.render(polyDoc, 20, 20), 10, 10, 0xff00ff00);

        // 3. 单帧路径段预算必须拦截 <use> 反复展开超复杂路径，避免光栅线程被长时间占满。
        StringBuilder dense = new StringBuilder(30000);
        dense.append("M0 0");
        for (int i = 0; i < 1500; i++) {
            dense.append(" L").append((i * 7) % 100).append(" ").append((i * 11) % 100);
        }
        dense.append(" L100 100 L0 100 Z");
        String useSpam = "<svg viewBox='0 0 100 100'><defs><path id='p' d='" + dense
                + "' fill='blue'/></defs>" + "<use href='#p'/>".repeat(400)
                + "<rect x='80' y='80' width='20' height='20' fill='red'/></svg>";
        long startNs = System.nanoTime();
        BufferedImage bounded = SvgRenderer.render(SvgParser.parse(useSpam), 100, 100);
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        check(elapsedMs < 3000, "重复展开大型路径时单帧路径段预算应快速收敛，实测 " + elapsedMs + "ms");
        pixel(bounded, 90, 90, 0xffff0000);
    }

    private static void gpuVectorRasterPlan() {
        // 1. 纯矢量图形（互不相交的多图形合入同批次、四通道保序、支持 evenodd 与描边轮廓展开）。
        var disjoint = SvgParser.parse("""
                <svg width="200" height="200">
                  <rect x="0" y="0" width="20" height="20" fill="#ff0000"/>
                  <rect x="40" y="0" width="20" height="20" fill="#00ff00"/>
                  <rect x="80" y="0" width="20" height="20" fill="#0000ff"/>
                  <rect x="120" y="0" width="20" height="20" fill="#ffff00"/>
                  <rect x="160" y="0" width="20" height="20" fill="#00ffff"/>
                  <path d="M10 40 H90 V120 H10 Z M30 60 H70 V100 H30 Z" fill="#123456" fill-rule="evenodd"
                        stroke="#abcdef" stroke-width="4" stroke-dasharray="10 4"/>
                </svg>""");
        SvgVectorPlan plan = SvgVectorPlan.compile(disjoint, 200, 200);
        check(plan != null && plan.batches().size() == 1 && plan.shapeCount() == 7 && plan.edgeCount() > 12,
                "互不相交矢量图形与带描边路径应合批为单个 GPU 矢量光栅批次");

        // 2. 五层完全重叠图形按四通道拆分至 2 个批次以维持严格绘制顺序。
        var stacked = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <rect width="100" height="100" fill="#111111"/>
                  <rect width="100" height="100" fill="#222222"/>
                  <rect width="100" height="100" fill="#333333"/>
                  <rect width="100" height="100" fill="#444444"/>
                  <rect width="100" height="100" fill="#555555"/>
                </svg>""");
        SvgVectorPlan stackedPlan = SvgVectorPlan.compile(stacked, 100, 100);
        check(stackedPlan != null && stackedPlan.batches().size() == 2 && stackedPlan.shapeCount() == 5,
                "五层重叠图形应拆分为 2 个四通道批次保序");

        String path = "<svg viewBox='0 0 100 100'><path d='M10 10 H40 V40 Z %s'/></svg>";
        var continued = SvgVectorPlan.compile(SvgParser.parse(path.formatted("H70 V80")), 100, 100);
        var explicit = SvgVectorPlan.compile(SvgParser.parse(path.formatted("M10 10 H70 V80 Z")), 100, 100);
        check(continued != null && explicit != null && Arrays.equals(continued.edges(), explicit.edges()),
                "Z 后直接继续画线时，新子路径也必须生成填充所需的闭合边");

        var dense = SvgParser.parse("<svg viewBox='0 0 100 100'><path d='"
                + "M0 0 H100 V100 H0 Z ".repeat(40) + "'/></svg>");
        check(SvgVectorPlan.compile(dense, 100, 100) != null, "小尺寸图形仍可走 GPU");
        check(SvgVectorPlan.compile(dense, 1024, 1024) == null, "累计覆盖面积过大时应在提交 GPU 前回退");

        // 3. 含图案、滤镜、蒙版、文字、分组半透明或旋转视口裁剪时安全回退软件渲染。
        for (String fallback : new String[]{
                "<svg viewBox='0 0 10 10'><pattern id='g' width='1' height='1'><rect width='1' height='1'/></pattern><rect width='10' height='10' fill='url(#g)'/></svg>",
                "<svg viewBox='0 0 10 10'><defs><filter id='f'><feGaussianBlur stdDeviation='1'/></filter></defs><rect width='10' height='10' filter='url(#f)'/></svg>",
                "<svg viewBox='0 0 10 10'><text x='1' y='8'>hi</text></svg>",
                "<svg viewBox='0 0 10 10'><g opacity='0.5'><rect width='6' height='6'/><rect x='2' y='2' width='6' height='6'/></g></svg>",
                "<svg viewBox='0 0 20 20'><g transform='rotate(20)'><svg width='10' height='10'><rect width='10' height='10'/></svg></g></svg>"
        }) {
            check(SvgVectorPlan.compile(SvgParser.parse(fallback), 20, 20) == null,
                    "不支持的合成特性应安全回退软件渲染: " + fallback);
        }

        // 4. CSS 动画动态降低分组透明度时也须正确回退软件渲染。
        var cssGroupOpacity = SvgParser.parse("""
                <svg viewBox="0 0 20 20">
                  <style>@keyframes fade { from { opacity: 1; } to { opacity: 0.4; } } .f { animation: fade 1s linear forwards; }</style>
                  <g class="f"><rect width="10" height="10" fill="red"/><rect x="5" y="5" width="10" height="10" fill="blue"/></g>
                </svg>""");
        check(SvgVectorPlan.compile(cssGroupOpacity, 20, 20, 0L) != null, "CSS 分组动画在 opacity=1 帧可走 GPU 矢量光栅");
        check(SvgVectorPlan.compile(cssGroupOpacity, 20, 20, 500L) == null, "CSS 分组动画在 opacity<1 帧应回退软件孤立分组");

        // 5. 经 <use> 实例化的 <symbol> 须参与 GPU 矢量编译，未实例化的 <symbol> 定义仍保持跳过。
        var symbolSvg = SvgParser.parse("""
                <svg viewBox="0 0 100 100">
                  <defs>
                    <symbol id="badge" viewBox="0 0 10 10">
                      <rect width="10" height="10" fill="#ff0000"/>
                      <symbol id="unused"><rect width="10" height="10" fill="#00ff00"/></symbol>
                    </symbol>
                  </defs>
                  <symbol id="orphan" viewBox="0 0 10 10"><rect width="10" height="10" fill="#0000ff"/></symbol>
                  <use href="#badge" x="10" y="20" width="40" height="40"/>
                </svg>""");
        SvgVectorPlan symbolPlan = SvgVectorPlan.compile(symbolSvg, 100, 100);
        check(symbolPlan != null && symbolPlan.shapeCount() == 1 && symbolPlan.batches().size() == 1,
                "<use> 实例化的 <symbol> 应生成 1 个 GPU 矢量图形并忽略未引用定义");
        float[] cov = symbolPlan.covers();
        check(cov[0] == 10f && cov[1] == 20f && cov[2] == 50f && cov[3] == 60f
                && cov[8] == 1f && cov[9] == 0f && cov[10] == 0f,
                "<use> 实例化的 <symbol> 视口映射范围与颜色应与软件渲染一致");

        // 6. 静态图复用规则：允许同比例大图供预览与缩略图直接复用，拒绝放大或拉伸变形。
        check(SvgRenderer.canReuseStaticRaster(594, 333, 198, 111, 960, 540), "已烘焙的聊天大图可供同比例预览直接复用");
        check(SvgRenderer.canReuseStaticRaster(15, 8, 320, 180, 594, 333), "已烘焙的预览图可供同比例输入框缩略图直接复用");
        check(!SvgRenderer.canReuseStaticRaster(960, 540, 320, 180, 594, 333), "较小预览图不得放大复用到更大聊天图");
        check(!SvgRenderer.canReuseStaticRaster(320, 240, 320, 240, 960, 540), "宽高比不一致时不得拉伸复用");
    }

    private static int maxAlpha(BufferedImage image, int x0, int y0, int x1, int y1) {
        int max = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                max = Math.max(max, image.getRGB(x, y) >>> 24);
            }
        }
        return max;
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
