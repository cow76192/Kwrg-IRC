package me.cookie.kwrg.util;

import java.util.List;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;

public final class ChatButton {

    private ChatButton() {
    }

    public static void append(List<ChatNotifier.AnimatedSegment> segments, String label, String command, String hover) {
        segments.add(new ChatNotifier.AnimatedSegment(" ", "", true));
        segments.add(new ChatNotifier.AnimatedSegment(label, "", true, style(0xFF9FB6CC, command, hover)));
    }

    private static Style style(int color, String command, String hover) {
        return Style.EMPTY
                .withColor(color)
                .withBold(true)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(hover)));
    }
}
