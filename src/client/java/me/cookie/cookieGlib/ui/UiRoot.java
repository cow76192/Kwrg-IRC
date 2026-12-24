package me.cookie.cookieGlib.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** 根组件统一处理布局刷新、命中测试、指针捕获和键盘焦点。 */
public final class UiRoot extends UiContainer {

    /** 系统文本输入后端，默认接入 Minecraft 的 TextInputManager 与预编辑同步。 */
    interface TextInputHost {
        void onFocusChange(GuiEventListener listener, boolean focused);
        void setInputArea(int x0, int y0, int x1, int y1);
    }

    private static final TextInputHost MINECRAFT_TEXT_INPUT = new TextInputHost() {
        @Override
        public void onFocusChange(GuiEventListener listener, boolean focused) {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                client.onTextInputFocusChange(listener, focused);
            }
        }

        @Override
        public void setInputArea(int x0, int y0, int x1, int y1) {
            Minecraft client = Minecraft.getInstance();
            if (client != null && client.textInputManager() != null) {
                client.textInputManager().setTextInputArea(x0, y0, x1, y1);
            }
        }
    };

    private @Nullable UiComponent focused;
    private @Nullable UiComponent pressed;
    private int pressedButton;
    private @Nullable UiComponent textInputTarget;
    private @Nullable GuiEventListener textInputOwner;
    private float renderScale = 1.0f;
    private final TextInputHost textInputHost;

    /** 创建全屏自由布局。 */
    public UiRoot() {
        this(MINECRAFT_TEXT_INPUT);
    }

    UiRoot(@Nullable TextInputHost textInputHost) {
        super(FILL, FILL, false);
        this.textInputHost = textInputHost != null ? textInputHost : MINECRAFT_TEXT_INPUT;
    }

    /** 窗口或 GUI 比例改变时重新测量，保留已有组件和动画。 */
    public void resize(int width, int height) {
        if (this.width == width && this.height == height) {
            return;
        }
        this.width = width;
        this.height = height;
    }

    /** 在下一次输入或绘制前应用待处理的布局变化。 */
    private void ensureLayout() {
        measure(width, height);
    }

    /** 以界面中心为原点缩放，换算鼠标坐标并绘制当前帧。 */
    public void drawScaledFrame(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, float scale,
                                boolean pointerActive) {
        this.renderScale = scale;
        int logicalX = (int) Math.round(toLogicalX(mouseX, scale));
        int logicalY = (int) Math.round(toLogicalY(mouseY, scale));
        float delta = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaTicks();
        float centerX = width / 2.0f;
        float centerY = height / 2.0f;
        var pose = graphics.pose();

        pose.pushMatrix();
        try {
            pose.translate(centerX, centerY);
            pose.scale(scale, scale);
            pose.translate(-centerX, -centerY);
            drawFrame(graphics, logicalX, logicalY, partialTick, delta, pointerActive);
        } finally {
            pose.popMatrix();
        }
    }

    /** 将屏幕横坐标换算为缩放前的组件坐标。 */
    public double toLogicalX(double screenX, float scale) {
        return toLogicalCoordinate(screenX, width / 2.0, scale);
    }

    /** 将屏幕纵坐标换算为缩放前的组件坐标。 */
    public double toLogicalY(double screenY, float scale) {
        return toLogicalCoordinate(screenY, height / 2.0, scale);
    }

    /** 将组件逻辑横坐标换算为缩放后的屏幕坐标。 */
    public double toScreenX(double logicalX, float scale) {
        return toScreenCoordinate(logicalX, width / 2.0, scale);
    }

    /** 将组件逻辑纵坐标换算为缩放后的屏幕坐标。 */
    public double toScreenY(double logicalY, float scale) {
        return toScreenCoordinate(logicalY, height / 2.0, scale);
    }

    /** 以指定中心点为基准逆向换算缩放。 */
    private static double toLogicalCoordinate(double coordinate, double center, float scale) {
        if (Math.abs(scale - 1.0f) < 0.001f) {
            return coordinate;
        }
        return center + (coordinate - center) / scale;
    }

    /** 以指定中心点为基准正向换算缩放。 */
    private static double toScreenCoordinate(double coordinate, double center, float scale) {
        if (Math.abs(scale - 1.0f) < 0.001f) {
            return coordinate;
        }
        return center + (coordinate - center) * scale;
    }

    /** 推进组件动画、提交界面并更新鼠标样式。 */
    public void drawFrame(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, float delta,
                          boolean pointerActive) {
        ensureLayout();
        UiComponent hovered = pointerActive ? hit(this, mouseX, mouseY) : null;
        updateTree(this, hovered, delta, mouseX, mouseY);
        draw(graphics, mouseX, mouseY, partialTick, delta);
        syncTextInput();
        if (hovered != null && belongsTo(this, hovered)) {
            graphics.requestCursor(hovered.cursorAt(mouseX, mouseY));
        }
    }

    /** 指针只会悬停在最上层的可命中组件上。 */
    private static void updateTree(UiComponent component, @Nullable UiComponent hovered, float delta, int x, int y) {
        component.hovered = component == hovered;
        component.update(delta, x, y);
        if (component instanceof UiContainer container) {
            for (UiComponent child : container.snapshot()) {
                if (child.parent == container) {
                    updateTree(child, hovered, delta, x, y);
                }
            }
        }
    }

    /** 从最后绘制的节点向前检查，并遵循容器的滚动裁剪。 */
    private static @Nullable UiComponent hit(UiContainer container, double x, double y) {
        if (!container.childViewportContains(x, y)) {
            return null;
        }
        UiComponent[] nodes = container.snapshot();
        for (int i = nodes.length - 1; i >= 0; i--) {
            UiComponent child = nodes[i];
            if (child.parent != container || !child.isInBoundingBox(x, y)) {
                continue;
            }
            if (child instanceof UiContainer nested) {
                UiComponent inner = hit(nested, x, y);
                if (inner != null) {
                    return inner;
                }
            }
            return child;
        }
        return null;
    }

    /** 将点击派发给命中的组件，成功后捕获同一按键的拖动和释放。 */
    public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        ensureLayout();
        UiComponent target = hit(this, click.x(), click.y());
        focus(target != null && target.canFocus(FocusSource.MOUSE_CLICK) ? target : null, FocusSource.MOUSE_CLICK);
        for (UiComponent node = target; node != null && node != this && belongsTo(this, node); node = node.parent) {
            if (node.onMouseDown(click, doubled)) {
                if (belongsTo(this, node)) {
                    pressed = node;
                    pressedButton = click.button();
                }
                syncTextInput();
                return true;
            }
        }
        return false;
    }

    /** 指针离开组件或视口后，仍将拖动发送给按下时的组件。 */
    public boolean mouseDragged(MouseButtonEvent click, double dx, double dy) {
        return pressed != null && pressedButton == click.button() && pressed.onMouseDrag(click, dx, dy);
    }

    /** 转发按键释放并结束捕获。 */
    public boolean mouseReleased(MouseButtonEvent click) {
        if (pressed == null || pressedButton != click.button()) {
            return false;
        }
        UiComponent previous = pressed;
        pressed = null;
        return previous.onMouseUp(click);
    }

    /** Tab 在可见组件间循环，Alt 和方向键将焦点移动到对应方向。 */
    public boolean keyPressed(KeyEvent input) {
        if (input.hasAltDown() && (input.isLeft() || input.isRight() || input.isUp() || input.isDown())) {
            return moveFocus(input);
        }
        if (focused != null && focused.onKeyPress(input)) {
            syncTextInput();
            return true;
        }
        if (input.key() != InputConstants.KEY_TAB) {
            return false;
        }
        ensureLayout();
        List<UiComponent> targets = new ArrayList<>();
        collectFocusTargets(this, targets);
        if (targets.isEmpty()) {
            return false;
        }
        int current = targets.indexOf(focused);
        int offset = input.hasShiftDown() ? -1 : 1;
        int next = current < 0 && offset < 0 ? targets.size() - 1 : Math.floorMod(current + offset, targets.size());
        focus(targets.get(next), FocusSource.KEYBOARD_CYCLE);
        return true;
    }

    /** 在指定方向上选择最近的组件，以另一轴的距离打破平局。 */
    private boolean moveFocus(KeyEvent input) {
        UiComponent current = focused;
        if (current == null) {
            return false;
        }
        ensureLayout();
        List<UiComponent> targets = new ArrayList<>();
        collectFocusTargets(this, targets);
        boolean horizontal = input.isLeft() || input.isRight();
        int direction = input.isRight() || input.isDown() ? 1 : -1;
        double centerX = current.x + current.width * 0.5;
        double centerY = current.y + current.height * 0.5;
        double closestAlong = Double.POSITIVE_INFINITY;
        double closestAcross = Double.POSITIVE_INFINITY;
        UiComponent closest = current;
        for (UiComponent target : targets) {
            double dx = target.x + target.width * 0.5 - centerX;
            double dy = target.y + target.height * 0.5 - centerY;
            double along = (horizontal ? dx : dy) * direction;
            double across = Math.abs(horizontal ? dy : dx);
            if (along > 0 && (along < closestAlong || (along == closestAlong && across < closestAcross))) {
                closest = target;
                closestAlong = along;
                closestAcross = across;
            }
        }
        focus(closest, FocusSource.KEYBOARD_CYCLE);
        return true;
    }

    /** 收集滚动视口中可以接收键盘焦点的组件。 */
    private static void collectFocusTargets(UiContainer container, List<UiComponent> targets) {
        for (UiComponent child : container.snapshot()) {
            if (!container.childVisible(child)) {
                continue;
            }
            if (child.canFocus(FocusSource.KEYBOARD_CYCLE)) {
                targets.add(child);
            }
            if (child instanceof UiContainer nested) {
                collectFocusTargets(nested, targets);
            }
        }
    }

    /** 将字符转发给焦点组件。 */
    public boolean charTyped(CharacterEvent input) {
        if (focused == null || !focused.onCharTyped(input)) {
            return false;
        }
        syncTextInput();
        return true;
    }

    /** 将输入法预编辑内容转发给焦点组件。 */
    @Override
    public boolean preeditUpdated(@Nullable PreeditEvent input) {
        return focused != null && focused.preeditUpdated(input);
    }

    /** 失焦回调可能重建组件树，回调结束后再确认目标仍挂载。 */
    private void focus(@Nullable UiComponent target, FocusSource source) {
        if (focused == target) {
            syncTextInput();
            return;
        }
        UiComponent previous = focused;
        focused = null;
        stopTextInput();
        if (previous != null) {
            previous.onFocusLost();
        }
        if (target != null && belongsTo(this, target)) {
            focused = target;
            target.onFocusGained(source);
        }
        syncTextInput();
    }

    /** 同步当前焦点组件的 SDL 文本输入状态和候选框区域。 */
    void syncTextInput() {
        UiComponent desired = (focused != null && belongsTo(this, focused) && focused.acceptsTextInput())
                ? focused
                : null;
        if (textInputTarget != desired) {
            stopTextInput();
            if (desired != null && focused == desired && belongsTo(this, desired) && desired.acceptsTextInput()) {
                GuiEventListener nextOwner = new ComponentTextInputHandle(desired);
                nextOwner.setFocused(true);
                textInputTarget = desired;
                textInputOwner = nextOwner;
                textInputHost.onFocusChange(nextOwner, true);
            }
        }
        if (textInputTarget != null) {
            updateTextInputArea(textInputTarget);
        }
    }

    /** 释放当前组件持有的系统文本输入焦点。 */
    private void stopTextInput() {
        GuiEventListener previousOwner = textInputOwner;
        textInputTarget = null;
        textInputOwner = null;
        if (previousOwner != null) {
            previousOwner.setFocused(false);
            textInputHost.onFocusChange(previousOwner, false);
        }
    }

    /** 将组件提供的逻辑光标区域换算到当前缩放后的屏幕坐标。 */
    private void updateTextInputArea(UiComponent target) {
        ScreenRectangle area = target.textInputArea();
        if (area == null || area.width() <= 0 || area.height() <= 0) {
            return;
        }
        int x0 = (int) Math.round(toScreenX(area.left(), renderScale));
        int y0 = (int) Math.round(toScreenY(area.top(), renderScale));
        int x1 = Math.max(x0 + 1, (int) Math.round(toScreenX(area.right(), renderScale)));
        int y1 = Math.max(y0 + 1, (int) Math.round(toScreenY(area.bottom(), renderScale)));
        textInputHost.setInputArea(x0, y0, x1, y1);
    }

    /** 关闭或覆盖界面时释放焦点及指针。 */
    public void resetInput() {
        pressed = null;
        focus(null, FocusSource.MOUSE_CLICK);
        stopTextInput();
    }

    /** 释放已卸载子树中持有的输入。 */
    void detached(UiComponent subtree) {
        if (belongsTo(subtree, pressed)) {
            pressed = null;
        }
        if (belongsTo(subtree, focused)) {
            focus(null, FocusSource.MOUSE_CLICK);
        }
    }

    /** 检查组件是否仍属于指定子树。 */
    private static boolean belongsTo(UiComponent subtree, @Nullable UiComponent component) {
        for (UiComponent node = component; node != null; node = node.parent) {
            if (node == subtree) {
                return true;
            }
        }
        return false;
    }

    /** 为焦点组件向 Minecraft.onTextInputFocusChange 提供统一的 GuiEventListener 句柄。 */
    private static final class ComponentTextInputHandle implements GuiEventListener {
        private final UiComponent component;
        private boolean focused;

        private ComponentTextInputHandle(UiComponent component) {
            this.component = component;
        }

        @Override
        public boolean preeditUpdated(@Nullable PreeditEvent event) {
            return component.preeditUpdated(event);
        }

        @Override
        public ScreenRectangle getRectangle() {
            ScreenRectangle area = component.textInputArea();
            return area != null ? area : component.getRectangle();
        }

        @Override
        public void setFocused(boolean focused) {
            this.focused = focused;
        }

        @Override
        public boolean isFocused() {
            return focused;
        }
    }
}
