package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNumbers;

import java.awt.Color;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** @see <a href="https://www.w3.org/TR/css-color-4/">CSS 颜色语法及色彩空间转换</a> */
final class SvgColors {
    private static final Map<String, Color> NAMED = namedColors();

    private SvgColors() {
    }

    private static Map<String, Color> namedColors() {
        String[] entries = {
                "aliceblue", "f0f8ff", "antiquewhite", "faebd7", "aqua", "00ffff", "aquamarine", "7fffd4",
                "azure", "f0ffff", "beige", "f5f5dc", "bisque", "ffe4c4", "black", "000000",
                "blanchedalmond", "ffebcd", "blue", "0000ff", "blueviolet", "8a2be2", "brown", "a52a2a",
                "burlywood", "deb887", "cadetblue", "5f9ea0", "chartreuse", "7fff00", "chocolate", "d2691e",
                "coral", "ff7f50", "cornflowerblue", "6495ed", "cornsilk", "fff8dc", "crimson", "dc143c",
                "cyan", "00ffff", "darkblue", "00008b", "darkcyan", "008b8b", "darkgoldenrod", "b8860b",
                "darkgray", "a9a9a9", "darkgreen", "006400", "darkgrey", "a9a9a9", "darkkhaki", "bdb76b",
                "darkmagenta", "8b008b", "darkolivegreen", "556b2f", "darkorange", "ff8c00", "darkorchid", "9932cc",
                "darkred", "8b0000", "darksalmon", "e9967a", "darkseagreen", "8fbc8f", "darkslateblue", "483d8b",
                "darkslategray", "2f4f4f", "darkslategrey", "2f4f4f", "darkturquoise", "00ced1", "darkviolet", "9400d3",
                "deeppink", "ff1493", "deepskyblue", "00bfff", "dimgray", "696969", "dimgrey", "696969",
                "dodgerblue", "1e90ff", "firebrick", "b22222", "floralwhite", "fffaf0", "forestgreen", "228b22",
                "fuchsia", "ff00ff", "gainsboro", "dcdcdc", "ghostwhite", "f8f8ff", "gold", "ffd700",
                "goldenrod", "daa520", "gray", "808080", "green", "008000", "greenyellow", "adff2f",
                "grey", "808080", "honeydew", "f0fff0", "hotpink", "ff69b4", "indianred", "cd5c5c",
                "indigo", "4b0082", "ivory", "fffff0", "khaki", "f0e68c", "lavender", "e6e6fa",
                "lavenderblush", "fff0f5", "lawngreen", "7cfc00", "lemonchiffon", "fffacd", "lightblue", "add8e6",
                "lightcoral", "f08080", "lightcyan", "e0ffff", "lightgoldenrodyellow", "fafad2", "lightgray", "d3d3d3",
                "lightgreen", "90ee90", "lightgrey", "d3d3d3", "lightpink", "ffb6c1", "lightsalmon", "ffa07a",
                "lightseagreen", "20b2aa", "lightskyblue", "87cefa", "lightslategray", "778899", "lightslategrey", "778899",
                "lightsteelblue", "b0c4de", "lightyellow", "ffffe0", "lime", "00ff00", "limegreen", "32cd32",
                "linen", "faf0e6", "magenta", "ff00ff", "maroon", "800000", "mediumaquamarine", "66cdaa",
                "mediumblue", "0000cd", "mediumorchid", "ba55d3", "mediumpurple", "9370db", "mediumseagreen", "3cb371",
                "mediumslateblue", "7b68ee", "mediumspringgreen", "00fa9a", "mediumturquoise", "48d1cc", "mediumvioletred", "c71585",
                "midnightblue", "191970", "mintcream", "f5fffa", "mistyrose", "ffe4e1", "moccasin", "ffe4b5",
                "navajowhite", "ffdead", "navy", "000080", "oldlace", "fdf5e6", "olive", "808000",
                "olivedrab", "6b8e23", "orange", "ffa500", "orangered", "ff4500", "orchid", "da70d6",
                "palegoldenrod", "eee8aa", "palegreen", "98fb98", "paleturquoise", "afeeee", "palevioletred", "db7093",
                "papayawhip", "ffefd5", "peachpuff", "ffdab9", "peru", "cd853f", "pink", "ffc0cb",
                "plum", "dda0dd", "powderblue", "b0e0e6", "purple", "800080", "rebeccapurple", "663399",
                "red", "ff0000", "rosybrown", "bc8f8f", "royalblue", "4169e1", "saddlebrown", "8b4513",
                "salmon", "fa8072", "sandybrown", "f4a460", "seagreen", "2e8b57", "seashell", "fff5ee",
                "sienna", "a0522d", "silver", "c0c0c0", "skyblue", "87ceeb", "slateblue", "6a5acd",
                "slategray", "708090", "slategrey", "708090", "snow", "fffafa", "springgreen", "00ff7f",
                "steelblue", "4682b4", "tan", "d2b48c", "teal", "008080", "thistle", "d8bfd8",
                "tomato", "ff6347", "turquoise", "40e0d0", "violet", "ee82ee", "wheat", "f5deb3",
                "white", "ffffff", "whitesmoke", "f5f5f5", "yellow", "ffff00", "yellowgreen", "9acd32"
        };
        Map<String, Color> map = new HashMap<>(entries.length);
        for (int i = 0; i < entries.length; i += 2) {
            map.put(entries[i], new Color(Integer.parseInt(entries[i + 1], 16)));
        }
        return Map.copyOf(map);
    }

