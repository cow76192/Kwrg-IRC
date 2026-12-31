package me.cookie.kwrg.module;

import me.cookie.kwrg.module.modules.cheat.*;
import me.cookie.kwrg.module.modules.config.LoadModule;
import me.cookie.kwrg.module.modules.config.ShareModule;
import me.cookie.kwrg.module.modules.debug.*;
import me.cookie.kwrg.module.modules.functions.*;
import me.cookie.kwrg.module.modules.play.BroadcastModule;
import me.cookie.kwrg.module.modules.functions.AutoLModule;
import me.cookie.kwrg.module.modules.play.PlayModule;
import me.cookie.kwrg.module.modules.style.*;
import me.cookie.kwrg.module.modules.style.dynamic.*;

import java.util.*;

public class ModuleManager {

    private static final Map<String, Module> MODULES = new LinkedHashMap<>();

    static {
        // --- DEBUG 模块 ---
        register(new ConnectModule());
        register(new DisconnectModule());
        register(new ClearIndexCacheModule());
        register(new ReloadRepoModule());
        register(new PingModule());
        register(new BroadcastTestModule());
        register(new DisableBlurModule());
        register(new GuiFpsModule());
        register(new TitleStyleModule());
        register(new NavigatorWeightModule());
        register(new DynamicIslandAAValve());
        register(new ClearCapeCacheModule());
        // --- CONFIG 模块 ---
        register(new LoadModule());
        register(new ShareModule());

        // --- FUNCTIONS 模块 ---
        register(new HideArmorModule());
        register(new GlowColorModule());
        register(new OnlineModule());
        register(new ImportantPlayerModule());
        register(new PlayerFinderModule());
        register(new WaypointModule());
        register(new RatProtectModule());
        register(new RouteModule());
        register(new ChannelModule());
        register(new ModelScaleModule());
        register(new CustomCapeModule());
        register(new NickModule());
        register(new AntiNickModule());
        register(new PackDisablerModule());
        register(new ChatSuffixModule());
        register(new NavigatorModule());
        register(new AutoPurchasePassModule());
        register(new WindowModule());

        // --- STYLE 模块 ---
        register(new RankModule());
        register(new NameStyleModule());
        register(new MessageStyleModule());
        register(new ChatModule());
        register(new DynamicIslandModule());
        register(new DynamicTabModule());
        register(new DynamicScoreboardModule());
        register(new FontModule());
        register(new GuiStyleModule());
        register(new GuiScaleModule());
        register(new HudEditorModule());
        register(new InventoryHudModule());
        register(new PlayerDollHudModule());
        register(new ParticleLyricsModule());
        // --- PLAY 模块 ---
        register(new PlayModule());
        register(new BroadcastModule());
        register(new AutoLModule());

        // --- CHEAT 模块 ---
        register(new DanceRoomModule());
        register(new ExperimentsModule());
        register(new ESPModule());
        register(new GlaciteAdventurerModule());
        register(new FreecamModule());
        register(new RefillModule());
        register(new GemstoneESPModule());
        register(new WormLavaESPModule());
        register(new HarpModule());
        register(new AutoFishModule());
    }

    public static void init() {
        // Calling this method runs the static module registrations before the profile is loaded.
    }

    public static void register(Module module) {
        module.registerConfig();
        MODULES.put(module.getName().toLowerCase(Locale.ROOT), module);
    }

    public static Module getModule(String name) {
        if (name == null) return null;
        return MODULES.get(name.toLowerCase(Locale.ROOT));
    }

    public static List<Module> getModulesByCategory(Category category) {
        List<Module> list = new ArrayList<>();
        for (Module m : MODULES.values()) {
            if (m.getCategory() == category) {
                list.add(m);
            }
        }
        return list;
    }

    public static boolean updateOnlinePlayers(List<String> players) {
        return OnlineModule.updateOnlinePlayers(players);
    }

    public static void setPendingGuiQuery(boolean pending) {
        OnlineModule.setPendingGuiQuery(pending);
    }

    public static List<String> getCachedOnlinePlayers() {
        return OnlineModule.getCachedOnlinePlayers();
    }
}
