package me.cookie.cookieGlib.svg.render;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.effect.SvgAnimation;
import me.cookie.cookieGlib.svg.effect.SvgCssAnimation;
import me.cookie.cookieGlib.svg.effect.SvgMotion;
import me.cookie.cookieGlib.svg.effect.SvgFilter;
import me.cookie.cookieGlib.svg.style.SvgStyle;
import me.cookie.cookieGlib.svg.style.SvgTransform;
import me.cookie.cookieGlib.svg.style.SvgTransform.Origin;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 将具有共同变换的连续静态子树合成一张纹理。遇到动画边界立即分层，保持原有遮挡关系。 */
final class SvgSubtree {
    private static final Set<String> RECT_GEOMETRY = Set.of("x", "y", "width", "height", "rx", "ry");
    private static final Set<String> CIRCLE_GEOMETRY = Set.of("cx", "cy", "r");
    private static final Set<String> ELLIPSE_GEOMETRY = Set.of("cx", "cy", "rx", "ry");
    private static final Set<String> LINE_GEOMETRY = Set.of("x1", "y1", "x2", "y2");

    private final SvgParser.Document document;
    private final SvgRenderer.Viewport viewport;
    private final int canvasWidth;
    private final int canvasHeight;
    private final boolean hasCssAnimations;
    private boolean requiresFullSampling;
    private final Set<SvgNode> text = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<SvgNode> moving = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<SvgNode, SvgStyle> styleCache = new IdentityHashMap<>();
    private final List<Batch> batches = new ArrayList<>();
    private int nextTransformId;

    /** 编译后的变换节点树；静态节点预计算世界矩阵，动态节点通过编号在单帧内共享缓存。 */
    static final class Transform {
        final int id;
        final Transform parent;
        final AffineTransform local;
        final SvgAnimation.Track track;
        final SvgMotion motion;
        final SvgCssAnimation css;
        final Origin origin;
        final boolean fixed;
        final boolean rotates;
        final AffineTransform fixedWorld;
        final double maxScale;
        final Transform dynamicRoot;

        Transform(int id, Transform parent, AffineTransform local, SvgAnimation.Track track,
                  SvgCssAnimation css, Origin origin, SvgMotion motion) {
            this.id = id;
            this.parent = parent;
            this.motion = motion;
            // 静态节点只需换算一次，动画则必须围绕原点应用每帧最终的局部矩阵。
            if (track == null && css == null) {
                local = origin.apply(local);
                origin = Origin.ZERO;
            }
            this.origin = origin;
            this.local = local == null ? null : new AffineTransform(local);
            this.track = track;
            this.css = css;
            this.fixed = track == null && css == null && motion == null && (parent == null || parent.fixed);
            this.rotates = (parent != null && parent.rotates)
                    || (motion != null && motion.rotates())
                    || (track != null && track.rotates())
                    || (css != null && css.rotates());
            if (fixed) {
                AffineTransform w = parent == null ? new AffineTransform() : new AffineTransform(parent.fixedWorld);
                if (this.local != null) w.concatenate(this.local);
                this.fixedWorld = w;
                this.maxScale = SvgTransform.maxScale(w);
                this.dynamicRoot = parent == null ? this : parent.dynamicRoot;
            } else {
                this.fixedWorld = null;
                double baseScale = parent == null ? 1.0 : parent.maxScale;
                double localScale = SvgTransform.maxScale(this.local);
                double ownScale;
                if (css != null) {
                    ownScale = css.maxTransformScale(this.local);
                } else if (track != null && track.replace()) {
                    // replace 模式在生效期间替代静态局部变换，最大倍率取两者较大值而非相乘。
                    ownScale = Math.max(localScale, track.maxScale());
                } else {
                    ownScale = localScale * (track == null ? 1.0 : track.maxScale());
                }
                this.maxScale = baseScale * ownScale;
                this.dynamicRoot = (track != null || css != null || motion != null) ? this : parent.dynamicRoot;
            }
        }

        boolean fixed() {
            return fixed;
        }

        AffineTransform world(long time) {
            if (fixed) return new AffineTransform(fixedWorld);
            AffineTransform result = parent == null ? new AffineTransform() : parent.world(time);
            applyOwn(result, time);
            return result;
        }

        /** 仅计算当前节点的局部变换，供 svg_clip 蒙版着色器求逆映射 UV。 */
        void localAt(long time, AffineTransform out) {
            out.setToIdentity();
            applyOwn(out, time);
        }

        /** 使用帧级矩阵缓存计算当前节点的世界变换，共享父节点的图层每帧只算一次。 */
        void eval(long time, AffineTransform[] cache, boolean[] valid, AffineTransform out) {
            if (fixed) {
                out.setTransform(fixedWorld);
                return;
            }

            if (!valid[id]) {
                AffineTransform slot = cache[id];
                if (parent == null) {
                    slot.setToIdentity();
                } else if (parent.fixed) {
                    slot.setTransform(parent.fixedWorld);
                } else {
                    parent.eval(time, cache, valid, slot);
                }

                applyOwn(slot, time);
                valid[id] = true;
            }
            out.setTransform(cache[id]);
        }

