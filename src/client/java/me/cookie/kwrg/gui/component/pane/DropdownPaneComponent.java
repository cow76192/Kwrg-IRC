package me.cookie.kwrg.gui.component.pane;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import me.cookie.kwrg.gui.component.BasePaneComponent;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.FontManagerHelper;
import me.cookie.kwrg.gui.util.RenderUtil;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 折叠下拉选择触发器，用于在三级菜单中替代只读 TextInputPaneComponent.asButton 模拟下拉框。
 */
public class DropdownPaneComponent extends BasePaneComponent {

    private static final int BASE_HEIGHT = 26;
    private static final float CHEVRON_SPACE = 20.0f;

    private String staticText;
    private final Supplier<String> textSupplier;
    private final BooleanSupplier expandedSupplier;
    private final Runnable onToggle;

    private float expandProgress = 0.0f;

    public DropdownPaneComponent(String text, BooleanSupplier expandedSupplier, Runnable onToggle) {
        super(BASE_HEIGHT);
        this.staticText = text != null ? text : "";
        this.textSupplier = null;
        this.expandedSupplier = expandedSupplier != null ? expandedSupplier : () -> false;
        this.onToggle = onToggle;
        this.expandProgress = this.expandedSupplier.getAsBoolean() ? 1.0f : 0.0f;
        this.cursorStyle(CursorTypes.POINTING_HAND);
    }

    public DropdownPaneComponent(Supplier<String> textSupplier, BooleanSupplier expandedSupplier, Runnable onToggle) {
        super(BASE_HEIGHT);
        this.staticText = "";
        this.textSupplier = textSupplier;
        this.expandedSupplier = expandedSupplier != null ? expandedSupplier : () -> false;
        this.onToggle = onToggle;
        this.expandProgress = this.expandedSupplier.getAsBoolean() ? 1.0f : 0.0f;
        this.cursorStyle(CursorTypes.POINTING_HAND);
    }

    public DropdownPaneComponent setText(String text) {
        this.staticText = text != null ? text : "";
        return this;
    }

    public String getText() {
        if (this.textSupplier != null) {
            String supplied = this.textSupplier.get();
            return supplied != null ? supplied : "";
        }
        return this.staticText;
    }

    public boolean isExpanded() {
        return this.expandedSupplier.getAsBoolean();
    }

    @Override
    protected int borderBaseRgb() {
        return isExpanded() ? GuiThemeService.paneBorderFocused() : GuiThemeService.paneBorderReadOnly();
    }

    @Override
    protected void renderPaneContent(GuiGraphicsExtractor graphics, Font font, float halfW, float halfH,
                                     float textStartY, float textScale, float delta) {
        boolean expanded = isExpanded();
        float targetExpand = expanded ? 1.0f : 0.0f;
        this.expandProgress = Mth.clamp(this.expandProgress + (targetExpand - this.expandProgress) * delta * 0.40f, 0.0f, 1.0f);
        float ease = AnimationUtil.easeOutCubic(this.expandProgress);

        String display = getText();
        int maxTextPx = Math.max(16, (int) ((this.width() - 16.0f - CHEVRON_SPACE) / textScale));
        Component styled = FontManagerHelper.apply(display);
        if (font.width(styled) > maxTextPx) {
            String clipped = font.plainSubstrByWidth(display, Math.max(1, maxTextPx - 6));
            styled = FontManagerHelper.apply(clipped + "…");
        }

        int textRgb = (this.hovered || expanded)
                ? GuiThemeService.textStrong()
                : GuiThemeService.textReadOnly();

        float textH = font.lineHeight * textScale;
        float centeredY = -textH / 2.0f;

        graphics.pose().pushMatrix();
        graphics.pose().translate(-halfW + 8.0f, centeredY);
        graphics.pose().scale(textScale, textScale);
        RenderUtil.drawText(graphics, styled, 0, 0, 1.0f, AnimationUtil.opaqueArgb(textRgb));
        graphics.pose().popMatrix();

        // 右侧旋转展开指示箭头（收起指向右，展开指向下）
        Component chevron = FontManagerHelper.apply("›");
        float chevronW = font.width(chevron);
        float chevronH = font.lineHeight;
        int chevronRgb = AnimationUtil.lerpRgb(
                this.hovered ? GuiThemeService.textStrong() : GuiThemeService.textMuted(),
                GuiThemeService.accent(),
                ease
        );

        graphics.pose().pushMatrix();
        graphics.pose().translate(halfW - 11.0f, 0.0f);
        graphics.pose().rotate((float) (Math.PI * 0.5 * ease));
        graphics.pose().scale(textScale, textScale);
        RenderUtil.drawText(graphics, chevron, -chevronW / 2.0f, -chevronH / 2.0f, 1.0f, AnimationUtil.opaqueArgb(chevronRgb));
        graphics.pose().popMatrix();
    }

    @Override
    public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
        if (super.onMouseDown(click, doubled)) return true;
        if (click.button() == 0 && this.onToggle != null) {
            this.onToggle.run();
            return true;
        }
        return false;
    }
}
