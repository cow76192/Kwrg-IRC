package me.cookie.kwrg.ratprotect;

import me.cookie.kwrg.ratprotect.ModSources.Identity;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.io.IOException;
import java.lang.StackWalker.StackFrame;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static me.cookie.kwrg.ratprotect.AccessAudit.Method;

/** Inspect actual frames. A package prefix, mod name or reference to Unsafe is not an access event. */
final class CallEvidence {
    private CallEvidence() {}

    record ExternalOrigin(Method method, String caller, String location) {}

    private static final Pattern MIXIN_MERGED_NAME = Pattern.compile(
            "^(?:handler|redirect|wrapOperation|wrapMethod|wrapWithCondition|modify(?:Arg|Args|Variable|Constant|ReturnValue|ExpressionValue)|localvar)\\$[a-zA-Z0-9]{6}\\$(.+)$");

    private static final ClassValue<Map<String, String>> MERGED = new ClassValue<>() {
        @Override protected Map<String, String> computeValue(Class<?> type) {
            Map<String, String> result = new HashMap<>();
            for (var method : type.getDeclaredMethods()) {
                var annotation = method.getDeclaredAnnotation(MixinMerged.class);
                if (annotation == null) continue;
                var signature = MethodType.methodType(method.getReturnType(), method.getParameterTypes());
                result.put(method.getName() + signature.descriptorString(), annotation.mixin());
            }
            return Map.copyOf(result);
        }
    };

    static String mixin(StackFrame frame) {
        return MERGED.get(frame.getDeclaringClass()).get(frame.getMethodName() + frame.getDescriptor());
    }

    static boolean isJdkFrame(Class<?> type) {
        ClassLoader cl = type.getClassLoader();
        return cl == null || cl == ClassLoader.getPlatformClassLoader();
    }

    static Method jdkFrame(StackFrame frame, Method previous) {
        Class<?> type = frame.getDeclaringClass();
        if (!isJdkFrame(type)) return previous;
        String name = type.getName();
        String method = frame.getMethodName();
        if ((name.equals("sun.misc.Unsafe") || name.equals("jdk.internal.misc.Unsafe"))
                && (method.startsWith("get") || method.contains("FieldOffset") || method.equals("allocateInstance"))) {
            return Method.UNSAFE;
        }
        if (previous == Method.UNSAFE) return previous;
        if (type == java.lang.reflect.Method.class && method.equals("invoke")
                || type == java.lang.reflect.Field.class && method.startsWith("get")
                || type == java.lang.reflect.Constructor.class && method.equals("newInstance")
                || name.startsWith("jdk.internal.reflect.")) {
            return Method.REFLECTION;
        }
        // Method.invoke itself uses method handles in recent JDKs. Prefer its explicit evidence.
        if (previous == Method.REFLECTION) return previous;
        if (name.equals("java.lang.invoke.VarHandle") || name.equals("java.lang.invoke.VarHandleGuards")) {
            return Method.VAR_HANDLE;
        }
        if (previous == Method.VAR_HANDLE) return previous;
        if (type.getPackageName().equals("java.lang.invoke")) return Method.METHOD_HANDLE;
        if (previous == Method.METHOD_HANDLE) return previous;
        if (type == java.lang.reflect.Proxy.class) return Method.DYNAMIC_PROXY;
        if (name.startsWith("sun.instrument.") || name.startsWith("java.lang.instrument.")) return Method.AGENT;
        return previous;
    }

    static String describeFrame(StackFrame frame) {
        if (frame == null) return null;
        Class<?> type = frame.getDeclaringClass();
        String className = type.isHidden() ? type.getNestHost().getName() : type.getName();
        String suffix = type.isHidden() ? " (lambda)" : "";
        int line = frame.getLineNumber();
        return className + "#" + frame.getMethodName() + (line > 0 ? ":" + line : "") + suffix;
    }

    static String describeMixin(StackFrame frame, String mixinClass, Identity owner) {
        String raw = frame.getMethodName();
        String clean = raw;
        Matcher matcher = MIXIN_MERGED_NAME.matcher(raw);
        if (matcher.matches()) {
            clean = matcher.group(1);
            if (owner != null && clean.startsWith(owner.id() + "$")) {
                clean = clean.substring(owner.id().length() + 1);
            }
        }
        return mixinClass + "#" + clean + " [-> " + frame.getDeclaringClass().getName() + "]";
    }

