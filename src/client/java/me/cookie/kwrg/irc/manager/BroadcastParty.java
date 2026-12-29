package me.cookie.kwrg.irc.manager;

import me.cookie.kwrg.gui.notification.NotificationType;
import me.cookie.kwrg.irc.IrcClient;
import me.cookie.kwrg.irc.manager.BroadcastProtocol.Action;
import me.cookie.kwrg.irc.manager.BroadcastProtocol.Control;
import me.cookie.kwrg.irc.manager.BroadcastProtocol.Listing;
import me.cookie.kwrg.irc.manager.BroadcastProtocol.Ticket;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.skyblock.HypixelText;
import net.minecraft.client.Minecraft;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** 单线程客户端组队状态机：房主 3 态（CAN_JOIN / CAN_WARP / BUSY），客户端 3 态（WAITING / REQUEST_SENT / IN_PARTY）。 */
class BroadcastParty {

    enum HostState { CAN_JOIN, CAN_WARP, BUSY }
    enum ClientState { WAITING, REQUEST_SENT, IN_PARTY }

    private static long BATCH_WINDOW_MS = 2_000L;
    private static long WAIT_MISSING_MEMBERS_MS = 2_000L;
    private static long DISBAND_DELAY_MS = 1_500L;
    private static long CLIENT_INVITE_TIMEOUT_MS = 12_000L;
    private static int MAX_QUEUE_SIZE = 16;

    private static Pattern LIST_CMD = Pattern.compile("(?i)/?(?:pl|(?:p|party)\\s+(?:list|l))");
    private static Pattern MUTATION_CMD = Pattern.compile("(?i)/?(?:p|party)\\s+(?!chat(?:\\s|$)).+");
    private static Pattern BAR = Pattern.compile("-{3,}");

    private static Pattern INVITE_FROM = Pattern.compile("(?i)" + SinglePartyListFilter.PLAYER + " has invited you to join (?:their|the) party[!.]?.*");
    private static Pattern INVITED = Pattern.compile("(?i)(?:You|" + SinglePartyListFilter.PLAYER + ") (?:have |has )?invited " + SinglePartyListFilter.PLAYER + " to (?:join )?(?:the |your )?party[!.]?.*");
    private static Pattern JOINED = Pattern.compile("(?i)" + SinglePartyListFilter.PLAYER + " (?:has )?joined the party[!.]?");
    private static Pattern JOINED_OTHER = Pattern.compile("(?i)You (?:have )?joined " + SinglePartyListFilter.PLAYER + "'s party[!.]?");
    private static Pattern DISBANDED = Pattern.compile("(?i)(?:You (?:have )?disbanded the party|" + SinglePartyListFilter.PLAYER + " has disbanded the party|The party was disbanded.*)[!.]?");
    private static Pattern LEAVE = Pattern.compile("(?i)You (?:left the party|(?:have been|were) (?:kicked|removed) from the party).*");
    private static Pattern WARP_NOTICE = Pattern.compile("(?i)(?:Warping your party to your server.*|You summoned your party to your server[.!]?|SkyBlock Party Warp \\(.*)");
    private static Pattern PARTY_CHAT_BODY = Pattern.compile(
            "(?i).*(?:\\bparty\\b|invited|joined|disbanded|warping|summoned|warp|declined|offline|already in a party|couldn't find a player|not currently in a party|not in a party|kicked|left).*");

    private static class Request {
        String player;
        Ticket ticket;
        long receivedAt;

        Request(String player, Ticket ticket, long receivedAt) {
            this.player = player;
            this.ticket = ticket;
            this.receivedAt = receivedAt;
        }
    }

    private SinglePartyListFilter listFilter = new SinglePartyListFilter();

    private HostState hostState = HostState.CAN_JOIN;
    private boolean hostEligible;
    private Map<String, Request> currentBatch = new LinkedHashMap<>();
    private Set<String> joinedInBatch = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private Deque<Request> nextBatchQueue = new ArrayDeque<>();
    private long batchWindowEnd;
    private long forceWarpAt;
    private long disbandAt;
    private boolean warpSent;

    private ClientState clientState = ClientState.WAITING;
    private Request clientRequest;
    private long clientInviteDeadline;

    private int pendingPartyBlocks;
    private boolean inFilteredBlock;
    private boolean matchedBlockBody;

    private boolean sending;

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    HostState hostState() {
        return clientState != ClientState.WAITING ? HostState.BUSY : hostState;
    }

    ClientState clientState() {
        return clientState;
    }

    boolean busy() {
        return hostState() == HostState.BUSY;
    }

    boolean isClientActive() {
        return clientState != ClientState.WAITING;
    }

