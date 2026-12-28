package me.cookie.kwrg.vault;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.lang.StackWalker.StackFrame;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;
import static java.lang.StackWalker.Option.SHOW_HIDDEN_FRAMES;

/** One key per holder. No global registry, key export or plaintext cache. */
public final class SealedValue {
    private static final StackWalker WALKER = StackWalker.getInstance(Set.of(RETAIN_CLASS_REFERENCE, SHOW_HIDDEN_FRAMES));
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CIPHER = "AES/GCM/NoPadding";

    private SealedValue() {}

    public static Function<Object, Object> seal(Class<?> gate, Object owner, String value,
            Predicate<Iterator<StackFrame>> policy, Runnable denied, Predicate<byte[]> clipboard) throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES", "SunJCE");
        generator.init(256, RANDOM);
        SecretKey key = generator.generateKey();
        Cipher cipher = Cipher.getInstance(CIPHER, "SunJCE");
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        try {
            return new Handle(gate, owner, policy, denied, clipboard, key, nonce, cipher.doFinal(bytes));
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    // Keep record accessors private to the non-open module. OpenJDK 25 also declines to
    // expose record field offsets via sun.misc.Unsafe. Neither property isolates native code.
    private record Handle(Class<?> gate, Object owner, Predicate<Iterator<StackFrame>> policy, Runnable denied,
                          Predicate<byte[]> clipboard, SecretKey key, byte[] iv, byte[] ciphertext)
            implements Function<Object, Object>, Predicate<Object> {
        @Override public boolean equals(Object other) { return this == other; }
        @Override public int hashCode() { return System.identityHashCode(this); }

        @Override
        public String toString() {
            return "[sealed]";
        }

        // Match Function.apply exactly to avoid a synthetic bridge in the caller check.
        @Override
        public Object apply(Object candidate) {
            if (candidate != owner || !WALKER.walk(frames -> {
                var stack = frames.skip(1).iterator();
                return stack.hasNext() && stack.next().getDeclaringClass() == gate && policy.test(stack);
            })) {
                denied.run();
                return "";
            }
            return open(false);
        }

        // The only export sink is bound at construction. No caller-supplied consumer,
        // public plaintext getter, extra token String, or credential-bearing return value.
        @Override
        public boolean test(Object candidate) {
            if (candidate != owner || clipboard == null || WALKER.getCallerClass() != gate) return false;
            return Boolean.TRUE.equals(open(true));
        }

        private Object open(boolean copy) {
            try {
                Cipher cipher = Cipher.getInstance(CIPHER, "SunJCE");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
                byte[] bytes = cipher.doFinal(ciphertext);
                try {
                    if (copy) return clipboard.test(bytes);
                    return new String(bytes, StandardCharsets.UTF_8);
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            } catch (GeneralSecurityException e) {
                if (copy) return false;
                denied.run();
                return "";
            }
        }
    }
}
