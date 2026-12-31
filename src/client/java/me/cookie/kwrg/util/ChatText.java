package me.cookie.kwrg.util;

import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 发送前的文字替换和显示时的点击事件使用相同的链接边界。 */
public final class ChatText {
    // 不吞掉相邻的 SVG 私用区占位字符、聊天颜色码及中文标点。
    static final Pattern URL = Pattern.compile("https?://[\\p{L}\\p{N}\\p{M}._~:/?#\\[\\]@!$&'()*+,;=%-]+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SHORTCODE = Pattern.compile(":([a-zA-Z0-9_+-]+):");
    private static final Pattern CHAT_COMMAND_PREFIX = Pattern.compile(
            "/?(?:(?:ac|pc|pchat|r|reply) +|(?:msg|message|tell|w|whisper) +\\S+ +|(?:p|party) +chat +)",
            Pattern.CASE_INSENSITIVE);

    private ChatText() {}

    // 客户端指令通常不带斜杠。/ic 和 /icall 由各自的 IRC 命令回调处理。
    public static int commandBodyStart(String command) {
        Matcher prefix = CHAT_COMMAND_PREFIX.matcher(command);
        return prefix.lookingAt() && prefix.end() < command.length() ? prefix.end() : -1;
    }

    public static String outsideLinks(String text, UnaryOperator<String> transform) {
        if (!text.contains("://")) return transform.apply(text);
        Matcher links = URL.matcher(text);
        if (!links.find()) return transform.apply(text);
        StringBuilder result = new StringBuilder(text.length());
        int cursor = 0;
        do {
            if (cursor < links.start()) result.append(transform.apply(text.substring(cursor, links.start())));
            result.append(text, links.start(), links.end());
            cursor = links.end();
        } while (links.find());
        if (cursor < text.length()) result.append(transform.apply(text.substring(cursor)));
        return result.toString();
    }

    public static boolean endsInLink(String text) {
        if (!text.contains("://")) return false;
        Matcher links = URL.matcher(text);
        while (links.find()) {
            if (links.end() == text.length()) return true;
        }
        return false;
    }

    static String replaceShortcodes(String text, Map<String, String> emoji) {
        if (text == null || text.indexOf(':') < 0 || emoji.isEmpty()) return text;
        return outsideLinks(text, part -> SHORTCODE.matcher(part).replaceAll(match ->
                Matcher.quoteReplacement(emoji.getOrDefault(match.group(1), match.group()))));
    }
}
