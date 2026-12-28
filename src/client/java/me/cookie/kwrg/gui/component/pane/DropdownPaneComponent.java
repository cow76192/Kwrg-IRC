package me.cookie.kwrg.gui.component.pane;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import me.cookie.cookieGlib.GuiColor;
import me.cookie.cookieGlib.ui.UiContainer;
import me.cookie.kwrg.gui.component.BasePaneComponent;
import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.FontManagerHelper;
import me.cookie.kwrg.gui.util.RenderUtil;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * 原生支持展开/收起动画与箭头平滑旋转的下拉选择容器。
 * 选项行作为其子节点自动管理 spawn / dismiss 过渡，无需外层重建整块面板。
 */
public class DropdownPaneComponent extends UiContainer {

    public static final int HEADER_HEIGHT = 26;
    private static final int HEADER_GAP = 4;
    private static final float CHEVRON_SPACE = 18.0f;
    private static final float ARROW_ANIM_SPEED = 0.32f;

    private final HeaderPane header;
    private final @Nullable Supplier<String> textSupplier;
    private final @Nullable Supplier<List<PanelItemComponent>> itemsSupplier;
    private final List<PanelItemComponent> optionItems = new ArrayList<>();

    private String staticText;
    private boolean expanded = false;
    private boolean closing = false;
    private int transitionToken = 0;

    private float expandProgress = 0.0f;
    private boolean openingDirection = false;

    private @Nullable Runnable onOpenCallback = null;
    private @Nullable Runnable onCloseCallback = null;
    private @Nullable Runnable onClosedCallback = null;
    private @Nullable Runnable pendingAfterClosed = null;

    public DropdownPaneComponent(String text, @Nullable Supplier<List<PanelItemComponent>> itemsSupplier) {
        this(text, null, itemsSupplier);
    }

    public DropdownPaneComponent(Supplier<String> textSupplier, @Nullable Supplier<List<PanelItemComponent>> itemsSupplier) {
        this("", textSupplier, itemsSupplier);
    }

    private DropdownPaneComponent(String staticText, @Nullable Supplier<String> textSupplier,
                                  @Nullable Supplier<List<PanelItemComponent>> itemsSupplier) {
        super(FILL, HEADER_HEIGHT, false);
        this.staticText = staticText != null ? staticText : "";
        this.textSupplier = textSupplier;
        this.itemsSupplier = itemsSupplier;

        this.verticalMargins(2, 2);
        this.header = new HeaderPane();
        this.child(this.header);
        this.height = HEADER_HEIGHT;
    }

    public DropdownPaneComponent onOpen(@Nullable Runnable onOpen) {
        this.onOpenCallback = onOpen;
        return this;
    }

    public DropdownPaneComponent onClose(@Nullable Runnable onClose) {
        this.onCloseCallback = onClose;
        return this;
    }

    public DropdownPaneComponent onClosed(@Nullable Runnable onClosed) {
        this.onClosedCallback = onClosed;
        return this;
    }

    public DropdownPaneComponent onRightClick(@Nullable Runnable onRightClick) {
        this.header.onRightClick(onRightClick);
        return this;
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
        return this.expanded;
    }

    public boolean isClosing() {
        return this.closing;
    }

    public float getExpandProgress() {
        return this.expandProgress;
    }

    public float getArrowAngleRadians() {
        return (float) (Math.PI * 0.5 * currentArrowEase());
    }

    public List<PanelItemComponent> getOptionItems() {
        return Collections.unmodifiableList(this.optionItems);
    }

    public void toggle() {
        if (this.expanded) {
            close();
        } else {
            open();
        }
    }

    /** 展开下拉列表，自动为每个选项启用展开动画并旋转箭头至 90°。 */
    public void open() {
        if (this.expanded && !this.closing) {
            return;
        }
        this.transitionToken++;
        this.expanded = true;
        this.closing = false;
        this.openingDirection = true;
        this.pendingAfterClosed = null;

        clearOptionItemsImmediate();
        if (this.itemsSupplier != null) {
            attachItems(this.itemsSupplier.get());
        }
        if (this.onOpenCallback != null) {
            this.onOpenCallback.run();
        }
        syncAnimatedLayout();
    }

