package me.cookie.kwrg.util.svg;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.cookie.kwrg.util.svg.render.SvgChatLayout;

import java.util.ArrayDeque;
import java.util.List;

public final class SvgChatCheck {
    private static final String SMALL = "<svg width='1' height='2' viewBox='0 0 10 10'><circle r='5'/></svg>";
    private static final String LARGE = "<svg width='3000' height='4' viewBox='0 0 10 10'><path d='M1 2L3 4'/></svg>";

    public static void run() {
        try {
            draft();
            protocol();
            ordering();
            scrolling();
        } finally {
            SvgImage.Draft.clear();
        }
    }

    private static void draft() {
        SvgImage a = SvgImage.Draft.fromClipboard(SMALL);
        SvgImage b = SvgImage.Draft.fromClipboard("data:image/svg+xml," + LARGE);
        check(a != null && b != null, "剪贴板解析");
        String first = SvgImage.Draft.put(a, "左右");
        String second = SvgImage.Draft.put(b, "左" + first + "右");
        check(first.length() == 1 && second.length() == 1 && !first.equals(second), "独立的单字符图片");
        String value = "左" + second + "中" + first + "右";
        SvgMessage draft = SvgMessage.fromDraft(value);
        check(draft.images().equals(List.of(b, a)), "中途插图按光标位置排序");
        check(draft.text().equals(List.of("左", "中", "右")), "文字分段");
        check(SvgImage.Draft.plainText(value).equals("左[svg]中[svg]右"), "历史记录仅保留占位符");

        int caret = value.indexOf(second) + 1;
        String after = new StringBuilder(value).deleteCharAt(caret - 1).toString();
        SvgImage.Draft.retain(after);
        check(SvgImage.Draft.get(second.charAt(0)) == null, "退格即移除对应载荷");
        check(SvgMessage.fromDraft(after).images().equals(List.of(a)), "删除后保留另一张图");
        SvgImage.Draft.retain("替换选区");
        check(!SvgImage.Draft.has(), "全选替换后清理草稿");
        JsonObject plain = encode(SvgMessage.fromDraft("手打[svg]"));
        check(!plain.has("svg") && plain.get("content").getAsString().equals("手打[svg]"), "普通文字不带载荷");
    }

    private static JsonObject encode(SvgMessage message) {
        JsonObject json = new JsonObject();
        message.writeTo(json);
        return JsonParser.parseString(json.toString()).getAsJsonObject();
    }

    private static void protocol() {
        SvgImage loop = SvgImage.decode(SvgImage.encode("<svg><g><animateTransform attributeName='transform' "
                + "type='rotate' values='0;360' dur='1s' repeatCount='indefinite'/></g></svg>"));
        check(loop.animated() && loop.elapsed(1000) == 0 && loop.elapsed(601500) == 600500,
                "聊天载荷往返后循环动画超过十分钟仍继续播放");
        SvgImage a = SvgImage.of(SMALL);
        SvgImage b = SvgImage.of(LARGE);
        JsonObject one = encode(new SvgMessage(List.of("", ""), List.of(a)));
        check(one.get("content").getAsString().equals("[svg]") && one.get("svg").getAsString().startsWith("v1:"),
                "单图消息沿用字符串载荷");
        check(SvgMessage.read("旧版正文", one).text().equals(List.of("旧版正文", "")), "旧消息在末尾补图");
        SvgMessage multi = new SvgMessage(List.of("开头🎨[svg]", "", "结尾"), List.of(b, a));
        JsonObject json = encode(multi);
        String content = json.get("content").getAsString();
        check(content.equals("开头🎨[svg][svg][svg]结尾"), "正文只发占位符");
        SvgMessage copy = SvgMessage.read(content, json);
        check(copy.text().equals(multi.text()), "手打占位符与连续图片共存");
        check(copy.images().get(0).source().equals(LARGE) && copy.images().get(1).source().equals(SMALL),
                "往返编码保持载荷顺序");
        json.remove("svgOffsets");
        check(SvgMessage.read("[svg]文本[svg]", json).text().equals(List.of("", "文本", "")), "首尾插图");
        try {
            SvgMessage.read("仅一张[svg]", json);
            throw new AssertionError("不能把缺少占位符的载荷追加到错误位置");
        } catch (IllegalArgumentException expected) {
            // 由接收端回退到原始正文。
        }
    }

    private static void ordering() {
        ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        SvgMessageQueue queue = new SvgMessageQueue(jobs::addLast, Runnable::run);
        StringBuilder display = new StringBuilder();
        SvgMessage image = new SvgMessage(List.of("", ""), List.of(SvgImage.of(SMALL)));
        queue.receive(() -> image, m -> display.append("图一"));
        queue.receive(null, m -> display.append("文"));
        queue.receive(() -> image, m -> display.append("图二"));
        queue.ready(() -> display.append("回显"));
        jobs.removeLast().run();
        check(display.isEmpty(), "后图先解析完仍等待前图");
        jobs.removeFirst().run();
        check(display.toString().equals("图一文图二回显"), "接收和本地回显保持顺序");
        queue.receive(() -> { throw new IllegalArgumentException(); }, m -> display.append(m == null ? "降级" : "错误"));
        queue.ready(() -> display.append("继续"));
        jobs.removeFirst().run();
        check(display.toString().endsWith("降级继续"), "损坏的载荷不能阻塞后续消息");
        queue.receive(() -> image, m -> display.append("过期"));
        queue.clear();
        jobs.removeFirst().run();
        check(!display.toString().contains("过期"), "断开后不显示旧连接的图片");
    }

    private static void scrolling() {
        SvgChatLayout layout = SvgChatLayout.of(320, 180, 1, 0);
        check(layout.width() == 320 && layout.height() == 180, "尺寸由聊天框决定");
        check(Math.abs(layout.previewScale(1f) * 324 - 200) < 0.001f, "横向预览含边距限宽 200");
        check(Math.abs(new SvgChatLayout(80, 30, 9).previewScale(1f) * 274 - 200) < 0.001f, "纵向预览限高 200");
        check(layout.previewScale(0.5f) == 0.5f, "小预览保持原缩放");
        int bottom = 300;
        for (int offset = -19; offset <= 19; offset++) {
            int firstVisible = Math.min(19, 19 + offset);
            int row = Math.max(0, offset);
            int top = layout.imageTop(bottom, firstVisible, row);
            check(top == bottom - (20 + offset) * 9, "上下裁剪不改变图片原点");
            check(top + layout.height() == bottom - offset * 9, "图片底边跟随整行滚动");
        }
        SvgChatLayout scaled = SvgChatLayout.of(250, 155, 0.5, 0.5);
        check(scaled.width() == 500 && scaled.height() == 143, "缩放和行距遵循原版整行布局");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
