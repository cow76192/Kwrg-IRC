package me.cookie.kwrg.irc.manager.slayer;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class VoidgloomBeacon {
    private static final double LANDING_RANGE_SQUARED = 9.0;
    private static final int THROW_WINDOW_TICKS = 12;
    private static final int PLACED_LIFETIME_TICKS = 140;

    private Vec3 throwOrigin;
    private int throwUntil;
    private Entity flying;
    private Vec3 lastFlightPosition;
    private int flightSeenAt;
    private BlockPos placed;
    private int placedAt;

    void update(ClientLevel level, EnderMan boss, int tick) {
        if (placed != null && (tick - placedAt > PLACED_LIFETIME_TICKS || !level.getBlockState(placed).is(Blocks.BEACON))) {
            placed = null;
        }
        if (flying != null && (!flying.isRemoved() && isFlyingBeacon(flying))) {
            lastFlightPosition = flying.position();
            flightSeenAt = tick;
            return;
        }
        flying = null;

        BlockState held = boss.getCarriedBlock();
        if (held != null && held.is(Blocks.BEACON)) {
            throwOrigin = boss.position();
            throwUntil = tick + THROW_WINDOW_TICKS;
            return;
        }
        if (placed != null) return;

        boolean sawThrow = throwOrigin != null && tick <= throwUntil;
        Vec3 origin = sawThrow ? throwOrigin : boss.position();
        double range = sawThrow ? 7.0 : 3.0;
        var area = AABB.ofSize(origin, range * 2.0, range * 2.0, range * 2.0);
        Entity match = null;
        double distance = Double.POSITIVE_INFINITY;
        boolean tied = false;
        for (Entity entity : level.getEntities(boss, area, VoidgloomBeacon::isFlyingBeacon)) {
            if (!sawThrow && entity.tickCount > 3) continue;
            double score = entity.distanceToSqr(origin);
            if (score > range * range) continue;
            if (score + 0.25 < distance) {
                match = entity;
                distance = score;
                tied = false;
            } else if (score <= distance + 0.25) {
                tied = true;
            }
        }
        if (match != null && !tied) {
            flying = match;
            lastFlightPosition = match.position();
            flightSeenAt = tick;
            throwOrigin = null;
        }
    }

    void blockChanged(BlockPos pos, BlockState state, int tick) {
        if (!state.is(Blocks.BEACON)) {
            if (pos.equals(placed)) placed = null;
            return;
        }
        Vec3 flightPosition = flying == null || flying.isRemoved() ? lastFlightPosition : flying.position();
        if (flightPosition == null || tick - flightSeenAt > THROW_WINDOW_TICKS
                || Vec3.atCenterOf(pos).distanceToSqr(flightPosition) > LANDING_RANGE_SQUARED) return;
        placed = pos.immutable();
        placedAt = tick;
        flying = null;
        lastFlightPosition = null;
        throwOrigin = null;
    }

    Entity flying() { return flying; }
    BlockPos placed() { return placed; }

    private static boolean isFlyingBeacon(Entity entity) {
        if (entity.isRemoved()) return false;
        if (entity instanceof ArmorStand stand) return stand.getItemBySlot(EquipmentSlot.HEAD).is(Items.BEACON);
        if (entity instanceof FallingBlockEntity block) return block.getBlockState().is(Blocks.BEACON);
        return entity instanceof Display.BlockDisplay display && display.getBlockState().is(Blocks.BEACON);
    }
}
