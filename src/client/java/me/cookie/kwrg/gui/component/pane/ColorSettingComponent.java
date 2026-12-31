package me.cookie.kwrg.gui.component.pane;

import me.cookie.cookieGlib.ui.UiColorPicker;
import me.cookie.cookieGlib.ui.UiComponent;
import me.cookie.cookieGlib.ui.UiContainer;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.UndoablePane;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.util.ColorUtil;

import java.util.function.Consumer;

public class ColorSettingComponent extends UiContainer implements UndoablePane {

    private final UiColorPicker picker;

    private int currentRgbInt = GuiThemeService.pickerDefault();

    public ColorSettingComponent(String initialColorStr, Consumer<String> onColorChanged) {
        this(initialColorStr, onColorChanged, true);
    }

    public ColorSettingComponent(String initialColorStr, Consumer<String> onColorChanged, boolean showInfoPanes) {
        this(initialColorStr, onColorChanged, showInfoPanes, null);
    }

    /**
     * 传入自定义 Pane 时，showInfoPanes 自动设为 false
     *
     * @param initialColorStr 初始颜色
     * @param onColorChanged  颜色保存回调
     * @param onPickerUpdated 调色盘改动时回调
     * @param customPanes     自定义 Pane 列表
     */
    public ColorSettingComponent(String initialColorStr, Consumer<String> onColorChanged,
                                 Consumer<String> onPickerUpdated, UiComponent... customPanes) {
        this(initialColorStr, onColorChanged, false, onPickerUpdated, customPanes);
    }

    private ColorSettingComponent(String initialColorStr, Consumer<String> onColorChanged,
                                  boolean showInfoPanes, Consumer<String> onPickerUpdated, UiComponent... customPanes) {
        super(FILL, CONTENT);
        this.verticalMargins(2, 0);

        boolean hasCustom = customPanes != null && customPanes.length > 0;
        boolean effectiveShowInfo = !hasCustom && showInfoPanes;

        java.awt.Color currentColor = ColorUtil.parseSingleColor(initialColorStr);
        if (currentColor != null) {
            this.currentRgbInt = currentColor.getRGB() & 0xFFFFFF;
        }

        this.picker = new UiColorPicker(this.currentRgbInt, rgb -> {
            this.currentRgbInt = rgb;
            String hex = getHex();
            if (onPickerUpdated != null) {
                onPickerUpdated.accept(hex);
            }
            if (onColorChanged != null) {
                onColorChanged.accept(hex);
            }
        });
        this.picker.setHistoryListener(new UiColorPicker.HistoryListener() {
            @Override
            public void onRecord() {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(ColorSettingComponent.this);
                if (owner != null) owner.recordPaneEdit(ColorSettingComponent.this);
            }

            @Override
            public void onUndo() {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(ColorSettingComponent.this);
                if (owner != null) owner.syncDirectPaneUndo(ColorSettingComponent.this);
            }

            @Override
            public void onRedo() {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(ColorSettingComponent.this);
                if (owner != null) owner.syncDirectPaneRedo(ColorSettingComponent.this);
            }

            @Override
            public void onDiscardLastRecord() {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(ColorSettingComponent.this);
                if (owner != null) owner.discardLastPaneEdit(ColorSettingComponent.this);
            }
        });
        this.picker.verticalMargins(0, effectiveShowInfo || hasCustom ? 6 : 2);
        this.child(this.picker);

        // 挂载自定义 Pane
        if (hasCustom) {
            for (UiComponent pane : customPanes) {
                if (pane != null) {
                    this.child(pane);
                }
            }
        } else if (effectiveShowInfo) {
            this.child(new TextInfoPaneComponent("HEX", this::getHex));
            this.child(new TextInfoPaneComponent("RGB", this::getRgb));
        }
    }

    /** 同步外部颜色，保留独立的设置保存回调。 */
    public void setColorFromExternal(String colorStr, Consumer<String> onColorChanged) {
        java.awt.Color c = ColorUtil.parseSingleColor(colorStr);
        if (c == null) return;

        int newRgb = c.getRGB() & 0xFFFFFF;
        if (this.currentRgbInt == newRgb) return;

        this.currentRgbInt = newRgb;
        this.picker.setColor(this.currentRgbInt);

        String hex = getHex();
        if (onColorChanged != null) {
            onColorChanged.accept(hex);
        }
    }

    /** 以可撤销方式设置颜色，供预设或重置使用。 */
    public void applyColorUndoable(String colorStr) {
        java.awt.Color c = ColorUtil.parseSingleColor(colorStr);
        if (c == null) return;
        this.picker.applyColorUndoable(c.getRGB() & 0xFFFFFF);
    }

    @Override
    public boolean undo() {
        return this.picker.undo();
    }

    @Override
    public boolean redo() {
        return this.picker.redo();
    }

    @Override
    public boolean canUndo() {
        return this.picker.canUndo();
    }

    @Override
    public boolean canRedo() {
        return this.picker.canRedo();
    }

    public String getHex() {
        return String.format("#%06X", this.currentRgbInt);
    }

    public String getRgb() {
        int r = (this.currentRgbInt >> 16) & 0xFF;
        int g = (this.currentRgbInt >> 8) & 0xFF;
        int b = this.currentRgbInt & 0xFF;
        return String.format("rgb(%d, %d, %d)", r, g, b);
    }

    public int getRgbInt() {
        return this.currentRgbInt;
    }

}
