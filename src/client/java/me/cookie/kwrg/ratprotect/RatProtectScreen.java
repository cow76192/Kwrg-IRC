package me.cookie.kwrg.ratprotect;

import me.cookie.kwrg.gui.IrcScreen;
import me.cookie.kwrg.gui.OverlayScreen;
import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.gui.component.ScrollbarDrag;
import me.cookie.kwrg.gui.component.route.RouteButtonComponent;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.RenderUtil;
import me.cookie.kwrg.ratprotect.AccessAudit.Event;
import me.cookie.kwrg.ratprotect.AccessAudit.Method;
import me.cookie.kwrg.ratprotect.ModSources.Identity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.util.Mth;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Shares PointCollectionScreen's host, panel layout, controls, theming and scrollbar. */
public final class RatProtectScreen extends OverlayScreen {
    private enum Tab {
        HISTORY("访问"), BLOCKS("拦截"), PINS("白名单");
        final String label;
        Tab(String label) { this.label = label; }
    }
    record ModListEntry(Identity mod, boolean pinned, boolean blocked, Event latestBlock) {}
    private record Row(Identity mod, Event event, Event latestBlock, boolean pinned, boolean blocked, RouteButtonComponent surface) {}
    private static final int ROW = 54;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private final RouteButtonComponent[] tabs = {new RouteButtonComponent(), new RouteButtonComponent(), new RouteButtonComponent()};
    private final RouteButtonComponent confirm = new RouteButtonComponent();
    private final RouteButtonComponent cancel = new RouteButtonComponent();
    private final ScrollbarDrag scrollbar = new ScrollbarDrag();
    private final List<Row> rows = new ArrayList<>();
    private final CompletableFuture<Set<Identity>> catalog;
    private Tab tab = Tab.HISTORY;
    private Row selected;
    private int scroll;
    private long refreshedAt, selectedAt, statusUntil;
    private String status = "";
    private boolean statusError;
    private int blockedModCount;
    private boolean approving;

    public RatProtectScreen(IrcScreen host, PanelItemComponent source, float x, float y) {
        super(host, source, x, y);
        catalog = CompletableFuture.supplyAsync(() -> RatProtect.sources().installed());
        refresh();
    }

