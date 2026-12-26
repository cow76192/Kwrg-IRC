package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.mixin.accessor.FishingHookAccessor;
import me.cookie.kwrg.module.modules.cheat.AutoFishModule;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.MovementUtil;
import me.cookie.kwrg.util.skyblock.SkyblockItemHelper;
import me.cookie.kwrg.util.skyblock.SkyblockLocation;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.scores.DisplaySlot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * 自动钓鱼管理器。
 * 咬钩检测参考 SkyHanni (FishingApi / FishingHookDisplay)：
 * 1. 验证手持有效钓竿并排除非钓鱼类 FISHING_ROD 物品；
 * 2. 跟踪玩家自身浮漂及水/岩浆入液状态；
 * 3. 绑定浮漂附近且非他人浮漂归属的倒计时 / "!!!" 盔甲架并检测咬钩；
 * 4. 在非 SkyBlock 环境下回退至原版 FishingHook 咬钩同步标志；
 * 5. 所有抛竿与收杆操作均通过 MovementUtil 模拟按键输入，不构造或发送 useItem 数据包。
 */
public final class AutoFishManager {

    private static final Minecraft MC = Minecraft.getInstance();

    private static final Set<String> EXCLUDED_ROD_IDS = Set.of(
            "GRAPPLING_HOOK",
            "SOUL_WHIP",
            "FLAMING_FLAY"
    );

    private static final Pattern COUNTDOWN_PATTERN = Pattern.compile("^\\d+\\.\\d$");
    private static final String BITE_ALERT_TEXT = "!!!";

    private static final double MAX_ATTACH_HORIZ_DIST_SQ = 1.75 * 1.75;
    private static final double MAX_LOCKED_HORIZ_DIST_SQ = 2.25 * 2.25;
    private static final double MAX_ATTACH_VERT_DIST = 3.0;
    private static final double MAX_LOCKED_VERT_DIST = 3.5;
    private static final double OTHER_BOBBER_MARGIN_SQ = 0.05;

    private static final long MIN_BOBBER_AGE_WITHOUT_LIQUID_MS = 300L;
    private static final long VANILLA_MIN_BOBBER_AGE_MS = 500L;
    private static final long REEL_SCREEN_WAIT_TIMEOUT_MS = 1500L;
    private static final long RECAST_SCREEN_WAIT_TIMEOUT_MS = 3000L;
    private static final long CAST_CONFIRM_TIMEOUT_MS = 1200L;
    private static final int MAX_CAST_RETRIES = 1;

    private enum State {
        IDLE,
        FISHING,
        WAITING_REEL,
        WAITING_RECAST,
        CONFIRMING_CAST
    }

    private static boolean enabled = false;
    private static State state = State.IDLE;
    private static ClientLevel lastLevel = null;

    private static int trackedBobberId = -1;
    private static int lastReeledBobberId = -1;
    private static int trackedArmorStandId = -1;
    private static boolean bobberTouchedLiquid = false;
    private static long bobberSeenAtMs = 0L;
    private static long scheduledActionAtMs = 0L;
    private static long actionSentAtMs = 0L;
    private static int recastRetryCount = 0;

    private static final Set<Integer> IGNORED_ARMOR_STAND_IDS = new HashSet<>();

