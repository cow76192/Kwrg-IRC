package me.cookie.kwrg.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public enum WorldOverlayRender {
    BEFORE_GIZMOS,
    END_MAIN;

    static {
        LevelRenderEvents.COLLECT_SUBMITS.register(WorldOverlayRender::submitInMainPass);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(WorldOverlayRender.class);

    private static MethodHandle shaderPackInUse = findIrisApi();

    private final List<Consumer<Context>> renderers = new ArrayList<>();

    public record Context(CameraRenderState camera, PoseStack poseStack, SubmitNodeCollector submitNodeCollector) {
    }

    public void register(Consumer<Context> renderer) {
        renderers.add(renderer);
    }

    private static void submitInMainPass(LevelRenderContext context) {
        if (!requiresPostComposite()) {
            submit(new Context(context.levelState().cameraRenderState, context.poseStack(), context.submitNodeCollector()));
        }
    }

    public static void submit(Context context) {
        BEFORE_GIZMOS.render(context);
        END_MAIN.render(context);
    }

    private void render(Context context) {
        for (Consumer<Context> renderer : renderers) {
            renderer.accept(context);
        }
    }

    public static boolean requiresPostComposite() {
        // Overlay pipelines use conventional alpha blending even when terrain uses OIT.
        return Minecraft.getInstance().gameRenderer.useImprovedTransparency() || isShaderPackInUse();
    }

    private static boolean isShaderPackInUse() {
        if (shaderPackInUse == null) return false;
        try {
            return (boolean) shaderPackInUse.invokeExact();
        } catch (RuntimeException | LinkageError e) {
            LOGGER.warn("Failed to query Iris shader pack state", e);
            shaderPackInUse = null;
            return false;
        } catch (Error e) {
            throw e;
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }

    private static MethodHandle findIrisApi() {
        if (!FabricLoader.getInstance().isModLoaded("iris")) return null;
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            return MethodHandles.publicLookup().findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class))
                    .bindTo(instance);
        } catch (ReflectiveOperationException | LinkageError e) {
            LOGGER.warn("Could not initialize Iris rendering compatibility", e);
            return null;
        }
    }
}
