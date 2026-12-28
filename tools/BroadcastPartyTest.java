package me.cookie.kwrg.irc.manager;

import java.util.ArrayList;
import java.util.List;

import static me.cookie.kwrg.irc.manager.BroadcastProtocol.*;
import static me.cookie.kwrg.irc.manager.BroadcastProtocol.Action.*;

/** Run via gradlew test. Each scenario has its own fake clock, command sink and IRC outbox. */
public final class BroadcastPartyTest {
    private static final Listing LOBBY = new Listing("TEST", "mini1", id(), false);
    private static final String EMPTY = "You are not currently in a party.";
    private static final String BAR = "----------------------------";
    private final Ticket alice = new Ticket(LOBBY.id(), id());
    private final Ticket bob = new Ticket(LOBBY.id(), id());
    private final Ticket eve = new Ticket(LOBBY.id(), id());
    private long now = 1;
    private final List<String> commands = new ArrayList<>();
    private final List<String> messages = new ArrayList<>();
    private final List<String> notices = new ArrayList<>();
    private final BroadcastParty party = new BroadcastParty(() -> now, commands::add,
            (name, body) -> messages.add(name + " " + body), notices::add);

    private void tick(long elapsed) {
        now += elapsed;
        party.tick("mini1");
    }

    private boolean line(String text) {
        return party.onLine(text, "Host");
    }

    private boolean chat(String text) {
        return party.onChat(text, "Host");
    }

    private void expect(String... values) {
        if (!commands.equals(List.of(values))) {
            throw new AssertionError("Expected " + List.of(values) + ", got " + commands + ", notices " + notices);
        }
        commands.clear();
    }

    private void receive(String player, Ticket ticket, Action action) {
        receive(player, ticket, action, 0);
    }

    private void receive(String player, Ticket ticket, Action action, int attempt) {
        var control = parse(ticket.message(action, attempt));
        assert control != null && control.warpAttempt() == attempt;
        party.receive(player, control, true);
    }

    private void roster(String members, int size) {
        line(BAR);
        line("Party Members (" + size + ")");
        line("Party Leader: [MVP++] Host ●");
        line("Party Members: " + members);
        line(BAR);
    }

    private void emptyGate() {
        party.checkEmpty(() -> commands.add("publish"));
        line("Player: You are not currently in a party!");
        tick(4100);
        line(EMPTY);
        expect("pl");
        tick(4100);
        party.checkEmpty(() -> commands.add("publish"));
        roster("Alice ●", 2);
        expect("pl");
        party.checkEmpty(() -> commands.add("publish"));
        line(EMPTY);
        expect("pl", "publish");
        assert !party.busy();
    }

    private Ticket request() {
        party.request("Alice", LOBBY);
        line("You are not in a party!");
        expect("pl");
        var control = parse(messages.removeLast().substring("Alice ".length()));
        assert control.action() == JOIN && control.ticket().listing().equals(LOBBY.id());
        return control.ticket();
    }

    private Ticket guest() {
        Ticket ticket = request();
        receive("Alice", ticket, QUEUED);
        line("[VIP] Bob has invited you to join their party!");
        expect();
        line("[MVP+] Alice has invited you to join their party!");
        expect("p accept Alice");
        return ticket;
    }

    private void guestArrival() {
        Ticket ticket = guest();
        receive("Alice", alice, WARP, 1);
        tick(1);
        assert messages.isEmpty();
        receive("Alice", ticket, WARP, 1);
        party.tick("mini2");
        assert messages.isEmpty();
        party.changeLobby();
        tick(10);
        assert messages.equals(List.of("Alice " + ticket.message(ARRIVED, 1)));
        assert party.busy();
        line("[MVP+] Alice has disbanded the party!");
        assert !party.busy();
    }

    private void guestTransfers() {
        party.request("Alice", LOBBY);
        party.changeLobby(); // /pl is still pending
        line(EMPTY);
        expect("pl");
        assert messages.size() == 1 : "lobby change lost the pending request";
        var join = parse(messages.removeLast().substring("Alice ".length()));
        assert join.action() == JOIN;
        party.changeLobby(); // waiting for IRC acknowledgement
        receive("Alice", join.ticket(), QUEUED);
        for (String server : List.of("hub1", "mini3", "mini9")) {
            party.changeLobby();
            party.tick(server);
            assert party.isGuest() && party.busy();
        }
        assert messages.isEmpty();
        line("Bob has invited you to join their party!");
        line("Alice has invited you to join their party!");
        expect("p accept Alice");
        receive("Alice", join.ticket(), WARP, 1);
        party.tick("mini9");
        assert messages.isEmpty();
        party.changeLobby();
        tick(1);
        assert messages.equals(List.of("Alice " + join.ticket().message(ARRIVED, 1)));
        party.reset(); // disconnect still clears the guest lock
        assert !party.isGuest() && !party.busy();
    }

    private void guestQueueTimeout() {
        Ticket ticket = request();
        receive("Alice", ticket, QUEUED);
        tick(89_990);
        party.changeLobby();
        assert party.busy() && messages.isEmpty();
        tick(11);
        assert !party.busy();
        assert messages.equals(List.of("Alice " + ticket.message(CANCEL)));
        line("Alice has invited you to join their party!");
        expect();
    }

    private void guestRetry(boolean stayed) {
        Ticket ticket = guest();
        receive("Alice", ticket, WARP, 1);
        tick(1);
        assert messages.removeLast().equals("Alice " + ticket.message(ARRIVED, 1));
        receive("Alice", ticket, WARP, 1);
        tick(1);
        assert messages.isEmpty() : "duplicate WARP must not trigger another acknowledgement";
        if (!stayed) party.changeLobby();
        receive("Alice", ticket, WARP, 2);
        receive("Alice", ticket, WARP, 1); // out of order
        if (!stayed) {
            party.tick("mini3");
            assert messages.isEmpty() : "left the destination before retry";
            party.changeLobby();
        }
        tick(1);
        receive("Alice", ticket, WARP, 2);
        tick(1);
        assert messages.equals(List.of("Alice " + ticket.message(ARRIVED, 2)));
    }

    private void guestAbort() {
        for (String failure : List.of("Alice has disbanded the party!", "You have been kicked from the party by Alice!",
                "You left the party.", "The party invite has expired.", "You cannot join this party!")) {
            guest();
            line(failure);
            assert !party.busy() : failure;
        }
        var ticket = request();
        party.deliveryFailed("Alice", alice);
        assert party.busy();
        party.deliveryFailed("Alice", ticket);
        assert !party.busy();
        request();
        tick(8100);
        assert !party.busy();
        receive("Alice", request(), FULL);
        assert !party.busy();
        party.request("Alice", LOBBY);
        party.cancelRequest("Alice", LOBBY.id());
        line(EMPTY);
        expect("pl");
    }

    private void invitePair() {
        invitePair(alice, bob);
    }

    private void invitePair(Ticket first, Ticket second) {
        receive("Alice", first, JOIN);
        receive("ALICE", first, JOIN);
        receive("Bob", second, JOIN);
        tick(801);
        line(EMPTY);
        tick(1);
        tick(750);
        tick(750);
        expect("pl", "p invite Alice", "p invite Bob", "pl");
    }

    private void host() {
        invitePair();
        receive("Eve", eve, JOIN);
        roster("Alice ●", 2);
        expect();
        tick(2100);
        assert party.manualCommand("pl");
        assert !party.manualCommand("p chat hello");
        assert !line(BAR);
        line("Party Members (3)");
        line("Party Leader: Host ●");
        line("Party Members: [VIP] Alice ● Bob ●");
        expect("pl");
        line(BAR);
        expect("p warp");
        assert messages.contains("Alice " + alice.message(WARP, 1));
        receive("Alice", alice, ARRIVED, 1);
        receive("Bob", alice, ARRIVED, 1);
        receive("Eve", eve, ARRIVED, 1);
        tick(100);
        expect();
        receive("Bob", bob, ARRIVED, 1);
        tick(100);
        roster("Alice ● Bob ●", 3);
        expect("pl", "p disband");
        tick(1000);
        expect();
        line("[MVP++] Host has disbanded the party!");
        tick(100);
        line(EMPTY);
        tick(100);
        expect("pl", "p invite Eve");
    }

    private void retry(boolean delayed) {
        invitePair();
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        assert messages.contains("Alice " + alice.message(WARP, 1));
        if (!delayed) receive("Bob", bob, ARRIVED, 2); // cannot acknowledge a future attempt
        receive("Alice", alice, ARRIVED, 1);
        tick(1);
        expect();
        tick(20_000);
        expect("pl");
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        assert messages.contains("Alice " + alice.message(WARP, 2));
        assert messages.contains("Bob " + bob.message(WARP, 2));
        if (delayed) receive("Alice", alice, ARRIVED, 1);
        receive("Bob", bob, ARRIVED, 2);
        tick(1);
        expect(); // Alice's original or delayed receipt does not count
        receive("Alice", alice, ARRIVED, 2);
        tick(1);
        expect("pl");
        roster("Alice ● Bob ●", 3);
        expect("p disband");
        line("You disbanded the party!");
        assert !party.busy();
        Ticket alice2 = new Ticket(LOBBY.id(), id());
        Ticket bob2 = new Ticket(LOBBY.id(), id());
        invitePair(alice2, bob2);
        messages.clear();
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        assert messages.contains("Alice " + alice2.message(WARP, 1));
    }

    private void roundTrip() {
        // Relay the actual encoded messages between two clients. Hold back the first receipt.
        var applicant = new BroadcastPartyTest();
        applicant.party.request("Host", LOBBY);
        applicant.line(EMPTY);
        applicant.expect("pl");
        party.receive("Alice", applicant.takeMessage("Host"), true);
        applicant.party.changeLobby();
        applicant.party.receive("Host", takeMessage("Alice"), false);
        applicant.party.changeLobby();
        tick(801);
        line(EMPTY);
        tick(1);
        expect("pl", "p invite Alice");
        applicant.line("Host has invited you to join their party!");
        applicant.expect("p accept Host");
        tick(750);
        roster("Alice ●", 2);
        expect("pl", "p warp");
        applicant.party.receive("Host", takeMessage("Alice"), false);
        applicant.party.changeLobby();
        applicant.tick(10);
        Control delayed = applicant.takeMessage("Host");
        tick(20_001);
        roster("Alice ●", 2);
        expect("pl", "p warp");
        party.receive("Alice", delayed, true);
        tick(1);
        expect();
        applicant.party.receive("Host", takeMessage("Alice"), false);
        applicant.tick(20_001);
        party.receive("Alice", applicant.takeMessage("Host"), true);
        tick(1);
        roster("Alice ●", 2);
        expect("pl", "p disband");
        line("Host has disbanded the party!");
        applicant.line("Host has disbanded the party!");
        assert !party.busy() && !applicant.party.busy();
    }

