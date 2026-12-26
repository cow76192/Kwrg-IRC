package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.util.skyblock.HypixelText;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

import static me.cookie.kwrg.irc.manager.BroadcastProtocol.*;
import static me.cookie.kwrg.irc.manager.BroadcastProtocol.Action.*;
import static me.cookie.kwrg.irc.manager.PartyListQuery.PLAYER;

/** Client thread only. A guest request and a hosted batch share one party lock. */
final class BroadcastParty {
    private enum Phase {
        IDLE, CHECK_EMPTY, WAIT_ACK, WAIT_INVITE, WAIT_WARP, GUEST_ARRIVED,
        INVITING, WAIT_MEMBERS, WAIT_ARRIVALS, WAIT_DISBAND
    }

    private enum Check { MANUAL, EMPTY, MEMBERS, RETRY_WARP, DISBAND, CONFIRM_DISBAND }

    private static final Pattern LIST = Pattern.compile("(?i)/?(?:pl|(?:p|party)\\s+(?:list|l))");
    private static final Pattern MUTATION = Pattern.compile("(?i)/?(?:p|party)\\s+(?!chat(?:\\s|$)).+");
    private static final Pattern INVITE = Pattern.compile("(?i)" + PLAYER + " has invited you to join (?:their|the) party[!.]?.*");
    private static final Pattern INVITED = Pattern.compile("(?i)(?:You|" + PLAYER + ") (?:have |has )?invited " + PLAYER + " to (?:join )?(?:the |your )?party[!.]?.*");
    private static final Pattern JOINED = Pattern.compile("(?i)" + PLAYER + " (?:has )?joined the party[!.]?");
    private static final Pattern JOINED_OTHER = Pattern.compile("(?i)You (?:have )?joined " + PLAYER + "'s party[!.]?");
    private static final Pattern DISBANDED = Pattern.compile("(?i)(?:You (?:have )?disbanded the party|" + PLAYER + " has disbanded the party|The party was disbanded.*)[!.]?");
    private static final Pattern LEAVE = Pattern.compile("(?i)You (?:left the party|(?:have been|were) (?:kicked|removed) from the party).*");
    private static final Pattern CHANGE = Pattern.compile("(?i)(?:The party was transferred to .*|" + PLAYER + " (?:has left|has been removed from|was kicked from) the party.*)");
    private static final Pattern PEER_INVITE_FAILED = Pattern.compile("(?i)" + PLAYER + " (?:is already in a party|has declined .*|is not online|is offline).*");
    private static final Pattern NAMED_INVITE_EXPIRED = Pattern.compile("(?i)(?:The )?(?:party )?invit(?:e|ation) (?:to|from) " + PLAYER + "(?:\\s+.*)?(?:has )?expired.*");
    private static final Pattern UNNAMED_INVITE_EXPIRED = Pattern.compile("(?i)(?:The )?(?:party )?invit(?:e|ation) (?:has )?expired.*");
    private static final Pattern HOST_NAMED_INVITE_FAILED = Pattern.compile("(?i)(?:You cannot invite (?!that\\b|yourself\\b)" + PLAYER + "\\b.*|Couldn't find a player with that name:\\s*'?" + PLAYER + "'?\\b.*)");
    private static final Pattern HOST_UNNAMED_INVITE_FAILED = Pattern.compile("(?i)(?:Couldn't find a player with that name[!.]?|You cannot invite (?:that player|yourself).*|You are already in a party.*|(?:The )?party is full[!.]?)");
    private static final Pattern GUEST_UNNAMED_INVITE_FAILED = Pattern.compile("(?i)(?:You cannot join .*|You are already in a party.*|You (?:do not|don't) have (?:a pending |an )?invit(?:e|ation).*|(?:The )?party is full[!.]?)");
    private static final Pattern TRAILING_BAR = Pattern.compile("\\s*-{3,}$");
    private static final Pattern WARP_HEADER = Pattern.compile("(?i)SkyBlock Party Warp \\((\\d{1,3}) players?\\)");
    private static final Pattern WARP_OK = Pattern.compile("(?i)[✔✓]\\s*" + PLAYER + "\\s+warped to your server\\.?");
    private static final Pattern WARP_ALREADY = Pattern.compile("(?i)[✮★✦✭✯]\\s*" + PLAYER + "\\s+is (?:already )?on your server\\.?");
    private static final Pattern WARP_FAILED_ENTRY = Pattern.compile("(?i)(?:[✖✘✗✕×⚠]\\s*" + PLAYER + "\\b.+|(?:couldn't|could not|cannot|can't|failed to) warp\\s+" + PLAYER + "\\b.*|" + PLAYER + "\\s+(?:wasn't|was not|couldn't|could not|cannot|can't|failed to|is not|isn't|is offline|didn't)\\b.*)");
    private static final Pattern WARP_NOTICE = Pattern.compile("(?i)(?:Warping your party to your server.*|You summoned your party to your server[.!]?)");
    private static final Pattern HOST_WARP_FAILED = Pattern.compile("(?i)(?:You (?:cannot|can't|are not allowed to) warp.*|You must wait .* before warping.*|Please wait .* before warping.*|(?:Cannot|Couldn't|Could not|Failed to) warp.*|(?:There are no players|You (?:don't|do not) have anyone|You have no players) in your party to warp.*|You must be the Party Leader.*|Only the party leader can warp.*|You are not (?:currently )?in a party[.!]?|Some players were not warped.*|(?:This|The) server (?:is full|you are trying to warp to is full).*|There was a problem when talking to the SkyBlock service.*)");
    private static final Pattern GUEST_WARP_FAILED = Pattern.compile("(?i)(?:Oops!? You are not on SkyBlock so we (?:couldn't|could not) warp you.*|(?:Couldn't|Could not|Failed to) warp you.*|You were kicked while joining that server.*|A kick occurred in your connection.*|(?:This|The) server is full[.!]?|You (?:cannot join|are not allowed (?:on|to join)) (?:that|this) server.*|There was a problem when talking to the SkyBlock service.*)");
    private static final long REQUEST_TTL = 90_000;
    private static final long INVITE_TTL = 60_000;
    private static final long HANDLED_TTL = REQUEST_TTL;
    private static final int MAX_HANDLED = 256;
    private static final long RECENT_WARP_TTL = 5_000;
    private static final long WARP_BOX_TTL = 1_000;
    private static final int BATCH_SIZE = 2;

