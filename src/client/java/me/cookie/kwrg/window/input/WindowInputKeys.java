package me.cookie.kwrg.window.input;

import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.sdl.SDLScancode;

/** Explicit Windows virtual-key mapping; no system-wide key injection. */
public final class WindowInputKeys {
    private WindowInputKeys() { }
    public static int virtualKey(int key) {
        if (key >= InputConstants.KEY_A && key <= InputConstants.KEY_Z) return 'A' + key - InputConstants.KEY_A;
        if (key >= InputConstants.KEY_1 && key <= InputConstants.KEY_9) return '1' + key - InputConstants.KEY_1;
        if (key >= InputConstants.KEY_F1 && key <= InputConstants.KEY_F12) return 0x70 + key - InputConstants.KEY_F1;
        if (key >= InputConstants.KEY_F13 && key <= InputConstants.KEY_F24) return 0x7c + key - InputConstants.KEY_F13;
        if (key >= InputConstants.KEY_NUMPAD1 && key <= InputConstants.KEY_NUMPAD9) return 0x61 + key - InputConstants.KEY_NUMPAD1;
        return switch (key) {
            case InputConstants.KEY_0 -> '0';
            case InputConstants.KEY_NUMPAD0 -> 0x60;
            case InputConstants.KEY_ESCAPE -> 0x1B;
            case InputConstants.KEY_LGUI -> 0x5B;
            case InputConstants.KEY_RGUI -> 0x5C;
            case SDLScancode.SDL_SCANCODE_APPLICATION -> 0x5D;
            case InputConstants.KEY_PRINTSCREEN -> 0x2C;
            case InputConstants.KEY_SPACE -> 0x20;
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> 0x0D;
            case InputConstants.KEY_TAB -> 0x09;
            case InputConstants.KEY_BACKSPACE -> 0x08;
            case InputConstants.KEY_INSERT -> 0x2D;
            case InputConstants.KEY_DELETE -> 0x2E;
            case InputConstants.KEY_RIGHT -> 0x27;
            case InputConstants.KEY_LEFT -> 0x25;
            case InputConstants.KEY_DOWN -> 0x28;
            case InputConstants.KEY_UP -> 0x26;
            case InputConstants.KEY_PAGEUP -> 0x21;
            case InputConstants.KEY_PAGEDOWN -> 0x22;
            case InputConstants.KEY_HOME -> 0x24;
            case InputConstants.KEY_END -> 0x23;
            case InputConstants.KEY_CAPSLOCK -> 0x14;
            case InputConstants.KEY_SCROLLLOCK -> 0x91;
            case InputConstants.KEY_NUMLOCK -> 0x90;
            case InputConstants.KEY_PAUSE -> 0x13;
            case InputConstants.KEY_LSHIFT -> 0xA0;
            case InputConstants.KEY_RSHIFT -> 0xA1;
            case InputConstants.KEY_LCONTROL -> 0xA2;
            case InputConstants.KEY_RCONTROL -> 0xA3;
            case InputConstants.KEY_LALT -> 0xA4;
            case InputConstants.KEY_RALT -> 0xA5;
            case InputConstants.KEY_APOSTROPHE -> 0xDE;
            case InputConstants.KEY_COMMA -> 0xBC;
            case InputConstants.KEY_MINUS -> 0xBD;
            case InputConstants.KEY_PERIOD -> 0xBE;
            case InputConstants.KEY_SLASH -> 0xBF;
            case InputConstants.KEY_SEMICOLON -> 0xBA;
            case InputConstants.KEY_EQUALS, InputConstants.KEY_NUMPADEQUALS -> 0xBB;
            case InputConstants.KEY_LBRACKET -> 0xDB;
            case InputConstants.KEY_BACKSLASH -> 0xDC;
            case InputConstants.KEY_RBRACKET -> 0xDD;
            case InputConstants.KEY_GRAVE -> 0xC0;
            case SDLScancode.SDL_SCANCODE_KP_PERIOD -> 0x6E;
            case SDLScancode.SDL_SCANCODE_KP_DIVIDE -> 0x6F;
            case SDLScancode.SDL_SCANCODE_KP_MULTIPLY -> 0x6A;
            case SDLScancode.SDL_SCANCODE_KP_MINUS -> 0x6D;
            case InputConstants.KEY_ADD -> 0x6B;
            default -> 0;
        };
    }
}