        private void applyOwn(AffineTransform target, long time) {
            if (motion != null) motion.apply(target, time);
            if (origin != Origin.ZERO) target.translate(origin.x(), origin.y());
            if (css != null) {
                css.applyTransform(target, time, local);
            } else if (track != null && track.replace()) {
                // 替换动画失效时回退静态局部变换。
                if (!track.apply(target, time) && local != null) {
                    target.concatenate(local);
                }
            } else {
                if (local != null) target.concatenate(local);
                if (track != null) track.apply(target, time);
            }
            if (origin != Origin.ZERO) target.translate(-origin.x(), -origin.y());
        }

        /** 返回从指定祖先（要求中间链路均为静态变换）到当前节点的相对变换。 */
        AffineTransform offsetFrom(Transform ancestor) {
            if (this == ancestor) return null;
            AffineTransform parentOffset = parent == ancestor ? null : parent.offsetFrom(ancestor);
            if (parentOffset == null) return local == null ? null : new AffineTransform(local);
            if (local != null) parentOffset.concatenate(local);
            return parentOffset;
        }
    }

    /** 批次内的单个静态绘制项，支持合并同一动态父节点下跨静态容器的连续绘制项。 */
    record Item(List<SvgNode> nodes, SvgStyle parent, AffineTransform offset, int depth) {}

    /** 需走专用 GPU 着色器（裁剪蒙版、描边覆盖率、辉光、虚线或 CSS 绘制重绘）的单图形载荷。 */
    record Special(Shape shape, SvgStyle style, double pathScale, SvgCssAnimation css, SvgNode filter, Shape clipShape) {}

    record Batch(List<Item> items, Transform transform, Rectangle2D bounds, SvgScene.Clip clip,
                 List<SvgAnimation.Track> geometry, SvgAnimation.Track smilOpacity, SvgCssAnimation cssOpacity,
                 float baseOpacity, Special special) {
        boolean geometryRepaint() {
            return !geometry.isEmpty();
        }

        boolean animatedOpacity() {
            return smilOpacity != null || cssOpacity != null;
        }

        float opacityAt(long time) {
            if (smilOpacity != null) {
                double v = smilOpacity.value(time);
                return Double.isNaN(v) ? baseOpacity : (float) Math.clamp(v, 0.0, 1.0);
            }
            if (cssOpacity != null) {
                return cssOpacity.opacityAt(time, baseOpacity);
            }
            return baseOpacity;
        }
    }

    private record LeafAnim(SvgAnimation.Track transform, SvgAnimation.Track opacity,
                            Map<String, SvgAnimation.Track> geometry, boolean hasNonAnimChild) {}

    record Plan(List<Batch> batches, int transformCount) {}

    private SvgSubtree(SvgParser.Document document, SvgRenderer.Viewport viewport, int canvasWidth, int canvasHeight) {
        this.document = document;
        this.viewport = viewport;
        this.canvasWidth = canvasWidth;
        this.canvasHeight = canvasHeight;
        this.hasCssAnimations = !document.animations().isEmpty();
    }

    static Plan compile(SvgParser.Document document, SvgRenderer.Viewport viewport, AffineTransform base,
                        SvgStyle rootStyle, int width, int height) {
        var plan = new SvgSubtree(document, viewport, width, height);
        SvgNode root = document.root();
        // 标记可以伸出引用图形的包围盒，交给按完整路径绘制的管线处理。
        if (root.index().values().stream().anyMatch(n -> "marker".equals(n.tag()))) return null;
        // 混合模式依赖已绘制的背景，不能把参与混合的前后景拆成独立纹理。
        if (document.rules().stream().anyMatch(rule -> rule.declarations().containsKey("mix-blend-mode")
                || rule.important().containsKey("mix-blend-mode"))) return null;
        // 根 <svg> 存在动画或组级合成效果（opacity/mask/filter/clip-path）时回退软件合成，保证与规范一致。
        if (SvgAnimation.animated(root) || plan.cssAnimation(rootStyle) != null
                || rootStyle.opacity("opacity", 1) != 1
                || hasRef(rootStyle.get("mask")) || hasRef(rootStyle.get("filter"))
                || hasRef(rootStyle.get("clip-path"))) {
            return null;
        }

        plan.mark(root, rootStyle);
        if (plan.requiresFullSampling) return null;
        // 隐藏组中的定义仍可被外部图层引用，分层时跳过该组会把动画固化在首帧。
        for (SvgNode node : plan.moving) {
            if ("stop".equals(node.tag()) || "clippath".equals(node.tag())
                    || "lineargradient".equals(node.tag()) || "radialgradient".equals(node.tag())
                    || "mask".equals(node.tag()) || "pattern".equals(node.tag()) || "filter".equals(node.tag())) {
                return null;
            }
        }
        Transform rootTransform = new Transform(plan.nextTransformId++, null, base, null, null, Origin.ZERO, null);
        if (!(rootTransform.maxScale > 0) || !Double.isFinite(rootTransform.maxScale)) {
            return null;
        }

        if (!plan.split(root, rootStyle, rootTransform, null, 0)) {
            return null;
        }

        plan.mergeAdjacent();
        if (plan.batches.isEmpty() || plan.batches.size() > SvgScene.MAX_LAYERS) {
            return null;
        }

        // 所有图层均为 SMIL 几何重绘时无法从 GPU 缓存获益，直接交给软件播放路径。
        boolean allGeometryRepaint = true;
        for (Batch batch : plan.batches) {
            if (!batch.geometryRepaint()) {
                allGeometryRepaint = false;
                break;
            }
        }
        return allGeometryRepaint ? null : new Plan(plan.batches, plan.nextTransformId);
    }

