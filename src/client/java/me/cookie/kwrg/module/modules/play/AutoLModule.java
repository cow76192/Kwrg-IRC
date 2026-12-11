package me.cookie.kwrg.module.modules.play;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInputPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.AutoLManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.ColorUtil;
import me.cookie.kwrg.util.EmojiUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

public class AutoLModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public static final class Settings {
        public boolean autoLEnabled = false;
        public String autoLText = "LLL";
        public int autoLCooldownMs = AutoLManager.DEFAULT_COOLDOWN_MS;

        private void sanitize() {
            if (autoLText == null) autoLText = "LLL";
            autoLCooldownMs = Math.clamp(autoLCooldownMs, 500, 30000);
        }
    }

    public AutoLModule() {
        super("autoL", Category.PLAY, PanelItemComponent.ItemType.TOGGLE, () -> CONFIG.get().autoLEnabled, CONFIG);
    }

    @Override
    public void onExecute() {
        CONFIG.update(config -> config.autoLEnabled = !config.autoLEnabled);
        ChatNotifier.send(CONFIG.get().autoLEnabled ? "\u00a7a autoL 已开启" : "\u00a7e autoL 已关闭", NotificationType.SUCCESS);
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderUI(panel);
    }

    private void renderUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(new PanelItemComponent(
                "\u5f00\u542f autoL",
                PanelItemComponent.ItemType.TOGGLE,
                (btn, click) -> {
                    CONFIG.update(config -> config.autoLEnabled = !config.autoLEnabled);
                    renderUI(panel);
                },
                null,
                () -> CONFIG.get().autoLEnabled
        ));

        String[] editing = { getConfiguredText() };

        TextInputPaneComponent textPane = new TextInputPaneComponent("Enter\u4fdd\u5b58|Shift\u70b9\u51fb\u6e05\u7a7a|\u53f3\u952e\u590d\u5236", submitted -> {
            CONFIG.update(config -> config.autoLText = submitted);
            editing[0] = submitted;
            ChatNotifier.send("\u00a7a \u5df2\u4fdd\u5b58 autoL \u6587\u672c: \u00a7f" + submitted, NotificationType.SUCCESS);
        }, "autoL\u6587\u672c") {
            @Override
            public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
                boolean shift = (click.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 || click.hasShiftDown();
                if (click.button() == 0 && shift) {
                    setText("");
                    CONFIG.update(config -> config.autoLText = "");
                    editing[0] = "";
                    ChatNotifier.send("\u00a7e \u5df2\u6e05\u7a7a autoL \u6587\u672c \u00a77", NotificationType.INFO);
                    return true;
                }
                return super.onMouseDown(click, doubled);
            }
        };

        if (!editing[0].isEmpty()) {
            textPane.setText(editing[0]);
        }
        textPane.onTextChanged(value -> editing[0] = value);
        textPane.onRightClick(() -> copyValue("autoL\u6587\u672c", textPane.getText()));
        panel.child(textPane);

        panel.child(new TextInfoPaneComponent(
                "\u6548\u679c\u9884\u89c8 (\u70b9\u51fb\u590d\u5236)",
                () -> Component.literal(ColorUtil.styledLegacyText(EmojiUtil.replaceShortcodes(editing[0]))),
                () -> copyValue("\u6548\u679c\u9884\u89c8", editing[0])
        ));

        panel.child(new PanelItemComponent("\u53d1\u9001\u6d4b\u8bd5", AutoLManager::sendTest));

        panel.child(TextInfoPaneComponent.header("\u4ec5\u526f\u672c\u5185\u3001\u4ec5\u961f\u53cb\u6b7b\u4ea1\u89e6\u53d1\n\u516c\u5c4f\u540e\u7f00\u4f1a\u8ffd\u52a0\u5230 autoL \u6d88\u606f\u540e"));
    }

    private static String getConfiguredText() {
        String value = CONFIG.get().autoLText;
        return value != null ? value : "";
    }

    private static void copyValue(String label, String value) {
        String text = value != null ? value : "";
        Minecraft.getInstance().keyboardHandler.setClipboard(text);
        ChatNotifier.send("\u00a7a \u5df2\u590d\u5236 " + label + ": \u00a7f" + text, NotificationType.SUCCESS);
    }
}