    static Color parse(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (!value.endsWith(")")) return simple(value);
        Sample sample = read(value, 0);
        return sample == null ? null : sample.color();
    }

    private static Color simple(String value) {
        if ("transparent".equals(value)) return new Color(0, true);
        if (value.startsWith("#")) return parseHex(value.substring(1));
        return NAMED.get(value);
    }

    private static Sample read(String value, int depth) {
        if (!value.endsWith(")")) {
            Color c = simple(value);
            if (c == null) return null;
            return new Sample(c.getRed() / 255.0, c.getGreen() / 255.0, c.getBlue() / 255.0, c.getAlpha() / 255.0);
        }
        int open = value.indexOf('(');
        if (open < 0) return null;
        String name = value.substring(0, open);
        String body = value.substring(open + 1, value.length() - 1).trim();
        if ("color-mix".equals(name)) return depth < 8 ? colorMix(body, depth + 1) : null;
        return function(name, body);
    }

    static boolean modern(String value) {
        return value.regionMatches(true, 0, "color", 0, 5) || value.regionMatches(true, 0, "okl", 0, 3)
                || value.regionMatches(true, 0, "lab(", 0, 4) || value.regionMatches(true, 0, "lch(", 0, 4);
    }

    private static Color parseHex(String hex) {
        try {
            int len = hex.length();
            if (hex.startsWith("+")) return null;
            if (len == 3 || len == 4) {
                int r = Character.digit(hex.charAt(0), 16) * 17;
                int g = Character.digit(hex.charAt(1), 16) * 17;
                int b = Character.digit(hex.charAt(2), 16) * 17;
                int a = len == 4 ? Character.digit(hex.charAt(3), 16) * 17 : 255;
                return (r | g | b | a) < 0 ? null : new Color(r, g, b, a);
            }

            if (len == 6) return new Color((int) Long.parseUnsignedLong(hex, 16));
            if (len == 8) {
                long p = Long.parseUnsignedLong(hex, 16);
                return new Color((int) ((p >> 24) & 0xFF), (int) ((p >> 16) & 0xFF),
                        (int) ((p >> 8) & 0xFF), (int) (p & 0xFF));
            }
        } catch (NumberFormatException ignored) {
        }
        return null;
    }

