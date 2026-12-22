package me.cookie.kwrg.irc.manager.slayer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Finds the local player's T5 Wolf Slayer and tracks its visible form.
 */
final class WolfSlayerManager {
    private static final Pattern BOSS_NAME = Pattern.compile("\\b(?:Packmaster\\s+Soul|Sven\\s+Packmaster\\s+V)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPAWN_MESSAGE = Pattern.compile("SLAYER BOSS! The (?:\\S\\s*)?Packmaster Soul spawned!");
    private static final Pattern CHIEF_NAME = Pattern.compile("\\bAlpha\\s+Chief\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WOLF_NAME = Pattern.compile("\\bwolf\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PUP_NAME = Pattern.compile("\\bpups?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROLE_NAME = Pattern.compile("\\b(Warrior|Ranger|Howling|Explosive)\\b", Pattern.CASE_INSENSITIVE);
    private static final double SCAN_RANGE = 38.0;
    private static final double PACK_RANGE_SQUARED = 24.0 * 24.0;
    private static final double BOSS_MATCH_MARGIN = 0.05;
    private static final float FIRST_PHASE_HEALTH = 40_000_000.0f;

    private enum Role {WARRIOR, RANGER, HOWLING, EXPLOSIVE}

    private static final Role[] ROLES = Role.values();

    private record Tag(Entity entity, String text, String owner) {
    }

    private record NamedBoss(Wolf wolf, Entity nameplate) {
    }

    private record Chief(Wolf wolf, Role role) {
    }

    private record Spawn(int tick, boolean cocoon) {
        int opensAt() {
            return cocoon ? 100 : 0;
        }

        int expiresAt() {
            return cocoon ? 260 : 160;
        }
    }

    private static final Set<Wolf> observedBosses = new HashSet<>();
    private static final Set<Wolf> retiredBosses = new HashSet<>();
    private static final Set<Wolf> pendingBosses = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Set<Wolf> knownChiefs = Collections.newSetFromMap(new IdentityHashMap<>());
    private static Spawn spawn;
    private static int recentBossEndTick = -1;
    private static Wolf boss;
    private static Wolf host;
    private static List<Chief> pack = List.of();
    private static WolfSlayerTarget tracker = new WolfSlayerTarget();

    private WolfSlayerManager() {
    }

    static void reset() {
        clearEncounter();
        recentBossEndTick = -1;
        observedBosses.clear();
        retiredBosses.clear();
    }

    static void onGameMessage(Minecraft client, String text) {
        boolean spawned = SPAWN_MESSAGE.matcher(text).matches();
        if (!spawned && !text.startsWith("SLAYER QUEST ") && !text.equals("YOU COCOONED YOUR SLAYER BOSS")) return;

        int now = client.player.tickCount;
        if (spawned) {
            clearEncounter();
            recentBossEndTick = -1;
            spawn = new Spawn(now, false);
        } else if (text.equals("YOU COCOONED YOUR SLAYER BOSS")) {
            if (boss != null) retire(now, true);
            if (spawn == null && recentBossEndTick >= 0 && now - recentBossEndTick <= 40) {
                spawn = new Spawn(now, true);
            }
        } else if (text.equals("SLAYER QUEST COMPLETE!")) {
            if (boss != null || spawn == null || !spawn.cocoon()) retire(now, true);
        } else if (text.equals("SLAYER QUEST FAILED!") || text.equals("SLAYER QUEST CANCELLED!")) {
            retire(now, true);
            recentBossEndTick = -1;
        }
    }

    static void onTick(Minecraft client) {
        var level = client.level;
        var player = client.player;
        int now = player.tickCount;
        AABB area = player.getBoundingBox().inflate(SCAN_RANGE);
        if (boss != null) {
            boolean gone = !present(boss, level) || !alive(boss);
            if (gone || !area.contains(boss.position())) retire(now, gone);
        }

        if (spawn != null && now - spawn.tick() > spawn.expiresAt()) spawn = null;

        if (boss == null || pack.size() != ROLES.length || pack.stream().anyMatch(chief -> !present(chief.wolf(), level))) {
            observedBosses.removeIf(wolf -> !present(wolf, level));
            retiredBosses.removeIf(wolf -> !present(wolf, level));
            pendingBosses.removeIf(wolf -> !present(wolf, level) || !alive(wolf) || !area.contains(wolf.position()));

            var wolves = level.getEntitiesOfClass(Wolf.class, area, WolfSlayerManager::alive);
            if (wolves.isEmpty() && boss == null) return;

            var tags = tags(level, area, wolves);
            var namedBosses = namedBosses(wolves, tags);
            if (boss == null) {
                if (spawn != null && now - spawn.tick() < spawn.opensAt()) return;
                selectBoss(player, namedBosses, tags);
                if (boss == null) return;
            }

            var found = findPack(wolves, tags);
            knownChiefs.removeIf(wolf -> !present(wolf, level));
            for (Chief chief : found) knownChiefs.add(chief.wolf());
            if (found.size() == ROLES.length) {
                if (!pack.isEmpty()) tracker = new WolfSlayerTarget();
                pack = found;
            }
        }

        List<WolfSlayerTarget.Candidate> candidates = new ArrayList<>(ROLES.length);
        for (Chief chief : pack) {
            Wolf wolf = chief.wolf();
            if (present(wolf, level)) {
                candidates.add(new WolfSlayerTarget.Candidate(wolf.getId(), wolf.trackingPosition(), alive(wolf) && !wolf.isInvisible()));
            }
        }

        if (candidates.size() != ROLES.length) candidates.clear();

        Entity vehicle = boss.getVehicle();
        int id = tracker.update(candidates, boss.trackingPosition(), boss.isInvisible(),
                vehicle == null ? -1 : vehicle.getId(), boss.getHealth() > FIRST_PHASE_HEALTH);
        host = id >= 0 && level.getEntity(id) instanceof Wolf wolf ? wolf : null;
    }

    static Wolf target(Minecraft client) {
        if (boss == null || !present(boss, client.level) || !alive(boss)) return null;
        if (!boss.isInvisible()) return boss;
        return host != null && present(host, client.level) && alive(host) && !host.isInvisible() ? host : null;
    }

    static boolean isEncounterWolf(Entity entity) {
        return entity instanceof Wolf && (entity == boss || knownChiefs.contains(entity));
    }

    private static void clearEncounter() {
        boss = host = null;
        spawn = null;
        pendingBosses.clear();
        pack = List.of();
        knownChiefs.clear();
        tracker = new WolfSlayerTarget();
    }

    private static void retire(int now, boolean finished) {
        if (boss != null) {
            recentBossEndTick = now;
            if (finished) retiredBosses.add(boss);
        }
        clearEncounter();
    }

    private static boolean present(Wolf wolf, ClientLevel level) {
        return level.getEntity(wolf.getId()) == wolf && !wolf.isRemoved();
    }

    private static boolean alive(Wolf wolf) {
        return wolf.isAlive() && !wolf.isDeadOrDying() && wolf.getPose() != Pose.DYING;
    }

    private static List<Tag> tags(ClientLevel level, AABB area, List<Wolf> wolves) {
        List<Tag> tags = new ArrayList<>();
        SlayerNames.forEachLabel(level, area, wolves, (entity, label) -> {
            String player = SlayerNames.owner(label);
            if (player != null || BOSS_NAME.matcher(label).find() || isChiefName(label)) {
                tags.add(new Tag(entity, label, player));
            }
        });
        return tags;
    }

    private static List<NamedBoss> namedBosses(List<Wolf> wolves, List<Tag> tags) {
        var nameplates = new IdentityHashMap<Entity, List<Wolf>>();
        for (Tag tag : tags) {
            if (!BOSS_NAME.matcher(tag.text()).find()) continue;
            var nearby = closestBossBodies(tag.entity(), wolves);
            if (nearby.size() > 1) pendingBosses.addAll(nearby);
            nameplates.put(tag.entity(), nearby);
        }

        List<NamedBoss> result = new ArrayList<>();
        for (var entry : nameplates.entrySet()) {
            Entity nameplate = entry.getKey();
            var nearby = entry.getValue();
            if (nearby.stream().anyMatch(pendingBosses::contains)) {
                for (Wolf wolf : nearby) {
                    if (!retiredBosses.contains(wolf)) result.add(new NamedBoss(wolf, nameplate));
                }
                if (nearby.size() == 1) observedBosses.add(nearby.getFirst());
                continue;
            }
            Wolf wolf = SlayerNames.body(nameplate, wolves);
            if (wolf != null && !pendingBosses.contains(wolf)) {
                observedBosses.add(wolf);
                if (!retiredBosses.contains(wolf)) result.add(new NamedBoss(wolf, nameplate));
            }
        }
        return result;
    }

    private static List<Wolf> closestBossBodies(Entity nameplate, List<Wolf> wolves) {
        Entity linked = nameplate instanceof Wolf ? nameplate : nameplate.getVehicle();
        if (linked instanceof Wolf wolf && wolves.contains(wolf)) {
            return wolves.stream().filter(candidate -> stillOverlaps(wolf, candidate)).toList();
        }

        var scores = new IdentityHashMap<Wolf, Double>();
        double best = Double.POSITIVE_INFINITY;
        for (Wolf wolf : wolves) {
            double score = SlayerNames.bodyScore(nameplate, wolf);
            if (!Double.isFinite(score)) continue;
            scores.put(wolf, score);
            best = Math.min(best, score);
        }
        double limit = best + BOSS_MATCH_MARGIN;
        return scores.entrySet().stream()
                .filter(entry -> entry.getValue() <= limit)
                .map(Map.Entry::getKey)
                .toList();
    }

    private static boolean stillOverlaps(Wolf first, Wolf second) {
        return first.position().distanceToSqr(second.position()) < BOSS_MATCH_MARGIN;
    }

    private static void selectBoss(LocalPlayer player, List<NamedBoss> named, List<Tag> tags) {
        var ownership = new IdentityHashMap<Wolf, Boolean>();
        String localName = player.getGameProfile().name();
        for (Tag tag : tags) {
            if (tag.owner() == null) continue;
            Wolf wolf = ownerBody(tag.entity(), named);
            if (wolf != null) ownership.merge(wolf, tag.owner().equalsIgnoreCase(localName), (a, b) -> a && b);
        }

        Wolf selected = null;
        for (var entry : ownership.entrySet()) {
            if (!entry.getValue()) continue;
            if (selected != null) return;
            selected = entry.getKey();
        }
        if (selected == null || unresolvedOverlap(selected, named)) return;
        boss = selected;
        pendingBosses.clear();
    }

    private static boolean unresolvedOverlap(Wolf selected, List<NamedBoss> named) {
        if (!pendingBosses.contains(selected) || pendingBosses.size() < 2) return false;
        for (Wolf pending : pendingBosses) {
            if (pending != selected && stillOverlaps(selected, pending)) return true;
        }

        int selectedNameplates = 0;
        for (NamedBoss candidate : named) {
            if (candidate.wolf() == selected) selectedNameplates++;
            else if (pendingBosses.contains(candidate.wolf())) return false;
        }
        // Detached nameplates can briefly remain together after the wolves move apart.
        return selectedNameplates > 1;
    }

    private static Wolf ownerBody(Entity owner, List<NamedBoss> named) {
        var scores = new IdentityHashMap<Wolf, Double>();
        for (NamedBoss candidate : named) {
            Wolf wolf = candidate.wolf();
            boolean useEntityOrder = !pendingBosses.contains(wolf);
            double score = SlayerNames.ownerScore(owner, candidate.nameplate(), wolf, useEntityOrder);
            if (score < Double.POSITIVE_INFINITY) scores.merge(wolf, score, Math::min);
        }

        Wolf best = null;

        double first = Double.POSITIVE_INFINITY;
        double second = Double.POSITIVE_INFINITY;
        for (var entry : scores.entrySet()) {
            double score = entry.getValue();
            if (score < first) {
                second = first;
                first = score;
                best = entry.getKey();
            } else {
                second = Math.min(second, score);
            }
        }
        return second - first >= BOSS_MATCH_MARGIN ? best : null;
    }

    private static List<Chief> findPack(List<Wolf> wolves, List<Tag> tags) {
        // Stop at the next Packmaster's entity ID to keep nearby fights separate.
        long nextBossId = Long.MAX_VALUE;
        for (Wolf other : observedBosses) {
            if (other.getId() > boss.getId()) nextBossId = Math.min(nextBossId, other.getId());
        }

        var candidates = chiefCandidates(wolves, tags, Math.min(nextBossId, (long) boss.getId() + 19));
        var regular = regularPack(candidates);
        if (regular.size() == ROLES.length) return regular;

        var extended = contiguousPack(chiefCandidates(wolves, tags, Math.min(nextBossId, (long) boss.getId() + 23)), 16);
        return extended.isEmpty() ? regular : extended;
    }

    private static TreeMap<Integer, Chief> chiefCandidates(List<Wolf> wolves, List<Tag> tags, long endId) {
        var result = new TreeMap<Integer, Chief>();
        Vec3 center = boss.trackingPosition();
        for (Tag tag : tags) {
            if (!isChiefName(tag.text()) || tag.entity().distanceToSqr(center) > PACK_RANGE_SQUARED) continue;

            Wolf wolf = SlayerNames.body(tag.entity(), wolves);
            if (wolf == null || wolf.getId() <= boss.getId() || wolf.getId() >= endId) continue;

            if (!wolf.isCurrentlyGlowing() && wolf.tickCount > boss.tickCount + 12) continue;

            var roleName = ROLE_NAME.matcher(tag.text());
            Role role = roleName.find() ? Role.valueOf(roleName.group(1).toUpperCase(Locale.ROOT)) : null;
            Chief previous = result.get(wolf.getId());
            if (previous != null && previous.role() != null) {
                if (role != null && role != previous.role()) return new TreeMap<>();
                continue;
            }
            result.put(wolf.getId(), new Chief(wolf, role));
        }
        return result;
    }

    private static List<Chief> regularPack(TreeMap<Integer, Chief> chiefs) {
        if (chiefs.isEmpty() || (long) chiefs.firstKey() - boss.getId() > 12) return List.of();

        if (chiefs.size() > ROLES.length) return contiguousPack(chiefs, 12);

        var roles = EnumSet.noneOf(Role.class);
        for (Chief chief : chiefs.values()) {
            if (chief.role() != null && !roles.add(chief.role())) return List.of();
        }
        return List.copyOf(chiefs.values());
    }

    private static List<Chief> contiguousPack(TreeMap<Integer, Chief> chiefs, int firstIdGap) {
        List<Chief> match = List.of();
        for (int start : chiefs.keySet()) {
            if ((long) start - boss.getId() > firstIdGap) break;
            List<Chief> sequence = new ArrayList<>(ROLES.length);
            for (Role role : ROLES) {
                Chief chief = chiefs.get(start + role.ordinal() * 2);
                if (chief == null || chief.role() != role) break;
                sequence.add(chief);
            }
            if (sequence.size() == ROLES.length) {
                if (!match.isEmpty()) return List.of();
                match = sequence;
            }
        }
        return match;
    }

    private static boolean isChiefName(String text) {
        return !PUP_NAME.matcher(text).find()
                && (CHIEF_NAME.matcher(text).find() || WOLF_NAME.matcher(text).find() && ROLE_NAME.matcher(text).find());
    }
}
