package me.cookie.kwrg.gui.component.route;

import com.mojang.blaze3d.platform.InputConstants;
import me.cookie.cookieGlib.GuiColor;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.RenderUtil;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Searchable list that opens from a button inside an overlay. */
public abstract class SearchSelectionPane<T> {
    private static final int DURATION = 250;
    private static final int ROW_HEIGHT = 26;

    private final RouteButtonComponent source;
    private final RouteButtonComponent.Bounds origin;
    private final GuiColor originColor;
    private final String title;
    private final String sourceLabel;
    private final RouteTextInput search;
    private final RouteButtonComponent done = new RouteButtonComponent();
    private final Map<T, RouteButtonComponent> choices = new HashMap<>();

    private List<T> results;
    private long startedAt = System.currentTimeMillis();
    private boolean closing, dragging;
    private float closingFrom;
    private int x, y, width, height, scroll;

    protected SearchSelectionPane(RouteButtonComponent source, String title, String sourceLabel, String hint, int inputHeight) {
        this.source = source;
        this.title = title;
        this.sourceLabel = sourceLabel;
        origin = source.bounds();
        originColor = source.color();
        Component searchLabel = Component.literal(hint);
        search = new RouteTextInput(200, inputHeight, 64, searchLabel);
        search.setHint(searchLabel);
        search.setFocused(true);
        search.setResponder(query -> {
            results = find(query);
            choices.clear();
            scroll = 0;
        });
    }

    protected abstract List<T> find(String query);

    protected abstract String label(T choice);

    protected abstract boolean selected(T choice);

    protected abstract void select(T choice);

    protected abstract String status();

    protected String error() { return ""; }

    public final RouteButtonComponent source() { return source; }

    public final boolean finished() { return closing && System.currentTimeMillis() - startedAt >= DURATION; }

    private float progress() {
        float eased = AnimationUtil.easeOutCubic((System.currentTimeMillis() - startedAt) / (float) DURATION);
        return closing ? closingFrom * (1 - eased) : eased;
    }

    protected final void close() {
        if (closing) return;
        closingFrom = progress();
        closing = true;
        startedAt = System.currentTimeMillis();
        dragging = false;
        search.setFocused(false);
    }

