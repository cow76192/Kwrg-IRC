package me.cookie.kwrg.module.modules.style;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInputPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.ColorUtil;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

public class MessageStyleModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public String chatstyle = "";
    }

    public MessageStyleModule() {
        super("messageStyle", Category.STYLE, PanelItemComponent.ItemType.TRIGGER, CONFIG);
    }

    @Override
    public void onExecute() {}

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        String initialStyle = CONFIG.get().chatstyle != null ? CONFIG.get().chatstyle : "";
        String[] currentEditingStyle = new String[]{ initialStyle };
        String sampleMessage = "Hello, Kwrg IRC!";

        TextInputPaneComponent inputPane = new TextInputPaneComponent("输入消息样式 (如 gradient, sunset)...", submitted -> {
            String clean = submitted.trim();

            if (!ColorUtil.isValidStyle(clean)) {
                ChatNotifier.send("§c[IRC] 样式不合法！存在未知参数: §f" + clean, NotificationType.ERR);
                return;
            }

            CONFIG.get().chatstyle = clean;
            IrcConfig.save();
            ChatNotifier.send("§a[IRC] 已保存 MessageStyle: §f" + clean, NotificationType.SUCCESS);
        }, "自动保存");
        inputPane.setText(initialStyle);
        inputPane.onTextChanged(text -> {
            currentEditingStyle[0] = text;
            String clean = text.trim();
            if (ColorUtil.isValidStyle(clean) && !clean.equals(CONFIG.get().chatstyle)) {
                CONFIG.updateDelayed(400L, settings -> settings.chatstyle = clean);
            }
        });

        panel.child(inputPane);
        panel.child(new TextInfoPaneComponent(
                "效果 (点击复制)",
                () -> ColorUtil.applyStyle(sampleMessage, currentEditingStyle[0]),
                () -> {
                    String styleToCopy = currentEditingStyle[0] != null ? currentEditingStyle[0].trim() : "";
                    if (!styleToCopy.isEmpty()) {
                        Minecraft.getInstance().keyboardHandler.setClipboard(styleToCopy);
                        ChatNotifier.send("§a[IRC] 已复制当前 MessageStyle 样式配置: §f" + styleToCopy, NotificationType.SUCCESS);
                    } else {
                        ChatNotifier.send("§e[IRC] 当前消息样式配置为空！", NotificationType.WARN);
                    }
                }
        ));
        panel.child(TextInfoPaneComponent.header("预设样式"));

        for (String preset : ColorUtil.STYLE_PRESETS) {
            panel.child(new PanelItemComponent(
                    preset,
                    PanelItemComponent.ItemType.TRIGGER,
                    (item, click) -> {
                        String newStyle = ColorUtil.mergePreset(inputPane.getText().trim(), preset);
                        inputPane.applyTextUndoable(newStyle);
                        currentEditingStyle[0] = newStyle;
                        CONFIG.updateDelayed(400L, settings -> settings.chatstyle = newStyle);
                        ChatNotifier.send("§a[IRC] 已应用 MessageStyle: §f" + newStyle, NotificationType.SUCCESS);
                    },
                    item -> {
                        Minecraft.getInstance().keyboardHandler.setClipboard(preset);
                        ChatNotifier.send("§a[IRC] 已复制预设: §f" + preset, NotificationType.SUCCESS);
                    }
            ));
        }
    }

    public static int setChatStyle(String style) {
        Settings config = CONFIG.get();
        config.chatstyle = style;
        IrcConfig.save();

        List<ChatNotifier.AnimatedSegment> segments = new ArrayList<>();
        segments.add(new ChatNotifier.AnimatedSegment("§a[IRC] MessageStyle 已更新为: §f" + style + " §7[预览: ", "", true));
        segments.add(new ChatNotifier.AnimatedSegment("Hello Kwrg IRC!", style, false));
        segments.add(new ChatNotifier.AnimatedSegment("§7]", "", true));

        ChatNotifier.sendAnimatedInChatScreen(segments);
        return 1;
    }

    public static int showChatStyle() {
        Settings config = CONFIG.get();
        String currentStyle = config.chatstyle != null ? config.chatstyle : "";

        List<ChatNotifier.AnimatedSegment> segments = new ArrayList<>();
        segments.add(new ChatNotifier.AnimatedSegment("§a[IRC] 当前 MessageStyle: §f" + (currentStyle.isBlank() ? "无" : currentStyle) + " §7[预览: ", "", true));
        segments.add(new ChatNotifier.AnimatedSegment("Hello Kwrg IRC!", currentStyle, false));
        segments.add(new ChatNotifier.AnimatedSegment("§7] §e| 用法: /irc ms <rainbow | sunset | #HEX | gradient(...)>", "", true));

        ChatNotifier.sendAnimatedInChatScreen(segments);
        return 0;
    }
}