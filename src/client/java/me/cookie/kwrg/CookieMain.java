package me.cookie.kwrg;

import com.mojang.blaze3d.platform.InputConstants;
import me.cookie.kwrg.gui.util.FontManagerHelper;
import me.cookie.kwrg.gui.util.TpsTracker;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.IrcCommand;
import me.cookie.kwrg.irc.config.IrcConfig;
import me.cookie.kwrg.irc.manager.*;
import me.cookie.kwrg.module.ModuleManager;
import me.cookie.kwrg.module.modules.style.FontModule;
import me.cookie.kwrg.module.modules.style.ParticleLyricsModule;
import me.cookie.kwrg.render.particleLyrics.WorldParticleLyricsRenderer;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.EmojiUtil;
import me.cookie.kwrg.util.GreetingManager;
import me.cookie.kwrg.util.svg.render.SvgChatRenderer;
import me.cookie.kwrg.util.skyblock.SkyblockItemHelper;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import me.cookie.kwrg.window.render.WorldWindow;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.player.Player;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;

public class CookieMain implements ClientModInitializer {
    public static final String MOD_ID = "kwrg";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final KeyMapping openIrcKey = new KeyMapping(
            "key.kwrg.open_irc_screen",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_RIGHT_SHIFT,
            KeyMapping.Category.MISC
    );

    @Override
    public void onInitializeClient() {
        LOGGER.info(":D");
        ModuleManager.init();
        WorldParticleLyricsRenderer.init();
        IrcConfig.load();
        WorldWindow.init();
        IrcCommand.register();
        SkyblockLocation.init();
        WaypointManager.init();
        ESPManager.init();
        GlaciteAdventurerManager.init();
        ChatWaypointManager.init();
        BroadcastManager.init();
        RouteManager.init();
        GemstoneESPManager.init();
        ClientTickEvents.START_CLIENT_TICK.register(FreecamManager::validateSession);
        WormLavaESPManager.init();

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> ParticleLyricsModule.stop());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> SvgChatRenderer.clear());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> SvgChatRenderer.clear());
        // 资源包与着色器重载时释放 SVG GPU 纹理与管线状态，下一帧自动重建。
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath(MOD_ID, "svg_compositor"),
                (ResourceManagerReloadListener) manager -> SvgChatRenderer.reloadResources());

        CompletableFuture.runAsync(() -> {
            try {
                SkyblockItemHelper.indexItemRepo();
                LOGGER.info("indexItemRepo completed");
                EmojiUtil.reload();
            } catch (Throwable e) {
                LOGGER.error("Failed to indexItemRepo", e);
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ChatNotifier.flush();
            TpsTracker.tick();
            ExperimentsManager.onTick(client);
            GemstoneESPManager.onTick(client);
            WormLavaESPManager.onTick(client);
            GlaciteAdventurerManager.onTick(client);
            HarpManager.onTick(client);
            AntiNickManager.onTick(client);
            RefillManager.onTick(client);
            BroadcastManager.onTick(client);
            ParticleLyricsModule.tick();
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            GreetingManager.onSessionJoin();
            IrcClient.connect();
            DanceRoomManager.resetStateAndRelease();
            AutoFishManager.resetState();
            RefillManager.reset();
            String configuredFont = FontModule.CONFIG.get().guiFont;
            if (configuredFont != null && !configuredFont.isBlank() && !FontManagerHelper.DEFAULT_FONT.equalsIgnoreCase(configuredFont)) {
                FontManagerHelper.applyFont(configuredFont);
            }
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            FreecamManager.disable();
            AntiNickManager.reset();
            GreetingManager.onSessionDisconnect();
            DanceRoomManager.resetStateAndRelease();
            AutoFishManager.resetState();
            RefillManager.reset();
            AutoLManager.reset();
            BroadcastManager.reset();
            IrcClient.disconnect();
            GemstoneESPManager.onDisconnect();
            WormLavaESPManager.onDisconnect();
            IrcCapeManager.clearAll();
        });

        ClientEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof Player player && player != Minecraft.getInstance().player) {
                PlayerCustomizationManager.preloadIrcPlayer(player.getGameProfile().name());
                IrcCapeManager.onEntityLoad(player);
            }
        });

        ClientEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            if (entity instanceof Player player && player != Minecraft.getInstance().player) {
                IrcCapeManager.onEntityUnload(player);
            }
        });

        Runtime.getRuntime().addShutdownHook(new Thread(IrcConfig::save, "kwrg-shutdown-saver"));
    }
}
