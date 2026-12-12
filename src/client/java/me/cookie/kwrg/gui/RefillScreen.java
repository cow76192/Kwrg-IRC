package me.cookie.kwrg.gui;

import com.mojang.blaze3d.platform.InputConstants;
import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.refill.ItemSelectionPane;
import me.cookie.kwrg.gui.component.route.DeleteConfirmationPane;
import me.cookie.kwrg.gui.component.route.RouteButtonComponent;
import me.cookie.kwrg.gui.component.route.RouteNodeAnimation;
import me.cookie.kwrg.gui.component.route.RouteTextInput;
import me.cookie.kwrg.gui.component.waypoint.RegionSelectionPane;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.RenderUtil;
import me.cookie.kwrg.irc.manager.RefillManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.modules.cheat.RefillModule;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.KeyInputs;
import me.cookie.kwrg.util.skyblock.SkyblockIsland;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.IntConsumer;

public final class RefillScreen extends OverlayScreen {
    private static final int ROW_HEIGHT = 36;
    private static final int INPUT_HEIGHT = 12;
    private static final long MODE_ANIMATION_MS = 180;

    private final RouteButtonComponent addButton = new RouteButtonComponent();
    private final List<RefillModule.Entry> entrySnapshot = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();

    private int listHeight, scroll;
    private long frameTime;
    private Row recording;
    private Row pendingDelete, deletingRow;
    private DeleteConfirmationPane deleteConfirmation;

    private RouteTextInput editor;
    private RouteButtonComponent editedButton;
    private IntConsumer applyValue;
    private int previousValue;
    private boolean draggingEditor;

    RefillScreen(IrcScreen host, PanelItemComponent source, float originX, float originY) {
        super(host, source, originX, originY);
    }

    public static void open() {
        openFrom(null);
    }

    public static void openFrom(PanelItemComponent source) {
        Minecraft mc = Minecraft.getInstance();
        float virtualX = source == null ? Float.NaN : source.x() + source.width() / 2.0f;
        float virtualY = source == null ? Float.NaN : source.y() + source.height() / 2.0f;
        mc.execute(() -> {
            IrcScreen host = IrcScreen.getCurrentScreen();
            if (host == null || mc.gui.screen() != host) {
                host = new IrcScreen();
                host.setDirectOpenTarget(Category.CHEAT.getName(), "refill");
                mc.gui.setScreen(host);
            }

            float cx = host.width / 2.0f, cy = host.height / 2.0f;
            float x = source == null ? cx : virtualX;
            float y = source == null ? cy : virtualY;
            float scale = host.getAnimatedScale();
            host.openRefillOverlay(cx + (x - cx) * scale, cy + (y - cy) * scale, source);
        });
    }

    private static void save() {
        saveWithWarning(true);
    }

    private static boolean saveWithWarning(boolean retryOnFailure) {
        if (RefillManager.saveConfig(retryOnFailure)) return true;
        ChatNotifier.send("§c[IRC] 自动补充配置保存失败", NotificationType.ERR);
        return false;
    }

    @Override
    protected boolean beforeClose() {
        commitEditor();
        selectionPane = null;
        recording = null;
        pendingDelete = null;
        deleteConfirmation = null;
        return true;
    }

    @Override
    public boolean flush() {
        return saveWithWarning(false);
    }

    @Override
    protected void beforeLayout(int width, int height, int mouseX, int mouseY) {
        syncRows();
        frameTime = System.currentTimeMillis();
        if (deleteConfirmation != null && deleteConfirmation.finished(frameTime)) {
            if (deleteConfirmation.confirmed() && RefillManager.entries().remove(pendingDelete.entry)) {
                entrySnapshot.remove(pendingDelete.entry);
                deletingRow = pendingDelete;
                deletingRow.appearance.remove(frameTime);
                save();
            }
            pendingDelete = null;
            deleteConfirmation = null;
        }
        if (deletingRow != null && deletingRow.appearance.finished(frameTime)) {
            rows.remove(deletingRow);
            deletingRow = null;
        }
    }