    private SvgStyle styleOf(SvgStyle parent, SvgNode node) {
        SvgStyle cached = styleCache.get(node);
        if (cached != null) return cached;

        SvgStyle computed = SvgStyle.of(parent, node, document.rules(), Map.of());
        styleCache.put(node, computed);
        return computed;
    }

    private SvgCssAnimation cssAnimation(SvgStyle style) {
        if (!hasCssAnimations) return null;
        if (style.animationList().isEmpty()) return null;
        // 独立时间轴无法合并成一个图层轨道，交给逐帧矢量计划或软件管线按声明顺序采样。
        if (style.animationList().size() > 1) {
            requiresFullSampling = true;
            return null;
        }
        SvgCssAnimation animation = document.animations().get(style.animationList().getFirst());
        if (animation != null && animation.needsLayout()) requiresFullSampling = true;
        return animation == null ? null : animation.withoutImportant(style);
    }

    // 基础矩阵、缺省关键帧和变换原点必须共用同一个参考框。
    private Transform nodeTransform(Transform parent, SvgNode node, SvgStyle style,
                                    SvgAnimation.Track track, SvgCssAnimation css) {
        Rectangle2D box = SvgRenderer.referenceBox(document, node, style, viewport, 0);
        AffineTransform local = style.readTransform(node, box.getWidth(), box.getHeight());
        SvgCssAnimation transform = css != null && css.changesTransform()
                ? css.withBaseTransform(style.get("transform"), box.getWidth(), box.getHeight(), style.number("font-size", 16))
                : null;
        return new Transform(nextTransformId++, parent, local, track, transform, Origin.of(style, box), node.motion());
    }

    private static boolean hasRef(String value) {
        return value != null && !value.isBlank() && !"none".equalsIgnoreCase(value.trim());
    }

    private boolean mark(SvgNode node, SvgStyle parentStyle) {
        // 实例内部的动画无法用原定义的静态纹理表示，交给逐帧矢量计划或软件采样。
        if (node.animatedInstance()) requiresFullSampling = true;
        if (node.declarations().inline("mix-blend-mode") != null) requiresFullSampling = true;
        boolean dynamic = node.hasAnimation();
        if ("text".equals(node.tag())) text.add(node);
        if ("textpath".equals(node.tag())) {
            SvgNode path = SvgRenderer.resolve(document, node.href());
            if (path != null && (SvgAnimation.animated(path) || hasCssAnimations)) dynamic = true;
        }
        SvgStyle style = null;
        if (hasCssAnimations && !SvgAnimation.isAnimation(node.tag())) {
            style = node == document.root() ? parentStyle : styleOf(parentStyle, node);
            if (cssAnimation(style) != null) dynamic = true;
        }

        if ("switch".equals(node.tag())) {
            SvgNode selected = SvgRenderer.selectSwitchChild(node);
            for (SvgNode child : node.children()) {
                boolean childDynamic = mark(child, style != null ? style : parentStyle);
                // 仅 <switch> 自身动画与选中分支影响当前节点动态性；未选中分支仍扫描以识别内部隐藏资源定义。
                if (SvgAnimation.isAnimation(child.tag()) || child == selected) {
                    dynamic |= childDynamic;
                    if (text.contains(child)) text.add(node);
                }
            }
        } else {
            for (SvgNode child : node.children()) {
                dynamic |= mark(child, style != null ? style : parentStyle);
                if (text.contains(child)) text.add(node);
            }
        }

        if (dynamic) moving.add(node);
        return dynamic;
    }

    private boolean split(SvgNode group, SvgStyle style, Transform transform, SvgScene.Clip clip, int depth) {
        if (depth > 40) return false;
        List<SvgNode> run = new ArrayList<>();
        List<SvgNode> children = "switch".equals(group.tag())
                ? SvgRenderer.switchChildren(group) : group.children();
        for (SvgNode node : children) {
            if (SvgAnimation.isAnimation(node.tag())) continue;
            if (SvgRenderer.SKIP.contains(node.tag())) {
                if (moving.contains(node)) return false;
                continue;
            }
            if (!SvgRenderer.passesConditions(node)) continue;

            if (!moving.contains(node)) {
                run.add(node);
                continue;
            }

            if (!flush(run, style, transform, clip, depth, null, null)
                    || !splitMoving(node, style, transform, clip, depth)) {
                return false;
            }
            run.clear();
        }
        return flush(run, style, transform, clip, depth, null, null);
    }

