package me.cookie.kwrg.module.modules.debug;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import net.minecraft.network.chat.Component;

import java.util.Locale;

public class DynamicIslandAAValve extends Module {

    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);

    public static final class Settings {
        public float dynamicIslandAAValue = 0.35f;
    }

    public DynamicIslandAAValve() {
        super("DynamicIslandAAValve", Category.DEBUG, PanelItemComponent.ItemType.TRIGGER, CONFIG);
    }

    @Override
    public void onExecute() {}

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();

        panel.child(new TextInfoPaneComponent(
                "当前 AA 值",
                () -> Component.literal(String.format(Locale.ROOT, "§b%.2f", CONFIG.get().dynamicIslandAAValue)),
                true
        ));

        panel.child(TextInfoPaneComponent.header("抗锯齿阈值 (右键滑块重置为 0.35)"));
        panel.child(SliderPaneComponent.ofFloat(
                "AA 值",
                0.0f, 5.0f, 0.35f, 0.05f,
                () -> CONFIG.get().dynamicIslandAAValue,
                v -> CONFIG.get().dynamicIslandAAValue = Math.round(v * 100.0f) / 100.0f,
                v -> String.format(Locale.ROOT, "%.2f", v)
        ));
    }
}