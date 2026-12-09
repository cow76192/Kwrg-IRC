package me.cookie.kwrg.gui;

import com.mojang.blaze3d.platform.InputConstants;
import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.route.RouteButtonComponent;
import me.cookie.kwrg.gui.component.route.SearchSelectionPane;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.RenderUtil;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;

public abstract class OverlayScreen {

    protected static final long ANIMATION_MS = 250;

    protected final IrcScreen host;
    protected final PanelItemComponent originComponent;
    protected final float originX, originY;
    protected final long openedAt = System.currentTimeMillis();

    protected long closingAt = -1;
    protected float closingFrom;

    protected int panelX, panelY, panelW, panelH;
    protected int contentX, contentY, contentW, contentH;
    protected final RouteButtonComponent closeButton = new RouteButtonComponent();
    protected SearchSelectionPane<?> selectionPane;
    private float morphOriginX, morphOriginY, morphScaleX, morphScaleY;

    protected OverlayScreen(IrcScreen host, PanelItemComponent originComponent, float originX, float originY) {
        this.host = host;
        this.originComponent = originComponent;
        this.originX = originX;
        this.originY = originY;
    }

    public float progress() {
        long now = System.currentTimeMillis();
        return closingAt < 0 ? AnimationUtil.easeOutCubic((now - openedAt) / (float) ANIMATION_MS)
                : closingFrom * (1 - AnimationUtil.easeOutCubic((now - closingAt) / (float) ANIMATION_MS));
    }

    public boolean isFinished() {
        return closingAt >= 0 && System.currentTimeMillis() - closingAt >= ANIMATION_MS;
    }

    protected boolean revealed() {
        return closingAt < 0 && System.currentTimeMillis() - openedAt >= ANIMATION_MS;
    }

    protected final void closeOverlay() {
        if (!beforeClose()) return;
        closingFrom = progress();
        closingAt = System.currentTimeMillis();
    }

    protected boolean beforeClose() {
        return true;
    }

