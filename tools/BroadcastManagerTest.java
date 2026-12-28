package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.irc.manager.BroadcastProtocol.Listing;

import java.util.ArrayList;
import java.util.List;

/** Regression tests for BroadcastManager publish confirmation, active recency selection, and TTL preservation. */
public final class BroadcastManagerTest {

    public static void run() {
        testPublishConfirmationAndBackoff();
        testLatestActiveSelection();
        testDuplicateBroadcastPreservesOriginalExpiry();
        testCloseAfterCacheExpiryCancelsPendingGuest();
        testRepublishSameAreaClosesPreviousListing();
        testReplayedOldListingDoesNotCancelNewerRequest();
        testQueuedDeliveryFailedThroughManager();
        testMineshaftIgnoresCorpseLines();
        testIdleCommandNotSwallowed();
        testExpiredListingRetiredAgainstReplay();
        testSnapshotOnlyWhenAreaBroadcastEnabled();
    }

    private static void testPublishConfirmationAndBackoff() {
        BroadcastManager.reset();
        List<String> closed = new ArrayList<>();
        long gen = BroadcastManager.stateGeneration();
        String id1 = "0000000000000001";

        // Failed async socket write must NOT mark ANNOUNCED and must schedule retry backoff
        BroadcastManager.beginPublishForTest("mineshaft", id1);
        assert BroadcastManager.isPublishingForTest("mineshaft");
        BroadcastManager.finishPublish("mineshaft", "mini1", id1, gen, false, true, 10_000L, closed::add);
        assert !BroadcastManager.isPublishingForTest("mineshaft");
        assert BroadcastManager.announcedForTest("mineshaft") == null;
        assert BroadcastManager.retryAtForTest("mineshaft") == 15_000L;
        assert closed.isEmpty();

        // Successful write confirms ANNOUNCED and clears backoff
        String id2 = "0000000000000002";
        BroadcastManager.beginPublishForTest("mineshaft", id2);
        BroadcastManager.finishPublish("mineshaft", "mini1", id2, gen, true, true, 20_000L, closed::add);
        assert !BroadcastManager.isPublishingForTest("mineshaft");
        Listing confirmed = BroadcastManager.announcedForTest("mineshaft");
        assert confirmed != null && id2.equals(confirmed.id()) && "mini1".equals(confirmed.server());
        assert BroadcastManager.retryAtForTest("mineshaft") == 0L;
        assert closed.isEmpty();

        // Write succeeding after lobby change / reset must emit a close message and must not clobber a new publish
        BroadcastManager.reset();
        long oldGen = BroadcastManager.stateGeneration();
        String oldId = "0000000000000003";
        BroadcastManager.beginPublishForTest("volcano", oldId);
        BroadcastManager.reset();
        String newId = "0000000000000004";
        BroadcastManager.beginPublishForTest("volcano", newId);
        BroadcastManager.finishPublish("volcano", "mini1", oldId, oldGen, true, true, 30_000L, closed::add);
        assert BroadcastManager.isPublishingForTest("volcano") : "stale completion removed new publish marker";
        assert BroadcastManager.announcedForTest("volcano") == null;
        assert closed.size() == 1 && closed.getFirst().contains("#KW2-" + oldId) && closed.getFirst().contains("closed");

        // Write succeeding after module disabled (same generation, stillValid == false) also emits close
        closed.clear();
        long currentGen = BroadcastManager.stateGeneration();
        BroadcastManager.finishPublish("volcano", "mini2", newId, currentGen, true, false, 31_000L, closed::add);
        assert !BroadcastManager.isPublishingForTest("volcano");
        assert BroadcastManager.announcedForTest("volcano") == null;
        assert closed.size() == 1 && closed.getFirst().contains("#KW2-" + newId) && closed.getFirst().contains("closed");
    }