    private Control takeMessage(String target) {
        String sent = messages.removeFirst();
        assert sent.startsWith(target + " ");
        Control control = parse(sent.substring(target.length() + 1));
        assert control != null;
        return control;
    }

    private void noArrival() {
        invitePair();
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        receive("Alice", alice, ARRIVED, 1);
        tick(20001);
        expect("pl");
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        tick(20001);
        roster("Alice ● Bob ●", 3);
        expect();
        assert !party.busy();
        assert messages.contains("Bob " + bob.message(FAILED));
    }

    private void staleQuery() {
        invitePair();
        tick(3200);
        expect();
        tick(31000);
        roster("Alice ● Bob ●", 3);
        roster("Alice ● Bob ● Stranger ●", 4);
        expect();
        assert !party.busy() || notices.getLast().contains("查询超时");
    }

    private void invalidRoster() {
        invitePair(new Ticket(LOBBY.id(), id()), new Ticket(LOBBY.id(), id()));
        roster("Alice ● Stranger ●", 3);
        expect();
        Ticket a2 = new Ticket(LOBBY.id(), id());
        Ticket b2 = new Ticket(LOBBY.id(), id());
        invitePair(a2, b2);
        roster("Alice ● Bob ●", 3);
        receive("Alice", a2, ARRIVED, 1);
        receive("Bob", b2, ARRIVED, 1);
        tick(1);
        roster("Alice ● Bob ● Stranger ●", 4);
        expect("p warp", "pl");
        invitePair(new Ticket(LOBBY.id(), id()), new Ticket(LOBBY.id(), id()));
        roster("Alice ● Bob ●", 4);
        tick(5000);
        expect();
        invitePair(new Ticket(LOBBY.id(), id()), new Ticket(LOBBY.id(), id()));
        line(BAR);
        line("Party Members (3)");
        line("Party Leader: Host ●");
        line("Party Members: Alice ● Bob ●");
        line("Stranger joined the party.");
        line(BAR);
        expect();
    }

    private void manualChecks() {
        invitePair(alice, bob);
        assert party.manualCommand("party list");
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        assert !party.manualCommand("pl");
        receive("Alice", alice, ARRIVED, 1);
        receive("Bob", bob, ARRIVED, 1);
        tick(100);
        expect();
        roster("Alice ● Bob ●", 3);
        expect();
        tick(1);
        expect("pl");
        party.manualCommand("party invite Someone");
        roster("Alice ● Bob ●", 3);
        expect();
        invitePair(new Ticket(LOBBY.id(), id()), new Ticket(LOBBY.id(), id()));
        party.changeLobby();
        roster("Alice ● Bob ●", 3);
        expect();
    }

    private void queueBounds() {
        for (int i = 0; i < 16; i++) receive("User" + i, new Ticket(LOBBY.id(), id()), JOIN);
        receive("Eve", eve, JOIN);
        assert messages.getLast().equals("Eve " + eve.message(FULL));
        tick(91000);
        assert !party.busy();
        expect();
        party.receive("Eve", parse(eve.message(JOIN)), false);
        assert messages.getLast().equals("Eve " + eve.message(CLOSED));
    }

    private void warpFilterSuccess() {
        // Exact Hypixel SkyBlock Party Warp output with glued trailing dashes (warped)
        invitePair();
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        assert chat("§9§m-----------------------------\n"
                + "§bSkyBlock Party Warp §7(1 player)\n"
                + "§a✔ §b[MVP§c+§b] Alice §ewarped to your server§9§m-----------------------------");
        assert party.busy();
        // Unrelated boxed message right after glued trailer must not be hidden
        assert !chat("§9§m-----------------------------\n§6[Auction] Sold!\n§9§m-----------------------------");

        // Exact Hypixel SkyBlock Party Warp output with newline footer (already on server)
        assert chat("§9§m-----------------------------\n"
                + "§bSkyBlock Party Warp §7(1 player)\n"
                + "§e✮ §b[MVP§c+§b] Bob §eis on your server\n"
                + "§9§m-----------------------------");
        assert party.busy();

        // Multi-player box mixing warped + already on server
        assert chat("-----------------------------\n"
                + "SkyBlock Party Warp (2 players)\n"
                + "✔ [MVP+] Alice warped to your server\n"
                + "✮ [VIP] Bob is on your server-----------------------------");
        assert !chat("-----------------------------");

        // Split-packet footer bar after non-glued warp box
        assert chat("SkyBlock Party Warp (1 player)\n✮ [MVP+] Alice is on your server");
        assert chat("-----------------------------");
        assert !chat("-----------------------------");

        // Race: guest is already on server -> ARRIVED triggers Check.DISBAND /pl BEFORE warp summary arrives
        receive("Alice", alice, ARRIVED, 1);
        receive("Bob", bob, ARRIVED, 1);
        tick(1);
        expect("pl");
        assert chat("§9§m-----------------------------\n"
                + "§bSkyBlock Party Warp §7(2 players)\n"
                + "§e✮ §b[MVP§c+§b] Alice §eis on your server\n"
                + "§e✮ §a[VIP] Bob §eis on your server\n"
                + "§9§m-----------------------------");
        // /pl response immediately after must still parse cleanly and disband
        roster("Alice ● Bob ●", 3);
        expect("p disband");
        line("You disbanded the party!");
        assert !party.busy();

        // Delayed SkyBlock Party Warp arriving shortly after disband is still filtered
        assert chat("-----------------------------\n"
                + "SkyBlock Party Warp (1 player)\n"
                + "✮ [MVP+] Alice is on your server\n"
                + "-----------------------------");
        // After TTL expires, manual warp summaries are no longer hidden
        tick(6_000);
        assert !chat("-----------------------------\n"
                + "SkyBlock Party Warp (1 player)\n"
                + "✔ [MVP+] Alice warped to your server-----------------------------\n");
    }

    private void warpStranger() {
        invitePair();
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        assert !chat("-----------------------------\n"
                + "SkyBlock Party Warp (2 players)\n"
                + "✔ [MVP+] Alice warped to your server\n"
                + "✔ [VIP] Stranger warped to your server\n"
                + "-----------------------------");
        assert !party.busy();
        assert messages.contains("Alice " + alice.message(FAILED));
        assert messages.contains("Bob " + bob.message(FAILED));
    }

    private void warpFailureHost() {
        // Single-player SkyBlock Party Warp failure inside box (with and without glued dashes)
        for (String failedLine : List.of(
                "§c✖ §b[MVP§c+§b] Alice §cis not allowed on your server!\n§9§m-----------------------------",
                "§c✖ §b[MVP§c+§b] Alice §ccouldn't be warped!§9§m-----------------------------",
                "✖ Alice is not on SkyBlock!\n-----------------------------",
                "✖ [VIP] Alice is offline-----------------------------")) {
            var scenario = new BroadcastPartyTest();
            scenario.receive("Alice", scenario.alice, JOIN);
            scenario.receive("Eve", scenario.eve, JOIN);
            scenario.tick(801);
            scenario.line(EMPTY);
            scenario.tick(1);
            scenario.tick(750);
            scenario.tick(750);
            scenario.expect("pl", "p invite Alice", "p invite Eve", "pl");
            scenario.roster("Alice ● Eve ●", 3);
            scenario.expect("p warp");
            scenario.messages.clear();

            assert scenario.chat("§9§m-----------------------------\n§bSkyBlock Party Warp §7(1 player)\n" + failedLine) : failedLine;
            assert !scenario.party.busy() : failedLine;
            assert scenario.messages.contains("Alice " + scenario.alice.message(FAILED)) : failedLine;
            assert scenario.messages.contains("Eve " + scenario.eve.message(FAILED)) : failedLine;
            assert scenario.notices.getLast().contains("传送失败") : scenario.notices;
        }

        // Two-player mixed box: failure BEFORE success must still filter the whole box and abort
        invitePair();
        receive("Eve", eve, JOIN);
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        messages.clear();
        assert chat("-----------------------------\n"
                + "SkyBlock Party Warp (2 players)\n"
                + "✖ [MVP+] Bob is not allowed on your server!\n"
                + "✔ [MVP+] Alice warped to your server-----------------------------");
        assert !party.busy();
        assert messages.contains("Alice " + alice.message(FAILED));
        assert messages.contains("Bob " + bob.message(FAILED));
        assert messages.contains("Eve " + eve.message(CLOSED));
        assert notices.getLast().contains("传送失败");

        // Two-player mixed box: success BEFORE failure
        Ticket a2 = new Ticket(LOBBY.id(), id());
        Ticket b2 = new Ticket(LOBBY.id(), id());
        invitePair(a2, b2);
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        messages.clear();
        assert chat("-----------------------------\n"
                + "SkyBlock Party Warp (2 players)\n"
                + "✔ [MVP+] Alice warped to your server\n"
                + "✖ [VIP] Bob is not on SkyBlock!\n"
                + "-----------------------------");
        assert !party.busy();
        assert messages.contains("Alice " + a2.message(FAILED));
        assert messages.contains("Bob " + b2.message(FAILED));

        // Standalone host warp failure messages
        for (String error : List.of(
                "You cannot warp your party to this server!",
                "You are not allowed to warp players to this server!",
                "There are no players in your party to warp!",
                "Couldn't warp your party!",
                "You are not currently in a party.",
                "There was a problem when talking to the SkyBlock service! Try again in a moment.")) {
            var scenario = new BroadcastPartyTest();
            scenario.invitePair();
            scenario.roster("Alice ● Bob ●", 3);
            scenario.expect("p warp");
            scenario.messages.clear();
            assert scenario.chat("§9§m-----------------------------\n§c" + error + "\n§9§m-----------------------------") : error;
            assert !scenario.party.busy() : error;
            assert scenario.messages.contains("Alice " + scenario.alice.message(FAILED)) : error;
            assert scenario.messages.contains("Bob " + scenario.bob.message(FAILED)) : error;
            assert scenario.notices.getLast().contains("传送失败") : error;
        }
    }

    private void warpFailureGuest() {
        for (String error : List.of(
                "Oops! You are not on SkyBlock so we couldn't warp you!",
                "Couldn't warp you! Try again later. (PLAYER_TRANSFER_COOLDOWN)",
                "You were kicked while joining that server!",
                "There was a problem when talking to the SkyBlock service!")) {
            var scenario = new BroadcastPartyTest();
            Ticket ticket = scenario.guest();
            scenario.messages.clear();
            assert scenario.chat("§c" + error) : error;
            assert !scenario.party.busy() : error;
            assert scenario.messages.equals(List.of("Alice " + ticket.message(CANCEL))) : error;
            assert scenario.notices.getLast().contains("传送失败") : error;
        }
    }

