package me.cookie.kwrg.irc.manager.slayer;

import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Tracks which Alpha Chief is carrying the invisible Packmaster. */
final class WolfSlayerTarget {
    private static final double CONTACT_HEIGHT = 0.65;

    record Candidate(int id, Vec3 position, boolean visible) {}

    private int host = -1;
    private int pendingHost = -1;
    private int driftTicks;

    private boolean flightArmed;
    private boolean flightFinished;
    private Vec3 lastFlightPosition;
    private int landing = -1;
    private int pendingLanding = -1;
    private int uncertainTicks;
    private int concealedTicks;

    int update(List<Candidate> pack, Vec3 bossPosition, boolean invisible, int vehicle, boolean firstPhase) {
        if (!invisible) {
            if (concealedTicks != 0) flightFinished = true;
            selectHost(-1);
            pendingHost = -1;
            if (!flightFinished) observeFlight(pack, bossPosition, firstPhase);
            return -1;
        }

        concealedTicks++;
        updateHost(pack, bossPosition, vehicle);
        if (host >= 0) {
            flightFinished = true;
            return host;
        }
        if (!flightFinished && concealedTicks <= 5 && landing >= 0 && contact(pack, bossPosition, 1.0) == landing) {
            return landing;
        }
        flightFinished = true;
        return -1;
    }

    private void updateHost(List<Candidate> pack, Vec3 bossPosition, int vehicle) {
        Candidate current = null;
        for (var candidate : pack) {
            if (!candidate.visible()) continue;
            if (candidate.id() == vehicle) {
                selectHost(vehicle);
                return;
            }
            if (candidate.id() == host) current = candidate;
        }

        int nearby = contact(pack, bossPosition, 0.55);
        if (current != null && (nearby < 0 || nearby == host)) {
            Vec3 delta = bossPosition.subtract(current.position());
            if (within(delta, 1.25, CONTACT_HEIGHT)) {
                driftTicks = 0;
                return;
            }
            if (within(delta, 2.0, 1.0) && ++driftTicks <= 2) return;
        }

        if (host >= 0) pendingHost = -1;
        selectHost(nearby == pendingHost ? nearby : -1);
        pendingHost = nearby;
    }

    private void selectHost(int id) {
        host = id;
        driftTicks = 0;
    }

    private static int contact(List<Candidate> pack, Vec3 bossPosition, double range) {
        double closest = Double.POSITIVE_INFINITY;
        double second = Double.POSITIVE_INFINITY;
        int id = -1;
        for (var candidate : pack) {
            if (!candidate.visible()) continue;
            Vec3 delta = bossPosition.subtract(candidate.position());
            if (Math.abs(delta.y) > CONTACT_HEIGHT) continue;
            double distance = delta.horizontalDistanceSqr();
            if (distance < closest) {
                second = closest;
                closest = distance;
                id = candidate.id();
            } else {
                second = Math.min(second, distance);
            }
        }
        return closest <= range * range && second - closest >= 0.5 ? id : -1;
    }

    private void observeFlight(List<Candidate> pack, Vec3 bossPosition, boolean firstPhase) {
        if (!firstPhase) {
            flightFinished = flightArmed;
            return;
        }
        if (!flightArmed) {
            if (pack.isEmpty() || pack.stream().anyMatch(candidate -> !candidate.visible())) return;
            double highest = pack.stream().mapToDouble(candidate -> candidate.position().y).max().orElseThrow();
            if (bossPosition.y - highest >= 1.25) {
                flightArmed = true;
                lastFlightPosition = bossPosition;
            }
            return;
        }
        if (pack.isEmpty() || pack.stream().noneMatch(Candidate::visible)) {
            landing = pendingLanding = -1;
            uncertainTicks = 0;
            lastFlightPosition = bossPosition;
            return;
        }

        Vec3 movement = bossPosition.subtract(lastFlightPosition);
        lastFlightPosition = bossPosition;
        int predicted = landingPoint(pack, bossPosition, movement);
        if (predicted >= 0 && (predicted == pendingLanding || predicted == landing)) {
            landing = predicted;
            uncertainTicks = 0;
        } else if (landing >= 0 && ++uncertainTicks > 3) {
            landing = -1;
        }
        pendingLanding = predicted;
    }

    private static int landingPoint(List<Candidate> pack, Vec3 position, Vec3 movement) {
        if (movement.y > -0.025) return -1;
        double speed = Math.sqrt(movement.horizontalDistanceSqr());
        boolean steep = speed <= -movement.y * 0.35;
        if (!steep && speed < 0.10) return -1;

        int id = -1;
        for (var candidate : pack) {
            Vec3 offset = candidate.position().subtract(position);
            if (steep) {
                if (offset.y > 0.0 || offset.y < -5.0) continue;
                Vec3 projected = movement.scale(offset.y / movement.y);
                if (offset.subtract(projected).horizontalDistanceSqr() > CONTACT_HEIGHT * CONTACT_HEIGHT) continue;
            } else {
                double along = (offset.x * movement.x + offset.z * movement.z) / speed;
                if (along < 0.0 || along > 16.0) continue;
                if (!within(offset.subtract(movement.scale(along / speed)), CONTACT_HEIGHT, CONTACT_HEIGHT)) continue;
            }
            if (id >= 0) return -1;
            id = candidate.id();
        }
        return id;
    }

    private static boolean within(Vec3 delta, double radius, double height) {
        return Math.abs(delta.y) <= height && delta.horizontalDistanceSqr() <= radius * radius;
    }
}
