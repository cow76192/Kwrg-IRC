package me.cookie.kwrg.module.modules.play;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;

public class BroadcastModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public boolean broadcastEnabled = false;
        public boolean broadcastMineshaft = true;
        public boolean broadcastVolcano = true;
    }

    public BroadcastModule() {
        super("broadcast", Category.PLAY, PanelItemComponent.ItemType.TOGGLE, () -> CONFIG.get().broadcastEnabled, CONFIG);
    }

    @Override
    public void onExecute() {
        Settings config = CONFIG.get();
        config.broadcastEnabled = !config.broadcastEnabled;
        IrcConfig.save();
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
                    Settings config = CONFIG.get();
                    config.broadcastEnabled = !config.broadcastEnabled;
                    IrcConfig.save();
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
                    Settings config = CONFIG.get();
                    config.broadcastMineshaft = !config.broadcastMineshaft;
                    IrcConfig.save();
                    renderBroadcastUI(panel);
                },
                null,
                () -> CONFIG.get().broadcastMineshaft
        ));

        panel.child(new PanelItemComponent(
                "Crimson Isle Volcano",
                PanelItemComponent.ItemType.TOGGLE,
                (btn, click) -> {
                    Settings config = CONFIG.get();
                    config.broadcastVolcano = !config.broadcastVolcano;
                    IrcConfig.save();
                    renderBroadcastUI(panel);
                },
                null,
                () -> CONFIG.get().broadcastVolcano
        ));

        panel.child(TextInfoPaneComponent.header("\u8bf4\u660e"));

        panel.child(new PanelItemComponent("\u8fdb\u5165\u5927\u5385\u65f6\u5411 /icall \u53d1\u9001\u5e7f\u64ad"));
        panel.child(new PanelItemComponent("\u5176\u4ed6\u4eba\u53ef\u70b9\u51fb [join] \u9080\u8bf7\u4f60\u7ec4\u961f"));
        panel.child(new PanelItemComponent("\u706b\u5c71\u4ec5\u5728 CATACLYSMIC \u9636\u6bb5\u5e7f\u64ad"));
    }
}