    private void protocol() {
        String body = "[TEST] Hub @ mini1";
        assert listing(body) == null;
        assert listing(body + " #" + LOBBY.id()) == null : "legacy unnumbered protocol";
        String tagged = tag(body, LOBBY.id());
        assert listing(tagged.replace("§8", "")).equals(LOBBY);
        assert display(tagged).equals(body);
        assert listing("[VOLCANO] CATACLYSMIC @ mini2 | 30s #KW2-" + LOBBY.id()).server().equals("mini2");
        assert listing("[TEST] closed @ mini1 #KW2-" + LOBBY.id()).closed();
        // Decorated broadcasts (e.g. older client with ChatSuffix followMessageStyle enabled)
        assert listing("nya [TEST] Hub @ mini1 #KW2-" + LOBBY.id() + "喵~").equals(LOBBY);
        assert display("nya " + tagged + "喵~").equals("nya " + body + "喵~");
        assert listing("[VOLCANO] CATACLYSMIC @ mini2 | 30s #KW2-" + LOBBY.id() + " meow~").server().equals("mini2");
        assert listing("「喵」[TEST] closed @ mini1 #KW2-" + LOBBY.id() + " (´・ω・`)").closed();
        assert listing("[TEST] Hub @ mini1 #KW2-" + LOBBY.id() + "0") == null : "oversized hex id";
        assert parse("[JOIN] mini1") == null;
        String ids = alice.listing() + " " + alice.request();
        assert parse("[KW1 JOIN " + ids + "]") == null;
        for (Action action : List.of(WARP, ARRIVED)) {
            String prefix = "[KW2 " + action + " " + ids;
            for (String invalid : List.of("", " 0", " -1", " 3", " 1 2", " abc")) {
                assert parse(prefix + invalid + "]") == null;
            }
            assert parse(prefix + " 2]").equals(new Control(action, alice, 2));
        }
        assert parse("[KW2 JOIN " + ids + " 1]") == null;
        assert parse("[KW2 UNKNOWN " + LOBBY.id() + " " + id() + "]") == null;
    }

    private void closeListingAbortsBatch() {
        // Closing a listing while its requests are already in batch must stop p warp / p disband
        invitePair();
        receive("Eve", eve, JOIN);
        messages.clear();
        party.closeListing(LOBBY.id());
        roster("Alice ● Bob ●", 3);
        expect();
        assert !party.busy();
        assert messages.contains("Alice " + alice.message(CLOSED));
        assert messages.contains("Bob " + bob.message(CLOSED));
        assert messages.contains("Eve " + eve.message(CLOSED));
        assert notices.getLast().contains("广播已关闭");

        // Closing an unrelated listing must not disrupt the active batch
        var other = new BroadcastPartyTest();
        other.invitePair();
        Ticket otherTicket = new Ticket(id(), id());
        other.receive("Eve", otherTicket, JOIN);
        other.messages.clear();
        other.party.closeListing(otherTicket.listing());
        assert other.messages.equals(List.of("Eve " + otherTicket.message(CLOSED)));
        other.roster("Alice ● Bob ●", 3);
        other.expect("p warp");

        // Closing during WAIT_ARRIVALS must prevent automatic p disband
        var duringWarp = new BroadcastPartyTest();
        duringWarp.invitePair();
        duringWarp.roster("Alice ● Bob ●", 3);
        duringWarp.expect("p warp");
        duringWarp.messages.clear();
        duringWarp.party.closeListing(LOBBY.id());
        duringWarp.receive("Alice", duringWarp.alice, ARRIVED, 1);
        duringWarp.receive("Bob", duringWarp.bob, ARRIVED, 1);
        duringWarp.tick(100);
        duringWarp.expect();
        assert !duringWarp.party.busy();
        assert duringWarp.messages.contains("Alice " + duringWarp.alice.message(CLOSED));
    }

    private void earlyInviteBeforeQueued() {
        // Game party invite arriving in WAIT_ACK before IRC QUEUED must be buffered and accepted on matching QUEUED
        Ticket ticket = request();
        assert !line("[VIP] Bob has invited you to join their party!");
        assert line("[MVP+] Alice has invited you to join their party!");
        expect();
        // Mismatched ticket must not accept
        receive("Alice", alice, QUEUED);
        expect();
        // Matching ticket immediately accepts the buffered invite
        receive("Alice", ticket, QUEUED);
        expect("p accept Alice");
        receive("Alice", ticket, WARP, 1);
        tick(1);
        assert messages.equals(List.of("Alice " + ticket.message(ARRIVED, 1)));

        // Timeout or cancel in WAIT_ACK must clear the buffered invite
        var timedOut = new BroadcastPartyTest();
        Ticket t2 = timedOut.request();
        assert timedOut.line("Alice has invited you to join their party!");
        timedOut.tick(8100);
        assert !timedOut.party.busy();
        timedOut.receive("Alice", t2, QUEUED);
        timedOut.expect();

        // Expired invite during WAIT_ACK clears buffered invite so QUEUED waits in WAIT_INVITE instead of accepting
        var expired = new BroadcastPartyTest();
        Ticket t3 = expired.request();
        assert expired.line("[MVP+] Alice has invited you to join their party!");
        assert expired.line("The party invite from [MVP+] Alice has expired.");
        expired.receive("Alice", t3, QUEUED);
        expired.expect();
        assert expired.line("[MVP+] Alice has invited you to join their party!");
        expired.expect("p accept Alice");
    }

    private void unrelatedInviteFailureIgnored() {
        invitePair();
        // Failures for unrelated players or guest-only errors must not abort the host batch
        for (String noise : List.of(
                "Eve is offline.",
                "[VIP] Eve is already in a party!",
                "Eve has declined the party invite.",
                "The party invite to Eve has expired.",
                "You cannot invite Eve to your party.",
                "Couldn't find a player with that name: 'Eve'",
                "You cannot join this party!")) {
            assert !line(noise) : "Should ignore unrelated failure: " + noise;
        }
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        // Nameless invite-expired noise during WAIT_ARRIVALS must not abort an already-warping batch
        assert !line("The party invite has expired.");
        assert party.busy();

        // Failure naming an actual batch member DOES abort
        var matching = new BroadcastPartyTest();
        matching.invitePair();
        assert matching.line("[VIP] Alice is offline.");
        assert matching.notices.getLast().contains("邀请或入队失败");
        matching.roster("Alice ● Bob ●", 3);
        matching.expect();
        assert !matching.party.busy();

        // Host nameless invite failure during WAIT_MEMBERS DOES abort
        var hostUnnamed = new BroadcastPartyTest();
        hostUnnamed.invitePair();
        assert hostUnnamed.line("You cannot invite that player since they're not online.");
        assert hostUnnamed.notices.getLast().contains("邀请或入队失败");
        hostUnnamed.roster("Alice ● Bob ●", 3);
        hostUnnamed.expect();
        assert !hostUnnamed.party.busy();

        // Guest ignores unrelated player's offline message, but aborts on host's offline message
        var guestCase = new BroadcastPartyTest();
        Ticket gt = guestCase.request();
        guestCase.receive("Alice", gt, QUEUED);
        assert !guestCase.line("Eve is offline.");
        assert guestCase.party.busy();
        assert guestCase.line("Alice is offline.");
        assert !guestCase.party.busy();
    }

    private void manualListMidSilentQuery() {
        // Silent /pl has already swallowed header and leader when user manually runs /pl
        invitePair();
        assert line(BAR);
        assert line("Party Members (3)");
        assert line("Party Leader: [MVP++] Host ●");
        // Manual /pl is deferred rather than letting only the tail leak through
        assert party.manualCommand("pl");
        assert line("Party Members: Alice ● Bob ●");
        assert line(BAR);
        // Host warps, and deferred manual /pl runs immediately after silent query completes
        expect("p warp", "pl");
        // Every line of the deferred manual /pl is visible to the user (returns false)
        assert !line(BAR);
        assert !line("Party Members (3)");
        assert !line("Party Leader: [MVP++] Host ●");
        assert !line("Party Members: Alice ● Bob ●");
        assert !line(BAR);

        // Also verify manual /pl requested right after silent EMPTY waits for footer bar then runs full /pl
        var emptyCase = new BroadcastPartyTest();
        emptyCase.party.checkEmpty(() -> emptyCase.commands.add("publish"));
        emptyCase.expect("pl");
        assert emptyCase.line(BAR);
        assert emptyCase.party.manualCommand("pl");
        assert emptyCase.line(EMPTY);
        emptyCase.expect("publish");
        assert emptyCase.line(BAR);
        emptyCase.expect("pl");
        assert !emptyCase.line(EMPTY);
    }

    private void duplicateJoinAfterCompletion() {
        // Complete a batch for Alice with ticket1
        Ticket ticket1 = new Ticket(LOBBY.id(), id());
        receive("Alice", ticket1, JOIN);
        tick(801);
        line(EMPTY);
        tick(1);
        tick(750);
        expect("pl", "p invite Alice", "pl");
        roster("Alice ●", 2);
        expect("p warp");
        receive("Alice", ticket1, ARRIVED, 1);
        tick(1);
        roster("Alice ●", 2);
        expect("pl", "p disband");
        line("You disbanded the party!");
        assert !party.busy();

        // Re-delivering the exact same completed ticket replies terminal CLOSED and does NOT re-invite
        messages.clear();
        receive("Alice", ticket1, JOIN);
        assert messages.equals(List.of("Alice " + ticket1.message(CLOSED)));
        tick(1000);
        expect();
        assert !party.busy();

        // A fresh request ID from the same player on the same open listing queues normally
        Ticket ticket2 = new Ticket(LOBBY.id(), id());
        messages.clear();
        receive("Alice", ticket2, JOIN);
        assert messages.equals(List.of("Alice " + ticket2.message(QUEUED)));
        tick(801);
        line(EMPTY);
        tick(1);
        expect("pl", "p invite Alice");

        // After failure/abort, re-delivering ticket2 replies FAILED and does NOT re-invite
        assert line("Alice is offline.");
        assert !party.busy();
        messages.clear();
        receive("Alice", ticket2, JOIN);
        assert messages.equals(List.of("Alice " + ticket2.message(FAILED)));
        tick(1000);
        expect();
    }

