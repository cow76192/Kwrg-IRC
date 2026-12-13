package me.cookie.kwrg.module.modules.functions;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.pane.TextInfoPaneComponent;
import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.config.ModuleConfig;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.ServerPackManager;
import me.cookie.kwrg.util.skyblock.SkyblockItemModels;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;

public final class PackDisablerModule extends Module {
    public static final ModuleConfig<Settings> CONFIG = new ModuleConfig<>(Settings.class);
    private static Boolean lastEnabled;

    public static final class Settings {
        public boolean packDisablerEnabled = true;
        public boolean packDisablerHeadIcons = true;
        public boolean packDisablerTubaIcons = true;
    }

    public PackDisablerModule() {
        super("packDisabler", Category.FUNCTIONS, PanelItemComponent.ItemType.TOGGLE, PackDisablerModule::enabled, CONFIG);
        SkyblockItemModels.init();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ServerPackManager.leave());
    }

    public static boolean enabled() {
        return CONFIG.get().packDisablerEnabled;
    }

    @Override
    public void onExecute() {
        CONFIG.update(settings -> settings.packDisablerEnabled = !settings.packDisablerEnabled);
        sync();
    }

    @Override
    public void buildTertiaryUI(TertiaryPanelComponent panel) {
        panel.clearChildren();
//        panel.setPanelWidth(222);
        panel.child(TextInfoPaneComponent.header("自定义材质未覆盖时"));
        panel.child(new PanelItemComponent("头颅类优先用官方图标", PanelItemComponent.ItemType.TOGGLE,
                () -> CONFIG.update(s -> s.packDisablerHeadIcons = !s.packDisablerHeadIcons),
                null, () -> CONFIG.get().packDisablerHeadIcons));
        panel.child(new PanelItemComponent("Tuba 系列优先用官方图标", PanelItemComponent.ItemType.TOGGLE,
                () -> CONFIG.update(s -> s.packDisablerTubaIcons = !s.packDisablerTubaIcons),
                null, () -> CONFIG.get().packDisablerTubaIcons));
    }

    @Override
    protected void onConfigLoaded() {
        sync();
    }

    private static void sync() {
        boolean enabled = enabled();
        Boolean previous = lastEnabled;
        lastEnabled = enabled;
        if (previous == null || previous == enabled) return;
        Minecraft.getInstance().execute(() -> {
            if (!enabled) ServerPackManager.disable();
            ChatNotifier.send(enabled ? "§b[PackDisabler] §f已开启，下次进入 SkyBlock 生效"
                    : "§b[PackDisabler] §f已关闭，正在重新加载资源", NotificationType.INFO);
        });
    }
}