    static String codeSourceLocation(Class<?> type) {
        if (type == null) return null;
        try {
            var pd = type.getProtectionDomain();
            if (pd == null) return null;
            var cs = pd.getCodeSource();
            if (cs == null || cs.getLocation() == null) return null;
            return formatUrl(cs.getLocation());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String classLoaderLocation(ClassLoader cl) {
        if (cl == null || cl == ClassLoader.getPlatformClassLoader()) return null;
        if (cl instanceof URLClassLoader ucl) {
            try {
                URL[] urls = ucl.getURLs();
                if (urls != null && urls.length > 0) {
                    List<String> paths = new ArrayList<>();
                    for (int i = 0; i < Math.min(urls.length, 3); i++) {
                        String formatted = formatUrl(urls[i]);
                        if (formatted != null) paths.add(formatted);
                    }
                    if (!paths.isEmpty()) return String.join("; ", paths);
                }
            } catch (RuntimeException ignored) {}
        }
        return codeSourceLocation(cl.getClass());
    }

    private static String formatUrl(URL url) {
        if (url == null) return null;
        try {
            URI uri = url.toURI();
            if ("jar".equals(uri.getScheme())) {
                String inner = uri.getRawSchemeSpecificPart();
                int sep = inner.indexOf("!/");
                if (sep > 0) uri = URI.create(inner.substring(0, sep));
            }
            if ("file".equals(uri.getScheme())) {
                Path path = Path.of(uri);
                try {
                    return path.toRealPath().toString();
                } catch (IOException ignored) {
                    return path.toAbsolutePath().normalize().toString();
                }
            }
            return url.toString();
        } catch (URISyntaxException | RuntimeException ignored) {
            return url.toString();
        }
    }

    static ExternalOrigin inspectExternal(StackFrame primaryFrame, Iterator<StackFrame> remainingFrames, Method currentMethod) {
        Class<?> primaryType = primaryFrame.getDeclaringClass();
        String caller = describeFrame(primaryFrame);
        String location = codeSourceLocation(primaryType);
        if (location == null) {
            location = classLoaderLocation(primaryType.getClassLoader());
        }

        boolean viaAgent = false;
        boolean primaryHidden = primaryType.isHidden();
        int scanned = 0;
        while (remainingFrames != null && remainingFrames.hasNext() && scanned++ < 64) {
            StackFrame frame = remainingFrames.next();
            Class<?> type = frame.getDeclaringClass();
            String typeName = type.getName();
            if (typeName.startsWith("sun.instrument.") || typeName.startsWith("java.lang.instrument.")) {
                viaAgent = true;
                continue;
            }
            if (isJdkFrame(type)) continue;
            if (primaryHidden && !type.isHidden() && type.getClassLoader() == primaryType.getClassLoader()) {
                caller = describeFrame(frame) + " -> " + caller;
                primaryHidden = false;
            }
            if (location == null) {
                location = codeSourceLocation(type);
                if (location == null) {
                    location = classLoaderLocation(type.getClassLoader());
                }
            }
        }

        String threadName = Thread.currentThread().getName();
        boolean viaAttach = "Attach Listener".equals(threadName) || viaAgent;
        boolean viaJdwp = threadName.startsWith("JDWP");

        Method resolvedMethod = currentMethod;
        if (resolvedMethod == Method.UNKNOWN) {
            resolvedMethod = viaAttach ? Method.AGENT : Method.DIRECT;
        }

        String resolvedLocation = resolveExternalLocationText(location, viaAttach, viaJdwp, threadName);
        return new ExternalOrigin(resolvedMethod, caller, resolvedLocation);
    }

    static ExternalOrigin inspectNoJavaCaller(Method currentMethod) {
        String threadName = Thread.currentThread().getName();
        boolean viaAttach = "Attach Listener".equals(threadName);
        boolean viaJdwp = threadName.startsWith("JDWP") || hasJvmArgPrefix("-agentlib:jdwp") || hasJvmArgPrefix("-Xrunjdwp");
        Method resolvedMethod = currentMethod;
        if (resolvedMethod == Method.UNKNOWN && viaAttach) resolvedMethod = Method.AGENT;
        String caller = (viaJdwp ? "JDWP/调试器外部调用" : viaAttach ? "Attach/Native外部调用" : "Native/未知调用栈")
                + " [thread=" + threadName + "]";
        String location = resolveExternalLocationText(null, viaAttach, viaJdwp, threadName);
        return new ExternalOrigin(resolvedMethod, caller, location);
    }

    private static String resolveExternalLocationText(String codeLocation, boolean viaAttach, boolean viaJdwp, String threadName) {
        if (codeLocation != null) {
            if (viaAttach) return "[Java Agent/Attach] " + codeLocation;
            if (viaJdwp) return "[JDWP] " + codeLocation;
            return codeLocation;
        }
        String agentArg = findJavaAgentPath();
        if (viaAttach && agentArg != null) {
            return "[Java Agent] " + agentArg;
        }
        String processes = discoverExternalJavaProcesses();
        if (processes != null) {
            String prefix = viaAttach ? "[Attach/外部Java进程] " : viaJdwp ? "[JDWP/外部Java进程] " : "[内存加载/外部Java进程] ";
            return prefix + processes;
        }
        if (agentArg != null) return "[Java Agent] " + agentArg;
        return "[内存加载/无本地JAR] thread=" + threadName;
    }

    private static boolean hasJvmArgPrefix(String prefix) {
        try {
            for (String arg : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
                if (arg.startsWith(prefix)) return true;
            }
        } catch (RuntimeException ignored) {}
        return false;
    }

    private static String findJavaAgentPath() {
        try {
            List<String> agents = new ArrayList<>();
            for (String arg : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
                if (!arg.startsWith("-javaagent:")) continue;
                String spec = arg.substring("-javaagent:".length());
                int eq = spec.indexOf('=');
                String jar = eq >= 0 ? spec.substring(0, eq) : spec;
                if (!jar.isBlank()) agents.add(jar);
                if (agents.size() >= 2) break;
            }
            return agents.isEmpty() ? null : String.join("; ", agents);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * Best-effort discovery of other running Java processes' JAR/main targets when an external
     * caller has no local CodeSource (e.g. dynamic Attach / in-memory bytecode / JDWP).
     * Never copies raw CLI flags or tokens.
     */
    private static String discoverExternalJavaProcesses() {
        try {
            long selfPid = ProcessHandle.current().pid();
            LinkedHashSet<String> candidates = new LinkedHashSet<>();
            ProcessHandle.allProcesses().forEach(proc -> {
                if (candidates.size() >= 3 || proc.pid() == selfPid) return;
                ProcessHandle.Info info = proc.info();
                Optional<String> cmdOpt = info.command();
                if (cmdOpt.isEmpty()) return;
                String exe = Path.of(cmdOpt.get()).getFileName().toString().toLowerCase(Locale.ROOT);
                if (!exe.equals("java") && !exe.equals("javaw") && !exe.equals("java.exe") && !exe.equals("javaw.exe")) {
                    return;
                }
                String target = extractSafeJavaTarget(info);
                if (target != null) {
                    candidates.add("PID=" + proc.pid() + " " + target);
                }
            });
            return candidates.isEmpty() ? null : String.join(" | ", candidates);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String extractSafeJavaTarget(ProcessHandle.Info info) {
        String[] args = info.arguments().orElse(null);
        int start = 0;
        if (args == null) {
            String line = info.commandLine().orElse(null);
            if (line == null || line.contains("--accessToken")) return null;
            args = splitCommandLine(line);
            start = 1;
        }
        for (int i = start; i < args.length; i++) {
            String arg = args[i];
            if ("--accessToken".equals(arg) || arg.startsWith("--accessToken=")) return null;
        }
        for (int i = start; i < args.length; i++) {
            String arg = args[i];
            if ("-jar".equals(arg) && i + 1 < args.length) {
                return args[i + 1];
            }
            if (arg.startsWith("-javaagent:")) {
                String spec = arg.substring("-javaagent:".length());
                int eq = spec.indexOf('=');
                return eq >= 0 ? spec.substring(0, eq) : spec;
            }
        }
        // Fallback: find main class (first non-option token after skipping option values)
        for (int i = start; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals("-cp") || arg.equals("-classpath") || arg.equals("--class-path")
                    || arg.equals("-p") || arg.equals("--module-path") || arg.equals("-m") || arg.equals("--module")) {
                i++;
                continue;
            }
            if (arg.startsWith("-")) continue;
            return arg;
        }
        return null;
    }

    private static String[] splitCommandLine(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (Character.isWhitespace(c) && !inQuotes) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) tokens.add(current.toString());
        return tokens.toArray(String[]::new);
    }
}
