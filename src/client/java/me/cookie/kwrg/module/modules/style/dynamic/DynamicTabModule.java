package me.cookie.kwrg.module.modules.style.dynamic;

import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.hud.HudElementRegistry;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.util.ChatNotifier;

public class DynamicTabModule extends DynamicModule {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public float tabOpacity = 1.0f;
        public boolean dynamicTab = true;
        public boolean islandPosAffectsTab = true;
    }

    public DynamicTabModule() {
        super("dynamicTab", HudElementRegistry.ISLAND, CONFIG);
    }

    @Override
    public boolean isActive() {
        return CONFIG.get().dynamicTab;
    }

    @Override
    public void onExecute() {
        CONFIG.get().dynamicTab = !CONFIG.get().dynamicTab;
        save();

        ChatNotifier.send(CONFIG.get().dynamicTab ? "§adynamicTab 已: §a开启" : "§edynamicTab 已: §c关闭",
                CONFIG.get().dynamicTab ? NotificationType.SUCCESS : NotificationType.ERR);
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(header("Tab 面板透明度 (0 = 完全透明 / 右键重置)"));
        panel.child(SliderPaneComponent.ofInt(
                "透明度",
                0, 100, 100,
                () -> Math.clamp(Math.round(CONFIG.get().tabOpacity * 100.0f), 0, 100),
                percent -> CONFIG.get().tabOpacity = percent / 100.0f,
                percent -> percent + "%"
        ));

        panel.child(header("展开行为"));
        panel.child(toggle("Follow Island Position", () -> CONFIG.get().islandPosAffectsTab, this::toggleFollowIslandPosition));

        panel.child(header("Position"));
        panel.child(row("Link to HudEditor", this::openEditor));
    }

    private void toggleFollowIslandPosition() {
        if (CONFIG.get().islandPosAffectsTab) {
            CONFIG.get().islandPosAffectsTab = false;
            save();
            return;
        }

        if (!HudElementRegistry.isEnabled(HudElementRegistry.ISLAND)) {
            ChatNotifier.send("§cDynamicIsland 未开启，Follow Island Position 不会生效。§7请先开启 dynamicIsland。",
                    NotificationType.WARN);
            return;
        }

        CONFIG.get().islandPosAffectsTab = true;
        save();
    }
}