    private static void testLatestActiveSelection() {
        BroadcastManager.reset();
        Listing test1 = new Listing("TEST", "mini1", "1111111111111111", false);
        Listing shaft = new Listing("MINESHAFT", "mini2", "2222222222222222", false);
        Listing test2 = new Listing("TEST", "mini3", "3333333333333333", false);

        // TEST -> MINESHAFT -> updated TEST: omitting ID must choose updated TEST (not older MINESHAFT)
        assert BroadcastManager.recordAdvertisement(test1, "Alice", 1_000L);
        assert BroadcastManager.recordAdvertisement(shaft, "Alice", 2_000L);
        assert BroadcastManager.recordAdvertisement(test2, "Alice", 3_000L);

        Listing latest = BroadcastManager.resolveActive("Alice", null, 3_500L);
        assert latest != null && test2.id().equals(latest.id()) : "Expected " + test2 + ", got " + latest;
        assert BroadcastManager.resolveActive("Alice", shaft.id(), 3_500L).equals(shaft);

        // Even within the same millisecond, updating TEST moves it to the tail so it wins
        BroadcastManager.reset();
        assert BroadcastManager.recordAdvertisement(test1, "Alice", 5_000L);
        assert BroadcastManager.recordAdvertisement(shaft, "Alice", 5_000L);
        assert BroadcastManager.recordAdvertisement(test2, "Alice", 5_000L);
        Listing sameMsLatest = BroadcastManager.resolveActive("Alice", null, 5_000L);
        assert sameMsLatest != null && test2.id().equals(sameMsLatest.id()) : "Expected " + test2 + ", got " + sameMsLatest;
    }

    private static void testDuplicateBroadcastPreservesOriginalExpiry() {
        BroadcastManager.reset();
        long ttl = 15L * 60L * 1000L;
        Listing test1 = new Listing("TEST", "mini1", "aaaaaaaaaaaaaaaa", false);
        Listing test2 = new Listing("TEST", "mini2", "bbbbbbbbbbbbbbbb", false);

        // First seen at t = 1_000
        assert BroadcastManager.recordAdvertisement(test1, "Alice", 1_000L);
        // Duplicate of same listing ID arrives at minute 14 -> keeps original posted = 1_000
        assert BroadcastManager.recordAdvertisement(test1, "Alice", 1_000L + 14L * 60L * 1000L);
        assert BroadcastManager.resolveActive("Alice", test1.id(), 1_000L + ttl) != null;
        // At 15 minutes + 1ms from original time, it MUST expire despite the minute-14 duplicate
        assert BroadcastManager.resolveActive("Alice", test1.id(), 1_000L + ttl + 1L) == null;

        // A genuinely new listing ID at minute 14 DOES get the fresh timestamp
        BroadcastManager.reset();
        assert BroadcastManager.recordAdvertisement(test1, "Alice", 1_000L);
        long t14 = 1_000L + 14L * 60L * 1000L;
        assert BroadcastManager.recordAdvertisement(test2, "Alice", t14);
        assert BroadcastManager.resolveActive("Alice", test2.id(), 1_000L + ttl + 1L).equals(test2);
        assert BroadcastManager.resolveActive("Alice", test2.id(), t14 + ttl + 1L) == null;
    }

    private static void testCloseAfterCacheExpiryCancelsPendingGuest() {
        BroadcastManager.reset();
        long[] clock = {0L};
        List<String> commands = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        BroadcastParty party = new BroadcastParty(() -> clock[0], commands::add, (target, msg) -> { }, notices::add);

        Listing listing1 = new Listing("TEST", "mini1", "cccccccccccccccc", false);
        assert BroadcastManager.recordAdvertisement(listing1, "Alice", 0L, party);

        // Request join just before 15m TTL expiry (899s), pass empty check -> guest is waiting in WAIT_ACK
        clock[0] = 899_000L;
        party.request("Alice", listing1);
        assert party.onLine("You are not currently in a party.", "Host");
        assert party.isGuest();

        // Close arrives at 901s (after ACTIVE cache entry already expired): must still cancel the pending guest request
        clock[0] = 901_000L;
        Listing closed1 = new Listing("TEST", "mini1", listing1.id(), true);
        assert !BroadcastManager.recordAdvertisement(closed1, "Alice", 901_000L, party);
        assert !party.isGuest() : "Pending guest request was not cancelled after ACTIVE cache expiry";
        assert notices.getLast().contains("广播已关闭");

        // Stale close for an old listing ID must not delete a newer ACTIVE listing or cancel a guest waiting on the newer listing
        Listing listing2 = new Listing("TEST", "mini2", "dddddddddddddddd", false);
        assert BroadcastManager.recordAdvertisement(listing2, "Alice", 902_000L, party);
        clock[0] = 903_000L;
        party.request("Alice", listing2);
        assert party.onLine("You are not currently in a party.", "Host");
        assert party.isGuest();
        assert !BroadcastManager.recordAdvertisement(closed1, "Alice", 904_000L, party);
        assert BroadcastManager.resolveActive("Alice", listing2.id(), 904_000L).equals(listing2);
        assert party.isGuest();
    }