    private void lateQueuedPastDeadline() {
        // Repro: JOIN -> early invite -> manual /pl at 7s -> tick at 10s -> late QUEUED must abort, not p accept
        Ticket ticket = request();
        assert line("[MVP+] Alice has invited you to join their party!");
        now += 7_000;
        assert !party.manualCommand("pl");
        tick(3_000); // manual /pl is still active so tick returns early at t=10s (> 8s WAIT_ACK deadline)
        messages.clear();
        receive("Alice", ticket, QUEUED);
        expect();
        assert messages.equals(List.of("Alice " + ticket.message(CANCEL)));
        assert notices.getLast().contains("未收到对方确认");
        // Drain manual /pl and confirm party is idle
        line(EMPTY);
        assert !party.busy();
    }

    private void lateArrivedPastDeadline() {
        // Repro: advance 21s past 20s warp deadline, deliver late ARRIVED receipts before next tick -> must retry, not disband
        invitePair();
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        now += 21_000;
        receive("Alice", alice, ARRIVED, 1);
        receive("Bob", bob, ARRIVED, 1);
        party.tick("mini1");
        expect("pl");
        roster("Alice ● Bob ●", 3);
        expect("p warp");

        // On-time receipts received before deadline are preserved and still trigger disband even if tick fires slightly late
        var onTime = new BroadcastPartyTest();
        onTime.invitePair();
        onTime.roster("Alice ● Bob ●", 3);
        onTime.expect("p warp");
        onTime.now += 19_000;
        onTime.receive("Alice", onTime.alice, ARRIVED, 1);
        onTime.receive("Bob", onTime.bob, ARRIVED, 1);
        onTime.now += 1_500;
        onTime.party.tick("mini1");
        onTime.expect("pl");
        onTime.roster("Alice ● Bob ●", 3);
        onTime.expect("p disband");
    }

    private void guestEarlyLeaveSendsCancel() {
        // Guest leaving before arrival must notify host with CANCEL so host does not wait for timeout
        Ticket ticket = guest();
        messages.clear();
        assert line("You left the party.");
        assert !party.busy();
        assert messages.equals(List.of("Alice " + ticket.message(CANCEL)));

        // Guest arriving normally and then seeing party disbanded must NOT send CANCEL
        var normal = new BroadcastPartyTest();
        Ticket t2 = normal.guest();
        normal.receive("Alice", t2, WARP, 1);
        normal.tick(1);
        assert normal.messages.removeLast().equals("Alice " + t2.message(ARRIVED, 1));
        assert normal.line("[MVP+] Alice has disbanded the party!");
        assert !normal.party.busy();
        assert normal.messages.isEmpty();
    }

    private void invitationSpellingExpired() {
        // Named host invitation expiry
        invitePair();
        assert line("The party invitation to Alice has expired.");
        assert notices.getLast().contains("邀请或入队失败");
        roster("Alice ● Bob ●", 3);
        expect();
        assert !party.busy();

        // Unnamed host invitation expiry
        var hostUnnamed = new BroadcastPartyTest();
        hostUnnamed.invitePair();
        assert hostUnnamed.line("The party invitation has expired.");
        hostUnnamed.roster("Alice ● Bob ●", 3);
        hostUnnamed.expect();
        assert !hostUnnamed.party.busy();

        // Named guest invitation expiry in WAIT_ACK clears buffered invite
        var guestWaitAck = new BroadcastPartyTest();
        Ticket t1 = guestWaitAck.request();
        assert guestWaitAck.line("[MVP+] Alice has invited you to join their party!");
        assert guestWaitAck.line("The party invitation from [MVP+] Alice has expired.");
        guestWaitAck.receive("Alice", t1, QUEUED);
        guestWaitAck.expect();

        // Unnamed guest invitation expiry & missing invitation in WAIT_WARP
        for (String msg : List.of("The party invitation has expired.", "You don't have a pending invitation.")) {
            var guestCase = new BroadcastPartyTest();
            guestCase.guest();
            assert guestCase.line(msg) : msg;
            assert !guestCase.party.busy() : msg;
        }
    }

    private void changeLobbyNotifiesQueue() {
        // Queued applicants in the 800ms collect window must receive CLOSED on changeLobby
        receive("Alice", alice, JOIN);
        assert messages.removeLast().equals("Alice " + alice.message(QUEUED));
        party.changeLobby();
        assert !party.busy();
        assert messages.equals(List.of("Alice " + alice.message(CLOSED)));
    }

    private void backgroundOccupiedNoticeDeduplicated() {
        // Repeated background probes while in a party notify once; manual join / checkEmpty still notifies
        party.checkEmpty(() -> commands.add("publish"), true);
        expect("pl");
        roster("Alice ●", 2);
        assert notices.size() == 1 && notices.getLast().contains("已有队伍");

        party.checkEmpty(() -> commands.add("publish"), true);
        expect("pl");
        roster("Alice ●", 2);
        assert notices.size() == 1 : "duplicate background occupied notice: " + notices;

        // Manual join still reports the occupied party notice
        party.request("Bob", LOBBY);
        expect("pl");
        roster("Alice ●", 2);
        assert notices.size() == 2 && notices.getLast().contains("已有队伍");

        // Manual non-background checkEmpty (e.g. testBroadcast) also reports the notice
        party.checkEmpty(() -> commands.add("publish"));
        expect("pl");
        roster("Alice ●", 2);
        assert notices.size() == 3 && notices.getLast().contains("已有队伍");

        // Once party becomes empty, occupied deduplication resets so a future party notifies once again
        party.checkEmpty(() -> commands.add("publish"), true);
        line(EMPTY);
        expect("pl", "publish");
        party.checkEmpty(() -> commands.add("publish"), true);
        expect("pl");
        roster("Alice ●", 2);
        assert notices.size() == 4;
    }

    private void manualRosterRevokesEmptyAssumption() {
        // Host: empty check passes -> manual /pl reveals Host + Eve before first invite -> aborts & closes Alice, keeps /pl visible
        receive("Alice", alice, JOIN);
        tick(801);
        expect("pl");
        line(EMPTY);
        messages.clear();
        assert !party.manualCommand("pl");
        assert !line(BAR);
        assert !line("Party Members (2)");
        assert !line("Party Leader: [MVP++] Host ●");
        assert !line("Party Members: Eve ●");
        assert !line(BAR);
        tick(1);
        expect();
        assert !party.busy();
        assert messages.equals(List.of("Alice " + alice.message(CLOSED)));
        assert notices.getLast().contains("已有队伍");

        // Guest in WAIT_INVITE: manual /pl reveals Host + Eve -> cancels with host & ignores later invite
        var guestWaitInvite = new BroadcastPartyTest();
        Ticket gt1 = guestWaitInvite.request();
        guestWaitInvite.receive("Alice", gt1, QUEUED);
        guestWaitInvite.messages.clear();
        assert !guestWaitInvite.party.manualCommand("pl");
        assert !guestWaitInvite.line(BAR);
        assert !guestWaitInvite.line("Party Members (2)");
        assert !guestWaitInvite.line("Party Leader: [MVP++] Host ●");
        assert !guestWaitInvite.line("Party Members: Eve ●");
        assert !guestWaitInvite.line(BAR);
        assert !guestWaitInvite.party.busy();
        assert guestWaitInvite.messages.equals(List.of("Alice " + gt1.message(CANCEL)));
        assert !guestWaitInvite.line("[MVP+] Alice has invited you to join their party!");
        guestWaitInvite.expect();

        // Guest in WAIT_ACK with buffered early invite: manual /pl reveals Host + Eve -> cancels & ignores later QUEUED
        var guestWaitAck = new BroadcastPartyTest();
        Ticket gt2 = guestWaitAck.request();
        assert guestWaitAck.line("[MVP+] Alice has invited you to join their party!");
        guestWaitAck.messages.clear();
        assert !guestWaitAck.party.manualCommand("pl");
        assert !guestWaitAck.line(BAR);
        assert !guestWaitAck.line("Party Members (2)");
        assert !guestWaitAck.line("Party Leader: [MVP++] Host ●");
        assert !guestWaitAck.line("Party Members: Eve ●");
        assert !guestWaitAck.line(BAR);
        assert !guestWaitAck.party.busy();
        assert guestWaitAck.messages.equals(List.of("Alice " + gt2.message(CANCEL)));
        guestWaitAck.receive("Alice", gt2, QUEUED);
        guestWaitAck.expect();

        // Host in WAIT_ARRIVALS: manual /pl revealing an unexpected member also aborts
        var hostStranger = new BroadcastPartyTest();
        hostStranger.invitePair();
        hostStranger.roster("Alice ● Bob ●", 3);
        hostStranger.expect("p warp");
        hostStranger.messages.clear();
        assert !hostStranger.party.manualCommand("pl");
        hostStranger.roster("Alice ● Stranger ●", 3);
        assert !hostStranger.party.busy();
        assert hostStranger.messages.contains("Alice " + hostStranger.alice.message(FAILED));
        assert hostStranger.messages.contains("Bob " + hostStranger.bob.message(FAILED));
    }

    private void joinEventBeforeFirstInvite() {
        // Host: JOIN -> EMPTY -> "Eve joined the party!" before first invite -> next tick re-checks /pl instead of p invite
        receive("Alice", alice, JOIN);
        tick(801);
        expect("pl");
        line(EMPTY);
        messages.clear();
        assert !line("Eve joined the party!");
        tick(1);
        expect("pl");
        roster("Eve ●", 2);
        expect();
        assert !party.busy();
        assert messages.equals(List.of("Alice " + alice.message(CLOSED)));

        // If the re-check confirms party is empty again, host proceeds to invite Alice
        var recovered = new BroadcastPartyTest();
        recovered.receive("Alice", recovered.alice, JOIN);
        recovered.tick(801);
        recovered.expect("pl");
        recovered.line(EMPTY);
        assert !recovered.line("Eve joined the party!");
        recovered.tick(1);
        recovered.expect("pl");
        recovered.line(EMPTY);
        recovered.tick(1);
        recovered.expect("p invite Alice");

        // Guest in WAIT_INVITE joining another party cancels with host before accepting
        var guestJoined = new BroadcastPartyTest();
        Ticket gt = guestJoined.request();
        guestJoined.receive("Alice", gt, QUEUED);
        guestJoined.messages.clear();
        assert !guestJoined.line("You have joined [VIP] Eve's party!");
        assert !guestJoined.party.busy();
        assert guestJoined.messages.equals(List.of("Alice " + gt.message(CANCEL)));
        assert !guestJoined.line("[MVP+] Alice has invited you to join their party!");
        guestJoined.expect();
    }

