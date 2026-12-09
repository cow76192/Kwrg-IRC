package me.cookie.kwrg.gui.component.refill;

import me.cookie.kwrg.gui.component.route.RouteButtonComponent;
import me.cookie.kwrg.gui.component.route.SearchSelectionPane;
import me.cookie.kwrg.irc.manager.RefillManager;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

public final class ItemSelectionPane extends SearchSelectionPane<RefillManager.Item> {
    private static final List<RefillManager.Item> ITEMS = List.of(RefillManager.Item.values());

    private final RefillManager.Item current;
    private final Consumer<RefillManager.Item> changed;

    public ItemSelectionPane(RouteButtonComponent source, RefillManager.Item current, Consumer<RefillManager.Item> changed) {
        super(source, "选择物品", current == null ? "选择物品" : current.label(), "搜索物品名称 / ID", 14);
        this.current = current;
        this.changed = changed;
    }

    @Override
    protected List<RefillManager.Item> find(String query) {
        String filter = query.strip().toUpperCase(Locale.ROOT);
        return ITEMS.stream().filter(item -> item.name().contains(filter) || item.label().contains(filter)).toList();
    }

    @Override
    protected String label(RefillManager.Item item) { return item.label(); }

    @Override
    protected boolean selected(RefillManager.Item item) { return current == item; }

    @Override
    protected void select(RefillManager.Item item) {
        changed.accept(item);
        close();
    }

    @Override
    protected String status() { return "末影珍珠和箭毒"; }
}
