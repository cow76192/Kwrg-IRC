package me.cookie.cookieGlib.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorType;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import me.cookie.cookieGlib.CookieGui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.util.Mth;

import java.awt.Color;
import java.util.function.IntConsumer;

/** RGB 调色盘，支持在饱和度区域和色相条中连续拖动。 */
public final class UiColorPicker extends UiComponent {

    private static final int HUE_WIDTH = 12;
    private static final int GAP = 6;
    private static final int[] SPECTRUM = {
            0xFFFF0000, 0xFFFF00FF, 0xFF0000FF, 0xFF00FFFF, 0xFF00FF00, 0xFFFFFF00, 0xFFFF0000
    };

    private final IntConsumer changed;
    private float hue;
    private float saturation;
    private float brightness;
    private int rgb;
    private boolean draggingHue;

    /** 设置初始色，回调仅在指针实际改变 RGB 时执行。 */
    public UiColorPicker(int rgb, IntConsumer changed) {
        this.changed = changed;
        setColor(rgb);
        sizing(FILL, 120);
    }

    /** 同步外部颜色，不触发用户输入回调。 */
    public void setColor(int rgb) {
        this.rgb = rgb & 0xFFFFFF;
        float[] hsv = Color.RGBtoHSB((rgb >>> 16) & 255, (rgb >>> 8) & 255, rgb & 255, null);
        hue = hsv[0];
        saturation = hsv[1];
        brightness = hsv[2];
    }

    /** 绘制色板、色相条及两个指示框。 */
    @Override
    public void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, float delta) {
        int colorWidth = colorWidth();
        int innerHeight = height - 2;
        if (colorWidth <= 0 || innerHeight <= 0) {
            return;
        }
        int left = x + 1;
        int top = y + 1;
        int hueLeft = hueLeft();
        int currentHue = Color.HSBtoRGB(hue, 1, 1);
        CookieGui.saturationValue(graphics, left, top, colorWidth, innerHeight, currentHue);

        for (int i = 0; i < SPECTRUM.length - 1; i++) {
            float y1 = top + (float) innerHeight * i / (SPECTRUM.length - 1);
            float y2 = top + (float) innerHeight * (i + 1) / (SPECTRUM.length - 1);
            CookieGui.gradient(graphics, hueLeft, y1, hueLeft + HUE_WIDTH, y2,
                    SPECTRUM[i], SPECTRUM[i], SPECTRUM[i + 1], SPECTRUM[i + 1]);
        }
        outline(graphics, Math.round(left + saturation * (colorWidth - 1)) - 1,
                Math.round(top + (1 - brightness) * (innerHeight - 1)) - 1, 3, 3);
        outline(graphics, hueLeft - 1, Math.round(top + (1 - hue) * (innerHeight - 1)) - 1, HUE_WIDTH + 2, 3);
    }

    /** 绘制选择标记，透明度随父面板传递。 */
    private static void outline(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        CookieGui.fill(graphics, x, y, x + width, y + 1, 0xFFFFFFFF);
        CookieGui.fill(graphics, x, y + height - 1, x + width, y + height, 0xFFFFFFFF);
        CookieGui.fill(graphics, x, y + 1, x + 1, y + height - 1, 0xFFFFFFFF);
        CookieGui.fill(graphics, x + width - 1, y + 1, x + width, y + height - 1, 0xFFFFFFFF);
    }

    /** 指针进入可拖动的色域时使用移动光标。 */
    @Override
    public CursorType cursorAt(double mouseX, double mouseY) {
        return mouseX <= x + 1 + colorWidth() || mouseX >= hueLeft() ? CursorTypes.RESIZE_ALL : CursorType.DEFAULT;
    }

    /** 在按下时确定拖动的区域。 */
    @Override
    public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
        if (click.button() != InputConstants.MOUSE_BUTTON_LEFT || colorWidth() <= 0 || height <= 2) {
            return false;
        }
        draggingHue = click.x() >= hueLeft();
        updateColor(click);
        return true;
    }

    /** 拖动离开色域后将颜色限制在边界内。 */
    @Override
    public boolean onMouseDrag(MouseButtonEvent click, double dx, double dy) {
        updateColor(click);
        return true;
    }

    /** 根据锁定的区域更新 HSV，再将 RGB 发给调用者。 */
    private void updateColor(MouseButtonEvent click) {
        float vertical = 1 - Mth.clamp((float) (click.y() - y - 1) / (height - 2), 0, 1);
        if (draggingHue) {
            hue = vertical;
        } else {
            saturation = Mth.clamp((float) (click.x() - x - 1) / colorWidth(), 0, 1);
            brightness = vertical;
        }
        int next = Color.HSBtoRGB(hue, saturation, brightness) & 0xFFFFFF;
        if (rgb != next) {
            rgb = next;
            changed.accept(next);
        }
    }

    /** 返回色域宽度。 */
    private int colorWidth() {
        return width - 2 - HUE_WIDTH - GAP;
    }

    /** 返回垂直色相条的左边界。 */
    private int hueLeft() {
        return x + width - 1 - HUE_WIDTH;
    }

}
