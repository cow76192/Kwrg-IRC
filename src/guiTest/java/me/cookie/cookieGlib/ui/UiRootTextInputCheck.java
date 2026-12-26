package me.cookie.cookieGlib.ui;

import me.cookie.kwrg.gui.component.pane.SlotInputPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInputPaneComponent;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * CookieGLib UiRoot 统一管理文本输入焦点与 SlotInputPaneComponent / TextInputPaneComponent 的回归测试。
 */
public final class UiRootTextInputCheck {

    private UiRootTextInputCheck() {}

    public static void main(String[] args) {
        slotClickFocusEnablesTextInputAndEdits();
        slotTabCycleAndMultiSlotEditing();
        slotRangeConstructorEditingDraggingAndNormalization();
        slotLeftEditableUnicodeAndPreedit();
        textInputPaneAndReadOnlyButtonMode();
        nonTextFocusableDoesNotEnableTextInput();
        focusTransferResetDetachAndSubmitRebuild();
        scaledCoordinateRoundTrip();
        defaultHostIsNullSafeWithoutMinecraftClient();
        System.out.println("UiRootTextInputCheck passed.");
    }

    private static void slotClickFocusEnablesTextInputAndEdits() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 160);

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        SlotInputPaneComponent pane = new SlotInputPaneComponent(
                "速度",
                new String[]{"1.00"},
                new String[]{"x"},
                null,
                null
        ).bounds(new double[][]{{-10.0, 10.0}}).precision(2);
        panel.child(pane);
        root.child(panel);
        layout(root);

        // 未聚焦时文本输入未开启，字符不会送达。
        textInput.typeText(root, "5");
        check(!textInput.enabled, "聚焦前不应开启文本输入");
        check("1.00".equals(pane.getSlotValues()[0]), "未聚焦时不应修改槽位值");

        // 点击槽位区域应由 UiRoot 开启文本输入并上报输入区域。
        check(leftClick(root, pane.x() + 140, pane.y() + 12), "左键点击应命中 SlotInputPaneComponent");
        check(textInput.enabled && textInput.owner != null && textInput.owner.isFocused(),
                "点击聚焦后 UiRoot 必须开启文本输入");
        check(textInput.areaUpdates > 0 && textInput.lastX1 > textInput.lastX0 && textInput.lastY1 > textInput.lastY0,
                "聚焦后应更新文本输入区域");

        // 有数值边界时，非法字母不应破坏选区或修改内容。
        textInput.typeText(root, "a");
        check("1.00".equals(pane.getSlotValues()[0]), "数值槽位应忽略非法字符");

        // 合法字符替换全选内容并支持负号与小数点。
        textInput.typeText(root, "-2.5");
        check("-2.5".equals(pane.getSlotValues()[0]), "开启文本输入后应能正常输入负号、数字与小数点: " + pane.getSlotValues()[0]);

        // 退格后继续输入。
        check(root.keyPressed(key(GLFW.GLFW_KEY_BACKSPACE)), "退格键应生效");
        textInput.typeText(root, "75");
        check("-2.75".equals(pane.getSlotValues()[0]), "退格并续输后值应为 -2.75: " + pane.getSlotValues()[0]);

        // Ctrl+A 后输入超上限数值应钳制到最大值。
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_A)), "Ctrl+A 应生效");
        textInput.typeText(root, "50");
        check("10.00".equals(pane.getSlotValues()[0]), "超上限输入应钳制为 10.00: " + pane.getSlotValues()[0]);

        // 点击空白处失焦，必须停止文本输入且后续字符不再进入。
        leftClick(root, 230, 150);
        check(!textInput.enabled && textInput.owner == null, "失焦后 UiRoot 必须停止文本输入");
        textInput.typeText(root, "1");
        check("10.00".equals(pane.getSlotValues()[0]), "失焦后不应再接收字符输入");
    }

    private static void slotTabCycleAndMultiSlotEditing() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 160);

        AtomicInteger submits = new AtomicInteger();
        AtomicReference<String[]> lastSubmit = new AtomicReference<>();

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        SlotInputPaneComponent pane = new SlotInputPaneComponent(
                "#RRGGBB",
                new String[]{"10", "20", "30"},
                new String[]{"", "", ""},
                values -> {
                    submits.incrementAndGet();
                    lastSubmit.set(values.clone());
                },
                null
        ).bounds(new int[][]{{0, 255}, {0, 255}, {0, 255}});
        panel.child(pane);
        root.child(panel);
        layout(root);

        // 通过 Tab 键盘导航聚焦时同样必须开启文本输入。
        check(root.keyPressed(key(GLFW.GLFW_KEY_TAB)), "Tab 应聚焦到 SlotInputPaneComponent");
        check(textInput.enabled && textInput.owner != null, "键盘 Tab 聚焦后 UiRoot 必须开启文本输入");

        textInput.typeText(root, "128");
        check(root.keyPressed(key(GLFW.GLFW_KEY_TAB)), "组件内 Tab 应切换到第 2 槽");
        check(textInput.enabled, "跨槽切换应保持文本输入开启");
        textInput.typeText(root, "64");

        check(root.keyPressed(key(GLFW.GLFW_KEY_TAB)), "组件内 Tab 应切换到第 3 槽");
        textInput.typeText(root, "300");
        check(Arrays.equals(pane.getSlotValues(), new String[]{"128", "64", "255"}),
                "三槽输入与上限钳制结果不符: " + Arrays.toString(pane.getSlotValues()));

        // Shift+Tab 回到第 2 槽，左移取消全选后 Delete 删除首字符再输入。
        check(root.keyPressed(new KeyEvent(GLFW.GLFW_KEY_TAB, 0, GLFW.GLFW_MOD_SHIFT)), "Shift+Tab 应回到第 2 槽");
        check(root.keyPressed(key(GLFW.GLFW_KEY_LEFT)), "Left 应将光标移至槽位开头");
        check(root.keyPressed(key(GLFW.GLFW_KEY_DELETE)), "Delete 应删除光标后字符");
        textInput.typeText(root, "9");
        check("94".equals(pane.getSlotValues()[1]), "光标编辑后第 2 槽应为 94: " + pane.getSlotValues()[1]);

        // 回车与小键盘回车提交。
        check(root.keyPressed(key(GLFW.GLFW_KEY_ENTER)), "Enter 应触发提交");
        check(root.keyPressed(key(GLFW.GLFW_KEY_KP_ENTER)), "Numpad Enter 应触发提交");
        check(submits.get() == 2 && Arrays.equals(lastSubmit.get(), new String[]{"128", "94", "255"}),
                "提交回调应收到最新槽位值");
    }

    private static void slotRangeConstructorEditingDraggingAndNormalization() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 160);

        AtomicReference<int[]> lastSubmit = new AtomicReference<>();
        AtomicReference<int[]> lastChanged = new AtomicReference<>();

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        // 传入倒序初始值与超界值，构造时应自动钳制并规范为 min <= max。
        SlotInputPaneComponent intRange = new SlotInputPaneComponent(
                "抛竿延迟",
                700,
                300,
                50,
                5000,
                "ms",
                (min, max) -> lastSubmit.set(new int[]{min, max}),
                (min, max) -> lastChanged.set(new int[]{min, max})
        ).dragStep(50.0).dragSensitivity(2.0);
        panel.child(intRange);
        root.child(panel);
        layout(root);

        check(Arrays.equals(intRange.getSlotValues(), new String[]{"300", "700"}),
                "整数范围构造应自动规范初始值顺序: " + Arrays.toString(intRange.getSlotValues()));

        // Tab 聚焦第一个槽位（最小值），向右拖拽超过最大值时应联动推高最大值。
        check(root.keyPressed(key(GLFW.GLFW_KEY_TAB)), "Tab 应聚焦到范围组件最小值槽");
        MouseButtonEvent dragEvent = new MouseButtonEvent(intRange.x() + 100, intRange.y() + 12,
                new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0));
        check(intRange.onMouseDrag(dragEvent, 20.0, 0.0), "拖拽范围槽应生效");
        intRange.onMouseUp(dragEvent);
        check(Arrays.equals(intRange.getSlotValues(), new String[]{"800", "800"}),
                "拖动最小值超过最大值时应联动推高最大值: " + Arrays.toString(intRange.getSlotValues()));
        check(lastChanged.get() != null && Arrays.equals(lastChanged.get(), new int[]{800, 800}),
                "拖拽联动后应通知变更回调");

        // Tab 切换到第二个槽位（最大值），向左拖拽低于最小值时应联动拉低最小值。
        check(root.keyPressed(key(GLFW.GLFW_KEY_TAB)), "Tab 应切换到范围组件最大值槽");
        check(intRange.onMouseDrag(dragEvent, -6.0, 0.0), "向左拖拽最大值槽应生效");
        intRange.onMouseUp(dragEvent);
        check(Arrays.equals(intRange.getSlotValues(), new String[]{"650", "650"}),
                "拖动最大值低于最小值时应联动拉低最小值: " + Arrays.toString(intRange.getSlotValues()));

        // 输入倒序区间并回车，应自动规范顺序并回调 (min, max)。
        check(root.keyPressed(key(GLFW.GLFW_KEY_TAB)), "Tab 应切回最小值槽");
        textInput.typeText(root, "900");
        check(root.keyPressed(key(GLFW.GLFW_KEY_TAB)), "Tab 应切到最大值槽");
        textInput.typeText(root, "400");
        check(root.keyPressed(key(GLFW.GLFW_KEY_ENTER)), "Enter 应提交并规范倒序范围");
        check(Arrays.equals(intRange.getSlotValues(), new String[]{"400", "900"}),
                "回车提交倒序范围后应规范为 [400, 900]: " + Arrays.toString(intRange.getSlotValues()));
        check(lastSubmit.get() != null && Arrays.equals(lastSubmit.get(), new int[]{400, 900}),
                "提交回调应收到规范后的整数范围");

        // 小数范围构造并指定小数位精度应准确保留区间值。
        AtomicReference<double[]> lastDoubleSubmit = new AtomicReference<>();
        SlotInputPaneComponent doubleRange = new SlotInputPaneComponent(
                "距离",
                0.25,
                0.75,
                0.0,
                2.0,
                2,
                "m",
                (min, max) -> lastDoubleSubmit.set(new double[]{min, max})
        );
        check(Arrays.equals(doubleRange.getSlotValues(), new String[]{"0.25", "0.75"}),
                "小数范围构造应准确保留精度: " + Arrays.toString(doubleRange.getSlotValues()));
        panel.child(doubleRange);
        layout(root);
        check(leftClick(root, doubleRange.x() + 140, doubleRange.y() + 12), "点击小数范围组件应命中");
        check(root.keyPressed(key(GLFW.GLFW_KEY_ENTER)), "小数范围回车提交应生效");
        check(lastDoubleSubmit.get() != null
                        && Math.abs(lastDoubleSubmit.get()[0] - 0.25) < 1e-6
                        && Math.abs(lastDoubleSubmit.get()[1] - 0.75) < 1e-6,
                "小数范围提交回调应收到精确区间");
    }

    private static void slotLeftEditableUnicodeAndPreedit() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(260, 160);

        AtomicReference<String> lastLeft = new AtomicReference<>();
        UiContainer panel = new UiContainer(200, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        SlotInputPaneComponent pane = new SlotInputPaneComponent(
                "名字",
                new String[]{"10", "64", "-20"},
                null,
                null,
                null
        ).leftEditable("名字", "旧名").onLeftChanged(lastLeft::set);
        panel.child(pane);
        root.child(panel);
        layout(root);

        // 点击左侧可编辑区域，输入中文与增补平面 Emoji。
        check(leftClick(root, pane.x() + 18, pane.y() + 12), "点击左侧编辑区应命中组件");
        check(textInput.enabled && textInput.owner != null, "左侧编辑区聚焦后必须开启文本输入");
        check(textInput.owner.preeditUpdated(null), "UiRoot 的 GuiEventListener 句柄应将 preeditUpdated 转发到组件");

        textInput.typeText(root, "基地\uD83D\uDE00");
        check("基地\uD83D\uDE00".equals(pane.getLeftValue()), "左侧编辑区应支持中文与增补平面字符: " + pane.getLeftValue());
        check("基地\uD83D\uDE00".equals(lastLeft.get()), "左侧变更回调应同步触发");

        // Tab 从左侧切到右侧槽位 0 后继续输入。
        check(root.keyPressed(key(GLFW.GLFW_KEY_TAB)), "Tab 应从左侧切到首个数值槽");
        check(textInput.enabled, "切到数值槽后应保持文本输入开启");
        textInput.typeText(root, "100");
        check("100".equals(pane.getSlotValues()[0]), "切到数值槽后应能正常输入: " + pane.getSlotValues()[0]);

        // 再次点击左侧，测试 Home/Delete 编辑。
        check(leftClick(root, pane.x() + 18, pane.y() + 12), "再次点击左侧应切回左侧编辑");
        check(root.keyPressed(key(GLFW.GLFW_KEY_HOME)), "Home 应回到开头");
        check(root.keyPressed(key(GLFW.GLFW_KEY_DELETE)), "Delete 应删除首个字符");
        textInput.typeText(root, "主");
        check("主地\uD83D\uDE00".equals(pane.getLeftValue()), "Home+Delete+输入结果不符: " + pane.getLeftValue());

        root.resetInput();
        check(!pane.preeditUpdated(null), "失焦后 preeditUpdated 应返回 false");
    }

    private static void textInputPaneAndReadOnlyButtonMode() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 160);

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        TextInputPaneComponent textPane = new TextInputPaneComponent("输入...", null);
        AtomicInteger buttonClicks = new AtomicInteger();
        TextInputPaneComponent buttonPane = new TextInputPaneComponent("按钮", null)
                .asButton("点我", buttonClicks::incrementAndGet);
        panel.child(textPane);
        panel.child(buttonPane);
        root.child(panel);
        layout(root);

        check(leftClick(root, textPane.x() + 20, textPane.y() + 12), "点击 TextInputPaneComponent 应命中");
        check(textInput.enabled && textInput.owner != null, "TextInputPaneComponent 聚焦应由 UiRoot 开启文本输入");
        textInput.typeText(root, "Hello世界");
        check("Hello世界".equals(textPane.getText()), "TextInputPaneComponent 应正常接收字符输入: " + textPane.getText());

        // 点击只读按钮模式组件时，不得开启文本输入，并应关闭先前的文本输入。
        check(leftClick(root, buttonPane.x() + 20, buttonPane.y() + 12), "点击只读按钮应命中");
        check(buttonClicks.get() == 1, "只读按钮回调应执行");
        check(!textInput.enabled && textInput.owner == null, "点击只读按钮后必须关闭文本输入");
    }

    private static void nonTextFocusableDoesNotEnableTextInput() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 160);

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        SlotInputPaneComponent slotPane = new SlotInputPaneComponent("数值", new String[]{"1"}, new String[]{""}, null, null);
        FocusableNonTextComponent sliderLike = new FocusableNonTextComponent();
        panel.child(slotPane);
        panel.child(sliderLike);
        root.child(panel);
        layout(root);

        // 先聚焦文本输入，再聚焦可聚焦但非文本组件（类似 SliderPaneComponent）：必须关闭文本输入。
        check(leftClick(root, slotPane.x() + 140, slotPane.y() + 12), "点击槽位组件应命中");
        check(textInput.enabled, "槽位组件聚焦后应开启文本输入");

        leftClick(root, sliderLike.x() + 20, sliderLike.y() + 10);
        check(sliderLike.focused, "非文本组件应能正常获得焦点");
        check(!textInput.enabled && textInput.owner == null, "非文本可聚焦组件不得开启或残留文本输入");
    }

    private static void focusTransferResetDetachAndSubmitRebuild() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 200);

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        SlotInputPaneComponent paneA = new SlotInputPaneComponent("A", new String[]{"1"}, new String[]{""},
                values -> panel.clearChildren(), null);
        SlotInputPaneComponent paneB = new SlotInputPaneComponent("B", new String[]{"2"}, new String[]{""}, null, null);
        panel.child(paneA);
        panel.child(paneB);
        root.child(panel);
        layout(root);

        // 先聚焦 A，再切换到 B：UiRoot 应先停止旧句柄再启动新句柄。
        check(leftClick(root, paneA.x() + 140, paneA.y() + 12), "点击 A 应命中");
        GuiEventListener ownerA = textInput.owner;
        check(textInput.enabled && ownerA != null, "聚焦 A 后应开启文本输入");

        check(leftClick(root, paneB.x() + 140, paneB.y() + 12), "点击 B 应命中");
        GuiEventListener ownerB = textInput.owner;
        check(textInput.enabled && ownerB != null && ownerB != ownerA && !ownerA.isFocused(),
                "切换到 B 后应切换到新句柄并释放旧句柄");

        textInput.typeText(root, "9");
        check("1".equals(paneA.getSlotValues()[0]) && "9".equals(paneB.getSlotValues()[0]),
                "输入应仅作用于当前聚焦的 B");

        // 关闭界面 / 打开浮层触发 resetInput() 时必须停止文本输入。
        root.resetInput();
        check(!textInput.enabled && textInput.owner == null, "resetInput 必须停止文本输入");

        // 回车提交回调重建面板（clearChildren 卸载正在聚焦的组件，模拟 WaypointModule）时必须停止文本输入。
        check(leftClick(root, paneA.x() + 140, paneA.y() + 12), "重新点击 A 应命中");
        check(textInput.enabled, "重新聚焦 A 后应开启文本输入");
        check(root.keyPressed(key(GLFW.GLFW_KEY_ENTER)), "Enter 提交应生效");
        check(!textInput.enabled && textInput.owner == null, "提交时卸载聚焦组件后必须停止文本输入");
    }

    private static void scaledCoordinateRoundTrip() {
        UiRoot root = new UiRoot(new FakeTextInputHost());
        root.resize(400, 300);
        for (float scale : new float[]{0.75f, 1.0f, 1.25f, 1.5f}) {
            double sx = root.toScreenX(140.0, scale);
            double sy = root.toScreenY(90.0, scale);
            check(Math.abs(root.toLogicalX(sx, scale) - 140.0) < 1e-6, "X 坐标缩放往返应一致: " + scale);
            check(Math.abs(root.toLogicalY(sy, scale) - 90.0) < 1e-6, "Y 坐标缩放往返应一致: " + scale);
        }
    }

    private static void defaultHostIsNullSafeWithoutMinecraftClient() {
        UiRoot root = new UiRoot();
        root.resize(240, 160);
        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        SlotInputPaneComponent pane = new SlotInputPaneComponent("空客户端", new String[]{"0"}, new String[]{""}, null, null);
        panel.child(pane);
        root.child(panel);
        layout(root);

        check(leftClick(root, pane.x() + 140, pane.y() + 12), "默认 UiRoot 在无 Minecraft 客户端下点击不应抛异常");
        root.resetInput();
    }

    private static void layout(UiRoot root) {
        leftClick(root, -1, -1);
    }

    private static boolean leftClick(UiRoot root, double x, double y) {
        return root.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0)), false);
    }

    private static KeyEvent key(int key) {
        return new KeyEvent(key, 0, 0);
    }

    private static KeyEvent shortcut(int key) {
        return new KeyEvent(key, 0, GLFW.GLFW_MOD_CONTROL);
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new AssertionError(message);
        }
    }

    private static final class FocusableNonTextComponent extends UiComponent {
        boolean focused;

        private FocusableNonTextComponent() {
            sizing(FILL, 20);
        }

        @Override
        public boolean canFocus(FocusSource source) {
            return true;
        }

        @Override
        public void onFocusGained(FocusSource source) {
            focused = true;
        }

        @Override
        public void onFocusLost() {
            focused = false;
        }

        @Override
        public void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, float delta) {
        }
    }

    /** 模拟 TextInputManager：只有 owner 开启文本输入后才派发 CharacterEvent。 */
    private static final class FakeTextInputHost implements UiRoot.TextInputHost {
        boolean enabled;
        GuiEventListener owner;
        int areaUpdates;
        int lastX0;
        int lastY0;
        int lastX1;
        int lastY1;

        @Override
        public void onFocusChange(GuiEventListener listener, boolean focused) {
            if (focused) {
                this.owner = listener;
                this.enabled = true;
            } else if (this.owner == listener) {
                this.owner = null;
                this.enabled = false;
            }
        }

        @Override
        public void setInputArea(int x0, int y0, int x1, int y1) {
            this.lastX0 = x0;
            this.lastY0 = y0;
            this.lastX1 = x1;
            this.lastY1 = y1;
            if (x1 > x0 && y1 > y0) {
                this.areaUpdates++;
            }
        }

        void typeText(UiRoot root, String text) {
            if (!this.enabled) {
                return;
            }
            text.codePoints().forEach(cp -> root.charTyped(new CharacterEvent(cp)));
        }
    }
}
