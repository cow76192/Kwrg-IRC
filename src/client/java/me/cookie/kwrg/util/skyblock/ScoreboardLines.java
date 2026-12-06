package me.cookie.kwrg.util.skyblock;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.TeamColor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class ScoreboardLines {

    private static final Comparator<PlayerScoreEntry> ORDER = Comparator
            .comparing(PlayerScoreEntry::value)
            .reversed()
            .thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER);

    private static List<String> plain = List.of();
    private static List<String> raw = List.of();
    private static String title = "";

    private ScoreboardLines() {
    }

    public static List<String> plain() {
        return plain;
    }

    public static List<String> raw() {
        return raw;
    }

    public static String title() {
        return title;
    }

    public static void refresh() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            clear();
            return;
        }

        Scoreboard scoreboard = mc.level.getScoreboard();
        Objective objective = objective(scoreboard, mc);
        if (objective == null) {
            clear();
            return;
        }

        NumberFormat format = objective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
        List<Component> components = new ArrayList<>();
        scoreboard.listPlayerScores(objective).stream()
                .filter(entry -> !entry.isHidden())
                .sorted(ORDER)
                .limit(15L)
                .forEach(entry -> {
                    PlayerTeam team = scoreboard.getPlayersTeam(entry.owner());
                    components.add(Component.empty()
                            .append(entry.ownerName())
                            .append(PlayerTeam.formatNameForTeam(team, entry.ownerName()))
                            .append(entry.formatValue(format)));
                });

        List<String> raws = new ArrayList<>(components.size());
        List<String> plains = new ArrayList<>(components.size());
        for (Component component : components) {
            String text = component.getString();
            raws.add(text);
            plains.add(ChatFormatting.stripFormatting(text));
        }

        raw = List.copyOf(raws);
        plain = List.copyOf(plains);
        title = ChatFormatting.stripFormatting(objective.getDisplayName().getString());
    }

    private static Objective objective(Scoreboard scoreboard, Minecraft mc) {
        PlayerTeam team = scoreboard.getPlayersTeam(mc.player.getScoreboardName());
        if (team != null) {
            DisplaySlot slot = team.getColor().map(TeamColor::displaySlot).orElse(null);
            if (slot != null) {
                Objective objective = scoreboard.getDisplayObjective(slot);
                if (objective != null) return objective;
            }
        }
        return scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
    }

    public static void clear() {
        plain = List.of();
        raw = List.of();
        title = "";
    }
}
