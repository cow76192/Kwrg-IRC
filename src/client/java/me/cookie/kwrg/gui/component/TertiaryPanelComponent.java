package me.cookie.kwrg.gui.component;

import me.cookie.cookieGlib.GuiColor;
import me.cookie.cookieGlib.ui.UiComponent;
import me.cookie.cookieGlib.ui.UiContainer;
import me.cookie.kwrg.gui.IrcScreen;
import me.cookie.kwrg.gui.component.pane.DropdownPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.RenderUtil;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.module.ModuleManager;
import me.cookie.kwrg.module.modules.functions.GlowColorModule;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.ColorUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

public class TertiaryPanelComponent extends UiContainer {

    public static final int DEFAULT_PANEL_WIDTH = 190;
    public static final int PANEL_HEIGHT = 315;
    private static final int MAX_UNDO_TIMELINE = 128;

    private sealed interface HistoryEntry permits PaneHistoryEntry, CustomHistoryEntry {}
    private record PaneHistoryEntry(UndoablePane pane) implements HistoryEntry {}
    private record CustomHistoryEntry(Runnable undo, Runnable redo) implements HistoryEntry {}

    private int panelWidth;
    private final String itemTitle;
    private final String initialChar;
    private final Component initialComponent;
    private final Component titleComponent;
    private final SmoothScrollbar scrollbar = new SmoothScrollbar();
    private final Deque<HistoryEntry> undoTimeline = new ArrayDeque<>();
    private final Deque<HistoryEntry> redoTimeline = new ArrayDeque<>();
    private boolean replayingHistory = false;

    private float originCenterX = 0.0f;
    private float originCenterY = 0.0f;
    private float animationProgress = 0.0f;
    private float visualAlpha = 1.0f;

    public void setVisualAlpha(float alpha) {
        this.visualAlpha = Mth.clamp(alpha, 0, 1);
    }

    public TertiaryPanelComponent(String itemTitle) {
        this(itemTitle, DEFAULT_PANEL_WIDTH);
    }

    public TertiaryPanelComponent(String itemTitle, int panelWidth) {
        this(itemTitle, panelWidth, true);
    }

    public TertiaryPanelComponent(String itemTitle, int panelWidth, boolean autoPopulate) {
        super(fixedPanelSizing(panelWidth), PANEL_HEIGHT, false);
        this.panelWidth = panelWidth;
        this.itemTitle = itemTitle;
        this.initialChar = itemTitle.isEmpty() ? "•" : itemTitle.substring(0, 1).toUpperCase();
        this.initialComponent = Component.literal(this.initialChar);
        this.titleComponent = Component.literal(itemTitle);

        this.padding(52, 10, 10, 10);

        if (autoPopulate) {
            initContentForSetting(itemTitle);
        }
    }

    public void setPanelWidth(int panelWidth) {
        int sizing = fixedPanelSizing(panelWidth);
        this.panelWidth = panelWidth;
        this.horizontalSizing(sizing);
    }

    /** Keep the anchor control and its animation alive when its dependent controls change. */
    public void clearAfter(UiComponent anchor) {
        int index = children.indexOf(anchor);
        if (index < 0) return;
        while (children.size() > index + 1) removeChild(children.getLast());
    }

    private static int fixedPanelSizing(int panelWidth) {
        if (panelWidth <= 0) throw new IllegalArgumentException("Panel width must be positive");
        return panelWidth;
    }

    int getPanelWidth() {
        return this.panelWidth;
    }

    public void setAnimationOrigin(float originX, float originY) {
        this.originCenterX = originX;
        this.originCenterY = originY;
    }

    public void setAnimationProgress(float progress) {
        this.animationProgress = Mth.clamp(progress, 0.0f, 1.0f);
    }

    public String getItemTitle() {
        return this.itemTitle;
    }

    public SmoothScrollbar getScrollbar() {
        return this.scrollbar;
    }

