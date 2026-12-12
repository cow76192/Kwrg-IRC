package me.cookie.kwrg.irc.manager.slayer;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin;
import net.minecraft.world.phys.Vec3;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class SlayerBossTracker {
    private static final Pattern IMMUNE = Pattern.compile("\\b(?:IMMUNE|INVULNERABLE)\\b");
    private static final Pattern SHIELD = Pattern.compile("\\b(?:ASHEN|AURIC|CRYSTAL|SPIRIT)\\b");
    private static final Pattern BLAZE_TIER_ONE = Pattern.compile("\\bINFERNO DEMONLORD\\s+I\\b");
    private static final Pattern MINIBOSS_LABEL = Pattern.compile(
            "^(?:[^\\p{L}\\p{N}\\[]*\\[LV\\s*\\d+\\]\\s*)?[^\\p{L}\\p{N}]*"
                    + "(?:(?:RUNIC|CORRUPTED)\\s+[^\\p{L}\\p{N}]*)*(?<name>[A-Z ]+?)"
                    + "(?:\\s*[ᛤ✯]+)?(?:\\s+\\d.*)?$");
    private static final double SPLIT_RANGE_SQUARED = 12.0 * 12.0;
    private static final int PHASE_GRACE_TICKS = 20;

    enum Kind {
        REVENANT(Zombie.class, "REVENANT HORROR", "ATONED HORROR"),
        TARANTULA(Spider.class, "TARANTULA BROODFATHER"),
        CONJOINED(Spider.class, "CONJOINED BROOD"),
        VOIDGLOOM(Enderman.class, "VOIDGLOOM SERAPH"),
        INFERNO(Blaze.class, "INFERNO DEMONLORD"),
        QUAZII(WitherSkeleton.class, "QUAZII"),
        TYPHOEUS(ZombifiedPiglin.class, "TYPHOEUS"),
        ZOMBIE_MINIBOSS(Zombie.class, true, "REVENANT SYCOPHANT", "REVENANT CHAMPION", "DEFORMED REVENANT",
                "ATONED CHAMPION", "ATONED REVENANT"),
        SPIDER_MINIBOSS(Spider.class, true, "TARANTULA VERMIN", "TARANTULA BEAST", "MUTANT TARANTULA", "PRIMORDIAL VISCOUNT"),
        PRIMORDIAL_JOCKEY(Spider.class, true, "PRIMORDIAL JOCKEY"),
        WOLF_MINIBOSS(Wolf.class, true, "PACK ENFORCER", "SVEN FOLLOWER", "SVEN ALPHA", "FOLLOWER SOUL", "PRIMAL SOUL"),
        ENDERMAN_MINIBOSS(Enderman.class, true, "VOIDLING DEVOTEE", "VOIDLING RADICAL", "VOIDCRAZED MANIAC"),
        BLAZE_MINIBOSS(Blaze.class, true, "FLARE DEMON", "KINDLEHEART DEMON", "BURNINGSOUL DEMON");

        private final Class<? extends LivingEntity> type;
        private final boolean miniboss;
        private final List<String> names;

        Kind(Class<? extends LivingEntity> type, String... names) {
            this(type, false, names);
        }

        Kind(Class<? extends LivingEntity> type, boolean miniboss, String... names) {
            this.type = type;
            this.miniboss = miniboss;
            this.names = List.of(names);
        }

        boolean demon() { return this == QUAZII || this == TYPHOEUS; }

        boolean questBoss() { return !demon() && !miniboss; }

        boolean matchesBody(LivingEntity entity) {
            return type.isInstance(entity) || this == PRIMORDIAL_JOCKEY && entity instanceof AbstractSkeleton;
        }
    }

    private static final Kind[] KINDS = Kind.values();

    enum Signal { ABSENT, UNKNOWN, ATTACKABLE, IMMUNE }

    private record Label(Entity entity, String text, Kind kind, String owner, Signal signal) {}
    private record Mark(LivingEntity body, Label label) {
        Kind kind() { return label.kind(); }
    }
    private record Spawn(Kind kind, Vec3 origin, int tick) {
        boolean matches(Mark mob, int now) {
            int age = now - tick;
            return mob.kind() == kind && age >= 0 && age <= 160 && mob.body().tickCount <= age + 4
                    && mob.body().distanceToSqr(origin) <= SPLIT_RANGE_SQUARED;
        }
    }

    private final Map<Kind, Mark> demons = new EnumMap<>(Kind.class);
    private final Set<LivingEntity> retired = Collections.newSetFromMap(new IdentityHashMap<>());
    private Mark boss;
    private LivingEntity active;
    private List<LivingEntity> minibosses = List.of();
    private Spawn spawn;
    private Vec3 blazeAnchor;
    private int blazeSeenAt;
    private int tarantulaSeenAt;

    LivingEntity active() { return active; }

    List<LivingEntity> minibosses() { return minibosses; }

    boolean contains(Entity entity) {
        if (isBossEntity(entity)) return true;
        for (LivingEntity miniboss : minibosses) if (entity == miniboss) return true;
        return false;
    }

    private boolean isBossEntity(Entity entity) {
        if (entity == active || boss != null && entity == boss.body()) return true;
        for (Mark demon : demons.values()) if (entity == demon.body()) return true;
        return WolfSlayerManager.isEncounterWolf(entity);
    }

    void message(LocalPlayer player, String text) {
        if (text.startsWith("SLAYER BOSS!") && text.endsWith("spawned!")) {
            clear();
            Kind kind = kind(text);
            if (kind != null && kind.questBoss()) spawn = new Spawn(kind, player.position(), player.tickCount);
        } else if (text.equals("SLAYER QUEST COMPLETE!") || text.equals("SLAYER QUEST FAILED!")
                || text.equals("SLAYER QUEST CANCELLED!") || text.equals("YOU COCOONED YOUR SLAYER BOSS")) {
            if (boss != null) retired.add(boss.body());
            for (Mark demon : demons.values()) retired.add(demon.body());
            clear();
        }
    }

    private void clear() {
        boss = null;
        active = null;
        spawn = null;
        blazeAnchor = null;
        demons.clear();
    }

    void update(ClientLevel level, LocalPlayer player) {
        int tick = player.tickCount;
        var area = player.getBoundingBox().inflate(38.0);
        retired.removeIf(entity -> level.getEntity(entity.getId()) != entity);
        var living = level.getEntitiesOfClass(LivingEntity.class, area,
                entity -> entity.isAlive() && !entity.isDeadOrDying() && !retired.contains(entity) && supported(entity));
        var labels = new ArrayList<Label>();
        if (!living.isEmpty()) SlayerNames.forEachLabel(level, area, living, (entity, text) -> {
            Kind kind = kind(text);
            String owner = SlayerNames.owner(text);
            Signal signal = owner == null ? signal(text) : Signal.UNKNOWN;
            if (kind != null || owner != null || signal != Signal.UNKNOWN) {
                labels.add(new Label(entity, text, kind, owner, signal));
            }
        });

        List<Mark> matched = matchMobs(living, labels);
        minibosses = matched.stream().filter(mark -> mark.kind().miniboss).map(Mark::body).toList();
        List<Mark> marks = matched.stream().filter(mark -> !mark.kind().miniboss).toList();
        Map<LivingEntity, Boolean> owners = owners(marks, labels, player.getGameProfile().name());
        if (spawn != null && tick - spawn.tick() > 160) spawn = null;
        if (boss != null && (!alive(level, boss.body()) || !area.contains(boss.body().position()))
                && boss.kind() != Kind.INFERNO && boss.kind() != Kind.TARANTULA) boss = null;
        Mark nextBoss = chooseBoss(marks, owners, tick);
        if (nextBoss != null) {
            if (boss != null && boss.body() != nextBoss.body() && nextBoss.kind() != Kind.INFERNO) demons.clear();
            boss = nextBoss;
        }

        if (boss != null && boss.kind() == Kind.INFERNO && alive(level, boss.body())
                && !boss.body().isInvisible() && area.contains(boss.body().position())) {
            blazeAnchor = boss.body().position();
            blazeSeenAt = tick;
        }
        if (boss == null || boss.kind() == Kind.INFERNO) {
            active = blazeTarget(level, marks, labels, owners, tick);
        } else {
            blazeAnchor = null;
            demons.clear();
            active = alive(level, boss.body()) && area.contains(boss.body().position()) ? boss.body() : null;
        }
        if (boss != null && !alive(level, boss.body()) && blazeAnchor == null
                && (!spider(boss.kind()) || tick - tarantulaSeenAt > PHASE_GRACE_TICKS)) boss = null;
        if (boss != null && spider(boss.kind()) && active != null) tarantulaSeenAt = tick;
    }

    private Mark chooseBoss(List<Mark> marks, Map<LivingEntity, Boolean> owners, int tick) {
        Mark best = null;
        int rank = 0;
        boolean tied = false;
        for (Mark mark : marks) {
            if (mark.kind().demon() || Boolean.FALSE.equals(owners.get(mark.body()))) continue;
            boolean own = Boolean.TRUE.equals(owners.get(mark.body()));
            boolean spiderTransition = boss != null && spider(boss.kind()) && spider(mark.kind()) && boss.kind() != mark.kind()
                    && mark.body().getId() > boss.body().getId() && mark.body().distanceToSqr(boss.body()) <= SPLIT_RANGE_SQUARED;
            int score = own ? 6 : spiderTransition ? 4 : spawn != null && spawn.matches(mark, tick) ? 2 : 0;
            if (score == 0) continue;
            if (mark.kind() == Kind.CONJOINED) score += 2;
            if (spiderTransition && (boss.body().isInvisible() || !boss.body().isAlive())) score += 4;
            if (boss != null && mark.body() == boss.body()) score++;
            if (score > rank) {
                best = mark;
                rank = score;
                tied = false;
            } else if (score == rank && best.body() != mark.body()) {
                tied = true;
            }
        }
        return tied ? null : best;
    }

    private static boolean spider(Kind kind) {
        return kind == Kind.TARANTULA || kind == Kind.CONJOINED;
    }

    private LivingEntity blazeTarget(ClientLevel level, List<Mark> marks, List<Label> labels,
                                     Map<LivingEntity, Boolean> owners, int tick) {
        demons.values().removeIf(demon -> !alive(level, demon.body()) || Boolean.FALSE.equals(owners.get(demon.body())));
        for (Mark mark : marks) {
            if (!mark.kind().demon() || Boolean.FALSE.equals(owners.get(mark.body()))) continue;
            Mark previous = demons.get(mark.kind());
            if (previous != null && previous.body() == mark.body() || Boolean.TRUE.equals(owners.get(mark.body()))
                    || previous == null && matchesSplit(mark, marks, tick)) {
                demons.put(mark.kind(), mark);
            }
        }
        if (!demons.isEmpty()) {
            blazeSeenAt = tick;
            Mark quazii = demons.get(Kind.QUAZII);
            Mark typhoeus = demons.get(Kind.TYPHOEUS);
            Signal q = mobSignal(quazii, marks, labels);
            Signal t = mobSignal(typhoeus, marks, labels);
            boolean tierOne = boss != null && BLAZE_TIER_ONE.matcher(normalized(boss.label().text())).find();
            return switch (pickDemon(q, t, tierOne)) {
                case QUAZII -> quazii.body();
                case TYPHOEUS -> typhoeus.body();
                case null, default -> null;
            };
        }
        if (tick - blazeSeenAt > PHASE_GRACE_TICKS) blazeAnchor = null;
        return boss != null && blazeAnchor != null && alive(level, boss.body()) && !boss.body().isInvisible()
                && mobSignal(boss, marks, labels) != Signal.IMMUNE ? boss.body() : null;
    }

    private boolean matchesSplit(Mark demon, List<Mark> marks, int tick) {
        if (boss == null || boss.kind() != Kind.INFERNO || blazeAnchor == null || tick - blazeSeenAt > PHASE_GRACE_TICKS
                || demon.body().getId() <= boss.body().getId()) return false;
        double distance = demon.body().distanceToSqr(blazeAnchor);
        if (distance > SPLIT_RANGE_SQUARED) return false;
        for (Mark mark : marks) {
            if (mark.kind() == Kind.INFERNO && mark.body() != boss.body()
                    && demon.body().distanceToSqr(mark.body()) <= distance + 1.0) return false;
        }
        return true;
    }

    static Kind pickDemon(Signal quazii, Signal typhoeus, boolean tierOne) {
        if (quazii == Signal.ATTACKABLE && typhoeus != Signal.ATTACKABLE) return Kind.QUAZII;
        if (typhoeus == Signal.ATTACKABLE && quazii != Signal.ATTACKABLE) return Kind.TYPHOEUS;
        if (quazii == Signal.UNKNOWN && (typhoeus == Signal.ABSENT || typhoeus == Signal.IMMUNE || tierOne)) return Kind.QUAZII;
        if (typhoeus == Signal.UNKNOWN && (quazii == Signal.ABSENT || quazii == Signal.IMMUNE)) return Kind.TYPHOEUS;
        return null;
    }

    private static Signal mobSignal(Mark mob, List<Mark> marks, List<Label> labels) {
        if (mob == null) return Signal.ABSENT;
        if (mob.body().isInvulnerable()) return Signal.IMMUNE;
        Signal result = Signal.UNKNOWN;
        for (Label label : labels) {
            if (label.signal() == Signal.UNKNOWN || matchLabel(label, marks) != mob.body()) continue;
            if (label.signal() == Signal.IMMUNE) return Signal.IMMUNE;
            result = Signal.ATTACKABLE;
        }
        return result;
    }

    static Kind kind(String text) {
        String normalized = normalized(text);
        for (Kind kind : KINDS) {
            if (kind.miniboss) continue;
            for (String name : kind.names) if (normalized.contains(name)) return kind;
        }
        var display = MINIBOSS_LABEL.matcher(normalized.strip());
        if (!display.matches()) return null;
        String name = display.group("name");
        for (Kind kind : KINDS) {
            if (kind.miniboss && kind.names.contains(name)) return kind;
        }
        return null;
    }

    static Signal signal(String text) {
        String normalized = normalized(text);
        if (IMMUNE.matcher(normalized).find()) return Signal.IMMUNE;
        return SHIELD.matcher(normalized).find() ? Signal.ATTACKABLE : Signal.UNKNOWN;
    }

    private static String normalized(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT);
    }

    private static boolean supported(LivingEntity entity) {
        for (Kind kind : KINDS) if (kind.matchesBody(entity)) return true;
        return false;
    }

    private List<Mark> matchMobs(List<LivingEntity> mobs, List<Label> labels) {
        var found = new IdentityHashMap<LivingEntity, Mark>();
        var nameplates = new ArrayList<Label>();
        for (Label label : labels) {
            Kind kind = label.kind();
            if (kind == null) continue;
            if (label.entity() instanceof LivingEntity body && kind.matchesBody(body)) {
                if (!kind.miniboss || !isBossEntity(body)) found.putIfAbsent(body, new Mark(body, label));
            } else {
                nameplates.add(label);
            }
        }

        nameplates.removeIf(label -> {
            if (!(label.entity().getVehicle() instanceof LivingEntity body) || !label.kind().matchesBody(body)) return false;
            Mark existing = found.get(body);
            boolean miniboss = label.kind().miniboss;
            if (mobs.contains(body) && (existing == null || existing.kind().miniboss == miniboss)
                    && (!miniboss || !isBossEntity(body))) {
                found.put(body, new Mark(body, label));
            }
            return true;
        });

        // Nearby nameplates can point to the same body when a boss and miniboss overlap.
        matchNameplates(mobs, nameplates, found, false);
        matchNameplates(mobs, nameplates, found, true);
        return List.copyOf(found.values());
    }

    private void matchNameplates(List<LivingEntity> mobs, List<Label> nameplates, Map<LivingEntity, Mark> found,
                                 boolean miniboss) {
        for (Label label : nameplates) {
            Kind kind = label.kind();
            if (kind.miniboss != miniboss) continue;
            var candidates = mobs.stream().filter(kind::matchesBody).filter(body -> {
                Mark existing = found.get(body);
                return (existing == null || existing.kind().miniboss == miniboss) && (!miniboss || !isBossEntity(body));
            }).toList();
            LivingEntity body = SlayerNames.body(label.entity(), candidates, kind.miniboss);
            if (body != null) found.put(body, new Mark(body, label));
        }
    }

    private static Map<LivingEntity, Boolean> owners(List<Mark> marks, List<Label> labels, String playerName) {
        var owners = new IdentityHashMap<LivingEntity, Boolean>();
        for (Label label : labels) {
            if (label.owner() == null) continue;
            LivingEntity mob = matchLabel(label, marks);
            if (mob != null) owners.merge(mob, label.owner().equalsIgnoreCase(playerName), (a, b) -> a && b);
        }
        return owners;
    }

    private static LivingEntity matchLabel(Label label, List<Mark> marks) {
        LivingEntity best = null;
        double first = Double.POSITIVE_INFINITY;
        double second = Double.POSITIVE_INFINITY;
        for (Mark mark : marks) {
            double score = SlayerNames.ownerScore(label.entity(), mark.label().entity(), mark.body());
            if (score < first) {
                second = first;
                first = score;
                best = mark.body();
            } else {
                second = Math.min(second, score);
            }
        }
        return second - first >= 0.05 ? best : null;
    }

    static boolean alive(ClientLevel level, LivingEntity entity) {
        return !entity.isRemoved() && entity.isAlive() && !entity.isDeadOrDying() && level.getEntity(entity.getId()) == entity;
    }
}
