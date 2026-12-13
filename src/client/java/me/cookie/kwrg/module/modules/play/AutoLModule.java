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
        ChatNotifier.send(CONFIG.get().autoLEnabled ? "§a autoL 已开启" : "§e autoL 已关闭", NotificationType.SUCCESS);
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderUI(panel);
    }

    private void renderUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(new PanelItemComponent(
                "§a 开启 autoL",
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
            ChatNotifier.send("§a 已保存 autoL 文本: §f" + submitted, NotificationType.SUCCESS);
        }, "autoL文本") {
            @Override
            public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
                boolean shift = (click.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 || click.hasShiftDown();
                if (click.button() == 0 && shift) {
                    setText("");
                    CONFIG.update(config -> config.autoLText = "");
                    editing[0] = "";
                    ChatNotifier.send("§e 已清空 autoL 文本 §7", NotificationType.INFO);
                    return true;
                }
                return super.onMouseDown(click, doubled);
            }
        };

        if (!editing[0].isEmpty()) {
            textPane.setText(editing[0]);
        }
        textPane.onTextChanged(value -> editing[0] = value);
        textPane.onRightClick(() -> copyValue("autoL文本", textPane.getText()));
        panel.child(textPane);

        panel.child(new TextInfoPaneComponent(
                "§a 效果预览 (点击复制)",
                () -> Component.literal(ColorUtil.styledLegacyText(EmojiUtil.replaceShortcodes(editing[0]))),
                () -> copyValue("效果预览", editing[0])
        ));

        panel.child(new PanelItemComponent("§b 发送测试", AutoLManager::sendTest));
    }

    private static String getConfiguredText() {
        String value = CONFIG.get().autoLText;
        return value != null ? value : "";
    }

    private static void copyValue(String label, String value) {
        String text = value != null ? value : "";
        Minecraft.getInstance().keyboardHandler.setClipboard(text);
        ChatNotifier.send("§a 已复制 " + label + ": §f" + text, NotificationType.SUCCESS);
    }
}