    void setHostEligible(boolean eligible) {
        this.hostEligible = eligible;
        if (clientState != ClientState.WAITING || hostState == HostState.BUSY) return;

        hostState = eligible ? HostState.CAN_WARP : HostState.CAN_JOIN;
    }

    void checkEmpty(Runnable onEmpty) {
        if (busy() || listFilter.isActive()) return;
        long now = System.currentTimeMillis();
        listFilter.begin(now, result -> {
            if (result.empty()) {
                onEmpty.run();
            } else {
                ChatNotifier.send("§e[IRC] 当前已有队伍，未开启自动广播", NotificationType.INFO);
            }
        });
        command("pl");
    }

    void closeListing(String listingId) {
        nextBatchQueue.removeIf(r -> {
            if (!r.ticket.listing().equals(listingId)) return false;
            reply(r, Action.CLOSED);
            return true;
        });

        if (currentBatch.values().stream().anyMatch(r -> r.ticket.listing().equals(listingId))) {
            for (Request r : currentBatch.values()) {
                reply(r, Action.CLOSED);
            }
            clearHostBatch();
            hostState = hostEligible ? HostState.CAN_WARP : HostState.CAN_JOIN;
        }
    }

    void changeLobby() {
        if (isClientActive()) return;
        hostEligible = false;
        clearHostBatch();
        nextBatchQueue.clear();
        listFilter.cancel();
        clearPartyBlockFilter();
        hostState = HostState.CAN_JOIN;
    }

    void reset() {
        hostEligible = false;
        clearHostBatch();
        nextBatchQueue.clear();
        clearClientState();
        listFilter.cancel();
        clearPartyBlockFilter();
        hostState = HostState.CAN_JOIN;
    }

    private void clearHostBatch() {
        currentBatch.clear();
        joinedInBatch.clear();
        batchWindowEnd = 0L;
        forceWarpAt = 0L;
        disbandAt = 0L;
        warpSent = false;
    }

    private void clearClientState() {
        clientState = ClientState.WAITING;
        clientRequest = null;
        clientInviteDeadline = 0L;
    }

    private void clearPartyBlockFilter() {
        pendingPartyBlocks = 0;
        inFilteredBlock = false;
        matchedBlockBody = false;
    }

    private void expectNextPartyMessage() {
        pendingPartyBlocks++;
    }

