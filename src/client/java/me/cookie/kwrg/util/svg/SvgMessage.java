package me.cookie.kwrg.util.svg;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** 第 i 张图片位于第 i 段和第 i + 1 段文字之间，首尾和相邻图片间允许空串。 */
public record SvgMessage(List<String> text, List<SvgImage> images) {
    // 原版只保留最近 100 行，每张图片最多占 20 行，留出文字空间。
    public static final int MAX_IMAGES = 4;
    public static final String TOKEN = "[svg]";

    public SvgMessage {
        text = List.copyOf(text);
        images = List.copyOf(images);
        if (text.size() != images.size() + 1 || images.size() > MAX_IMAGES) {
            throw new IllegalArgumentException("图片数量与正文不匹配");
        }
    }

    public static SvgMessage fromDraft(String value) {
        List<String> text = new ArrayList<>();
        List<SvgImage> images = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            SvgImage image = SvgImage.Draft.get(value.charAt(i));
            if (image == null) continue;
            text.add(value.substring(start, i));
            images.add(image);
            start = i + 1;
        }
        text.add(value.substring(start));
        return new SvgMessage(text, images);
    }

    public String content() {
        return String.join(TOKEN, text);
    }

    public void writeTo(JsonObject json) {
        json.addProperty("content", content());
        if (images.isEmpty()) return;

        JsonArray payloads = new JsonArray();
        JsonArray offsets = new JsonArray();
        int offset = 0;
        int total = 0;
        for (int i = 0; i < images.size(); i++) {
            String payload = SvgImage.encode(images.get(i).source());
            total += payload.length();
            if (total > SvgImage.MAX_PAYLOAD_CHARS) throw new IllegalArgumentException("图片载荷过大");
            payloads.add(payload);
            offset += text.get(i).length();
            offsets.add(offset);
            offset += TOKEN.length();
        }
        // 单图沿用旧版字符串。正文手打了同名占位符时才需要额外标明位置。
        json.add("svg", images.size() == 1 ? payloads.get(0) : payloads);
        if (text.stream().anyMatch(part -> part.contains(TOKEN))) json.add("svgOffsets", offsets);
    }

    public static SvgMessage read(String body, JsonObject json) {
        JsonElement field = json.get("svg");
        JsonArray payloads = new JsonArray();
        if (field.isJsonArray()) payloads = field.getAsJsonArray();
        else payloads.add(field);
        int count = payloads.size();
        if (count < 1 || count > MAX_IMAGES) throw new IllegalArgumentException("图片数量异常");
        JsonArray offsets = json.getAsJsonArray("svgOffsets");
        if (offsets != null && offsets.size() != count) throw new IllegalArgumentException("图片位置数量异常");
        // 旧客户端发送时会删掉正文中的占位符。
        if (count == 1 && offsets == null && !body.contains(TOKEN)) body += TOKEN;

        List<String> text = new ArrayList<>();
        List<SvgImage> images = new ArrayList<>();
        int start = 0;
        int total = 0;
        for (int i = 0; i < count; i++) {
            int pos = offsets == null ? body.indexOf(TOKEN, start) : offsets.get(i).getAsInt();
            if (pos < start || !body.startsWith(TOKEN, pos)) throw new IllegalArgumentException("图片位置异常");
            text.add(body.substring(start, pos));
            start = pos + TOKEN.length();
            String payload = payloads.get(i).getAsJsonPrimitive().getAsString();
            total += payload.length();
            if (total > SvgImage.MAX_PAYLOAD_CHARS) throw new IllegalArgumentException("图片载荷过大");
            images.add(SvgImage.decode(payload));
        }
        text.add(body.substring(start));
        return new SvgMessage(text, images);
    }
}
