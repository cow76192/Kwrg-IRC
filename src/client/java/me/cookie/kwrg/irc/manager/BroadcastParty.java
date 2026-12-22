package me.cookie.kwrg.irc.manager;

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
    private static final Pattern DISBANDED = Pattern.compile("(?i)(?:You (?:have )?disbanded the party|" + PLAYER + " has disbanded the party|The party was disbanded.*)[!.]?");
    private static final Pattern LEAVE = Pattern.compile("(?i)You (?:left the party|(?:have been|were) (?:kicked|removed) from the party).*");
    private static final Pattern CHANGE = Pattern.compile("(?i)(?:The party was transferred to .*|" + PLAYER + " (?:has left|has been removed from|was kicked from) the party.*)");
    private static final Pattern INVITE_FAILED = Pattern.compile("(?i)(?:Couldn't find a player with that name.*|You cannot invite .*|You cannot join .*|You are already in a party.*|You (?:do not|don't) have (?:a pending |an )?invite.*|(?:The )?(?:party )?invite(?:ation)? (?:to .* )?(?:has )?expired.*|" + PLAYER + " (?:is already in a party|has declined .*|is not online|is offline).*|(?:The )?party is full[!.]?)");
    private static final long REQUEST_TTL = 90_000;
    private static final int BATCH_SIZE = 2;

    private record Request(String player, Ticket ticket, long expires) {}
    private final LongSupplier clock;
    private final Consumer<String> send;
    private final BiConsumer<String, String> whisper;
    private final Consumer<String> notice;
    private final Map<String, Request> queue = new LinkedHashMap<>();
    private final Map<String, Request> batch = new LinkedHashMap<>();
    private final Set<String> arrived = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private Phase phase = Phase.IDLE;
    private long deadline;
    private long nextAction;
    private long collectUntil;
    private boolean sending;
    private Runnable whenEmpty;
    private Request guest;
    private String destination;
    // Host and guest roles are mutually exclusive. Zero means no warp has been issued or received.
    private int warpAttempt;

    // /pl has no correlation ID. Never supersede an outstanding query with a cleanup query.
    private PartyListQuery query;
    private Check check;
    private long quietUntil;
    private long hideFooterUntil;

    BroadcastParty(LongSupplier clock, Consumer<String> send, BiConsumer<String, String> whisper, Consumer<String> notice) {
        this.clock = clock;
        this.send = send;
        this.whisper = whisper;
        this.notice = notice;
    }

    boolean busy() {
        return phase != Phase.IDLE || !queue.isEmpty() || query != null || clock.getAsLong() < quietUntil;
    }

    private void reply(Request peer, Action action) {
        whisper.accept(peer.player, peer.ticket.message(action));
    }

    void closeListing(String id) {
        queue.values().removeIf(r -> {
            if (!r.ticket.listing().equals(id)) return false;
            reply(r, CLOSED);
            return true;
        });
    }

    boolean isGuest() {
        return guest != null;
    }

    void changeLobby() {
        // Only hosts are bound to their current lobby. A guest keeps the original ticket and deadline.
        if (isGuest()) return;
        if (!batch.isEmpty()) abort("大厅已切换，请手动检查临时队伍");
        else reset();
    }

    void reset() {
        queue.clear();
        finish();
        query = null;
        quietUntil = hideFooterUntil = 0;
    }

    private void finish() {
        phase = Phase.IDLE;
        whenEmpty = null;
        guest = null;
        destination = null;
        warpAttempt = 0;
        batch.clear();
        arrived.clear();
        nextAction = 0;
        // Drain a cancelled query without using its result for the next operation.
        check = Check.MANUAL;
    }

    private void abort(String reason) {
        notice.accept(reason);
        if (guest != null) reply(guest, CANCEL);
        batch.values().forEach(r -> reply(r, FAILED));
        queue.values().forEach(r -> reply(r, CLOSED));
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
                query.shared = true;
                return true;
            }
            query = new PartyListQuery(clock.getAsLong(), true);
            check = Check.MANUAL;
        } else if ((phase != Phase.IDLE || !queue.isEmpty()) && MUTATION.matcher(cmd).matches()) {
            abort("队伍操作已交给你，已停止自动组队");
        }
        return false;
    }

    private void query(Check purpose) {
        if (query != null) throw new IllegalStateException("Overlapping party queries");
        check = purpose;
        query = new PartyListQuery(clock.getAsLong(), false);
        command("pl");
    }

    void checkEmpty(Runnable action) {
        if (phase != Phase.IDLE || query != null) return;
        phase = Phase.CHECK_EMPTY;
        deadline = clock.getAsLong() + 4_000;
        whenEmpty = action;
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

    void receive(String sender, Control message, boolean open) {
        String key = sender.toLowerCase(Locale.ROOT);
        Ticket ticket = message.ticket();
        Request peer = new Request(sender, ticket, clock.getAsLong() + REQUEST_TTL);
        Request active = batch.get(key);
        Request waiting = queue.get(key);
        switch (message.action()) {
            case JOIN -> {
                if (!open || guest != null) {
                    reply(peer, CLOSED);
                } else if (active != null || waiting != null) {
                    Request existing = active != null ? active : waiting;
                    reply(peer, existing.ticket.equals(ticket) ? QUEUED : FAILED);
                } else if (queue.size() >= 16) {
                    reply(peer, FULL);
                } else {
                    if (queue.isEmpty()) collectUntil = clock.getAsLong() + 800;
                    queue.put(key, peer);
                    reply(peer, QUEUED);
                }
            }
            case CANCEL -> {
                if (waiting != null && waiting.ticket.equals(ticket)) queue.remove(key);
                if (active != null && active.ticket.equals(ticket)) abort("申请者已取消，请检查临时队伍");
            }
            case ARRIVED -> {
                if (phase == Phase.WAIT_ARRIVALS && message.warpAttempt() == warpAttempt
                        && active != null && active.ticket.equals(ticket)) {
                    arrived.add(key);
                }
            }
            default -> {
                if (guest == null || !guest.ticket.equals(ticket) || !guest.player.equalsIgnoreCase(sender)) return;
                switch (message.action()) {
                    case QUEUED -> {
                        if (phase != Phase.WAIT_ACK) return;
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

    void tick(String server) {
        long now = clock.getAsLong();
        queue.values().removeIf(r -> {
            if (now < r.expires) return false;
            reply(r, CLOSED);
            return true;
        });
        if (query != null) {
            if (now < query.deadline) return;
            expireQuery(now);
            return;
        }
        if (now < quietUntil) return;
        if (phase == Phase.IDLE) {
            if (!queue.isEmpty() && now >= collectUntil) {
                checkEmpty(() -> {
                    phase = Phase.INVITING;
                    deadline = clock.getAsLong() + 30_000;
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
                if (batch.size() < BATCH_SIZE && !queue.isEmpty()) {
                    String key = queue.keySet().iterator().next();
                    Request next = queue.remove(key);
                    batch.put(key, next);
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
        query = null;
        quietUntil = now + 4_000;
        if (check != Check.MANUAL) abort("队伍查询超时，未执行后续操作，请检查队伍");
    }

    private void roster(Check purpose, PartyListQuery list, boolean empty, String self) {
        long now = clock.getAsLong();
        if (purpose == Check.EMPTY) {
            if (!empty) {
                abort("已有队伍，已取消广播或组队请求");
                return;
            }
            Runnable action = whenEmpty;
            whenEmpty = null;
            phase = Phase.IDLE;
            action.run();
            return;
        }
        if (purpose == Check.CONFIRM_DISBAND) {
            if (empty) finish();
            else abort("未能确认解散，请手动检查队伍");
            return;
        }
        if (purpose == Check.MEMBERS && now >= deadline) {
            abort("等待入队超时，未自动解散，请检查队伍");
            return;
        }
        if (!empty) {
            list.members.remove(self);
            if (!self.equalsIgnoreCase(list.leader)
                    || list.members.stream().anyMatch(name -> !batch.containsKey(name.toLowerCase(Locale.ROOT)))) {
                abort("队长或成员与预期不符，已停止自动组队");
                return;
            }
        }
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
            command("p warp");
            batch.values().forEach(r -> whisper.accept(r.player, r.ticket.message(WARP, warpAttempt)));
        }
    }

    boolean onLine(String line, String self) {
        long now = clock.getAsLong();
        if (query != null && now >= query.deadline) expireQuery(now);
        if (query != null) {
            PartyListQuery.Result result = query.read(line);
            if (result != PartyListQuery.Result.OTHER) {
                PartyListQuery current = query;
                boolean silent = !current.shared;
                if (result == PartyListQuery.Result.MORE) return silent;
                query = null;
                if (result == PartyListQuery.Result.INVALID) {
                    quietUntil = now + 4_000;
                    if (check != Check.MANUAL) abort("队伍名单不完整，已停止自动组队");
                    return false;
                }
                boolean empty = result == PartyListQuery.Result.EMPTY;
                if (empty && silent) hideFooterUntil = now + 500;
                if (check != Check.MANUAL) roster(check, current, empty, self);
                return silent;
            }
        }
        if (now < hideFooterUntil && line.matches("-{3,}")) {
            hideFooterUntil = 0;
            return true;
        }
        if (phase == Phase.IDLE) return false;

        if (DISBANDED.matcher(line).matches() || LEAVE.matcher(line).matches()) {
            if (guest != null || !batch.isEmpty()) {
                if (phase != Phase.WAIT_DISBAND && phase != Phase.GUEST_ARRIVED) {
                    notice.accept("队伍已结束，已取消传送");
                    batch.values().forEach(r -> reply(r, FAILED));
                }
                finish();
                return true;
            }
        }
        if (phase == Phase.WAIT_INVITE && now < deadline) {
            var invite = INVITE.matcher(line);
            if (invite.matches() && guest.player.equalsIgnoreCase(invite.group(1))) {
                phase = Phase.WAIT_WARP;
                deadline = now + 80_000;
                command("p accept " + guest.player);
                return true;
            }
        }
        if ((!batch.isEmpty() || guest != null) && INVITE_FAILED.matcher(line).matches()) {
            abort("邀请或入队失败，请检查队伍状态");
            return true;
        }
        if (batch.isEmpty()) return false;
        var invited = INVITED.matcher(line);
        if (invited.matches() && batch.containsKey(invited.group(2).toLowerCase(Locale.ROOT))
                && (invited.group(1) == null || self.equalsIgnoreCase(invited.group(1)))) return true;
        var joined = JOINED.matcher(line);
        if (joined.matches() && batch.containsKey(joined.group(1).toLowerCase(Locale.ROOT))) return true;
        if (joined.matches() || CHANGE.matcher(line).matches()) {
            abort("队伍发生意外变更，已停止自动组队");
        }
        return false;
    }
}