    private LeafAnim parseAnimations(SvgNode node, SvgStyle style, boolean container, SvgCssAnimation css) {
        SvgAnimation.Track transformTrack = null;
        SvgAnimation.Track opacityTrack = null;

        Map<String, SvgAnimation.Track> geoTracks = null;
        boolean hasNonAnimationChild = node.children().stream().anyMatch(child -> !SvgAnimation.isAnimation(child.tag()));
        for (SvgNode child : node.animationTracks()) {
            if ("animatetransform".equals(child.tag())) {
                if (style.blocksSmil("transform")) continue;
                if (transformTrack != null || (css != null && css.changesTransform())) return null;
                transformTrack = SvgAnimation.Track.compile(node, child, Double.NaN, style);
                if (transformTrack == null) return null;
            } else {
                String key = child.attribute("attributeName");
                if (key == null) return null;
                if (style.blocksSmil(key)) continue;
                if ("opacity".equals(key)) {
                    if (container || opacityTrack != null || (css != null && css.changesOpacity())) return null;
                    opacityTrack = SvgAnimation.Track.compile(node, child, viewport.lengthBasis(key), style);
                    if (opacityTrack == null) return null;
                } else {
                    if (container || !supportsGeometryAttr(node.tag(), key)) return null;
                    if (geoTracks == null) geoTracks = new LinkedHashMap<>();
                    if (geoTracks.containsKey(key)) return null;
                    SvgAnimation.Track track = SvgAnimation.Track.compile(node, child, viewport.lengthBasis(key), style);
                    if (track == null) return null;
                    geoTracks.put(key, track);
                }
            }
        }
        return new LeafAnim(transformTrack, opacityTrack, geoTracks, hasNonAnimationChild);
    }

    private boolean splitMoving(SvgNode node, SvgStyle parent, Transform ancestor, SvgScene.Clip clip, int depth) {
        SvgStyle style = styleOf(parent, node);
        boolean container = "g".equals(node.tag()) || "a".equals(node.tag()) || "switch".equals(node.tag());
        if (!SvgRenderer.mayDraw(node, style)) return true;
        // 图层纹理随祖先一起缩放，固定宽度描边交由逐帧矢量计划或软件渲染。
        if (!container && style.nonScalingStroke()) return false;

        SvgCssAnimation css = cssAnimation(style);
        if (container && css != null && css.changesPaint()) return false;
        // 首帧没有描边时，预先裁出的纹理容不下动画中新增的描边。
        if (css != null && css.changesStrokePaint() && "none".equalsIgnoreCase(style.get("stroke", "none"))) return false;
        if ("use".equals(node.tag()) && css != null && css.changesPaint()) return false;

        LeafAnim anim = parseAnimations(node, style, container, css);
        if (anim == null) return false;

        if (!container) {
            if (anim.hasNonAnimChild()) return false;

            boolean movingTransform = anim.transform() != null || node.motion() != null || css != null && css.changesTransform();
            boolean cssOpacity = css != null && css.changesOpacity();
            boolean cssPaint = css != null && css.changesPaint();
            if (anim.geometry() != null) {
                // 局部重绘节点在光栅化阶段需要求值 SMIL 几何属性，避免与同一节点的变换/透明度动画叠加。
                if (movingTransform || anim.opacity() != null || css != null || SvgRenderer.usesObjectBox(style)) return false;
                return geometry(node, parent, style, ancestor, clip, depth, anim.geometry());
            }

            boolean needsGlow = hasRef(style.get("filter"))
                    && SvgScene.glowSigma(SvgRenderer.resolve(document, style.get("filter"))) > 0;
            boolean needsSpecial = cssPaint
                    || (movingTransform && hasRef(style.get("transform")))
                    || ((anim.opacity() != null || cssOpacity) && style.opacity("opacity", 1) != 1);
            if (needsSpecial || needsGlow) {
                Batch special = makeSpecialBatch(node, style, ancestor, clip, anim.transform(), anim.opacity(), css, null);
                if (special != null) {
                    batches.add(special);
                    return batches.size() <= SvgScene.MAX_LAYERS * 2;
                }
                if (needsSpecial) return false;
            }

            Transform target = movingTransform
                    ? nodeTransform(ancestor, node, style, anim.transform(), css)
                    : ancestor;
            if (!(target.maxScale > 0) || !Double.isFinite(target.maxScale)) return false;
            return flush(List.of(node), parent, target, clip, depth, anim.opacity(), cssOpacity ? css : null);
        }

        // 半透明组、滤镜和蒙版必须作用在整组合成结果上，不能分别套到每个子层。
        if (style.opacity("opacity", 1) != 1 || hasRef(style.get("mask")) || hasRef(style.get("filter"))
                || (css != null && css.changesOpacity())) {
            return false;
        }

        // 子图形运动会改变参考框，不能把依赖它的变换原点或相对裁剪固定在首帧。
        List<SvgNode> children = "switch".equals(node.tag()) ? SvgRenderer.switchChildren(node) : node.children();
        boolean movingChildren = children.stream()
                .anyMatch(child -> !SvgAnimation.isAnimation(child.tag()) && moving.contains(child));
        if (movingChildren && SvgRenderer.usesObjectBox(style)) return false;
        Transform transform = nodeTransform(ancestor, node, style, anim.transform(), css);
        if (!(transform.maxScale > 0) || !Double.isFinite(transform.maxScale)) return false;

        if (hasRef(style.get("clip-path"))) {
            Shape shape = SvgRenderer.clipShape(document, movingChildren ? null : node, style, viewport, 0);
            if (shape == null || shape.getBounds2D().isEmpty()) return false;

            // 外层无固定裁剪且组内全为无描边矩形叶节点时，启用 svg_clip 蒙版着色器（支持非矩形及运动裁剪组）。
            if (clip == null && tryMaskedClipGroup(node, style, transform, shape)) return true;
            if (!transform.fixed()) return false;

            Area area = new Area(transform.fixedWorld.createTransformedShape(shape));
            if (!area.isRectangular() || area.isEmpty()) return false;

            SvgScene.Clip next = SvgScene.Clip.of(area.getBounds2D());
            // 若裁剪矩形完全覆盖整张画布，与外层视口裁剪等价，无需增加额外裁剪状态。
            if (next.left() > 0 || next.top() > 0 || next.right() < canvasWidth || next.bottom() < canvasHeight) {
                clip = clip == null ? next : clip.intersect(next);
                if (clip == null) return true;
            }
        }
        return split(node, style, transform, clip, depth + 1);
    }

