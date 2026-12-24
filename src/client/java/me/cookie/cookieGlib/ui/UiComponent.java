package me.cookie.cookieGlib.ui;

import com.mojang.blaze3d.platform.cursor.CursorType;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import org.jetbrains.annotations.Nullable;

/** GUI 组件的尺寸、位置和输入协议，鼠标事件使用界面的逻辑坐标。 */
public abstract class UiComponent {

    public static final int FILL = -1;
    public static final int CONTENT = -2;

    protected int x;
    protected int y;
    protected int width;
    protected int height;
    protected boolean hovered;
    protected int widthRule;
    protected int heightRule;
    int topMargin;
    int bottomMargin;
    @Nullable UiContainer parent;
    private CursorType cursor = CursorType.DEFAULT;
    private boolean layoutDirty = true;
    private int availableWidth;
    private int availableHeight;
    private int measuredHeight = -1;

    /** 设置固定尺寸、填充父容器或按内容取高。 */
    public final void sizing(int widthRule, int heightRule) {
        if (this.widthRule == widthRule && this.heightRule == heightRule) {
            return;
        }
        if (this.heightRule != heightRule) {
            measuredHeight = -1;
        }
        this.widthRule = widthRule;
        this.heightRule = heightRule;
        invalidateLayout();
    }

    /** 更新宽度规则并重新测量布局。 */
    public final void horizontalSizing(int widthRule) {
        sizing(widthRule, heightRule);
    }

    /** 设置垂直外边距。 */
    public final void verticalMargins(int top, int bottom) {
        if (topMargin == top && bottomMargin == bottom) {
            return;
        }
        topMargin = top;
        bottomMargin = bottom;
        invalidateLayout();
    }

    /** 更新光标样式。 */
    public final void cursorStyle(CursorType cursor) {
        this.cursor = cursor;
    }

    /** 返回指针在该组件上时使用的光标。 */
    public CursorType cursorAt(double mouseX, double mouseY) {
        return cursor;
    }

    /** 返回组件当前所属的容器。 */
    public final @Nullable UiContainer parent() {
        return parent;
    }

    /** 仅在可用尺寸或本分支布局变化时重新测量。 */
    final void measure(int availableWidth, int availableHeight) {
        if (!layoutDirty && this.availableWidth == availableWidth && this.availableHeight == availableHeight) {
            return;
        }
        layoutDirty = false;
        this.availableWidth = availableWidth;
        this.availableHeight = availableHeight;
        layout(availableWidth, availableHeight);
    }

    /** 应用本地尺寸规则，保留由组件动画产生的高度。 */
    void layout(int availableWidth, int availableHeight) {
        width = widthRule == FILL ? Math.max(0, availableWidth) : Math.max(0, widthRule);
        int nextHeight = heightRule == FILL ? Math.max(0, availableHeight) : Math.max(0, heightRule);
        if (measuredHeight != nextHeight) {
            measuredHeight = nextHeight;
            height = nextHeight;
        }
    }

    /** 仅将新的失效状态传给父容器，合并同一批布局修改。 */
    final void invalidateLayout() {
        if (layoutDirty) {
            return;
        }
        layoutDirty = true;
        if (parent != null) {
            parent.invalidateLayout();
        }
    }

    /** 返回组件左边界。 */
    public final int x() {
        return x;
    }

    /** 返回组件上边界。 */
    public final int y() {
        return y;
    }

    /** 返回当前宽度。 */
    public final int width() {
        return width;
    }

    /** 返回当前高度。 */
    public final int height() {
        return height;
    }

    /** 移动组件，容器同步移动后代。 */
    public void moveTo(int x, int y) {
        this.x = x;
        this.y = y;
    }

    /** 更新横坐标。 */
    public final void updateX(int x) {
        moveTo(x, y);
    }

    /** 更新纵坐标。 */
    public final void updateY(int y) {
        moveTo(x, y);
    }

    /** 判断指针是否位于组件的命中范围。 */
    public boolean isInBoundingBox(double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    /** 返回组件在逻辑坐标中的边界。 */
    public ScreenRectangle getRectangle() {
        return new ScreenRectangle(x, y, width, height);
    }

    /** 更新组件动画。 */
    public void update(float delta, int mouseX, int mouseY) {
    }

    /** 提取当前帧的绘制命令。 */
    public abstract void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, float delta);

    /** 处理一次指针按下。 */
    public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
        return false;
    }

    /** 处理已捕获指针的拖动。 */
    public boolean onMouseDrag(MouseButtonEvent click, double deltaX, double deltaY) {
        return false;
    }

    /** 结束已捕获指针的操作。 */
    public boolean onMouseUp(MouseButtonEvent click) {
        return false;
    }

    /** 处理焦点组件收到的按键。 */
    public boolean onKeyPress(KeyEvent input) {
        return false;
    }

    /** 处理焦点组件收到的字符。 */
    public boolean onCharTyped(CharacterEvent input) {
        return false;
    }

    /** 更新焦点组件的输入法预编辑文本。 */
    public boolean preeditUpdated(@Nullable PreeditEvent input) {
        return false;
    }

    /** 判断组件能否通过指定方式接收焦点。 */
    public boolean canFocus(FocusSource source) {
        return false;
    }

    /** 判断本组件获得焦点时是否需要开启系统文本输入（SDL TextInput / IME）。 */
    public boolean acceptsTextInput() {
        return false;
    }

    /** 返回输入法候选框应跟随的逻辑坐标区域，默认使用组件自身边界。 */
    public @Nullable ScreenRectangle textInputArea() {
        return getRectangle();
    }

    /** 在焦点进入时准备编辑状态。 */
    public void onFocusGained(FocusSource source) {
    }

    /** 在焦点离开时结束编辑状态。 */
    public void onFocusLost() {
    }

    /** 标记焦点来自指针或键盘导航。 */
    public enum FocusSource {
        MOUSE_CLICK,
        KEYBOARD_CYCLE
    }
}
