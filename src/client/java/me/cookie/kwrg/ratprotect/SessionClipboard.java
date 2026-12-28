package me.cookie.kwrg.ratprotect;

import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Client thread only. Do not keep the copied text or use the game's persistent scratch buffer. */
final class SessionClipboard {
    private static final long LIFETIME = TimeUnit.SECONDS.toNanos(30);
    private static byte[] fingerprint;
    private static long copiedAt;

    private SessionClipboard() {}

    static boolean write(byte[] value) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || value.length == 0 || (value.length == 1 && value[0] == '0')) return false;
        for (byte b : value) if (b == 0) return false;
        ByteBuffer buffer = ByteBuffer.allocateDirect(value.length + 1);
        try {
            byte[] expected = digest(value);
            buffer.put(value).put((byte) 0).flip();
            GLFW.glfwSetClipboardString(client.getWindow().handle(), buffer);
            fingerprint = expected;
            copiedAt = System.nanoTime();
            return true;
        } catch (RuntimeException | NoSuchAlgorithmException ignored) {
            return false;
        } finally {
            buffer.clear();
            while (buffer.hasRemaining()) buffer.put((byte) 0);
        }
    }

    static void expire(Minecraft client, boolean stopping) {
        if (fingerprint == null || !client.isSameThread()) return;
        if (!stopping && System.nanoTime() - copiedAt < LIFETIME) return;
        byte[] expected = fingerprint;
        fingerprint = null;
        byte[] current = null;
        try {
            current = client.keyboardHandler.getClipboard().getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(expected, digest(current))) {
                // KeyboardHandler.setClipboard ignores empty strings in 26.2.
                GLFW.glfwSetClipboardString(client.getWindow().handle(), "");
            }
        } catch (RuntimeException | NoSuchAlgorithmException ignored) {
            // Clipboard access is best effort and must never enter chat or logs.
        } finally {
            if (current != null) Arrays.fill(current, (byte) 0);
            Arrays.fill(expected, (byte) 0);
        }
    }

    private static byte[] digest(byte[] value) throws NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(value);
    }
}