    private void closeListingPreservesOtherListingQueue() {
        // Closing listing A aborts A's batch without closing Eve queued under listing B; Eve proceeds after empty re-check
        invitePair();
        Ticket listingB = new Ticket(id(), id());
        receive("Eve", listingB, JOIN);
        messages.clear();
        party.closeListing(LOBBY.id());
        assert messages.contains("Alice " + alice.message(CLOSED));
        assert messages.contains("Bob " + bob.message(CLOSED));
        assert !messages.contains("Eve " + listingB.message(CLOSED));
        roster("Alice ● Bob ●", 3);
        expect();
        tick(801);
        expect("pl");
        line(EMPTY);
        tick(1);
        expect("p invite Eve");

        // If host is still in a party when re-checking for listing B, Eve is closed cleanly then
        var stillOccupied = new BroadcastPartyTest();
        stillOccupied.invitePair();
        Ticket listingB2 = new Ticket(id(), id());
        stillOccupied.receive("Eve", listingB2, JOIN);
        stillOccupied.messages.clear();
        stillOccupied.party.closeListing(LOBBY.id());
        assert !stillOccupied.messages.contains("Eve " + listingB2.message(CLOSED));
        stillOccupied.roster("Alice ● Bob ●", 3);
        stillOccupied.expect();
        stillOccupied.messages.clear();
        stillOccupied.tick(801);
        stillOccupied.expect("pl");
        stillOccupied.roster("Alice ● Bob ●", 3);
        stillOccupied.expect();
        assert stillOccupied.messages.equals(List.of("Eve " + listingB2.message(CLOSED)));
        assert !stillOccupied.party.busy();
    }

    private void unrelatedMessageBetweenBarAndHeader() {
        // Unrelated chat line between opening BAR and "Party Members (2)" must pass through without invalidating /pl
        receive("Alice", alice, JOIN);
        tick(801);
        line(EMPTY);
        tick(1);
        tick(750);
        expect("pl", "p invite Alice", "pl");
        assert line(BAR);
        assert !line("Unrelated message");
        assert line("Party Members (2)");
        assert line("Party Leader: [MVP++] Host ●");
        assert line("Party Members: Alice ●");
        assert line(BAR);
        expect("p warp");

        // Header without any opening BAR must still be rejected as INVALID
        var noBar = new BroadcastPartyTest();
        noBar.receive("Alice", noBar.alice, JOIN);
        noBar.tick(801);
        noBar.line(EMPTY);
        noBar.tick(1);
        noBar.tick(750);
        noBar.expect("pl", "p invite Alice", "pl");
        assert !noBar.line("Party Members (2)");
        assert !noBar.party.busy() || noBar.notices.getLast().contains("队伍名单不完整");
        noBar.expect();
    }

    private void pendingManualListRespectsQuietUntil() {
        // Deferred manual /pl must wait for quietUntil after an auto /pl timeout
        invitePair();
        assert line(BAR);
        assert party.manualCommand("pl");
        tick(4_100);
        expect();
        assert notices.getLast().contains("查询超时");
        tick(3_999);
        expect();
        tick(1);
        expect("pl");
        assert !line(EMPTY);
        assert !party.busy();

        // Also verify quietUntil is respected after an INVALID auto /pl
        var invalidCase = new BroadcastPartyTest();
        invalidCase.invitePair();
        assert invalidCase.line(BAR);
        assert invalidCase.party.manualCommand("pl");
        assert invalidCase.line("Party Members (2)");
        assert !invalidCase.line(BAR); // incomplete roster -> INVALID sets quietUntil
        invalidCase.expect();
        invalidCase.tick(3_999);
        invalidCase.expect();
        invalidCase.tick(1);
        invalidCase.expect("pl");
        assert !invalidCase.line(EMPTY);
    }

    private void unnamedExpiredClearsBufferedInvite() {
        // Unnamed expiry in WAIT_ACK clears buffered invite so QUEUED waits for a fresh invite
        for (String msg : List.of("The party invitation has expired.", "The party invite has expired.")) {
            var scenario = new BroadcastPartyTest();
            Ticket ticket = scenario.request();
            assert scenario.line("[MVP+] Alice has invited you to join their party!");
            assert scenario.line(msg) : msg;
            scenario.receive("Alice", ticket, QUEUED);
            scenario.expect();
            assert scenario.line("[MVP+] Alice has invited you to join their party!");
            scenario.expect("p accept Alice");
        }

        // Unrelated unnamed expiry in WAIT_ACK without a buffered invite is ignored
        Ticket ticket = request();
        assert !line("The party invitation has expired.");
        assert party.busy();
        receive("Alice", ticket, QUEUED);
        expect();
    }

    private void lateCancelDuringWaitDisbandIgnored() {
        // Late CANCEL from an already-warped member during WAIT_DISBAND must not abort disband or clear Eve in queue
        invitePair();
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        receive("Alice", alice, ARRIVED, 1);
        receive("Bob", bob, ARRIVED, 1);
        tick(1);
        roster("Alice ● Bob ●", 3);
        expect("pl", "p disband");
        receive("Eve", eve, JOIN);
        messages.clear();
        receive("Alice", alice, CANCEL);
        assert messages.isEmpty() : "Unexpected messages on late CANCEL in WAIT_DISBAND: " + messages;
        assert party.busy();
        // Confirm disband completes normally and Eve is then processed
        tick(1_500);
        expect("pl");
        line(EMPTY);
        tick(1);
        expect("pl");
        line(EMPTY);
        tick(1);
        expect("p invite Eve");
    }

    private void emptyQueueInvalidatesCollectCallback() {
        // Case A: Alice cancels during Check.EMPTY, EMPTY returns, then Bob joins -> Bob gets full 800ms collect window + own /pl
        receive("Alice", alice, JOIN);
        tick(801);
        expect("pl");
        receive("Alice", alice, CANCEL);
        line(EMPTY);
        receive("Bob", bob, JOIN);
        tick(1);
        expect();
        tick(798);
        expect();
        tick(1);
        expect("pl");
        line(EMPTY);
        tick(1);
        expect("p invite Bob");

        // Case B: Alice cancels during Check.EMPTY, Bob joins before old /pl returns -> old callback does not skip Bob's 800ms window
        var beforeReturn = new BroadcastPartyTest();
        beforeReturn.receive("Alice", beforeReturn.alice, JOIN);
        beforeReturn.tick(801);
        beforeReturn.expect("pl");
        beforeReturn.receive("Alice", beforeReturn.alice, CANCEL);
        beforeReturn.now += 10;
        beforeReturn.receive("Bob", beforeReturn.bob, JOIN);
        beforeReturn.line(EMPTY);
        beforeReturn.tick(1);
        beforeReturn.expect();
        beforeReturn.tick(799);
        beforeReturn.expect("pl");
        beforeReturn.line(EMPTY);
        beforeReturn.tick(1);
        beforeReturn.expect("p invite Bob");

        // Case C: Alice cancels in INVITING before first invite, then Bob joins before next tick -> resets to IDLE for Bob's window
        var inInviting = new BroadcastPartyTest();
        inInviting.receive("Alice", inInviting.alice, JOIN);
        inInviting.tick(801);
        inInviting.expect("pl");
        inInviting.line(EMPTY);
        inInviting.receive("Alice", inInviting.alice, CANCEL);
        inInviting.receive("Bob", inInviting.bob, JOIN);
        inInviting.tick(1);
        inInviting.expect();
        inInviting.tick(799);
        inInviting.expect("pl");
        inInviting.line(EMPTY);
        inInviting.tick(1);
        inInviting.expect("p invite Bob");
    }

    private void changeLobbyPreservesInFlightQuery() {
        // changeLobby with empty batch must close queued peers without wiping an in-flight /pl query
        receive("Alice", alice, JOIN);
        tick(801);
        expect("pl");
        messages.clear();
        party.changeLobby();
        assert messages.equals(List.of("Alice " + alice.message(CLOSED)));
        assert party.busy() : "in-flight /pl must still be draining";
        party.checkEmpty(() -> commands.add("overlap"));
        expect();
        line(EMPTY);
        expect();
        assert !party.busy();
    }

    private void pendingManualListNotPreemptedDuringFooterWait() {
        // While deferred manual /pl waits on hideFooterUntil, tick must not run p invite or start a new silent /pl
        receive("Alice", alice, JOIN);
        tick(801);
        expect("pl");
        assert line(BAR);
        assert party.manualCommand("pl");
        assert line(EMPTY);
        tick(100);
        expect();
        tick(400);
        expect("pl");
        assert !line(EMPTY);
        tick(1);
        expect("p invite Alice");
    }

    private void guestCheckEmptyAbortSendsNoCancel() {
        // Failing Check.EMPTY before JOIN is ever sent must not whisper an unsolicited CANCEL to the host
        party.request("Alice", LOBBY);
        expect("pl");
        roster("Eve ●", 2);
        expect();
        assert messages.isEmpty() : "Unexpected CANCEL before JOIN: " + messages;
        assert !party.busy();

        // Leaving an old party during Check.EMPTY also sends no unsolicited CANCEL
        var leaveCase = new BroadcastPartyTest();
        leaveCase.party.request("Alice", LOBBY);
        leaveCase.expect("pl");
        assert leaveCase.line("You left the party.");
        assert leaveCase.messages.isEmpty() : "Unexpected CANCEL on LEAVE in CHECK_EMPTY: " + leaveCase.messages;
        leaveCase.line(EMPTY);
        assert !leaveCase.party.busy();
    }

    private void cancelBeforeJoinIgnored() {
        // Out-of-order CANCEL arriving before JOIN must prevent subsequent JOIN from inviting
        receive("Alice", alice, CANCEL);
        messages.clear();
        receive("Alice", alice, JOIN);
        assert messages.equals(List.of("Alice " + alice.message(CLOSED)));
        tick(801);
        expect();
        assert !party.busy();

        // A new ticket from Alice after that cancelled ticket still queues and invites normally
        Ticket fresh = new Ticket(LOBBY.id(), id());
        messages.clear();
        receive("Alice", fresh, JOIN);
        assert messages.equals(List.of("Alice " + fresh.message(QUEUED)));
        tick(801);
        line(EMPTY);
        tick(1);
        expect("pl", "p invite Alice");
    }

