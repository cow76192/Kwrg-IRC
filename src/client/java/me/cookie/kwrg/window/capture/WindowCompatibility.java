package me.cookie.kwrg.window.capture;

import org.lwjgl.sdl.SDLVideo;

import java.util.Locale;

/**
 * Keeps a captured Chromium window from being treated as fully covered by Minecraft.
 * Chromium excludes layered windows with alpha below 255 from opaque occluders.
 * Call on Minecraft's main thread while the SDL window is alive.
 */
public final class WindowCompatibility {
    private static final boolean WINDOWS = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT).contains("windows");
    private static final float COMPATIBLE_OPACITY = 254f / 255f;
    private static final float EPSILON = .00001f;
    private static long attemptedWindow, ownedWindow;
    private static float originalOpacity, appliedOpacity;

    private WindowCompatibility() { }

    public static boolean isExclusiveFullscreen(long window) {
        return (SDLVideo.SDL_GetWindowFlags(window) & SDLVideo.SDL_WINDOW_FULLSCREEN) != 0
                && SDLVideo.SDL_GetWindowFullscreenMode(window) != null;
    }

    public static void update(long window, boolean requested) {
        if (!WINDOWS) return;

        if (!requested || window == 0) {
            release(window);
            return;
        }

        if (attemptedWindow == window && ownedWindow == 0) return;

        try {
            if (isExclusiveFullscreen(window)) {
                release(window);
                return;
            }

            if (ownedWindow != 0 && ownedWindow != window) release(window);

            if (attemptedWindow == window) {
                if (ownedWindow != window) return;
                float current = SDLVideo.SDL_GetWindowOpacity(window);
                if (!Float.isFinite(current) || Math.abs(current - appliedOpacity) <= EPSILON) return;
                // F11 can reset Win32 styles on the same SDL window.
                // Repair a reset to opaque, but respect another mod's opacity.
                if (Math.abs(current - 1f) > EPSILON) { ownedWindow = 0; return; }
                ownedWindow = 0;
            }

            attemptedWindow = window;
            float previous = SDLVideo.SDL_GetWindowOpacity(window);
            if (!Float.isFinite(previous) || Math.abs(previous - 1f) > EPSILON) return;

            originalOpacity = previous;
            ownedWindow = window;
            appliedOpacity = COMPATIBLE_OPACITY;
            SDLVideo.SDL_SetWindowOpacity(window, COMPATIBLE_OPACITY);

            float actual = SDLVideo.SDL_GetWindowOpacity(window);
            if (!Float.isFinite(actual) || Math.abs(actual - COMPATIBLE_OPACITY) > EPSILON) {
                restoreFailedAttempt(window);
                return;
            }

            appliedOpacity = actual;
        } catch (LinkageError | RuntimeException unsupported) {
            // Roll back once and do not retry or log on every render/tick.
            restoreFailedAttempt(window);
            attemptedWindow = window;
        }
    }

    public static void release(long currentWindow) {
        long window = ownedWindow;
        ownedWindow = 0;
        attemptedWindow = 0;
        if (!WINDOWS || window == 0 || currentWindow != window) return;

        try {
            // Respect an opacity change another mod made after our adjustment.
            float current = SDLVideo.SDL_GetWindowOpacity(window);
            if (Float.isFinite(current) && Math.abs(current - appliedOpacity) <= EPSILON)
                SDLVideo.SDL_SetWindowOpacity(window, originalOpacity);
        } catch (LinkageError | RuntimeException ignored) { }
    }

    private static void restoreFailedAttempt(long window) {
        if (ownedWindow != window || window == 0) return;
        ownedWindow = 0;
        try { SDLVideo.SDL_SetWindowOpacity(window, originalOpacity); }
        catch (LinkageError | RuntimeException ignored) { }
    }

}