    private void command(String value) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getConnection() == null) return;
        sending = true;
        try {
            mc.getConnection().sendCommand(value);
        } finally {
            sending = false;
        }
    }

    private void reply(Request peer, Action action) {
        String target = peer.player;
        String body = peer.ticket.message(action);
        IrcClient.sendMessageTo(target, body).thenAccept(written ->
                Minecraft.getInstance().execute(() -> {
                    Control control = BroadcastProtocol.parse(body);
                    if (control != null) deliveryResult(target, control, written);
                }));
    }

    boolean manualCommand(String value) {
        if (sending || value == null) return false;

        String cmd = value.strip();
        if (LIST_CMD.matcher(cmd).matches()) {
            if (listFilter.isActive() && !listFilter.hasStarted()) {
                listFilter.cancel();
            }
            return false;
        }

        if (MUTATION_CMD.matcher(cmd).matches()) {
            if (isClientActive()) {
                clearClientState();
                clearPartyBlockFilter();
                ChatNotifier.send("§e[IRC] 已手动操作队伍，取消当前组队监听", NotificationType.INFO);
            } else if (hostState == HostState.BUSY) {
                clearHostBatch();
                clearPartyBlockFilter();
                hostState = hostEligible ? HostState.CAN_WARP : HostState.CAN_JOIN;
                ChatNotifier.send("§e[IRC] 已手动操作队伍，停止当前批次自动流程", NotificationType.INFO);
            }
        }
        return false;
    }

    void request(String target, Listing listing) {
        if (busy()) return;

        long now = System.currentTimeMillis();
        clientRequest = new Request(target, new Ticket(listing.id(), BroadcastProtocol.id()), now);
        clientState = ClientState.REQUEST_SENT;
        clientInviteDeadline = now + CLIENT_INVITE_TIMEOUT_MS;
        expectNextPartyMessage();
        reply(clientRequest, Action.JOIN);
        ChatNotifier.send("§e[IRC] 已向 " + target + " 发送申请，等待队伍邀请（12s）", NotificationType.INFO);
    }

    void cancelRequest(String target, String listingId) {
        if (clientRequest != null && clientRequest.player.equalsIgnoreCase(target)
                && clientRequest.ticket.listing().equals(listingId)
                && clientState == ClientState.REQUEST_SENT) {
            clearClientState();
            clearPartyBlockFilter();
            ChatNotifier.send("§e[IRC] 广播已关闭，已取消申请监听", NotificationType.INFO);
        }
    }

    void deliveryResult(String target, Control control, boolean written) {
        if (control == null || control.action() != Action.JOIN || written) return;

        if (clientState == ClientState.REQUEST_SENT && clientRequest != null
                && clientRequest.player.equalsIgnoreCase(target)
                && clientRequest.ticket.equals(control.ticket())) {
            clearClientState();
            clearPartyBlockFilter();
            ChatNotifier.send("§e[IRC] 组队请求投递失败", NotificationType.WARN);
        }
    }

    void receive(String sender, Control message, boolean open) {
        long now = System.currentTimeMillis();
        String senderKey = key(sender);
        Ticket ticket = message.ticket();
        Request peer = new Request(sender, ticket, now);

        switch (message.action()) {
            case JOIN -> {
                if (!open || isClientActive()) {
                    reply(peer, Action.CLOSED);
                    return;
                }

                if (currentBatch.containsKey(senderKey) || nextBatchQueue.stream().anyMatch(r -> key(r.player).equals(senderKey))) {
                    reply(peer, Action.QUEUED);
                    return;
                }

                if (hostState == HostState.CAN_WARP) {
                    startNewBatch(now, peer);
                    reply(peer, Action.QUEUED);
                } else if (hostState == HostState.BUSY && batchWindowEnd > 0L && now < batchWindowEnd && !warpSent) {
                    inviteIntoCurrentBatch(peer);
                    reply(peer, Action.QUEUED);
                } else if (nextBatchQueue.size() >= MAX_QUEUE_SIZE) {
                    reply(peer, Action.FULL);
                } else {
                    nextBatchQueue.addLast(peer);
                    reply(peer, Action.QUEUED);
                }
            }
            case CANCEL -> {
                nextBatchQueue.removeIf(r -> key(r.player).equals(senderKey) && r.ticket.equals(ticket));
                Request cur = currentBatch.get(senderKey);
                if (cur != null && cur.ticket.equals(ticket) && !warpSent) {
                    currentBatch.remove(senderKey);
                    joinedInBatch.remove(senderKey);
                }
            }
            case CLOSED, FULL, FAILED -> {
                if (clientRequest != null && clientRequest.ticket.equals(ticket)
                        && clientRequest.player.equalsIgnoreCase(sender)) {
                    clearClientState();
                    clearPartyBlockFilter();
                    String msg = switch (message.action()) {
                        case FULL -> "对方队列已满，请稍后重试";
                        case CLOSED -> "广播已关闭";
                        default -> "组队申请失败";
                    };
                    ChatNotifier.send("§e[IRC] " + msg, NotificationType.INFO);
                }
            }
            default -> { }
        }
    }

    private void startNewBatch(long now, Request first) {
        clearHostBatch();
        hostState = HostState.BUSY;
        batchWindowEnd = now + BATCH_WINDOW_MS;
        inviteIntoCurrentBatch(first);
    }

    private void inviteIntoCurrentBatch(Request req) {
        currentBatch.put(key(req.player), req);
        expectNextPartyMessage();
        command("p invite " + req.player);
    }

    void tick() {
        long now = System.currentTimeMillis();
        listFilter.tick(now);

        if (clientState == ClientState.REQUEST_SENT && now >= clientInviteDeadline) {
            String host = clientRequest == null ? "" : clientRequest.player;
            clearClientState();
            clearPartyBlockFilter();
            ChatNotifier.send("§e[IRC] 等待 " + host + " 队伍邀请超时（12s），已停止监听", NotificationType.INFO);
        }

        if (isClientActive() || hostState != HostState.BUSY) return;

        if (warpSent) {
            if (now >= disbandAt) {
                expectNextPartyMessage();
                command("p disband");
                finishHostBatch(now);
            }
            return;
        }

        if (currentBatch.isEmpty()) {
            finishHostBatch(now);
            return;
        }

        if (now >= batchWindowEnd) {
            if (joinedInBatch.containsAll(currentBatch.keySet())) {
                executeSingleWarp(now);
                return;
            }
            if (forceWarpAt == 0L) {
                forceWarpAt = now + WAIT_MISSING_MEMBERS_MS;
                requestSilentBatchCheck(now);
            } else if (now >= forceWarpAt) {
                listFilter.cancel();
                executeSingleWarp(now);
            }
        }
    }

    private void requestSilentBatchCheck(long now) {
        if (listFilter.isActive()) return;
        listFilter.begin(now, result -> {
            if (hostState != HostState.BUSY || warpSent || currentBatch.isEmpty()) return;
            for (String member : result.members()) {
                String k = key(member);
                if (currentBatch.containsKey(k)) {
                    joinedInBatch.add(k);
                }
            }
            if (joinedInBatch.containsAll(currentBatch.keySet())) {
                executeSingleWarp(System.currentTimeMillis());
            }
        });
        command("pl");
    }

    private void executeSingleWarp(long now) {
        if (warpSent) return;
        warpSent = true;
        disbandAt = now + DISBAND_DELAY_MS;
        expectNextPartyMessage();
        command("p warp");
        for (Request r : currentBatch.values()) {
            reply(r, Action.WARP);
        }
    }

    private void finishHostBatch(long now) {
        clearHostBatch();
        if (!nextBatchQueue.isEmpty() && hostEligible) {
            Request first = nextBatchQueue.pollFirst();
            long anchor = first.receivedAt;
            startNewBatch(now, first);
            while (!nextBatchQueue.isEmpty() && nextBatchQueue.peekFirst().receivedAt - anchor <= BATCH_WINDOW_MS) {
                inviteIntoCurrentBatch(nextBatchQueue.pollFirst());
            }
        } else {
            hostState = hostEligible ? HostState.CAN_WARP : HostState.CAN_JOIN;
        }
    }

    boolean onChat(String text, String self) {
        if (text == null) return false;
        List<String> lines = new ArrayList<>();
        for (String raw : HypixelText.strip(text).lines().toList()) {
            String stripped = raw.strip();
            if (!stripped.isEmpty()) lines.add(stripped);
        }
        if (lines.isEmpty()) return false;

        long now = System.currentTimeMillis();

        if (listFilter.isActive()) {
            if (lines.size() == 1 || listFilter.hasStarted() || listFilter.looksLikePartyListPacket(lines)) {
                boolean anyConsumed = false;
                for (String line : lines) {
                    if (listFilter.consumeLine(line, now)) anyConsumed = true;
                }
                if (anyConsumed) return true;
            }
        }

        if (clientState == ClientState.IN_PARTY && lines.stream().anyMatch(
                l -> DISBANDED.matcher(l).matches() || LEAVE.matcher(l).matches())) {
            clearClientState();
            clearPartyBlockFilter();
            return true;
        }
        if (hostState == HostState.BUSY && !warpSent) {
            boolean matchedBatchJoin = false;
            for (String line : lines) {
                var j = JOINED.matcher(line);
                if (j.matches() && currentBatch.containsKey(key(j.group(1)))) {
                    joinedInBatch.add(key(j.group(1)));
                    matchedBatchJoin = true;
                }
            }
            if (matchedBatchJoin) return true;
        }

        if (lines.size() > 1 && !containsPartyEventLine(lines)) {
            return false;
        }

        boolean hidePacket = false;
        for (String line : lines) {
            if (processPartyLine(line)) {
                hidePacket = true;
            }
        }
        return hidePacket;
    }

    private boolean containsPartyEventLine(List<String> lines) {
        for (String line : lines) {
            if (!BAR.matcher(line).matches() && PARTY_CHAT_BODY.matcher(line).matches()) {
                return true;
            }
        }
        return false;
    }

    private boolean processPartyLine(String line) {
        if (clientState == ClientState.REQUEST_SENT && clientRequest != null) {
            var m = INVITE_FROM.matcher(line);
            if (m.matches() && clientRequest.player.equalsIgnoreCase(m.group(1))) {
                clientState = ClientState.IN_PARTY;
                clientInviteDeadline = 0L;
                finishCurrentBlockBody();
                expectNextPartyMessage();
                command("p accept " + clientRequest.player);
                return true;
            }
        }

        if (pendingPartyBlocks > 0) {
            if (BAR.matcher(line).matches()) {
                if (!inFilteredBlock) {
                    inFilteredBlock = true;
                    matchedBlockBody = false;
                    return true;
                }
                inFilteredBlock = false;
                if (matchedBlockBody) {
                    pendingPartyBlocks--;
                    matchedBlockBody = false;
                }
                return true;
            }
            if (isKnownFilteredLine(line)) {
                finishCurrentBlockBody();
                return true;
            }
            if (inFilteredBlock) {
                inFilteredBlock = false;
                matchedBlockBody = false;
            }
        }

        return false;
    }

    private void finishCurrentBlockBody() {
        if (inFilteredBlock) {
            matchedBlockBody = true;
        } else if (pendingPartyBlocks > 0) {
            pendingPartyBlocks--;
        }
    }

    private boolean isKnownFilteredLine(String line) {
        return INVITED.matcher(line).matches()
                || INVITE_FROM.matcher(line).matches()
                || JOINED_OTHER.matcher(line).matches()
                || DISBANDED.matcher(line).matches()
                || LEAVE.matcher(line).matches()
                || WARP_NOTICE.matcher(line).matches()
                || PARTY_CHAT_BODY.matcher(line).matches();
    }
}