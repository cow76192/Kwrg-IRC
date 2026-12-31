package me.cookie.cookieGlib.svg.style;

import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.style.SvgStyle.Rule;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** 独立 SVG 图片的元素树不会随帧变化。只绑定规则，不缓存继承值、变量或动画采样。 */
record SvgSelector(String source, List<String> tokens, int specificity, int parts, List<Step> steps) {
    private static final int CLASS = 1 << 10, ID = 1 << 20;
    private static final int MAX_NESTING = 8, MAX_PARTS = 128;
    private static final Pattern NTH = Pattern.compile("([+-]?\\d*)n(?:\\s*([+-])\\s*(\\d+))?");
    private static final Pattern OF = Pattern.compile("(?<=\\s)of(?=\\s)");

    static final class Sheet extends AbstractList<Rule> implements RandomAccess {
        private final List<Rule> source;
        private final Map<SvgNode, Map<SvgNode, List<Rule>>> scopes = new IdentityHashMap<>();

        Sheet(SvgNode root, List<Rule> rules) {
            source = List.copyOf(rules);
            // 稳定排序保留相同优先级下的文档顺序。
            var order = new ArrayList<>(source);
            order.sort(Comparator.comparingInt(Rule::specificity));
            var selectors = order.stream().map(rule -> parse(rule.selector())).toList();
            int complexity = selectors.stream().flatMap(List::stream).mapToInt(SvgSelector::parts).sum();
            var tree = elements(root);
            Map<BitSet, List<Rule>> shared = new HashMap<>();
            int nodes = tree.size();
            checkCost(nodes, complexity);
            scopes.put(null, bind(tree, order, selectors, shared));
            if (source.stream().noneMatch(rule -> rule.tokens().size() > 1 || rule.selector().contains(":"))) return;

            // use 实例的祖先和兄弟关系止于引用根。同一目标只单独匹配一次，不递归展开嵌套引用。
            for (Element e : tree) {
                if (!e.node.tag().equals("use")) continue;
                SvgNode target = root.resolve(e.node.href());
                if (target == null || scopes.containsKey(target)) continue;
                var instance = elements(target);
                nodes += instance.size();
                checkCost(nodes, complexity);
                scopes.put(target, bind(instance, order, selectors, shared));
            }
        }

        private static void checkCost(int nodes, int complexity) {
            if (nodes > SvgParser.MAX_INSTANCE_NODES || (long) nodes * complexity > 16L * 1024 * 1024) {
                throw new IllegalArgumentException("svg selectors too complex");
            }
        }

        private static Map<SvgNode, List<Rule>> bind(List<Element> tree, List<Rule> order,
                                                    List<List<SvgSelector>> selectors, Map<BitSet, List<Rule>> shared) {
            BitSet[] rows = new BitSet[tree.size()];
            for (int i = 0; i < order.size(); i++) {
                for (var selector : selectors.get(i)) {
                    BitSet selected = selector.select(tree);
                    for (int j = selected.nextSetBit(0); j >= 0; j = selected.nextSetBit(j + 1)) {
                        if (rows[j] == null) rows[j] = new BitSet();
                        rows[j].set(i);
                    }
                }
            }
            // 具有相同命中集的节点共用一份列表，通配符不会为每个节点复制全部规则。
            Map<SvgNode, List<Rule>> matches = new IdentityHashMap<>();
            for (int i = 0; i < rows.length; i++) {
                if (rows[i] == null) continue;
                matches.put(tree.get(i).node, shared.computeIfAbsent(rows[i], row -> selectRules(row, order)));
            }
            return matches;
        }

        private static List<Rule> selectRules(BitSet row, List<Rule> order) {
            int last = row.length() - 1;
            if (row.previousSetBit(last - 1) < 0) return List.of(order.get(last));
            // 同一声明块命中多个选择器时只使用其中优先级最高的一个。
            var seen = new IdentityHashMap<Map<String, String>, Rule>();
            var selected = new ArrayList<Rule>();
            for (int i = last; i >= 0; i = row.previousSetBit(i - 1)) {
                Rule rule = order.get(i);
                var key = rule.declarations().isEmpty() ? rule.important() : rule.declarations();
                Rule prior = seen.put(key, rule);
                if (prior == null || prior.declarations() != rule.declarations() || prior.important() != rule.important()) {
                    selected.add(rule);
                }
            }
            return List.copyOf(selected.reversed());
        }

