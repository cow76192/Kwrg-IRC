package me.cookie.kwrg.window.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;
import me.cookie.kwrg.util.WindowThreadUtil;
import org.lwjgl.sdl.SDLScancode;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class WindowKeyboardInput {
    private static final int WM_KILLFOCUS = 0x0008;
    private static final int WM_NCDESTROY = 0x0082;
    private static final int WM_KEYDOWN = 0x0100;
    private static final int WM_KEYUP = 0x0101;
    private static final int WM_CHAR = 0x0102;
    private static final int WM_SYSKEYDOWN = 0x0104;
    private static final int WM_SYSKEYUP = 0x0105;
    private static final int WM_SYSCHAR = 0x0106;
    private static final int WM_UNICHAR = 0x0109;
    private static final int VK_PROCESSKEY = 0xE5;

    public interface Listener {
        void key(int key, int action, int modifiers);
        void character(int codepoint);
    }

    public interface KeyInterceptor {
        boolean key(int key, int action, int modifiers);
        default void reset() { }
    }

    private interface Procedure extends StdCallLibrary.StdCallCallback {
        Pointer invoke(Pointer window, int message, Pointer w, Pointer l, Pointer id, Pointer data);
    }

    private interface Windows extends StdCallLibrary {
        Windows API = Native.load("user32", Windows.class, W32APIOptions.DEFAULT_OPTIONS);
        short GetKeyState(int key);
        short VkKeyScanW(char character);
        int MapVirtualKeyW(int key, int mapType);
        Pointer GetForegroundWindow();
        Pointer SendMessageW(Pointer window, int message, Pointer w, Pointer l);
    }

    private interface Subclass extends StdCallLibrary {
        Subclass API = Native.load("comctl32", Subclass.class);
        boolean SetWindowSubclass(Pointer window, Procedure procedure, Pointer id, Pointer data);
        boolean RemoveWindowSubclass(Pointer window, Procedure procedure, Pointer id);
        Pointer DefSubclassProc(Pointer window, int message, Pointer w, Pointer l);
    }

    private static final Pointer ID = new Pointer(0x4B574B42);
    private static final Procedure PROCEDURE = WindowKeyboardInput::message;
    private static final int[] SCAN_KEYS = new int[512];
    private static final int[] VIRTUAL_KEYS = new int[256];
    private static final Set<Integer> PRESSED = new HashSet<>();
    private static final Set<Integer> PASSIVE_PRESSED = new HashSet<>();
    private static Pointer game;
    private static long sdlWindow;
    private static volatile Listener listener;
    private static volatile Listener shortcutListener;
    private static volatile KeyInterceptor passiveInterceptor;
    private static char highSurrogate;

    private WindowKeyboardInput() { }

    public static void start(long window, Listener input) {
        WindowThreadUtil.run(() -> {
            install(window, true);
            listener = input;
        });
    }

    public static void watchShortcut(long window, Listener input) {
        if (shortcutListener == input && (input == null || sdlWindow == window)) return;
        WindowThreadUtil.run(() -> {
            if (input != null && (game == null || sdlWindow != window)) install(window, false);
            shortcutListener = input;
            removeIfIdle();
        });
    }

    public static void setPassiveInterceptor(long window, KeyInterceptor interceptor) {
        if (passiveInterceptor == interceptor && (interceptor == null || sdlWindow == window)) return;
        WindowThreadUtil.run(() -> {
            KeyInterceptor previous = passiveInterceptor;
            if (interceptor != null && (game == null || sdlWindow != window)) install(window, false);
            passiveInterceptor = interceptor;
            if (previous != null && previous != interceptor) {
                PASSIVE_PRESSED.clear();
                previous.reset();
            }
            removeIfIdle();
        });
    }

    private static void install(long window, boolean clearPressedKeys) {
        Listener shortcut = shortcutListener;
        KeyInterceptor passive = passiveInterceptor;
        remove();
        game = WindowInputFocus.gameHandle(window);
        sdlWindow = window;
        prepareKeys(clearPressedKeys);
        if (!Subclass.API.SetWindowSubclass(game, PROCEDURE, ID, null)) {
            game = null;
            throw new IllegalStateException("键盘消息拦截初始化失败");
        }
        shortcutListener = shortcut;
        passiveInterceptor = passive;
    }

    private static void prepareKeys(boolean clearPressedKeys) {
        Arrays.fill(SCAN_KEYS, SDLScancode.SDL_SCANCODE_UNKNOWN);
        Arrays.fill(VIRTUAL_KEYS, SDLScancode.SDL_SCANCODE_UNKNOWN);

        for (int key = 1; key < SDLScancode.SDL_SCANCODE_COUNT; key++) {
            int virtual = WindowInputKeys.virtualKey(key);
            if (virtual == 0) continue;
            int windowsScan = key == InputConstants.KEY_NUMPADENTER ? 0xe01c : Windows.API.MapVirtualKeyW(virtual, 4);
            if (windowsScan == 0) continue;
            int scan = (windowsScan & 0xff) | ((windowsScan & 0xff00) == 0xe000 ? 0x100 : 0);
            SCAN_KEYS[scan] = key;
            if (VIRTUAL_KEYS[virtual] == SDLScancode.SDL_SCANCODE_UNKNOWN) VIRTUAL_KEYS[virtual] = key;

            if (!clearPressedKeys || !InputConstants.isKeyDown(key)) continue;
            PRESSED.add(key);
            long release = 0xC0000001L | (long) scan << 16;
            Windows.API.SendMessageW(game, WM_KEYUP, new Pointer(virtual), new Pointer(release));
        }
    }

    private static Pointer message(Pointer window, int message, Pointer w, Pointer l, Pointer id, Pointer data) {
        if (message == WM_NCDESTROY) {
            remove();
            return Subclass.API.DefSubclassProc(window, message, w, l);
        }
        if (message == WM_KILLFOCUS) {
            PRESSED.clear();
            resetPassiveInterceptor();
            highSurrogate = 0;
            removeIfIdle();
            Pointer result = Subclass.API.DefSubclassProc(window, message, w, l);
            WindowInputFocus.release();
            return result;
        }

        if (message == WM_KEYDOWN || message == WM_KEYUP || message == WM_SYSKEYDOWN || message == WM_SYSKEYUP) {
            int virtual = (int) Pointer.nativeValue(w);
            if (virtual == VK_PROCESSKEY) return Subclass.API.DefSubclassProc(window, message, w, l);

            long lParam = Pointer.nativeValue(l);
            int key = resolveKey(virtual, lParam);
            boolean released = message == WM_KEYUP || message == WM_SYSKEYUP;

            if (listener == null) {
                if (PRESSED.contains(key)) {
                    if (released) {
                        PRESSED.remove(key);
                        boolean passive = PASSIVE_PRESSED.remove(key);
                        if (passive) {
                            KeyInterceptor interceptor = passiveInterceptor;
                            if (interceptor != null) interceptor.key(key, InputConstants.RELEASE, modifiers());
                        } else if (key == InputConstants.KEY_G && shortcutListener != null) {
                            shortcutListener.key(key, InputConstants.RELEASE, modifiers());
                        }
                        removeIfIdle();
                    } else if (PASSIVE_PRESSED.contains(key)) {
                        KeyInterceptor interceptor = passiveInterceptor;
                        if (interceptor != null) interceptor.key(key, InputConstants.REPEAT, modifiers());
                    }
                    return null;
                }

                boolean initialPress = !released && (lParam & 0x40000000L) == 0;
                if (initialPress) {
                    int modifiers = modifiers();
                    if (shortcutListener != null && key == InputConstants.KEY_G && (modifiers & InputConstants.MOD_ALT) != 0) {
                        PRESSED.add(key);
                        shortcutListener.key(key, InputConstants.PRESS, modifiers);
                        return null;
                    }

                    KeyInterceptor interceptor = passiveInterceptor;
                    if (interceptor != null && interceptor.key(key, InputConstants.PRESS, modifiers)) {
                        PRESSED.add(key);
                        PASSIVE_PRESSED.add(key);
                        return null;
                    }
                }
                return Subclass.API.DefSubclassProc(window, message, w, l);
            }

            int action;
            if (released) {
                PRESSED.remove(key);
                action = InputConstants.RELEASE;
            } else {
                action = PRESSED.add(key) ? InputConstants.PRESS : InputConstants.REPEAT;
            }

            listener.key(key, action, modifiers());
            return null;
        }

        boolean characterMessage = message == WM_CHAR || message == WM_SYSCHAR || message == WM_UNICHAR;
        if (listener == null && characterMessage && !PRESSED.isEmpty()) {
            int virtual = Windows.API.VkKeyScanW((char) Pointer.nativeValue(w)) & 255;
            if (PRESSED.contains(VIRTUAL_KEYS[virtual])) return null;
        }

        if (listener != null && characterMessage) {
            if (message == WM_UNICHAR && Pointer.nativeValue(w) == 0xffff) return new Pointer(1);
            if (message == WM_UNICHAR) listener.character((int) Pointer.nativeValue(w));
            else character((char) Pointer.nativeValue(w));
            return null;
        }
        return Subclass.API.DefSubclassProc(window, message, w, l);
    }

    private static int modifiers() {
        int modifiers = 0;
        if (Windows.API.GetKeyState(0x10) < 0) modifiers |= InputConstants.MOD_SHIFT;
        if (Windows.API.GetKeyState(0x11) < 0) modifiers |= InputConstants.MOD_CONTROL;
        if (Windows.API.GetKeyState(0x12) < 0) modifiers |= InputConstants.MOD_ALT;
        if (Windows.API.GetKeyState(0x5b) < 0 || Windows.API.GetKeyState(0x5c) < 0) modifiers |= InputConstants.MOD_SUPER;
        if ((Windows.API.GetKeyState(0x14) & 1) != 0) modifiers |= InputConstants.MOD_CAPS_LOCK;
        if ((Windows.API.GetKeyState(0x90) & 1) != 0) modifiers |= InputConstants.MOD_NUM_LOCK;
        return modifiers;
    }

    private static void character(char value) {
        if (Character.isHighSurrogate(value)) {
            highSurrogate = value;
            return;
        }
        if (Character.isLowSurrogate(value)) {
            if (highSurrogate != 0) listener.character(Character.toCodePoint(highSurrogate, value));
        } else {
            listener.character(value);
        }
        highSurrogate = 0;
    }

    public static void stop() {
        WindowThreadUtil.run(() -> {
            listener = null;
            highSurrogate = 0;
            // Swallow releases belonging to control, including the Alt+G used to exit.
            if (game != null && !game.equals(Windows.API.GetForegroundWindow())) PRESSED.clear();
            removeIfIdle();
        });
    }

    private static int resolveKey(int virtual, long lParam) {
        int scan = (int) (lParam >>> 16) & 0x1ff;
        int key = scan < SCAN_KEYS.length ? SCAN_KEYS[scan] : SDLScancode.SDL_SCANCODE_UNKNOWN;
        if (key != SDLScancode.SDL_SCANCODE_UNKNOWN) return key;
        boolean extended = (lParam & 0x01000000L) != 0;
        if (virtual == 0x11) return extended ? InputConstants.KEY_RCONTROL : InputConstants.KEY_LCONTROL;
        if (virtual == 0x12) return extended ? InputConstants.KEY_RALT : InputConstants.KEY_LALT;
        if (virtual == 0x10) return InputConstants.KEY_LSHIFT;
        if (virtual >= 0 && virtual < VIRTUAL_KEYS.length) return VIRTUAL_KEYS[virtual];
        return SDLScancode.SDL_SCANCODE_UNKNOWN;
    }

    private static void resetPassiveInterceptor() {
        PASSIVE_PRESSED.clear();
        KeyInterceptor interceptor = passiveInterceptor;
        if (interceptor != null) interceptor.reset();
    }

    private static void removeIfIdle() {
        if (listener != null || shortcutListener != null || passiveInterceptor != null) return;
        if (PRESSED.isEmpty() || game == null || !game.equals(Windows.API.GetForegroundWindow())) remove();
    }

    private static void remove() {
        listener = null;
        shortcutListener = null;
        highSurrogate = 0;
        PRESSED.clear();
        resetPassiveInterceptor();
        passiveInterceptor = null;
        if (game != null) Subclass.API.RemoveWindowSubclass(game, PROCEDURE, ID);
        game = null;
    }
}