    private static final class Request {
        final String player;
        final Ticket ticket;
        final long expires;
        int liveQueued;
        int writtenQueued;
        boolean joined;

        Request(String player, Ticket ticket, long expires) {
            this.player = player;
            this.ticket = ticket;
            this.expires = expires;
        }
    }
    private record HandledKey(String player, Ticket ticket) {}
    private record Handled(Action action, long expires) {}
    private static final class WarpBox {
        final Set<String> players;
        final long until;
        int remaining;

        WarpBox(Set<String> players, int remaining, long until) {
            this.players = players;
            this.remaining = remaining;
            this.until = until;
        }
    }
    private final LongSupplier clock;
    private final Consumer<String> send;
    private final BiConsumer<String, String> whisper;
    private final Consumer<String> notice;
    private final boolean awaitQueuedAck;
    private final Map<String, Request> queue = new LinkedHashMap<>();
    private final Map<String, Request> batch = new LinkedHashMap<>();
    private final Map<HandledKey, Handled> handled = new LinkedHashMap<>();
    private final Set<String> arrived = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private Phase phase = Phase.IDLE;
    private long deadline;
    private long nextAction;
    private long collectUntil;
    private long queueGeneration;
    private long pendingInviteUntil;
    private boolean sending;
    private Runnable whenEmpty;
    private boolean dedupeOccupiedNotice;
    private boolean occupiedNotified;
    private Request guest;
    private String destination;
    // Host and guest roles are mutually exclusive. Zero means no warp has been issued or received.
    private int warpAttempt;

    // /pl has no correlation ID. Never supersede an outstanding query with a cleanup query.
    private PartyListQuery query;
    private Check check;
    private boolean pendingManualList;
    private long quietUntil;
    private long hideFooterUntil;
    private final Set<String> recentWarpPlayers = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private long recentWarpUntil;
    private WarpBox warpBox;

    BroadcastParty(LongSupplier clock, Consumer<String> send, BiConsumer<String, String> whisper, Consumer<String> notice) {
        this(clock, send, whisper, notice, false);
    }

    BroadcastParty(LongSupplier clock, Consumer<String> send, BiConsumer<String, String> whisper,
            Consumer<String> notice, boolean awaitQueuedAck) {
        this.clock = clock;
        this.send = send;
        this.whisper = whisper;
        this.notice = notice;
        this.awaitQueuedAck = awaitQueuedAck;
    }

    private boolean isReady(Request request) {
        return !awaitQueuedAck || request.writtenQueued > 0;
    }

    private boolean hasReadyQueue() {
        for (Request request : queue.values()) {
            if (isReady(request)) return true;
        }
        return false;
    }

    private Request pollReadyQueue() {
        for (var it = queue.entrySet().iterator(); it.hasNext(); ) {
            Request candidate = it.next().getValue();
            if (isReady(candidate)) {
                it.remove();
                return candidate;
            }
        }
        return null;
    }

    boolean busy() {
        return phase != Phase.IDLE || !queue.isEmpty() || query != null || pendingManualList || clock.getAsLong() < quietUntil;
    }

    private void reply(Request peer, Action action) {
        whisper.accept(peer.player, peer.ticket.message(action));
    }