    public final void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, int width, int height) {
        if (selectionPane != null && selectionPane.finished()) selectionPane = null;
        beforeLayout(width, height, mouseX, mouseY);
        layout(width, height);

        float alpha = progress();
        float sourceX = originX, sourceY = originY, sourceW = 52, sourceH = 28;

        if (originComponent != null && originComponent.parent() != null) {
            float scale = host.getAnimatedScale();
            sourceX = width / 2.0f + (originComponent.x() + originComponent.width() / 2.0f - width / 2.0f) * scale;
            sourceY = height / 2.0f + (originComponent.y() + originComponent.height() / 2.0f - height / 2.0f) * scale;
            sourceW = originComponent.width() * scale;
            sourceH = originComponent.height() * scale;
        }

        float w = AnimationUtil.lerp(alpha, sourceW, panelW), h = AnimationUtil.lerp(alpha, sourceH, panelH);
        float cx = AnimationUtil.lerp(alpha, sourceX, width / 2.0f), cy = AnimationUtil.lerp(alpha, sourceY, height / 2.0f);

        morphScaleX = w / panelW;
        morphScaleY = h / panelH;
        morphOriginX = cx - w / 2;
        morphOriginY = cy - h / 2;

        graphics.pose().pushMatrix();
        graphics.pose().translate(cx - w / 2, cy - h / 2);
        graphics.pose().scale(w / panelW, h / panelH);
        graphics.pose().translate(-panelX, -panelY);

        GuiGraphicsExtractor panelGraphics = RenderUtil.withOpacity(graphics, alpha * GuiThemeService.opacity());
        RenderUtil.drawSubpixelRoundedPanel(panelGraphics, panelX, panelY, panelW, panelH, 14,
                AnimationUtil.withAlpha(GuiThemeService.panelBg(), 0xF5), AnimationUtil.withAlpha(GuiThemeService.accent(), 0x80));

        if (alpha > 0.03f) {
            renderContent(panelGraphics, graphics, mouseX, mouseY, partialTick, alpha);
        }

        graphics.pose().popMatrix();
    }

    protected void beforeLayout(int width, int height, int mouseX, int mouseY) {
    }

    protected void layout(int width, int height) {
        panelW = Math.min(560, width - 40);
        panelH = Math.min(440, height - 40);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        contentX = panelX + 12;
        contentY = panelY + 70;
        contentW = panelW - 24;
        contentH = Math.max(24, panelH - 110);
        closeButton.bounds(panelX + panelW - 32, panelY + 14, 20, 22);
    }

    protected final void renderHeader(GuiGraphicsExtractor graphics, String title, String subtitle, int titleOffset, int titleWidth) {
        RenderUtil.drawSmoothText(graphics, RenderUtil.fitText(title, titleWidth, 0.85f), panelX + titleOffset, panelY + 17,
                AnimationUtil.opaqueArgb(GuiThemeService.routeTitle()));
        RenderUtil.drawSmoothText(graphics, subtitle, panelX + 16, panelY + 45,
                AnimationUtil.opaqueArgb(GuiThemeService.routeMuted()));
        RenderUtil.fillSubpixel(graphics, contentX, panelY + 61, contentX + contentW, panelY + 62,
                AnimationUtil.argb(GuiThemeService.accent(), 0x30));
    }

    protected final void enableContentScissor(GuiGraphicsExtractor graphics) {
        graphics.enableScissor(scissorX(contentX), scissorY(contentY),
                scissorX(contentX + contentW), scissorY(contentY + contentH));
    }

    private int scissorX(float panelCoordinate) {
        return (int) (morphOriginX + (panelCoordinate - panelX) * morphScaleX);
    }

    private int scissorY(float panelCoordinate) {
        return (int) (morphOriginY + (panelCoordinate - panelY) * morphScaleY);
    }

    protected final void renderScrollThumb(GuiGraphicsExtractor graphics, int listHeight, int scroll) {
        RenderUtil.drawScrollThumb(graphics, contentX + contentW - 2, contentY, contentH, listHeight, scroll,
                AnimationUtil.withAlpha(GuiThemeService.accent(), 0xAA));
    }

    protected final void renderSelectionPane(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (selectionPane != null) selectionPane.render(graphics, mouseX, mouseY, partialTick, panelX, panelY, panelW, panelH);
    }

    protected abstract void renderContent(GuiGraphicsExtractor panelGraphics, GuiGraphicsExtractor graphics,
                                          int mouseX, int mouseY, float partialTick, float alpha);

    public abstract void mouseClicked(MouseButtonEvent click, boolean doubled);

    public abstract void mouseReleased(MouseButtonEvent click);

    public abstract void mouseDragged(MouseButtonEvent click, double deltaX, double deltaY);

    public abstract void mouseScrolled(double x, double y, double amount);

    public final void keyPressed(KeyEvent input) {
        if (closingAt >= 0 || handleModalKey(input)) return;
        if (selectionPane != null) selectionPane.keyPressed(input);
        else if (input.key() == InputConstants.KEY_ESCAPE) onEscape();
        else handleContentKey(input);
    }

    protected boolean handleModalKey(KeyEvent input) { return false; }

    protected void onEscape() { closeOverlay(); }

    protected void handleContentKey(KeyEvent input) {}

    protected static boolean isConfirmKey(KeyEvent input) {
        return input.key() == InputConstants.KEY_RETURN || input.key() == InputConstants.KEY_NUMPADENTER;
    }

    protected static void handleEditorKey(KeyEvent input, EditBox editor, Runnable commit, Runnable cancel) {
        if (input.key() == InputConstants.KEY_ESCAPE) cancel.run();
        else if (isConfirmKey(input)) commit.run();
        else editor.keyPressed(input);
    }

    public abstract void charTyped(CharacterEvent input);

    public abstract boolean preeditUpdated(PreeditEvent input);

    public abstract boolean flush();
}
