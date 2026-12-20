package me.cookie.kwrg.mixin;

import me.cookie.kwrg.gui.IrcScreen;
import me.cookie.kwrg.gui.notification.NotificationManager;
import me.cookie.kwrg.irc.IrcMessageHandler;
import me.cookie.kwrg.module.modules.functions.ImportantPlayerModule;
import me.cookie.kwrg.render.*;
import me.cookie.kwrg.render.particleLyrics.ParticleLyricsRenderer;
import me.cookie.kwrg.util.svg.render.SvgChatRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.Scoreboard;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
public abstract class HudNotificationMixin {

    @Shadow @Final private Minecraft minecraft;
    @Shadow private @Nullable Component title;
    @Shadow private @Nullable Component subtitle;
    @Shadow private int titleTime;
    @Shadow @Final private PlayerTabOverlay tabList;

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void kwrg$onUpdateAnimatedTitle(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (this.titleTime > 0 && IrcMessageHandler.ImportantTitleManager.isShowing() && ImportantPlayerModule.CONFIG.get().importantPlayer) {
            this.title = IrcMessageHandler.ImportantTitleManager.getAnimatedTitle();
            this.subtitle = IrcMessageHandler.ImportantTitleManager.getAnimatedSubtitle();
        } else if (this.titleTime <= 0) {
            IrcMessageHandler.ImportantTitleManager.stop();
        }
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void kwrg$onExtractStateHead(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        SvgChatRenderer.beginFrame();
        DynamicIslandRenderer.setCurrentExtractor(graphics);
        DynamicIslandRenderer.beginTabShiftFrame();
        DynamicIslandRenderer.updateAnimationState();
        ScoreboardIslandRenderer.resetFrameState();
        InventoryHudRenderer.resetFrameState();
        PlayerDollHudRenderer.resetFrameState();
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void kwrg$onExtractHudNotification(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        float delta = deltaTracker != null ? deltaTracker.getGameTimeDeltaPartialTick(true) : 0.016f;

        int mouseX = -1;
        int mouseY = -1;
        if (this.minecraft.gui.screen() != null) {
            var window = this.minecraft.getWindow();
            mouseX = (int) (this.minecraft.mouseHandler.xpos() * ((double) window.getGuiScaledWidth() / (double) window.getScreenWidth()));
            mouseY = (int) (this.minecraft.mouseHandler.ypos() * ((double) window.getGuiScaledHeight() / (double) window.getScreenHeight()));
        }

        NotificationManager.render(graphics, mouseX, mouseY, delta);
        PlayerFinderRadarRenderer.render(graphics, delta);
        InventoryHudRenderer.render(graphics, delta);
        PlayerDollHudRenderer.render(graphics, delta);

        if (this.minecraft.level != null && !this.minecraft.gui.hud.isHidden()) {
            ParticleLyricsRenderer.render(graphics);
        }

        if (this.minecraft.level != null && !this.minecraft.options.keyPlayerList.isDown() && DynamicIslandRenderer.isTabAnimating()) {
            if (DynamicIslandRenderer.wasSkyHanniActive()) {
                DynamicIslandRenderer.renderSkyHanniTab(graphics);
            } else if (DynamicIslandRenderer.wasSkyblockerActive()) {
                DynamicIslandRenderer.renderSkyblockerTab(graphics);
            } else {
                Scoreboard scoreboard = this.minecraft.level.getScoreboard();
                this.tabList.extractRenderState(graphics, graphics.guiWidth(), scoreboard, null);
            }
        }

        if (!(this.minecraft.gui.screen() instanceof IrcScreen)) {
            DynamicIslandRenderer.render(graphics, delta);
        }
    }
}
