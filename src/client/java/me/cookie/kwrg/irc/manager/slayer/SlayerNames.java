package me.cookie.kwrg.irc.manager.slayer;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

final class SlayerNames {
    private static final Pattern FORMATTING = Pattern.compile("§[0-9a-fk-or]", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPAWNED_BY = Pattern.compile("\\bSpawned by\\s*:\\s*(?:\\[[^\\]\\r\\n]+\\]\\s*)*([a-zA-Z0-9_]{1,16})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern BOSS_OWNER = Pattern.compile("([a-zA-Z0-9_]{1,16})['’]s?\\h+(?:Slayer\\h+)?Boss", Pattern.CASE_INSENSITIVE);

    private SlayerNames() {
    }

    static String plain(String text) {
        return FORMATTING.matcher(text).replaceAll("").strip();
    }

    static String owner(String text) {
        var spawner = SPAWNED_BY.matcher(text);
        if (spawner.find()) return spawner.group(1);
        var owner = BOSS_OWNER.matcher(text);
        return owner.matches() ? owner.group(1) : null;
    }

    static void forEachLabel(ClientLevel level, AABB area, List<? extends LivingEntity> mobs, BiConsumer<Entity, String> action) {
        for (var mob : mobs) action.accept(mob, plain(mob.getName().getString()));

        for (var stand : level.getEntitiesOfClass(ArmorStand.class, area, Entity::hasCustomName)) {
            action.accept(stand, plain(stand.getName().getString()));
        }

        for (var display : level.getEntitiesOfClass(Display.TextDisplay.class, area, entity -> !entity.isRemoved())) {
            display.getText().getString().lines().forEach(text -> action.accept(display, plain(text)));
        }
    }

    static <T extends LivingEntity> T body(Entity nameplate, List<T> mobs) {
        return body(nameplate, mobs, false);
    }

    static <T extends LivingEntity> T body(Entity nameplate, List<T> mobs, boolean stackedMiniboss) {
        Entity vehicle = nameplate.getVehicle();
        for (T mob : mobs) {
            if (nameplate == mob || vehicle == mob) return mob;
        }

        T best = null;
        T stacked = null;

        long stackGap = Long.MAX_VALUE;
        double first = Double.POSITIVE_INFINITY;
        double second = Double.POSITIVE_INFINITY;

        for (T mob : mobs) {
            Vec3 offset = nameplate.position().subtract(mob.position());
            double horizontal = offset.horizontalDistanceSqr();
            long gap = (long) nameplate.getId() - mob.getId();
            // Hypixel can put extra entities between the miniboss and its nameplate in the spawn sequence.
            if (stackedMiniboss && gap > 0 && gap <= 3 && gap < stackGap
                    && horizontal <= 1.0 && offset.y >= -1.0 && offset.y <= 5.0) {
                stacked = mob;
                stackGap = gap;
            }

            double score = bodyScore(mob, offset, horizontal);
            if (!Double.isFinite(score)) continue;
            if (gap == 1) return mob;

            if (score < first) {
                second = first;
                first = score;
                best = mob;
            } else {
                second = Math.min(second, score);
            }
        }

        if (stacked != null) return stacked;
        return second - first >= 0.05 ? best : null;
    }

    static double bodyScore(Entity nameplate, LivingEntity mob) {
        Vec3 offset = nameplate.position().subtract(mob.position());
        return bodyScore(mob, offset, offset.horizontalDistanceSqr());
    }

    private static double bodyScore(LivingEntity mob, Vec3 offset, double horizontal) {
        if (horizontal > 0.64 || offset.y < -0.35 || offset.y > 3.2) return Double.POSITIVE_INFINITY;
        return horizontal + Math.abs(offset.y - mob.getBbHeight()) * 0.03;
    }

    static double ownerScore(Entity owner, Entity nameplate, LivingEntity mob) {
        return ownerScore(owner, nameplate, mob, true);
    }

    static double ownerScore(Entity owner, Entity nameplate, LivingEntity mob, boolean useEntityOrder) {
        if (owner == mob || owner == nameplate || owner.getVehicle() == mob || owner.getVehicle() == nameplate)
            return -3.0;

        Vec3 offset = owner.position().subtract(nameplate.position());
        long gap = (long) owner.getId() - nameplate.getId();
        double horizontal = offset.horizontalDistanceSqr();
        if (!useEntityOrder) {
            return horizontal <= 1.0 && Math.abs(offset.y) <= 2.0
                    ? horizontal + offset.y * offset.y * 0.04
                    : Double.POSITIVE_INFINITY;
        }
        if (gap > 0 && gap <= 2 && horizontal <= 1.0 && Math.abs(offset.y) <= 2.0) return gap - 3.0;
        return horizontal <= 0.36 && Math.abs(offset.y) <= 1.25
                ? horizontal + offset.y * offset.y * 0.04
                : Double.POSITIVE_INFINITY;
    }
}
