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
        receive("Alice", alice, JOIN);
        receive("ALICE", alice, JOIN);
        receive("Bob", bob, JOIN);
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
        invitePair();
        messages.clear();
        roster("Alice ● Bob ●", 3);
        expect("p warp");
        assert messages.contains("Alice " + alice.message(WARP, 1));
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
        invitePair();
        roster("Alice ● Stranger ●", 3);
        expect();
        invitePair();
        roster("Alice ● Bob ●", 3);
        receive("Alice", alice, ARRIVED, 1);
        receive("Bob", bob, ARRIVED, 1);
        tick(1);
        roster("Alice ● Bob ● Stranger ●", 4);
        expect("p warp", "pl");
        invitePair();
        roster("Alice ● Bob ●", 4);
        tick(5000);
        expect();
        invitePair();
        line(BAR);
        line("Party Members (3)");
        line("Party Leader: Host ●");
        line("Party Members: Alice ● Bob ●");
        line("Stranger joined the party.");
        line(BAR);
        expect();
    }

    private void manualChecks() {
        invitePair();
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
        invitePair();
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

    private void protocol() {
        String body = "[TEST] Hub @ mini1";
        assert listing(body) == null;
        assert listing(body + " #" + LOBBY.id()) == null : "legacy unnumbered protocol";
        String tagged = tag(body, LOBBY.id());
        assert listing(tagged.replace("§8", "")).equals(LOBBY);
        assert display(tagged).equals(body);
        assert listing("[VOLCANO] CATACLYSMIC @ mini2 | 30s #KW2-" + LOBBY.id()).server().equals("mini2");
        assert listing("[TEST] closed @ mini1 #KW2-" + LOBBY.id()).closed();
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
        System.out.println("BroadcastParty checks passed");
    }
}
