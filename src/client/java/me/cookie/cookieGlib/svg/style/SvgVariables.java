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

    private final Map<String, String> inherited;
    private final Map<String, String> local = new HashMap<>();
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
            scope.local.put(key, props.get(key));
            keys.remove();
        }
        if (scope == null) return inherited;
        Map<String, String> result = new HashMap<>(inherited);
        for (String key : scope.local.keySet()) {
            scope.references = 0;
            String value = scope.lookup(key, 0);
            if (value == null) result.remove(key);
            else result.put(key, value);
        }
        return result;
    }

    static String substitute(String value, Map<String, String> variables) {
        if (!value.contains("var(")) return value;
        return new SvgVariables(variables).expand(value, 0);
    }

    private String lookup(String key, int depth) {
        String raw = local.get(key);
        if (raw == null) return inherited.get(key);
        if (!resolving.add(key)) return null;
        String value = expand(raw, depth);
        resolving.remove(key);
        return value;
    }

    // 限制递归、引用次数和输出长度，避免循环引用或重复拼接耗尽渲染线程。
    private String expand(String raw, int depth) {
        if (depth > MAX_DEPTH) return null;
        int pos = raw.indexOf("var(");
        if (pos < 0) return raw;
        StringBuilder out = new StringBuilder();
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
            if (value == null && comma >= 0) value = expand(raw.substring(comma + 1, end).trim(), depth + 1);
            if (value == null || out.length() + pos - start + value.length() > SvgParser.MAX_ATTRIBUTE) return null;
            out.append(raw, start, pos).append(value);
            start = end + 1;
            pos = raw.indexOf("var(", start);
        }
        if (out.length() + raw.length() - start > SvgParser.MAX_ATTRIBUTE) return null;
        return out.append(raw, start, raw.length()).toString();
    }
}
