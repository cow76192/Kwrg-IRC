package me.cookie.kwrg.module.modules.debug;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.Navigator;

import java.util.Locale;

public class NavigatorWeightModule extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public float navigatorWeight = 1.0f;
    }

    private static final float MIN_WEIGHT = 0.8f;
    private static final float MAX_WEIGHT = 2.2f;

    public NavigatorWeightModule() {
        super("navigatorWeight", Category.DEBUG, PanelItemComponent.ItemType.TRIGGER, CONFIG);
    }

    @Override
    protected void onConfigLoaded() {
        Navigator.setHeuristicWeight(CONFIG.get().navigatorWeight);
    }

    @Override
    public void onExecute() {
        ChatNotifier.sendInChatScreen("§6[IRC] 寻路启发式权重: §f" + format(CONFIG.get().navigatorWeight) + " §7(右键调节)");
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(TextInfoPaneComponent.header("寻路启发式权重 (1.00 = 最稳定解 / 右键重置)"));
        panel.child(SliderPaneComponent.ofFloat(
                "权重 w",
                MIN_WEIGHT, MAX_WEIGHT, 1.0f, 0.05f,
                () -> CONFIG.get().navigatorWeight,
                value -> {
                    float weight = Math.round(value * 100.0f) / 100.0f;
                    CONFIG.get().navigatorWeight = weight;
                    Navigator.setHeuristicWeight(weight);
                },
                NavigatorWeightModule::format
        ));
    }

    private static String format(float weight) {
        return String.format(Locale.ROOT, "%.2f", weight);
    }
}