    public static void openFrom(PanelItemComponent source) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            IrcScreen screen = IrcScreen.getCurrentScreen();
            if (screen == null || mc.gui.screen() != screen) {
                screen = new IrcScreen();
                screen.setDirectOpenTarget("functions", "RatProtect");
                mc.gui.setScreen(screen);
            }
            float cx = screen.width / 2f, cy = screen.height / 2f;
            float x = source == null ? cx : source.x() + source.width() / 2f;
            float y = source == null ? cy : source.y() + source.height() / 2f;
            screen.openRatProtectOverlay(cx + (x - cx) * screen.getAnimatedScale(),
                    cy + (y - cy) * screen.getAnimatedScale(), source);
        });
    }

    static List<ModListEntry> sortModList(Set<Identity> pins, Set<Identity> installed, List<Event> history) {
        Map<Identity, Event> latestBlocked = new LinkedHashMap<>();
        for (Event event : history) {
            if (!event.allowed() && event.mod() != null) {
                latestBlocked.putIfAbsent(event.mod(), event);
            }
        }
        var alpha = Comparator.comparing(Identity::label).thenComparing(Identity::sha256);
        List<ModListEntry> result = new ArrayList<>();

        // 1. Authorized mods first
        pins.stream().sorted(alpha)
                .forEach(id -> result.add(new ModListEntry(id, true, false, latestBlocked.get(id))));

        // 2. Blocked (unauthorized) mods second, most recently blocked first
        var blockedOrder = Comparator.<Identity, java.time.Instant>comparing(id -> latestBlocked.get(id).time()).reversed()
                .thenComparing(alpha);
        latestBlocked.keySet().stream()
                .filter(id -> !pins.contains(id))
                .sorted(blockedOrder)
                .forEach(id -> result.add(new ModListEntry(id, false, true, latestBlocked.get(id))));

        // 3. Other installed mods last
        installed.stream()
                .filter(id -> !pins.contains(id) && !latestBlocked.containsKey(id))
                .sorted(alpha)
                .forEach(id -> result.add(new ModListEntry(id, false, false, null)));

        return result;
    }

    private void refresh() {
        refreshedAt = System.nanoTime();
        rows.clear();
        var pins = RatProtect.sources().pins();
        var history = RatProtect.AUDIT.snapshot();
        if (tab == Tab.PINS) {
            Set<Identity> installed = catalog.isCompletedExceptionally() ? Set.of() : catalog.getNow(Set.of());
            List<ModListEntry> entries = sortModList(pins, installed, history);
            int blocked = 0;
            for (ModListEntry entry : entries) {
                if (entry.blocked()) blocked++;
                rows.add(new Row(entry.mod(), null, entry.latestBlock(), entry.pinned(), entry.blocked(), new RouteButtonComponent()));
            }
            blockedModCount = blocked;
        } else {
            for (Event event : history) {
                if (tab == Tab.BLOCKS && event.allowed()) continue;
                rows.add(new Row(event.mod(), event, event.allowed() ? null : event,
                        event.mod() != null && pins.contains(event.mod()), !event.allowed(), new RouteButtonComponent()));
            }
        }
    }

    private int maxScroll() { return Math.max(0, ROW * rows.size() - contentH); }
    private float thumb() { return ScrollbarDrag.thumbHeight(contentH, ROW * rows.size(), 16); }
    private boolean modal() { return selected != null; }

    @Override protected void layout(int width, int height) {
        super.layout(width, height);
        long now = System.nanoTime();
        if (modal() && now - selectedAt >= TimeUnit.SECONDS.toNanos(20)) dismiss();
        if (!modal() && !scrollbar.dragging() && now - refreshedAt >= TimeUnit.SECONDS.toNanos(1)) refresh();
        scroll = Mth.clamp(scroll, 0, maxScroll());
        int right = panelX + panelW - 40;
        for (int i = 0; i < tabs.length; i++) tabs[i].bounds(right - (tabs.length - i) * 51, panelY + 14, 47, 22);
        int y = panelY + panelH - 38;
        confirm.bounds(panelX + panelW / 2 - 101, y, 96, 24);
        cancel.bounds(panelX + panelW / 2 + 5, y, 96, 24);
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).surface().bounds(contentX, contentY + i * ROW - scroll, contentW - 8, ROW - 4);
        }
    }

    @Override protected void renderContent(GuiGraphicsExtractor g, GuiGraphicsExtractor graphics,
                                           int mx, int my, float partialTick, float alpha) {
        if (modal()) {
            renderConfirmation(g, mx, my);
            return;
        }
        String subtitle = tab == Tab.PINS
                ? "已授权 " + RatProtect.sources().pins().size() + " · 已拦截 " + blockedModCount + " · 点击模组核对版本和文件"
                : "本次启动 · " + rows.size() + " 条" + (tab == Tab.BLOCKS ? "拦截" : "访问") + "记录 · 点击查看详情";
        if (tab == Tab.PINS && !catalog.isDone()) subtitle = "正在核对已加载的模组文件…";
        if (tab == Tab.PINS && catalog.isCompletedExceptionally()) subtitle = "读取模组列表失败，仍可撤销授权";
        renderHeader(g, "RatProtect", RenderUtil.fitText(subtitle, contentW - 8, .85f), 16, panelW - 213);
        closeButton.draw(g, "×", false, mx, my);
        for (Tab item : Tab.values()) tabs[item.ordinal()].draw(g, item.label, item == tab, mx, my);
        enableContentScissor(graphics);
        if (rows.isEmpty()) text(g, "暂无记录", contentX + 10, contentY + 12, contentW - 20, GuiThemeService.routeMuted());
        for (Row row : rows) {
            var bounds = row.surface().bounds();
            int y = bounds.y();
            if (y + ROW < contentY || y > contentY + contentH) continue;
            row.surface().draw(g, "", false, mx, my);
            var id = row.mod();
            var event = row.event();
            if (event == null) {
                boolean ok = row.pinned();
                boolean blocked = row.blocked();
                String verdict = ok ? "已授权" : blocked ? "已拦截" : "未授权";
                int verdictColor = ok ? GuiThemeService.routeAccentText()
                        : blocked ? GuiThemeService.dangerText() : GuiThemeService.routeMuted();
                text(g, id == null ? "未知来源" : id.label(), contentX + 10, y + 6, contentW - 78, GuiThemeService.routeTitle());
                text(g, verdict, contentX + contentW - 57, y + 6, 44, verdictColor);
                Event latest = row.latestBlock();
                if (blocked && latest != null) {
                    String line2 = methodTag(latest.method()) + "  " + latest.site();
                    String line3 = latest.caller() != null ? "调用: " + latest.caller() : "SHA-256  " + id.sha256();
                    text(g, line2, contentX + 10, y + 21, contentW - 30, GuiThemeService.dangerText());
                    text(g, line3, contentX + 10, y + 35, contentW - 30, GuiThemeService.routeMuted());
                } else {
                    text(g, "SHA-256  " + id.sha256(), contentX + 10, y + 22, contentW - 30, GuiThemeService.routeMuted());
                    String loc = RatProtect.sources().location(id);
                    if (loc != null) text(g, shortPath(loc), contentX + 10, y + 36, contentW - 30, GuiThemeService.routeDimmer());
                }
            } else {
                boolean ok = event.allowed();
                String title = id != null ? id.label() : (event.external() ? "外部Java程序 / 未知来源" : "未知来源");
                text(g, title, contentX + 10, y + 6, contentW - 78, GuiThemeService.routeTitle());
                text(g, ok ? "已放行" : "已拦截", contentX + contentW - 57, y + 6, 44,
                        ok ? GuiThemeService.routeAccentText() : GuiThemeService.dangerText());
                String line2 = TIME.format(event.time()) + "  " + methodTag(event.method()) + "  " + event.site();
                text(g, line2, contentX + 10, y + 20, contentW - 30, GuiThemeService.routeBody());
                String line3 = formatRowEvidence(event);
                text(g, line3, contentX + 10, y + 34, contentW - 30, GuiThemeService.routeMuted());
            }
        }
        graphics.disableScissor();
        renderScrollThumb(g, ROW * rows.size(), scroll);
        boolean activeStatus = System.nanoTime() < statusUntil;
        String note = activeStatus ? status : "保护已开启 · 右键返回";
        int noteColor = !activeStatus ? GuiThemeService.routeDimmer()
                : statusError ? GuiThemeService.dangerText() : GuiThemeService.routeAccentText();
        text(g, note, contentX + 4, panelY + panelH - 25, contentW - 8, noteColor);
    }

    private void renderConfirmation(GuiGraphicsExtractor g, int mx, int my) {
        int x = contentX + 8, w = contentW - 16;
        int y = panelY + 22;
        int buttonY = panelY + panelH - 38;
        var id = selected.mod();
        Event e = selected.event() != null ? selected.event() : selected.latestBlock();
        String title;
        if (selected.event() != null) {
            title = TIME.format(e.time()) + "  " + methodTag(e.method()) + (e.allowed() ? "  已放行" : "  已拦截");
        } else {
            title = selected.pinned() ? "模组文件 · 已授权" : (selected.blocked() ? "模组文件 · 最近被拦截" : "模组文件");
        }
        text(g, title, x, y, w, GuiThemeService.routeTitle());
        y += 18;
        String source = id != null ? id.label() : (e != null && e.external() ? "外部Java程序 / 非模组来源" : "未知来源");
        text(g, source, x, y, w, GuiThemeService.routeBody());
        y += 17;

        if (e != null) {
            text(g, "方式: " + methodTag(e.method()) + "  ·  目标: " + e.site(), x, y, w, GuiThemeService.routeMuted());
            y += 16;
            text(g, "调用方法", x, y, w, GuiThemeService.routeMuted());
            y += 13;
            y = drawWrapped(g, e.caller() != null ? e.caller() : "-", x, y, w, 2, GuiThemeService.routeBody());
            y += 4;
            String loc = e.location() != null ? e.location() : RatProtect.sources().location(id);
            text(g, e.external() ? "外部程序 / JAR 执行位置" : "文件位置", x, y, w, GuiThemeService.routeMuted());
            y += 13;
            y = drawWrapped(g, loc != null ? loc : "-", x, y, w, 2, GuiThemeService.routeBody());
            y += 4;
        } else {
            String loc = RatProtect.sources().location(id);
            if (loc != null) {
                text(g, "文件位置", x, y, w, GuiThemeService.routeMuted());
                y += 13;
                y = drawWrapped(g, loc, x, y, w, 2, GuiThemeService.routeBody());
                y += 6;
            }
        }

        if (id != null && y + 36 <= buttonY - 22) {
            text(g, "JAR SHA-256", x, y, w, GuiThemeService.routeMuted());
            y += 13;
            String sha = id.sha256();
            text(g, sha.substring(0, Math.min(32, sha.length())), x, y, w, GuiThemeService.routeBody());
            if (sha.length() == 64) text(g, sha.substring(32), x, y + 13, w, GuiThemeService.routeBody());
        }

        String warning = !canChange() ? "此读取路径无法授权" : selected.pinned() ? "撤销后立即阻止后续读取"
                : "授权会提供明文令牌。请先独立核实来源和完整摘要。";
        text(g, warning, x, buttonY - 20, w, GuiThemeService.dangerText());
        if (canChange()) {
            String label = selected.pinned() ? "撤销授权" : "信任此文件";
            confirm.draw(g, ready() ? label : "请先核对…", ready(), mx, my);
        }
        cancel.draw(g, "返回", false, mx, my);
    }

    private static String methodTag(Method method) {
        return method.displayName() + " (" + method.name() + ")";
    }

    private static String formatRowEvidence(Event event) {
        if (event.caller() != null && event.external() && event.location() != null) {
            return event.caller() + " · " + shortPath(event.location());
        }
        if (event.caller() != null) return event.caller();
        if (event.location() != null) return event.location();
        return "-";
    }

    private static String shortPath(String location) {
        if (location == null || location.length() <= 64) return location;
        int sep = Math.max(location.lastIndexOf('\\'), location.lastIndexOf('/'));
        if (sep > 0 && sep < location.length() - 1) {
            return "…" + location.substring(Math.max(0, sep - 20));
        }
        return location.substring(0, 61) + "…";
    }

    private static int drawWrapped(GuiGraphicsExtractor g, String value, int x, int y, int w, int maxLines, int color) {
        if (value == null || value.isEmpty()) {
            text(g, "-", x, y, w, color);
            return y + 13;
        }
        String remaining = value;
        int line = 0;
        while (!remaining.isEmpty() && line < maxLines) {
            if (line == maxLines - 1) {
                text(g, remaining, x, y, w, color);
                y += 13;
                break;
            }
            String fitted = RenderUtil.fitText(remaining, w, .85f);
            if (fitted.equals(remaining)) {
                text(g, remaining, x, y, w, color);
                y += 13;
                break;
            }
            int cut = fitted.endsWith("…") ? fitted.length() - 1 : fitted.length();
            if (cut <= 0) cut = Math.min(remaining.length(), 48);
            text(g, remaining.substring(0, cut), x, y, w, color);
            remaining = remaining.substring(cut);
            y += 13;
            line++;
        }
        return y;
    }

    private static void text(GuiGraphicsExtractor g, String s, int x, int y, int w, int color) {
        RenderUtil.drawSmoothText(g, RenderUtil.fitText(s, w, .85f), x, y, AnimationUtil.opaqueArgb(color));
    }

    private boolean canChange() {
        if (selected == null || selected.mod() == null || selected.mod().sha256().equals("-")) return false;
        return selected.pinned() || selected.event() == null || switch (selected.event().method()) {
            case DIRECT, REFLECTION, METHOD_HANDLE, VAR_HANDLE, DYNAMIC_PROXY -> selected.event().site().startsWith("User.");
            default -> false;
        };
    }

    private boolean ready() {
        long elapsed = System.nanoTime() - selectedAt;
        return elapsed >= TimeUnit.MILLISECONDS.toNanos(700) && elapsed < TimeUnit.SECONDS.toNanos(20);
    }

    private void status(String value, boolean error) {
        status = value;
        statusError = error;
        statusUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    }

    private void dismiss() {
        selected = null;
        approving = false;
        refresh();
    }

    @Override public void mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (!revealed()) return;
        if (click.button() == 1) { onEscape(); return; }
        if (click.button() != 0 || doubled) return;
        double x = click.x(), y = click.y();
        if (modal()) {
            if (cancel.contains(x, y)) dismiss();
            else if (canChange() && confirm.contains(x, y) && ready()) {
                if (localClick(confirm)) accept();
                else {
                    dismiss();
                    status("未能验证鼠标操作", true);
                }
            }
            return;
        }
        if (closeButton.contains(x, y)) { closeOverlay(); return; }
        for (Tab item : Tab.values()) {
            if (!tabs[item.ordinal()].contains(x, y)) continue;
            tab = item;
            scroll = 0;
            refresh();
            return;
        }
        if (scrollbar.begin(click, contentX + contentW - 2, contentY, contentH, thumb(), scroll, maxScroll())) {
            scroll = Math.round(scrollbar.scroll());
            return;
        }
        if (y < contentY || y >= contentY + contentH) return;
        for (Row row : rows) {
            if (row.surface().contains(x, y)) {
                selected = row;
                selectedAt = System.nanoTime();
                return;
            }
        }
    }

    private boolean localClick(RouteButtonComponent target) {
        if (target == null || !host.hasOverlay(this) || !revealed()) return false;
        var b = target.bounds();
        return RatProtect.verifyLocalButtonClick(host, RatProtectScreen.class, b.x(), b.y(), b.width(), b.height());
    }

    private void accept() {
        try {
            if (canChange()) {
                approving = true;
                boolean wasPinned = selected.pinned();
                boolean changed = RatProtect.sources().change(this, selected.mod(), !wasPinned);
                status(changed ? (wasPinned ? "已撤销授权" : "已授权此版本和文件") : "未更改，请核对文件", !changed);
            }
        } finally {
            dismiss();
        }
    }

    boolean consumePin(Identity id, boolean allow) {
        if (!approving) return false;
        approving = false;
        return ready() && localClick(confirm) && canChange() && id.equals(selected.mod()) && allow != selected.pinned();
    }

    @Override protected void onEscape() { if (modal()) dismiss(); else closeOverlay(); }
    @Override public boolean flush() { approving = false; return true; }
    @Override public void mouseReleased(MouseButtonEvent click) { scrollbar.release(click); }
    @Override public void mouseDragged(MouseButtonEvent click, double dx, double dy) {
        if (!modal() && scrollbar.drag(click, contentH, thumb(), maxScroll())) scroll = Math.round(scrollbar.scroll());
    }
    @Override public void mouseScrolled(double x, double y, double amount) {
        if (revealed() && !modal()) scroll = Mth.clamp(scroll - (int) (amount * ROW), 0, maxScroll());
    }
    @Override public void charTyped(CharacterEvent input) {}
    @Override public boolean preeditUpdated(PreeditEvent input) { return false; }
}
