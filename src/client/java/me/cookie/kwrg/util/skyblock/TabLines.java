package me.cookie.kwrg.util.skyblock;

import me.cookie.kwrg.mixin.accessor.HudTabListAccessor;
import me.cookie.kwrg.mixin.accessor.PlayerTabOverlayAccessor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

public final class TabLines {

    private static List<String> entries = List.of();
    private static List<String> sections = List.of();

    private TabLines() {
    }

    public static List<String> entries() {
        return entries;
    }

    public static List<String> sections() {
        return sections;
    }

    public static List<String> all() {
        if (sections.isEmpty()) return entries;
        if (entries.isEmpty()) return sections;
        List<String> merged = new ArrayList<>(entries.size() + sections.size());
        merged.addAll(entries);
        merged.addAll(sections);
        return merged;
    }

    public static void refresh() {
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) {
            clear();
            return;
        }

        List<String> names = new ArrayList<>();
        for (PlayerInfo info : connection.getOnlinePlayers()) {
            Component display = info.getTabListDisplayName();
            if (display == null) continue;
            names.add(ChatFormatting.stripFormatting(display.getString()).trim());
        }
        entries = List.copyOf(names);

        List<String> lines = new ArrayList<>();
        if (mc.gui != null && mc.gui.hud instanceof HudTabListAccessor accessor) {
            Object overlay = accessor.kwrg$getTabList();
            if (overlay instanceof PlayerTabOverlayAccessor overlayAccessor) {
                append(lines, overlayAccessor.kwrg$getHeader());
                append(lines, overlayAccessor.kwrg$getFooter());
            }
        }
        sections = List.copyOf(lines);
    }

    private static void append(List<String> lines, Component component) {
        if (component == null) return;
        String text = ChatFormatting.stripFormatting(component.getString());
        if (text == null) return;
        for (String line : text.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) lines.add(trimmed);
        }
    }

    public static void clear() {
        entries = List.of();
        sections = List.of();
    }
}