    /** 展开态下就地替换选项列表（例如异步拉取窗口列表完成后刷新），保持展开与箭头状态。 */
    public void setItems(@Nullable List<PanelItemComponent> items) {
        if (!this.expanded || this.closing) {
            return;
        }
        clearOptionItemsImmediate();
        attachItems(items);
        syncAnimatedLayout();
    }

    /** 收起下拉列表，原生播放逐项收起动画并同步将箭头旋回 0°。 */
    public void close() {
        close(null);
    }

    /** 收起下拉列表并在收起动画完成后执行回调（若期间重新展开则取消该回调）。 */
    public void close(@Nullable Runnable afterClosed) {
        if (!this.expanded) {
            if (this.closing) {
                if (afterClosed != null) {
                    Runnable existing = this.pendingAfterClosed;
                    this.pendingAfterClosed = existing == null ? afterClosed : () -> {
                        existing.run();
                        afterClosed.run();
                    };
                }
            } else if (afterClosed != null) {
                afterClosed.run();
            }
            return;
        }

        int token = ++this.transitionToken;
        this.expanded = false;
        this.openingDirection = false;
        this.pendingAfterClosed = afterClosed;

        if (this.onCloseCallback != null) {
            this.onCloseCallback.run();
        }

        if (this.optionItems.isEmpty()) {
            this.closing = false;
            finishClose(token);
            return;
        }

        this.closing = true;
        List<PanelItemComponent> snapshot = List.copyOf(this.optionItems);
        int[] remaining = {snapshot.size()};
        for (PanelItemComponent item : snapshot) {
            item.dismiss(() -> {
                if (token != this.transitionToken) return;
                if (--remaining[0] == 0) {
                    clearOptionItemsImmediate();
                    this.closing = false;
                    syncAnimatedLayout();
                    finishClose(token);
                }
            });
        }
    }

    private void finishClose(int token) {
        if (token != this.transitionToken) return;
        Runnable after = this.pendingAfterClosed;
        this.pendingAfterClosed = null;
        if (this.onClosedCallback != null) {
            this.onClosedCallback.run();
        }
        if (after != null && token == this.transitionToken) {
            after.run();
        }
    }

    private void attachItems(@Nullable List<PanelItemComponent> items) {
        if (items == null || items.isEmpty()) return;
        for (PanelItemComponent item : items) {
            if (item == null) continue;
            item.withSpawnAnimation();
            this.optionItems.add(item);
            this.child(item);
        }
    }

    private void clearOptionItemsImmediate() {
        if (this.optionItems.isEmpty()) return;
        for (PanelItemComponent item : List.copyOf(this.optionItems)) {
            this.removeChild(item);
        }
        this.optionItems.clear();
    }

    private float currentArrowEase() {
        float clamped = Mth.clamp(this.expandProgress, 0.0f, 1.0f);
        return this.openingDirection
                ? AnimationUtil.easeOutCubic(clamped)
                : (1.0f - AnimationUtil.easeOutCubic(1.0f - clamped));
    }

    /** 供 TertiaryPanelComponent 实时查询包含展开/收起动画后的总占位高度。 */
    public int getLayoutFootprint() {
        syncAnimatedLayout();
        return this.height + HEADER_GAP;
    }

    /** 同步更新头部与每个选项行的实时坐标与总高度，保证收起最后一帧零跳变。 */
    public void syncAnimatedLayout() {
        this.header.moveTo(this.x, this.y);
        int itemsTotalFootprint = 0;
        int curY = this.y + HEADER_HEIGHT + HEADER_GAP;
        for (int i = 0; i < this.optionItems.size(); i++) {
            PanelItemComponent item = this.optionItems.get(i);
            item.moveTo(this.x, curY);
            int footprint = item.getLayoutFootprint();
            curY += footprint;
            itemsTotalFootprint += footprint;
        }
        this.height = HEADER_HEIGHT + itemsTotalFootprint;
    }