    private void syncRows() {
        List<RefillModule.Entry> entries = RefillManager.entries();
        if (entries.equals(entrySnapshot)) return;

        cancelEditor();
        selectionPane = null;
        recording = null;
        pendingDelete = null;
        deletingRow = null;
        deleteConfirmation = null;
        entrySnapshot.clear();
        entrySnapshot.addAll(entries);
        rows.clear();
        for (RefillModule.Entry entry : entries) {
            if (entry != null) rows.add(new Row(entry));
        }
    }

    @Override
    protected void layout(int width, int height) {
        super.layout(width, height);
        addButton.bounds(panelX + panelW - 150, panelY + 14, 108, 22);

        float heightSum = 0;
        for (Row row : rows) heightSum += row.height(frameTime);
        listHeight = Math.round(heightSum);
        scroll = Mth.clamp(scroll, 0, Math.max(0, listHeight - contentH));

        float y = contentY - scroll;
        for (Row row : rows) {
            row.layout(contentX + 2, Math.round(y), contentW - 6, frameTime);
            y += row.height(frameTime);
        }
        if (editor != null) {
            var bounds = editedButton.bounds();
            editor.layout(bounds.x() + 3, bounds.y() + (bounds.height() - INPUT_HEIGHT) / 2, Math.max(1, bounds.width() - 6));
        }
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor panelGraphics, GuiGraphicsExtractor graphics,
                                 int mouseX, int mouseY, float partialTick, float alpha) {
        closeButton.draw(panelGraphics, "×", false, mouseX, mouseY);
        addButton.draw(panelGraphics, "+ 添加物品", false, mouseX, mouseY);
        renderHeader(panelGraphics, "自动补充", "GFS 补货 · 目标数量 / 自动阈值 / 快捷键 / 生效岛屿", 16, panelW - 170);

        enableContentScissor(graphics);
        for (Row row : rows) {
            if (row.y + ROW_HEIGHT >= contentY && row.y < contentY + contentH) {
                renderRow(panelGraphics, row, mouseX, mouseY, partialTick);
            }
        }
        graphics.disableScissor();

        renderScrollThumb(panelGraphics, listHeight, scroll);
        if (rows.isEmpty()) {
            RenderUtil.drawSmoothText(panelGraphics, "暂无条目 · 点击右上角 + 添加物品", contentX + 12, contentY + 22,
                    AnimationUtil.opaqueArgb(GuiThemeService.routeBodyAlt()));
        }
        renderSelectionPane(panelGraphics, mouseX, mouseY, partialTick);
        if (deleteConfirmation != null) {
            deleteConfirmation.render(panelGraphics, mouseX, mouseY, panelX, panelY, panelW, panelH);
        }
    }

    private void renderRow(GuiGraphicsExtractor graphics, Row row, int mouseX, int mouseY, float partialTick) {
        float appear = row.appearance.progress(frameTime);
        if (appear <= 0.005f) return;

        var entry = row.entry;
        GuiGraphicsExtractor faded = RenderUtil.beginRowAppearance(graphics, row.x, row.y, row.width, ROW_HEIGHT, appear);
        RenderUtil.drawPointRowBackground(faded, row.x, row.y, row.width, ROW_HEIGHT, true);
        drawControl(faded, row.item, itemLabel(entry), false, mouseX, mouseY, partialTick);
        drawControl(faded, row.target, "目标 " + entry.target, false, mouseX, mouseY, partialTick);
        row.mode.draw(faded, entry.auto ? "自动" : "手动", entry.auto, mouseX, mouseY);
        if (pendingDelete != row) row.delete.draw(faded, "×", false, mouseX, mouseY);
        if (entry.auto) {
            drawControl(faded, row.threshold, "低于 " + RefillManager.clampThreshold(entry.threshold, entry.target),
                    true, mouseX, mouseY, partialTick);
            if (row.islands.bounds().width() > 0) {
                drawControl(RenderUtil.withOpacity(faded, row.modeProgress), row.islands, "岛屿 " + islandLabel(entry),
                        false, mouseX, mouseY, partialTick);
            }
        } else {
            drawHotkey(faded, row, mouseX, mouseY);
        }
        graphics.pose().popMatrix();
    }