    // 只有旧版 RGB 和 HSL 使用逗号。现代语法允许斜线透明度和缺省通道。
    private static Sample function(String name, String body) {
        boolean rgb = name.equals("rgb") || name.equals("rgba");
        boolean hsl = name.equals("hsl") || name.equals("hsla");
        boolean hueFirst = hsl || name.equals("hwb");
        boolean legacy = body.indexOf(',') >= 0;
        int slash = body.indexOf('/');
        if (legacy && (slash >= 0 || !rgb && !hsl)) return null;
        String[] parts = (slash < 0 ? body : body.substring(0, slash).trim()).split(legacy ? "," : "\\s+", 5);
        int start = name.equals("color") ? 1 : 0;
        if (parts.length != 3 + start && !(legacy && parts.length == 4)) return null;
        boolean polar = name.equals("lch") || name.equals("oklch");
        boolean ok = name.equals("oklab") || name.equals("oklch");
        boolean lab = ok || polar || name.equals("lab");
        boolean percentOnly = hsl || parts[0].trim().endsWith("%");
        double[] values = {0, 0, 0, 1};
        int count = slash < 0 ? parts.length - start : 4;
        for (int i = 0; i < count; i++) {
            String token = (i == 3 && !legacy ? body.substring(slash + 1) : parts[i + start]).trim();
            if (!legacy && "none".equals(token)) {
                values[i] = 0;
                continue;
            }
            SvgNumbers input = new SvgNumbers(token);
            if (hueFirst && i == 0 || polar && i == 2) {
                values[i] = input.angle();
            } else {
                double n = input.number();
                boolean percent = input.take('%');
                if (legacy && i < 3 && percent != percentOnly) return null;
                if (percent) {
                    n /= 100;
                    if (lab && i != 3) n *= i == 0 ? (ok ? 1 : 100) : ok ? .4 : polar ? 150 : 125;
                } else if (i != 3) {
                    if (rgb) n /= 255;
                    if (hueFirst) n /= 100;
                }
                values[i] = n;
            }
            if (!input.end() || !Double.isFinite(values[i])) return null;
        }
        double alpha = Math.clamp(values[3], 0, 1);
        double x = values[0], y = values[1], z = values[2];
        if (rgb) return new Sample(Math.clamp(x, 0, 1), Math.clamp(y, 0, 1), Math.clamp(z, 0, 1), alpha);
        if (hueFirst) return hue(x, y, z, hsl, alpha);
        if (lab) {
            if (polar) {
                double radius = Math.max(0, y), angle = Math.toRadians(z % 360);
                y = radius * Math.cos(angle);
                z = radius * Math.sin(angle);
            }
            return lab(x, y, z, ok, alpha);
        }
        return start == 1 ? predefined(parts[0], x, y, z, alpha) : null;
    }

    private static Sample hue(double x, double y, double z, boolean hsl, double alpha) {
        double h = ((x % 360 + 360) % 360) / 30;
        y = Math.clamp(y, 0, 1);
        z = Math.clamp(z, 0, 1);
        double lightness = z, amplitude = y * Math.min(z, 1 - z);
        if (!hsl) {
            // 白分量与黑分量合计达到一时，按比例归一化为灰色。
            amplitude = Math.max(0, 1 - y - z) / 2;
            lightness = y + z >= 1 ? y / (y + z) : y + amplitude;
        }
        return new Sample(hslChannel(h, lightness, amplitude), hslChannel(h + 8, lightness, amplitude),
                hslChannel(h + 4, lightness, amplitude), alpha);
    }

    private static int byteChannel(double value) {
        return Math.clamp(Math.round(value * 255), 0, 255);
    }

    private static double hslChannel(double phase, double lightness, double amplitude) {
        double k = phase % 12;
        return lightness - amplitude * Math.clamp(Math.min(k - 3, 9 - k), -1, 1);
    }