    private boolean tryMaskedClipGroup(SvgNode group, SvgStyle groupStyle, Transform groupTransform, Shape clipShape) {
        List<Batch> candidates = new ArrayList<>();
        List<SvgNode> children = "switch".equals(group.tag())
                ? SvgRenderer.switchChildren(group) : group.children();
        for (SvgNode child : children) {
            if (SvgAnimation.isAnimation(child.tag()) || SvgRenderer.SKIP.contains(child.tag())) continue;

            if ("g".equals(child.tag()) || "a".equals(child.tag()) || "switch".equals(child.tag())) return false;

            SvgStyle childStyle = styleOf(groupStyle, child);
            if (!SvgRenderer.mayDraw(child, childStyle)) continue;

            SvgCssAnimation css = cssAnimation(childStyle);
            LeafAnim anim = parseAnimations(child, childStyle, false, css);
            if (anim == null || anim.hasNonAnimChild() || anim.geometry() != null) return false;

            Batch batch = makeSpecialBatch(child, childStyle, groupTransform, null,
                    anim.transform(), anim.opacity(), css, clipShape);
            if (batch == null) return false;
            candidates.add(batch);
        }

        if (candidates.isEmpty()) return true;
        if (batches.size() + candidates.size() > SvgScene.MAX_LAYERS * 2) return false;
        batches.addAll(candidates);
        return true;
    }