    private void rememberHandled(Request request, Action terminal, long now) {
        HandledKey key = new HandledKey(request.player.toLowerCase(Locale.ROOT), request.ticket);
        handled.remove(key);
        handled.put(key, new Handled(terminal, now + HANDLED_TTL));
        while (handled.size() > MAX_HANDLED) {
            handled.remove(handled.keySet().iterator().next());
        }
    }

    private void pruneHandled(long now) {
        handled.values().removeIf(entry -> now >= entry.expires);
    }

    void closeListing(String id) {
        long now = clock.getAsLong();
        queue.values().removeIf(r -> {
            if (!r.ticket.listing().equals(id)) return false;
            rememberHandled(r, CLOSED, now);
            reply(r, CLOSED);
            return true;
        });
        cancelEmptyInviting();
        if (batch.values().stream().anyMatch(r -> r.ticket.listing().equals(id))) {
            notice.accept("广播已关闭，已停止自动组队，请手动检查队伍");
            for (Request r : batch.values()) {
                Action terminal = r.ticket.listing().equals(id) ? CLOSED : FAILED;
                rememberHandled(r, terminal, now);
                reply(r, terminal);
            }
            finish();
        }
    }

    boolean isGuest() {
        return guest != null;
    }

    void changeLobby() {
        // Only hosts are bound to their current lobby. A guest keeps the original ticket and deadline.
        if (isGuest()) return;
        clearWarpDisplay();
        occupiedNotified = false;
        abort(batch.isEmpty() ? null : "大厅已切换，请手动检查临时队伍");
        handled.clear();
    }

    void reset() {
        queue.clear();
        handled.clear();
        occupiedNotified = false;
        finish();
        query = null;
        pendingManualList = false;
        quietUntil = hideFooterUntil = 0;
        clearWarpDisplay();
    }

    private void clearWarpDisplay() {
        recentWarpPlayers.clear();
        recentWarpUntil = 0;
        warpBox = null;
    }

    private void cancelEmptyInviting() {
        if (phase == Phase.INVITING && batch.isEmpty() && !hasReadyQueue()) finish();
    }

    private void cancelGuest() {
        if (guest != null && phase != Phase.CHECK_EMPTY) reply(guest, CANCEL);
    }

    void clearOccupiedNotice() {
        occupiedNotified = false;
    }

    private void finish() {
        phase = Phase.IDLE;
        whenEmpty = null;
        dedupeOccupiedNotice = false;
        guest = null;
        destination = null;
        pendingInviteUntil = 0;
        warpAttempt = 0;
        batch.clear();
        arrived.clear();
        nextAction = 0;
        // Drain a cancelled query without using its result for the next operation.
        check = Check.MANUAL;
    }

    private void failBatch(long now) {
        for (Request r : batch.values()) {
            rememberHandled(r, FAILED, now);
            reply(r, FAILED);
        }
    }

    private void abortBatch(String reason) {
        long now = clock.getAsLong();
        if (reason != null) notice.accept(reason);
        failBatch(now);
        finish();
    }

    private void abort(String reason) {
        long now = clock.getAsLong();
        if (reason != null) notice.accept(reason);
        cancelGuest();
        failBatch(now);
        for (Request r : queue.values()) {
            rememberHandled(r, CLOSED, now);
            reply(r, CLOSED);
        }
        queue.clear();
        finish();
    }

    private void command(String value) {
        sending = true;
        try {
            send.accept(value);
        } finally {
            sending = false;
        }
    }

    /** Return true only when the caller should reuse a pending /pl instead of sending a second one. */
    boolean manualCommand(String value) {
        if (sending) return false;
        String cmd = value.strip();
        if (LIST.matcher(cmd).matches()) {
            if (query != null) {
                if (query.swallowed) {
                    pendingManualList = true;
                } else {
                    query.shared = true;
                    pendingManualList = false;
                }
                return true;
            }
            pendingManualList = false;
            hideFooterUntil = 0;
            query = new PartyListQuery(clock.getAsLong(), true);
            check = Check.MANUAL;
        } else if (MUTATION.matcher(cmd).matches()) {
            clearWarpDisplay();
            if (phase != Phase.IDLE || !queue.isEmpty()) {
                abort("队伍操作已交给你，已停止自动组队");
            }
        }
        return false;
    }

    private void query(Check purpose) {
        if (query != null) throw new IllegalStateException("Overlapping party queries");
        hideFooterUntil = 0;
        check = purpose;
        query = new PartyListQuery(clock.getAsLong(), false);
        command("pl");
    }

    void checkEmpty(Runnable action) {
        checkEmpty(action, false);
    }

    void checkEmpty(Runnable action, boolean dedupeOccupied) {
        if (phase != Phase.IDLE || query != null || pendingManualList) return;
        phase = Phase.CHECK_EMPTY;
        deadline = clock.getAsLong() + 4_000;
        whenEmpty = action;
        dedupeOccupiedNotice = dedupeOccupied;
        query(Check.EMPTY);
    }