    private AutoFishManager() {
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void toggle() {
        setEnabled(!enabled);
    }

    public static void setEnabled(boolean nextState) {
        enabled = nextState;
        resetState();
        if (enabled) {
            ChatNotifier.send("§a[AutoFish] 自动钓鱼已开启 | 手持鱼竿抛竿后将自动收杆与重抛", NotificationType.SUCCESS);
        } else {
            ChatNotifier.send("§e[AutoFish] 自动钓鱼已关闭", NotificationType.INFO);
        }
    }

    public static int getMinCastDelayMs() {
        return AutoFishModule.CONFIG.get().autoFishMinCastDelay;
    }

    public static int getMaxCastDelayMs() {
        return AutoFishModule.CONFIG.get().autoFishMaxCastDelay;
    }

    public static int getMinReelDelayMs() {
        return AutoFishModule.CONFIG.get().autoFishMinReelDelay;
    }

    public static int getMaxReelDelayMs() {
        return AutoFishModule.CONFIG.get().autoFishMaxReelDelay;
    }

    public static void saveCastDelayRange(int minMs, int maxMs) {
        int clampedMin = Math.clamp(Math.min(minMs, maxMs),
                AutoFishModule.MIN_CAST_DELAY_BOUND, AutoFishModule.MAX_CAST_DELAY_BOUND);
        int clampedMax = Math.clamp(Math.max(minMs, maxMs),
                AutoFishModule.MIN_CAST_DELAY_BOUND, AutoFishModule.MAX_CAST_DELAY_BOUND);
        AutoFishModule.CONFIG.update(settings -> {
            settings.autoFishMinCastDelay = clampedMin;
            settings.autoFishMaxCastDelay = clampedMax;
        });
    }

    public static void saveCastDelayRangeDelayed(int minMs, int maxMs) {
        int clampedMin = Math.clamp(Math.min(minMs, maxMs),
                AutoFishModule.MIN_CAST_DELAY_BOUND, AutoFishModule.MAX_CAST_DELAY_BOUND);
        int clampedMax = Math.clamp(Math.max(minMs, maxMs),
                AutoFishModule.MIN_CAST_DELAY_BOUND, AutoFishModule.MAX_CAST_DELAY_BOUND);
        AutoFishModule.CONFIG.updateDelayed(400L, settings -> {
            settings.autoFishMinCastDelay = clampedMin;
            settings.autoFishMaxCastDelay = clampedMax;
        });
    }

    public static void saveReelDelayRange(int minMs, int maxMs) {
        int clampedMin = Math.clamp(Math.min(minMs, maxMs),
                AutoFishModule.MIN_REEL_DELAY_BOUND, AutoFishModule.MAX_REEL_DELAY_BOUND);
        int clampedMax = Math.clamp(Math.max(minMs, maxMs),
                AutoFishModule.MIN_REEL_DELAY_BOUND, AutoFishModule.MAX_REEL_DELAY_BOUND);
        AutoFishModule.CONFIG.update(settings -> {
            settings.autoFishMinReelDelay = clampedMin;
            settings.autoFishMaxReelDelay = clampedMax;
        });
    }

    public static void saveReelDelayRangeDelayed(int minMs, int maxMs) {
        int clampedMin = Math.clamp(Math.min(minMs, maxMs),
                AutoFishModule.MIN_REEL_DELAY_BOUND, AutoFishModule.MAX_REEL_DELAY_BOUND);
        int clampedMax = Math.clamp(Math.max(minMs, maxMs),
                AutoFishModule.MIN_REEL_DELAY_BOUND, AutoFishModule.MAX_REEL_DELAY_BOUND);
        AutoFishModule.CONFIG.updateDelayed(400L, settings -> {
            settings.autoFishMinReelDelay = clampedMin;
            settings.autoFishMaxReelDelay = clampedMax;
        });
    }

    public static void resetState() {
        state = State.IDLE;
        lastLevel = null;
        trackedBobberId = -1;
        lastReeledBobberId = -1;
        trackedArmorStandId = -1;
        bobberTouchedLiquid = false;
        bobberSeenAtMs = 0L;
        scheduledActionAtMs = 0L;
        actionSentAtMs = 0L;
        recastRetryCount = 0;
        IGNORED_ARMOR_STAND_IDS.clear();
    }

    public static void onClientTick() {
        if (!enabled || MC.player == null || MC.level == null) {
            if (state != State.IDLE || lastLevel != null || trackedBobberId != -1 || !IGNORED_ARMOR_STAND_IDS.isEmpty()) {
                resetState();
            }
            return;
        }

        if (MC.isPaused()) {
            return;
        }

        LocalPlayer player = MC.player;
        ClientLevel level = MC.level;

        if (lastLevel != level) {
            resetState();
            lastLevel = level;
        }

        if (!isHoldingFishingRod(player)) {
            if (state != State.IDLE || trackedBobberId != -1 || !IGNORED_ARMOR_STAND_IDS.isEmpty()) {
                resetState();
            }
            return;
        }

        long now = System.currentTimeMillis();
        FishingHook bobber = getActiveBobber(player);

        switch (state) {
            case IDLE -> handleIdle(level, bobber, now);
            case FISHING -> handleFishing(level, player, bobber, now);
            case WAITING_REEL -> handleWaitingReel(player, bobber, now);
            case WAITING_RECAST -> handleWaitingRecast(level, player, bobber, now);
            case CONFIRMING_CAST -> handleConfirmingCast(level, bobber, now);
        }
    }

    private static void handleIdle(ClientLevel level, FishingHook bobber, long now) {
        if (bobber == null) {
            lastReeledBobberId = -1;
            return;
        }
        if (bobber.getId() == lastReeledBobberId) {
            return;
        }
        startTrackingBobber(level, bobber, now);
        state = State.FISHING;
    }

    private static void handleFishing(ClientLevel level, LocalPlayer player, FishingHook bobber, long now) {
        if (bobber == null) {
            resetToIdle();
            return;
        }
        if (bobber.getId() != trackedBobberId) {
            startTrackingBobber(level, bobber, now);
        }

        if (!bobberTouchedLiquid && isBobberInLiquid(level, bobber)) {
            bobberTouchedLiquid = true;
        }

        if (bobber.getHookedIn() != null) {
            return;
        }

        if (!bobberTouchedLiquid && now - bobberSeenAtMs < MIN_BOBBER_AGE_WITHOUT_LIQUID_MS) {
            return;
        }

        if (detectBite(level, bobber, now)) {
            long reelDelay = rollReelDelayMs();
            scheduledActionAtMs = now + reelDelay;
            state = State.WAITING_REEL;
            if (reelDelay == 0L) {
                handleWaitingReel(player, bobber, now);
            }
        }
    }

    private static void handleWaitingReel(LocalPlayer player, FishingHook bobber, long now) {
        if (bobber == null || bobber.getId() != trackedBobberId) {
            resetToIdle();
            return;
        }
        if (now < scheduledActionAtMs) {
            return;
        }

        if (!canTriggerUseClick(player)) {
            if (now - scheduledActionAtMs > REEL_SCREEN_WAIT_TIMEOUT_MS) {
                trackedArmorStandId = -1;
                state = State.FISHING;
            }
            return;
        }

        if (MovementUtil.clickUse()) {
            lastReeledBobberId = trackedBobberId;
            if (trackedArmorStandId != -1) {
                IGNORED_ARMOR_STAND_IDS.add(trackedArmorStandId);
            }
            trackedArmorStandId = -1;
            actionSentAtMs = now;
            scheduledActionAtMs = now + rollCastDelayMs();
            recastRetryCount = 0;
            state = State.WAITING_RECAST;
        }
    }

    private static void handleWaitingRecast(ClientLevel level, LocalPlayer player, FishingHook bobber, long now) {
        if (bobber != null) {
            if (bobber.getId() != lastReeledBobberId) {
                // 玩家在等待期间手动重新抛竿
                startTrackingBobber(level, bobber, now);
                state = State.FISHING;
                return;
            }
            // 等待服务端确认旧浮漂已收回
            long reelConfirmBudget = Math.max(1200L, (scheduledActionAtMs - actionSentAtMs) + 600L);
            if (now - actionSentAtMs > reelConfirmBudget) {
                state = State.FISHING;
            }
            return;
        }

        if (now < scheduledActionAtMs) {
            return;
        }

        if (!canTriggerUseClick(player)) {
            if (now - scheduledActionAtMs > RECAST_SCREEN_WAIT_TIMEOUT_MS) {
                resetToIdle();
            }
            return;
        }

        if (MovementUtil.clickUse()) {
            actionSentAtMs = now;
            state = State.CONFIRMING_CAST;
        }
    }

    private static void handleConfirmingCast(ClientLevel level, FishingHook bobber, long now) {
        if (bobber != null && bobber.getId() != lastReeledBobberId) {
            startTrackingBobber(level, bobber, now);
            state = State.FISHING;
            return;
        }

        if (now - actionSentAtMs >= CAST_CONFIRM_TIMEOUT_MS) {
            if (recastRetryCount < MAX_CAST_RETRIES && canTriggerUseClick(MC.player)) {
                recastRetryCount++;
                scheduledActionAtMs = now + rollCastDelayMs();
                state = State.WAITING_RECAST;
            } else {
                resetToIdle();
            }
        }
    }

    private static void resetToIdle() {
        state = State.IDLE;
        trackedBobberId = -1;
        trackedArmorStandId = -1;
        bobberTouchedLiquid = false;
        bobberSeenAtMs = 0L;
        scheduledActionAtMs = 0L;
        actionSentAtMs = 0L;
        recastRetryCount = 0;
        IGNORED_ARMOR_STAND_IDS.clear();
    }

    private static void startTrackingBobber(ClientLevel level, FishingHook bobber, long now) {
        trackedBobberId = bobber.getId();
        trackedArmorStandId = -1;
        bobberSeenAtMs = now;
        bobberTouchedLiquid = isBobberInLiquid(level, bobber);
        recastRetryCount = 0;

        // 新抛出的浮漂在最初几 tick 内不可能已有自己的倒计时或 "!!!" 盔甲架，
        // 预先忽略场上已存在的提示盔甲架可避免上一杆残留或邻近玩家收杆后的残留误触发。
        boolean freshBobber = bobber.tickCount <= 5;
        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof ArmorStand stand) || stand.isRemoved() || !stand.hasCustomName()) continue;
            String cleanName = cleanStandName(stand.getCustomName());
            if (isBiteAlertName(cleanName) || (freshBobber && isCountdownName(cleanName))) {
                IGNORED_ARMOR_STAND_IDS.add(stand.getId());
            }
        }
    }

    private static boolean detectBite(ClientLevel level, FishingHook bobber, long now) {
        List<FishingHook> otherBobbers = new ArrayList<>();
        List<ArmorStand> timerStands = new ArrayList<>();
        Set<Integer> liveStandIds = new HashSet<>();

        for (Entity entity : level.entitiesForRendering()) {
            if (entity.isRemoved()) continue;
            if (entity instanceof FishingHook hook) {
                if (hook != bobber && hook.isAlive()) {
                    otherBobbers.add(hook);
                }
            } else if (entity instanceof ArmorStand stand) {
                if (!stand.hasCustomName() || stand.getCustomName() == null) continue;
                String cleanName = cleanStandName(stand.getCustomName());
                if (isFishingTimerName(cleanName)) {
                    timerStands.add(stand);
                    liveStandIds.add(stand.getId());
                }
            }
        }

        IGNORED_ARMOR_STAND_IDS.retainAll(liveStandIds);

        ArmorStand lockedStand = null;
        ArmorStand bestCountdown = null;
        double bestCountdownDistSq = Double.MAX_VALUE;
        ArmorStand bestBite = null;
        double bestBiteDistSq = Double.MAX_VALUE;

        for (ArmorStand stand : timerStands) {
            int standId = stand.getId();
            double myHorizSq = horizontalDistSq(stand, bobber);
            double myVertDist = Math.abs(stand.getY() - bobber.getY());

            if (isCloserToOtherBobber(stand, myHorizSq, otherBobbers)) {
                IGNORED_ARMOR_STAND_IDS.add(standId);
                if (standId == trackedArmorStandId) {
                    trackedArmorStandId = -1;
                }
                continue;
            }

            if (IGNORED_ARMOR_STAND_IDS.contains(standId)) {
                continue;
            }

            if (standId == trackedArmorStandId) {
                if (myHorizSq <= MAX_LOCKED_HORIZ_DIST_SQ && myVertDist <= MAX_LOCKED_VERT_DIST) {
                    lockedStand = stand;
                } else {
                    trackedArmorStandId = -1;
                }
            }

            if (myHorizSq > MAX_ATTACH_HORIZ_DIST_SQ || myVertDist > MAX_ATTACH_VERT_DIST) {
                continue;
            }

            String cleanName = cleanStandName(stand.getCustomName());
            if (isBiteAlertName(cleanName)) {
                if (myHorizSq < bestBiteDistSq) {
                    bestBiteDistSq = myHorizSq;
                    bestBite = stand;
                }
            } else if (isCountdownName(cleanName)) {
                if (myHorizSq < bestCountdownDistSq) {
                    bestCountdownDistSq = myHorizSq;
                    bestCountdown = stand;
                }
            }
        }

        // 1. 优先检查已锁定的倒计时盔甲架是否切换为 "!!!"
        if (lockedStand != null) {
            String lockedName = cleanStandName(lockedStand.getCustomName());
            if (isBiteAlertName(lockedName)) {
                return true;
            }
        } else {
            trackedArmorStandId = -1;
        }

        // 2. 兼容倒计时关闭、延迟跳帧或独立生成 "!!!" 盔甲架的场景
        if (bestBite != null) {
            trackedArmorStandId = bestBite.getId();
            return true;
        }

        // 3. 尚未锁定时绑定最接近我方浮漂的倒计时盔甲架
        if (trackedArmorStandId == -1 && bestCountdown != null) {
            trackedArmorStandId = bestCountdown.getId();
        }

        // 4. 非 SkyBlock 环境下回退至原版 FishingHook 咬钩状态同步
        if (!isOnSkyblock(MC) && bobberTouchedLiquid && now - bobberSeenAtMs >= VANILLA_MIN_BOBBER_AGE_MS) {
            return ((FishingHookAccessor) bobber).kwrg$isBiting();
        }

        return false;
    }

    private static boolean isCloserToOtherBobber(ArmorStand stand, double myHorizSq, List<FishingHook> otherBobbers) {
        for (FishingHook other : otherBobbers) {
            if (Math.abs(stand.getY() - other.getY()) > MAX_LOCKED_VERT_DIST) continue;
            double otherHorizSq = horizontalDistSq(stand, other);
            if (otherHorizSq + OTHER_BOBBER_MARGIN_SQ < myHorizSq) {
                return true;
            }
        }
        return false;
    }

    private static double horizontalDistSq(Entity a, Entity b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    private static boolean canTriggerUseClick(LocalPlayer player) {
        return player != null
                && !MC.isPaused()
                && !FreecamManager.isActive()
                && !player.isUsingItem()
                && MovementUtil.canSimulateInput();
    }

    private static FishingHook getActiveBobber(LocalPlayer player) {
        FishingHook bobber = player.fishing;
        if (bobber == null || bobber.isRemoved() || !bobber.isAlive()) {
            return null;
        }
        return bobber;
    }

    private static boolean isHoldingFishingRod(LocalPlayer player) {
        return isFishingRod(player.getMainHandItem());
    }

    public static boolean isFishingRod(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.is(Items.FISHING_ROD)) {
            return false;
        }
        String sbId = SkyblockItemHelper.skyblockId(stack);
        return sbId.isEmpty() || !EXCLUDED_ROD_IDS.contains(sbId);
    }

    private static boolean isBobberInLiquid(ClientLevel level, FishingHook bobber) {
        if (bobber.isInWater() || bobber.isInLava()) {
            return true;
        }
        if (!level.getFluidState(bobber.blockPosition()).isEmpty()) {
            return true;
        }
        BlockPos belowSurface = BlockPos.containing(bobber.getX(), bobber.getY() - 0.5, bobber.getZ());
        if (!level.getFluidState(belowSurface).isEmpty()) {
            return true;
        }
        BlockPos aboveSurface = BlockPos.containing(bobber.getX(), bobber.getY() + 0.25, bobber.getZ());
        return !level.getFluidState(aboveSurface).isEmpty();
    }

    private static boolean isOnSkyblock(Minecraft mc) {
        if (!SkyblockLocation.island().isEmpty()) {
            return true;
        }
        if (mc.level == null) {
            return false;
        }
        var objective = mc.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        if (objective == null) {
            return false;
        }
        String title = ChatFormatting.stripFormatting(objective.getDisplayName().getString());
        return title != null && title.toUpperCase(Locale.ROOT).contains("SKYBLOCK");
    }

    public static String cleanStandName(Component customName) {
        if (customName == null) return "";
        String stripped = ChatFormatting.stripFormatting(customName.getString());
        return stripped == null ? "" : stripped.trim();
    }

    public static boolean isCountdownName(String cleanName) {
        return cleanName != null && COUNTDOWN_PATTERN.matcher(cleanName).matches();
    }

    public static boolean isBiteAlertName(String cleanName) {
        return BITE_ALERT_TEXT.equals(cleanName);
    }

    public static boolean isFishingTimerName(String cleanName) {
        return isBiteAlertName(cleanName) || isCountdownName(cleanName);
    }

    private static long rollCastDelayMs() {
        return rollDelayMs(getMinCastDelayMs(), getMaxCastDelayMs());
    }

    private static long rollReelDelayMs() {
        return rollDelayMs(getMinReelDelayMs(), getMaxReelDelayMs());
    }

    private static long rollDelayMs(int min, int max) {
        if (max <= min) return min;
        return ThreadLocalRandom.current().nextLong(min, max + 1L);
    }
}