    private void drawControl(GuiGraphicsExtractor graphics, RouteButtonComponent button, String label, boolean active,
                             int mouseX, int mouseY, float partialTick) {
        if (selectionPane != null && selectionPane.source() == button) return;
        if (button == editedButton) {
            editor.setTextColor(AnimationUtil.opaqueArgb(GuiThemeService.routeInputText()));
            float lineY = editor.getY() + INPUT_HEIGHT;
            RenderUtil.fillSubpixel(graphics, editor.getX(), lineY, editor.getX() + editor.getWidth(), lineY + 1,
                    AnimationUtil.opaqueArgb(GuiThemeService.accentSoft()));
            editor.extractRenderState(graphics, mouseX, mouseY, partialTick);
        } else {
            button.draw(graphics, RenderUtil.fitText(label, Math.max(1, button.bounds().width() - 6), 0.8f), active, mouseX, mouseY);
        }
    }

    private void drawHotkey(GuiGraphicsExtractor graphics, Row row, int mouseX, int mouseY) {
        String name = row.entry.key;
        boolean bound = name != null && !name.isBlank();
        row.hotkey.draw(graphics, "", bound, mouseX, mouseY);

        String label = bound ? KeyInputs.displayName(name) : "快捷键 未绑定";
        int color = bound ? GuiThemeService.chipActiveText() : GuiThemeService.chipIdleText();
        if (recording == row) {
            label = "按键…";
            color = GuiThemeService.accent();
        } else if (bound && keyConflict(name)) {
            label = "⚠ " + label;
            color = GuiThemeService.danger();
        }
        var bounds = row.hotkey.bounds();
        RenderUtil.drawCenteredSmoothText(graphics, Component.literal(RenderUtil.fitText(label, Math.max(1, bounds.width() - 6), 0.8f)),
                bounds.x() + bounds.width() / 2.0f, bounds.y() + bounds.height() / 2.0f, 0.8f, AnimationUtil.opaqueArgb(color));
    }

    private boolean keyConflict(String name) {
        int count = 0;
        for (RefillModule.Entry entry : entrySnapshot) {
            if (entry != null && name.equals(entry.key) && ++count > 1) return true;
        }
        return false;
    }

    private static String itemLabel(RefillModule.Entry entry) {
        var item = RefillManager.itemFor(entry.item);
        if (item != null) return item.label();
        return entry.item == null || entry.item.isBlank() ? "选择物品" : "不支持 · " + entry.item;
    }

    private static String islandLabel(RefillModule.Entry entry) {
        List<String> islands = entry.islands;
        if (islands == null || islands.isEmpty() || islands.contains("all")) return "全部";

        String id = islands.getFirst();
        String name = id;
        for (SkyblockIsland island : SkyblockIsland.ALL) {
            if (island.id().equals(id)) {
                name = island.name().split(" / ", 2)[0];
                break;
            }
        }
        return islands.size() == 1 ? name : name + " +" + (islands.size() - 1);
    }

    private void openEditor(RouteButtonComponent button, String label, int value, IntConsumer apply) {
        editedButton = button;
        applyValue = apply;
        previousValue = value;
        editor = new RouteTextInput(button.bounds().width(), INPUT_HEIGHT, 4, Component.literal(label));
        editor.setValue(Integer.toString(value));
        editor.setFocused(true);
    }

    private void commitEditor() {
        if (editor == null) return;
        int value = previousValue;
        try {
            value = Integer.parseInt(editor.getValue().trim());
        } catch (NumberFormatException ignored) {
        }
        applyValue.accept(value);
        cancelEditor();
        save();
    }

    private void cancelEditor() {
        if (editor != null && editor.isFocused()) editor.setFocused(false);
        editor = null;
        editedButton = null;
        applyValue = null;
        draggingEditor = false;
    }

