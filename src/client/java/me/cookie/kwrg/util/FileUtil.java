package me.cookie.kwrg.util;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 通用本地文件读取、路径列表解析、拖放过滤与系统剪贴板文件读取工具。
 * 路径安全性校验复用 {@link SafePaths}；Windows 剪贴板读取延迟加载 JNA，保持无 JNA 测试环境可用。
 */
public final class FileUtil {
    private static final int MAX_PATH_LIST_CHARS = 4096;
    private static final int MAX_SINGLE_PATH_CHARS = 4096;

    private FileUtil() {
    }

    /** 忽略大小写校验文件名后缀（支持传入 "svg" 或 ".svg"），同时拒绝无主干名的纯后缀文件。 */
    public static boolean hasExtension(Path path, String extension) {
        if (path == null) return false;
        Path fileName = path.getFileName();
        return fileName != null && hasExtension(fileName.toString(), extension);
    }

    private static boolean hasExtension(String name, String extension) {
        if (name == null || extension == null || extension.isBlank()) return false;
        String suffix = extension.startsWith(".") ? extension : "." + extension;
        return name.length() > suffix.length()
                && name.regionMatches(true, name.length() - suffix.length(), suffix, 0, suffix.length());
    }

    /** 校验路径是否为安全且真实存在的本地普通文件；extension 为 null 时不限扩展名。 */
    public static boolean isLocalRegularFile(Path path, String extension) {
        if (!SafePaths.isSafeLocalFilePath(path)) return false;
        if (extension != null && !hasExtension(path, extension)) return false;
        try {
            return Files.isRegularFile(path);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 从外部拖放或原始路径列表中筛出合法存在的本地普通文件，并限制扫描数量。 */
    public static List<Path> filterLocalFiles(List<Path> paths, String extension, int maxCount) {
        if (paths == null || paths.isEmpty() || maxCount <= 0) return List.of();
        List<Path> result = new ArrayList<>(Math.min(paths.size(), maxCount));
        for (Path path : paths) {
            if (isLocalRegularFile(path, extension)) {
                result.add(path);
                if (result.size() >= maxCount) break;
            }
        }
        return List.copyOf(result);
    }

    /** 仅按语法快速判断剪贴板文本是否像本地文件路径列表（不访问磁盘，可供按键连发拦截复用）。 */
    public static boolean looksLikeLocalFilePaths(String text, String extension, int maxEntries) {
        if (text == null || maxEntries <= 0) return false;
        String value = text.trim();
        if (value.isEmpty() || value.length() > MAX_PATH_LIST_CHARS) return false;
        int count = 0;
        int start = 0;
        int len = value.length();
        while (start <= len) {
            int end = value.indexOf('\n', start);
            if (end < 0) end = len;
            String line = value.substring(start, end).trim();
            if (!line.isEmpty()) {
                if (++count > maxEntries || !looksLikeSingleLocalPath(line, extension)) return false;
            }
            if (end == len) break;
            start = end + 1;
        }
        return count > 0;
    }

    /** 从文本（如资源管理器“复制文件地址”或本地 file:/// URI）解析存在的本地普通文件列表。 */
    public static List<Path> parseLocalFilePaths(String text, String extension, int maxEntries) {
        if (!looksLikeLocalFilePaths(text, extension, maxEntries)) return List.of();
        String value = text.trim();
        List<Path> paths = new ArrayList<>();
        int start = 0;
        int len = value.length();
        while (start <= len) {
            int end = value.indexOf('\n', start);
            if (end < 0) end = len;
            String line = value.substring(start, end).trim();
            if (!line.isEmpty()) {
                Path resolved = parseSingleLocalPath(line);
                if (!isLocalRegularFile(resolved, extension)) return List.of();
                paths.add(resolved);
            }
            if (end == len) break;
            start = end + 1;
        }
        return List.copyOf(paths);
    }

    /** 有界读取本地普通文件字节，超过上限、路径非法或读取异常均返回 null。 */
    public static byte[] readBytesBounded(Path path, int maxBytes) {
        if (maxBytes <= 0 || !SafePaths.isSafeLocalFilePath(path)) return null;
        try {
            if (!Files.isRegularFile(path)) return null;
            long size = Files.size(path);
            if (size <= 0L || size > maxBytes) return null;
            try (InputStream in = Files.newInputStream(path)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 16384));
                byte[] buffer = new byte[8192];
                int read;
                int total = 0;
                while ((read = in.read(buffer)) > 0) {
                    total += read;
                    if (total > maxBytes) return null;
                    out.write(buffer, 0, read);
                }
                return out.toByteArray();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 有界读取本地 UTF-8 文本文件并剥离前导 BOM，失败或超限时返回 null。 */
    public static String readUtf8Bounded(Path path, int maxBytes) {
        byte[] bytes = readBytesBounded(path, maxBytes);
        if (bytes == null) return null;
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** 快速判断系统剪贴板当前是否包含文件列表（Windows 下无锁检查 CF_HDROP，不访问磁盘）。 */
    public static boolean hasClipboardFiles() {
        try {
            if (isWindowsOs()) {
                return WindowsClipboard.hasFiles();
            }
            if (!GraphicsEnvironment.isHeadless()) {
                return Toolkit.getDefaultToolkit().getSystemClipboard()
                        .isDataFlavorAvailable(DataFlavor.javaFileListFlavor);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 读取系统剪贴板中复制的本地普通文件列表；extension 为 null 时不限扩展名。 */
    public static List<Path> readClipboardFiles(String extension, int maxFiles) {
        if (maxFiles <= 0) return List.of();
        try {
            if (isWindowsOs()) {
                return WindowsClipboard.readFiles(extension, maxFiles);
            }
            if (!GraphicsEnvironment.isHeadless()) {
                return readAwtClipboardFiles(extension, maxFiles);
            }
        } catch (Throwable ignored) {
        }
        return List.of();
    }

    private static boolean isWindowsOs() {
        String os = System.getProperty("os.name", "");
        return os.regionMatches(true, 0, "Windows", 0, 7);
    }

    private static String stripQuotes(String raw) {
        String trimmed = raw.trim();
        if (trimmed.length() >= 2) {
            char first = trimmed.charAt(0);
            char last = trimmed.charAt(trimmed.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return trimmed.substring(1, trimmed.length() - 1).trim();
            }
        }
        return trimmed;
    }

    private static boolean looksLikeSingleLocalPath(String line, String extension) {
        String candidate = stripQuotes(line);
        if (candidate.isEmpty() || (extension != null && !hasExtension(candidate, extension))) {
            return false;
        }
        if (candidate.regionMatches(true, 0, "file://", 0, 7)) {
            // 仅允许本机 file:/// 或 file://localhost/，拒绝远程主机防止触发 SMB 外连。
            return candidate.regionMatches(true, 0, "file:///", 0, 8)
                    || candidate.regionMatches(true, 0, "file://localhost/", 0, 17);
        }
        if (SafePaths.isUncPath(candidate)) return false;
        if (candidate.length() >= 3 && Character.isLetter(candidate.charAt(0)) && candidate.charAt(1) == ':'
                && (candidate.charAt(2) == '\\' || candidate.charAt(2) == '/')) {
            return true;
        }
        return candidate.charAt(0) == '/';
    }

    private static Path parseSingleLocalPath(String line) {
        String candidate = stripQuotes(line);
        if (SafePaths.isUncPath(candidate)) return null;
        try {
            if (candidate.regionMatches(true, 0, "file://", 0, 7)) {
                URI uri = URI.create(candidate.replace(" ", "%20"));
                if (!"file".equalsIgnoreCase(uri.getScheme())) return null;
                String authority = uri.getRawAuthority();
                if (authority != null && !authority.isEmpty()) {
                    if (!"localhost".equalsIgnoreCase(authority)) return null;
                    String rawPath = uri.getRawPath();
                    if (rawPath == null || !rawPath.startsWith("/") || rawPath.startsWith("//")
                            || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                        return null;
                    }
                    // 将 file://localhost/... 规范化为空 authority 的本地 file:///...，避免 Path.of 抛出 authority 异常。
                    uri = URI.create("file://" + rawPath);
                }
                Path path = Path.of(uri);
                return SafePaths.isSafeLocalFilePath(path) ? path : null;
            }
            Path path = Path.of(candidate);
            return SafePaths.isSafeLocalFilePath(path) ? path : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<Path> readAwtClipboardFiles(String extension, int maxFiles) throws Exception {
        var clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        if (!clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) {
            return List.of();
        }
        Object data = clipboard.getData(DataFlavor.javaFileListFlavor);
        if (!(data instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        List<Path> result = new ArrayList<>(Math.min(list.size(), maxFiles));
        for (Object item : list) {
            if (item instanceof File file) {
                Path path = file.toPath();
                if (isLocalRegularFile(path, extension)) {
                    result.add(path);
                    if (result.size() >= maxFiles) break;
                }
            }
        }
        return List.copyOf(result);
    }

    /** 延迟加载 Win32 JNA 接口：在 Minecraft headless 环境下绕过 AWT 直接读取 CF_HDROP 文件列表。 */
    private static final class WindowsClipboard {
        private static final int CF_HDROP = 15;
        private static final int MAX_SCAN_FILES = 64;

        private interface User32 extends StdCallLibrary {
            User32 API = Native.load("user32", User32.class, W32APIOptions.DEFAULT_OPTIONS);

            boolean IsClipboardFormatAvailable(int format);

            boolean OpenClipboard(Pointer owner);

            Pointer GetClipboardData(int format);

            boolean CloseClipboard();
        }

        private interface Shell32 extends StdCallLibrary {
            Shell32 API = Native.load("shell32", Shell32.class, W32APIOptions.DEFAULT_OPTIONS);

            int DragQueryFileW(Pointer drop, int index, char[] buffer, int bufferChars);
        }

        static boolean hasFiles() {
            return Platform.isWindows() && User32.API.IsClipboardFormatAvailable(CF_HDROP);
        }

        static List<Path> readFiles(String extension, int maxFiles) {
            if (!Platform.isWindows() || !User32.API.IsClipboardFormatAvailable(CF_HDROP)) {
                return List.of();
            }
            if (!User32.API.OpenClipboard(null)) {
                return List.of();
            }
            try {
                Pointer drop = User32.API.GetClipboardData(CF_HDROP);
                if (drop == null) return List.of();
                int total = Shell32.API.DragQueryFileW(drop, 0xFFFFFFFF, null, 0);
                if (total <= 0) return List.of();
                int scanLimit = Math.min(total, Math.max(maxFiles, MAX_SCAN_FILES));
                List<Path> result = new ArrayList<>(Math.min(scanLimit, maxFiles));
                for (int i = 0; i < scanLimit; i++) {
                    int len = Shell32.API.DragQueryFileW(drop, i, null, 0);
                    if (len <= 0 || len > MAX_SINGLE_PATH_CHARS) continue;
                    char[] buf = new char[len + 1];
                    int written = Shell32.API.DragQueryFileW(drop, i, buf, buf.length);
                    if (written <= 0) continue;
                    String raw = new String(buf, 0, Math.min(written, len));
                    if (SafePaths.isUncPath(raw)) continue;
                    try {
                        Path path = Path.of(raw);
                        if (isLocalRegularFile(path, extension)) {
                            result.add(path);
                            if (result.size() >= maxFiles) break;
                        }
                    } catch (RuntimeException ignored) {
                    }
                }
                return List.copyOf(result);
            } finally {
                User32.API.CloseClipboard();
            }
        }
    }
}
