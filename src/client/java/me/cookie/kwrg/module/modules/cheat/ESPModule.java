package me.cookie.kwrg.module.modules.cheat;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.ColorSettingComponent;
import me.cookie.kwrg.gui.component.pane.SliderPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.component.pane.TextInputPaneComponent;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.irc.manager.ESPManager.Target;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ColorUtil;
import net.minecraft.util.ARGB;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

public final class ESPModule extends Module {
    private static final String DEFAULT_COLOR = "#00E5FF";
    private static final int DEFAULT_ALPHA = 100;
    private static final int DEFAULT_HALO_RADIUS = 6;
    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class, Settings::sanitize);

    public enum Style {
        GLOW("发光轮廓"),
        HOLOGRAM("全息高亮"),
        RING("脚下定位环"),
        BEACON("头顶信标");

        final String label;

        Style(String label) {
            this.label = label;
        }

        public boolean usesModel() {
            return this == GLOW || this == HOLOGRAM;
        }
    }

    public static final class Settings {
        public boolean espEnabled;
        // Preserve the keys used by existing profiles, including the original 0–100 range.
        public String espEntityOutlineColor = DEFAULT_COLOR;
        public int espEntityOutlineOpacity = DEFAULT_ALPHA;
        public Set<Target> espHiddenTargets = new LinkedHashSet<>();
        public Style espStyle = Style.GLOW;
        public boolean espTracers = true;
        public int espHaloRadius = DEFAULT_HALO_RADIUS;
        public float espScanSpeed = 1.0f;
        public float espRingSize = 1.0f;

        private void sanitize() {
            if (ColorUtil.parseSingleColor(espEntityOutlineColor) == null) {
                espEntityOutlineColor = DEFAULT_COLOR;
            }
            espEntityOutlineOpacity = Math.clamp(espEntityOutlineOpacity, 0, 100);
            if (espHiddenTargets == null) espHiddenTargets = new LinkedHashSet<>();
            espHiddenTargets.remove(null);
            if (espStyle == null) espStyle = Style.GLOW;
            espHaloRadius = Math.clamp(espHaloRadius, 3, 10);
            espScanSpeed = Float.isFinite(espScanSpeed) ? Math.clamp(espScanSpeed, 0.25f, 3.0f) : 1.0f;
            espRingSize = Float.isFinite(espRingSize) ? Math.clamp(espRingSize, 0.75f, 2.0f) : 1.0f;
        }

        public int argb() {
            var color = ColorUtil.parseSingleColor(espEntityOutlineColor);
            int rgb = color == null ? 0x00E5FF : color.getRGB();
            return ARGB.color(Math.round(espEntityOutlineOpacity * 255.0f / 100.0f), rgb);
        }
    }

    private boolean stylePickerOpen;

    public ESPModule() {
        super("ESP", Category.CHEAT, PanelItemComponent.ItemType.TOGGLE, ESPModule::isEnabled, CONFIG);
    }

    public static boolean isEnabled() {
        return CONFIG.get().espEnabled;
    }

    public static boolean showsTarget(Target target) {
        return !CONFIG.get().espHiddenTargets.contains(target);
    }

    @Override
    public void onExecute() {
        CONFIG.update(settings -> settings.espEnabled = !settings.espEnabled);
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();
        String styleLabel = "显示样式 · " + CONFIG.get().espStyle.label;
        panel.child(new TextInputPaneComponent(styleLabel, null).asButton(styleLabel, () -> {
            stylePickerOpen = !stylePickerOpen;
            buildTertiaryUI(panel);
        }));
        if (stylePickerOpen) {
            for (Style style : Style.values()) {
                panel.child(new PanelItemComponent(style.label, PanelItemComponent.ItemType.TRIGGER, () -> {
                    CONFIG.updateDelayed(400, settings -> settings.espStyle = style);
                    stylePickerOpen = false;
                    buildTertiaryUI(panel);
                }, null, () -> CONFIG.get().espStyle == style).withSpawnAnimation());
            }
        }

        panel.child(SliderPaneComponent.ofInt("Alpha（总透明度）", 0, 100, DEFAULT_ALPHA,
                () -> CONFIG.get().espEntityOutlineOpacity, value -> CONFIG.get().espEntityOutlineOpacity = value,
                value -> value + "%"));
        switch (CONFIG.get().espStyle) {
            case GLOW -> panel.child(SliderPaneComponent.ofInt("光晕范围", 3, 10, DEFAULT_HALO_RADIUS,
                    () -> CONFIG.get().espHaloRadius, value -> CONFIG.get().espHaloRadius = value, value -> value + " px"));
            case HOLOGRAM -> panel.child(SliderPaneComponent.ofFloat("扫线速度", 0.25f, 3.0f, 1.0f, 0.25f,
                    () -> CONFIG.get().espScanSpeed, value -> CONFIG.get().espScanSpeed = value, ESPModule::multiplier));
            case RING -> panel.child(SliderPaneComponent.ofFloat("圆环大小", 0.75f, 2.0f, 1.0f, 0.05f,
                    () -> CONFIG.get().espRingSize, value -> CONFIG.get().espRingSize = value, ESPModule::multiplier));
            case BEACON -> { }
        }

        panel.child(TextInfoPaneComponent.header("ESP 颜色"));
        panel.child(new ColorSettingComponent(CONFIG.get().espEntityOutlineColor,
                value -> CONFIG.updateDelayed(400, settings -> settings.espEntityOutlineColor = value)));

        panel.child(new PanelItemComponent("Slayer / Trevor 引线", PanelItemComponent.ItemType.TOGGLE,
                () -> CONFIG.updateDelayed(400, settings -> settings.espTracers = !settings.espTracers),
                null, () -> CONFIG.get().espTracers));
        for (Target target : Target.values()) {
            String label = switch (target) {
                case PLAYER -> "其他玩家";
                case MONSTER -> "怪物";
                case ANIMAL -> "动物";
                case NPC -> "NPC";
                case SLAYER -> "Slayer ESP";
                case TREVOR -> "Trevor ESP";
                case OTHER -> "其他（箱子使用信标）";
            };
            panel.child(new PanelItemComponent(label, PanelItemComponent.ItemType.TOGGLE,
                    () -> CONFIG.updateDelayed(400, settings -> {
                        if (!settings.espHiddenTargets.remove(target)) settings.espHiddenTargets.add(target);
                    }), null, () -> showsTarget(target)));
        }
    }

    private static String multiplier(float value) {
        return String.format(Locale.ROOT, "%.2f×", value);
    }
}