    public boolean handleScroll(double mouseX, double mouseY, double amount) {
        return this.scrollbar.handleMouseScroll(mouseX, mouseY, amount, getActualPanelX(), getActualPanelY(), this.panelWidth, PANEL_HEIGHT);
    }

    @Override
    public boolean isInBoundingBox(double mouseX, double mouseY) {
        return this.isPointInside(mouseX, mouseY);
    }

    private void initContentForSetting(String title) {
        this.undoTimeline.clear();
        this.redoTimeline.clear();
        this.clearChildren();
        Module module = ModuleManager.getModule(title);
        if (module != null) {
            module.buildTertiaryUI(this);
        }
    }

    /** 查找控件所属的三级配置面板，用于同步跨控件的 Ctrl+Z 撤销时间线。 */
    public static @Nullable TertiaryPanelComponent findOwner(@Nullable UiComponent component) {
        for (UiComponent node = component; node != null; node = node.parent()) {
            if (node instanceof TertiaryPanelComponent panel) {
                return panel;
            }
        }
        return null;
    }

    public void recordPaneEdit(UndoablePane pane) {
        if (this.replayingHistory || pane == null) return;
        pushUndoEntry(new PaneHistoryEntry(pane));
    }

    public void discardLastPaneEdit(UndoablePane pane) {
        if (this.replayingHistory || pane == null) return;
        if (this.undoTimeline.peekFirst() instanceof PaneHistoryEntry(UndoablePane top) && top == pane) {
            this.undoTimeline.pop();
        }
    }

    public void syncDirectPaneUndo(UndoablePane pane) {
        if (this.replayingHistory || pane == null) return;
        if (removeFirstPaneEntry(this.undoTimeline, pane)) {
            this.redoTimeline.push(new PaneHistoryEntry(pane));
        }
    }

    public void syncDirectPaneRedo(UndoablePane pane) {
        if (this.replayingHistory || pane == null) return;
        if (removeFirstPaneEntry(this.redoTimeline, pane)) {
            this.undoTimeline.push(new PaneHistoryEntry(pane));
        }
    }

    /** 记录组合操作（如一键应用预设或重置多项设置）的撤销与重做回调。 */
    public void recordCustomAction(Runnable undo, Runnable redo) {
        if (this.replayingHistory || undo == null || redo == null) return;
        pushUndoEntry(new CustomHistoryEntry(undo, redo));
    }

    private void pushUndoEntry(HistoryEntry entry) {
        this.undoTimeline.push(entry);
        while (this.undoTimeline.size() > MAX_UNDO_TIMELINE) {
            this.undoTimeline.removeLast();
        }
        this.redoTimeline.clear();
    }