        @Override public Rule get(int index) { return source.get(index); }
        @Override public int size() { return source.size(); }
    }

    static List<Rule> matching(SvgNode node, SvgNode instanceRoot, List<Rule> rules) {
        if (rules == null || rules.isEmpty()) return List.of();
        var sheet = rules instanceof Sheet bound ? bound : new Sheet(root(node), rules);
        var matches = sheet.scopes.get(instanceRoot);
        if (matches == null) matches = sheet.scopes.get(null);
        return matches.getOrDefault(node, List.of());
    }

    static boolean matches(SvgNode node, String selector) {
        if (node == null) return false;
        var tree = elements(root(node));
        for (int i = 0; i < tree.size(); i++) {
            if (tree.get(i).node != node) continue;
            for (var entry : parse(selector)) if (entry.select(tree).get(i)) return true;
            break;
        }
        return false;
    }

    private static SvgNode root(SvgNode node) {
        while (node.parent() != null) node = node.parent();
        return node;
    }

    private record Element(SvgNode node, int parent, int previous, int position, int count,
                           int typeIndex, int typeCount, Set<String> classes, String language) {}

    private static List<Element> elements(SvgNode root) {
        var tree = new ArrayList<Element>();
        append(tree, root, -1, -1, 1, 1, 1, 1);
        return tree;
    }

    private static int append(List<Element> tree, SvgNode node, int parent, int previous,
                              int position, int count, int typeIndex, int typeCount) {
        int index = tree.size();
        var attributes = node.cssAttributes();
        String raw = attributes.get("class");
        Set<String> classes = raw == null || raw.isBlank() ? Set.of() : Set.copyOf(List.of(raw.trim().split("\\s+")));
        String language = attributes.getOrDefault("xml:lang", attributes.get("lang"));
        if (language == null) language = parent < 0 ? "" : tree.get(parent).language;
        tree.add(new Element(node, parent, previous, position, count, typeIndex, typeCount, classes, asciiLower(language)));
        var children = node.elements();
        if (!children.isEmpty()) {
            Map<String, int[]> types = new HashMap<>();
            for (var child : children) types.computeIfAbsent(child.localName(), key -> new int[2])[1]++;
            int last = -1, pos = 0;
            for (var child : children) {
                int[] type = types.get(child.localName());
                last = append(tree, child, index, last, ++pos, children.size(), ++type[0], type[1]);
            }
        }
        return index;
    }

    private interface Test {
        void apply(List<Element> tree, BitSet mask);
    }

    private record Step(char combinator, List<Test> tests) {}

    private static Test filter(Predicate<Element> predicate) {
        return (tree, mask) -> {
            for (int i = mask.nextSetBit(0); i >= 0; i = mask.nextSetBit(i + 1)) {
                if (!predicate.test(tree.get(i))) mask.clear(i);
            }
        };
    }

    private BitSet select(List<Element> tree) {
        boolean relative = steps.getFirst().combinator != 0;
        BitSet mask = new BitSet(tree.size());
        mask.set(0, tree.size());
        for (var step : relative ? steps.reversed() : steps) {
            if (!relative && step.combinator != 0) mask = related(tree, mask, step.combinator, false);
            for (Test test : step.tests) {
                if (mask.isEmpty()) return mask;
                test.apply(tree, mask);
            }
            if (relative) mask = related(tree, mask, step.combinator, true);
        }
        return mask;
    }

    // 普通选择器沿前序传播，:has() 从符合条件的元素逆序推导锚点。两者都只扫描一次节点表。
    private static BitSet related(List<Element> tree, BitSet mask, char op, boolean reverse) {
        boolean ancestor = op == ' ' || op == '>';
        boolean repeat = op == ' ' || op == '~';
        BitSet next = new BitSet(tree.size());
        for (int i = reverse ? tree.size() - 1 : 0; i >= 0 && i < tree.size(); i += reverse ? -1 : 1) {
            Element e = tree.get(i);
            int link = ancestor ? e.parent : e.previous;
            if (link < 0) continue;
            int from = reverse ? i : link;
            if (mask.get(from) || repeat && next.get(from)) next.set(reverse ? link : i);
        }
        return next;
    }