    private static void testRepublishSameAreaClosesPreviousListing() {
        BroadcastManager.reset();
        List<String> closed = new ArrayList<>();
        List<String> whispers = new ArrayList<>();
        long[] clock = {1_000L};
        BroadcastParty party = new BroadcastParty(() -> clock[0], cmd -> { }, (target, msg) -> whispers.add(target + " " + msg), n -> { });

        long gen = BroadcastManager.stateGeneration();
        String id1 = "1111111111111111";
        String id2 = "2222222222222222";
        BroadcastManager.beginPublishForTest("test", id1);
        BroadcastManager.finishPublish("test", "mini1", id1, gen, true, true, 10_000L, closed::add, party);
        assert closed.isEmpty();

        BroadcastProtocol.Ticket ticket = new BroadcastProtocol.Ticket(id1, "aaaaaaaaaaaaaaaa");
        party.receive("Alice", BroadcastProtocol.parse(ticket.message(BroadcastProtocol.Action.JOIN)), true);
        whispers.clear();

        // Republishing test in the same lobby closes the previous listing ID and notifies queued applicants
        BroadcastManager.beginPublishForTest("test", id2);
        BroadcastManager.finishPublish("test", "mini1", id2, gen, true, true, 20_000L, closed::add, party);
        Listing active = BroadcastManager.announcedForTest("test");
        assert active != null && id2.equals(active.id());
        assert closed.size() == 1 && closed.getFirst().contains("#KW2-" + id1) && closed.getFirst().contains("closed");
        assert whispers.equals(List.of("Alice " + ticket.message(BroadcastProtocol.Action.CLOSED)));
    }

    private static void testReplayedOldListingDoesNotCancelNewerRequest() {
        BroadcastManager.reset();
        long[] clock = {0L};
        List<String> notices = new ArrayList<>();
        BroadcastParty party = new BroadcastParty(() -> clock[0], cmd -> { }, (target, msg) -> { }, notices::add);

        Listing listingA = new Listing("TEST", "mini1", "aaaaaaaaaaaaaaaa", false);
        Listing listingB = new Listing("TEST", "mini2", "bbbbbbbbbbbbbbbb", false);

        assert BroadcastManager.recordAdvertisement(listingA, "Alice", 0L, party);
        assert BroadcastManager.recordAdvertisement(listingB, "Alice", 1_000L, party);

        // Guest requests listing B
        clock[0] = 2_000L;
        party.request("Alice", listingB);
        assert party.onLine("You are not currently in a party.", "Host");
        assert party.isGuest();
        notices.clear();

        // Replayed copy of older listing A must be ignored: does not cancel guest on B or revert ACTIVE to A
        assert !BroadcastManager.recordAdvertisement(listingA, "Alice", 3_000L, party);
        assert party.isGuest() : "Replayed old listing cancelled active guest request for newer listing B";
        assert notices.isEmpty() : "Unexpected notice on replayed old listing: " + notices;
        assert BroadcastManager.resolveActive("Alice", listingB.id(), 3_000L).equals(listingB);
        assert BroadcastManager.resolveActive("Alice", null, 3_000L).equals(listingB);
        assert BroadcastManager.resolveActive("Alice", listingA.id(), 3_000L) == null;

        // Replayed open listing after explicit close must not resurrect the closed listing
        Listing closedB = new Listing("TEST", "mini2", listingB.id(), true);
        assert !BroadcastManager.recordAdvertisement(closedB, "Alice", 4_000L, party);
        assert !party.isGuest();
        assert !BroadcastManager.recordAdvertisement(listingB, "Alice", 5_000L, party);
        assert BroadcastManager.resolveActive("Alice", listingB.id(), 5_000L) == null;
    }