    private void queuedDeliveryTracking() {
        // Sync mode: QUEUED delivery failure removes matching waiting request before invite
        receive("Alice", alice, JOIN);
        party.deliveryResult("Alice", parse(alice.message(QUEUED)), false);
        tick(801);
        expect();
        assert !party.busy();

        // Async mode (awaitQueuedAck = true): waits for initial QUEUED confirmation before inviting
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        List<String> msgs = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BroadcastParty async = new BroadcastParty(() -> clock[0], cmds::add,
                (target, body) -> msgs.add(target + " " + body), notes::add, true);

        // Unconfirmed QUEUED does not enter batch; failure removes Alice cleanly
        async.receive("Alice", parse(alice.message(JOIN)), true);
        clock[0] += 801;
        async.tick("mini1");
        assert cmds.isEmpty() : "Invited before initial QUEUED confirmed: " + cmds;
        async.deliveryResult("Alice", parse(alice.message(QUEUED)), false);
        assert !async.busy();

        // Confirmed initial QUEUED survives duplicate QUEUED local failure and proceeds to invite
        Ticket t2 = new Ticket(LOBBY.id(), id());
        async.receive("Alice", parse(t2.message(JOIN)), true);
        async.deliveryResult("Alice", parse(t2.message(QUEUED)), true);
        // Duplicate JOIN triggers a second QUEUED; failing that duplicate locally must not drop Alice
        async.receive("Alice", parse(t2.message(JOIN)), true);
        async.deliveryResult("Alice", parse(t2.message(QUEUED)), false);
        clock[0] += 801;
        async.tick("mini1");
        assert cmds.equals(List.of("pl")) : cmds;
        cmds.clear();
        async.onLine(EMPTY, "Host");
        clock[0] += 1;
        async.tick("mini1");
        assert cmds.equals(List.of("p invite Alice")) : cmds;

        // Confirmed initial QUEUED also survives one server failure on duplicate QUEUED,
        // but when BOTH duplicate QUEUED replies fail on the server, Alice is dropped
        cmds.clear();
        BroadcastParty dupServer = new BroadcastParty(() -> clock[0], cmds::add, (t, b) -> { }, notes::add, true);
        Ticket tDup = new Ticket(LOBBY.id(), id());
        dupServer.receive("Alice", parse(tDup.message(JOIN)), true);
        dupServer.receive("Alice", parse(tDup.message(JOIN)), true);
        dupServer.deliveryResult("Alice", parse(tDup.message(QUEUED)), true);
        dupServer.deliveryResult("Alice", parse(tDup.message(QUEUED)), true);
        // One server failure leaves one live QUEUED -> still queued
        dupServer.serverDeliveryFailed("Alice", parse(tDup.message(QUEUED)));
        assert dupServer.busy();
        // Second server failure leaves zero live QUEUED -> dropped before invite
        dupServer.serverDeliveryFailed("Alice", parse(tDup.message(QUEUED)));
        clock[0] += 801;
        dupServer.tick("mini1");
        assert cmds.isEmpty() : cmds;
        assert !dupServer.busy();

        // Single failure on duplicate QUEUED (1 of 2) still invites Alice cleanly
        cmds.clear();
        BroadcastParty dupOneFail = new BroadcastParty(() -> clock[0], cmds::add, (t, b) -> { }, notes::add, true);
        Ticket tDup2 = new Ticket(LOBBY.id(), id());
        dupOneFail.receive("Alice", parse(tDup2.message(JOIN)), true);
        dupOneFail.receive("Alice", parse(tDup2.message(JOIN)), true);
        dupOneFail.deliveryResult("Alice", parse(tDup2.message(QUEUED)), true);
        dupOneFail.deliveryResult("Alice", parse(tDup2.message(QUEUED)), true);
        dupOneFail.serverDeliveryFailed("Alice", parse(tDup2.message(QUEUED)));
        clock[0] += 801;
        dupOneFail.tick("mini1");
        assert cmds.equals(List.of("pl")) : cmds;
        cmds.clear();
        dupOneFail.onLine(EMPTY, "Host");
        clock[0] += 1;
        dupOneFail.tick("mini1");
        assert cmds.equals(List.of("p invite Alice")) : cmds;

        // Server-side private_message_failed on a single initial QUEUED still drops Alice before invite
        cmds.clear();
        BroadcastParty serverFail = new BroadcastParty(() -> clock[0], cmds::add, (t, b) -> { }, notes::add, true);
        Ticket t3 = new Ticket(LOBBY.id(), id());
        serverFail.receive("Alice", parse(t3.message(JOIN)), true);
        serverFail.deliveryResult("Alice", parse(t3.message(QUEUED)), true);
        serverFail.serverDeliveryFailed("Alice", parse(t3.message(QUEUED)));
        clock[0] += 801;
        serverFail.tick("mini1");
        assert cmds.isEmpty() : cmds;
        assert !serverFail.busy();
    }

    private void manualListBlocksAcceptUntilComplete() {
        // Case A: guest in WAIT_INVITE has an in-flight manual /pl showing Host+Eve -> invite arriving before footer BAR must NOT accept
        Ticket gt1 = request();
        receive("Alice", gt1, QUEUED);
        messages.clear();
        assert !party.manualCommand("pl");
        assert !line(BAR);
        assert !line("Party Members (2)");
        assert !line("Party Leader: [MVP++] Host ●");
        assert !line("Party Members: Eve ●");
        assert line("[MVP+] Alice has invited you to join their party!");
        expect(); // must wait for manual /pl footer BAR
        assert !line(BAR);
        expect();
        assert !party.busy();
        assert messages.equals(List.of("Alice " + gt1.message(CANCEL)));
        assert notices.getLast().contains("已有队伍");

        // Case B: guest in WAIT_ACK with buffered invite + in-flight manual /pl -> QUEUED before footer BAR must NOT accept
        var waitAck = new BroadcastPartyTest();
        Ticket gt2 = waitAck.request();
        assert waitAck.line("[MVP+] Alice has invited you to join their party!");
        waitAck.messages.clear();
        assert !waitAck.party.manualCommand("pl");
        assert !waitAck.line(BAR);
        assert !waitAck.line("Party Members (2)");
        assert !waitAck.line("Party Leader: [MVP++] Host ●");
        assert !waitAck.line("Party Members: Eve ●");
        waitAck.receive("Alice", gt2, QUEUED);
        waitAck.expect();
        assert !waitAck.line(BAR);
        waitAck.expect();
        assert !waitAck.party.busy();
        assert waitAck.messages.equals(List.of("Alice " + gt2.message(CANCEL)));

        // Case C: manual /pl explicitly returns EMPTY while invite is buffered -> accepts immediately
        var emptyManual = new BroadcastPartyTest();
        Ticket gt3 = emptyManual.request();
        emptyManual.receive("Alice", gt3, QUEUED);
        assert !emptyManual.party.manualCommand("pl");
        assert !emptyManual.line(BAR);
        assert emptyManual.line("[MVP+] Alice has invited you to join their party!");
        emptyManual.expect();
        assert !emptyManual.line(EMPTY);
        emptyManual.expect("p accept Alice");

        // Case D: manual /pl returns INVALID while invite is buffered -> does NOT accept
        var invalidManual = new BroadcastPartyTest();
        Ticket gt4 = invalidManual.request();
        invalidManual.receive("Alice", gt4, QUEUED);
        assert !invalidManual.party.manualCommand("pl");
        assert !invalidManual.line(BAR);
        assert invalidManual.line("[MVP+] Alice has invited you to join their party!");
        assert !invalidManual.line("Party Members (2)");
        assert !invalidManual.line(BAR);
        invalidManual.expect();
    }

    private void joinedOtherMidBatchStopsNextInvite() {
        // After inviting Alice (batch non-empty), "You joined Eve's party!" must abort before inviting Bob
        receive("Alice", alice, JOIN);
        receive("Bob", bob, JOIN);
        tick(801);
        line(EMPTY);
        tick(1);
        expect("pl", "p invite Alice");
        messages.clear();
        assert !line("You joined Eve's party!");
        tick(750);
        expect();
        assert !party.busy();
        assert messages.contains("Alice " + alice.message(FAILED));
        assert messages.contains("Bob " + bob.message(CLOSED));
    }

    private void lateServerQueuedFailureAfterInviteAbortsPolling() {
        // Single applicant moves from queue -> batch (p invite Alice), then unique QUEUED fails on server before Alice joins
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        List<String> msgs = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BroadcastParty async = new BroadcastParty(() -> clock[0], cmds::add,
                (target, body) -> msgs.add(target + " " + body), notes::add, true);

        async.receive("Alice", parse(alice.message(JOIN)), true);
        async.deliveryResult("Alice", parse(alice.message(QUEUED)), true);
        clock[0] += 801;
        async.tick("mini1");
        async.onLine(EMPTY, "Host");
        clock[0] += 1;
        async.tick("mini1");
        assert cmds.equals(List.of("pl", "p invite Alice")) : cmds;
        cmds.clear();
        msgs.clear();

        // Late server failure for the unique QUEUED aborts instead of endlessly polling /pl
        async.serverDeliveryFailed("Alice", parse(alice.message(QUEUED)));
        assert !async.busy();
        assert msgs.equals(List.of("Alice " + alice.message(FAILED)));
        assert notes.getLast().contains("投递失败");
        clock[0] += 750;
        async.tick("mini1");
        clock[0] += 2_100;
        async.tick("mini1");
        assert cmds.isEmpty() : "Continued polling after unique QUEUED server failure: " + cmds;

        // If Alice already joined the party before a late failure arrives, do NOT abort
        cmds.clear();
        msgs.clear();
        BroadcastParty alreadyJoined = new BroadcastParty(() -> clock[0], cmds::add,
                (target, body) -> msgs.add(target + " " + body), notes::add, true);
        Ticket t2 = new Ticket(LOBBY.id(), id());
        alreadyJoined.receive("Alice", parse(t2.message(JOIN)), true);
        alreadyJoined.deliveryResult("Alice", parse(t2.message(QUEUED)), true);
        clock[0] += 801;
        alreadyJoined.tick("mini1");
        alreadyJoined.onLine(EMPTY, "Host");
        clock[0] += 1;
        alreadyJoined.tick("mini1");
        assert alreadyJoined.onLine("Alice joined the party!", "Host");
        alreadyJoined.serverDeliveryFailed("Alice", parse(t2.message(QUEUED)));
        assert alreadyJoined.busy();
    }

