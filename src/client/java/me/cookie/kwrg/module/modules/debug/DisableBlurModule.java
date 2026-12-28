package me.cookie.kwrg.module.modules.debug;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import net.minecraft.network.chat.Component;

import java.util.Locale;

public class DisableBlurModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public boolean disableBlur = false;
        public float blurQuality = 8.0f;
        public float blurSize = 16.0f;
    }

    public DisableBlurModule() {
        super("disableBlur", Category.DEBUG, PanelItemComponent.ItemType.TOGGLE, () -> CONFIG.get().disableBlur, CONFIG);
    }

    /**
     * 二级菜单点击：快速开关背景毛玻璃
     */
    @Override
    public void onExecute() {
        Settings config = CONFIG.get();
        config.disableBlur = !config.disableBlur;
        IrcConfig.save();

        if (config.disableBlur) {
            ChatNotifier.send("§aBlur 已: §c禁用", NotificationType.INFO);
        } else {
            ChatNotifier.send("§aBlur 已: §a启用", NotificationType.INFO);
        }
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderTertiaryUI(panel);
    }

    private void renderTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(new TextInfoPaneComponent(
                "当前参数",
                () -> {
                    if (CONFIG.get().disableBlur) {
                        return Component.literal("§c已禁用 (透明)");
                    }
                    return Component.literal(String.format(Locale.ROOT, "§bQ: %.1f §7| §bS: %.1f", CONFIG.get().blurQuality, CONFIG.get().blurSize));
                },
                false
        ));

        panel.child(TextInfoPaneComponent.header("预设"));

        panel.child(new PanelItemComponent(
                "Balanced (3.0, 16.0)",
                PanelItemComponent.ItemType.TOGGLE,
                () -> applyPreset(3.0f, 16.0f, "Balanced", panel),
                null,
                () -> !CONFIG.get().disableBlur && Math.abs(CONFIG.get().blurQuality - 3.0f) < 0.05f && Math.abs(CONFIG.get().blurSize - 16.0f) < 0.05f
        ));

        panel.child(new PanelItemComponent(
                "Performance (2.0, 14.0)",
                PanelItemComponent.ItemType.TOGGLE,
                () -> applyPreset(2.0f, 14.0f, "Performance", panel),
                null,
                () -> !CONFIG.get().disableBlur && Math.abs(CONFIG.get().blurQuality - 2.0f) < 0.05f && Math.abs(CONFIG.get().blurSize - 14.0f) < 0.05f
        ));

        panel.child(new PanelItemComponent(
                "Ultra (8.0, 16.0)",
                PanelItemComponent.ItemType.TOGGLE,
                () -> applyPreset(8.0f, 16.0f, "Ultra", panel),
                null,
                () -> !CONFIG.get().disableBlur && Math.abs(CONFIG.get().blurQuality - 8.0f) < 0.05f && Math.abs(CONFIG.get().blurSize - 16.0f) < 0.05f
        ));

        panel.child(TextInfoPaneComponent.header("自定义数值 (右键滑块可重置)"));

        panel.child(SliderPaneComponent.ofFloat(
                "模糊质量 Quality",
                0.5f, 32.0f, 8.0f, 0.5f,
                () -> CONFIG.get().blurQuality,
                v -> {
                    Settings s = CONFIG.get();
                    s.blurQuality = Math.round(v * 10.0f) / 10.0f;
                    s.disableBlur = false;
                },
                v -> String.format(Locale.ROOT, "%.1f", v)
        ));

        panel.child(SliderPaneComponent.ofFloat(
                "模糊半径 Size",
                1.0f, 64.0f, 16.0f, 0.5f,
                () -> CONFIG.get().blurSize,
                v -> {
                    Settings s = CONFIG.get();
                    s.blurSize = Math.round(v * 10.0f) / 10.0f;
                    s.disableBlur = false;
                },
                v -> String.format(Locale.ROOT, "%.1f", v)
        ));
    }

    private static void applyPreset(float quality, float size, String name, TertiaryPanelComponent panel) {
        Settings config = CONFIG.get();
        boolean prevDisabled = config.disableBlur;
        float prevQuality = config.blurQuality;
        float prevSize = config.blurSize;

        Runnable applyNext = () -> {
            Settings s = CONFIG.get();
            s.disableBlur = false;
            s.blurQuality = quality;
            s.blurSize = size;
            IrcConfig.saveDelayed(400L);
        };
        Runnable restorePrev = () -> {
            Settings s = CONFIG.get();
            s.disableBlur = prevDisabled;
            s.blurQuality = prevQuality;
            s.blurSize = prevSize;
            IrcConfig.saveDelayed(400L);
        };

        applyNext.run();
        if (prevDisabled || Math.abs(prevQuality - quality) > 1e-4f || Math.abs(prevSize - size) > 1e-4f) {
            panel.recordCustomAction(restorePrev, applyNext);
        }
        ChatNotifier.send("§a已应用 " + name + " 预设: §f" + quality + ", " + size, NotificationType.SUCCESS);
    }
}