    void request(String target, Listing listing) {
        if (busy()) return;
        guest = new Request(target, new Ticket(listing.id(), id()), clock.getAsLong() + REQUEST_TTL);
        destination = listing.server();
        checkEmpty(() -> {
            phase = Phase.WAIT_ACK;
            deadline = clock.getAsLong() + 8_000;
            reply(guest, JOIN);
            notice.accept("正在等待 " + target + " 确认请求");
        });
    }

    void cancelRequest(String target, String listing) {
        if (guest != null && guest.player.equalsIgnoreCase(target) && guest.ticket.listing().equals(listing)
                && (phase == Phase.WAIT_ACK || phase == Phase.WAIT_INVITE || phase == Phase.CHECK_EMPTY)) {
            notice.accept("广播已关闭");
            finish();
        }
    }

    void deliveryFailed(String target, Ticket ticket) {
        if (guest != null && guest.player.equalsIgnoreCase(target) && guest.ticket.equals(ticket)
                && phase == Phase.WAIT_ACK) {
            notice.accept("组队请求投递失败");
            finish();
        }
    }

    private static Request matchRequest(Request request, Ticket ticket) {
        return request != null && request.ticket.equals(ticket) ? request : null;
    }

    private void handleQueuedFailure(String key, Request waiting, Request active) {
        if (waiting != null) {
            queue.remove(key);
            cancelEmptyInviting();
        } else if (active != null && !active.joined && (phase == Phase.INVITING || phase == Phase.WAIT_MEMBERS)) {
            abortBatch("组队确认投递失败，已停止自动组队，请检查队伍");
        }
    }

    void deliveryResult(String target, Control control, boolean written) {
        if (control == null) return;
        if (control.action() == JOIN) {
            if (!written) deliveryFailed(target, control.ticket());
            return;
        }
        if (control.action() != QUEUED) return;
        String key = target.toLowerCase(Locale.ROOT);
        Request waiting = matchRequest(queue.get(key), control.ticket());
        Request active = waiting == null ? matchRequest(batch.get(key), control.ticket()) : null;
        Request req = waiting != null ? waiting : active;
        if (req == null) return;
        if (written) {
            req.writtenQueued++;
        } else {
            if (req.liveQueued > 0) req.liveQueued--;
            if (req.liveQueued == 0) handleQueuedFailure(key, waiting, active);
        }
    }

    void serverDeliveryFailed(String target, Control control) {
        if (control == null) return;
        if (control.action() == JOIN) {
            deliveryFailed(target, control.ticket());
            return;
        }
        if (control.action() != QUEUED) return;
        String key = target.toLowerCase(Locale.ROOT);
        Request waiting = matchRequest(queue.get(key), control.ticket());
        Request active = waiting == null ? matchRequest(batch.get(key), control.ticket()) : null;
        Request req = waiting != null ? waiting : active;
        if (req == null) return;
        if (req.liveQueued > 0) req.liveQueued--;
        if (req.writtenQueued > 0) req.writtenQueued--;
        if (req.liveQueued == 0) handleQueuedFailure(key, waiting, active);
    }