    private void incompleteManualHeaderRevokesEmpty() {
        // Guest: manual /pl with non-empty header missing member line -> INVALID revokes empty assumption; later invite must NOT p accept
        Ticket gt = request();
        receive("Alice", gt, QUEUED);
        messages.clear();
        assert !party.manualCommand("pl");
        assert !line(BAR);
        assert !line("Party Members (2)");
        assert !line("Party Leader: [MVP++] Host ●");
        assert !line(BAR);
        assert messages.equals(List.of("Alice " + gt.message(CANCEL)));
        assert !line("[MVP+] Alice has invited you to join their party!");
        expect();

        // Host (awaitQueuedAck = true): incomplete non-empty manual /pl before first invite -> after quietUntil must re-check /pl, not p invite
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        List<String> msgs = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BroadcastParty host = new BroadcastParty(() -> clock[0], cmds::add,
                (target, body) -> msgs.add(target + " " + body), notes::add, true);
        host.receive("Alice", parse(alice.message(JOIN)), true);
        host.deliveryResult("Alice", parse(alice.message(QUEUED)), true);
        clock[0] += 801;
        host.tick("mini1");
        assert cmds.equals(List.of("pl")) : cmds;
        cmds.clear();
        assert host.onLine(EMPTY, "Host");
        msgs.clear();
        assert !host.manualCommand("pl");
        assert !host.onLine(BAR, "Host");
        assert !host.onLine("Party Members (2)", "Host");
        assert !host.onLine("Party Leader: [MVP++] Host ●", "Host");
        assert !host.onLine(BAR, "Host");
        clock[0] += 4_001;
        host.tick("mini1");
        assert cmds.equals(List.of("pl")) : "Expected fresh /pl re-check, got: " + cmds;
        cmds.clear();
        assert host.onLine(EMPTY, "Host");
        clock[0] += 1;
        host.tick("mini1");
        assert cmds.equals(List.of("p invite Alice")) : cmds;

        // Timeout variant: manual /pl reads non-empty header and times out at 4.1s -> also revokes empty assumption
        cmds.clear();
        BroadcastParty hostTimeout = new BroadcastParty(() -> clock[0], cmds::add,
                (target, body) -> msgs.add(target + " " + body), notes::add, true);
        Ticket t2 = new Ticket(LOBBY.id(), id());
        hostTimeout.receive("Alice", parse(t2.message(JOIN)), true);
        hostTimeout.deliveryResult("Alice", parse(t2.message(QUEUED)), true);
        clock[0] += 801;
        hostTimeout.tick("mini1");
        cmds.clear();
        assert hostTimeout.onLine(EMPTY, "Host");
        assert !hostTimeout.manualCommand("pl");
        assert !hostTimeout.onLine(BAR, "Host");
        assert !hostTimeout.onLine("Party Members (2)", "Host");
        assert !hostTimeout.onLine("Party Leader: [MVP++] Host ●", "Host");
        clock[0] += 4_100;
        hostTimeout.tick("mini1");
        assert cmds.isEmpty() : cmds;
        clock[0] += 4_001;
        hostTimeout.tick("mini1");
        assert cmds.equals(List.of("pl")) : "Expected /pl after header timeout, got: " + cmds;
    }

    private void manualRosterMarksBatchMemberJoined() {
        // Complete manual /pl confirming Alice joined must mark joined=true even without "Alice joined the party!" chat line
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        List<String> msgs = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BroadcastParty host = new BroadcastParty(() -> clock[0], cmds::add,
                (target, body) -> msgs.add(target + " " + body), notes::add, true);

        host.receive("Alice", parse(alice.message(JOIN)), true);
        host.deliveryResult("Alice", parse(alice.message(QUEUED)), true);
        clock[0] += 801;
        host.tick("mini1");
        host.onLine(EMPTY, "Host");
        clock[0] += 1;
        host.tick("mini1");
        assert cmds.equals(List.of("pl", "p invite Alice")) : cmds;
        cmds.clear();
        msgs.clear();

        // Manual /pl shows Host + Alice before next auto /pl
        assert !host.manualCommand("pl");
        assert !host.onLine(BAR, "Host");
        assert !host.onLine("Party Members (2)", "Host");
        assert !host.onLine("Party Leader: [MVP++] Host ●", "Host");
        assert !host.onLine("Party Members: Alice ●", "Host");
        assert !host.onLine(BAR, "Host");

        // Late server failure for unique QUEUED must NOT abort because manual /pl confirmed Alice already joined
        host.serverDeliveryFailed("Alice", parse(alice.message(QUEUED)));
        assert msgs.isEmpty() : "Unexpected FAILED after manual /pl confirmed join: " + msgs;
        assert host.busy();
        clock[0] += 750;
        host.tick("mini1");
        assert cmds.equals(List.of("pl")) : cmds;
        cmds.clear();
        host.onLine(BAR, "Host");
        host.onLine("Party Members (2)", "Host");
        host.onLine("Party Leader: [MVP++] Host ●", "Host");
        host.onLine("Party Members: Alice ●", "Host");
        host.onLine(BAR, "Host");
        assert cmds.equals(List.of("p warp")) : cmds;
    }

    private void activeCancelPreservesOtherListingQueue() {
        // Alice cancels while in listing A's batch; Eve queued under listing B must NOT receive CLOSED and re-checks empty party
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        List<String> msgs = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BroadcastParty host = new BroadcastParty(() -> clock[0], cmds::add,
                (target, body) -> msgs.add(target + " " + body), notes::add, true);

        host.receive("Alice", parse(alice.message(JOIN)), true);
        host.deliveryResult("Alice", parse(alice.message(QUEUED)), true);
        clock[0] += 801;
        host.tick("mini1");
        host.onLine(EMPTY, "Host");
        clock[0] += 1;
        host.tick("mini1");
        assert cmds.equals(List.of("pl", "p invite Alice")) : cmds;
        cmds.clear();

        Ticket listingB = new Ticket(id(), id());
        host.receive("Eve", parse(listingB.message(JOIN)), true);
        host.deliveryResult("Eve", parse(listingB.message(QUEUED)), true);
        msgs.clear();

        host.receive("Alice", parse(alice.message(CANCEL)), true);
        assert msgs.contains("Alice " + alice.message(FAILED)) : msgs;
        assert !msgs.contains("Eve " + listingB.message(CLOSED)) : "Cancelled unrelated listing B request: " + msgs;

        // Eve waits her collect window, re-verifies empty party, and gets invited
        clock[0] += 801;
        host.tick("mini1");
        assert cmds.equals(List.of("pl")) : cmds;
        cmds.clear();
        host.onLine(EMPTY, "Host");
        clock[0] += 1;
        host.tick("mini1");
        assert cmds.equals(List.of("p invite Eve")) : cmds;
    }

    private void secondManualListClearsPendingDeferredPl() {
        // Deferred manual /pl from swallowed silent query must be satisfied when user manually runs /pl again before hideFooterUntil
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BroadcastParty host = new BroadcastParty(() -> clock[0], cmds::add, (t, b) -> { }, notes::add, true);

        host.checkEmpty(() -> cmds.add("publish"));
        assert cmds.equals(List.of("pl")) : cmds;
        cmds.clear();
        assert host.onLine(BAR, "Host");
        assert host.manualCommand("pl"); // deferred -> pendingManualList = true
        assert host.onLine(EMPTY, "Host");
        assert cmds.equals(List.of("publish")) : cmds;
        cmds.clear();

        // 100ms later (before 500ms hideFooterUntil), user runs /pl again -> allowed through and returns visible EMPTY
        clock[0] += 100;
        assert !host.manualCommand("pl");
        assert !host.onLine(EMPTY, "Host");
        // 401ms later (past hideFooterUntil), no extra redundant /pl is issued
        clock[0] += 401;
        host.tick("mini1");
        assert cmds.isEmpty() : "Unexpected duplicate /pl after manual /pl already ran: " + cmds;
        assert !host.busy();
    }

    private void idleManualListDoesNotSwallowNextCommand() {
        // Idle manual /pl and consecutive /party list are both allowed through, while blocking overlapping auto checks until drained
        assert !party.busy();
        assert !party.manualCommand("pl");
        assert !party.manualCommand("party list");
        // Clicking join before manual /pl responses arrive must not send an overlapping /pl or steal the first EMPTY response
        party.request("Alice", LOBBY);
        expect();
        assert !line(EMPTY);
        assert messages.isEmpty() : "First manual EMPTY must not trigger JOIN: " + messages;
        assert party.busy() : "Second manual /pl response still in flight";
        assert !line(EMPTY);
        assert !party.busy();

        // Single idle manual /pl followed by join click waits until drained; subsequent join sees real Host+Eve roster
        var single = new BroadcastPartyTest();
        assert !single.party.manualCommand("pl");
        single.party.request("Alice", LOBBY);
        single.expect();
        assert !single.line(EMPTY);
        assert single.messages.isEmpty();
        assert !single.party.busy();
        single.party.request("Alice", LOBBY);
        single.expect("pl");
        single.roster("Eve ●", 2);
        assert single.messages.isEmpty();
        assert !single.party.busy();
    }

    private void joinedOtherDuringCheckEmptyDiscardsStaleResult() {
        // Host: JOIN -> /pl -> "You have joined [VIP] Eve's party!" -> stale EMPTY must NOT authorize p invite Alice
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        List<String> msgs = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BroadcastParty host = new BroadcastParty(() -> clock[0], cmds::add,
                (t, b) -> msgs.add(t + " " + b), notes::add, true);

        host.receive("Alice", parse(alice.message(JOIN)), true);
        host.deliveryResult("Alice", parse(alice.message(QUEUED)), true);
        clock[0] += 801;
        host.tick("mini1");
        assert cmds.equals(List.of("pl")) : cmds;
        cmds.clear();
        assert !host.onLine("You have joined [VIP] Eve's party!", "Host");
        // Stale EMPTY from the earlier /pl is drained silently and ignored
        assert host.onLine(EMPTY, "Host");
        clock[0] += 1;
        host.tick("mini1");
        assert cmds.equals(List.of("pl")) : "Expected fresh /pl re-check, got: " + cmds;
        cmds.clear();
        msgs.clear();
        host.onLine(BAR, "Host");
        host.onLine("Party Members (2)", "Host");
        host.onLine("Party Leader: [VIP] Eve ●", "Host");
        host.onLine("Party Members: Host ●", "Host");
        host.onLine(BAR, "Host");
        assert msgs.equals(List.of("Alice " + alice.message(CLOSED))) : msgs;
        assert !host.busy();

        // Guest: request -> /pl -> "You have joined [VIP] Eve's party!" -> cancels cleanly without sending JOIN or CANCEL
        party.request("Alice", LOBBY);
        expect("pl");
        messages.clear();
        assert !line("You have joined [VIP] Eve's party!");
        assert line(EMPTY);
        assert messages.isEmpty() : messages;
        assert !party.busy();
    }