    private static BitSet union(List<SvgSelector> selectors, List<Element> tree) {
        BitSet selected = new BitSet(tree.size());
        for (var choice : selectors) selected.or(choice.select(tree));
        return selected;
    }

    private static Test filteredPosition(List<SvgSelector> selectors, IntPredicate nth, boolean reverse) {
        return (tree, mask) -> {
            BitSet siblings = union(selectors, tree);
            int[] counters = new int[tree.size() + 1];
            for (int i = reverse ? tree.size() - 1 : 0; i >= 0 && i < tree.size(); i += reverse ? -1 : 1) {
                if (!siblings.get(i) || !nth.test(++counters[tree.get(i).parent + 1])) mask.clear(i);
            }
        };
    }

    static List<SvgSelector> parse(String text) {
        return text == null || text.isBlank() ? List.of() : group(text, 0, false, "");
    }

    private static List<SvgSelector> group(String text, int depth, boolean inHas, String kind) {
        boolean forgiving = kind.equals("is") || kind.equals("where");
        boolean relative = kind.equals("has");
        var result = new ArrayList<SvgSelector>();
        int start = 0;
        while (start <= text.length()) {
            int end = SvgStyle.delimiter(text, start, ',', ',');
            String item = text.substring(start, end).trim();
            var selector = new Parser(item, depth, inHas || relative).parse(relative);
            if (selector != null) result.add(selector);
            else if (!forgiving) return List.of();
            start = end + 1;
        }
        return result;
    }

    private static final class Parser {
        private final String text;
        private final int depth;
        private final boolean inHas;
        private int pos, weight, parts;

        Parser(String text, int depth, boolean inHas) {
            this.text = text;
            this.depth = depth;
            this.inHas = inHas;
        }

        SvgSelector parse(boolean relative) {
            var tokens = new ArrayList<String>();
            var steps = new ArrayList<Step>();
            char op = 0;
            if (relative) {
                op = "+~>".indexOf(peek()) >= 0 ? text.charAt(pos++) : ' ';
                whitespace();
            }
            while (true) {
                int start = pos;
                var tests = new ArrayList<Test>();
                boolean any = text.startsWith("*|", pos);
                if (any) pos += 2;
                boolean noNamespace = !any && take('|');
                if (noNamespace) tests.add((tree, mask) -> mask.clear());
                if (!take('*') && (isNameStart(peek()) || any || noNamespace)) {
                    String tag = name();
                    if (tag.isEmpty()) return null;
                    tests.add(filter(e -> tag.equals(e.node.localName())));
                    weight++;
                }
                while ("#.[:".indexOf(peek()) >= 0) {
                    if (++parts > MAX_PARTS) return null;
                    char c = text.charAt(pos++);
                    Test test;
                    if (c == '#') {
                        String id = name();
                        if (id.isEmpty()) return null;
                        weight += ID;
                        test = filter(e -> id.equals(e.node.cssAttributes().get("id")));
                    } else if (c == '.') {
                        String cls = name();
                        if (cls.isEmpty()) return null;
                        weight += CLASS;
                        test = filter(e -> e.classes.contains(cls));
                    } else if (c == '[') {
                        weight += CLASS;
                        test = attribute();
                    } else test = pseudo();
                    if (test == null) return null;
                    tests.add(test);
                }
                if (pos == start || ++parts > MAX_PARTS) return null;
                steps.add(new Step(op, tests));
                tokens.add(text.substring(start, pos));
                boolean space = whitespace();
                if (pos == text.length()) break;
                if ("+~>".indexOf(peek()) >= 0) {
                    op = text.charAt(pos++);
                    tokens.add(String.valueOf(op));
                    whitespace();
                } else if (space) op = ' ';
                else return null;
            }
            return new SvgSelector(text, tokens, weight, parts, steps);
        }