    private static void testQueuedDeliveryFailedThroughManager() {
        BroadcastManager.reset();
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        BroadcastParty party = new BroadcastParty(() -> clock[0], cmds::add, (target, msg) -> { }, n -> { }, true);
        BroadcastProtocol.Ticket ticket = new BroadcastProtocol.Ticket("1111111111111111", "2222222222222222");

        party.receive("Alice", BroadcastProtocol.parse(ticket.message(BroadcastProtocol.Action.JOIN)), true);
        BroadcastManager.onDeliveryResult("Alice", ticket.message(BroadcastProtocol.Action.QUEUED), false, party);
        clock[0] += 801L;
        party.tick("mini1");
        assert cmds.isEmpty() : "Expected no commands after QUEUED write failed: " + cmds;
        assert !party.busy();

        // Server-side private_message_failed also removes Alice when routed via BroadcastManager.onDeliveryFailed
        BroadcastProtocol.Ticket t2 = new BroadcastProtocol.Ticket("1111111111111111", "3333333333333333");
        party.receive("Alice", BroadcastProtocol.parse(t2.message(BroadcastProtocol.Action.JOIN)), true);
        BroadcastManager.onDeliveryResult("Alice", t2.message(BroadcastProtocol.Action.QUEUED), true, party);
        BroadcastManager.onDeliveryFailed("Alice", t2.message(BroadcastProtocol.Action.QUEUED), party);
        clock[0] += 801L;
        party.tick("mini1");
        assert cmds.isEmpty() : "Expected no commands after server QUEUED failure: " + cmds;
        assert !party.busy();
    }

    private static void testMineshaftIgnoresCorpseLines() {
        List<String> corpsesOnly = List.of(
                "Umber: NOT LOOTED",
                "Tungsten: NOT LOOTED",
                "Lapis: NOT LOOTED",
                "Vanguard: NOT LOOTED"
        );
        // Corpse lines alone must NOT trigger an early UMBER/TUNGSTEN/VANGUARD broadcast at tick 0
        assert BroadcastManager.mineshaftPayload("mini1", List.of(), List.of(), corpsesOnly, 0) == null;

        // Real shaft ID on scoreboard matches immediately with corpse summary intact
        String withId = BroadcastManager.mineshaftPayload(
                "mini1", List.of("07/26/25 m123A TOPA_1"), List.of("07/26/25 m123A TOPA_1"), corpsesOnly, 0);
        assert withId != null && withId.contains("TOPAZ 1")
                && withId.contains("Lapis×1 Tungsten×1 Umber×1") : withId;

        // Explicit shaft location line still matches display name (longest match wins for Crystal variants)
        String withLocation = BroadcastManager.mineshaftPayload(
                "mini1", List.of(), List.of("⏣ Umber Mineshaft"), corpsesOnly, 0);
        assert withLocation != null && withLocation.contains("UMBER") : withLocation;

        String jasperCrystal = BroadcastManager.mineshaftPayload(
                "mini1", List.of(), List.of("⏣ Jasper Crystal Mineshaft"), List.of(), 0);
        assert jasperCrystal != null && jasperCrystal.contains("JASPER CRYSTAL") : jasperCrystal;

        String opalCrystal = BroadcastManager.mineshaftPayload(
                "mini1", List.of(), List.of("⏣ Opal Crystal Mineshaft"), List.of(), 0);
        assert opalCrystal != null && opalCrystal.contains("OPAL CRYSTAL") : opalCrystal;

        String jasperPlain = BroadcastManager.mineshaftPayload(
                "mini1", List.of(), List.of("⏣ Jasper Mineshaft"), List.of(), 0);
        assert jasperPlain != null && jasperPlain.contains("JASPER") && !jasperPlain.contains("CRYSTAL") : jasperPlain;

        // Explicit shaft ID still takes priority over display-name fallback
        String explicitIdWins = BroadcastManager.mineshaftPayload(
                "mini1", List.of("07/26/25 m123A JASP_1"), List.of("⏣ Jasper Crystal Mineshaft"), List.of(), 0);
        assert explicitIdWins != null && explicitIdWins.contains("JASPER") && !explicitIdWins.contains("CRYSTAL") : explicitIdWins;

        // After 100 ticks with only corpse lines, falls back to UNKNOWN
        String fallback = BroadcastManager.mineshaftPayload("mini1", List.of(), List.of(), corpsesOnly, 100);
        assert fallback != null && fallback.contains("UNKNOWN") : fallback;
    }

