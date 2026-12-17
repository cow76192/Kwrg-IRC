package me.cookie.kwrg.gui.component.route;

import com.mojang.blaze3d.platform.InputConstants;
import me.cookie.cookieGlib.GuiColor;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.RenderUtil;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

public final class DeleteConfirmationPane {
    private static final int DURATION = 250;
    private static final int HEIGHT = 112;

    private final RouteButtonComponent.Bounds origin;
    private final GuiColor originColor;
    private final String title;
    private final String name;
    private final RouteButtonComponent confirm = new RouteButtonComponent();
    private final RouteButtonComponent cancel = new RouteButtonComponent();

    private long startedAt = System.currentTimeMillis();
    private float closingFrom;
    private boolean closing, confirmed;

    public DeleteConfirmationPane(RouteButtonComponent source, String title, String name) {
        this.origin = source.bounds();
        this.originColor = source.color();
        this.title = title;
        this.name = name;
    }

    public boolean finished(long now) { return closing && now - startedAt >= DURATION; }

    public boolean confirmed() { return confirmed; }

    private float progress(long now) {
        float eased = AnimationUtil.easeOutCubic((now - startedAt) / (float) DURATION);
        return closing ? closingFrom * (1 - eased) : eased;
    }

    private void close(boolean confirmed, long now) {
        closingFrom = progress(now);
        closing = true;
        this.confirmed = confirmed;
        startedAt = now;
        (confirmed ? confirm : cancel).press();
    }

    public void mouseClicked(MouseButtonEvent click) {
        long now = System.currentTimeMillis();
        if (closing || progress(now) < 0.999f || click.button() != InputConstants.MOUSE_BUTTON_LEFT) return;
        if (confirm.contains(click.x(), click.y())) close(true, now);
        else if (cancel.contains(click.x(), click.y())) close(false, now);
    }

    public void keyPressed(KeyEvent input) {
        if (closing) return;
        long now = System.currentTimeMillis();
        if (input.key() == InputConstants.KEY_ESCAPE) close(false, now);
        else if (progress(now) >= 0.999f && (input.key() == InputConstants.KEY_RETURN || input.key() == InputConstants.KEY_NUMPADENTER)) {
            close(true, now);
        }
    }

    public void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, int panelX, int panelY, int panelW, int panelH) {
        int dialogW = Math.max(1, Math.min(320, panelW - 32));
        int x = panelX + (panelW - dialogW) / 2, y = panelY + (panelH - HEIGHT) / 2;
        confirm.bounds(panelX + panelW / 2 - 96, y + 76, 88, 24);
        cancel.bounds(panelX + panelW / 2 + 8, y + 76, 88, 24);

        float p = progress(System.currentTimeMillis());
        float currentX = AnimationUtil.lerp(p, origin.x(), x), currentY = AnimationUtil.lerp(p, origin.y(), y);
        float currentW = AnimationUtil.lerp(p, origin.width(), dialogW), currentH = AnimationUtil.lerp(p, origin.height(), HEIGHT);
        RenderUtil.drawSubpixelRoundedPanel(graphics, currentX, currentY, currentW, currentH, AnimationUtil.lerp(p, 5, 10),
                AnimationUtil.lerpColor(p, originColor, GuiColor.ofArgb(AnimationUtil.opaqueArgb(GuiThemeService.dialogBg()))),
                AnimationUtil.withAlpha(GuiThemeService.dialogErrorBorder(), 0xAA));
        float labelAlpha = 1 - Mth.clamp(p * 4, 0, 1);
        if (labelAlpha > 0.005f) {
            RenderUtil.drawCenteredSmoothText(RenderUtil.withOpacity(graphics, labelAlpha), Component.literal("×"),
                    currentX + currentW / 2, currentY + currentH / 2, 0.80f, AnimationUtil.opaqueArgb(GuiThemeService.routeBody()));
        }

        float contentAlpha = Mth.clamp((p - 0.2f) / 0.8f, 0, 1);
        if (contentAlpha <= 0.005f) return;

        graphics.pose().pushMatrix();
        graphics.pose().translate(currentX, currentY);
        graphics.pose().scale(currentW / dialogW, currentH / HEIGHT);
        graphics.pose().translate(-x, -y);
        graphics.enableScissor(x, y, x + dialogW, y + HEIGHT);

        GuiGraphicsExtractor content = RenderUtil.withOpacity(graphics, contentAlpha);
        RenderUtil.drawSmoothText(content, title, x + 16, y + 16, AnimationUtil.opaqueArgb(GuiThemeService.dangerTitle()));
        RenderUtil.drawSmoothText(content, RenderUtil.fitText(name, dialogW - 32, 0.85f), x + 16, y + 37,
                AnimationUtil.opaqueArgb(GuiThemeService.routeNameAlt()));
        confirm.draw(content, "确认删除", true, mouseX, mouseY);
        cancel.draw(content, "取消", false, mouseX, mouseY);

        graphics.disableScissor();
        graphics.pose().popMatrix();
    }
}
