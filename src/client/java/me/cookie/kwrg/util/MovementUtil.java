package me.cookie.kwrg.util;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import org.lwjgl.glfw.GLFW;

public final class MovementUtil {

    private static final Minecraft MC = Minecraft.getInstance();

    private MovementUtil() {
    }

    public static boolean canSimulateInput() {
        return MC.player != null
                && MC.level != null
                && MC.gui.screen() == null
                && MC.gui.overlay() == null
                && MC.options != null;
    }

    public static void setForward(boolean pressed) {
        setKeySafe(MC.options != null ? MC.options.keyUp : null, pressed);
    }

    public static void setBackward(boolean pressed) {
        setKeySafe(MC.options != null ? MC.options.keyDown : null, pressed);
    }

    public static void setLeft(boolean pressed) {
        setKeySafe(MC.options != null ? MC.options.keyLeft : null, pressed);
    }

    public static void setRight(boolean pressed) {
        setKeySafe(MC.options != null ? MC.options.keyRight : null, pressed);
    }

    public static void setJump(boolean pressed) {
        setKeySafe(MC.options != null ? MC.options.keyJump : null, pressed);
    }

    public static void setSneak(boolean pressed) {
        if (MC.options == null) return;
        boolean targetState = pressed && canSimulateInput();
        setToggleableKey(MC.options.keyShift, MC.options.toggleCrouch().get(), targetState);
    }

    public static void setAttack(boolean pressed) {
        setKeySafe(MC.options != null ? MC.options.keyAttack : null, pressed);
    }

    public static void clickAttack() {
        clickKey(MC.options != null ? MC.options.keyAttack : null);
    }

    public static void setUse(boolean pressed) {
        setKeySafe(MC.options != null ? MC.options.keyUse : null, pressed);
    }

    public static boolean clickUse() {
        return clickKey(MC.options != null ? MC.options.keyUse : null);
    }

    public static boolean clickKey(KeyMapping key) {
        if (!canSimulateInput() || key == null || key.isUnbound()) return false;
        InputConstants.Key boundKey = InputConstants.getKey(key.saveString());
        if (boundKey.equals(InputConstants.UNKNOWN)) return false;
        KeyMapping.click(boundKey);
        return true;
    }

    public static void setMove(boolean forward, boolean backward, boolean left, boolean right) {
        setForward(forward);
        setBackward(backward);
        setLeft(left);
        setRight(right);
    }

    public static void releaseAll() {
        if (MC.options == null) return;
        Options options = MC.options;
        options.keyUp.setDown(false);
        options.keyDown.setDown(false);
        options.keyLeft.setDown(false);
        options.keyRight.setDown(false);
        options.keyJump.setDown(false);
        options.keyAttack.setDown(false);
        options.keyUse.setDown(false);

        setToggleableKey(options.keyShift, options.toggleCrouch().get(), false);

        if (MC.gui.screen() == null) {
            KeyMapping.setAll();
        }
    }

    public static void releaseMove() {
        if (MC.options == null) return;
        Options options = MC.options;
        options.keyUp.setDown(false);
        options.keyDown.setDown(false);
        options.keyLeft.setDown(false);
        options.keyRight.setDown(false);
    }

    public static boolean isPhysicallyDown(KeyMapping key) {
        if (key == null || MC.getWindow() == null) return false;
        InputConstants.Key boundKey = InputConstants.getKey(key.saveString());
        if (boundKey.getValue() == InputConstants.UNKNOWN.getValue()) return false;
        if (boundKey.getType() == InputConstants.Type.KEYSYM) {
            return InputConstants.isKeyDown(MC.getWindow(), boundKey.getValue());
        }
        if (boundKey.getType() == InputConstants.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(MC.getWindow().handle(), boundKey.getValue()) == GLFW.GLFW_PRESS;
        }
        return false;
    }

    private static void setKeySafe(KeyMapping key, boolean pressed) {
        if (key == null) return;
        if (pressed && !canSimulateInput()) {
            key.setDown(false);
            return;
        }
        key.setDown(pressed);
    }

    private static void setToggleableKey(KeyMapping key, boolean isToggleMode, boolean targetState) {
        if (key == null) return;
        if (isToggleMode) {
            if (key.isDown() != targetState) {
                key.setDown(true);
            }
        } else {
            key.setDown(targetState);
        }
    }
}