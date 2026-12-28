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
import net.minecraft.client.MouseHandler;
import net.minecraft.client.User;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.util.Mth;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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
    private record Row(Identity mod, Event event, boolean pinned, RouteButtonComponent surface) {}
    private static final int ROW = 44;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final StackWalker WALKER = StackWalker.getInstance(Set.of(
            StackWalker.Option.RETAIN_CLASS_REFERENCE, StackWalker.Option.SHOW_HIDDEN_FRAMES));
    private final RouteButtonComponent[] tabs = {new RouteButtonComponent(), new RouteButtonComponent(), new RouteButtonComponent()};
    private final RouteButtonComponent copy = new RouteButtonComponent();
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
    private User copyOwner;
    private ClientPacketListener copyConnection;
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

    private void refresh() {
        refreshedAt = System.nanoTime();
        rows.clear();
        var pins = RatProtect.sources().pins();
        if (tab == Tab.PINS) {
            var order = Comparator.comparing(Identity::label).thenComparing(Identity::sha256);
            pins.stream().sorted(order).forEach(id -> rows.add(new Row(id, null, true, new RouteButtonComponent())));
            if (!catalog.isCompletedExceptionally()) {
                catalog.getNow(Set.of()).stream().filter(id -> !pins.contains(id)).sorted(order)
                        .forEach(id -> rows.add(new Row(id, null, false, new RouteButtonComponent())));
            }
        } else {
            for (Event event : RatProtect.AUDIT.snapshot()) {
                if (tab == Tab.BLOCKS && event.allowed()) continue;
                rows.add(new Row(event.mod(), event, event.mod() != null && pins.contains(event.mod()), new RouteButtonComponent()));
            }
        }
    }

    private int maxScroll() { return Math.max(0, ROW * rows.size() - contentH); }
    private float thumb() { return ScrollbarDrag.thumbHeight(contentH, ROW * rows.size(), 16); }
    private boolean modal() { return selected != null || copyOwner != null; }

    @Override protected void layout(int width, int height) {
        super.layout(width, height);
        long now = System.nanoTime();
        if (modal() && now - selectedAt >= TimeUnit.SECONDS.toNanos(20)) dismiss();
        if (!modal() && !scrollbar.dragging() && now - refreshedAt >= TimeUnit.SECONDS.toNanos(1)) refresh();
        scroll = Mth.clamp(scroll, 0, maxScroll());
        int right = panelX + panelW - 40;
        for (int i = 0; i < tabs.length; i++) tabs[i].bounds(right - (tabs.length - i) * 51, panelY + 14, 47, 22);
        copy.bounds(panelX + panelW - 102, panelY + panelH - 31, 90, 22);
        int y = panelY + panelH / 2 + 46;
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
        String subtitle = tab == Tab.PINS ? "已授权 " + RatProtect.sources().pins().size() + " · 点击模组核对版本和文件"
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
            boolean ok = event == null ? row.pinned() : event.allowed();
            String verdict = event == null ? (ok ? "已授权" : "未授权") : (ok ? "已放行" : "已拦截");
            text(g, id == null ? "未知来源" : id.label(), contentX + 10, y + 8, contentW - 78, GuiThemeService.routeTitle());
            text(g, verdict, contentX + contentW - 57, y + 8, 44, ok ? GuiThemeService.routeAccentText()
                    : event == null ? GuiThemeService.routeMuted() : GuiThemeService.dangerText());
            String detail = event == null ? "SHA-256  " + id.sha256() : TIME.format(event.time()) + "   " + event.method() + "   " + event.site();
            text(g, detail, contentX + 10, y + 24, contentW - 30, GuiThemeService.routeMuted());
        }
        graphics.disableScissor();
        renderScrollThumb(g, ROW * rows.size(), scroll);
        copy.draw(g, "复制当前令牌", false, mx, my);
        String note = System.nanoTime() < statusUntil ? status : "保护已开启 · 右键返回";
        text(g, note, contentX + 4, panelY + panelH - 25, contentW - 104, GuiThemeService.routeDimmer());
    }

    private void renderConfirmation(GuiGraphicsExtractor g, int mx, int my) {
        int x = contentX + 8, y = panelY + panelH / 2 - 69, w = contentW - 16;
        if (copyOwner != null) {
            text(g, "复制当前登录令牌？", x, y, w, GuiThemeService.dangerTitle());
            text(g, "其他应用可以读取剪贴板，获得令牌的人能使用你的账号。", x, y + 25, w, GuiThemeService.routeBody());
            text(g, "请勿发送给他人。30 秒后尝试清除，剪贴板历史可能保留。", x, y + 45, w, GuiThemeService.routeBody());
            text(g, "仅限本人使用，复制不会关闭保护。", x, y + 69, w, GuiThemeService.routeMuted());
        } else {
            var id = selected.mod();
            Event e = selected.event();
            String title = e == null ? "模组文件" : TIME.format(e.time()) + "  " + e.method() + (e.allowed() ? "  已放行" : "  已拦截");
            text(g, title, x, y, w, GuiThemeService.routeTitle());
            text(g, id == null ? "未知来源" : id.label(), x, y + 17, w, GuiThemeService.routeBody());
            text(g, e == null ? "JAR SHA-256" : e.site() + "  ·  JAR SHA-256", x, y + 34, w, GuiThemeService.routeMuted());
            String sha = id == null ? "-" : id.sha256();
            text(g, sha.substring(0, Math.min(32, sha.length())), x, y + 49, w, GuiThemeService.routeBody());
            if (sha.length() == 64) text(g, sha.substring(32), x, y + 62, w, GuiThemeService.routeBody());
            String warning = !canChange() ? "此读取路径无法授权" : selected.pinned() ? "撤销后立即阻止后续读取"
                    : "授权会提供明文令牌。请先独立核实来源和完整摘要。";
            text(g, warning, x, y + 85, w, GuiThemeService.dangerText());
        }
        if (copyOwner != null || canChange()) {
            String label = copyOwner != null ? "确认复制" : selected.pinned() ? "撤销授权" : "信任此文件";
            confirm.draw(g, ready() ? label : "请先核对…", ready(), mx, my);
        }
        cancel.draw(g, "返回", false, mx, my);
    }

    private static void text(GuiGraphicsExtractor g, String s, int x, int y, int w, int color) {
        RenderUtil.drawSmoothText(g, RenderUtil.fitText(s, w, .85f), x, y, AnimationUtil.opaqueArgb(color));
    }

    private boolean canChange() {
        if (selected == null || selected.mod() == null || selected.mod().sha256().equals("-")) return false;
        return selected.pinned() || selected.event() == null || switch (selected.event().method()) {
            case DIRECT, REFLECTION, METHOD_HANDLE -> selected.event().site().startsWith("User.");
            default -> false;
        };
    }

    private boolean ready() {
        long elapsed = System.nanoTime() - selectedAt;
        return elapsed >= TimeUnit.MILLISECONDS.toNanos(700) && elapsed < TimeUnit.SECONDS.toNanos(20);
    }

    private void status(String value) {
        status = value;
        statusUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    }

    private void dismiss() {
        selected = null;
        copyOwner = null;
        copyConnection = null;
        approving = false;
        refresh();
    }

    private static boolean multiplayer(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.getConnection() != null
                && !mc.hasSingleplayerServer() && mc.getCurrentServer() != null;
    }

    @Override public void mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (!revealed()) return;
        if (click.button() == 1) { onEscape(); return; }
        if (click.button() != 0 || doubled) return;
        double x = click.x(), y = click.y();
        if (modal()) {
            if (cancel.contains(x, y)) dismiss();
            else if (confirm.contains(x, y) && ready()) {
                if (localClick()) accept();
                else {
                    dismiss();
                    status("未能验证鼠标操作");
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
        if (copy.contains(x, y)) {
            Minecraft mc = Minecraft.getInstance();
            if (!multiplayer(mc)) { status("仅多人游戏可复制"); return; }
            if (!localClick()) { status("未能验证鼠标操作"); return; }
            copyOwner = mc.getUser();
            copyConnection = mc.getConnection();
            selectedAt = System.nanoTime();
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

    private boolean localClick() {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread() || mc.gui.screen() != host || !host.hasOverlay(this) || !revealed()) return false;
        try {
            return WALKER.walk(frames -> {
                var it = frames.dropWhile(f -> f.getDeclaringClass() != RatProtectScreen.class
                        || !f.getMethodName().equals("mouseClicked")).skip(1).iterator();
                if (!it.hasNext()) return false;
                var caller = it.next();
                if (caller.getDeclaringClass() != IrcScreen.class || !caller.getMethodName().equals("mouseClicked")) return false;
                // Fabric Screen API wraps Screen.mouseClicked with a MixinExtras bridge.
                // Accept only that dispatch sequence or the direct vanilla call.
                if (!it.hasNext()) return false;
                var input = it.next();
                if (input.getDeclaringClass() != MouseHandler.class) return false;
                if (input.getMethodName().startsWith("mixinextras$bridge$mouseClicked$")) {
                    if (!it.hasNext()) return false;
                    var bridge = it.next();
                    if (!bridge.getDeclaringClass().isHidden() || bridge.getDeclaringClass().getNestHost() != MouseHandler.class
                            || !bridge.getMethodName().equals("call") || !it.hasNext()) return false;
                    var hook = it.next();
                    if (hook.getDeclaringClass() != MouseHandler.class || !hook.getMethodName().endsWith("$invokeMouseClickedEvents")
                            || !"net.fabricmc.fabric.mixin.screen.MouseHandlerMixin".equals(CallEvidence.mixin(hook))) return false;
                    Identity origin = RatProtect.sources().mixinOwner(CallEvidence.mixin(hook));
                    if (origin == null || !origin.id().equals("fabric-screen-api-v1") || !it.hasNext()) return false;
                    input = it.next();
                }
                if (input.getDeclaringClass() != MouseHandler.class || !input.getMethodName().equals("onButton")
                        || CallEvidence.mixin(input) != null || !it.hasNext()) return false;
                var callback = it.next();
                return callback.getDeclaringClass() == MouseHandler.class && callback.getMethodName().equals("lambda$setup$3")
                        && CallEvidence.mixin(callback) == null && mc.isWindowActive()
                        && org.lwjgl.glfw.GLFW.glfwGetMouseButton(mc.getWindow().handle(), 0) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
            });
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private void accept() {
        try {
            if (copyOwner != null) {
                approving = true;
                boolean copied = ((ProtectedCredential.ClipboardAction) (Object) copyOwner).kwrg$copyConfirmed(this);
                status(copied ? "已复制 · 30 秒后尝试清除" : "未复制，请检查会话");
            } else if (canChange()) {
                approving = true;
                boolean changed = RatProtect.sources().change(this, selected.mod(), !selected.pinned());
                status(changed ? (selected.pinned() ? "已撤销授权" : "已授权此版本和文件") : "未更改，请核对文件");
            }
        } finally {
            dismiss();
        }
    }

    boolean consumePin(Identity id, boolean allow) {
        if (!approving) return false;
        approving = false;
        return ready() && localClick() && canChange() && id.equals(selected.mod()) && allow != selected.pinned();
    }

    boolean consumeApproval(User user) {
        if (!approving) return false;
        approving = false;
        Minecraft mc = Minecraft.getInstance();
        return ready() && localClick() && multiplayer(mc) && copyConnection == mc.getConnection()
                && user == copyOwner && user == mc.getUser();
    }

    @Override protected void onEscape() { if (modal()) dismiss(); else closeOverlay(); }
    @Override public boolean flush() { approving = false; copyOwner = null; copyConnection = null; return true; }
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