    private static boolean removeFirstPaneEntry(Deque<HistoryEntry> stack, UndoablePane pane) {
        Iterator<HistoryEntry> it = stack.iterator();
        while (it.hasNext()) {
            if (it.next() instanceof PaneHistoryEntry(UndoablePane entryPane) && entryPane == pane) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    private boolean isAttached(UndoablePane pane) {
        if (!(pane instanceof UiComponent comp)) return true;
        for (UiComponent node = comp; node != null; node = node.parent()) {
            if (node == this) return true;
        }
        return false;
    }

    public boolean undoLast() {
        while (!this.undoTimeline.isEmpty()) {
            HistoryEntry entry = this.undoTimeline.pop();
            if (entry instanceof PaneHistoryEntry(UndoablePane pane)) {
                if (!isAttached(pane) || !pane.canUndo()) continue;
                this.replayingHistory = true;
                try {
                    if (pane.undo()) {
                        this.redoTimeline.push(entry);
                        return true;
                    }
                } finally {
                    this.replayingHistory = false;
                }
            } else if (entry instanceof CustomHistoryEntry(Runnable undo, Runnable redo)) {
                this.replayingHistory = true;
                try {
                    undo.run();
                    this.redoTimeline.push(entry);
                    return true;
                } finally {
                    this.replayingHistory = false;
                }
            }
        }
        return false;
    }

    public boolean redoLast() {
        while (!this.redoTimeline.isEmpty()) {
            HistoryEntry entry = this.redoTimeline.pop();
            if (entry instanceof PaneHistoryEntry(UndoablePane pane)) {
                if (!isAttached(pane) || !pane.canRedo()) continue;
                this.replayingHistory = true;
                try {
                    if (pane.redo()) {
                        this.undoTimeline.push(entry);
                        return true;
                    }
                } finally {
                    this.replayingHistory = false;
                }
            } else if (entry instanceof CustomHistoryEntry(Runnable undo, Runnable redo)) {
                this.replayingHistory = true;
                try {
                    redo.run();
                    this.undoTimeline.push(entry);
                    return true;
                } finally {
                    this.replayingHistory = false;
                }
            }
        }
        return false;
    }

    public boolean handleUndoRedoKey(KeyEvent input) {
        if (!input.hasControlDown()) return false;
        boolean shift = input.hasShiftDown();
        if (!shift && input.key() == GLFW.GLFW_KEY_Z) {
            return undoLast();
        }
        if (input.key() == GLFW.GLFW_KEY_Y || (shift && input.key() == GLFW.GLFW_KEY_Z)) {
            return redoLast();
        }
        return false;
    }

    public static int setGlowColor(String colorStr) {
        java.awt.Color c = ColorUtil.parseSingleColor(colorStr);
        boolean isSpecial = colorStr.toLowerCase().contains("rainbow") || colorStr.toLowerCase().contains("gradient");
        if (c == null && !isSpecial) {
            ChatNotifier.send("§c[IRC] 无法解析的颜色格式！支持 #HEX, rgb(...), hsl(...)", NotificationType.ERR);
            return 0;
        }

        GlowColorModule.Settings config = GlowColorModule.CONFIG.get();
        config.glowColor = colorStr;
        IrcConfig.saveDelayed(400L);
        return 1;
    }

    @Override
    public void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks, float delta) {
        graphics = RenderUtil.withOpacity(graphics, this.visualAlpha);
        if (this.animationProgress <= 0.03f) {
            childViewport(0, 0, 0, 0);
            return;
        }

        float ease = AnimationUtil.easeOutCubic(this.animationProgress);

        int rootH = this.parent() != null ? this.parent().height() : Minecraft.getInstance().getWindow().getGuiScaledHeight();

        float targetCX = getActualPanelX() + this.panelWidth / 2.0f;
        int targetCY = rootH / 2;

        float curCX = Mth.lerp(ease, this.originCenterX, targetCX);
        float curCY = Mth.lerp(ease, this.originCenterY, (float) targetCY);
        float curW = Mth.lerp(ease, 52.0f, (float) this.panelWidth);
        float curH = Mth.lerp(ease, 28.0f, (float) PANEL_HEIGHT);

        int px = (int) Math.round(curCX - curW / 2.0f);
        int py = (int) Math.round(curCY - curH / 2.0f);
        int width = (int) Math.round(curW);
        int height = (int) Math.round(curH);

        this.moveTo(px, py);

        float panelAlpha = ease;
        int bgAlpha = (int) (255 * panelAlpha * GuiThemeService.opacity());
        int outlineAlpha = (int) (85 * panelAlpha * GuiThemeService.opacity());

        GuiColor panelBg = AnimationUtil.withAlpha(GuiThemeService.panelBg(), bgAlpha);
        GuiColor outlineColor = AnimationUtil.withAlpha(GuiThemeService.panelOutline(), outlineAlpha);

        RenderUtil.drawRoundedPanel(graphics, px, py, width, height, 14.0f, panelBg, outlineColor);

        graphics = RenderUtil.withOpacity(graphics, GuiThemeService.opacity());

        int headerHeight = 44;
        int iconBadgeRadius = 13;
        int iconBadgeX = px + 22;
        int iconBadgeY = py + 22;

        if (ease > 0.15f) {
            float contentAlpha = (ease - 0.15f) / 0.85f;

            GuiColor badgeBg = AnimationUtil.withAlpha(GuiThemeService.badgeBg(), (int) (255 * contentAlpha));
            GuiColor badgeOutline = AnimationUtil.withAlpha(GuiThemeService.badgeRing(), (int) (85 * contentAlpha));
            RenderUtil.drawCircle(graphics, iconBadgeX, iconBadgeY, 32, iconBadgeRadius, badgeBg);
            RenderUtil.drawRing(graphics, iconBadgeX, iconBadgeY, 32, iconBadgeRadius - 0.8, iconBadgeRadius, badgeOutline, badgeOutline);

            var font = Minecraft.getInstance().font;
            float initialW = font.width(this.initialChar);
            int badgeTextColor = AnimationUtil.withAlpha(GuiThemeService.badgeText(), (int) (255 * contentAlpha)).argb();
            RenderUtil.drawSmoothText(graphics, this.initialComponent, iconBadgeX - initialW / 2.0f, iconBadgeY - 4.5f, 1.0f, badgeTextColor);

            int headerTextColor = AnimationUtil.withAlpha(GuiThemeService.textStrong(), (int) (255 * contentAlpha)).argb();
            RenderUtil.drawSmoothText(graphics, this.titleComponent, iconBadgeX + 18, iconBadgeY - 4.5f, 1.0f, headerTextColor);

            graphics.fill(px + 12, py + headerHeight, px + width - 12, py + headerHeight + 1, AnimationUtil.argb(GuiThemeService.textStrong(), (int) (45 * contentAlpha)));
        }

        int itemStartY = py + headerHeight + 8;
        int trackHeight = height - headerHeight - 26;

        int totalContentH = 0;
        for (int i = 0; i < this.children.size(); i++) {
            totalContentH += childFootprint(this.children.get(i));
        }

        this.scrollbar.update(totalContentH, trackHeight, delta);
        float currentScroll = this.scrollbar.getScrollOffset();

        int curY = (int) (itemStartY - currentScroll);
        for (int i = 0; i < this.children.size(); i++) {
            var child = this.children.get(i);
            int footprint = childFootprint(child);

            child.moveTo(px + 10, curY);

            curY += footprint;
        }

        int viewportBottom = py + height - 8;
        childViewport(px + 6, itemStartY, width - 12, ease > 0.10f ? viewportBottom - itemStartY : 0);
        graphics.enableScissor(px + 6, itemStartY, px + width - 6, viewportBottom);

        if (ease > 0.10f) {
            super.draw(graphics, mouseX, mouseY, partialTicks, delta);
        }

        graphics.disableScissor();

        if (trackHeight > 30 && ease > 0.20f) {
            this.scrollbar.draw(graphics, px + width - 5, itemStartY, trackHeight, mouseX, mouseY, panelAlpha, delta);
        }
    }

    private static int childFootprint(UiComponent child) {
        if (child instanceof PanelItemComponent pic) {
            return pic.getLayoutFootprint();
        }
        if (child instanceof DropdownPaneComponent dropdown) {
            return dropdown.getLayoutFootprint();
        }
        return child.height() + 4;
    }

    public int getActualPanelX() {
        int rootW = this.parent() != null ? this.parent().width() : Minecraft.getInstance().getWindow().getGuiScaledWidth();
        return IrcScreen.getExpandedTertiaryPanelX(rootW, this.panelWidth);
    }

    public int getActualPanelY() {
        int rootH = this.parent() != null ? this.parent().height() : Minecraft.getInstance().getWindow().getGuiScaledHeight();
        return (rootH - PANEL_HEIGHT) / 2;
    }

    public boolean isPointInside(double mouseX, double mouseY) {
        int px = getActualPanelX();
        int py = getActualPanelY();
        return mouseX >= px && mouseX <= px + this.panelWidth && mouseY >= py && mouseY <= py + PANEL_HEIGHT;
    }
}
