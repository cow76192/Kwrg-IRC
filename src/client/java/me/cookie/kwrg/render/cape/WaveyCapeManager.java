package me.cookie.kwrg.render.cape;

import me.cookie.kwrg.irc.manager.PlayerCustomizationManager;
import me.cookie.kwrg.mixin.accessor.EntityRenderDispatcherAccessor;
import me.cookie.kwrg.module.modules.functions.CustomCapeModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.resources.model.EquipmentAssetManager;
import net.minecraft.client.resources.model.EquipmentClientInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.Equippable;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class WaveyCapeManager {

    private static final Map<UUID, WaveyCapeSimulation> SIMULATIONS = new ConcurrentHashMap<>();
    private static volatile long previousWindTimeMs;
    private static volatile long windTimeMs;

    private WaveyCapeManager() {
    }

    public static void tick(Minecraft mc) {
        CustomCapeModule.Settings settings = CustomCapeModule.CONFIG.get();
        if (!settings.waveyCapeEnabled) {
            clearAll();
            return;
        }
        ClientLevel level = mc.level;
        if (level == null) {
            clearAll();
            return;
        }
        sampleWindTime();
        float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Set<UUID> active = new HashSet<>();
        for (AbstractClientPlayer player : level.players()) {
            if (!isEligible(mc, player)) {
                continue;
            }
            UUID id = player.getUUID();
            WaveyCapeSimulation simulation = SIMULATIONS.get(id);
            if (simulation == null) {
                simulation = new WaveyCapeSimulation();
                SIMULATIONS.put(id, simulation);
                simulation.applyMovement(1.0F, 1.0F, 0.0F);
                for (int i = 0; i < 5; i++) {
                    step(simulation, player, settings, partialTick);
                }
            }
            step(simulation, player, settings, partialTick);
            active.add(id);
        }
        SIMULATIONS.keySet().removeIf(id -> !active.contains(id));
    }

    public static WaveyCapeRenderData snapshot(Player player, AvatarRenderState state, boolean hasCustomCape) {
        CustomCapeModule.Settings settings = CustomCapeModule.CONFIG.get();
        if (!settings.waveyCapeEnabled || state == null || state.isInvisible) {
            return null;
        }
        if (hasWings(Minecraft.getInstance(), state.chestEquipment, state.isFallFlying)) {
            return null;
        }
        if (!hasCustomCape && (!state.showCape || state.skin == null || state.skin.cape() == null)) {
            return null;
        }
        WaveyCapeSimulation simulation = SIMULATIONS.get(player.getUUID());
        if (simulation == null) {
            return null;
        }
        WaveyCapeStyle style = settings.waveyCapeStyle != null ? settings.waveyCapeStyle : WaveyCapeStyle.SMOOTH;
        return new WaveyCapeRenderData(simulation, style, settings.waveyWindWaves, player.isUnderWater(), previousWindTimeMs, windTimeMs);
    }

    public static void clearAll() {
        SIMULATIONS.clear();
        previousWindTimeMs = 0L;
        windTimeMs = 0L;
    }

    private static void sampleWindTime() {
        long now = System.currentTimeMillis();
        if (windTimeMs == 0L) {
            previousWindTimeMs = now;
            windTimeMs = now;
            return;
        }
        previousWindTimeMs = windTimeMs;
        windTimeMs = now;
    }

    private static boolean isEligible(Minecraft mc, AbstractClientPlayer player) {
        if (player.isInvisible() || player.isSpectator()) {
            return false;
        }
        if (hasWings(mc, player.getItemBySlot(EquipmentSlot.CHEST), player.isFallFlying())) {
            return false;
        }
        if (PlayerCustomizationManager.isPlayerCapeLoaded(player)) {
            return true;
        }
        if (!player.isModelPartShown(PlayerModelPart.CAPE)) {
            return false;
        }
        PlayerSkin skin = player.getSkin();
        return skin != null && skin.cape() != null;
    }

    private static boolean hasWings(Minecraft mc, ItemStack chest, boolean fallFlying) {
        return fallFlying || hasEquipmentLayer(mc, chest, EquipmentClientInfo.LayerType.WINGS);
    }

    /** Matches the layer lookup used by vanilla's cape and armor rendering. */
    public static boolean hasEquipmentLayer(ItemStack stack, EquipmentClientInfo.LayerType layerType) {
        return hasEquipmentLayer(Minecraft.getInstance(), stack, layerType);
    }

    private static boolean hasEquipmentLayer(Minecraft mc, ItemStack stack, EquipmentClientInfo.LayerType layerType) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
        if (equippable == null || equippable.assetId().isEmpty()) {
            return false;
        }
        EquipmentAssetManager equipmentAssets = ((EntityRenderDispatcherAccessor) mc.getEntityRenderDispatcher()).kwrg$getEquipmentAssets();
        EquipmentClientInfo info = equipmentAssets.get(equippable.assetId().get());
        return !info.getLayers(layerType).isEmpty();
    }

    private static void step(WaveyCapeSimulation simulation, AbstractClientPlayer player, CustomCapeModule.Settings settings, float partialTick) {
        double cloakX = player.avatarState().getInterpolatedCloakX(partialTick);
        double cloakZ = player.avatarState().getInterpolatedCloakZ(partialTick);
        double cloakLagX = cloakX - player.getX();
        double cloakLagZ = cloakZ - player.getZ();
        float bodyRot = player.yBodyRot;
        double sinBody = Math.sin(bodyRot * 0.017453292F);
        double cosBody = -Math.cos(bodyRot * 0.017453292F);
        float heightMultiplier = settings.waveyHeightMultiplier;
        float straveMultiplier = settings.waveyStraveMultiplier;
        boolean underwater = player.isUnderWater();
        if (underwater) {
            heightMultiplier *= 2.0F;
        }
        double fallSwing = Mth.clamp((player.yo - player.getY()) * 10.0, 0.0, 1.0);
        float gravity = underwater ? settings.waveyGravity / 10.0F : settings.waveyGravity;
        float moveX = (float) (player.getX() - player.xo);
        float moveZ = (float) (player.getZ() - player.zo);
        float yawRadians = (float) Math.toRadians(-player.getYRot());
        float yawCos = (float) Math.cos(yawRadians);
        float yawSin = (float) Math.sin(yawRadians);
        float strafeX = yawCos * moveX - yawSin * moveZ;
        boolean crouching = player.isCrouching();
        boolean wasSneaking = simulation.isSneaking();
        double changeX = (cloakLagX * sinBody + cloakLagZ * cosBody) + fallSwing + (crouching && !wasSneaking ? 3.0 : 0.0);
        double changeY = ((player.getY() - player.yo) * heightMultiplier) + (crouching && !wasSneaking ? 1.0 : 0.0);
        double changeZ = -strafeX * straveMultiplier;
        float swimRotation = player.isVisuallySwimming() ? player.getXRot() + 90.0F : 0.0F;
        simulation.step(new WaveyCapeSimulation.TickInput((float) changeX, (float) changeY, (float) changeZ, gravity, crouching, swimRotation));
    }
}
