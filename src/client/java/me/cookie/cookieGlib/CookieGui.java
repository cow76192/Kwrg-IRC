package me.cookie.cookieGlib;

import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import me.cookie.cookieGlib.internal.GuiRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2f;

/** 基于原版 GUI 渲染队列的亚像素绘图接口，颜色使用 ARGB。 */
public final class CookieGui {

    private static final RenderPipeline SATURATION_VALUE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("cookieglib", "pipeline/saturation_value"))
            .withVertexShader(Identifier.fromNamespaceAndPath("cookieglib", "core/gui_quad"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("cookieglib", "core/saturation_value"))
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withCull(false)
            .build();

    private CookieGui() {
    }

    /** 创建共享坐标和裁剪状态的淡入淡出视图。 */
    public static GuiGraphicsExtractor withOpacity(GuiGraphicsExtractor graphics, float opacity) {
        return opacity >= 1 ? graphics : new CookieOpacityGraphics(graphics, Math.max(0, opacity));
    }

    /** 查询此绘制子树的叠乘透明度。 */
    static float opacity(GuiGraphicsExtractor graphics) {
        return graphics instanceof CookieOpacityGraphics faded ? faded.opacity : 1;
    }

    /** 修改 ARGB 颜色的 Alpha 通道。 */
    static int withAlpha(int color, float opacity) {
        return (color & 0x00FFFFFF) | (Math.round((color >>> 24) * opacity) << 24);
    }

    /** 绘制实色矩形，坐标允许使用小数。 */
    public static void fill(GuiGraphicsExtractor graphics, float x1, float y1, float x2, float y2, int argb) {
        gradient(graphics, x1, y1, x2, y2, argb, argb, argb, argb);
    }

    /** 绘制四角渐变，颜色依次为左上、右上、右下、左下。 */
    public static void gradient(GuiGraphicsExtractor graphics, float x1, float y1, float x2, float y2,
                                int topLeft, int topRight, int bottomRight, int bottomLeft) {
        float opacity = opacity(graphics);
        if (opacity < 1) {
            topLeft = withAlpha(topLeft, opacity);
            topRight = withAlpha(topRight, opacity);
            bottomRight = withAlpha(bottomRight, opacity);
            bottomLeft = withAlpha(bottomLeft, opacity);
        }
        if (!(x2 > x1 && y2 > y1) || ((topLeft | topRight | bottomRight | bottomLeft) >>> 24) == 0) {
            return;
        }
        var scissor = GuiRenderContext.scissor(graphics);
        var bounds = GuiRenderContext.bounds(graphics.pose(), x1, y1, x2 - x1, y2 - y1, scissor);
        if (bounds != null) {
            GuiRenderContext.state(graphics).addGuiElement(new Gradient(
                    new Matrix3x2f(graphics.pose()), scissor, bounds, x1, y1, x2, y2,
                    topLeft, topRight, bottomRight, bottomLeft));
        }
    }

    /** 在一个四边形内绘制 HSV 色域，横轴为饱和度，纵轴从亮到暗。 */
    public static void saturationValue(GuiGraphicsExtractor graphics, float x, float y, float width, float height,
                                       int hueArgb) {
        int color = withAlpha(hueArgb, opacity(graphics));
        if (!(width > 0 && height > 0) || (color >>> 24) == 0) {
            return;
        }
        var scissor = GuiRenderContext.scissor(graphics);
        var bounds = GuiRenderContext.bounds(graphics.pose(), x, y, width, height, scissor);
        if (bounds != null) {
            GuiRenderContext.state(graphics).addGuiElement(new SaturationValue(
                    new Matrix3x2f(graphics.pose()), scissor, bounds, x, y, x + width, y + height, color));
        }
    }

    /** 绘制实色扇形。角度从左侧起算，沿上、右、下的方向增加。 */
    public static void circle(GuiGraphicsExtractor graphics, float centerX, float centerY, double from, double to,
                              int maxSegments, double radius, int argb) {
        ring(graphics, centerX, centerY, from, to, maxSegments, 0, radius, argb, argb);
    }

    /** 绘制环形扇区，颜色从内侧向外侧渐变。 */
    public static void ring(GuiGraphicsExtractor graphics, float centerX, float centerY, double from, double to,
                            int maxSegments, double inner, double outer, int innerArgb, int outerArgb) {
        int segments = segments(graphics, to - from, outer, maxSegments);
        ringWithSegments(graphics, centerX, centerY, from, to, segments, inner, outer, innerArgb, outerArgb);
    }

    /** 为同一形状的多层弧边计算共用的分段数。 */
    static int segments(GuiGraphicsExtractor graphics, double degrees, double radius, int maximum) {
        var pose = graphics.pose();
        // 小圆角按实际像素控制弦高，避免一条几像素的弧也生成几十段。
        double pixelScale = Minecraft.getInstance().getWindow().getGuiScale()
                * Math.max(Math.hypot(pose.m00(), pose.m01()), Math.hypot(pose.m10(), pose.m11()));
        double pixelRadius = Math.max(1.0, radius * pixelScale);
        double segmentAngle = 2.0 * Math.acos(1.0 - 0.2 / pixelRadius);
        return Math.max(1, Math.min(maximum, (int) Math.ceil(Math.toRadians(degrees) / segmentAngle)));
    }

    /** 用相同分段拼接相邻的圆弧，让它们共享边缘顶点。 */
    static void ringWithSegments(GuiGraphicsExtractor graphics, float centerX, float centerY, double from, double to,
                                 int segments, double inner, double outer, int innerArgb, int outerArgb) {
        float opacity = opacity(graphics);
        if (opacity < 1) {
            innerArgb = withAlpha(innerArgb, opacity);
            outerArgb = withAlpha(outerArgb, opacity);
        }
        double span = Math.toRadians(to - from);
        if (!(span > 0 && outer > inner && inner >= 0) || !Double.isFinite(span)
                || !Double.isFinite(outer) || ((innerArgb | outerArgb) >>> 24) == 0) {
            return;
        }
        var pose = graphics.pose();
        var scissor = GuiRenderContext.scissor(graphics);
        float radius = (float) outer;
        var bounds = GuiRenderContext.bounds(pose, centerX - radius, centerY - radius, radius * 2, radius * 2, scissor);
        if (bounds == null) {
            return;
        }

        GuiRenderContext.state(graphics).addGuiElement(new Arc(new Matrix3x2f(pose), scissor, bounds,
                centerX, centerY, Math.toRadians(from), span / segments, segments, inner, outer, innerArgb, outerArgb));
    }

    /** 按左上角对齐，在浮点位置绘制缩放后的文字。 */
    public static void text(GuiGraphicsExtractor graphics, Font font, Component text, float x, float y, float scale,
                            int argb) {
        if (!(scale > 0) || !Float.isFinite(scale) || (argb >>> 24) == 0) {
            return;
        }
        if (scale == 1.0f && x == (int) x && y == (int) y) {
            graphics.text(font, text, (int) x, (int) y, argb, false);
            return;
        }
        var pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y);
            pose.scale(scale, scale);
            graphics.text(font, text, 0, 0, argb, false);
        } finally {
            pose.popMatrix();
        }
    }

    /** 将整张纹理绘制到亚像素矩形，可用 ARGB 调整色调和透明度。 */
    public static void texture(GuiGraphicsExtractor graphics, Identifier texture, float x, float y, float width, float height,
                               int textureWidth, int textureHeight, int argb) {
        if (!(width > 0 && height > 0) || textureWidth <= 0 || textureHeight <= 0 || (argb >>> 24) == 0) {
            return;
        }
        var pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y);
            pose.scale(width / textureWidth, height / textureHeight);
            graphics.blit(RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0, 0,
                    textureWidth, textureHeight, textureWidth, textureHeight, argb);
        } finally {
            pose.popMatrix();
        }
    }

    private record Gradient(Matrix3x2f pose, @Nullable ScreenRectangle scissorArea, ScreenRectangle bounds,
                            float x1, float y1, float x2, float y2,
                            int topLeft, int topRight, int bottomRight, int bottomLeft) implements SolidElement {

        /** 按原版 GUI 的四边形顺序写入顶点。 */
        @Override
        public void buildVertices(VertexConsumer vertices) {
            vertices.addVertexWith2DPose(pose, x1, y1).setColor(topLeft);
            vertices.addVertexWith2DPose(pose, x1, y2).setColor(bottomLeft);
            vertices.addVertexWith2DPose(pose, x2, y2).setColor(bottomRight);
            vertices.addVertexWith2DPose(pose, x2, y1).setColor(topRight);
        }
    }

    private record SaturationValue(Matrix3x2f pose, @Nullable ScreenRectangle scissorArea, ScreenRectangle bounds,
                                   float x1, float y1, float x2, float y2, int color) implements SolidElement {

        /** 将色域的坐标与色相提交给着色器。 */
        @Override
        public void buildVertices(VertexConsumer vertices) {
            vertices.addVertexWith2DPose(pose, x1, y1).setUv(0, 0).setColor(color);
            vertices.addVertexWith2DPose(pose, x1, y2).setUv(0, 1).setColor(color);
            vertices.addVertexWith2DPose(pose, x2, y2).setUv(1, 1).setColor(color);
            vertices.addVertexWith2DPose(pose, x2, y1).setUv(1, 0).setColor(color);
        }

        /** 同时计算饱和度和明度，整块色域只混合一次。 */
        @Override
        public RenderPipeline pipeline() {
            return SATURATION_VALUE;
        }
    }

    private record Arc(Matrix3x2f pose, @Nullable ScreenRectangle scissorArea, ScreenRectangle bounds,
                       float centerX, float centerY, double start, double step, int segments, double inner, double outer,
                       int innerArgb, int outerArgb) implements SolidElement {

        /** 将弧分段为可以与其他原版 GUI 图元合批的四边形。 */
        @Override
        public void buildVertices(VertexConsumer vertices) {
            double x = -Math.cos(start);
            double y = -Math.sin(start);
            double stepCos = Math.cos(step);
            double stepSin = Math.sin(step);
            for (int i = 0; i < segments; i++) {
                // 递推下一段方向，避免对每个顶点重复计算三角函数。
                double nextX = x * stepCos - y * stepSin;
                double nextY = x * stepSin + y * stepCos;
                vertex(vertices, x, y, inner, innerArgb);
                vertex(vertices, nextX, nextY, inner, innerArgb);
                vertex(vertices, nextX, nextY, outer, outerArgb);
                vertex(vertices, x, y, outer, outerArgb);
                x = nextX;
                y = nextY;
            }
        }

        /** 将圆周方向和半径转换为局部顶点。 */
        private void vertex(VertexConsumer vertices, double x, double y, double radius, int argb) {
            vertices.addVertexWith2DPose(pose, (float) (centerX + x * radius), (float) (centerY + y * radius))
                    .setColor(argb);
        }
    }

    private interface SolidElement extends GuiElementRenderState {
        /** 复用原版 GUI 的着色器、混合和顶点格式。 */
        @Override
        default RenderPipeline pipeline() {
            return RenderPipelines.GUI;
        }

        /** 实色和渐变图元均无需绑定纹理。 */
        @Override
        default TextureSetup textureSetup() {
            return TextureSetup.noTexture();
        }
    }
}
