package me.cookie.kwrg.irc.manager;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** One /pl response. A partial roster never authorizes a command. */
final class PartyListQuery {
    static final String PLAYER = "(?:\\[[^\\]]+\\]\\s*)?([A-Za-z0-9_]{1,16})";
    private static final Pattern EMPTY = Pattern.compile("(?i)You are not (?:currently )?in a party[.!]?");
    private static final Pattern HEADER = Pattern.compile("(?i)Party Members \\((\\d{1,3})\\):?");
    private static final Pattern ROLE = Pattern.compile("(?i)Party (Leader|Moderators|Members):\\s*(.*)");
    private static final Pattern NAME = Pattern.compile(PLAYER);
    private static final Pattern BAR = Pattern.compile("-{3,}");

    enum Result { OTHER, MORE, EMPTY, COMPLETE, INVALID }

    final long deadline;
    final Set<String> members = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    String leader;
    boolean shared;
    boolean swallowed;
    private boolean started;
    private int count = -1;

    PartyListQuery(long now, boolean shared) {
        deadline = now + 4_000;
        this.shared = shared;
    }

    boolean hasHeader() {
        return count >= 0;
    }

    boolean hasNonEmptyHeader() {
        return count > 0;
    }

    Result read(String line) {
        if (EMPTY.matcher(line).matches()) return count < 0 ? Result.EMPTY : Result.INVALID;
        if (BAR.matcher(line).matches()) {
            if (count < 0) {
                started = true;
                return Result.MORE;
            }
            return leader != null && count == members.size() ? Result.COMPLETE : Result.INVALID;
        }
        var header = HEADER.matcher(line);
        if (header.matches()) {
            if (!started || count >= 0) return Result.INVALID;
            count = Integer.parseInt(header.group(1));
            return Result.MORE;
        }
        var role = ROLE.matcher(line);
        if (!role.matches()) {
            return Result.OTHER;
        }
        if (count <= 0) return Result.INVALID;
        boolean isLeader = role.group(1).equalsIgnoreCase("Leader");
        for (String entry : role.group(2).split("[●•]")) {
            if (entry.isBlank()) continue;
            var name = NAME.matcher(entry.strip());
            if (!name.matches() || !members.add(name.group(1)) || members.size() > count) return Result.INVALID;
            if (isLeader) {
                if (leader != null) return Result.INVALID;
                leader = name.group(1);
            }
        }
        return Result.MORE;
    }
}