    private void rejectedJoinTicketsRemembered() {
        // Duplicate player ticket B gets FAILED; after A cancels, replaying B must still reply FAILED, while new ticket C queues
        Ticket ticketA = new Ticket(LOBBY.id(), id());
        Ticket ticketB = new Ticket(LOBBY.id(), id());
        Ticket ticketC = new Ticket(LOBBY.id(), id());
        receive("Alice", ticketA, JOIN);
        assert messages.removeLast().equals("Alice " + ticketA.message(QUEUED));
        receive("Alice", ticketB, JOIN);
        assert messages.removeLast().equals("Alice " + ticketB.message(FAILED));
        receive("Alice", ticketA, CANCEL);
        messages.clear();
        receive("Alice", ticketB, JOIN);
        assert messages.equals(List.of("Alice " + ticketB.message(FAILED))) : messages;
        tick(801);
        expect();
        assert !party.busy();

        messages.clear();
        receive("Alice", ticketC, JOIN);
        assert messages.equals(List.of("Alice " + ticketC.message(QUEUED)));

        // Full queue ticket gets FULL; once space frees up, replaying same ticket still gets FULL, while fresh ticket queues
        var fullCase = new BroadcastPartyTest();
        Ticket first = new Ticket(LOBBY.id(), id());
        fullCase.receive("User0", first, JOIN);
        for (int i = 1; i < 16; i++) {
            fullCase.receive("User" + i, new Ticket(LOBBY.id(), id()), JOIN);
        }
        fullCase.receive("Eve", fullCase.eve, JOIN);
        assert fullCase.messages.getLast().equals("Eve " + fullCase.eve.message(FULL));
        fullCase.receive("User0", first, CANCEL);
        fullCase.messages.clear();
        fullCase.receive("Eve", fullCase.eve, JOIN);
        assert fullCase.messages.equals(List.of("Eve " + fullCase.eve.message(FULL))) : fullCase.messages;
        Ticket eveFresh = new Ticket(LOBBY.id(), id());
        fullCase.messages.clear();
        fullCase.receive("Eve", eveFresh, JOIN);
        assert fullCase.messages.equals(List.of("Eve " + eveFresh.message(QUEUED)));
    }

    private void targetedInviteFailurePreservesOtherListingQueue() {
        // Alice (listing A) is offline during invite; Eve (listing B) stays queued and gets invited after empty re-check
        long[] clock = {1L};
        List<String> cmds = new ArrayList<>();
        List<String> msgs = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        BroadcastParty host = new BroadcastParty(() -> clock[0], cmds::add,
                (t, b) -> msgs.add(t + " " + b), notes::add, true);

        host.receive("Alice", parse(alice.message(JOIN)), true);
        host.deliveryResult("Alice", parse(alice.message(QUEUED)), true);
        clock[0] += 801;
        host.tick("mini1");
        host.onLine(EMPTY, "Host");
        clock[0] += 1;
        host.tick("mini1");
        assert cmds.equals(List.of("pl", "p invite Alice")) : cmds;
        cmds.clear();

        Ticket listingB = new Ticket(id(), id());
        host.receive("Eve", parse(listingB.message(JOIN)), true);
        host.deliveryResult("Eve", parse(listingB.message(QUEUED)), true);
        msgs.clear();

        assert host.onLine("Alice is offline!", "Host");
        assert msgs.contains("Alice " + alice.message(FAILED)) : msgs;
        assert !msgs.contains("Eve " + listingB.message(CLOSED)) : "Cleared unrelated listing B queue: " + msgs;

        clock[0] += 801;
        host.tick("mini1");
        assert cmds.equals(List.of("pl")) : cmds;
        cmds.clear();
        host.onLine(EMPTY, "Host");
        clock[0] += 1;
        host.tick("mini1");
        assert cmds.equals(List.of("p invite Eve")) : cmds;
    }

    private void manualListTimeoutWithBufferedInviteAbortsCleanly() {
        // Guest in WAIT_INVITE receives Alice's invite during a manual /pl that times out with no reply -> cancels cleanly instead of hanging
        Ticket gt = request();
        receive("Alice", gt, QUEUED);
        messages.clear();
        assert !party.manualCommand("pl");
        assert line("[MVP+] Alice has invited you to join their party!");
        expect();
        tick(4_100);
        expect();
        assert messages.equals(List.of("Alice " + gt.message(CANCEL))) : messages;
        assert notices.getLast().contains("查询超时") : notices;
        tick(4_001);
        assert !party.busy();
    }

    private void guestJoinedOtherPartyCancelsWarp() {
        // Case A: guest in WAIT_WARP joins Eve's party -> cancels Alice's request and ignores later WARP
        Ticket gt1 = guest();
        messages.clear();
        assert !line("You have joined [VIP] Eve's party!");
        assert !party.busy();
        assert messages.equals(List.of("Alice " + gt1.message(CANCEL))) : messages;
        messages.clear();
        receive("Alice", gt1, WARP, 1);
        tick(1);
        assert messages.isEmpty() : "Unexpected ARRIVED after joining Eve's party: " + messages;

        // Case B: manual /pl in WAIT_WARP shows complete roster (Host + Eve) excluding Alice -> cancels and ignores WARP
        var manualCase = new BroadcastPartyTest();
        Ticket gt2 = manualCase.guest();
        manualCase.messages.clear();
        assert !manualCase.party.manualCommand("pl");
        assert !manualCase.line(BAR);
        assert !manualCase.line("Party Members (2)");
        assert !manualCase.line("Party Leader: [MVP++] Host ●");
        assert !manualCase.line("Party Members: Eve ●");
        assert !manualCase.line(BAR);
        assert !manualCase.party.busy();
        assert manualCase.messages.equals(List.of("Alice " + gt2.message(CANCEL))) : manualCase.messages;
        manualCase.messages.clear();
        manualCase.receive("Alice", gt2, WARP, 1);
        manualCase.tick(1);
        assert manualCase.messages.isEmpty() : manualCase.messages;

        // Case C: joining Alice's own party + manual /pl containing Alice + lobby transfer still reports ARRIVED
        var normalCase = new BroadcastPartyTest();
        Ticket gt3 = normalCase.guest();
        normalCase.messages.clear();
        assert !normalCase.line("You have joined [MVP+] Alice's party!");
        assert normalCase.party.busy();
        assert !normalCase.party.manualCommand("pl");
        assert !normalCase.line(BAR);
        assert !normalCase.line("Party Members (2)");
        assert !normalCase.line("Party Leader: [MVP+] Alice ●");
        assert !normalCase.line("Party Members: Host ●");
        assert !normalCase.line(BAR);
        normalCase.party.changeLobby();
        normalCase.receive("Alice", gt3, WARP, 1);
        normalCase.tick(1);
        assert normalCase.messages.equals(List.of("Alice " + gt3.message(ARRIVED, 1))) : normalCase.messages;
    }

    public static void main(String[] args) {
        if (!BroadcastPartyTest.class.desiredAssertionStatus()) throw new AssertionError("Assertions required");
        new BroadcastPartyTest().protocol();
        new BroadcastPartyTest().emptyGate();
        new BroadcastPartyTest().guestArrival();
        new BroadcastPartyTest().guestTransfers();
        new BroadcastPartyTest().guestQueueTimeout();
        new BroadcastPartyTest().guestRetry(true);
        new BroadcastPartyTest().guestRetry(false);
        new BroadcastPartyTest().guestAbort();
        new BroadcastPartyTest().host();
        new BroadcastPartyTest().retry(false);
        new BroadcastPartyTest().retry(true);
        new BroadcastPartyTest().roundTrip();
        new BroadcastPartyTest().noArrival();
        new BroadcastPartyTest().staleQuery();
        new BroadcastPartyTest().invalidRoster();
        new BroadcastPartyTest().manualChecks();
        new BroadcastPartyTest().queueBounds();
        new BroadcastPartyTest().warpFilterSuccess();
        new BroadcastPartyTest().warpStranger();
        new BroadcastPartyTest().warpFailureHost();
        new BroadcastPartyTest().warpFailureGuest();
        new BroadcastPartyTest().closeListingAbortsBatch();
        new BroadcastPartyTest().earlyInviteBeforeQueued();
        new BroadcastPartyTest().unrelatedInviteFailureIgnored();
        new BroadcastPartyTest().manualListMidSilentQuery();
        new BroadcastPartyTest().duplicateJoinAfterCompletion();
        new BroadcastPartyTest().lateQueuedPastDeadline();
        new BroadcastPartyTest().lateArrivedPastDeadline();
        new BroadcastPartyTest().guestEarlyLeaveSendsCancel();
        new BroadcastPartyTest().invitationSpellingExpired();
        new BroadcastPartyTest().changeLobbyNotifiesQueue();
        new BroadcastPartyTest().backgroundOccupiedNoticeDeduplicated();
        new BroadcastPartyTest().manualRosterRevokesEmptyAssumption();
        new BroadcastPartyTest().joinEventBeforeFirstInvite();
        new BroadcastPartyTest().closeListingPreservesOtherListingQueue();
        new BroadcastPartyTest().unrelatedMessageBetweenBarAndHeader();
        new BroadcastPartyTest().pendingManualListRespectsQuietUntil();
        new BroadcastPartyTest().unnamedExpiredClearsBufferedInvite();
        new BroadcastPartyTest().lateCancelDuringWaitDisbandIgnored();
        new BroadcastPartyTest().emptyQueueInvalidatesCollectCallback();
        new BroadcastPartyTest().changeLobbyPreservesInFlightQuery();
        new BroadcastPartyTest().pendingManualListNotPreemptedDuringFooterWait();
        new BroadcastPartyTest().guestCheckEmptyAbortSendsNoCancel();
        new BroadcastPartyTest().cancelBeforeJoinIgnored();
        new BroadcastPartyTest().queuedDeliveryTracking();
        new BroadcastPartyTest().manualListBlocksAcceptUntilComplete();
        new BroadcastPartyTest().joinedOtherMidBatchStopsNextInvite();
        new BroadcastPartyTest().lateServerQueuedFailureAfterInviteAbortsPolling();
        new BroadcastPartyTest().incompleteManualHeaderRevokesEmpty();
        new BroadcastPartyTest().manualRosterMarksBatchMemberJoined();
        new BroadcastPartyTest().activeCancelPreservesOtherListingQueue();
        new BroadcastPartyTest().secondManualListClearsPendingDeferredPl();
        new BroadcastPartyTest().idleManualListDoesNotSwallowNextCommand();
        new BroadcastPartyTest().joinedOtherDuringCheckEmptyDiscardsStaleResult();
        new BroadcastPartyTest().rejectedJoinTicketsRemembered();
        new BroadcastPartyTest().targetedInviteFailurePreservesOtherListingQueue();
        new BroadcastPartyTest().manualListTimeoutWithBufferedInviteAbortsCleanly();
        new BroadcastPartyTest().guestJoinedOtherPartyCancelsWarp();
        System.out.println("BroadcastParty checks passed");
    }
}
