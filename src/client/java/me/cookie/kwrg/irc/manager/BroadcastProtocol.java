package me.cookie.kwrg.irc.manager;

import java.util.UUID;
import java.util.regex.Pattern;

public class BroadcastProtocol {
    private static final String VERSION = "KW2";
    private static final String ID = "[0-9a-f]{16}";
    private static final Pattern CONTROL = Pattern.compile("\\[" + VERSION + " ([A-Z]+) (" + ID + ") (" + ID + ")\\]");
    private static final Pattern PUBLIC = Pattern.compile(
            "\\[(MINESHAFT|VOLCANO|TEST)] ([^@|\\r\\n]+?) @ ([\\w.-]{1,64})(?: \\| .*?)? #" + VERSION + "-(" + ID + ")(?![0-9a-fA-F])");
    private static final Pattern TRAILER = Pattern.compile(" (?:§8)?#" + VERSION + "-" + ID + "(?![0-9a-fA-F])");

    enum Action { JOIN, QUEUED, FULL, CLOSED, CANCEL, WARP, FAILED }

    record Ticket(String listing, String request) {
        String message(Action action) {
            return new Control(action, this).encode();
        }
    }

    record Control(Action action, Ticket ticket) {
        String encode() {
            return "[" + VERSION + " " + action + " " + ticket.listing + " " + ticket.request + "]";
        }
    }

    public record Listing(String area, String server, String id, boolean closed) {}

    static String id() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    static Control parse(String message) {
        var m = CONTROL.matcher(message);
        if (!m.matches()) return null;
        try {
            return new Control(Action.valueOf(m.group(1)), new Ticket(m.group(2), m.group(3)));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static String tag(String body, String id) {
        return body + " §8#" + VERSION + "-" + id;
    }

    public static Listing listing(String plain) {
        if (plain == null) return null;
        var m = PUBLIC.matcher(plain.strip());
        return m.find() ? new Listing(m.group(1), m.group(3), m.group(4), m.group(2).equals("closed")) : null;
    }

    public static String display(String body) {
        return TRAILER.matcher(body).replaceFirst("");
    }

    private BroadcastProtocol() {}
}