    private static void testIdleCommandNotSwallowed() {
        BroadcastManager.reset();
        assert !BroadcastManager.onCommand("pl");
        assert !BroadcastManager.onCommand("party list");
    }

    private static void testExpiredListingRetiredAgainstReplay() {
        BroadcastManager.reset();
        long[] clock = {1L};
        List<String> notices = new ArrayList<>();
        BroadcastParty party = new BroadcastParty(() -> clock[0], cmd -> { }, (t, m) -> { }, notices::add);

        Listing mini1 = new Listing("TEST", "mini1", "1111111111111111", false);
        Listing mini2 = new Listing("TEST", "mini2", "2222222222222222", false);
        assert BroadcastManager.recordAdvertisement(mini1, "Alice", 1L, party);

        // At 900_002ms (> 15m TTL), mini1 expires naturally and mini2 becomes active
        assert BroadcastManager.recordAdvertisement(mini2, "Alice", 900_002L, party);
        clock[0] = 900_002L;
        party.request("Alice", mini2);
        assert party.onLine("You are not currently in a party.", "Host");
        assert party.isGuest();
        notices.clear();

        // 1ms later, a replayed copy of naturally-expired mini1 must be rejected and must not cancel mini2
        assert !BroadcastManager.recordAdvertisement(mini1, "Alice", 900_003L, party);
        assert party.isGuest() : "Replayed expired listing cancelled active request for mini2";
        assert notices.isEmpty() : notices;
        assert BroadcastManager.resolveActive("Alice", null, 900_003L).equals(mini2);
        assert BroadcastManager.resolveActive("Alice", mini2.id(), 900_003L).equals(mini2);
        assert BroadcastManager.resolveActive("Alice", mini1.id(), 900_003L) == null;
    }

    private static void testSnapshotOnlyWhenAreaBroadcastEnabled() {
        var cfg = me.cookie.kwrg.module.modules.play.BroadcastModule.CONFIG.get();
        boolean prevEnabled = cfg.broadcastEnabled;
        boolean prevMineshaft = cfg.broadcastMineshaft;
        boolean prevVolcano = cfg.broadcastVolcano;
        try {
            cfg.broadcastEnabled = false;
            cfg.broadcastMineshaft = true;
            cfg.broadcastVolcano = true;
            assert !BroadcastManager.needsSnapshot("mineshaft");
            assert !BroadcastManager.needsSnapshot("crimson_isle");

            cfg.broadcastEnabled = true;
            cfg.broadcastMineshaft = true;
            cfg.broadcastVolcano = false;
            assert BroadcastManager.needsSnapshot("mineshaft");
            assert !BroadcastManager.needsSnapshot("crimson_isle");
            assert !BroadcastManager.needsSnapshot("hub");
        } finally {
            cfg.broadcastEnabled = prevEnabled;
            cfg.broadcastMineshaft = prevMineshaft;
            cfg.broadcastVolcano = prevVolcano;
        }
    }
}