    public final void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick,
                             int panelX, int panelY, int panelW, int panelH) {
        if (results == null) results = find(search.getValue());
        width = Math.max(1, Math.min(360, panelW - 32));
        height = Math.max(1, Math.min(320, panelH - 24));
        x = panelX + (panelW - width) / 2;
        y = panelY + (panelH - height) / 2;

        search.layout(x + 16, y + 42, Math.max(1, width - 32));
        search.setTextColor(AnimationUtil.opaqueArgb(search.isFocused() ? GuiThemeService.routeTitle() : GuiThemeService.routeBody()));
        done.bounds(x + width - 72, y + height - 32, 56, 22);
        scroll = Mth.clamp(scroll, 0, Math.max(0, results.size() * ROW_HEIGHT - listHeight()));

        float p = progress();
        var anchor = closing ? source.bounds() : origin;
        float currentX = AnimationUtil.lerp(p, anchor.x(), x), currentY = AnimationUtil.lerp(p, anchor.y(), y);
        float currentW = AnimationUtil.lerp(p, anchor.width(), width), currentH = AnimationUtil.lerp(p, anchor.height(), height);
        RenderUtil.drawSubpixelRoundedPanel(graphics, currentX, currentY, currentW, currentH, AnimationUtil.lerp(p, 5, 10),
                AnimationUtil.lerpColor(p, originColor, GuiColor.ofArgb(AnimationUtil.opaqueArgb(GuiThemeService.dialogBg()))),
                AnimationUtil.withAlpha(GuiThemeService.regionBorder(), 0x88));

        float labelAlpha = 1 - Mth.clamp(p * 4, 0, 1);
        if (labelAlpha > 0.005f) {
            RenderUtil.drawCenteredSmoothText(RenderUtil.withOpacity(graphics, labelAlpha), Component.literal(sourceLabel),
                    currentX + currentW / 2, currentY + currentH / 2, 0.8f, AnimationUtil.opaqueArgb(GuiThemeService.routeBody()));
        }

        float alpha = Mth.clamp((p - 0.2f) / 0.8f, 0, 1);
        if (alpha <= 0.005f) return;

        graphics.pose().pushMatrix();
        graphics.pose().translate(currentX, currentY);
        graphics.pose().scale(currentW / width, currentH / height);
        graphics.pose().translate(-x, -y);
        graphics.enableScissor(x, y, x + width, y + height);

        GuiGraphicsExtractor content = RenderUtil.withOpacity(graphics, alpha);
        RenderUtil.drawSmoothText(content, title, x + 16, y + 15, AnimationUtil.opaqueArgb(GuiThemeService.routeTitle()));
        search.extractRenderState(content, mouseX, mouseY, partialTick);
        RenderUtil.fillSubpixel(content, x + 16, y + 64, x + width - 16, y + 65, AnimationUtil.opaqueArgb(GuiThemeService.accentSoft()));
        renderChoices(graphics, content, mouseX, mouseY);

        String error = error();
        String message = RenderUtil.fitText(error.isEmpty() ? status() : error, width - 94, 0.85f);
        RenderUtil.drawSmoothText(content, message, x + 16, y + height - 24,
                AnimationUtil.opaqueArgb(error.isEmpty() ? GuiThemeService.routeMuted() : GuiThemeService.danger()));
        done.draw(content, "完成", false, mouseX, mouseY);
        graphics.disableScissor();
        graphics.pose().popMatrix();
    }

    private int listY() { return y + 72; }

    private int listHeight() { return Math.max(0, height - 112); }

    private void renderChoices(GuiGraphicsExtractor graphics, GuiGraphicsExtractor content, int mouseX, int mouseY) {
        if (listHeight() == 0 || width <= 32) return;
        int listBottom = listY() + listHeight();
        graphics.enableScissor(x + 12, listY() - 1, x + width - 12, listBottom);
        for (int index = scroll / ROW_HEIGHT; index < results.size(); index++) {
            int rowY = listY() + index * ROW_HEIGHT - scroll;
            if (rowY >= listBottom) break;
            T choice = results.get(index);
            RouteButtonComponent button = choices.computeIfAbsent(choice, ignored -> new RouteButtonComponent());
            button.bounds(x + 16, rowY, width - 32, 23);
            boolean selected = selected(choice);
            String text = (selected ? "✓ " : "  ") + label(choice);
            button.draw(content, RenderUtil.fitText(text, width - 42, 0.8f), selected, mouseX, mouseY);
        }
        graphics.disableScissor();
        RenderUtil.drawScrollThumb(content, x + width - 14, listY(), listHeight(), results.size() * ROW_HEIGHT, scroll,
                AnimationUtil.withAlpha(GuiThemeService.accent(), 0xAA));
    }

    private boolean ready() { return results != null && !closing && progress() >= 0.999f; }

    public final void mouseClicked(MouseButtonEvent click, boolean doubled) {
        dragging = false;
        if (click.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            close();
            return;
        }

        if (click.button() != InputConstants.MOUSE_BUTTON_LEFT || !ready()) return;

        if (done.contains(click.x(), click.y())) {
            done.press();
            close();
            return;
        }

        if (click.y() >= listY() && click.y() < listY() + listHeight()) {
            int index = (int) (click.y() - listY() + scroll) / ROW_HEIGHT;
            if (index < results.size()) {
                T choice = results.get(index);
                RouteButtonComponent button = choices.get(choice);
                if (button != null && button.contains(click.x(), click.y())) {
                    button.press();
                    select(choice);
                    return;
                }
            }
        }
        search.setFocused(search.isMouseOver(click.x(), click.y()));
        dragging = search.mouseClicked(click, doubled);
    }

    public final void mouseDragged(MouseButtonEvent click, double dx, double dy) {
        if (dragging && !closing) search.mouseDragged(click, dx, dy);
    }

    public final void mouseReleased(MouseButtonEvent click) {
        if (click.button() != InputConstants.MOUSE_BUTTON_LEFT) return;
        search.mouseReleased(click);
        dragging = false;
    }

    public final void mouseScrolled(double mouseX, double mouseY, double amount) {
        if (!ready() || mouseX < x || mouseX >= x + width || mouseY < listY() || mouseY >= listY() + listHeight()) return;
        dragging = false;
        scroll = Mth.clamp(scroll - (int) (amount * ROW_HEIGHT), 0, Math.max(0, results.size() * ROW_HEIGHT - listHeight()));
    }

    public final void keyPressed(KeyEvent input) {
        if (input.key() == InputConstants.KEY_ESCAPE) close();
        else if (ready()) search.keyPressed(input);
    }

    public final void charTyped(CharacterEvent input) {
        if (ready()) search.charTyped(input);
    }

    public final void preeditUpdated(PreeditEvent input) {
        if (ready()) search.preeditUpdated(input);
    }
}
