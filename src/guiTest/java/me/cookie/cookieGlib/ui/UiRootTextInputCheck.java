package me.cookie.cookieGlib.ui;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.ColorSettingComponent;
import me.cookie.kwrg.gui.component.pane.DropdownPaneComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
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
import java.util.List;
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
        textInputUndoRedoAndPresetAutoSave();
        slotInputUndoRedoDragAndAutoSave();
        sliderPaneUndoRedoDragAndRightClickReset();
        sliderPaneRangeDragCrossoverUndoAndReset();
        colorPickerUndoRedoAndFocus();
        dropdownPaneToggleAndTextInputDeactivation();
        tertiaryPanelCrossPaneUndoTimeline();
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

        // 拖拽联动后按 Ctrl+Z 应一次性撤销到拖拽前的 [300, 700]，再按 Ctrl+Y 应重做回 [800, 800]。
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "范围联动拖拽后 Ctrl+Z 应生效");
        check(Arrays.equals(intRange.getSlotValues(), new String[]{"300", "700"}),
                "范围联动拖拽撤销后应恢复 [300, 700]: " + Arrays.toString(intRange.getSlotValues()));
        check(lastChanged.get() != null && Arrays.equals(lastChanged.get(), new int[]{300, 700}),
                "撤销范围拖拽后应触发自动保存回调");
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Y)), "范围联动拖拽后 Ctrl+Y 重做应生效");
        check(Arrays.equals(intRange.getSlotValues(), new String[]{"800", "800"}),
                "重做后应恢复 [800, 800]: " + Arrays.toString(intRange.getSlotValues()));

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
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "回车规范化后 Ctrl+Z 应可撤销");
        check(Arrays.equals(intRange.getSlotValues(), new String[]{"900", "400"}),
                "撤销规范化后应回到规范化前的输入态: " + Arrays.toString(intRange.getSlotValues()));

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

    private static void textInputUndoRedoAndPresetAutoSave() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 160);

        AtomicReference<String> savedValue = new AtomicReference<>("init");
        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        TextInputPaneComponent pane = new TextInputPaneComponent("输入...", null);
        pane.setText("init");
        pane.onTextChanged(savedValue::set);
        panel.child(pane);
        root.child(panel);
        layout(root);

        check(leftClick(root, pane.x() + 20, pane.y() + 12), "点击 TextInputPaneComponent 应命中");
        textInput.typeText(root, "!");
        check("init!".equals(pane.getText()) && "init!".equals(savedValue.get()),
                "输入应自动保存而无需回车: " + savedValue.get());

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "Ctrl+Z 应撤销输入");
        check("init".equals(pane.getText()) && "init".equals(savedValue.get()),
                "Ctrl+Z 撤销后应自动回写原值: " + savedValue.get());

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Y)), "Ctrl+Y 应重做输入");
        check("init!".equals(pane.getText()) && "init!".equals(savedValue.get()),
                "Ctrl+Y 重做后应同步保存值: " + savedValue.get());

        // 预设替换可撤销
        pane.applyTextUndoable("preset");
        check("preset".equals(pane.getText()) && "preset".equals(savedValue.get()),
                "applyTextUndoable 应触发自动保存");
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "Ctrl+Z 应能撤销预设替换");
        check("init!".equals(pane.getText()) && "init!".equals(savedValue.get()),
                "撤销预设后应恢复之前文本: " + savedValue.get());
        check(root.keyPressed(new KeyEvent(GLFW.GLFW_KEY_Z, 0, GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SHIFT)),
                "Ctrl+Shift+Z 应重做预设替换");
        check("preset".equals(pane.getText()) && "preset".equals(savedValue.get()),
                "Ctrl+Shift+Z 重做后应恢复预设: " + savedValue.get());
    }

    private static void slotInputUndoRedoDragAndAutoSave() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(260, 160);

        AtomicReference<String[]> savedSlots = new AtomicReference<>(new String[]{"50"});
        AtomicReference<String> savedLeft = new AtomicReference<>("orig");
        UiContainer panel = new UiContainer(200, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        SlotInputPaneComponent pane = new SlotInputPaneComponent(
                "速度",
                new String[]{"50"},
                new String[]{"%"},
                null,
                values -> savedSlots.set(values.clone())
        ).leftEditable("标签", "orig").onLeftChanged(savedLeft::set)
                .bounds(new int[][]{{10, 200}}).dragStep(5).precision(0).dragSensitivity(4.0);
        panel.child(pane);
        root.child(panel);
        layout(root);

        // 1. 左侧编辑区撤销/重做
        check(leftClick(root, pane.x() + 18, pane.y() + 12), "点击左侧区应聚焦");
        textInput.typeText(root, "A");
        check("A".equals(pane.getLeftValue()) && "A".equals(savedLeft.get()), "左侧输入应自动通知");
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "左侧 Ctrl+Z 应撤销");
        check("orig".equals(pane.getLeftValue()) && "orig".equals(savedLeft.get()), "左侧撤销后应恢复 orig");
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Y)), "左侧 Ctrl+Y 应重做");
        check("A".equals(pane.getLeftValue()) && "A".equals(savedLeft.get()), "左侧重做后应恢复 A");

        // 2. 槽位连续拖拽应合并为单个撤销步骤
        check(leftClick(root, pane.x() + 165, pane.y() + 12), "点击数值槽位应聚焦");
        MouseButtonInfo leftBtn = new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0);
        check(root.mouseDragged(new MouseButtonEvent(pane.x() + 170, pane.y() + 12, leftBtn), 6.0, 0.0), "拖拽步 1");
        check(root.mouseDragged(new MouseButtonEvent(pane.x() + 180, pane.y() + 12, leftBtn), 8.0, 0.0), "拖拽步 2");
        check(root.mouseReleased(new MouseButtonEvent(pane.x() + 180, pane.y() + 12, leftBtn)), "释放拖拽");
        String afterDrag = pane.getSlotValues()[0];
        check(!"50".equals(afterDrag) && afterDrag.equals(savedSlots.get()[0]),
                "拖拽后值应更新并自动保存: " + afterDrag);

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "拖拽后单次 Ctrl+Z 应一步回到拖拽前值");
        check("50".equals(pane.getSlotValues()[0]) && "50".equals(savedSlots.get()[0]),
                "拖拽撤销应回到 50: " + pane.getSlotValues()[0]);
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Y)), "Ctrl+Y 应恢复拖拽终值");
        check(afterDrag.equals(pane.getSlotValues()[0]) && afterDrag.equals(savedSlots.get()[0]),
                "拖拽重做应回到 " + afterDrag + ": " + pane.getSlotValues()[0]);

        // 3. 拖拽后回到原点释放，不应留下无效撤销步
        check(leftClick(root, pane.x() + 165, pane.y() + 12), "重新点击槽位");
        check(root.mouseDragged(new MouseButtonEvent(pane.x() + 171, pane.y() + 12, leftBtn), 6.0, 0.0), "向右拖一步");
        check(root.mouseDragged(new MouseButtonEvent(pane.x() + 165, pane.y() + 12, leftBtn), -6.0, 0.0), "向左拖回原点");
        check(root.mouseReleased(new MouseButtonEvent(pane.x() + 165, pane.y() + 12, leftBtn)), "释放");
        check(afterDrag.equals(pane.getSlotValues()[0]), "拖回原点值应不变");
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "无净变化拖拽被丢弃，Ctrl+Z 应直接回到 50");
        check("50".equals(pane.getSlotValues()[0]), "应直接回到 50: " + pane.getSlotValues()[0]);

        // 4. 预设更新可撤销
        pane.applySlotValuesUndoable(new String[]{"125"});
        check("125".equals(pane.getSlotValues()[0]) && "125".equals(savedSlots.get()[0]), "applySlotValuesUndoable 应自动保存");
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "Ctrl+Z 应撤销槽位预设");
        check("50".equals(pane.getSlotValues()[0]) && "50".equals(savedSlots.get()[0]), "撤销后应回到 50");

        // 5. 失焦钳制后仍可通过撤销恢复原值
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_A)), "全选槽位");
        textInput.typeText(root, "5");
        leftClick(root, 250, 150);
        check("10".equals(pane.getSlotValues()[0]) && "10".equals(savedSlots.get()[0]),
                "失焦应将 5 钳制为下限 10 并通知自动保存: " + pane.getSlotValues()[0]);
        check(pane.undo(), "失焦钳制后调用 undo 应恢复编辑前的值 50");
        check("50".equals(pane.getSlotValues()[0]) && "50".equals(savedSlots.get()[0]),
                "undo 后应恢复 50: " + pane.getSlotValues()[0]);
    }

    private static void sliderPaneUndoRedoDragAndRightClickReset() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 160);

        int[] value = {50};
        AtomicInteger saveCalls = new AtomicInteger();

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        SliderPaneComponent slider = SliderPaneComponent.ofInt(
                "不透明度",
                0, 100, 50,
                () -> value[0],
                v -> value[0] = v,
                v -> v + "%"
        ).onSaveDelayed(saveCalls::incrementAndGet);
        panel.child(slider);
        root.child(panel);
        layout(root);

        // 点击并连续拖拽（合并为一次撤销）
        MouseButtonInfo leftBtn = new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0);
        check(leftClick(root, slider.x() + 140, slider.y() + 24), "点击滑块应命中");
        check(!textInput.enabled, "SliderPaneComponent 聚焦不应开启系统文本输入");
        int afterClick = value[0];
        check(afterClick > 50, "点击右半轨应增大数值: " + afterClick);

        check(root.mouseDragged(new MouseButtonEvent(slider.x() + 160, slider.y() + 24, leftBtn), 20.0, 0.0), "拖动滑块");
        check(root.mouseReleased(new MouseButtonEvent(slider.x() + 160, slider.y() + 24, leftBtn)), "释放滑块");
        int afterDrag = value[0];
        check(afterDrag >= afterClick && saveCalls.get() > 0, "拖动后应触发自动保存: " + afterDrag);

        // 右键重置默认值
        check(root.mouseClicked(new MouseButtonEvent(slider.x() + 90, slider.y() + 20,
                new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_RIGHT, 0)), false), "右键重置滑块");
        check(value[0] == 50, "右键后应重置为默认值 50: " + value[0]);

        // Ctrl+Z 依次撤销：右键重置 -> 拖拽
        int savesBeforeUndo = saveCalls.get();
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "第 1 次 Ctrl+Z 应撤销右键重置");
        check(value[0] == afterDrag && saveCalls.get() > savesBeforeUndo, "应恢复拖拽终值并触发保存: " + value[0]);

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "第 2 次 Ctrl+Z 应一步撤销整次点击+拖拽");
        check(value[0] == 50, "应恢复初始值 50: " + value[0]);

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Y)), "Ctrl+Y 应重做拖拽");
        check(value[0] == afterDrag, "重做后应恢复 " + afterDrag + ": " + value[0]);
    }

    private static void sliderPaneRangeDragCrossoverUndoAndReset() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 200);

        int[] range = {300, 650};
        AtomicInteger saveCalls = new AtomicInteger();

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        // trackX = slider.x() + 10, trackW = 160 -> ratio = (x - (slider.x() + 10)) / 160
        SliderPaneComponent rangeSlider = new SliderPaneComponent(
                "抛竿延迟",
                50, 2000, 300, 650,
                () -> range[0],
                () -> range[1],
                (lo, hi) -> {
                    range[0] = lo;
                    range[1] = hi;
                },
                (lo, hi) -> lo + " ~ " + hi + " ms"
        ).step(10).onSaveDelayed(saveCalls::incrementAndGet);
        panel.child(rangeSlider);

        // 同时验证浮点范围构造无重载歧义且支持范围约束
        float[] floatRange = {1.5f, 4.5f};
        SliderPaneComponent floatSlider = new SliderPaneComponent(
                "距离",
                0.0f, 10.0f, 1.5f, 4.5f, 0.5f,
                () -> floatRange[0],
                () -> floatRange[1],
                (lo, hi) -> {
                    floatRange[0] = lo;
                    floatRange[1] = hi;
                },
                (lo, hi) -> String.format("%.1f ~ %.1f", lo, hi)
        ).onSaveDelayed(() -> {});
        panel.child(floatSlider);

        root.child(panel);
        layout(root);

        check(rangeSlider.isRangeMode() && floatSlider.isRangeMode(), "范围滑块构造应启用双端点范围模式");

        MouseButtonInfo leftBtn = new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0);
        MouseButtonInfo rightBtn = new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_RIGHT, 0);

        // 1. 点击左端附近（更接近 300 而非 650），仅移动低端滑块
        double trackX = rangeSlider.x() + 10.0;
        check(leftClick(root, trackX + 8.0, rangeSlider.y() + 24), "点击范围滑块低端应命中");
        check(!textInput.enabled, "范围滑块聚焦不应开启系统文本输入");
        check(range[0] < 300 && range[1] == 650,
                "点击低端区域应只移动低端滑块: " + Arrays.toString(range));

        // 继续向右拖过高端 (650)，应平滑穿越并推高高端（保持 low <= high）
        check(root.mouseDragged(new MouseButtonEvent(trackX + 120.0, rangeSlider.y() + 24, leftBtn), 112.0, 0.0),
                "向右穿越拖动范围滑块");
        check(root.mouseReleased(new MouseButtonEvent(trackX + 120.0, rangeSlider.y() + 24, leftBtn)),
                "释放范围滑块");
        int crossedLow = range[0];
        int crossedHigh = range[1];
        check(crossedLow == 650 && crossedHigh > 1200 && crossedHigh <= 2000,
                "低端拖过高端时应无缝穿越并更新上限区间: " + Arrays.toString(range));
        check(saveCalls.get() > 0, "拖动范围滑块应触发自动保存");

        // 2. 右键重置回默认范围 [300, 650]
        check(root.mouseClicked(new MouseButtonEvent(trackX + 80.0, rangeSlider.y() + 20, rightBtn), false),
                "右键重置范围滑块");
        check(range[0] == 300 && range[1] == 650,
                "右键重置后应恢复默认范围 [300, 650]: " + Arrays.toString(range));

        // 3. Ctrl+Z 依次撤销：右键重置 -> 整次穿越拖拽
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "第 1 次 Ctrl+Z 应撤销右键重置");
        check(range[0] == crossedLow && range[1] == crossedHigh,
                "第 1 次撤销应恢复穿越拖拽终值: " + Arrays.toString(range));

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "第 2 次 Ctrl+Z 应一步撤销整次穿越拖拽");
        check(range[0] == 300 && range[1] == 650,
                "第 2 次撤销应恢复初始范围 [300, 650]: " + Arrays.toString(range));

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Y)), "Ctrl+Y 应重做穿越拖拽");
        check(range[0] == crossedLow && range[1] == crossedHigh,
                "重做后应恢复穿越拖拽终值: " + Arrays.toString(range));

        // 4. 拖拽至极端超出轨道外时必须受限于上下限 [50, 2000]
        check(leftClick(root, trackX + 160.0, rangeSlider.y() + 24), "点击最右端");
        check(root.mouseDragged(new MouseButtonEvent(trackX + 260.0, rangeSlider.y() + 24, leftBtn), 100.0, 0.0),
                "拖出轨道右界");
        check(root.mouseReleased(new MouseButtonEvent(trackX + 260.0, rangeSlider.y() + 24, leftBtn)), "释放");
        check(range[1] == 2000, "上限必须钳制为 2000: " + Arrays.toString(range));
    }

    private static void colorPickerUndoRedoAndFocus() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 220);

        AtomicReference<String> savedHex = new AtomicReference<>("#11161F");
        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        ColorSettingComponent colorSetting = new ColorSettingComponent("#11161F", savedHex::set, false);
        panel.child(colorSetting);
        root.child(panel);
        layout(root);

        MouseButtonInfo leftBtn = new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0);
        check(leftClick(root, colorSetting.x() + 120, colorSetting.y() + 20), "点击调色盘应命中");
        check(!textInput.enabled, "调色盘聚焦不应开启系统文本输入");
        check(root.mouseDragged(new MouseButtonEvent(colorSetting.x() + 140, colorSetting.y() + 40, leftBtn), 20.0, 20.0), "拖动调色盘");
        check(root.mouseReleased(new MouseButtonEvent(colorSetting.x() + 140, colorSetting.y() + 40, leftBtn)), "释放调色盘");

        String pickedHex = colorSetting.getHex();
        check(!"#11161F".equals(pickedHex) && pickedHex.equals(savedHex.get()),
                "拖动调色盘应自动保存新颜色: " + pickedHex);

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "调色盘聚焦时 Ctrl+Z 应一步撤销整次拖动");
        check("#11161F".equals(colorSetting.getHex()) && "#11161F".equals(savedHex.get()),
                "撤销后应恢复初始颜色 #11161F: " + colorSetting.getHex());

        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Y)), "调色盘 Ctrl+Y 应重做");
        check(pickedHex.equals(colorSetting.getHex()) && pickedHex.equals(savedHex.get()),
                "重做后应恢复 " + pickedHex + ": " + colorSetting.getHex());
    }

    private static void dropdownPaneToggleAndTextInputDeactivation() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(240, 260);

        AtomicReference<String> selected = new AtomicReference<>("A");
        AtomicInteger closedCallbacks = new AtomicInteger();

        UiContainer panel = new UiContainer(180, UiComponent.CONTENT);
        panel.moveTo(20, 20);
        TextInputPaneComponent textPane = new TextInputPaneComponent("搜索...", null);
        DropdownPaneComponent[] dropdownHolder = new DropdownPaneComponent[1];
        DropdownPaneComponent dropdown = new DropdownPaneComponent(
                () -> "选项: " + selected.get(),
                () -> List.of(
                        new PanelItemComponent("A", () -> {
                            selected.set("A");
                            dropdownHolder[0].close();
                        }),
                        new PanelItemComponent("B", () -> {
                            selected.set("B");
                            dropdownHolder[0].close(closedCallbacks::incrementAndGet);
                        })
                )
        );
        dropdownHolder[0] = dropdown;
        panel.child(textPane);
        panel.child(dropdown);
        root.child(panel);
        layout(root);

        check(leftClick(root, textPane.x() + 20, textPane.y() + 12), "聚焦文本输入框应命中");
        check(textInput.enabled, "聚焦文本输入框应开启系统文本输入");

        // 1. 点击头部展开：关闭文本输入，开始展开动画与箭头旋转动画
        int collapsedFootprint = dropdown.getLayoutFootprint();
        check(collapsedFootprint == DropdownPaneComponent.HEADER_HEIGHT + 4,
                "收起态占位应为头部高度+间距: " + collapsedFootprint);
        check(Math.abs(dropdown.getArrowAngleRadians()) < 1e-5f, "收起态箭头角度应为 0°");

        check(leftClick(root, dropdown.x() + 20, dropdown.y() + 12), "点击 DropdownPaneComponent 头部应展开");
        check(dropdown.isExpanded() && dropdown.getOptionItems().size() == 2,
                "展开后应挂载 2 个选项行");
        check(!textInput.enabled && textInput.owner == null,
                "点击 DropdownPaneComponent 必须关闭系统文本输入且不抢占文本焦点");

        // 推进一半帧：箭头处于 (0°, 90°) 中间角，且高度正在增长
        stepUpdate(dropdown, 1.5f);
        float midOpenAngle = dropdown.getArrowAngleRadians();
        int midOpenFootprint = dropdown.getLayoutFootprint();
        check(midOpenAngle > 0.05f && midOpenAngle < (float) (Math.PI * 0.5) - 0.05f,
                "展开过程中箭头应处于平滑旋转中间角: " + midOpenAngle);
        check(midOpenFootprint > collapsedFootprint && midOpenFootprint < collapsedFootprint + PanelItemComponent.FULL_FOOTPRINT * 2,
                "展开过程中高度应平滑递增: " + midOpenFootprint);

        // 推进至完全展开：箭头到达 90°，高度到达完整展开高度
        stepUpdate(dropdown, 4.0f);
        check(Math.abs(dropdown.getArrowAngleRadians() - (float) (Math.PI * 0.5)) < 1e-4f,
                "完全展开后箭头角度应为 90°: " + dropdown.getArrowAngleRadians());
        int fullExpandedFootprint = dropdown.getLayoutFootprint();
        check(fullExpandedFootprint == collapsedFootprint + PanelItemComponent.FULL_FOOTPRINT * 2,
                "完全展开后占位应包含 2 个完整选项行: " + fullExpandedFootprint);

        // 2. 点击第二个选项 B：触发原生收起动画与箭头回旋动画
        PanelItemComponent itemB = dropdown.getOptionItems().get(1);
        check(leftClick(root, itemB.x() + 20, itemB.y() + 12), "点击选项 B 应命中");
        check("B".equals(selected.get()) && "选项: B".equals(dropdown.getText()), "点击选项后文本应更新");
        check(!dropdown.isExpanded() && dropdown.isClosing(), "点击选项后应进入原生收起动画态");
        check(closedCallbacks.get() == 0, "收起动画尚未完成前不应提前触发 afterClosed");

        // 推进一半收起帧：高度正在回缩且箭头正向 0° 回旋
        stepUpdate(dropdown, 1.5f);
        float midCloseAngle = dropdown.getArrowAngleRadians();
        int midCloseFootprint = dropdown.getLayoutFootprint();
        check(midCloseAngle > 0.05f && midCloseAngle < (float) (Math.PI * 0.5) - 0.05f,
                "收起过程中箭头应平滑旋回: " + midCloseAngle);
        check(midCloseFootprint < fullExpandedFootprint && midCloseFootprint > collapsedFootprint,
                "收起过程中高度应平滑回缩: " + midCloseFootprint);
        check(dropdown.isClosing() && closedCallbacks.get() == 0, "收起未结束时仍处于 closing");

        // 推进至收起结束：选项行卸载、高度无跳变回到收起态、箭头归零、afterClosed 触发
        stepUpdate(dropdown, 4.0f);
        check(!dropdown.isClosing() && dropdown.getOptionItems().isEmpty(),
                "收起完成后应清空选项行");
        check(dropdown.getLayoutFootprint() == collapsedFootprint,
                "收起完成后占位应回到初始高度: " + dropdown.getLayoutFootprint());
        check(Math.abs(dropdown.getArrowAngleRadians()) < 1e-4f,
                "收起完成后箭头角度应回到 0°: " + dropdown.getArrowAngleRadians());
        check(closedCallbacks.get() == 1, "收起完成后应触发一次 afterClosed 回调");

        // 3. 收起中途再次点击头部重新展开：旧收起回调必须被取消，箭头平滑反转向 90°
        check(leftClick(root, dropdown.x() + 20, dropdown.y() + 12), "再次展开");
        stepUpdate(dropdown, 5.0f);
        AtomicInteger cancelledClose = new AtomicInteger();
        dropdown.close(cancelledClose::incrementAndGet);
        stepUpdate(dropdown, 1.2f);
        check(dropdown.isClosing(), "应处于收起中途");
        float reversedFromAngle = dropdown.getArrowAngleRadians();
        check(leftClick(root, dropdown.x() + 20, dropdown.y() + 12), "收起中途点击头部应立即打断并重新展开");
        check(dropdown.isExpanded() && !dropdown.isClosing(), "打断收起后应处于展开态");
        stepUpdate(dropdown, 5.0f);
        check(cancelledClose.get() == 0, "被打断的旧收起回调不得再触发");
        check(dropdown.getArrowAngleRadians() > reversedFromAngle
                && Math.abs(dropdown.getArrowAngleRadians() - (float) (Math.PI * 0.5)) < 1e-4f,
                "重新展开后箭头应从中间角平滑转回 90°");
    }

    private static void stepUpdate(UiComponent component, float delta) {
        component.update(delta, 0, 0);
        if (component instanceof UiContainer container) {
            for (UiComponent child : container.snapshot()) {
                if (child.parent == container) {
                    stepUpdate(child, delta);
                }
            }
        }
    }

    private static void tertiaryPanelCrossPaneUndoTimeline() {
        FakeTextInputHost textInput = new FakeTextInputHost();
        UiRoot root = new UiRoot(textInput);
        root.resize(300, 360);

        TertiaryPanelComponent panel = new TertiaryPanelComponent("test", TertiaryPanelComponent.DEFAULT_PANEL_WIDTH, false);

        AtomicReference<String> savedText = new AtomicReference<>("hello");
        TextInputPaneComponent textPane = new TextInputPaneComponent("文本", null);
        textPane.setText("hello");
        textPane.onTextChanged(savedText::set);

        AtomicReference<String> savedSlot = new AtomicReference<>("20");
        SlotInputPaneComponent slotPane = new SlotInputPaneComponent(
                "数值",
                new String[]{"20"},
                new String[]{"ms"},
                null,
                v -> savedSlot.set(v[0])
        ).bounds(new int[][]{{1, 100}});

        int[] sliderVal = {30};
        SliderPaneComponent sliderPane = SliderPaneComponent.ofInt(
                "滑块", 0, 100, 30,
                () -> sliderVal[0], v -> sliderVal[0] = v, v -> v + "%"
        ).onSaveDelayed(() -> {});

        AtomicReference<String> savedColor = new AtomicReference<>("#224466");
        ColorSettingComponent colorPane = new ColorSettingComponent("#224466", savedColor::set, false);

        panel.child(textPane);
        panel.child(slotPane);
        panel.child(sliderPane);
        panel.child(colorPane);
        root.child(panel);
        layout(root);

        // 将面板及其子控件放置在 TertiaryPanelComponent 的实际命中区域内
        int px = panel.getActualPanelX();
        int py = panel.getActualPanelY();
        panel.moveTo(px, py);
        textPane.moveTo(px + 10, py + 52);
        slotPane.moveTo(px + 10, py + 84);
        sliderPane.moveTo(px + 10, py + 116);
        colorPane.moveTo(px + 10, py + 158);

        // 依次修改 4 个不同类型控件 + 1 个自定义预设动作
        check(leftClick(root, textPane.x() + 20, textPane.y() + 10), "聚焦文本控件");
        textInput.typeText(root, "!");
        check("hello!".equals(savedText.get()), "文本应自动保存");

        check(leftClick(root, slotPane.x() + 140, slotPane.y() + 10), "聚焦槽位控件");
        textInput.typeText(root, "80");
        check("80".equals(savedSlot.get()), "槽位应自动保存");

        check(leftClick(root, sliderPane.x() + 150, sliderPane.y() + 24), "点击滑块控件");
        int newSlider = sliderVal[0];
        check(newSlider != 30, "滑块值应更新: " + newSlider);

        check(leftClick(root, colorPane.x() + 100, colorPane.y() + 30), "点击调色盘");
        String newColor = savedColor.get();
        check(!"#224466".equals(newColor), "颜色应更新: " + newColor);

        // 先在调色盘聚焦态直接按一次 Ctrl+Z 再 Ctrl+Y，验证直连撤销/重做与面板时间线同步
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)) && "#224466".equals(savedColor.get()),
                "调色盘聚焦直连 Ctrl+Z 应生效");
        check(root.keyPressed(shortcut(GLFW.GLFW_KEY_Y)) && newColor.equals(savedColor.get()),
                "调色盘聚焦直连 Ctrl+Y 应生效");

        int[] customFlag = {0};
        customFlag[0] = 1;
        panel.recordCustomAction(() -> customFlag[0] = 0, () -> customFlag[0] = 1);

        // 点击空白处失焦（模拟点击预设按钮或空白区后按 Ctrl+Z）
        leftClick(root, 5, 5);
        check(!root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "无焦点时 UiRoot 不消费 Ctrl+Z，由面板时间线接管");

        // 面板级 Ctrl+Z 严格按逆序撤销所有步骤
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Z)) && customFlag[0] == 0, "撤销步骤 5：自定义组合动作");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Z)) && "#224466".equals(savedColor.get()), "撤销步骤 4：颜色");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Z)) && sliderVal[0] == 30, "撤销步骤 3：滑块");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Z)) && "8".equals(savedSlot.get()), "撤销步骤 2b：槽位末字符");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Z)) && "20".equals(savedSlot.get()), "撤销步骤 2a：槽位首字符");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Z)) && "hello".equals(savedText.get()), "撤销步骤 1：文本");
        check(!panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Z)), "撤销栈已空时应返回 false");

        // 面板级 Ctrl+Y 按正序重做所有步骤
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Y)) && "hello!".equals(savedText.get()), "重做步骤 1：文本");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Y)) && "8".equals(savedSlot.get()), "重做步骤 2a：槽位");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Y)) && "80".equals(savedSlot.get()), "重做步骤 2b：槽位");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Y)) && sliderVal[0] == newSlider, "重做步骤 3：滑块");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Y)) && newColor.equals(savedColor.get()), "重做步骤 4：颜色");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Y)) && customFlag[0] == 1, "重做步骤 5：自定义组合动作");

        // 聚焦在一个无本地撤销历史的新文本输入框时，Ctrl+Z 不应被吞掉，允许回退到面板时间线
        TextInputPaneComponent untouchedInput = new TextInputPaneComponent("空", null);
        panel.child(untouchedInput);
        layout(root);
        untouchedInput.moveTo(px + 10, py + 285);
        check(leftClick(root, untouchedInput.x() + 10, untouchedInput.y() + 10), "聚焦未编辑的新文本控件");
        check(!root.keyPressed(shortcut(GLFW.GLFW_KEY_Z)), "本地撤销栈为空时应交还面板处理");
        check(panel.handleUndoRedoKey(shortcut(GLFW.GLFW_KEY_Z)) && customFlag[0] == 0,
                "交还面板后应撤销面板最近一项操作");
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