    void receive(String sender, Control message, boolean open) {
        String key = sender.toLowerCase(Locale.ROOT);
        Ticket ticket = message.ticket();
        Request peer = new Request(sender, ticket, clock.getAsLong() + REQUEST_TTL);
        Request active = batch.get(key);
        Request waiting = queue.get(key);
        switch (message.action()) {
            case JOIN -> {
                long now = clock.getAsLong();
                pruneHandled(now);
                Handled done = handled.get(new HandledKey(key, ticket));
                if (!open || guest != null) {
                    reply(peer, CLOSED);
                } else if (done != null) {
                    reply(peer, done.action);
                } else if (active != null || waiting != null) {
                    Request existing = active != null ? active : waiting;
                    if (existing.ticket.equals(ticket)) {
                        existing.liveQueued++;
                        reply(peer, QUEUED);
                    } else {
                        reply(peer, FAILED);
                    }
                } else if (queue.size() >= 16) {
                    reply(peer, FULL);
                } else {
                    if (queue.isEmpty()) {
                        collectUntil = now + 800;
                        queueGeneration++;
                    }
                    peer.liveQueued = 1;
                    queue.put(key, peer);
                    reply(peer, QUEUED);
                }
            }
            case CANCEL -> {
                long now = clock.getAsLong();
                pruneHandled(now);
                if (waiting != null && waiting.ticket.equals(ticket)) {
                    queue.remove(key);
                    rememberHandled(waiting, CLOSED, now);
                    cancelEmptyInviting();
                } else if (active != null && active.ticket.equals(ticket)) {
                    if (phase != Phase.WAIT_DISBAND) abortBatch("申请者已取消，请检查临时队伍");
                } else if (open && !handled.containsKey(new HandledKey(key, ticket))) {
                    rememberHandled(peer, CLOSED, now);
                }
            }
            case ARRIVED -> {
                if (phase == Phase.WAIT_ARRIVALS && clock.getAsLong() < deadline
                        && message.warpAttempt() == warpAttempt
                        && active != null && active.ticket.equals(ticket)) {
                    arrived.add(key);
                }
            }
            default -> {
                if (guest == null || !guest.ticket.equals(ticket) || !guest.player.equalsIgnoreCase(sender)) return;
                switch (message.action()) {
                    case QUEUED -> {
                        if (phase != Phase.WAIT_ACK) return;
                        long now = clock.getAsLong();
                        if (now >= deadline) {
                            abort("未收到对方确认，请稍后重试");
                            return;
                        }
                        if (now < pendingInviteUntil) {
                            if (query == null && !pendingManualList) {
                                notice.accept("对方已确认，正在加入队伍");
                                acceptInvite(now);
                                return;
                            }
                            phase = Phase.WAIT_INVITE;
                            deadline = guest.expires;
                            notice.accept("对方已确认，正在排队等待邀请");
                            return;
                        }
                        pendingInviteUntil = 0;
                        phase = Phase.WAIT_INVITE;
                        deadline = guest.expires;
                        notice.accept("对方已确认，正在排队等待邀请");
                    }
                    case FULL, CLOSED, FAILED -> {
                        notice.accept(switch (message.action()) {
                            case FULL -> "对方队列已满，请稍后重试";
                            case CLOSED -> "广播已关闭或请求已过期";
                            default -> "组队或传送失败，请检查队伍状态";
                        });
                        finish();
                    }
                    case WARP -> {
                        if ((phase == Phase.WAIT_WARP || phase == Phase.GUEST_ARRIVED)
                                && clock.getAsLong() < deadline
                                && message.warpAttempt() > warpAttempt) {
                            warpAttempt = message.warpAttempt();
                            phase = Phase.WAIT_WARP;
                        }
                    }
                    default -> { }
                }
            }
        }
    }

    private void acceptInvite(long now) {
        pendingInviteUntil = 0;
        phase = Phase.WAIT_WARP;
        deadline = now + 80_000;
        command("p accept " + guest.player);
    }

    private void maybeRunPendingManualList(long now) {
        if (!pendingManualList || query != null || now < hideFooterUntil || now < quietUntil) return;
        pendingManualList = false;
        query = new PartyListQuery(now, true);
        check = Check.MANUAL;
        command("pl");
    }

    void tick(String server) {
        long now = clock.getAsLong();
        queue.values().removeIf(r -> {
            if (now < r.expires) return false;
            rememberHandled(r, CLOSED, now);
            reply(r, CLOSED);
            return true;
        });
        cancelEmptyInviting();
        if (query != null) {
            if (now < query.deadline) return;
            expireQuery(now);
            return;
        }
        maybeRunPendingManualList(now);
        if (query != null || pendingManualList || now < quietUntil) return;
        if (phase == Phase.IDLE) {
            if (hasReadyQueue() && now >= collectUntil) {
                long wave = queueGeneration;
                checkEmpty(() -> {
                    if (queueGeneration == wave && hasReadyQueue() && clock.getAsLong() >= collectUntil) {
                        phase = Phase.INVITING;
                        deadline = clock.getAsLong() + 30_000;
                    }
                });
            }
            return;
        }
        if (phase == Phase.WAIT_ARRIVALS && arrived.containsAll(batch.keySet())) {
            query(Check.DISBAND);
            return;
        }
        if (now >= deadline) {
            if (phase == Phase.WAIT_ARRIVALS && warpAttempt < MAX_WARP_ATTEMPTS) {
                notice.accept("尚未全部到达，核对队伍后将重试一次");
                query(Check.RETRY_WARP);
            } else {
                abort(switch (phase) {
                    case WAIT_ACK -> "未收到对方确认，请稍后重试";
                    case WAIT_ARRIVALS -> "无法确认全部到达，未自动解散，请手动检查队伍";
                    default -> "组队操作超时，已停止，请检查队伍状态";
                });
            }
            return;
        }
        if (now < nextAction) return;
        switch (phase) {
            case WAIT_DISBAND -> query(Check.CONFIRM_DISBAND);
            case INVITING -> {
                Request next = batch.size() < BATCH_SIZE ? pollReadyQueue() : null;
                if (next != null) {
                    batch.put(next.player.toLowerCase(Locale.ROOT), next);
                    command("p invite " + next.player);
                    nextAction = now + 750;
                } else if (batch.isEmpty()) {
                    finish();
                } else {
                    phase = Phase.WAIT_MEMBERS;
                    query(Check.MEMBERS);
                }
            }
            case WAIT_MEMBERS -> query(Check.MEMBERS);
            case WAIT_WARP -> {
                if (warpAttempt > 0 && destination.equals(server)) {
                    whisper.accept(guest.player, guest.ticket.message(ARRIVED, warpAttempt));
                    phase = Phase.GUEST_ARRIVED;
                    deadline = now + 55_000;
                }
            }
            default -> { }
        }
    }