    @Override
    public void mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (deleteConfirmation != null) {
            deleteConfirmation.mouseClicked(click);
            return;
        }
        if (selectionPane != null) {
            selectionPane.mouseClicked(click, doubled);
            return;
        }
        if (!revealed() || deletingRow != null) return;

        boolean rightClick = click.button() == InputConstants.MOUSE_BUTTON_RIGHT;
        if (recording != null) {
            if (rightClick) recording = null;
            else recordHotkey(KeyInputs.nameOf(KeyInputs.from(click)));
            return;
        }

        double x = click.x(), y = click.y();
        if (editor != null && editor.isMouseOver(x, y) && insideContent(x, y)) {
            draggingEditor = editor.mouseClicked(click, doubled);
            return;
        }
        commitEditor();

        if (closeButton.contains(x, y)) {
            closeButton.press();
            closeOverlay();
            return;
        }
        if (addButton.contains(x, y)) {
            addButton.press();
            var entry = new RefillModule.Entry();
            RefillManager.entries().add(entry);
            entrySnapshot.add(entry);
            rows.add(new Row(entry));
            save();
            return;
        }
        if (insideContent(x, y)) {
            for (Row row : rows) {
                if (!row.appearance.removing() && y >= row.y && y < row.y + ROW_HEIGHT
                        && row.appearance.progress(frameTime) >= 0.95f && clickRow(row, x, y)) {
                    return;
                }
            }
        }
        if (rightClick) onEscape();
    }

    private boolean insideContent(double x, double y) {
        return x >= contentX && x < contentX + contentW && y >= contentY && y < contentY + contentH;
    }

    private boolean clickRow(Row row, double x, double y) {
        var entry = row.entry;
        if (row.item.contains(x, y)) {
            row.item.press();
            selectionPane = new ItemSelectionPane(row.item, RefillManager.itemFor(entry.item), item -> {
                entry.item = item.name();
                save();
            });
        } else if (row.target.contains(x, y)) {
            openEditor(row.target, "目标数量", entry.target, value -> {
                entry.target = RefillManager.clampTarget(value);
                entry.threshold = RefillManager.clampThreshold(entry.threshold, entry.target);
            });
        } else if (row.mode.contains(x, y)) {
            row.mode.press();
            entry.auto = !entry.auto;
            save();
        } else if (row.delete.contains(x, y)) {
            row.delete.press();
            pendingDelete = row;
            deleteConfirmation = new DeleteConfirmationPane(row.delete, "确认删除这条补货规则？", itemLabel(entry));
        } else if (entry.auto && row.threshold.contains(x, y)) {
            openEditor(row.threshold, "低于阈值时补充", RefillManager.clampThreshold(entry.threshold, entry.target),
                    value -> entry.threshold = RefillManager.clampThreshold(value, entry.target));
        } else if (entry.auto && row.islands.contains(x, y)) {
            row.islands.press();
            var selected = new LinkedHashSet<>(entry.islands == null ? List.of("all") : entry.islands);
            selectionPane = new RegionSelectionPane(row.islands, selected, chosen -> {
                List<String> previous = entry.islands;
                entry.islands = new ArrayList<>(chosen);
                if (RefillManager.saveConfig(false)) return true;
                entry.islands = previous;
                return false;
            });
        } else if (!entry.auto && row.hotkey.contains(x, y)) {
            row.hotkey.press();
            recording = row;
        } else {
            return false;
        }
        return true;
    }

    private void recordHotkey(String key) {
        recording.entry.key = key;
        recording = null;
        save();
    }

    @Override
    protected boolean handleModalKey(KeyEvent input) {
        if (deleteConfirmation != null) {
            deleteConfirmation.keyPressed(input);
            return true;
        }
        if (deletingRow != null) return true;
        if (recording != null) {
            recordHotkey(input.key() == InputConstants.KEY_ESCAPE ? "" : KeyInputs.nameOf(KeyInputs.from(input)));
            return true;
        }
        if (editor == null) return false;
        handleEditorKey(input, editor, this::commitEditor, this::cancelEditor);
        return true;
    }

    @Override
    public void mouseReleased(MouseButtonEvent click) {
        if (selectionPane != null) selectionPane.mouseReleased(click);
        else if (editor != null) editor.mouseReleased(click);
        if (click.button() == InputConstants.MOUSE_BUTTON_LEFT) draggingEditor = false;
    }

    @Override
    public void mouseDragged(MouseButtonEvent click, double deltaX, double deltaY) {
        if (selectionPane != null) selectionPane.mouseDragged(click, deltaX, deltaY);
        else if (draggingEditor && editor != null) editor.mouseDragged(click, deltaX, deltaY);
    }

    @Override
    public void mouseScrolled(double x, double y, double amount) {
        if (selectionPane != null) selectionPane.mouseScrolled(x, y, amount);
        else if (revealed() && deleteConfirmation == null && deletingRow == null && insideContent(x, y)) {
            scroll = Mth.clamp(scroll - (int) (amount * ROW_HEIGHT), 0, Math.max(0, listHeight - contentH));
        }
    }

    @Override
    public void charTyped(CharacterEvent input) {
        if (selectionPane != null) selectionPane.charTyped(input);
        else if (editor != null) editor.charTyped(input);
    }

    @Override
    public boolean preeditUpdated(PreeditEvent input) {
        if (selectionPane != null) {
            selectionPane.preeditUpdated(input);
            return true;
        }
        if (editor == null) return false;
        editor.preeditUpdated(input);
        return true;
    }

    private static final class Row {
        private final RefillModule.Entry entry;
        private final RouteNodeAnimation appearance = new RouteNodeAnimation();
        private final RouteButtonComponent item = new RouteButtonComponent();
        private final RouteButtonComponent target = new RouteButtonComponent();
        private final RouteButtonComponent mode = new RouteButtonComponent();
        private final RouteButtonComponent threshold = new RouteButtonComponent();
        private final RouteButtonComponent hotkey = new RouteButtonComponent();
        private final RouteButtonComponent islands = new RouteButtonComponent();
        private final RouteButtonComponent delete = new RouteButtonComponent();
        private int x, y, width;
        private boolean autoLayout;
        private float modeFrom, modeProgress;
        private long modeChangedAt;

        private Row(RefillModule.Entry entry) {
            this.entry = entry;
            autoLayout = entry.auto;
            modeFrom = entry.auto ? 1 : 0;
        }

        private float height(long now) {
            return ROW_HEIGHT * appearance.remaining(now);
        }

        private void layout(int x, int y, int width, long now) {
            this.x = x;
            this.y = y;
            this.width = width;

            modeProgress = AnimationUtil.lerp(AnimationUtil.easeOutCubic((now - modeChangedAt) / (float) MODE_ANIMATION_MS),
                    modeFrom, autoLayout ? 1 : 0);
            if (autoLayout != entry.auto) {
                modeFrom = modeProgress;
                autoLayout = entry.auto;
                modeChangedAt = now;
            }

            int buttonY = y + 7;
            int inner = Math.max(0, width - 48);
            int itemWidth = Math.min(150, inner / 3);
            int targetWidth = Math.min(56, inner / 5);
            int modeWidth = Math.min(50, inner / 5);
            int itemX = x + 6;
            int targetX = itemX + itemWidth + 4;
            int modeX = targetX + targetWidth + 4;
            int trailingX = modeX + modeWidth + 4;
            int trailingWidth = inner - itemWidth - targetWidth - modeWidth;
            int fieldWidth = Math.round(AnimationUtil.lerp(modeProgress, trailingWidth, Math.min(82, trailingWidth / 2)));
            item.bounds(itemX, buttonY, itemWidth, 22);
            target.bounds(targetX, buttonY, targetWidth, 22);
            mode.bounds(modeX, buttonY, modeWidth, 22);
            hotkey.bounds(trailingX, buttonY, fieldWidth, 22);
            threshold.bounds(trailingX, buttonY, fieldWidth, 22);
            islands.bounds(trailingX + fieldWidth + 4, buttonY, Math.max(0, trailingWidth - fieldWidth - 4), 22);
            delete.bounds(x + width - 26, buttonY, 20, 22);
        }
    }
}
