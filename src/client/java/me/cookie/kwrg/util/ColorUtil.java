package me.cookie.kwrg.util;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ColorUtil {

    private static final Pattern RGB_PATTERN = Pattern.compile("a?rgb\\s*\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)(?:\\s*,\\s*\\d+)?\\s*\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HSL_PATTERN = Pattern.compile("a?hsl\\s*\\(\\s*(\\d+(?:\\.\\d+)?)\\s*,\\s*(\\d+(?:\\.\\d+)?)%?\\s*,\\s*(\\d+(?:\\.\\d+)?)%?(?:\\s*,\\s*\\d+(?:\\.\\d+)?%?)?\\s*\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEX_PATTERN = Pattern.compile("#([A-Fa-f0-9]{6}|[A-Fa-f0-9]{3})");
    private static final Pattern GRADIENT_PATTERN = Pattern.compile("(?:linear-)?gradient\\s*\\((.+)\\)", Pattern.CASE_INSENSITIVE);

    private static final Pattern SPACE_RGB_PATTERN = Pattern.compile("^\\s*(\\d{1,3})\\s+(\\d{1,3})\\s+(\\d{1,3})\\s*$");

    private static final List<String> MODIFIERS = List.of("bold", "underline", "italic", "strikethrough", "obfuscated", "flow");

    private static final String[] STYLE_PRESET_ARRAY = new String[]{
            "rainbow", "sunset", "ocean", "fire", "sakura", "neon", "gold", "purple",
            "bold", "underline", "italic", "strikethrough", "obfuscated", "flow",
            "rainbow bold", "#FF55AA", "rgb(255,100,50)", "gradient(#ff758c,#ff7eb3)", "gradient(#00f2fe,#4facfe,#00ff87)"
    };

    public static final List<String> STYLE_PRESETS = List.of(STYLE_PRESET_ARRAY);

    public static Component applyStyle(String text, String styleConfig) {
        if (text == null || text.isEmpty()) return Component.empty();
        if (styleConfig == null || styleConfig.isBlank()) return Component.literal(text);

        String raw = styleConfig.trim();
        String lower = raw.toLowerCase(Locale.ROOT);

        String transformedText = text;
        if (lower.contains("uppercase") || lower.contains("text-transform: uppercase")) {
            transformedText = ChatText.outsideLinks(text, part -> part.toUpperCase(Locale.ROOT));
        } else if (lower.contains("lowercase") || lower.contains("text-transform: lowercase")) {
            transformedText = ChatText.outsideLinks(text, part -> part.toLowerCase(Locale.ROOT));
        } else if (lower.contains("capitalize") || lower.contains("text-transform: capitalize")) {
            transformedText = ChatText.outsideLinks(text, ColorUtil::capitalizeWords);
        }

        boolean bold = lower.contains("bold") || lower.contains("font-weight: bold") || lower.contains("&l") || lower.contains("§l");
        boolean italic = lower.contains("italic") || lower.contains("font-style: italic") || lower.contains("&o") || lower.contains("§o");
        boolean underlined = lower.contains("underline") || lower.contains("text-decoration: underline") || lower.contains("&n") || lower.contains("§n");
        boolean strikethrough = lower.contains("strikethrough") || lower.contains("text-decoration: line-through") || lower.contains("&m") || lower.contains("§m");
        boolean obfuscated = lower.contains("obfuscated") || lower.contains("&k") || lower.contains("§k");

        boolean isAnimated = lower.contains("rainbow") || lower.contains("animate")
                || lower.contains("flow") || lower.contains("wave") || lower.contains("scroll");

        float timePhase = (float) ((System.currentTimeMillis() % 3000L) / 3000.0);

        FontDescription fontDescription = null;
        if (lower.contains("alt") || lower.contains("font-family: alt") || lower.contains("sga")) {
            fontDescription = new FontDescription.Resource(Identifier.withDefaultNamespace("alt"));
        } else if (lower.contains("uniform") || lower.contains("font-family: uniform")) {
            fontDescription = new FontDescription.Resource(Identifier.withDefaultNamespace("uniform"));
        }

        if (lower.startsWith("rainbow") || lower.contains("rainbow")) {
            return buildRainbowComponent(transformedText, timePhase, bold, italic, underlined, strikethrough, obfuscated, fontDescription);
        }

        Color[] presetColors = getPresetColors(lower);
        if (presetColors != null) {
            return buildGradientFlowComponent(transformedText, presetColors, isAnimated ? timePhase : 0.0F, bold, italic, underlined, strikethrough, obfuscated, fontDescription);
        }

        Matcher gradMatcher = GRADIENT_PATTERN.matcher(raw);
        if (gradMatcher.find()) {
            Color[] colors = parseColorList(gradMatcher.group(1));
            if (colors.length >= 2) {
                return buildGradientFlowComponent(transformedText, colors, isAnimated ? timePhase : 0.0F, bold, italic, underlined, strikethrough, obfuscated, fontDescription);
            }
        }

        Color singleColor = parseSingleColor(raw);
        if (singleColor != null) {
            Style style = Style.EMPTY
                    .withColor(TextColor.fromRgb(singleColor.getRGB() & 0xFFFFFF))
                    .withBold(bold)
                    .withItalic(italic)
                    .withUnderlined(underlined)
                    .withStrikethrough(strikethrough)
                    .withObfuscated(obfuscated)
                    .withFont(fontDescription);
            return Component.literal(transformedText).withStyle(style);
        }

        String legacy = raw.replace('&', '§') + transformedText + "§r";
        return Component.literal(legacy);
    }

    private static Component buildRainbowComponent(String text, float timePhase, boolean bold, boolean italic, boolean underlined, boolean strikethrough, boolean obfuscated, FontDescription font) {
        MutableComponent root = Component.empty();
        int[] codePoints = text.codePoints().toArray();
        int length = codePoints.length;

        for (int i = 0; i < length; i++) {
            float hue = (timePhase + (float) i * 0.05F) % 1.0F;
            if (hue < 0) hue += 1.0F;
            int rgb = Color.HSBtoRGB(hue, 0.85F, 1.0F) & 0xFFFFFF;

            Style style = Style.EMPTY
                    .withColor(TextColor.fromRgb(rgb))
                    .withBold(bold)
                    .withItalic(italic)
                    .withUnderlined(underlined)
                    .withStrikethrough(strikethrough)
                    .withObfuscated(obfuscated)
                    .withFont(font);

            root.append(Component.literal(new String(Character.toChars(codePoints[i]))).withStyle(style));
        }
        return root;
    }

    private static Component buildGradientFlowComponent(String text, Color[] colors, float timePhase, boolean bold, boolean italic, boolean underlined, boolean strikethrough, boolean obfuscated, FontDescription font) {
        MutableComponent root = Component.empty();
        int[] codePoints = text.codePoints().toArray();
        int length = codePoints.length;

        if (colors == null || colors.length == 0) {
            return Component.literal(text);
        }

        if (colors.length == 1) {
            Style style = Style.EMPTY
                    .withColor(TextColor.fromRgb(colors[0].getRGB() & 0xFFFFFF))
                    .withBold(bold)
                    .withItalic(italic)
                    .withUnderlined(underlined)
                    .withStrikethrough(strikethrough)
                    .withObfuscated(obfuscated)
                    .withFont(font);
            return Component.literal(text).withStyle(style);
        }

        Color[] cycleColors;
        if (timePhase > 0.0F) {
            cycleColors = new Color[colors.length + 1];
            System.arraycopy(colors, 0, cycleColors, 0, colors.length);
            cycleColors[colors.length] = colors[0];
        } else {
            cycleColors = colors;
        }

        int segments = cycleColors.length - 1;

        for (int i = 0; i < length; i++) {
            float progress;
            if (timePhase > 0.0F) {
                float charOffset = (float) i * 0.06F;
                progress = (charOffset - timePhase) % 1.0F;
                if (progress < 0) progress += 1.0F;
            } else {
                progress = (length == 1) ? 0 : (float) i / (float) (length - 1);
            }

            float scaled = progress * segments;
            int index = Math.min((int) scaled, segments - 1);
            float factor = scaled - index;

            Color c1 = cycleColors[index];
            Color c2 = cycleColors[index + 1];

            int r = (int) (c1.getRed() + factor * (c2.getRed() - c1.getRed()));
            int g = (int) (c1.getGreen() + factor * (c2.getGreen() - c1.getGreen()));
            int b = (int) (c1.getBlue() + factor * (c2.getBlue() - c1.getBlue()));
            int rgb = ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);

            Style style = Style.EMPTY
                    .withColor(TextColor.fromRgb(rgb))
                    .withBold(bold)
                    .withItalic(italic)
                    .withUnderlined(underlined)
                    .withStrikethrough(strikethrough)
                    .withObfuscated(obfuscated)
                    .withFont(font);

            root.append(Component.literal(new String(Character.toChars(codePoints[i]))).withStyle(style));
        }
        return root;
    }

    private static Color[] getPresetColors(String name) {
        if (name.contains("sunset")) {
            return new Color[]{new Color(0xFF5E62), new Color(0xFF9966), new Color(0xE056FD)};
        } else if (name.contains("ocean")) {
            return new Color[]{new Color(0x2B5876), new Color(0x4E4376), new Color(0x00D2FF)};
        } else if (name.contains("fire")) {
            return new Color[]{new Color(0xFF0844), new Color(0xFFB199), new Color(0xF6D365)};
        } else if (name.contains("sakura")) {
            return new Color[]{new Color(0xFF9A9E), new Color(0xFECFEF), new Color(0xFFA6B9)};
        } else if (name.contains("neon")) {
            return new Color[]{new Color(0x00F2FE), new Color(0x4FACFE), new Color(0x00FF87)};
        } else if (name.contains("gold")) {
            return new Color[]{new Color(0xF12711), new Color(0xF5AF19), new Color(0xFFDF00)};
        } else if (name.contains("purple")) {
            return new Color[]{new Color(0x8A2387), new Color(0xE94057), new Color(0xF27121)};
        }
        return null;
    }

    public static String mergePreset(String current, String preset) {
        if (MODIFIERS.contains(preset.toLowerCase())) {
            if (current.toLowerCase().contains(preset.toLowerCase())) {
                return current.replaceAll("(?i)\\b" + preset + "\\b", "").trim().replaceAll(" +", " ");
            }
            return current.isEmpty() ? preset : current + " " + preset;
        }

        List<String> currentMods = new ArrayList<>();
        for (String mod : MODIFIERS) {
            if (current.toLowerCase().matches(".*\\b" + mod + "\\b.*")) {
                currentMods.add(mod);
            }
        }

        StringBuilder sb = new StringBuilder(preset);
        for (String mod : currentMods) {
            if (!preset.toLowerCase().matches(".*\\b" + mod + "\\b.*")) {
                sb.append(" ").append(mod);
            }
        }
        return sb.toString().trim();
    }

    public static Color parseSingleColor(String str) {
        if (str == null || str.isBlank()) return null;

        Matcher hslMatcher = HSL_PATTERN.matcher(str);
        if (hslMatcher.find()) {
            float h = Float.parseFloat(hslMatcher.group(1)) % 360.0F / 360.0F;
            float s = Float.parseFloat(hslMatcher.group(2)) / 100.0F;
            float l = Float.parseFloat(hslMatcher.group(3)) / 100.0F;
            if (!Float.isFinite(h) || !Float.isFinite(s) || !Float.isFinite(l)) return null;
            return hslToRgb(h, s, l);
        }

        Matcher rgbMatcher = RGB_PATTERN.matcher(str);
        if (rgbMatcher.find()) {
            Integer red = parseChannel(rgbMatcher.group(1));
            Integer green = parseChannel(rgbMatcher.group(2));
            Integer blue = parseChannel(rgbMatcher.group(3));
            if (red == null || green == null || blue == null) return null;
            return new Color(red, green, blue);
        }

        Matcher hexMatcher = HEX_PATTERN.matcher(str);
        if (hexMatcher.find()) {
            String hex = hexMatcher.group(1);
            if (hex.length() == 3) {
                hex = "" + hex.charAt(0) + hex.charAt(0) + hex.charAt(1) + hex.charAt(1) + hex.charAt(2) + hex.charAt(2);
            }
            return new Color(Integer.parseInt(hex, 16));
        }

        return null;
    }

    public static Color parseHexLoose(String raw) {
        if (raw == null) return null;
        String clean = raw.trim();
        if (clean.startsWith("#")) {
            clean = clean.substring(1);
        }
        if (clean.matches("[A-Fa-f0-9]{3}|[A-Fa-f0-9]{6}")) {
            return parseSingleColor("#" + clean);
        }
        return null;
    }

    public static Color parseRgbLoose(String raw) {
        if (raw == null || raw.isBlank()) return null;
        Color direct = parseSingleColor(raw);
        if (direct != null) return direct;
        Matcher m = SPACE_RGB_PATTERN.matcher(raw);
        if (m.matches()) {
            int r = clampChannel(Integer.parseInt(m.group(1)));
            int g = clampChannel(Integer.parseInt(m.group(2)));
            int b = clampChannel(Integer.parseInt(m.group(3)));
            return new Color(r, g, b);
        }
        return null;
    }

    private static Integer parseChannel(String raw) {
        try {
            return clampChannel(Integer.parseInt(raw));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int clampChannel(int v) {
        return Math.clamp(v, 0, 255);
    }

    public static int applyHslTransform(int rgb, float hue, float saturation, float lightness) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        float[] hsb = Color.RGBtoHSB(r, g, b, null);

        hsb[0] = (hue / 360.0f) % 1.0f;
        hsb[1] = Math.clamp(hsb[1] * saturation, 0.0f, 1.0f);
        hsb[2] = Math.clamp(hsb[2] * lightness, 0.0f, 1.0f);

        return Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]) & 0xFFFFFF;
    }

    public static double relativeLuminance(int rgb) {
        double r = linearChannel((rgb >> 16) & 0xFF);
        double g = linearChannel((rgb >> 8) & 0xFF);
        double b = linearChannel(rgb & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    public static double contrastRatio(int foreground, int background) {
        double a = relativeLuminance(foreground);
        double b = relativeLuminance(background);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static double linearChannel(int channel) {
        double v = channel / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    public static int neighborTone(int rgb, float brightnessDelta) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        float[] hsb = Color.RGBtoHSB(r, g, b, null);
        hsb[1] = Math.min(1.0f, hsb[1] * 1.1f);
        hsb[2] = hsb[2] < 0.5f
                ? Math.min(1.0f, hsb[2] + brightnessDelta)
                : Math.max(0.0f, hsb[2] - brightnessDelta);
        return Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]) & 0xFFFFFF;
    }

    public static int deriveOutline(int bgRgb) {
        int r = (bgRgb >> 16) & 0xFF;
        int g = (bgRgb >> 8) & 0xFF;
        int b = bgRgb & 0xFF;
        float[] hsb = Color.RGBtoHSB(r, g, b, null);
        float hue = hsb[0], sat = hsb[1], bri = hsb[2];

        if (bri < 0.5f) {
            sat = Math.max(0.0f, sat * 0.6f);
            bri = Math.min(1.0f, bri + 0.35f + (1.0f - bri) * 0.25f);
        } else {
            sat = Math.min(1.0f, sat * 1.25f);
            bri = Math.max(0.0f, bri * 0.60f);
        }
        return Color.HSBtoRGB(hue, sat, bri) & 0xFFFFFF;
    }

    private static Color[] parseColorList(String colorListStr) {
        List<Color> result = new ArrayList<>();
        String[] parts = colorListStr.split(",");
        for (String part : parts) {
            Color c = parseSingleColor(part.trim());
            if (c != null) {
                result.add(c);
            }
        }
        return result.toArray(new Color[0]);
    }

    private static Color hslToRgb(float h, float s, float l) {
        float q = l < 0.5F ? l * (1.0F + s) : l + s - l * s;
        float p = 2.0F * l - q;
        float r = hueToRgb(p, q, h + 1.0F / 3.0F);
        float g = hueToRgb(p, q, h);
        float b = hueToRgb(p, q, h - 1.0F / 3.0F);
        return new Color(clampChannel((int) (r * 255)), clampChannel((int) (g * 255)), clampChannel((int) (b * 255)));
    }

    private static float hueToRgb(float p, float q, float t) {
        if (t < 0.0F) t += 1.0F;
        if (t > 1.0F) t -= 1.0F;
        if (t < 1.0F / 6.0F) return p + (q - p) * 6.0F * t;
        if (t < 1.0F / 2.0F) return q;
        if (t < 2.0F / 3.0F) return p + (q - p) * (2.0F / 3.0F - t) * 6.0F;
        return p;
    }

    public static int[] rgbToHsl(Color color) {
        if (color == null) return new int[]{0, 0, 0};
        float r = color.getRed() / 255.0f;
        float g = color.getGreen() / 255.0f;
        float b = color.getBlue() / 255.0f;

        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float delta = max - min;

        float h = 0.0f;
        float s = 0.0f;
        float l = (max + min) / 2.0f;

        if (delta > 0.00001f) {
            s = (l < 0.5f) ? (delta / (max + min)) : (delta / (2.0f - max - min));

            if (max == r) {
                h = (g - b) / delta + (g < b ? 6.0f : 0.0f);
            } else if (max == g) {
                h = (b - r) / delta + 2.0f;
            } else {
                h = (r - g) / delta + 4.0f;
            }
            h *= 60.0f;
        }

        int hDeg = Math.round(h) % 360;
        if (hDeg < 0) hDeg += 360;
        int sPct = Math.round(s * 100.0f);
        int lPct = Math.round(l * 100.0f);

        return new int[]{hDeg, sPct, lPct};
    }

    private static String capitalizeWords(String str) {
        String[] words = str.split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            if (!words[i].isEmpty()) {
                sb.append(Character.toUpperCase(words[i].charAt(0)));
                if (words[i].length() > 1) {
                    sb.append(words[i].substring(1).toLowerCase());
                }
            }
            if (i < words.length - 1) sb.append(" ");
        }
        return sb.toString();
    }

    public static boolean isValidStyle(String styleConfig) {
        if (styleConfig == null || styleConfig.isBlank()) return true;

        String raw = styleConfig.trim();
        String lower;

        Matcher gradMatcher = GRADIENT_PATTERN.matcher(raw);
        if (gradMatcher.find()) {
            Color[] colors = parseColorList(gradMatcher.group(1));
            if (colors.length < 2) return false;
            raw = gradMatcher.replaceAll("").trim();
//            lower = raw.toLowerCase(Locale.ROOT);
        }

        raw = RGB_PATTERN.matcher(raw).replaceAll("").trim();
        raw = HSL_PATTERN.matcher(raw).replaceAll("").trim();
        raw = HEX_PATTERN.matcher(raw).replaceAll("").trim();
        lower = raw.toLowerCase(Locale.ROOT);

        if (raw.isBlank()) return true;

        String[] tokens = lower.split("\\s+");
        for (String token : tokens) {
            if (token.isBlank()) continue;
            if (isKnownToken(token)) continue;
            if (token.matches("(?i)[&§][0-9a-fk-or]")) continue;

            return false;
        }

        return true;
    }

    private static boolean isKnownToken(String token) {
        return token.equals("rainbow") || token.equals("animate") || token.equals("flow") || token.equals("wave") || token.equals("scroll")
                || token.equals("sunset") || token.equals("ocean") || token.equals("fire") || token.equals("sakura")
                || token.equals("neon") || token.equals("gold") || token.equals("purple")
                || token.equals("bold") || token.equals("italic") || token.equals("underline")
                || token.equals("strikethrough") || token.equals("obfuscated")
                || token.equals("uppercase") || token.equals("lowercase") || token.equals("capitalize")
                || token.equals("alt") || token.equals("sga") || token.equals("uniform");
    }

    public static boolean isAnimatedStyle(String styleConfig) {
        if (styleConfig == null || styleConfig.isBlank()) return false;
        String lower = styleConfig.toLowerCase(Locale.ROOT);
        return lower.contains("rainbow") || lower.contains("animate")
                || lower.contains("flow") || lower.contains("wave") || lower.contains("scroll");
    }

    public static float parseOpacityPercent(String raw) {
        try {
            float parsed = Float.parseFloat(raw.trim());
            return Float.isFinite(parsed) ? parsed : Float.NaN;
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    public static int brightenRgb(int rgb, float factor) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        r = Math.min(255, (int) (r + (255 - r) * factor));
        g = Math.min(255, (int) (g + (255 - g) * factor));
        b = Math.min(255, (int) (b + (255 - b) * factor));
        return (r << 16) | (g << 8) | b;
    }

    public static String styledLegacyText(String value) {
        String converted = convertLegacyCodes(value, true);
        return converted.indexOf('§') < 0 ? converted : converted + "§r";
    }

    public static String convertLegacyCodes(String value, boolean keepCodes) {
        if (value == null || value.isEmpty()) return "";

        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < value.length() && isLegacyCode(value.charAt(i + 1))) {
                if (keepCodes) {
                    sb.append('§').append(value.charAt(i + 1));
                }
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    public static boolean isLegacyCode(char c) {
        char lower = (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
        return (lower >= '0' && lower <= '9')
                || (lower >= 'a' && lower <= 'f')
                || (lower >= 'k' && lower <= 'o')
                || lower == 'r';
    }

    public static int ensureAlpha(int color) {
        if ((color & 0xFF000000) == 0) {
            return color | 0xFF000000;
        }
        return color;
    }
}