    /** 构造单图形专用着色器批次，覆盖 svg_clip、svg_stroke、SvgGlow、SvgDashPath 与 CSS 绘制动画。 */
    private Batch makeSpecialBatch(SvgNode node, SvgStyle style, Transform ancestor, SvgScene.Clip clip,
                                   SvgAnimation.Track transformTrack, SvgAnimation.Track opacityTrack,
                                   SvgCssAnimation css, Shape clipMask) {
        if (hasRef(style.get("mask")) || hasRef(style.get("clip-path"))) return null;

        SvgNode filter = SvgRenderer.resolve(document, style.get("filter"));
        if (filter != null && (!"filter".equals(filter.tag())
                || "userSpaceOnUse".equals(filter.attribute("filterUnits")))) {
            return null;
        }

        SvgNode instance = node;
        SvgStyle instanceStyle = style;
        float baseOpacity = style.opacity("opacity", 1);
        if ("use".equals(node.tag())) {
            SvgNode target = SvgRenderer.resolve(document, node.href());
            if (target == null || SvgAnimation.animated(target)
                    || viewport.length(node, style, "x", 0) != 0 || viewport.length(node, style, "y", 0) != 0) {
                return null;
            }

            style = SvgStyle.of(style, target, document.rules(), Map.of());
            if (hasRef(style.get("transform")) || hasRef(style.get("filter"))
                    || hasRef(style.get("mask")) || hasRef(style.get("clip-path"))
                    || !style.animationList().isEmpty() || style.opacity("opacity", 1) != 1 || !style.visible()) {
                return null;
            }
            node = target;
        }

        if (style.nonScalingStroke()) return null;
        Shape shape = SvgRenderer.shapeOf(node, viewport, style);
        if (shape == null) return null;

        if (clipMask != null && (!(shape instanceof Rectangle2D) || filter != null
                || !"none".equals(style.get("stroke", "none")))) {
            return null;
        }

        Rectangle2D raw = shape.getBounds2D();
        Rectangle2D box = raw;
        if (filter != null) {
            if (raw.isEmpty()) return null;
            box = SvgFilter.region(filter, raw);
        }

        double diagonal = viewport.diagonal();
        double pad = SvgScene.strokePad(style, diagonal, css != null ? css.maxStrokeWidth(diagonal) : 0);
        if (pad > 0) {
            box = new Rectangle2D.Double(box.getX() - pad, box.getY() - pad,
                    box.getWidth() + pad * 2, box.getHeight() + pad * 2);
        }

        if (!isFiniteRect(box) || box.isEmpty()) return null;

        boolean cssTransform = css != null && css.changesTransform();
        boolean cssOpacity = css != null && css.changesOpacity();
        // 蒙版裁剪批次需要独立子节点，以便通过 parent 取得裁剪组世界矩阵并对自身局部变换求逆。
        Transform target = (clipMask != null || hasRef(instanceStyle.get("transform"))
                || transformTrack != null || cssTransform || instance.motion() != null)
                ? nodeTransform(ancestor, instance, instanceStyle, transformTrack, css)
                : ancestor;
        if (!(target.maxScale > 0) || !Double.isFinite(target.maxScale)) return null;
        Special special = new Special(shape, style, node.pathLengthScale(shape, style), css, filter, clipMask);
        return new Batch(List.of(), target, box, clip, List.of(), opacityTrack, cssOpacity ? css : null, baseOpacity, special);
    }

    private static boolean supportsGeometryAttr(String tag, String key) {
        return switch (tag) {
            case "rect" -> RECT_GEOMETRY.contains(key);
            case "circle" -> CIRCLE_GEOMETRY.contains(key);
            case "ellipse" -> ELLIPSE_GEOMETRY.contains(key);
            case "line" -> LINE_GEOMETRY.contains(key);
            default -> false;
        };
    }

    // 线性/离散插值的极值必在关键帧或静态属性上，按全时间包络预留局部纹理边界。
    private boolean geometry(SvgNode node, SvgStyle parent, SvgStyle style, Transform transform,
                             SvgScene.Clip clip, int depth, Map<String, SvgAnimation.Track> tracks) {
        if (hasRef(style.get("filter")) || hasRef(style.get("mask"))) return false;

        Rectangle2D box = animatedShapeBounds(node, style, tracks);
        if (box == null) return false;

        double pad = SvgScene.strokePad(style, viewport.diagonal());
        if (pad > 0) {
            box = new Rectangle2D.Double(box.getX() - pad, box.getY() - pad,
                    box.getWidth() + pad * 2, box.getHeight() + pad * 2);
        }

        AffineTransform local = SvgRenderer.staticTransform(document, node, style, viewport);
        if (local != null) {
            box = local.createTransformedShape(box).getBounds2D();
        }

        if (!isFiniteRect(box) || box.isEmpty()) return false;
        batches.add(new Batch(List.of(new Item(List.of(node), parent, null, depth)),
                transform, box, clip, List.copyOf(tracks.values()), null, null, 1.0f, null));
        return batches.size() <= SvgScene.MAX_LAYERS * 2;
    }