    private void expireQuery(long now) {
        PartyListQuery expired = query;
        query = null;
        quietUntil = now + 4_000;
        if (check != Check.MANUAL) abort("队伍查询超时，未执行后续操作，请检查队伍");
        else if (expired != null) onIncompleteManualQuery(expired);
    }

    private void onIncompleteManualQuery(PartyListQuery current) {
        pendingInviteUntil = 0;
        if (!current.hasNonEmptyHeader()) return;
        if (phase == Phase.INVITING && batch.isEmpty()) {
            phase = Phase.IDLE;
            nextAction = 0;
        } else if (phase == Phase.WAIT_ACK || phase == Phase.WAIT_INVITE) {
            abort("队伍名单不完整，已停止自动组队");
        }
    }

    private boolean hasUnexpectedRoster(PartyListQuery list, String self) {
        if (!self.equalsIgnoreCase(list.leader)) return true;
        return list.members.stream()
                .anyMatch(name -> !self.equalsIgnoreCase(name) && !batch.containsKey(name.toLowerCase(Locale.ROOT)));
    }

    private boolean validateBatchRoster(PartyListQuery list, String self) {
        if (hasUnexpectedRoster(list, self)) {
            abort("队长或成员与预期不符，已停止自动组队");
            return false;
        }
        for (String member : list.members) {
            Request req = batch.get(member.toLowerCase(Locale.ROOT));
            if (req != null) req.joined = true;
        }
        return true;
    }

    private void observeManualRoster(PartyListQuery list, String self) {
        if ((phase == Phase.INVITING && batch.isEmpty())
                || phase == Phase.WAIT_ACK || phase == Phase.WAIT_INVITE) {
            abort("已有队伍，已取消广播或组队请求");
            return;
        }
        if (!batch.isEmpty() && (phase == Phase.INVITING || phase == Phase.WAIT_MEMBERS || phase == Phase.WAIT_ARRIVALS)) {
            validateBatchRoster(list, self);
        }
    }

    private void roster(Check purpose, PartyListQuery list, boolean empty, String self) {
        long now = clock.getAsLong();
        if (purpose == Check.EMPTY) {
            if (!empty) {
                boolean suppress = dedupeOccupiedNotice && occupiedNotified;
                if (dedupeOccupiedNotice) occupiedNotified = true;
                abort(suppress ? null : "已有队伍，已取消广播或组队请求");
                return;
            }
            occupiedNotified = false;
            dedupeOccupiedNotice = false;
            Runnable action = whenEmpty;
            whenEmpty = null;
            phase = Phase.IDLE;
            action.run();
            return;
        }
        if (purpose == Check.CONFIRM_DISBAND) {
            if (empty) {
                batch.values().forEach(r -> rememberHandled(r, CLOSED, now));
                finish();
            } else {
                abort("未能确认解散，请手动检查队伍");
            }
            return;
        }
        if (purpose == Check.MEMBERS && now >= deadline) {
            abort("等待入队超时，未自动解散，请检查队伍");
            return;
        }
        if (!empty && !validateBatchRoster(list, self)) return;
        if (empty || !list.members.containsAll(batch.keySet())) {
            if (purpose == Check.MEMBERS) nextAction = now + 2_000;
            else abort("队伍成员发生变化，已停止自动组队");
            return;
        }
        if (purpose == Check.DISBAND) {
            if (!arrived.containsAll(batch.keySet())) {
                abort("未确认全部到达，已停止自动组队");
                return;
            }
            phase = Phase.WAIT_DISBAND;
            deadline = now + 7_000;
            nextAction = now + 1_500;
            command("p disband");
        } else {
            arrived.clear();
            warpAttempt++;
            phase = Phase.WAIT_ARRIVALS;
            deadline = now + 20_000;
            recentWarpPlayers.clear();
            batch.values().forEach(r -> recentWarpPlayers.add(r.player));
            recentWarpUntil = now + RECENT_WARP_TTL;
            command("p warp");
            batch.values().forEach(r -> whisper.accept(r.player, r.ticket.message(WARP, warpAttempt)));
        }
    }

    boolean onChat(String text, String self) {
        if (text == null) return false;
        boolean handled = false;
        boolean unrelated = false;
        for (String raw : HypixelText.strip(text).lines().toList()) {
            String line = raw.strip();
            if (line.isEmpty()) continue;
            if (onLine(line, self)) handled = true;
            else if (!line.matches("-{3,}")) unrelated = true;
        }
        return handled && !unrelated;
    }