        private Test attribute() {
            whitespace();
            boolean any = text.startsWith("*|", pos);
            if (any) pos += 2;
            else take('|');
            String key = name();
            if (key.isEmpty() || key.indexOf(':') >= 0) return null;
            whitespace();
            if (take(']')) return attribute(key, any, value -> true);
            char operator = peek();
            if ("~|^$*".indexOf(operator) >= 0) pos++;
            if (!take('=')) return null;
            whitespace();
            String value;
            if (peek() == '\'' || peek() == '"') {
                char quote = text.charAt(pos++);
                value = read(quote);
                if (!take(quote)) return null;
            } else {
                value = name();
                if (value.isEmpty()) return null;
            }
            whitespace();
            boolean ignoreCase = take('i') || take('I');
            whitespace();
            if (!take(']')) return null;
            String needle = ignoreCase ? asciiLower(value) : value;
            return attribute(key, any, raw -> {
                String actual = ignoreCase ? asciiLower(raw) : raw;
                return switch (operator) {
                    case '=' -> actual.equals(needle);
                    case '|' -> dashMatch(actual, needle);
                    case '^' -> !needle.isEmpty() && actual.startsWith(needle);
                    case '$' -> !needle.isEmpty() && actual.endsWith(needle);
                    case '*' -> !needle.isEmpty() && actual.contains(needle);
                    case '~' -> wordMatch(actual, needle);
                    default -> false;
                };
            });
        }

        private static Test attribute(String key, boolean any, Predicate<String> match) {
            String suffix = ":" + key;
            return filter(e -> {
                var attributes = e.node.cssAttributes();
                String actual = attributes.get(key);
                if (actual != null && match.test(actual)) return true;
                if (any) {
                    for (var attr : attributes.entrySet()) {
                        if (attr.getKey().endsWith(suffix) && match.test(attr.getValue())) return true;
                    }
                }
                return false;
            });
        }

        private Test pseudo() {
            String key = asciiLower(name());
            if (take('(')) {
                int end = SvgStyle.delimiter(text, pos, ')', ')');
                if (end == text.length()) return null;
                String args = text.substring(pos, end).trim();
                pos = end + 1;
                if (depth >= MAX_NESTING || inHas && key.equals("has")) return null;
                return function(key, args);
            }
            weight += CLASS;
            return switch (key) {
                case "root", "scope" -> filter(e -> e.node.parent() == null);
                case "empty" -> filter(e -> e.node.emptyElement());
                case "first-child" -> filter(e -> e.position == 1);
                case "last-child" -> filter(e -> e.position == e.count);
                case "only-child" -> filter(e -> e.count == 1);
                case "first-of-type" -> filter(e -> e.typeIndex == 1);
                case "last-of-type" -> filter(e -> e.typeIndex == e.typeCount);
                case "only-of-type" -> filter(e -> e.typeCount == 1);
                // 独立图片没有交互状态，合法的状态选择器仍可用于取反或并列。
                case "any-link", "link", "hover", "active", "focus", "focus-visible", "focus-within",
                     "visited", "target" -> (tree, mask) -> mask.clear();
                default -> null;
            };
        }

        private Test function(String key, String args) {
            if (key.equals("is") || key.equals("where") || key.equals("not") || key.equals("has")) {
                var choices = choices(args, key);
                boolean negate = key.equals("not");
                if ((negate || key.equals("has")) && choices.isEmpty()) return null;
                return (tree, mask) -> {
                    BitSet selected = union(choices, tree);
                    if (negate) mask.andNot(selected);
                    else mask.and(selected);
                };
            }
            weight += CLASS;
            if (key.equals("lang")) {
                String language = asciiLower(args);
                if (language.isEmpty() || !language.chars().allMatch(c -> c == '-' || c >= 'a' && c <= 'z'
                        || c >= '0' && c <= '9')) return null;
                return filter(e -> dashMatch(e.language, language));
            }
            if (key.equals("dir")) {
                return switch (asciiLower(args)) {
                    case "ltr" -> (tree, mask) -> {};
                    case "rtl" -> (tree, mask) -> mask.clear();
                    default -> null;
                };
            }
            if (key.equals("nth-child") || key.equals("nth-last-child")) {
                var of = OF.matcher(args);
                if (of.find()) {
                    IntPredicate nth = nth(asciiLower(args.substring(0, of.start()).trim()));
                    var subset = choices(args.substring(of.end()), key);
                    if (nth == null || subset.isEmpty()) return null;
                    return filteredPosition(subset, nth, key.equals("nth-last-child"));
                }
            }
            IntPredicate nth = nth(asciiLower(args));
            if (nth == null) return null;
            return switch (key) {
                case "nth-child" -> filter(e -> nth.test(e.position));
                case "nth-last-child" -> filter(e -> nth.test(e.count - e.position + 1));
                case "nth-of-type" -> filter(e -> nth.test(e.typeIndex));
                case "nth-last-of-type" -> filter(e -> nth.test(e.typeCount - e.typeIndex + 1));
                default -> null;
            };
        }

