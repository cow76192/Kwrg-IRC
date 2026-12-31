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
        StringBuilder segment = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            SvgImage image = SvgImage.Draft.get(ch);
            if (image == null) {
                segment.append(ch);
                continue;
            }
            // 草稿内若通过复制粘贴产生超出上限的占位符，丢弃超出部分，避免触发主线程异常或泄漏私有区字符。
            if (images.size() >= MAX_IMAGES) continue;
            text.add(segment.toString());
            segment.setLength(0);
            images.add(image);
        }
        text.add(segment.toString());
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
        if (json == null) throw new IllegalArgumentException("图片载荷缺失");
        if (body == null) body = "";
        JsonElement field = json.get("svg");
        if (field == null || field.isJsonNull()) throw new IllegalArgumentException("图片载荷缺失");
        JsonArray payloads = new JsonArray();
        if (field.isJsonArray()) payloads = field.getAsJsonArray();
        else payloads.add(field);
        int count = payloads.size();
        if (count < 1 || count > MAX_IMAGES) throw new IllegalArgumentException("图片数量异常");
        JsonElement offsetsField = json.get("svgOffsets");
        JsonArray offsets = null;
        if (offsetsField != null && !offsetsField.isJsonNull()) {
            if (!offsetsField.isJsonArray()) throw new IllegalArgumentException("图片位置格式异常");
            offsets = offsetsField.getAsJsonArray();
            if (offsets.size() != count) throw new IllegalArgumentException("图片位置数量异常");
        }
        // 旧客户端发送时会删掉正文中的占位符。
        if (count == 1 && offsets == null && !body.contains(TOKEN)) body += TOKEN;

        List<String> text = new ArrayList<>();
        List<SvgImage> images = new ArrayList<>();
        int start = 0;
        int total = 0;
        for (int i = 0; i < count; i++) {
            int pos;
            if (offsets == null) {
                pos = body.indexOf(TOKEN, start);
            } else {
                JsonElement offsetEl = offsets.get(i);
                if (offsetEl == null || !offsetEl.isJsonPrimitive() || !offsetEl.getAsJsonPrimitive().isNumber()) {
                    throw new IllegalArgumentException("图片位置异常");
                }
                double raw = offsetEl.getAsDouble();
                if (!Double.isFinite(raw) || raw != Math.rint(raw) || raw < start || raw > body.length()) {
                    throw new IllegalArgumentException("图片位置异常");
                }
                pos = (int) raw;
            }
            if (pos < start || !body.startsWith(TOKEN, pos)) throw new IllegalArgumentException("图片位置异常");
            text.add(body.substring(start, pos));
            start = pos + TOKEN.length();
            JsonElement payloadEl = payloads.get(i);
            if (payloadEl == null || !payloadEl.isJsonPrimitive() || !payloadEl.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("图片载荷格式异常");
            }
            String payload = payloadEl.getAsString();
            total += payload.length();
            if (total > SvgImage.MAX_PAYLOAD_CHARS) throw new IllegalArgumentException("图片载荷过大");
            images.add(SvgImage.decode(payload));
        }
        text.add(body.substring(start));
        return new SvgMessage(text, images);
    }
}
