package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgParser;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 自定义属性在声明它的元素上求值，子元素继承已求值的结果。 */
final class SvgVariables {
    private static final int MAX_DEPTH = 16;
    private static final int MAX_REFERENCES = 64;
    // 限制单作用域自定义属性数量与累计字符预算，防止深层嵌套重复展开导致堆内存暴涨。
    private static final int MAX_VARIABLES = 128;
    private static final int MAX_SCOPE_CHARS = 65536;
    @SuppressWarnings("StringOperationCanBeSimplified")
    private static final String CYCLE = new String("cycle");
    @SuppressWarnings("StringOperationCanBeSimplified")
    private static final String INVALID = new String("invalid");

    private final Map<String, String> inherited;
    private final Map<String, String> local = new HashMap<>();
    private final Map<String, String> resolved = new HashMap<>();
    private final Set<String> resolving = new HashSet<>();
    private int references;

    private SvgVariables(Map<String, String> inherited) {
        this.inherited = inherited;
    }

    static Map<String, String> resolve(Map<String, String> props, Map<String, String> inherited) {
        SvgVariables scope = null;
        var keys = props.keySet().iterator();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!key.startsWith("--")) continue;
            if (scope == null) scope = new SvgVariables(inherited);
            if (scope.local.size() < MAX_VARIABLES) {
                scope.local.put(key, props.get(key));
            }
            keys.remove();
        }
        if (scope == null) return inherited;
        Map<String, String> result = new HashMap<>(inherited);
        int totalChars = 0;
        for (String existing : result.values()) totalChars += existing.length();
        for (String key : scope.local.keySet()) {
            scope.references = 0;
            String value = scope.lookup(key, 0);
            String previous = result.get(key);
            if (value == null || value == CYCLE) {
                if (previous != null) {
                    totalChars -= previous.length();
                    result.remove(key);
                }
            } else {
                int nextChars = totalChars - (previous == null ? 0 : previous.length()) + value.length();
                if (previous == null && result.size() >= MAX_VARIABLES) continue;
                if (nextChars > MAX_SCOPE_CHARS) continue;
                totalChars = nextChars;
                result.put(key, value);
            }
        }
        return result;
    }

    static String substitute(String value, Map<String, String> variables) {
        if (!containsVar(value)) return value;
        String resolved = new SvgVariables(variables).expand(value, 0);
        return resolved == CYCLE ? null : resolved;
    }

    static boolean containsVar(String value) {
        return value != null && findVar(value, 0) >= 0;
    }

    private static int findVar(String text, int from) {
        int len = text.length();
        for (int i = from; i + 4 <= len; i++) {
            if (text.regionMatches(true, i, "var(", 0, 4)) {
                if (i == 0 || !isIdentChar(text.charAt(i - 1))) return i;
            }
        }
        return -1;
    }

    private static boolean isIdentChar(char c) {
        return Character.isLetterOrDigit(c) || c == '-' || c == '_';
    }

    private String lookup(String key, int depth) {
        String raw = local.get(key);
        if (raw == null) return inherited.get(key);
        // 自定义属性的全局关键字在变量自身的层叠阶段生效，不传给使用 var() 的属性。
        if ("initial".equalsIgnoreCase(raw)) return null;
        if ("unset".equalsIgnoreCase(raw) || "inherit".equalsIgnoreCase(raw)
                || "revert".equalsIgnoreCase(raw) || "revert-layer".equalsIgnoreCase(raw)) return inherited.get(key);
        String cached = resolved.get(key);
        if (cached != null) return cached == INVALID ? null : cached;
        if (!resolving.add(key)) return CYCLE;
        String value = expand(raw, depth);
        resolving.remove(key);
        // 缓存同作用域内已求值变量，防止大量变量共享同一个长前缀时反复展开并放大堆分配。
        if (value != null && value != CYCLE) {
            resolved.put(key, value);
        } else if (depth == 0) {
            resolved.put(key, value == CYCLE ? CYCLE : INVALID);
        }
        return value;
    }

    // 限制递归、引用次数和输出长度，避免循环引用或重复拼接耗尽渲染线程。
    private String expand(String raw, int depth) {
        if (depth > MAX_DEPTH) return null;
        int pos = findVar(raw, 0);
        if (pos < 0) return raw;
        StringBuilder out = null;
        int start = 0;
        while (pos >= 0) {
            if (++references > MAX_REFERENCES) return null;
            int end = pos + 4, comma = -1, nesting = 1;
            for (; end < raw.length(); end++) {
                char c = raw.charAt(end);
                if (c == '(') nesting++;
                if (c == ')' && --nesting == 0) break;
                if (c == ',' && nesting == 1 && comma < 0) comma = end;
            }
            if (end == raw.length()) return null;
            String key = raw.substring(pos + 4, comma < 0 ? end : comma).trim();
            if (!key.startsWith("--")) return null;
            String value = lookup(key, depth + 1);
            // 循环引用按 CSS 规范直接判为无效，不允许通过循环内的回退值打破环。
            if (value == CYCLE) return CYCLE;
            if (value == null && comma >= 0) {
                value = expand(raw.substring(comma + 1, end).trim(), depth + 1);
                if (value == CYCLE) return CYCLE;
            }
            if (value == null) return null;
            // 纯 var(--x) 引用直接复用既有字符串对象，减少嵌套作用域下的重复分配。
            if (out == null && pos == 0 && end == raw.length() - 1) {
                return value.length() > SvgParser.MAX_ATTRIBUTE ? null : value;
            }
            if (out == null) out = new StringBuilder();
            if (out.length() + pos - start + value.length() > SvgParser.MAX_ATTRIBUTE) return null;
            out.append(raw, start, pos).append(value);
            start = end + 1;
            pos = findVar(raw, start);
        }
        if (out.length() + raw.length() - start > SvgParser.MAX_ATTRIBUTE) return null;
        return out.append(raw, start, raw.length()).toString();
    }
}