    @Override
    public void update(float delta, int mouseX, int mouseY) {
        super.update(delta, mouseX, mouseY);
        float target = this.expanded ? 1.0f : 0.0f;
        float step = Math.max(0.0f, delta) * ARROW_ANIM_SPEED;
        if (this.expandProgress < target) {
            this.expandProgress = Math.min(target, this.expandProgress + step);
        } else if (this.expandProgress > target) {
            this.expandProgress = Math.max(target, this.expandProgress - step);
        }
        syncAnimatedLayout();
    }

    @Override
    public boolean isInBoundingBox(double mouseX, double mouseY) {
        syncAnimatedLayout();
        return super.isInBoundingBox(mouseX, mouseY);
    }

    @Override
    public void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, float delta) {
        syncAnimatedLayout();
        super.draw(graphics, mouseX, mouseY, partialTick, delta);
    }

    private final class HeaderPane extends BasePaneComponent {

        private HeaderPane() {
            super(HEADER_HEIGHT);
            this.verticalMargins(0, 0);
            this.cursorStyle(CursorTypes.POINTING_HAND);
        }

        @Override
        protected int getBorderColorArgb() {
            float ease = currentArrowEase();
            float highlight = Math.max(this.hoverAnimation, ease * 0.75f);
            int rgb = AnimationUtil.lerpRgb(GuiThemeService.paneBorderReadOnly(), GuiThemeService.paneBorderFocused(), ease);
            return AnimationUtil.argb(rgb, (int) (40 + highlight * borderHoverSpan()));
        }

        @Override
        protected void renderPaneContent(GuiGraphicsExtractor graphics, Font font, float halfW, float halfH,
                                         float textStartY, float textScale, float delta) {
            float ease = currentArrowEase();
            String display = getText();
            int maxTextPx = Math.max(16, (int) ((this.width() - 16.0f - CHEVRON_SPACE) / textScale));
            Component styled = FontManagerHelper.apply(display);
            if (font.width(styled) > maxTextPx) {
                String clipped = font.plainSubstrByWidth(display, Math.max(1, maxTextPx - 6));
                styled = FontManagerHelper.apply(clipped + "…");
            }

            int textRgb = (this.hovered || DropdownPaneComponent.this.expanded)
                    ? GuiThemeService.textStrong()
                    : GuiThemeService.textReadOnly();

            float textH = font.lineHeight * textScale;
            float centeredY = -textH / 2.0f;

            graphics.pose().pushMatrix();
            graphics.pose().translate(-halfW + 8.0f, centeredY);
            graphics.pose().scale(textScale, textScale);
            RenderUtil.drawText(graphics, styled, 0, 0, 1.0f, AnimationUtil.opaqueArgb(textRgb));
            graphics.pose().popMatrix();

            // 右侧矢量箭头：收起指向右 (0°)，展开顺时针平滑旋转至向下 (90°)
            int chevronRgb = AnimationUtil.lerpRgb(
                    this.hovered ? GuiThemeService.textStrong() : GuiThemeService.textMuted(),
                    GuiThemeService.accent(),
                    ease
            );
            GuiColor chevronColor = GuiColor.ofArgb(AnimationUtil.opaqueArgb(chevronRgb));

            graphics.pose().pushMatrix();
            graphics.pose().translate(halfW - 10.5f, 0.0f);
            graphics.pose().rotate(getArrowAngleRadians());
            RenderUtil.drawAALine(graphics, -1.0f, -2.1f, 1.1f, 0.0f, 0.9, chevronColor);
            RenderUtil.drawAALine(graphics, -1.0f, 2.1f, 1.1f, 0.0f, 0.9, chevronColor);
            RenderUtil.drawCircle(graphics, 1.1f, 0.0f, 12, 0.45, chevronColor);
            RenderUtil.drawCircle(graphics, -1.0f, -2.1f, 12, 0.45, chevronColor);
            RenderUtil.drawCircle(graphics, -1.0f, 2.1f, 12, 0.45, chevronColor);
            graphics.pose().popMatrix();
        }

        @Override
        public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
            if (super.onMouseDown(click, doubled)) return true;
            if (click.button() == 0) {
                DropdownPaneComponent.this.toggle();
                return true;
            }
            return false;
        }
    }
}
