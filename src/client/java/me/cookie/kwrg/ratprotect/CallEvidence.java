package me.cookie.kwrg.ratprotect;

import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.lang.StackWalker.StackFrame;
import java.lang.invoke.MethodType;
import java.util.HashMap;
import java.util.Map;

import static me.cookie.kwrg.ratprotect.AccessAudit.Method;

/** Inspect actual frames. A package prefix, mod name or reference to Unsafe is not an access event. */
final class CallEvidence {
    private CallEvidence() {}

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

    static Method jdkFrame(StackFrame frame, Method previous) {
        Class<?> type = frame.getDeclaringClass();
        if (type.getClassLoader() != null) return previous;
        String name = type.getName();
        if ((name.equals("sun.misc.Unsafe") || name.equals("jdk.internal.misc.Unsafe"))
                && frame.getMethodName().startsWith("get")) return Method.UNSAFE;
        if (previous == Method.UNSAFE) return previous;
        if (type == java.lang.reflect.Method.class && frame.getMethodName().equals("invoke")) return Method.REFLECTION;
        // Method.invoke itself uses method handles in recent JDKs. Prefer its explicit evidence.
        if (previous != Method.REFLECTION && type.getPackageName().equals("java.lang.invoke")) return Method.METHOD_HANDLE;
        return previous;
    }
}
