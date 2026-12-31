package me.cookie.kwrg.irc.manager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * 复用 PlayerFinderChatState 思路的单条 /pl 响应静默过滤器。
 * - 不使用时间窗口（无 hideFooterUntil）。
 * - 遇到手动 /pl 时可安全取消静默监听，绝不吞掉手动输出。
 */
public class SinglePartyListFilter {
    static final String PLAYER = "(?:\\[[^\\]]+\\]\\s*)?([A-Za-z0-9_]{1,16})";
    private static final Pattern BAR = Pattern.compile("-{3,}");
    private static final Pattern EMPTY = Pattern.compile("(?i)You are not (?:currently )?in a party[.!]?");
    private static final Pattern HEADER = Pattern.compile("(?i)Party Members \\((\\d{1,3})\\):?");
    private static final Pattern ROLE = Pattern.compile("(?i)Party (Leader|Moderators|Members):\\s*(.*)");
    private static final Pattern NAME = Pattern.compile(PLAYER);
    private static final long TIMEOUT_MS = 4_000L;

    private boolean expecting;
    private boolean inside;
    private boolean waitClosingBarOnly;
    private long startedAt;
    private List<String> lines = new ArrayList<>();
    private Consumer<Result> callback;

    public record Result(boolean empty, Set<String> members, List<String> rawLines) {}

    public synchronized void begin(long now, Consumer<Result> onComplete) {
        this.expecting = true;
        this.inside = false;
        this.waitClosingBarOnly = false;
        this.startedAt = now;
        this.lines.clear();
        this.callback = onComplete;
    }

    public synchronized boolean isActive() {
        return expecting;
    }

    public synchronized boolean hasStarted() {
        return inside || waitClosingBarOnly;
    }

    public synchronized void tick(long now) {
        if (expecting && now - startedAt > TIMEOUT_MS) {
            cancel();
        }
    }

    public synchronized void cancel() {
        expecting = false;
        inside = false;
        waitClosingBarOnly = false;
        lines.clear();
        callback = null;
    }

    public synchronized boolean consumeLine(String line, long now) {
        if (!expecting) return false;
        if (now - startedAt > TIMEOUT_MS) {
            cancel();
            return false;
        }

        if (waitClosingBarOnly) {
            waitClosingBarOnly = false;
            expecting = false;
            return BAR.matcher(line).matches();
        }

        String lower = line.toLowerCase(Locale.ROOT);
        if (EMPTY.matcher(line).matches() || lower.contains("you are not in a party")
                || lower.contains("you are not currently in a party")) {
            Consumer<Result> cb = callback;
            callback = null;
            lines.clear();
            if (inside) {
                inside = false;
                waitClosingBarOnly = true;
            } else {
                expecting = false;
            }
            if (cb != null) cb.accept(new Result(true, Set.of(), List.of()));
            return true;
        }

        if (BAR.matcher(line).matches()) {
            if (!inside) {
                inside = true;
                lines.clear();
                return true;
            }
            List<String> snapshot = new ArrayList<>(lines);
            Consumer<Result> cb = callback;
            cancel();
            if (cb != null) cb.accept(new Result(false, parseMembers(snapshot), snapshot));
            return true;
        }

        if (inside) {
            lines.add(line);
            return true;
        }
        return false;
    }

    public boolean looksLikePartyListPacket(List<String> packetLines) {
        for (String line : packetLines) {
            if (EMPTY.matcher(line).matches() || HEADER.matcher(line).matches() || ROLE.matcher(line).matches()) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> parseMembers(List<String> snapshot) {
        Set<String> members = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String line : snapshot) {
            var role = ROLE.matcher(line);
            if (!role.matches()) continue;
            for (String entry : role.group(2).split("[●•]")) {
                if (entry.isBlank()) continue;
                var name = NAME.matcher(entry.strip());
                if (name.matches()) {
                    members.add(name.group(1));
                }
            }
        }
        return members;
    }
}