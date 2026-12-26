package me.cookie.kwrg.irc.manager;

import java.util.UUID;
import java.util.regex.Pattern;

/** The listing identifies a public button. Each click gets a separate private conversation. */
public final class BroadcastProtocol {
    // Include the protocol version on the public button as well as in private messages.
    private static final String VERSION = "KW2";
    static final int MAX_WARP_ATTEMPTS = 2;
    private static final String ID = "[0-9a-f]{16}";
    private static final Pattern CONTROL = Pattern.compile("\\[" + VERSION + " ([A-Z]+) (" + ID + ") (" + ID + ")(?: ([1-9]))?\\]");
    private static final Pattern PUBLIC = Pattern.compile(
            "\\[(MINESHAFT|VOLCANO|TEST)] ([^@|\\r\\n]+?) @ ([\\w.-]{1,64})(?: \\| .*?)? #" + VERSION + "-(" + ID + ")(?![0-9a-fA-F])");
    private static final Pattern TRAILER = Pattern.compile(" (?:§8)?#" + VERSION + "-" + ID + "(?![0-9a-fA-F])");

    enum Action { JOIN, QUEUED, FULL, CLOSED, CANCEL, WARP, ARRIVED, FAILED }

    record Ticket(String listing, String request) {
        String message(Action action) {
            return message(action, 0);
        }

        String message(Action action, int attempt) {
            return new Control(action, this, attempt).encode();
        }
    }

    record Control(Action action, Ticket ticket, int warpAttempt) {
        Control {
            boolean warp = action == Action.WARP || action == Action.ARRIVED;
            if (warp ? warpAttempt < 1 || warpAttempt > MAX_WARP_ATTEMPTS : warpAttempt != 0) {
                throw new IllegalArgumentException("Invalid attempt for " + action);
            }
        }

        String encode() {
            String suffix = warpAttempt == 0 ? "" : " " + warpAttempt;
            return "[" + VERSION + " " + action + " " + ticket.listing + " " + ticket.request + suffix + "]";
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
            int attempt = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
            return new Control(Action.valueOf(m.group(1)), new Ticket(m.group(2), m.group(3)), attempt);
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