    // 各颜色空间到线性 sRGB 的复合矩阵，D50 色彩空间已包含到 D65 的白点适配。
    private static final double[] P3 = {
            1.224940176, -0.224940176, 0,
            -0.042056955, 1.042056955, 0,
            -0.019637555, -0.078636046, 1.098273600
    };
    private static final double[] ADOBE = {
            1.398355744, -0.398355744, 0,
            0, 1.000000000, 0,
            0, -0.042928989, 1.042928989
    };
    private static final double[] PRO_PHOTO = {
            2.034380850, -0.727635790, -0.306745060,
            -0.228825732, 1.231742541, -0.002916810,
            -0.008558829, -0.153266702, 1.161825531
    };
    private static final double[] REC_2020 = {
            1.660491002, -0.587641139, -0.072849863,
            -0.124550475, 1.132899897, -0.008349423,
            -0.018150763, -0.100578898, 1.118729661
    };
    private static final double[] D50 = {
            3.134135853, -1.617385998, -0.490662218,
            -0.978795477, 1.916254377, 0.033442873,
            0.071955393, -0.228976760, 1.405386035
    };
    private static final double[] D65 = {
            3.240969942, -1.537383178, -0.498610760,
            -0.969243636, 1.875967502, 0.041555057,
            0.055630080, -0.203976959, 1.056971514
    };
    private static final double[] OK_LMS = {
            4.076741636, -3.307711539, 0.230969903,
            -1.268437973, 2.609757349, -0.341319376,
            -0.004196076, -0.703418618, 1.707614694
    };

    private static Sample predefined(String space, double x, double y, double z, double alpha) {
        return switch (space) {
            case "srgb" -> new Sample(x, y, z, alpha);
            case "srgb-linear" -> encoded(x, y, z, alpha);
            case "display-p3" -> convert(P3, decode(x), decode(y), decode(z), alpha);
            case "display-p3-linear" -> convert(P3, x, y, z, alpha);
            case "a98-rgb" -> convert(ADOBE, power(x, 563.0 / 256), power(y, 563.0 / 256), power(z, 563.0 / 256), alpha);
            case "prophoto-rgb" -> convert(PRO_PHOTO, proPhoto(x), proPhoto(y), proPhoto(z), alpha);
            case "rec2020" -> convert(REC_2020, rec2020(x), rec2020(y), rec2020(z), alpha);
            case "xyz", "xyz-d65" -> convert(D65, x, y, z, alpha);
            case "xyz-d50" -> convert(D50, x, y, z, alpha);
            default -> null;
        };
    }

    private static double decode(double x) {
        return Math.abs(x) <= .04045 ? x / 12.92 : Math.copySign(Math.pow((Math.abs(x) + .055) / 1.055, 2.4), x);
    }

    private static double proPhoto(double x) {
        return Math.abs(x) <= 1.0 / 32 ? x / 16 : power(x, 1.8);
    }

    // 与浏览器使用的 BT.2020 逆光电转换保持一致，包含接近黑色时的线性区间。
    private static double rec2020(double x) {
        double abs = Math.abs(x);
        return abs < .0812429 ? x / 4.5 : Math.copySign(Math.pow((abs + .09929683) / 1.09929683, 1 / .45), x);
    }

    private static double power(double x, double exponent) {
        return Math.copySign(Math.pow(Math.abs(x), exponent), x);
    }

    private static Sample lab(double lightness, double a, double b, boolean ok, double alpha) {
        if (ok) {
            double l = Math.clamp(lightness, 0, 1);
            return convert(OK_LMS, cube(l + .3963377774 * a + .2158037573 * b),
                    cube(l - .1055613458 * a - .0638541728 * b),
                    cube(l - .0894841775 * a - 1.2914855480 * b), alpha);
        }
        double y = (Math.clamp(lightness, 0, 100) + 16) / 116;
        return convert(D50, labComponent(y + a / 500) * .3457 / .3585, labComponent(y),
                labComponent(y - b / 200) * .2958 / .3585, alpha);
    }