    private Rectangle2D animatedShapeBounds(SvgNode node, SvgStyle style, Map<String, SvgAnimation.Track> tracks) {
        return switch (node.tag()) {
            case "rect" -> {
                double[] x = attrRange(node, style, "x", tracks, 0);
                double[] y = attrRange(node, style, "y", tracks, 0);
                double[] w = attrRange(node, style, "width", tracks, 0);
                double[] h = attrRange(node, style, "height", tracks, 0);
                if (w[1] <= 0 || h[1] <= 0) yield null;
                yield new Rectangle2D.Double(x[0], y[0], (x[1] + w[1]) - x[0], (y[1] + h[1]) - y[0]);
            }
            case "circle" -> {
                double[] cx = attrRange(node, style, "cx", tracks, 0);
                double[] cy = attrRange(node, style, "cy", tracks, 0);
                double[] r = attrRange(node, style, "r", tracks, 0);
                if (r[1] <= 0) yield null;
                yield new Rectangle2D.Double(cx[0] - r[1], cy[0] - r[1],
                        (cx[1] - cx[0]) + r[1] * 2, (cy[1] - cy[0]) + r[1] * 2);
            }
            case "ellipse" -> {
                double[] cx = attrRange(node, style, "cx", tracks, 0);
                double[] cy = attrRange(node, style, "cy", tracks, 0);
                double rx = attrRange(node, style, "rx", tracks, 0)[1];
                double ry = attrRange(node, style, "ry", tracks, 0)[1];
                // 缺省轴跟随另一轴的动画。自身也有轨道时，还要保留其生效期间的最大半径。
                if (Float.isNaN(viewport.length(node, style, "rx", Double.NaN))) rx = Math.max(rx, ry);
                if (Float.isNaN(viewport.length(node, style, "ry", Double.NaN))) ry = Math.max(rx, ry);
                if (rx <= 0 || ry <= 0) yield null;
                yield new Rectangle2D.Double(cx[0] - rx, cy[0] - ry,
                        (cx[1] - cx[0]) + rx * 2, (cy[1] - cy[0]) + ry * 2);
            }
            case "line" -> {
                double[] x1 = attrRange(node, style, "x1", tracks, 0);
                double[] y1 = attrRange(node, style, "y1", tracks, 0);
                double[] x2 = attrRange(node, style, "x2", tracks, 0);
                double[] y2 = attrRange(node, style, "y2", tracks, 0);
                double minX = Math.min(x1[0], x2[0]), maxX = Math.max(x1[1], x2[1]);
                double minY = Math.min(y1[0], y2[0]), maxY = Math.max(y1[1], y2[1]);
                yield new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY);
            }
            default -> null;
        };
    }

    private double[] attrRange(SvgNode node, SvgStyle style, String key,
                               Map<String, SvgAnimation.Track> tracks, double fallback) {
        double base = viewport.length(node, style, key, fallback);
        SvgAnimation.Track track = tracks.get(key);
        if (track == null) return new double[]{base, base};
        return new double[]{Math.min(base, track.minimum()), Math.max(base, track.maximum())};
    }

    private boolean flush(List<SvgNode> nodes, SvgStyle parent, Transform transform, SvgScene.Clip clip,
                          int depth, SvgAnimation.Track smilOpacity, SvgCssAnimation cssOpacity) {
        if (nodes.isEmpty()) return true;
        // 字形可能伸出逻辑边界，固定文字按设备视口绘制，避免猜测字体度量。
        if (nodes.stream().anyMatch(text::contains)) {
            if (!transform.fixed() || smilOpacity != null || cssOpacity != null) return false;
            batches.add(new Batch(List.of(new Item(List.copyOf(nodes), parent, null, depth)),
                    transform, null, clip, List.of(), null, null, 1.0f, null));
            return batches.size() <= SvgScene.MAX_LAYERS * 2;
        }

        Rectangle2D bounds = null;
        for (SvgNode node : nodes) {
            Rectangle2D box = bounds(node, parent, depth);
            if (box == null) return false;
            if (!box.isEmpty()) bounds = bounds == null ? box : bounds.createUnion(box);
        }

        if (bounds != null) {
            if (!isFiniteRect(bounds)) return false;
            batches.add(new Batch(List.of(new Item(List.copyOf(nodes), parent, null, depth)),
                    transform, bounds, clip, List.of(), smilOpacity, cssOpacity, 1.0f, null));
        }
        return batches.size() <= SvgScene.MAX_LAYERS * 2;
    }

    /** 合并相邻且归属同一动态祖先的静态图层，仅在包络面积未明显膨胀时合批，兼顾清晰度与层数上限。 */
    private void mergeAdjacent() {
        if (batches.size() < 2) return;
        List<Batch> merged = new ArrayList<>(batches.size());
        for (Batch curr : batches) {
            if (!merged.isEmpty()) {
                Batch prev = merged.getLast();
                Batch combined = tryMerge(prev, curr);
                if (combined != null) {
                    merged.set(merged.size() - 1, combined);
                    continue;
                }
            }
            merged.add(curr);
        }
        batches.clear();
        batches.addAll(merged);
    }

    private static Batch tryMerge(Batch a, Batch b) {
        if (a.special() != null || b.special() != null
                || a.geometryRepaint() || b.geometryRepaint()
                || a.animatedOpacity() || b.animatedOpacity()) return null;

        if (a.bounds() == null || b.bounds() == null) return null;

        if (!Objects.equals(a.clip(), b.clip())) return null;

        Transform root = a.transform().dynamicRoot;
        if (root != b.transform().dynamicRoot) return null;

        double scale = root.maxScale;
        if (!(scale > 0) || !Double.isFinite(scale)) return null;

        AffineTransform offA = a.transform().offsetFrom(root);
        AffineTransform offB = b.transform().offsetFrom(root);
        Rectangle2D boxA = transformRect(a.bounds(), offA);
        Rectangle2D boxB = transformRect(b.bounds(), offB);
        Rectangle2D union = boxA.createUnion(boxB);
        if (!isFiniteRect(union)) return null;

        double maxSidePx = Math.max(union.getWidth(), union.getHeight()) * scale;
        if (maxSidePx > SvgScene.MAX_TILE_SIZE - 2 * SvgScene.TILE_PADDING - 1) return null;
        // 旋转部件原本满足 1.5x 超采样阈值时，不因合并而失去超采样清晰度。
        if (root.rotates) {
            double sideA = Math.max(a.bounds().getWidth(), a.bounds().getHeight()) * a.transform().maxScale;
            double sideB = Math.max(b.bounds().getWidth(), b.bounds().getHeight()) * b.transform().maxScale;
            double halfTile = SvgScene.MAX_TILE_SIZE / 2.0;
            if (sideA <= halfTile && sideB <= halfTile && maxSidePx > halfTile) return null;
        }

        double areaA = boxA.getWidth() * boxA.getHeight();
        double areaB = boxB.getWidth() * boxB.getHeight();
        double areaU = union.getWidth() * union.getHeight();
        // 仅当合并后面积不大于两者之和（允许极小取整余量）时才合并，防止拉大空白区域。
        if (areaU > areaA + areaB + 64.0) return null;

        List<Item> items = new ArrayList<>(a.items().size() + b.items().size());
        appendRebased(items, a.items(), offA);
        appendRebased(items, b.items(), offB);
        return new Batch(List.copyOf(items), root, union, a.clip(), List.of(), null, null, 1.0f, null);
    }

    private static void appendRebased(List<Item> out, List<Item> items, AffineTransform extra) {
        for (Item item : items) {
            if (extra == null) {
                out.add(item);
            } else if (item.offset() == null) {
                out.add(new Item(item.nodes(), item.parent(), extra, item.depth()));
            } else {
                AffineTransform combined = new AffineTransform(extra);
                combined.concatenate(item.offset());
                out.add(new Item(item.nodes(), item.parent(), combined, item.depth()));
            }
        }
    }

    private static Rectangle2D transformRect(Rectangle2D rect, AffineTransform transform) {
        return transform == null ? rect : transform.createTransformedShape(rect).getBounds2D();
    }

    private static boolean isFiniteRect(Rectangle2D rect) {
        return Double.isFinite(rect.getX()) && Double.isFinite(rect.getY())
                && Double.isFinite(rect.getWidth()) && Double.isFinite(rect.getHeight());
    }

    private Rectangle2D bounds(SvgNode node, SvgStyle parent, int depth) {
        if (depth > 40) return null;
        SvgStyle style = styleOf(parent, node);

        if (!style.displayed() || !SvgRenderer.passesConditions(node)) return new Rectangle2D.Double();
        Rectangle2D result = null;
        switch (node.tag()) {
            case "g", "a", "switch" -> {
                if (hasRef(style.get("filter"))) return null;
                List<SvgNode> children = "switch".equals(node.tag())
                        ? SvgRenderer.switchChildren(node) : node.children();
                for (SvgNode child : children) {
                    if (SvgRenderer.SKIP.contains(child.tag())) continue;
                    Rectangle2D box = bounds(child, style, depth + 1);
                    if (box == null) return null;
                    if (!box.isEmpty()) result = result == null ? box : result.createUnion(box);
                }
                if (result == null) return new Rectangle2D.Double();
            }
            case "use" -> {
                SvgNode target = SvgRenderer.resolve(document, node.href());
                if (target == null || moving.contains(target) || hasRef(style.get("filter"))) return null;
                SvgStyle targetStyle = SvgStyle.of(style, target, document.rules(), Map.of());
                if (!SvgRenderer.mayDraw(target, targetStyle)) return new Rectangle2D.Double();
                if (hasRef(targetStyle.get("transform"))) return null;
                result = shapeBounds(target, targetStyle);
                if (result == null) return null;
                result.setRect(result.getX() + viewport.length(node, style, "x", 0),
                        result.getY() + viewport.length(node, style, "y", 0), result.getWidth(), result.getHeight());
            }
            default -> {
                if (!style.visible()) return new Rectangle2D.Double();
                result = shapeBounds(node, style);
            }
        }
        AffineTransform local = SvgRenderer.staticTransform(document, node, style, viewport);
        return local == null || result == null ? result : local.createTransformedShape(result).getBounds2D();
    }

    private Rectangle2D shapeBounds(SvgNode node, SvgStyle style) {
        if (style.nonScalingStroke()) return null;
        Rectangle2D rawBox;
        if ("path".equals(node.tag()) || "polygon".equals(node.tag()) || "polyline".equals(node.tag())) {
            rawBox = node.geometry(style).bounds();
        } else {
            Shape shape = SvgRenderer.shapeOf(node, viewport, style);
            rawBox = shape == null ? null : shape.getBounds2D();
        }

        if (rawBox == null) return null;

        Rectangle2D box = rawBox;
        double pad = SvgScene.strokePad(style, viewport.diagonal());
        if (pad > 0) {
            box = new Rectangle2D.Double(rawBox.getX() - pad, rawBox.getY() - pad,
                    rawBox.getWidth() + pad * 2, rawBox.getHeight() + pad * 2);
        }

        if (hasRef(style.get("filter"))) {
            SvgNode filter = SvgRenderer.resolve(document, style.get("filter"));
            if (filter == null || "userSpaceOnUse".equals(filter.attribute("filterUnits"))) return null;
            box = box.createUnion(SvgFilter.region(filter, rawBox));
        }
        return box;
    }
}
