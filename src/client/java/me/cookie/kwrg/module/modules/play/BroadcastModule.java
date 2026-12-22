package me.cookie.kwrg.module.modules.play;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;

public class BroadcastModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public boolean broadcastEnabled = false;
        public boolean broadcastMineshaft = false;
        public boolean broadcastVolcano = false;
    }

    public BroadcastModule() {
        super("broadcast", Category.PLAY, PanelItemComponent.ItemType.TOGGLE, () -> CONFIG.get().broadcastEnabled, CONFIG);
    }

    @Override
    public void onExecute() {
        toggleBroadcast();
    }

    private static void toggleBroadcast() {
        CONFIG.update(config -> config.broadcastEnabled = !config.broadcastEnabled);
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        renderBroadcastUI(panel);
    }

    private void renderBroadcastUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(new PanelItemComponent(
                "\u5f00\u542f\u5e7f\u64ad",
                PanelItemComponent.ItemType.TOGGLE,
                (btn, click) -> {
                    toggleBroadcast();
                    renderBroadcastUI(panel);
                },
                null,
                () -> CONFIG.get().broadcastEnabled
        ));

        panel.child(TextInfoPaneComponent.header("\u5e7f\u64ad\u8303\u56f4"));

        panel.child(new PanelItemComponent(
                "Glacite Mineshaft",
                PanelItemComponent.ItemType.TOGGLE,
                (btn, click) -> {
                    CONFIG.update(config -> config.broadcastMineshaft = !config.broadcastMineshaft);
                    renderBroadcastUI(panel);
                },
                null,
                () -> CONFIG.get().broadcastMineshaft
        ));

        panel.child(new PanelItemComponent(
                "Crimson Isle Volcano",
                PanelItemComponent.ItemType.TOGGLE,
                (btn, click) -> {
                    CONFIG.update(config -> config.broadcastVolcano = !config.broadcastVolcano);
                    renderBroadcastUI(panel);
                },
                null,
                () -> CONFIG.get().broadcastVolcano
        ));

    }
}
