package me.cookie.kwrg.irc;

import me.cookie.kwrg.irc.manager.BroadcastProtocol;
import me.cookie.kwrg.irc.manager.ChatWaypointManager;
import me.cookie.kwrg.irc.manager.WaypointManager;
import me.cookie.kwrg.module.modules.functions.ChatSuffixModule;
import me.cookie.kwrg.util.ChatNotifier;
import me.cookie.kwrg.util.ColorUtil;
import me.cookie.kwrg.util.skyblock.HypixelText;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Regression tests for ChatSuffix + Broadcast [join], ChatSuffix + Waypoint [show waypoints], and chat URL parsing. */
public final class ChatFeatureTest {

    private static final Pattern STRICT_LEGACY_BROADCAST = Pattern.compile(
            "\\[(MINESHAFT|VOLCANO|TEST)] (.+?) @ ([\\w.-]{1,64})(?: \\| .*)? #KW2-([0-9a-f]{16})");

    private record Leaf(String text, Style style) {}

    private static List<Leaf> leaves(Component component) {
        List<Leaf> out = new ArrayList<>();
        component.visit((style, text) -> {
            if (!text.isEmpty()) out.add(new Leaf(text, style));
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }

    private static Leaf findButton(Component component, String label) {
        for (Leaf leaf : leaves(component)) {
            if (label.equals(leaf.text())) return leaf;
        }
        return null;
    }

    private static void assertButton(Component component, String label, String expectedCommand) {
        Leaf button = findButton(component, label);
        if (button == null) {
            throw new AssertionError("Missing button " + label + " in component: " + component.getString());
        }
        Style style = button.style();
        if (!style.isBold() || !style.isUnderlined()) {
            throw new AssertionError("Button style missing bold/underline for " + label + ": " + style);
        }
        if (!(style.getClickEvent() instanceof ClickEvent.RunCommand(String command)) || !expectedCommand.equals(command)) {
            throw new AssertionError("Expected command '" + expectedCommand + "', got: " + style.getClickEvent());
        }
        if (!(style.getHoverEvent() instanceof HoverEvent.ShowText)) {
            throw new AssertionError("Missing hover text for button " + label);
        }
    }

    private static List<String> openUrlTexts(Component component, String expectedUri) {
        List<String> matched = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        URI currentUri = null;
        for (Leaf leaf : leaves(component)) {
            URI uri = leaf.style().getClickEvent() instanceof ClickEvent.OpenUrl(URI target) ? target : null;
            if (uri != null && uri.equals(currentUri)) {
                current.append(leaf.text());
            } else {
                if (currentUri != null && (expectedUri == null || expectedUri.equals(currentUri.toString()))) {
                    matched.add(current.toString());
                }
                current.setLength(0);
                currentUri = uri;
                if (uri != null) current.append(leaf.text());
            }
        }
        if (currentUri != null && (expectedUri == null || expectedUri.equals(currentUri.toString()))) {
            matched.add(current.toString());
        }
        return matched;
    }

    private static void configureSuffix(boolean enabled, boolean follow, String prefix, String suffix) {
        ChatSuffixModule.Settings s = ChatSuffixModule.CONFIG.get();
        s.chatSuffixEnabled = enabled;
        s.chatSuffixFollowMessageStyle = follow;
        s.chatSuffixPrefix = prefix;
        s.chatSuffix = suffix;
        s.chatSuffixPublicChat = false;
    }

    private static void assertCoords(String input, int x, int y, int z) {
        int[] parsed = ChatWaypointManager.parse(input);
        int[] expected = {x, y, z};
        if (!Arrays.equals(parsed, expected)) {
            throw new AssertionError("Expected " + Arrays.toString(expected) + " for '" + input + "', got " + Arrays.toString(parsed));
        }
    }

    private static void testBroadcastWithChatSuffix() {
        String id = "0123456789abcdef";
        String openPayload = "§b§l[TEST]§r §b§lHub§r §8@ §amini1 §8#KW2-" + id;
        String closedPayload = "§7[TEST] closed §8@ §7mini1 §8#KW2-" + id;

        // 1. Undecorated broadcast payload stays 100% compatible with unmodified/strict clients
        assert STRICT_LEGACY_BROADCAST.matcher(HypixelText.strip(openPayload)).matches();
        assert STRICT_LEGACY_BROADCAST.matcher(HypixelText.strip(closedPayload)).matches();

        // 2. Receiver renders [join] for clean broadcast (and strips #KW2-id)
        var openSegments = IrcMessageHandler.buildFormattedSegments("", "&b[MVP+]", "", "Alice", "", openPayload, "", "");
        Component openComponent = ChatNotifier.buildSegmentsComponent(openSegments);
        assert !openComponent.getString().contains("#KW2-" + id) : openComponent.getString();
        assertButton(openComponent, "[join]", "/irc broadcast join Alice " + id);

        // 3. Receiver also handles broadcasts decorated by older clients with ChatSuffix enabled (both follow modes)
        for (boolean follow : List.of(false, true)) {
            for (String prefix : List.of("", "&a[Cute] ", "nya", "「喵」")) {
                for (String suffix : List.of("&o&d喵~", "&dCiallo～(∠・ω< )⌒★", "&a(´・ω・`)", "&c♥", "...喵~")) {
                    me.cookie.kwrg.irc.manager.BroadcastManager.reset();
                    configureSuffix(true, follow, prefix, suffix);
                    ChatSuffixModule.IrcDecoration dec = ChatSuffixModule.decorateIrc(openPayload);
                    var segs = IrcMessageHandler.buildFormattedSegments(
                            "", "&b[MVP+]", "", "Alice", "rainbow", dec.content(), dec.prefix(), dec.suffix());
                    Component comp = ChatNotifier.buildSegmentsComponent(segs);
                    assert !comp.getString().contains("#KW2-" + id) : "tag leaked: " + comp.getString();
                    assertButton(comp, "[join]", "/irc broadcast join Alice " + id);

                    ChatSuffixModule.IrcDecoration closedDec = ChatSuffixModule.decorateIrc(closedPayload);
                    var closedSegs = IrcMessageHandler.buildFormattedSegments(
                            "", "&b[MVP+]", "", "Alice", "", closedDec.content(), closedDec.prefix(), closedDec.suffix());
                    Component closedComp = ChatNotifier.buildSegmentsComponent(closedSegs);
                    assert findButton(closedComp, "[join]") == null : "closed broadcast must not show [join]";
                    assert !closedComp.getString().contains("#KW2-" + id) : "closed tag leaked";
                }
            }
        }

        // Channel broadcasts must not show [join]
        var channelSegs = IrcMessageHandler.buildFormattedSegments("team", "", "", "Alice", "", openPayload, "", "");
        assert findButton(ChatNotifier.buildSegmentsComponent(channelSegs), "[join]") == null;
    }

    private static void testWaypointWithChatSuffix() {
        List<String> presets = List.of(
                "&o&d喵~", "&o&d meow~", "&dCiallo～(∠・ω< )⌒★", "&o&l&b喵呜~",
                "&6nya~", "&d✧˖°", "&a(´・ω・`)", "&c♥", "&b❀", "&5♡",
                "...喵~", "._.", "233", "[喵~]"
        );
        List<String> prefixes = List.of("", "&a[Cute] ", "nya", "Meow:", "pre.", "「喵」", "1.");

        String labeled = WaypointManager.formatCoordMessage(100, 64, -200);
        String withLocation = labeled + " | crystal_hollows @ mini1";
        String bare = "100 64 -200";

        for (boolean follow : List.of(false, true)) {
            for (String prefix : prefixes) {
                for (String suffix : presets) {
                    configureSuffix(true, follow, prefix, suffix);
                    for (String msg : List.of(labeled, withLocation, bare)) {
                        // Skip bare + numeric suffix/prefix combinations that legitimately form 4 numbers
                        if (msg.equals(bare) && (suffix.equals("233") || prefix.equals("1."))) continue;

                        ChatSuffixModule.IrcDecoration dec = ChatSuffixModule.decorateIrc(msg);
                        var segs = IrcMessageHandler.buildFormattedSegments(
                                "", "&b[MVP+]", "", "Alice", follow ? "rainbow" : "",
                                dec.content(), dec.prefix(), dec.suffix());
                        Component comp = ChatNotifier.buildSegmentsComponent(segs);
                        assertButton(comp, "[show waypoints]", "/irc waypoint chat 100 64 -200 [MVP+] Alice");
                    }
                }
            }
        }

        // Legacy/old-client messages where prefix/suffix were concatenated directly into content without spacing
        assertCoords("100 64 -200喵~", 100, 64, -200);
        assertCoords("100 64 -200 meow~", 100, 64, -200);
        assertCoords("[Cute]100 64 -200 Ciallo～(∠・ω< )⌒★", 100, 64, -200);
        assertCoords("坐标:100 64 -200(´・ω・`)", 100, 64, -200);
        assertCoords("nyax: 100 y: 64 z: -200 meow~", 100, 64, -200);
        assertCoords("Meow:x: 100 y: 64 z: -200", 100, 64, -200);
        assertCoords("pre.x: 100 y: 64 z: -200 | hub @ mini1", 100, 64, -200);
        assertCoords("x: 100 y: 64 z: -200._.", 100, 64, -200);
        assertCoords("x: 100 y: 64 z: -200...喵~", 100, 64, -200);
        assertCoords("-12.4 64.9 300.1喵~", -13, 64, 300);
        assertCoords("[Cute]-100 64 -200喵~", -100, 64, -200);
        assertCoords("喵-100 64 -200 meow~", -100, 64, -200);

        // False-positive rejections
        for (String nonCoord : List.of(
                "100 64",
                "100 64 -200 50",
                "50 100 64 -200",
                "12:30 45 60",
                "v1 2 3",
                "https://example.com/100 64 -200",
                "100.1.2 64 -200",
                "x: 999999999 y: 64 z: -200",
                "[MINESHAFT] TOPAZ 1 @ mini1 | Lapis×2",
                "hello world 喵~")) {
            assert ChatWaypointManager.parse(nonCoord) == null : "False positive on: " + nonCoord;
        }
    }

    private static void testChatLinkParsing() {
        // 1. Plain http and https links
        Component simple = ChatNotifier.parseUrls(Component.literal("visit https://example.com/docs?a=1&b=2#top now"));
        assert openUrlTexts(simple, "https://example.com/docs?a=1&b=2#top").equals(List.of("https://example.com/docs?a=1&b=2#top"));
        assert simple.getString().equals("visit https://example.com/docs?a=1&b=2#top now");

        // 2. Multiple links in one message
        Component multi = ChatNotifier.parseUrls(Component.literal("a http://foo.test:8080/x, b https://bar.test/y%20z!"));
        assert openUrlTexts(multi, "http://foo.test:8080/x").equals(List.of("http://foo.test:8080/x"));
        assert openUrlTexts(multi, "https://bar.test/y%20z").equals(List.of("https://bar.test/y%20z"));
        assert multi.getString().equals("a http://foo.test:8080/x, b https://bar.test/y%20z!");

        // 3. Trailing punctuation & enclosing parens/brackets trimmed cleanly
        for (String[] pair : new String[][]{
                {"see https://example.com/page.", "https://example.com/page"},
                {"(https://example.com/page)", "https://example.com/page"},
                {"[https://example.com/page]", "https://example.com/page"},
                {"'https://example.com/page'", "https://example.com/page"},
                {"https://example.com/page;", "https://example.com/page"},
                {"https://example.com/page:", "https://example.com/page"},
                {"https://example.com/page?", "https://example.com/page"},
                {"https://example.com/page!", "https://example.com/page"},
                {"https://example.com(´・ω・`)", "https://example.com"},
                {"https://example.com[喵~]", "https://example.com"},
                {"https://example.com(uwu)", "https://example.com"},
                {"https://example.com[uwu]", "https://example.com"},
                {"https://example.com喵~", "https://example.com"},
                {"https://example.com§o§d喵~§r", "https://example.com"},
        }) {
            Component parsed = ChatNotifier.parseUrls(Component.literal(pair[0]));
            assert parsed.getString().equals(pair[0]) : "text altered: " + parsed.getString();
            List<String> urls = openUrlTexts(parsed, pair[1]);
            assert urls.equals(List.of(pair[1])) : "Input '" + pair[0] + "' expected '" + pair[1] + "', got " + urls;
        }

        // 4. Balanced parentheses (Wikipedia) and IPv6 host preserved
        String wiki = "https://en.wikipedia.org/wiki/Minecraft_(video_game)";
        Component wikiComp = ChatNotifier.parseUrls(Component.literal("(" + wiki + ")."));
        assert openUrlTexts(wikiComp, wiki).equals(List.of(wiki)) : openUrlTexts(wikiComp, null);

        String ipv6 = "http://[::1]:8080/status";
        Component ipv6Comp = ChatNotifier.parseUrls(Component.literal("api " + ipv6 + "!"));
        assert openUrlTexts(ipv6Comp, ipv6).equals(List.of(ipv6)) : openUrlTexts(ipv6Comp, null);

        // 5. Legacy § color before URL is preserved on the clickable URL segment
        Component colored = ChatNotifier.parseUrls(Component.literal("§bhttps://example.com §rhello"));
        boolean foundColoredUrl = false;
        for (Leaf leaf : leaves(colored)) {
            if ("https://example.com".equals(leaf.text())) {
                assert leaf.style().getColor() != null
                        && leaf.style().getColor().equals(TextColor.fromLegacyFormat(ChatFormatting.AQUA))
                        : "Expected AQUA color on URL, got: " + leaf.style();
                assert leaf.style().getClickEvent() instanceof ClickEvent.OpenUrl(URI u)
                        && "https://example.com".equals(u.toString());
                foundColoredUrl = true;
            }
        }
        assert foundColoredUrl : "URL leaf not found";

        // 6. Rainbow / multi-part styled text preserves per-character RGB and applies OpenUrl across all URL chars
        Component rainbow = ChatNotifier.parseUrls(ColorUtil.applyStyle("link https://example.com/ok end", "rainbow"));
        assert openUrlTexts(rainbow, "https://example.com/ok").equals(List.of("https://example.com/ok"));
        for (Leaf leaf : leaves(rainbow)) {
            assert leaf.style().getColor() != null : "Rainbow color lost on: " + leaf.text();
        }

        // 7. Invalid / bare schemes are not linkified
        for (String invalid : List.of("https://", "http://", "https:///nohost", "no links here")) {
            Component parsed = ChatNotifier.parseUrls(Component.literal(invalid));
            assert openUrlTexts(parsed, null).isEmpty() : "Should not linkify: " + invalid;
        }

        // 8. Coexistence: URL + Waypoint button + ChatSuffix in the same IRC message
        configureSuffix(true, true, "nya", "(´・ω・`)");
        ChatSuffixModule.IrcDecoration dec = ChatSuffixModule.decorateIrc("see https://example.com x: 100 y: 64 z: -200");
        var segs = IrcMessageHandler.buildFormattedSegments(
                "", "&a[VIP]", "", "Bob", "rainbow", dec.content(), dec.prefix(), dec.suffix());
        Component combined = ChatNotifier.buildSegmentsComponent(segs);
        assert openUrlTexts(combined, "https://example.com").equals(List.of("https://example.com"));
        assertButton(combined, "[show waypoints]", "/irc waypoint chat 100 64 -200 [VIP] Bob");

        // 9. Existing ClickEvent on a component is never overwritten by parseUrls (including after §r reset)
        Style existing = Style.EMPTY.withClickEvent(new ClickEvent.RunCommand("/irc test"));
        Component existingBtn = ChatNotifier.parseUrls(Component.literal("https://example.com").setStyle(existing));
        List<Leaf> btnLeaves = leaves(existingBtn);
        assert btnLeaves.size() == 1
                && btnLeaves.getFirst().style().getClickEvent() instanceof ClickEvent.RunCommand(String cmd)
                && "/irc test".equals(cmd);

        Component resetPreservesBase = ChatNotifier.parseUrls(
                Component.literal("§e[btn]§r tail https://example.com").setStyle(existing));
        for (Leaf leaf : leaves(resetPreservesBase)) {
            assert leaf.style().getClickEvent() instanceof ClickEvent.RunCommand(String cmd2)
                    && "/irc test".equals(cmd2) : "Base click event lost after §r on leaf: " + leaf;
        }
        assert openUrlTexts(resetPreservesBase, null).isEmpty();
    }

    public static void main(String[] args) {
        if (!ChatFeatureTest.class.desiredAssertionStatus()) throw new AssertionError("Assertions required");
        testBroadcastWithChatSuffix();
        testWaypointWithChatSuffix();
        testChatLinkParsing();
        me.cookie.kwrg.irc.manager.BroadcastManagerTest.run();
        System.out.println("ChatFeature checks passed");
    }
}
