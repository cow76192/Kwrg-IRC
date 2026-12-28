package probe;

import java.lang.reflect.InvocationTargetException;

/**
 * An empty test record exercises the JDK offset restriction. No memory access, account object
 * or credential field is involved. The production module does not depend on Unsafe.
 */
final class RecordCheck {
    private record Canary(int marker) {}

    static void run() throws ReflectiveOperationException {
        Class<?> type = Class.forName("sun.misc.Unsafe");
        var instance = type.getDeclaredField("theUnsafe");
        if (!instance.trySetAccessible()) {
            System.out.println("Unsafe canary blocked by JVM access controls");
            return;
        }
        try {
            type.getMethod("objectFieldOffset", java.lang.reflect.Field.class)
                    .invoke(instance.get(null), Canary.class.getDeclaredField("marker"));
            throw new AssertionError("JVM lacks the expected record offset restriction");
        } catch (InvocationTargetException error) {
            if (!(error.getCause() instanceof UnsupportedOperationException)) throw error;
            System.out.println("Unsafe record offset canary blocked");
        }
    }
}
