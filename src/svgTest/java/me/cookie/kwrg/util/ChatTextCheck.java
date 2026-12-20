package me.cookie.kwrg.util;

import java.util.Map;

public final class ChatTextCheck {
    private ChatTextCheck() {}

    public static void run() {
        String url = "HTTPS://example.com:8080/Player/:smile:?id=:smile:&a=Test#fragment";
        var emoji = Map.of("smile", "😄");
        String text = ":smile: " + url + "\uE000:smile: https://例子.cn/:smile: :unknown:";
        check(ChatText.replaceShortcodes(text, emoji).equals("😄 " + url + "\uE000😄 https://例子.cn/:smile: :unknown:"),
                "只替换链接外的表情，SVG 占位符结束链接");
        check(ChatText.outsideLinks("a" + url + " b", String::toUpperCase).equals("A" + url + " B"),
                "链接大小写不受文字样式影响");
        check(ChatText.endsInLink("文字 " + url) && !ChatText.endsInLink(url + " 文字"), "后缀与链接的边界");
        for (String prefix : new String[]{"pc ", "/pc ", "msg Player ", "/MSG  Player  ", "party chat ", "w Player "}) {
            check(ChatText.commandBodyStart(prefix + text) == prefix.length(), "不改动指令和收件人 " + prefix);
        }
        for (String command : new String[]{"ic :smile:", "/icall :smile:", "msg Player", "pc", "chat irc", "other :smile:"}) {
            check(ChatText.commandBodyStart(command) == -1, "跳过非聊天命令和不完整命令 " + command);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