    private Set<String> warpPlayers(long now) {
        if (phase == Phase.WAIT_ARRIVALS || phase == Phase.WAIT_DISBAND) {
            Set<String> players = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            batch.values().forEach(r -> players.add(r.player));
            return players;
        }
        if (now < recentWarpUntil && !recentWarpPlayers.isEmpty()) {
            Set<String> players = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            players.addAll(recentWarpPlayers);
            return players;
        }
        return Set.of();
    }

    private boolean handleWarpBoxLine(String line, long now) {
        if (warpBox != null && now >= warpBox.until) warpBox = null;
        if (warpBox == null) {
            var header = WARP_HEADER.matcher(line);
            if (!header.matches()) return false;
            Set<String> players = warpPlayers(now);
            if (players.isEmpty()) return false;
            int count = Integer.parseInt(header.group(1));
            if (count <= 0) return false;
            warpBox = new WarpBox(players, count, now + WARP_BOX_TTL);
            return true;
        }

        if (line.matches("-{3,}")) {
            boolean done = warpBox.remaining <= 0;
            warpBox = null;
            return done;
        }

        boolean hadTrailer = TRAILING_BAR.matcher(line).find();
        String body = hadTrailer ? TRAILING_BAR.matcher(line).replaceFirst("").stripTrailing() : line;

        String player = null;
        boolean failed = false;
        var ok = WARP_OK.matcher(body);
        if (ok.matches()) {
            player = ok.group(1);
        } else {
            var already = WARP_ALREADY.matcher(body);
            if (already.matches()) {
                player = already.group(1);
            } else {
                var err = WARP_FAILED_ENTRY.matcher(body);
                if (err.matches()) {
                    failed = true;
                    player = err.group(1) != null ? err.group(1)
                            : err.group(2) != null ? err.group(2) : err.group(3);
                }
            }
        }
        if (player == null) return false;

        if (!warpBox.players.contains(player)) {
            warpBox = null;
            if (phase == Phase.WAIT_ARRIVALS) abort("队长或成员与预期不符，已停止自动组队");
            return false;
        }

        warpBox.remaining--;
        if (hadTrailer) {
            warpBox = null;
        } else if (warpBox.remaining <= 0) {
            warpBox = null;
            hideFooterUntil = now + 500;
        }
        if (failed && phase == Phase.WAIT_ARRIVALS) {
            abort("传送失败，未自动解散，请检查队伍");
        }
        return true;
    }

    boolean onLine(String line, String self) {
        long now = clock.getAsLong();
        if (query != null && now >= query.deadline) expireQuery(now);
        if (warpBox != null && (query == null || !query.hasHeader()) && handleWarpBoxLine(line, now)) {
            return true;
        }
        if (query != null) {
            PartyListQuery.Result result = query.read(line);
            if (result != PartyListQuery.Result.OTHER) {
                PartyListQuery current = query;
                boolean silent = !current.shared;
                if (silent) current.swallowed = true;
                if (result == PartyListQuery.Result.MORE) return silent;
                query = null;
                if (result == PartyListQuery.Result.INVALID) {
                    quietUntil = now + 4_000;
                    if (check != Check.MANUAL) abort("队伍名单不完整，已停止自动组队");
                    else onIncompleteManualQuery(current);
                    return false;
                }
                boolean empty = result == PartyListQuery.Result.EMPTY;
                if (empty && silent) hideFooterUntil = now + 500;
                if (check != Check.MANUAL) {
                    roster(check, current, empty, self);
                } else if (!empty) {
                    observeManualRoster(current, self);
                } else if (phase == Phase.WAIT_INVITE && guest != null && !pendingManualList
                        && now < deadline && now < pendingInviteUntil) {
                    acceptInvite(now);
                }
                maybeRunPendingManualList(now);
                return silent;
            }
        }
        if (now < hideFooterUntil && line.matches("-{3,}")) {
            hideFooterUntil = 0;
            maybeRunPendingManualList(now);
            return true;
        }
        if (handleWarpBoxLine(line, now)) return true;
        if (phase == Phase.IDLE) return false;

        if (DISBANDED.matcher(line).matches() || LEAVE.matcher(line).matches()) {
            if (guest != null || !batch.isEmpty()) {
                if (phase != Phase.WAIT_DISBAND && phase != Phase.GUEST_ARRIVED) {
                    notice.accept("队伍已结束，已取消传送");
                    cancelGuest();
                    for (Request r : batch.values()) {
                        rememberHandled(r, FAILED, now);
                        reply(r, FAILED);
                    }
                } else if (phase == Phase.WAIT_DISBAND) {
                    batch.values().forEach(r -> rememberHandled(r, CLOSED, now));
                }
                finish();
                return true;
            }
        }
        if ((phase == Phase.WAIT_INVITE || phase == Phase.WAIT_ACK) && guest != null && now < deadline) {
            var invite = INVITE.matcher(line);
            if (invite.matches() && guest.player.equalsIgnoreCase(invite.group(1))) {
                if (phase == Phase.WAIT_ACK || query != null || pendingManualList) {
                    pendingInviteUntil = now + INVITE_TTL;
                    return true;
                }
                acceptInvite(now);
                return true;
            }
        }
        if (phase == Phase.WAIT_WARP && guest != null && GUEST_WARP_FAILED.matcher(line).matches()) {
            abort("传送失败，请检查队伍状态");
            return true;
        }
        if (phase == Phase.WAIT_ARRIVALS && !batch.isEmpty()) {
            if (WARP_NOTICE.matcher(line).matches()) return true;
            if (HOST_WARP_FAILED.matcher(line).matches()) {
                abort("传送失败，未自动解散，请检查队伍");
                return true;
            }
        }
        if (handleInviteFailure(line)) return true;
        if (batch.isEmpty()) {
            boolean partyEvent = JOINED.matcher(line).matches()
                    || CHANGE.matcher(line).matches()
                    || JOINED_OTHER.matcher(line).matches();
            if (partyEvent) {
                if (phase == Phase.INVITING) {
                    phase = Phase.IDLE;
                    nextAction = 0;
                } else if (guest != null && (phase == Phase.WAIT_ACK || phase == Phase.WAIT_INVITE)) {
                    abort("队伍发生意外变更，已停止自动组队");
                }
            }
            return false;
        }
        var invited = INVITED.matcher(line);
        if (invited.matches() && batch.containsKey(invited.group(2).toLowerCase(Locale.ROOT))
                && (invited.group(1) == null || self.equalsIgnoreCase(invited.group(1)))) return true;
        var joined = JOINED.matcher(line);
        if (joined.matches()) {
            Request member = batch.get(joined.group(1).toLowerCase(Locale.ROOT));
            if (member != null) {
                member.joined = true;
                return true;
            }
            abort("队伍发生意外变更，已停止自动组队");
            return false;
        }
        if (CHANGE.matcher(line).matches() || JOINED_OTHER.matcher(line).matches()) {
            abort("队伍发生意外变更，已停止自动组队");
        }
        return false;
    }