    private static double cube(double value) {
        return value * value * value;
    }

    private static double labComponent(double f) {
        return f > 6.0 / 29 ? cube(f) : (116 * f - 16) * 27 / 24389;
    }

    private static Sample convert(double[] m, double x, double y, double z, double alpha) {
        return encoded(m[0] * x + m[1] * y + m[2] * z,
                m[3] * x + m[4] * y + m[5] * z,
                m[6] * x + m[7] * y + m[8] * z, alpha);
    }

    private static Sample encoded(double r, double g, double b, double alpha) {
        return new Sample(encode(r), encode(g), encode(b), alpha);
    }

    private static double encode(double v) {
        return Math.abs(v) <= .0031308 ? 12.92 * v : Math.copySign(1.055 * Math.pow(Math.abs(v), 1 / 2.4) - .055, v);
    }

    // 宽色域端点可以超出显示范围。只有写入最终画面时才裁切和量化。
    private record Sample(double x, double y, double z, double alpha) {
        Color color() {
            return new Color(byteChannel(x), byteChannel(y), byteChannel(z), byteChannel(alpha));
        }

        Sample in(String space) {
            if (space.equals("srgb")) return this;
            if (space.equals("hsl") || space.equals("hwb")) {
                double high = Math.max(x, Math.max(y, z)), low = Math.min(x, Math.min(y, z));
                double delta = high - low;
                double hue = delta == 0 ? Double.NaN : 60 * (high == x ? (y - z) / delta
                        : high == y ? (z - x) / delta + 2 : (x - y) / delta + 4);
                if (hue < 0) hue += 360;
                if (space.equals("hwb")) return new Sample(low, 1 - high, hue, alpha);
                double light = (high + low) / 2;
                double sat = delta == 0 ? 0 : delta / (1 - Math.abs(2 * light - 1));
                return new Sample(sat, light, hue, alpha);
            }
            double r = decode(x), g = decode(y), b = decode(z);
            return switch (space) {
                case "srgb-linear" -> new Sample(r, g, b, alpha);
                case "display-p3" -> encoded(.822461969 * r + .177538031 * g, .033194199 * r + .966805801 * g,
                        .017082631 * r + .072397441 * g + .910519928 * b, alpha);
                case "oklab", "oklch" -> {
                    double l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b);
                    double m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b);
                    double s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b);
                    yield cartesian(.2104542553 * l + .793617785 * m - .0040720468 * s,
                            1.9779984951 * l - 2.428592205 * m + .4505937099 * s,
                            .0259040371 * l + .7827717662 * m - .808675766 * s, space.equals("oklch"));
                }
                case "lab", "lch" -> {
                    double fx = component((.436065743 * r + .385151469 * g + .143078454 * b) * .3585 / .3457);
                    double fy = component(.222493192 * r + .716887054 * g + .060619754 * b);
                    double fz = component((.013923904 * r + .097081285 * g + .714099359 * b) * .3585 / .2958);
                    yield cartesian(116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz), space.equals("lch"));
                }
                default -> null;
            };
        }

        private double component(double v) {
            return v > 216.0 / 24389 ? Math.cbrt(v) : (24389 * v / 27 + 16) / 116;
        }

        private Sample cartesian(double l, double a, double b, boolean polar) {
            if (!polar) return new Sample(l, a, b, alpha);
            double chroma = Math.hypot(a, b);
            double hue = chroma < .00001 ? Double.NaN : (Math.toDegrees(Math.atan2(b, a)) + 360) % 360;
            return new Sample(l, chroma, hue, alpha);
        }
    }

    static Color interpolate(String first, String last, double t) {
        Sample a = read(first.trim().toLowerCase(Locale.ROOT), 0);
        Sample b = read(last.trim().toLowerCase(Locale.ROOT), 0);
        if (a == null || b == null) return null;
        String space = modern(first) || modern(last) ? "oklab" : "srgb";
        return mix(a, b, t, 1, space, "shorter").color();
    }

    private record Weighted(Sample sample, double weight) {
        static Weighted parse(String raw, int depth) {
            SvgNumbers terms = new SvgNumbers(raw);
            String value = terms.component();
            String percent = terms.component();
            if (!terms.end()) return null;
            if (value.endsWith("%")) {
                String swap = percent;
                percent = value;
                value = swap;
            }
            double weight = Double.NaN;
            if (!percent.isEmpty()) {
                SvgNumbers token = new SvgNumbers(percent);
                weight = token.number() / 100;
                if (!(weight >= 0 && weight <= 1) || !token.take('%') || !token.end()) return null;
            }
            Sample c = read(value, depth);
            return c == null ? null : new Weighted(c, weight);
        }
    }

    private static Sample colorMix(String body, int depth) {
        var parts = SvgNumbers.cssList(body, 3);
        if (parts.size() != 3) return null;
        String[] header = parts.getFirst().split("\\s+", 5);
        if ((header.length != 2 && header.length != 4) || !header[0].equals("in")) return null;
        String space = header[1], arc = "shorter";
        if (header.length == 4) {
            arc = header[2];
            if (!polar(space) || !header[3].equals("hue")
                    || !(arc.equals("shorter") || arc.equals("longer") || arc.equals("increasing") || arc.equals("decreasing"))) return null;
        }
        Weighted a = Weighted.parse(parts.get(1), depth), b = Weighted.parse(parts.get(2), depth);
        if (a == null || b == null) return null;
        double start = Double.isNaN(a.weight) ? Double.isNaN(b.weight) ? .5 : 1 - b.weight : a.weight;
        double end = Double.isNaN(b.weight) ? 1 - start : b.weight;
        double total = start + end;
        return total == 0 ? null : mix(a.sample, b.sample, end / total, Math.min(1, total), space, arc);
    }

    private static boolean polar(String space) {
        return space.equals("hsl") || space.equals("hwb") || space.equals("lch") || space.equals("oklch");
    }

    // 通道按预乘透明度插值。极坐标的色相始终按原始权重沿指定方向变化。
    private static Sample mix(Sample first, Sample last, double t, double opacity, String space, String arc) {
        Sample a = first.in(space), b = last.in(space);
        if (a == null || b == null) return null;
        double alpha = a.alpha * (1 - t) + b.alpha * t;
        if (alpha <= 0) return new Sample(0, 0, 0, 0);
        double u = t * b.alpha / alpha;
        double x = a.x + (b.x - a.x) * u, y = a.y + (b.y - a.y) * u, z = a.z + (b.z - a.z) * u;
        alpha *= opacity;
        if (polar(space)) {
            double h1 = Double.isNaN(a.z) ? b.z : a.z, h2 = Double.isNaN(b.z) ? h1 : b.z;
            if (Double.isNaN(h1)) h1 = h2 = 0;
            double diff = h2 - h1;
            diff += switch (arc) {
                case "longer" -> diff > 0 && diff < 180 ? -360 : diff <= 0 && diff > -180 ? 360 : 0;
                case "increasing" -> diff < 0 ? 360 : 0;
                case "decreasing" -> diff > 0 ? -360 : 0;
                default -> diff > 180 ? -360 : diff < -180 ? 360 : 0;
            };
            z = h1 + diff * t;
            if (space.equals("hsl") || space.equals("hwb")) return hue(z, x, y, space.equals("hsl"), alpha);
            double angle = Math.toRadians(z);
            return lab(x, y * Math.cos(angle), y * Math.sin(angle), space.equals("oklch"), alpha);
        }
        if (space.equals("oklab") || space.equals("lab")) return lab(x, y, z, space.equals("oklab"), alpha);
        return predefined(space, x, y, z, alpha);
    }
}
