package me.cookie.kwrg.gui.component.waypoint;

import me.cookie.kwrg.gui.component.route.RouteButtonComponent;
import me.cookie.kwrg.gui.component.route.SearchSelectionPane;
import me.cookie.kwrg.util.skyblock.SkyblockIsland;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

public final class RegionSelectionPane extends SearchSelectionPane<SkyblockIsland> {
    private final Set<String> selected;
    private final Predicate<Set<String>> changed;
    private String error = "";

    public RegionSelectionPane(RouteButtonComponent source, Set<String> selected, Predicate<Set<String>> changed) {
        super(source, "生效区域 · 可多选", "生效区域", "搜索岛屿名称 / ID", 18);
        this.selected = new LinkedHashSet<>(selected.isEmpty() ? Set.of("all") : selected);
        this.changed = changed;
    }

    @Override
    protected List<SkyblockIsland> find(String query) { return SkyblockIsland.search(query); }

    @Override
    protected String label(SkyblockIsland island) { return island.name(); }

    @Override
    protected boolean selected(SkyblockIsland island) { return selected.contains(island.id()); }

    @Override
    protected String status() {
        return selected.contains("all") ? "所有区域均生效" : "已选 " + selected.size() + " 个区域";
    }

    @Override
    protected String error() { return error; }

    @Override
    protected void select(SkyblockIsland island) {
        Set<String> next = new LinkedHashSet<>(selected);
        String id = island.id();
        if (id.equals("all")) {
            next.clear();
        } else {
            next.remove("all");
            if (!next.add(id)) next.remove(id);
        }
        if (next.isEmpty()) next.add("all");

        if (changed.test(Set.copyOf(next))) {
            selected.clear();
            selected.addAll(next);
            error = "";
        } else {
            error = "保存失败，已恢复原区域";
        }
    }
}