    private boolean handleInviteFailure(String line) {
        boolean hostInvitePhase = !batch.isEmpty() && (phase == Phase.INVITING || phase == Phase.WAIT_MEMBERS);
        boolean guestInvitePhase = guest != null && (phase == Phase.WAIT_INVITE || phase == Phase.WAIT_WARP);
        boolean guestWaitAck = guest != null && phase == Phase.WAIT_ACK;

        var peer = PEER_INVITE_FAILED.matcher(line);
        if (peer.matches()) {
            String target = peer.group(1);
            if ((hostInvitePhase && batch.containsKey(target.toLowerCase(Locale.ROOT)))
                    || ((guestInvitePhase || guestWaitAck) && guest.player.equalsIgnoreCase(target))) {
                abort("邀请或入队失败，请检查队伍状态");
                return true;
            }
            return false;
        }

        var expired = NAMED_INVITE_EXPIRED.matcher(line);
        if (expired.matches()) {
            String target = expired.group(1);
            if (hostInvitePhase && batch.containsKey(target.toLowerCase(Locale.ROOT))) {
                abort("邀请或入队失败，请检查队伍状态");
                return true;
            }
            if (guestWaitAck && guest.player.equalsIgnoreCase(target)) {
                pendingInviteUntil = 0;
                return true;
            }
            if (guestInvitePhase && guest.player.equalsIgnoreCase(target)) {
                abort("邀请或入队失败，请检查队伍状态");
                return true;
            }
            return false;
        }

        var hostNamed = HOST_NAMED_INVITE_FAILED.matcher(line);
        if (hostNamed.matches()) {
            String target = hostNamed.group(1) != null ? hostNamed.group(1) : hostNamed.group(2);
            if (hostInvitePhase && target != null && batch.containsKey(target.toLowerCase(Locale.ROOT))) {
                abort("邀请或入队失败，请检查队伍状态");
                return true;
            }
            return false;
        }

        if (UNNAMED_INVITE_EXPIRED.matcher(line).matches()) {
            if (guestWaitAck && clock.getAsLong() < pendingInviteUntil) {
                pendingInviteUntil = 0;
                return true;
            }
            if (hostInvitePhase || guestInvitePhase) {
                abort("邀请或入队失败，请检查队伍状态");
                return true;
            }
            return false;
        }
        if (hostInvitePhase && HOST_UNNAMED_INVITE_FAILED.matcher(line).matches()) {
            abort("邀请或入队失败，请检查队伍状态");
            return true;
        }
        if (guestInvitePhase && GUEST_UNNAMED_INVITE_FAILED.matcher(line).matches()) {
            abort("邀请或入队失败，请检查队伍状态");
            return true;
        }
        return false;
    }
}
