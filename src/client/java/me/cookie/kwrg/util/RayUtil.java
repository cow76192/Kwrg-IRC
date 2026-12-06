package me.cookie.kwrg.util;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class RayUtil {
    private RayUtil() {}

    public static double blockDistance(Level level, Entity viewer, Vec3 start, Vec3 end, ClipContext.Block shape) {
        var hit = level.clip(new ClipContext(start, end, shape, ClipContext.Fluid.NONE, viewer));
        return hit.getType() == HitResult.Type.BLOCK ? start.distanceTo(hit.getLocation()) : Double.POSITIVE_INFINITY;
    }

    public static double boxDistance(AABB box, Vec3 start, Vec3 end) {
        if (box.contains(start)) return 0;
        return box.clip(start, end).map(start::distanceTo).orElse(Double.POSITIVE_INFINITY);
    }
}
