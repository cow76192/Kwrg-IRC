package me.cookie.kwrg.gui.component.route;

import me.cookie.cookieGlib.GuiColor;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.RenderUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Small route controls share the same hover, toggle and click colour transitions. */
public final class RouteButtonComponent {
    private int x, y, width, height;
    private GuiColor from = AnimationUtil.withAlpha(GuiThemeService.chipIdleBg(), 0x24);
    private GuiColor target = from;
    private GuiColor current = from;
    private long transitionStart;
    private long pressedUntil;
    private boolean initialized;

    public record Bounds(int x, int y, int width, int height) {}

    public Bounds bounds() { return new Bounds(x, y, width, height); }
    public GuiColor color() { return current; }

    public void bounds(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    public void press() { this.pressedUntil = System.currentTimeMillis() + 160; }

    public void draw(GuiGraphicsExtractor graphics, String label, boolean active, int mouseX, int mouseY) {
        long now = System.currentTimeMillis();
        int desired = now < pressedUntil ? AnimationUtil.argb(GuiThemeService.chipPressedBg(), 0xCC) : active ? AnimationUtil.argb(GuiThemeService.chipActiveBg(), 0xB8)
                : contains(mouseX, mouseY) ? AnimationUtil.argb(GuiThemeService.chipHoverBg(), 0x70) : AnimationUtil.argb(GuiThemeService.chipIdleBg(), 0x30);
        if (!initialized) {
            from = target = current = GuiColor.ofArgb(desired);
            initialized = true;
        }
        if (target.argb() != desired) {
            from = current;
            target = GuiColor.ofArgb(desired);
            transitionStart = now;
        }
        current = AnimationUtil.lerpColor(AnimationUtil.easeOutCubic((now - transitionStart) / 180.0f), from, target);
        RenderUtil.drawSubpixelRoundedPanel(graphics, x, y, width, height, 5,
                current, GuiColor.ofArgb(active ? AnimationUtil.argb(GuiThemeService.chipActiveBorder(), 0x88) : AnimationUtil.argb(GuiThemeService.chipIdleBorder(), 0x35)));
        RenderUtil.drawCenteredSmoothText(graphics, Component.literal(label), x + width / 2.0f,
                y + height / 2.0f, 0.80f, active ? AnimationUtil.opaqueArgb(GuiThemeService.chipActiveText()) : AnimationUtil.opaqueArgb(GuiThemeService.chipIdleText()));
    }
}