        private List<SvgSelector> choices(String args, String key) {
            var result = group(args, depth + 1, inHas, key);
            int max = 0;
            for (var selector : result) {
                parts += selector.parts;
                max = Math.max(max, selector.specificity);
            }
            if (!key.equals("where")) weight += max;
            return result;
        }

        private String name() {
            if (!isNameStart(peek()) || peek() == '-' && (pos + 1 == text.length() || !isNameStart(text.charAt(pos + 1)))) return "";
            return read((char) 0);
        }

        private static boolean isNameStart(char c) {
            return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= 128 || c == '_' || c == '-' || c == '\\';
        }

        private String read(char quote) {
            var out = new StringBuilder();
            while (pos < text.length()) {
                char c = peek();
                if (quote == 0 ? !isNameStart(c) && (c < '0' || c > '9') : c == quote) break;
                pos++;
                if (c != '\\') out.append(c);
                else {
                    if (pos == text.length()) return "";
                    int start = pos, value = 0;
                    while (pos - start < 6 && Character.digit(peek(), 16) >= 0) {
                        value = 16 * value + Character.digit(peek(), 16);
                        pos++;
                    }
                    if (pos == start) out.append(text.charAt(pos++));
                    else {
                        if (isSpace(peek())) pos++;
                        out.appendCodePoint(value > 0 && value <= 0x10ffff && (value < 0xd800 || value > 0xdfff) ? value : 0xfffd);
                    }
                }
            }
            return out.toString();
        }

        private char peek() { return pos < text.length() ? text.charAt(pos) : 0; }

        private boolean take(char c) {
            if (peek() != c) return false;
            pos++;
            return true;
        }

        private boolean whitespace() {
            int start = pos;
            while (isSpace(peek())) pos++;
            return pos != start;
        }
    }

    private static boolean dashMatch(String value, String prefix) {
        return value.startsWith(prefix) && (value.length() == prefix.length() || value.charAt(prefix.length()) == '-');
    }

    private static boolean wordMatch(String value, String word) {
        if (word.isEmpty()) return false;
        int i = 0;
        while (i < value.length()) {
            int start = i;
            while (i < value.length() && !isSpace(value.charAt(i))) i++;
            if (i - start == word.length() && value.startsWith(word, start)) return true;
            i++;
        }
        return false;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private static String asciiLower(String value) {
        StringBuilder out = null;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                if (out == null) out = new StringBuilder(value);
                out.setCharAt(i, (char) (c + 'a' - 'A'));
            }
        }
        return out == null ? value : out.toString();
    }

    private static IntPredicate nth(String input) {
        if ("even".equals(input)) return n -> n % 2 == 0;
        if ("odd".equals(input)) return n -> n % 2 == 1;
        try {
            var matcher = NTH.matcher(input);
            if (!matcher.matches()) {
                int number = Integer.parseInt(input);
                return n -> n == number;
            }
            int a = switch (matcher.group(1)) {
                case "", "+" -> 1;
                case "-" -> -1;
                default -> Integer.parseInt(matcher.group(1));
            };
            int b = matcher.group(2) == null ? 0 : Integer.parseInt(matcher.group(2) + matcher.group(3));
            return n -> {
                long delta = (long) n - b;
                return a == 0 ? delta == 0 : delta % a == 0 && delta / a >= 0;
            };
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
