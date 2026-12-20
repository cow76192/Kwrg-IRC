package me.cookie.kwrg.render.particleLyrics;

import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import me.cookie.kwrg.util.lyrics.LyricTimeline;
import me.cookie.kwrg.module.modules.style.ParticleLyricsModule;
import me.cookie.kwrg.render.WorldOverlayRender;
import me.cookie.kwrg.render.WorldTextRenderer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class WorldParticleLyricsRenderer {
    private static final double START_DEPTH = 6;
    private static final double MAX_DEPTH = 16;
    private static final double STILL_DISTANCE_SQUARED = 0.12 * 0.12;
    private static final double[] HORIZONTAL = {0.48, 0.32, 0.64, 0.19, 0.07};
    private static final double[] VERTICAL = {0, -0.18, -0.32, -0.44, -0.57, -0.72, 0.16, 0.34, 0.54};
    private static final float MAX_WORLD_PIXEL_RADIUS = 0.035f;
    private static final float BASE_SCALE = WorldTextRenderer.DEFAULT_SCALE * 2f;

    private record Anchor(float depth, float horizontal, float vertical, Direction face) {
    }

    private record FixedView(Vec3 origin, Quaternionf rotation, float projectionX, float projectionY) {
    }

    private record WorldLine(LyricTimeline.Line line, ParticleLyricsRenderer.Row row, Anchor anchor,
                             ParticleLyricsRenderer.Footprint bounds, int disperseRadius, FixedView fixedView, LyricGlow glow) {
        WorldLine withGlow(boolean enabled) {
            if (enabled == (glow != null) || row.letters().isEmpty()) return this;
            release();
            return new WorldLine(line, row, anchor, bounds, disperseRadius, fixedView,
                    enabled ? new LyricGlow(row) : null);
        }

        void release() {
            if (glow != null) glow.close();
        }
    }

    private static ClientLevel level;
    private static List<LyricTimeline.Line> track;
    private static int lineIndex = -1;
    private static int lastPlayingLine = -1;
    private static int sequence;
    private static long lastPosition;
    private static Vec3 lastPlacementOrigin;
    private static boolean moved;
    private static long lastFrame;
    private static float followYaw, followPitch;
    private static int worldDistance;
    private static boolean followView;
    private static boolean glowActive;
    private static WorldLine current;
    private static final List<WorldLine> FADING = new ArrayList<>();

    private static final class ParticleRenderType {
        private static final RenderType TYPE = RenderType.create("kwrg_world_lyric_particles",
                RenderSetup.builder(RenderPipeline.builder()
                                .withLocation(Identifier.fromNamespaceAndPath("kwrg", "pipeline/world_lyric_particles"))
                                .withVertexShader("core/position_color")
                                .withFragmentShader("core/position_color")
                                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                                .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
                                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                                .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                                .withDepthStencilState(Optional.empty())
                                .withCull(false)
                                .build())
                        .sortOnUpload()
                        .createRenderSetup());
    }

    private WorldParticleLyricsRenderer() {
    }

    public static void init() {
        WorldOverlayRender.END_MAIN.register(WorldParticleLyricsRenderer::render);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> reset(null, null)));
    }

    private static void render(WorldOverlayRender.Context context) {
        Minecraft mc = Minecraft.getInstance();
        var playback = ParticleLyricsModule.worldSpace() ? ParticleLyricsModule.playback() : null;
        if (mc.level == null || mc.player == null || playback == null) {
            if (track != null) reset(null, null);
            return;
        }

        long position = playback.position();
        int gatherMs = ParticleLyricsModule.gatherMs();
        int playingLine = LyricTimeline.lineAt(playback.lines(), position);
        int index = ParticleLyricsRenderer.lastGatheringLine(playback.lines(), playingLine, position, gatherMs);
        if (level != mc.level || track != playback.lines()
                || Math.abs(playingLine - lastPlayingLine) > 1 || position < lastPosition - 300) {
            reset(mc.level, playback.lines());
        }
        // Ignore small playback clock corrections so lines don't swap sides.
        index = lineIndex < 0 ? Math.max(playingLine, Math.min(index, 0)) : Math.clamp(index, lineIndex, lineIndex + 1);
        lastPlayingLine = playingLine;
        lastPosition = position;
        if (index < 0) return;

        Vec3 playerPosition = mc.player.position();
        if (lastPlacementOrigin != null && lastPlacementOrigin.distanceToSqr(playerPosition) > STILL_DISTANCE_SQUARED) {
            moved = true;
        }
        int disperseRadius = ParticleLyricsModule.disperseRadius();
        var camera = mc.gameRenderer.mainCamera();
        int distance = ParticleLyricsModule.worldDistance();
        boolean follow = ParticleLyricsModule.followView();
        if (distance != worldDistance || follow != followView) {
            worldDistance = distance;
            followView = follow;
            releaseLines();
            lastFrame = 0;
        }
        if (index != lineIndex || current == null) {
            if (lineIndex >= 0 && index != lineIndex) sequence++;
            lineIndex = index;
            if (current != null) FADING.add(current);
            var line = track.get(index);
            var row = ParticleLyricsRenderer.row(line);
            double desired = current == null ? START_DEPTH : preferredDepth(current.anchor().depth(), !moved);
            int side = sideForLine(sequence);
            Anchor anchor = distance == 0 ? findAnchor(mc, side, desired)
                    : new Anchor(distance, side * 0.48f, -0.18f, null);
            var projection = context.camera().projectionMatrix;
            FixedView fixed = follow ? null : new FixedView(camera.position(), new Quaternionf(camera.rotation()),
                    projection.m00(), projection.m11());
            current = new WorldLine(line, row, anchor,
                    row.footprint(disperseRadius, ParticleLyricsModule.MAX_PARTICLE_SIZE * 0.5f), disperseRadius, fixed,
                    null);
            lastPlacementOrigin = playerPosition;
            moved = false;
        }

        if (context.poseStack() == null) return;
        int disperseMs = ParticleLyricsModule.disperseMs();
        FADING.removeIf(line -> {
            if (position - line.line().end() < disperseMs) return false;
            line.release();
            return true;
        });
        boolean glow = ParticleLyricsModule.glowEnabled() && ParticleLyricsModule.glowStrength() > 0;
        if (glow != glowActive) {
            glowActive = glow;
            FADING.replaceAll(line -> line.withGlow(glow));
            current = current.withGlow(glow);
            if (!glow) LyricGlow.clearCache();
        } else if (glow && current.glow() == null) {
            current = current.withGlow(true);
        }
        Vec2 offset = follow ? followOffset(mc) : Vec2.ZERO;
        for (WorldLine line : FADING)
            draw(context, mc, line, position, gatherMs, disperseMs, disperseRadius, offset);
        draw(context, mc, current, position, gatherMs, disperseMs, disperseRadius, offset);
    }

    private static Vec2 followOffset(Minecraft mc) {
        var camera = mc.gameRenderer.mainCamera();
        long now = System.nanoTime();
        int delayMs = ParticleLyricsModule.followMs();
        float retain = lastFrame == 0 || delayMs == 0 ? 0 : (float) Math.exp((lastFrame - now) / (delayMs * 1e6));
        lastFrame = now;
        float yawLag = Mth.wrapDegrees(followYaw - camera.yRot()) * retain;
        float pitchLag = (followPitch - camera.xRot()) * retain;
        followYaw = camera.yRot() + yawLag;
        followPitch = camera.xRot() + pitchLag;

        float partialTick = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        var walk = mc.player.walkAnimation;
        int frequency = ParticleLyricsModule.walkFrequency();
        float phase = walk.position(partialTick) * 0.35f * (frequency / 100f);
        float strength = frequency == 0 ? 0 : Math.clamp(walk.speed(partialTick), 0f, 1f)
                * (ParticleLyricsModule.walkAmplitude() / 100f);
        float sway = Mth.sin(phase) * strength * 0.04f;
        float bob = Mth.cos(phase * 2) * strength * 0.026f;
        return new Vec2((float) Math.toRadians(yawLag) + sway, -(float) Math.toRadians(pitchLag) + bob);
    }

    private static void reset(ClientLevel nextLevel, List<LyricTimeline.Line> nextTrack) {
        level = nextLevel;
        track = nextTrack;
        lineIndex = -1;
        lastPlayingLine = -1;
        sequence = 0;
        lastPosition = 0;
        lastPlacementOrigin = null;
        moved = false;
        lastFrame = 0;
        releaseLines();
        if (nextTrack == null && glowActive) {
            glowActive = false;
            LyricGlow.clearCache();
        }
    }

    private static void releaseLines() {
        if (current != null) current.release();
        current = null;
        FADING.forEach(WorldLine::release);
        FADING.clear();
    }

    static int sideForLine(int sequence) {
        return (sequence & 1) == 0 ? -1 : 1;
    }

    static double preferredDepth(double lastDepth, boolean stationary) {
        return stationary ? Math.min(MAX_DEPTH, lastDepth + 1) : START_DEPTH;
    }

    private static Anchor findAnchor(Minecraft mc, int side, double desiredDepth) {
        var camera = mc.gameRenderer.mainCamera();
        Vec3 eye = camera.position();
        Vec3 forward = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        Vec3 right = Vec3.directionFromRotation(0, camera.yRot() + 90);
        Vec3 up = right.cross(forward).normalize();
        double vertical = Math.tan(Math.toRadians(mc.options.fov().get()) * 0.5);
        double aspect = (double) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        double ground = ((mc.player.getY() - eye.y) / desiredDepth - forward.y) / (up.y * vertical);

        // Sample the terrain only when placing a line.
        Anchor best = new Anchor((float) desiredDepth, side * 0.48f, -0.18f, null);
        double bestScore = Double.POSITIVE_INFINITY;
        for (double horizontal : HORIZONTAL) {
            Vec3 start = forward.add(right.scale(horizontal * side * vertical * aspect));
            for (int i = -1; i < VERTICAL.length; i++) {
                double height = i < 0 ? ground : VERTICAL[i];
                if (!Double.isFinite(height) || Math.abs(height) > 0.76) continue;
                Vec3 ray = start.add(up.scale(height * vertical));
                var hit = mc.level.clip(new ClipContext(eye, eye.add(ray.scale(MAX_DEPTH)),
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
                if (hit.getType() != HitResult.Type.BLOCK) continue;
                double depth = hit.getLocation().subtract(eye).dot(forward);
                if (depth < 0.7) continue;
                double score = (horizontal > 0.08 ? 0 : 20) + Math.abs(depth - desiredDepth)
                        + Math.abs(horizontal - 0.48) * 3 + Math.abs(height) * 0.25;
                if (score >= bestScore) continue;
                bestScore = score;
                best = new Anchor((float) depth, (float) horizontal * side, (float) height, hit.getDirection());
            }
        }
        return best;
    }

    private static void draw(WorldOverlayRender.Context context, Minecraft mc, WorldLine line, long position,
                             int gatherMs, int disperseMs, int disperseRadius, Vec2 offset) {
        if (line.row().letters().isEmpty()) return;
        var animation = ParticleLyricsRenderer.animate(line.row(), line.line(), position, gatherMs, disperseMs,
                Math.min(disperseRadius, line.disperseRadius()));
        if (animation == null) return;

        var projection = context.camera().projectionMatrix;
        FixedView fixed = line.fixedView();
        float projectionX = fixed == null ? projection.m00() : fixed.projectionX();
        float projectionY = fixed == null ? projection.m11() : fixed.projectionY();
        Anchor anchor = line.anchor();
        float depth = anchor.depth();
        float halfWidth = depth / Math.max(0.001f, Math.abs(projectionX));
        float halfHeight = depth / Math.max(0.001f, Math.abs(projectionY));
        float width = line.row().width();
        var bounds = line.bounds();
        float extentX = Math.max(-bounds.left(), bounds.right());
        float extentY = Math.max(-bounds.top(), bounds.bottom());
        // Bound all possible rotations so turning toward the player never resizes the text.
        float maxTilt = (float) Math.toRadians(ParticleLyricsModule.worldTilt());
        float depthSpan = (float) Math.hypot(extentX, extentY) * Mth.sin(maxTilt);
        float crossTerm = (1 - Mth.cos(maxTilt)) * 0.5f;
        float projectedWidth = extentX + extentY * crossTerm;
        float projectedHeight = extentY + extentX * crossTerm;
        float fit = Math.min(0.76f * halfWidth / Math.max(1, projectedWidth + halfWidth / depth * depthSpan),
                0.65f * halfHeight / Math.max(1, projectedHeight + halfHeight / depth * depthSpan));
        float scale = BASE_SCALE * ParticleLyricsRenderer.fittedFontScale(fit / BASE_SCALE);

        // Fit the resting position at the nearer edge. Inertia can carry the row off screen.
        float nearRatio = 1 - depthSpan * scale / depth;
        float limitX = halfWidth * 0.94f * nearRatio - projectedWidth * scale;
        float limitY = halfHeight * 0.94f * nearRatio - projectedHeight * scale;
        float lift = switch (anchor.face()) {
            case UP -> bounds.bottom() * scale + 0.09f;
            case DOWN -> bounds.top() * scale - 0.09f;
            case null -> 0f;
            default -> 0.19f;
        };
        float xOffset = Math.clamp(anchor.horizontal() * halfWidth, -limitX, limitX) + depth * offset.x;
        float yOffset = Math.clamp(anchor.vertical() * halfHeight + lift, -limitY, limitY) + depth * offset.y;
        var pose = context.poseStack();
        var camera = mc.gameRenderer.mainCamera();
        var rotation = fixed == null ? camera.rotation() : fixed.rotation();
        Vec3 origin = fixed == null ? camera.position() : fixed.origin();
        Vec3 center = origin.add(new Vec3(rotation.transform(new Vector3f(xOffset, yOffset, -depth))));
        double viewDepth = fixed == null ? depth : center.subtract(camera.position()).dot(new Vec3(camera.forwardVector()));
        float pixelRadius = pixelRadius(viewDepth, projection.m11(), mc.getWindow().getHeight());
        float particleSize = ParticleLyricsModule.particleSize();

        var quad = ParticleLyricsRenderer.ParticleQuad.forPixel(particleSize * 0.5f * scale, pixelRadius);
        int density = ParticleLyricsRenderer.effectiveDensity(ParticleLyricsModule.particleDensity(), particleSize);
        Vec3 eye = mc.player.getEyePosition(mc.getDeltaTracker().getGameTimeDeltaPartialTick(true));
        Vector3f toPlayer = rotation.transformInverse(eye.subtract(center).toVector3f());
        WorldTextRenderer.pushAt(pose, camera, center);
        try {
            pose.rotate(rotation);
            pose.rotate(facingRotation(toPlayer, maxTilt));
            if (line.glow() != null) line.glow().draw(context, animation, scale);
            float radius = quad.radius() / scale;
            // 26.3 batches custom geometry by RenderType within an order. Keep the glow behind the particles.
            var particles = context.submitNodeCollector().order(line.glow() == null ? 0 : 1);
            particles.submitCustomGeometry(pose, ParticleRenderType.TYPE, (entry, vertices) -> {
                var matrix = entry.pose();
                animation.draw(density, (x, y, color) -> {
                    float centered = x - width * 0.5f;
                    float left = (centered - radius) * scale;
                    float rightEdge = (centered + radius) * scale;
                    float top = -(y - radius) * scale;
                    float bottom = -(y + radius) * scale;
                    int argb = quad.color(color);
                    vertices.addVertex(matrix, left, top, 0).setColor(argb);
                    vertices.addVertex(matrix, left, bottom, 0).setColor(argb);
                    vertices.addVertex(matrix, rightEdge, bottom, 0).setColor(argb);
                    vertices.addVertex(matrix, rightEdge, top, 0).setColor(argb);
                });
            });
        } finally {
            pose.popPose();
        }
    }

    static Quaternionf facingRotation(Vector3f toPlayer, float maxTilt) {
        // The local plane normal is +Z. Rotate it toward the player without adding roll.
        float lateral = (float) Math.hypot(toPlayer.x, toPlayer.y);
        if (lateral < 1e-5f || maxTilt == 0) return new Quaternionf();
        float angle = Math.min(maxTilt, (float) Math.atan2(lateral, toPlayer.z));
        return new Quaternionf().rotationAxis(angle, -toPlayer.y / lateral, toPlayer.x / lateral, 0);
    }

    static float pixelRadius(double depth, float projectionY, int height) {
        double halfPixel = depth / (Math.max(1, height) * Math.max(0.001f, Math.abs(projectionY)));
        return (float) Math.clamp(halfPixel, 0, MAX_WORLD_PIXEL_RADIUS);
    }
}
