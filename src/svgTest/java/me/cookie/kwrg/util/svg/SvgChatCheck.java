package me.cookie.kwrg.util.svg;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.kwrg.module.modules.functions.SvgInChatModule;
import me.cookie.kwrg.util.ChatTextCheck;
import me.cookie.kwrg.util.FileUtil;
import me.cookie.kwrg.util.SafePaths;
import me.cookie.kwrg.util.svg.render.SvgChatLayout;
import me.cookie.kwrg.util.svg.render.SvgIslandLayout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;

public final class SvgChatCheck {
    private static final String SMALL = "<svg width='1' height='2' viewBox='0 0 10 10'><circle r='5'/></svg>";
    private static final String LARGE = "<svg width='3000' height='4' viewBox='0 0 10 10'><path d='M1 2L3 4'/></svg>";

    public static void run() {
        try {
            ChatTextCheck.run();
            draft();
            reopenDraft();
            clipboard();
            localFilePaste();
            history();
            protocol();
            ordering();
            scrolling();
            island();
        } finally {
            SvgImage.Draft.clearSession();
            SvgImage.History.clear();
        }
    }

    private static void draft() {
        check(new SvgInChatModule.Settings().svgInChat, "聊天内 SVG 功能默认开启");
        check(!SvgImage.Draft.looksLikeSvg("普通聊天 :smile:") && !SvgImage.Draft.looksLikeSvg("v1: 版本说明")
                && !SvgImage.Draft.looksLikeSvg("关于 <svg> 标签的说明")
                && !SvgImage.Draft.looksLikeSvg("try <svg></svg>")
                && !SvgImage.Draft.looksLikeSvg("fix <svg width=bad>")
                && !SvgImage.Draft.looksLikeSvg("<svg width=bad>"), "普通文本与非完整标签片段允许正常粘贴");
        String pctUrl = "data:image/svg+xml,%3Csvg%20width%3D%22100%25%22%20viewBox%3D%220%200%2010%2010%22%3E%3Crect%20width%3D%22calc(1+2)%22%2F%3E%3C%2Fsvg%3E";
        String wrappedBase64 = "data:image/svg+xml;charset=utf-8;base64,PHN2\nZy8+";
        for (String source : List.of(SMALL, "<?xml version='1.0'?>" + SMALL, SvgImage.encode(SMALL),
                "data:image/svg+xml," + SMALL, "data:image/svg+xml;utf8," + SMALL, pctUrl,
                "data:image/svg+xml;base64,PHN2Zy8+", wrappedBase64)) {
            check(SvgImage.Draft.looksLikeSvg(source), "图片只允许首次粘贴");
        }
        SvgImage a = SvgImage.Draft.fromClipboard(SMALL);
        SvgImage b = SvgImage.Draft.fromClipboard("data:image/svg+xml," + LARGE);
        SvgImage pct = SvgImage.Draft.fromClipboard(pctUrl);
        SvgImage b64 = SvgImage.Draft.fromClipboard(wrappedBase64);
        check(a != null && b != null && pct != null && pct.source().contains("calc(1+2)") && b64 != null,
                "剪贴板支持原始、百分号编码与换行 Base64 的 SVG Data URI");

        // 超过 128KiB 的矢量化 SVG（含 XML 声明、提及 <svg> 的注释以及 Base64 Data URI）应可正常识别、粘贴并编码。
        StringBuilder largeVector = new StringBuilder(140_000);
        largeVector.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!-- traced <svg> by VTracer -->\n");
        largeVector.append("<svg version=\"1.1\" xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"200\">");
        String pathRow = "<path d=\"M0 0 C50 0 150 0 200 0 C200 50 200 150 200 200 C150 200 50 200 0 200 Z \" fill=\"#F2E6C3\" transform=\"translate(0,0)\"/>";
        for (int i = 0; i < 1050; i++) largeVector.append(pathRow);
        largeVector.append("</svg>");
        String rawLarge = largeVector.toString();
        String b64Large = "data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString(rawLarge.getBytes(StandardCharsets.UTF_8));
        check(rawLarge.length() > 128_000 && SvgImage.Draft.looksLikeSvg(rawLarge) && SvgImage.Draft.looksLikeSvg(b64Large),
                "大型矢量化 SVG 与其 Base64 Data URI 均被剪贴板识别");
        SvgImage pastedLarge = SvgImage.Draft.fromClipboard(rawLarge);
        SvgImage pastedLargeB64 = SvgImage.Draft.fromClipboard(b64Large);
        check(pastedLarge != null && pastedLargeB64 != null
                && pastedLarge.source().startsWith("<svg ")
                && SvgImage.decode(SvgImage.encode(pastedLarge.source())).source().equals(pastedLarge.source()),
                "大型矢量化 SVG 支持原始文本、Base64 Data URI 粘贴与 GZIP+Base64 往返");
        check(!SvgImage.Draft.looksLikeSvg("<svg>" + " ".repeat(SvgParser.MAX_SOURCE) + "</svg>")
                && SvgImage.Draft.fromClipboard("<svg>" + " ".repeat(SvgParser.MAX_SOURCE) + "</svg>") == null,
                "超过源码上限的原始 SVG 被剪贴板拦截");

        // 接近 MAX_SOURCE 字节上限的多字节 UTF-8 SVG：Base64 与全百分号编码（>1M 字符）Data URI 均应成功解析；超限时均拒绝。
        String nearLimitUtf8 = "<svg viewBox='0 0 10 10'><!-- " + "汉".repeat(133_000) + " --><rect width='10' height='10'/></svg>";
        byte[] nearBytes = nearLimitUtf8.getBytes(StandardCharsets.UTF_8);
        check(nearBytes.length > 399_000 && nearBytes.length < SvgParser.MAX_SOURCE, "测试多字节 SVG 字节数接近 400KB");
        String nearBase64Url = "data:image/svg+xml;charset=utf-8;base64," + Base64.getEncoder().encodeToString(nearBytes);
        String nearPctUrl = "data:image/svg+xml;charset=utf-8," + percentEncodeBytes(nearBytes);
        check(nearPctUrl.length() > SvgParser.MAX_SOURCE * 2, "全百分号编码 Data URI 超过 2 * MAX_SOURCE 字符");
        check(SvgImage.Draft.looksLikeSvg(nearBase64Url) && SvgImage.Draft.looksLikeSvg(nearPctUrl),
                "接近上限的 Base64 与百分号编码 Data URI 均应通过语法识别");
        SvgImage fromNearB64 = SvgImage.Draft.fromClipboard(nearBase64Url);
        SvgImage fromNearPct = SvgImage.Draft.fromClipboard(nearPctUrl);
        check(fromNearB64 != null && fromNearPct != null && fromNearB64.source().equals(fromNearPct.source()),
                "同一份接近上限的 SVG 经 Base64 与百分号编码 Data URI 粘贴结果应一致");

        String overLimitUtf8 = "<svg viewBox='0 0 10 10'><!-- " + "汉".repeat(SvgParser.MAX_SOURCE / 3 + 100)
                + " --><rect width='10' height='10'/></svg>";
        byte[] overBytes = overLimitUtf8.getBytes(StandardCharsets.UTF_8);
        check(overBytes.length > SvgParser.MAX_SOURCE, "超限多字节 SVG 超过 MAX_SOURCE 字节");
        check(SvgImage.Draft.fromClipboard("data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(overBytes)) == null
                && SvgImage.Draft.fromClipboard("data:image/svg+xml," + percentEncodeBytes(overBytes)) == null
                && SvgImage.Draft.fromClipboard("data:image/svg+xml," + "<svg>" + " ".repeat(SvgParser.MAX_SOURCE) + "</svg>") == null,
                "解码后超过源码上限的 Base64 与百分号/未编码 Data URI 均应被拒绝");
        String first = SvgImage.Draft.put(a, "左右");
        String second = SvgImage.Draft.put(b, "左" + first + "右");
        check(first.length() == 1 && second.length() == 1 && !first.equals(second), "独立的单字符图片");
        String value = "左" + second + "中" + first + "右";
        check(SvgImage.Draft.nearest(value, 0) == b && SvgImage.Draft.nearest(value, value.length()) == a,
                "预览跟随光标选取最近的图片");
        check(SvgImage.Draft.nearest(value, 3) == b, "等距时预览光标左侧的图片");
        SvgMessage draft = SvgMessage.fromDraft(value);
        check(draft.images().equals(List.of(b, a)), "中途插图按光标位置排序");
        check(draft.text().equals(List.of("左", "中", "右")), "文字分段");
        check(draft.content().equals("左[svg]中[svg]右"), "历史记录仅保留占位符");

        int caret = value.indexOf(second) + 1;
        String after = new StringBuilder(value).deleteCharAt(caret - 1).toString();
        SvgImage.Draft.retain(after);
        check(SvgImage.Draft.nearest(after, 0) == a, "退格后预览切换到剩余图片");
        check(SvgImage.Draft.get(second.charAt(0)) == null, "退格即移除对应载荷");
        check(SvgMessage.fromDraft(after).images().equals(List.of(a)), "删除后保留另一张图");
        SvgImage.Draft.retain("替换选区");
        check(!SvgImage.Draft.has(), "全选替换后清理草稿");

        // 复制粘贴草稿私有区占位符超过上限时，裁剪与解析均安全降级而不崩溃或泄漏原始占位符。
        String marker = SvgImage.Draft.put(a, "");
        String excess = "前" + marker.repeat(SvgMessage.MAX_IMAGES + 2) + "后";
        String clamped = SvgImage.Draft.clamp(excess);
        check(SvgImage.Draft.count(clamped) == SvgMessage.MAX_IMAGES
                && clamped.equals("前" + marker.repeat(SvgMessage.MAX_IMAGES) + "后"), "超量草稿占位符自动裁剪到上限");
        check(SvgImage.Draft.clampedCursor(excess, excess.length()) == clamped.length(), "裁剪后光标位置正确收敛");
        SvgMessage fromExcess = SvgMessage.fromDraft(excess);
        check(fromExcess.images().size() == SvgMessage.MAX_IMAGES
                && fromExcess.text().getFirst().equals("前") && fromExcess.text().getLast().equals("后"),
                "直接解析超量草稿不崩溃且不泄漏私有区字符");
        SvgImage.Draft.clear();

        JsonObject plain = encode(SvgMessage.fromDraft("手打[svg]"));
        check(!plain.has("svg") && plain.get("content").getAsString().equals("手打[svg]"), "普通文字不带载荷");
    }

    private static void reopenDraft() {
        SvgImage a = SvgImage.of(SMALL);
        SvgImage b = SvgImage.of(LARGE);
        String text = "/ic 前[svg]" + SvgImage.Draft.put(a, "") + "中" + SvgImage.Draft.put(b, "") + "后";
        SvgMessage expected = SvgMessage.fromDraft(text);
        String saved = SvgImage.Draft.saveForReopen(text);
        SvgImage.Draft.clear();
        check(saved.equals("/ic 前[svg][svg]中[svg]后"), "原版草稿只保存可读文字");
        check(SvgImage.Draft.reopen(new String(saved)).equals(saved) && !SvgImage.Draft.has(),
                "手打相同占位符不会关联上一次的图片");
        String restored = SvgImage.Draft.reopen(saved);
        check(SvgMessage.fromDraft(restored).equals(expected), "重新打开聊天时恢复多图和手打占位符");
        check(SvgImage.Draft.saveForReopen(restored) == saved, "未编辑的草稿可重复关闭和打开");
        SvgImage.Draft.clear();
        restored = SvgImage.Draft.reopen(saved);
        String edited = SvgImage.Draft.saveForReopen(restored + "!");
        SvgImage.Draft.clear();
        check(SvgImage.Draft.reopen(saved) == saved && !SvgImage.Draft.has(), "旧草稿失效");
        check(SvgMessage.fromDraft(SvgImage.Draft.reopen(edited)).images().equals(List.of(a, b)), "编辑后保留图片顺序");
        SvgImage.Draft.discardSaved();
        SvgImage.Draft.clear();
        check(SvgImage.Draft.reopen(edited) == edited && !SvgImage.Draft.has(), "丢弃草稿释放快照");
        String full = "x".repeat(255) + SvgImage.Draft.put(a, "");
        String longDraft = SvgImage.Draft.saveForReopen(full);
        SvgImage.Draft.clear();
        check(SvgImage.Draft.reopen(longDraft).length() == 256, "写入限长输入框之前恢复单字符图片");
        SvgImage.Draft.clearSession();
        check(SvgImage.Draft.reopen(longDraft) == longDraft && !SvgImage.Draft.has(), "跨会话不恢复旧草稿图片");
    }

    private static void clipboard() {
        SvgImage a = SvgImage.of(SMALL);
        SvgImage b = SvgImage.of(LARGE);
        String marker = SvgImage.Draft.put(a, "左右");
        SvgImage.Draft.copySelection(marker);
        SvgImage.Draft.retain("左右");
        check(!SvgImage.Draft.has() && SvgImage.Draft.looksLikeSvg(marker),
                "剪切后草稿清空，剪贴板仍按图片处理并拦截长按连发");
        SvgMessage cut = SvgImage.Draft.copiedSelection(marker);
        check(cut != null && cut.images().equals(List.of(a)), "剪切保留图片载荷");
        String pasted = SvgImage.Draft.insert(cut, "左右");
        String moved = "左右" + pasted;
        SvgImage.Draft.retain(moved);
        JsonObject sent = encode(SvgMessage.fromDraft(moved));
        check(sent.get("content").getAsString().equals("左右[svg]") && sent.has("svg"),
                "移动图片后发送占位符与载荷，不泄漏私有区字符");

        String other = SvgImage.Draft.put(b, moved);
        String selection = "前[svg]" + other + "中" + pasted + "后";
        SvgImage.Draft.copySelection(selection);
        SvgImage.Draft.copySelection("");
        String outside = SvgImage.Draft.restore(new SvgMessage(List.of("", ""), List.of(b)));
        SvgMessage copied = SvgImage.Draft.copiedSelection(selection);
        check(copied != null && copied.text().equals(List.of("前[svg]", "中", "后"))
                && copied.images().equals(List.of(b, a)), "复制图文选区保留图片顺序和手打的占位符");
        String first = SvgImage.Draft.insert(copied, outside);
        String mixed = first + outside;
        SvgImage.Draft.retain(mixed);
        check(SvgMessage.fromDraft(mixed).images().equals(List.of(b, a, b)),
                "粘贴保留选区外的图片");
        SvgImage.Draft.retain(first);
        String second = SvgImage.Draft.insert(SvgImage.Draft.copiedSelection(selection), first);
        check(!first.equals(second) && SvgMessage.fromDraft(first + second).images().equals(List.of(b, a, b, a)),
                "重复粘贴使用独立标记，可分别删除");
        SvgImage.Draft.retain(second);
        check(SvgMessage.fromDraft(second).equals(copied), "删除第一份副本后另一份仍完整");
        check(SvgImage.Draft.copiedSelection("普通文字") == null && !SvgImage.Draft.looksLikeSvg(selection),
                "剪贴板改变后旧载荷失效");
        SvgImage.Draft.copySelection(second);
        SvgImage.Draft.copySelection("[svg]");
        check(!SvgImage.Draft.looksLikeSvg(second) && !SvgImage.Draft.looksLikeSvg("[svg]"),
                "复制普通文字覆盖旧快照，不影响普通文本粘贴");
        SvgImage.Draft.copySelection(second);
        SvgImage.Draft.clearSession();
        check(!SvgImage.Draft.has() && !SvgImage.Draft.looksLikeSvg(second), "断开连接后释放草稿和剪贴板载荷");
    }

    private static void localFilePaste() {
        check(!SvgImage.Draft.looksLikeSvgPath("看看 icon.svg")
                && !SvgImage.Draft.looksLikeSvgPath("https://example.com/a.svg")
                && !SvgImage.Draft.looksLikeSvgPath("\\\\remote-host\\share\\a.svg")
                && !SvgImage.Draft.looksLikeSvgPath("file://remote-host/share/a.svg")
                && !SvgImage.Draft.looksLikeSvgPath("C:\\photo.png"),
                "普通文本、远程 URL/UNC 与非 SVG 路径不被识别为本地 SVG 文件");
        check(SvgImage.Draft.looksLikeSvgPath("\"C:\\dir\\icon.svg\"")
                && SvgImage.Draft.looksLikeSvgPath("file:///C:/dir/icon.svg")
                && SvgImage.Draft.looksLikeSvgPath("/tmp/icon.SVG"),
                "合法的本地 SVG 路径与 file:/// URI 被语法识别");

        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("kwrg-svg-paste-test");
            Path valid = tempDir.resolve("sample one.svg");
            Path second = tempDir.resolve("second.SVG");
            Path oversized = tempDir.resolve("oversized.svg");
            Path notSvg = tempDir.resolve("note.txt");
            Files.writeString(valid, "\uFEFF<?xml version='1.0'?>\n<!-- comment <svg> -->\n" + SMALL, StandardCharsets.UTF_8);
            Files.writeString(second, LARGE, StandardCharsets.UTF_8);
            Files.writeString(oversized, "<svg>" + " ".repeat(SvgParser.MAX_SOURCE) + "</svg>", StandardCharsets.UTF_8);
            Files.writeString(notSvg, SMALL, StandardCharsets.UTF_8);

            // 模拟 Windows“复制文件地址”（带引号、含空格、多行）与 file:/// URI。
            String quotedSingle = "\"" + valid.toAbsolutePath() + "\"";
            List<Path> singleList = SvgImage.Draft.localSvgPaths(quotedSingle);
            check(singleList.size() == 1 && singleList.getFirst().equals(valid.toAbsolutePath()),
                    "带引号且含空格的本地 SVG 路径应解析成功");

            String multiLines = "\"" + valid.toAbsolutePath() + "\"\r\n" + second.toUri();
            List<Path> multiList = SvgImage.Draft.localSvgPaths(multiLines);
            check(multiList.size() == 2 && multiList.get(0).equals(valid.toAbsolutePath())
                    && multiList.get(1).equals(second.toAbsolutePath()),
                    "支持多行路径与 file:/// URI 混合解析");

            // 验证允许的 file://localhost/... URI 规范化为本地路径，同时拒绝非本机或带端口/用户信息的 authority。
            String localhostUri = "file://localhost" + valid.toUri().getRawPath();
            String upperLocalhostUri = "file://LOCALHOST" + second.toUri().getRawPath();
            check(SvgImage.Draft.looksLikeSvgPath(localhostUri)
                    && SvgImage.Draft.localSvgPaths(localhostUri).equals(List.of(valid.toAbsolutePath()))
                    && SvgImage.Draft.localSvgPaths(upperLocalhostUri).equals(List.of(second.toAbsolutePath())),
                    "file://localhost/... 本地 SVG URI 应规范化并成功解析为本地路径");
            check(SvgImage.Draft.localSvgPaths("file://other-host" + valid.toUri().getRawPath()).isEmpty()
                    && SvgImage.Draft.localSvgPaths("file://localhost:80" + valid.toUri().getRawPath()).isEmpty()
                    && SvgImage.Draft.localSvgPaths("file://user@localhost" + valid.toUri().getRawPath()).isEmpty(),
                    "非 localhost 或含端口/用户信息的 file:// URI 必须继续被拒绝");

            check(SvgImage.Draft.localSvgPaths(tempDir.resolve("missing.svg").toAbsolutePath().toString()).isEmpty(),
                    "不存在的本地 SVG 路径回退为普通文本粘贴");

            check(SvgImage.Draft.fromFile(valid) != null && SvgImage.Draft.fromFile(valid).source().equals(SMALL),
                    "本地 .svg 文件支持带 BOM、XML 声明与注释解析");
            check(SvgImage.Draft.fromFile(oversized) == null, "超出源码上限的本地 .svg 文件被安全拒绝");
            check(SvgImage.Draft.fromFile(notSvg) == null, "非 .svg 扩展名文件不会被读取");
            check(!SafePaths.isSafeLocalFilePath(Path.of("C:\\CON.svg"))
                    && !SafePaths.isSafeLocalFilePath(Path.of("C:\\NUL.svg"))
                    && !SafePaths.isSafeLocalFilePath(Path.of("\\\\remote-host\\share\\a.svg")),
                    "SafePaths 应拒绝 Windows 保留设备名与 UNC 共享路径");
            check(FileUtil.filterLocalFiles(List.of(notSvg, valid, second, Path.of("C:\\CON.svg")), ".svg", 1).equals(List.of(valid)),
                    "FileUtil.filterLocalFiles 仅保留合法本地 .svg 文件并遵守数量上限");
        } catch (IOException e) {
            throw new AssertionError("本地 SVG 文件粘贴测试 IO 异常", e);
        } finally {
            if (tempDir != null) {
                try (var stream = Files.list(tempDir)) {
                    stream.forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                    });
                } catch (IOException ignored) {
                }
                try { Files.deleteIfExists(tempDir); } catch (IOException ignored) {}
            }
        }
    }

    private static void history() {
        SvgImage.Draft.clear();
        SvgImage.History.clear();
        SvgImage a = SvgImage.of(SMALL);
        SvgImage b = SvgImage.of(LARGE);
        ArrayDeque<String> recent = new ArrayDeque<>();

        // 模拟原版 ChatComponent.addRecentChat + ChatComponentMixin 去重逻辑。
        java.util.function.Consumer<String> sendHistory = draftText -> {
            String prepared = SvgImage.History.prepare(draftText);
            boolean duplicate = prepared.equals(recent.peekLast()) && SvgImage.History.sameAsLast(recent.peekLast());
            if (!duplicate) {
                if (recent.size() >= 100) recent.removeFirst();
                recent.addLast(prepared);
            }
            SvgImage.History.commit(recent.peekLast());
            SvgImage.Draft.clear();
        };

        // 模拟发送第一条带多图与手打 [svg] 的消息。
        String m1 = SvgImage.Draft.put(a, "/ic 前[svg]");
        String m2 = SvgImage.Draft.put(b, "/ic 前[svg]" + m1 + "后");
        String draft1 = "/ic 前[svg]" + m1 + "中" + m2 + "后";
        sendHistory.accept(draft1);
        String stored1 = recent.peekLast();
        check(stored1.equals("/ic 前[svg][svg]中[svg]后"), "历史文本仍使用安全占位符");

        // 中间插入纯文本，并验证连续相同纯文本仍去重。
        sendHistory.accept("普通文字");
        sendHistory.accept("普通文字");
        check(recent.size() == 2, "连续相同纯文本正常去重");

        // 连续发送不同纯图 A -> B：文本同为 [svg]，但载荷不同，历史应分别保留以便依次按上方向键恢复 B、A。
        String mA1 = SvgImage.Draft.put(a, "");
        sendHistory.accept(mA1);
        String entryA = recent.peekLast();
        String mB = SvgImage.Draft.put(b, "");
        sendHistory.accept(mB);
        String entryB = recent.peekLast();
        check(recent.size() == 4 && entryA != entryB && entryA.equals(entryB),
                "连续发送不同纯图 A→B 应保留两条独立历史记录");
        check(SvgImage.History.get(entryB) != null && SvgImage.History.get(entryB).images().getFirst().source().equals(LARGE)
                && SvgImage.History.get(entryA) != null && SvgImage.History.get(entryA).images().getFirst().source().equals(SMALL),
                "按上方向键可依次恢复 B 和 A");

        // 连续发送相同纯图 B -> B（即使是新解析的同源码 SvgImage 实例）：应合并去重。
        String mB2 = SvgImage.Draft.put(SvgImage.of(LARGE), "");
        sendHistory.accept(mB2);
        check(recent.size() == 4 && recent.peekLast() == entryB, "连续发送相同纯图 B→B 应正常去重");

        // 验证最早的多图条目仍能完整恢复两张图与手打 [svg]。
        String restoredDraft1 = SvgImage.Draft.restore(SvgImage.History.get(stored1));
        SvgMessage parsed1 = SvgMessage.fromDraft(restoredDraft1);
        check(parsed1.text().equals(List.of("/ic 前[svg]", "中", "后"))
                && parsed1.images().equals(List.of(a, b)),
                "上方向键恢复多图消息时保留手打占位符与图片顺序");

        // 在纯图 B 后手打纯文本 [svg]：应新增独立纯文本条目，既不误恢复图片也不丢失前一条纯图 B。
        sendHistory.accept("[svg]");
        String literalEntry = recent.peekLast();
        check(recent.size() == 5 && literalEntry != entryB
                && SvgImage.History.get(literalEntry) == null
                && SvgImage.History.get(entryB) != null,
                "纯图后手打 [svg] 保留独立纯文本条目且不覆盖上一张图片");
    }

    private static String percentEncodeBytes(byte[] bytes) {
        char[] hex = "0123456789ABCDEF".toCharArray();
        StringBuilder out = new StringBuilder(bytes.length * 3);
        for (byte b : bytes) {
            int v = b & 0xFF;
            out.append('%').append(hex[v >>> 4]).append(hex[v & 0x0F]);
        }
        return out.toString();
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

        // 多字节 UTF-8 源码在发送端 of()/encode() 与接收端 decode() 遵循同一字节上限。
        String oversizedUtf8 = "<svg viewBox='0 0 10 10'><title>"
                + "汉".repeat(SvgParser.MAX_SOURCE / 3 + 100) + "</title><rect width='10' height='10'/></svg>";
        check(oversizedUtf8.length() < SvgParser.MAX_SOURCE
                && oversizedUtf8.getBytes(StandardCharsets.UTF_8).length > SvgParser.MAX_SOURCE,
                "多字节用例字符数未超上限但 UTF-8 字节数超上限");
        for (Runnable checkSize : List.<Runnable>of(() -> SvgImage.of(oversizedUtf8), () -> SvgImage.encode(oversizedUtf8))) {
            try {
                checkSize.run();
                throw new AssertionError("超出 UTF-8 字节上限的多字节 SVG 应在发送前被拒绝");
            } catch (IllegalArgumentException expected) {
                // 预期按 UTF-8 字节上限拒绝。
            }
        }

        // 协议 JSON 含显式 null 或畸形字段时，应按约定正常解析或抛出 IllegalArgumentException，而非 ClassCastException。
        JsonObject explicitNullOffsets = JsonParser.parseString(
                "{\"svg\":\"" + SvgImage.encode(SMALL) + "\",\"svgOffsets\":null}").getAsJsonObject();
        check(SvgMessage.read("[svg]", explicitNullOffsets).images().size() == 1, "显式 svgOffsets=null 正常解析");
        for (String malformed : List.of(
                "{\"svg\":null}",
                "{\"svg\":{}}",
                "{\"svg\":\"" + SvgImage.encode(SMALL) + "\",\"svgOffsets\":\"bad\"}",
                "{\"svg\":\"" + SvgImage.encode(SMALL) + "\",\"svgOffsets\":[null]}")) {
            try {
                SvgMessage.read("[svg]", JsonParser.parseString(malformed).getAsJsonObject());
                throw new AssertionError("畸形 SVG 协议 JSON 不应被接受: " + malformed);
            } catch (IllegalArgumentException expected) {
                // 预期抛出受控参数异常，由消息队列安全回退纯文本。
            }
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

        StringBuilder burst = new StringBuilder();
        queue.receive(() -> image, m -> burst.append(m == null ? "正文" : "晚到的图"));
        for (int i = 0; i < 100; i++) queue.ready(() -> burst.append("字"));
        String expected = "正文" + "字".repeat(100);
        check(expected.contentEquals(burst), "慢图片超过一屏历史后降级显示正文，后续消息不再堆积");
        jobs.removeFirst().run();
        check(expected.contentEquals(burst), "已经降级的图片完成后不能再次回显");
    }

    private static void island() {
        var layout = new SvgIslandLayout();
        int previous = 0;
        for (int i = 0; i < 40; i++) {
            layout.advance(true, .01f);
            if (i == 17) check(Math.abs(layout.ease() - .875f) < .001f, "展开用时过半时已展开八分之七");
            float width = layout.width(72, 198, 320);
            float height = layout.height(36, true, 111, 240);
            var clip = layout.clip(160.25f - width / 2, 7.5f, width, height, 36);
            int visible = Math.max(0, clip.bottom() - clip.top());
            check(clip.top() == 44 && visible >= previous && visible <= 111, "展开期间不盖住通知，不改变图片原点");
            previous = visible;
        }
        check(previous == 111 && layout.ease() == 1, "展开后显示完整高度");
        float width = layout.width(38, 198, 320);
        var clip = layout.clip(160.25f - width / 2, 7, width, layout.height(20, false, 111, 240), 0);
        check(clip.left() <= 61 && clip.right() >= 259 && clip.bottom() - clip.top() == 111,
                "临时预览保留圆角内边距且不裁掉图片边缘");
        layout.advance(false, .12f);
        check(Math.abs(layout.ease() - .125f) < .001f, "收起用时过半时只剩八分之一");
        float before = layout.ease();
        layout.advance(true, 0f);
        check(layout.ease() == before, "反向时保持当前展开比例");
        layout.advance(true, .01f);
        check(layout.ease() > before && layout.ease() < before + .1f, "快速反向时不跳帧");
        layout.advance(false, .24f);
        check(layout.ease() == 0 && layout.width(72, 198, 320) == 72, "收起恢复原宽度");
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
