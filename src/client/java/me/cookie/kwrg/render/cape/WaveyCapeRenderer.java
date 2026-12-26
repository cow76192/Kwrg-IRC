package me.cookie.kwrg.render.cape;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

public final class WaveyCapeRenderer {

    private static final int PART_COUNT = WaveyCapeSimulation.PART_COUNT;
    private static final float CAPE_WIDTH = 10.0F / 16.0F;
    private static final float CAPE_HEIGHT = 1.0F;
    private static final float CAPE_DEPTH = 1.0F / 16.0F;
    private static final float TEXEL_U = 1.0F / 64.0F;
    private static final float TEXEL_V = 1.0F / 32.0F;
    private static final ModelPart[] BLOCKY_PARTS = buildBlockyParts();
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private WaveyCapeRenderer() {
    }

    public static void render(PoseStack poseStack, VertexConsumer consumer, int light, WaveyCapeRenderData data) {
        float partialTick = data.partialTick();
        if (data.style() == WaveyCapeStyle.BLOCKY) {
            renderBlocky(poseStack, consumer, light, data, partialTick);
        } else {
            renderSmooth(poseStack, consumer, light, data, partialTick);
        }
    }

    private static void renderBlocky(PoseStack poseStack, VertexConsumer consumer, int light, WaveyCapeRenderData data, float partialTick) {
        for (int part = 0; part < PART_COUNT; part++) {
            applySimulationTransform(poseStack, data, partialTick, part);
            BLOCKY_PARTS[part].render(poseStack, consumer, light, OverlayTexture.NO_OVERLAY);
            poseStack.popPose();
        }
    }

    private static void renderSmooth(PoseStack poseStack, VertexConsumer consumer, int light, WaveyCapeRenderData data, float partialTick) {
        Scratch scratch = SCRATCH.get();
        Matrix4f[] matrices = scratch.matrices;
        Vector3f[] frontNormals = scratch.frontNormals;
        Vector3f[] backNormals = scratch.backNormals;
        for (int part = 0; part < PART_COUNT; part++) {
            applySimulationTransform(poseStack, data, partialTick, part);
            matrices[part].set(poseStack.last().pose());
            poseStack.popPose();
        }
        for (int part = 0; part < PART_COUNT; part++) {
            int previousIndex = Math.max(part - 1, 0);
            float bottom = part * CAPE_HEIGHT / PART_COUNT;
            float top = (part + 1) * CAPE_HEIGHT / PART_COUNT;
            normal(scratch, matrices[previousIndex], matrices[previousIndex], matrices[part],
                    CAPE_WIDTH / 2.0F, bottom, -CAPE_DEPTH,
                    -CAPE_WIDTH / 2.0F, bottom, -CAPE_DEPTH,
                    CAPE_WIDTH / 2.0F, top, -CAPE_DEPTH, frontNormals[part]);
            normal(scratch, matrices[previousIndex], matrices[previousIndex], matrices[part],
                    -CAPE_WIDTH / 2.0F, bottom, 0.0F,
                    CAPE_WIDTH / 2.0F, bottom, 0.0F,
                    -CAPE_WIDTH / 2.0F, top, 0.0F, backNormals[part]);
        }
        Vector3f normalOut = scratch.tempNormal;
        for (int part = 0; part < PART_COUNT; part++) {
            Matrix4f current = matrices[part];
            int previousIndex = Math.max(part - 1, 0);
            Matrix4f previous = matrices[previousIndex];
            float bottom = part * CAPE_HEIGHT / PART_COUNT;
            float top = (part + 1) * CAPE_HEIGHT / PART_COUNT;
            if (part == 0) {
                float minU = TEXEL_U;
                float maxU = 11.0F * TEXEL_U;
                float minV = 0.0F;
                float maxV = TEXEL_V;
                normal(scratch, matrices[0], matrices[0], matrices[0],
                        CAPE_WIDTH / 2.0F, 0.0F, 0.0F,
                        CAPE_WIDTH / 2.0F, 0.0F, CAPE_DEPTH,
                        -CAPE_WIDTH / 2.0F, 0.0F, 0.0F, normalOut);
                vertex(consumer, matrices[0], CAPE_WIDTH / 2.0F, 0.0F, 0.0F, maxU, maxV, light, normalOut);
                vertex(consumer, matrices[0], -CAPE_WIDTH / 2.0F, 0.0F, 0.0F, minU, maxV, light, normalOut);
                vertex(consumer, matrices[0], -CAPE_WIDTH / 2.0F, 0.0F, -CAPE_DEPTH, minU, minV, light, normalOut);
                vertex(consumer, matrices[0], CAPE_WIDTH / 2.0F, 0.0F, -CAPE_DEPTH, maxU, minV, light, normalOut);
            }
            if (part == PART_COUNT - 1) {
                float minU = 11.0F * TEXEL_U;
                float maxU = 21.0F * TEXEL_U;
                float minV = 0.0F;
                float maxV = TEXEL_V;
                normal(scratch, matrices[part], matrices[part], matrices[part],
                        CAPE_WIDTH / 2.0F, CAPE_HEIGHT, -CAPE_DEPTH,
                        -CAPE_WIDTH / 2.0F, CAPE_HEIGHT, -CAPE_DEPTH,
                        CAPE_WIDTH / 2.0F, CAPE_HEIGHT, 0.0F, normalOut);
                vertex(consumer, matrices[part], CAPE_WIDTH / 2.0F, CAPE_HEIGHT, -CAPE_DEPTH, maxU, minV, light, normalOut);
                vertex(consumer, matrices[part], -CAPE_WIDTH / 2.0F, CAPE_HEIGHT, -CAPE_DEPTH, minU, minV, light, normalOut);
                vertex(consumer, matrices[part], -CAPE_WIDTH / 2.0F, CAPE_HEIGHT, 0.0F, minU, maxV, light, normalOut);
                vertex(consumer, matrices[part], CAPE_WIDTH / 2.0F, CAPE_HEIGHT, 0.0F, maxU, maxV, light, normalOut);
            }
            float minU = 0.0F;
            float maxU = TEXEL_U;
            float minV = TEXEL_V * (part + 1);
            float maxV = minV + TEXEL_V;
            normal(scratch, current, current, previous,
                    -CAPE_WIDTH / 2.0F, top, 0.0F,
                    -CAPE_WIDTH / 2.0F, top, -CAPE_DEPTH,
                    -CAPE_WIDTH / 2.0F, bottom, 0.0F, normalOut);
            vertex(consumer, current, -CAPE_WIDTH / 2.0F, top, 0.0F, minU, maxV, light, normalOut);
            vertex(consumer, current, -CAPE_WIDTH / 2.0F, top, -CAPE_DEPTH, maxU, maxV, light, normalOut);
            vertex(consumer, previous, -CAPE_WIDTH / 2.0F, bottom, -CAPE_DEPTH, maxU, minV, light, normalOut);
            vertex(consumer, previous, -CAPE_WIDTH / 2.0F, bottom, 0.0F, minU, minV, light, normalOut);
            minU = 11.0F * TEXEL_U;
            maxU = 12.0F * TEXEL_U;
            normal(scratch, current, current, previous,
                    CAPE_WIDTH / 2.0F, top, -CAPE_DEPTH,
                    CAPE_WIDTH / 2.0F, top, 0.0F,
                    CAPE_WIDTH / 2.0F, bottom, -CAPE_DEPTH, normalOut);
            vertex(consumer, current, CAPE_WIDTH / 2.0F, top, -CAPE_DEPTH, minU, maxV, light, normalOut);
            vertex(consumer, current, CAPE_WIDTH / 2.0F, top, 0.0F, maxU, maxV, light, normalOut);
            vertex(consumer, previous, CAPE_WIDTH / 2.0F, bottom, 0.0F, maxU, minV, light, normalOut);
            vertex(consumer, previous, CAPE_WIDTH / 2.0F, bottom, -CAPE_DEPTH, minU, minV, light, normalOut);
            minU = TEXEL_U;
            maxU = 11.0F * TEXEL_U;
            average(frontNormals[part], frontNormals[previousIndex], normalOut);
            vertex(consumer, previous, CAPE_WIDTH / 2.0F, bottom, -CAPE_DEPTH, maxU, minV, light, normalOut);
            vertex(consumer, previous, -CAPE_WIDTH / 2.0F, bottom, -CAPE_DEPTH, minU, minV, light, normalOut);
            average(frontNormals[part], frontNormals[Math.min(part + 1, PART_COUNT - 1)], normalOut);
            vertex(consumer, current, -CAPE_WIDTH / 2.0F, top, -CAPE_DEPTH, minU, maxV, light, normalOut);
            vertex(consumer, current, CAPE_WIDTH / 2.0F, top, -CAPE_DEPTH, maxU, maxV, light, normalOut);
            minU = 12.0F * TEXEL_U;
            maxU = 22.0F * TEXEL_U;
            average(backNormals[part], backNormals[previousIndex], normalOut);
            vertex(consumer, previous, -CAPE_WIDTH / 2.0F, bottom, 0.0F, maxU, minV, light, normalOut);
            vertex(consumer, previous, CAPE_WIDTH / 2.0F, bottom, 0.0F, minU, minV, light, normalOut);
            average(backNormals[part], backNormals[Math.min(part + 1, PART_COUNT - 1)], normalOut);
            vertex(consumer, current, CAPE_WIDTH / 2.0F, top, 0.0F, minU, maxV, light, normalOut);
            vertex(consumer, current, -CAPE_WIDTH / 2.0F, top, 0.0F, maxU, maxV, light, normalOut);
        }
    }

    private static void applySimulationTransform(PoseStack poseStack, WaveyCapeRenderData data, float delta, int part) {
        poseStack.pushPose();
        poseStack.translate(0.0F, 0.0F, 0.125F);
        float x = data.lerpX(part, delta) - data.lerpX(0, delta);
        if (x > 0.0F) {
            x = 0.0F;
        }
        float y = data.lerpY(0, delta) - part - data.lerpY(part, delta);
        float z = data.lerpZ(0, delta) - data.lerpZ(part, delta);
        float partRotation = rotation(data, delta, part);
        float naturalWindSwing = naturalWindSwing(part, data.underwater(), data.waves(), data.windTimeMs());
        poseStack.mulPose(Axis.XP.rotationDegrees(6.0F + naturalWindSwing));
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0F));
        poseStack.translate(-z / PART_COUNT, y / PART_COUNT, x / PART_COUNT);
        poseStack.translate(0.0F, 0.48F / 16.0F, -0.48F / 16.0F);
        poseStack.translate(0.0F, part * 1.0F / PART_COUNT, 0.0F);
        poseStack.mulPose(Axis.XP.rotationDegrees(-partRotation));
        poseStack.translate(0.0F, -part * 1.0F / PART_COUNT, 0.0F);
        poseStack.translate(0.0F, -0.48F / 16.0F, 0.48F / 16.0F);
    }

    private static float rotation(WaveyCapeRenderData data, float delta, int part) {
        if (part == PART_COUNT - 1) {
            return rotation(data, delta, part - 1);
        }
        float ax = data.lerpX(part, delta);
        float ay = data.lerpY(part, delta);
        float bx = data.lerpX(part + 1, delta);
        float by = data.lerpY(part + 1, delta);
        return (float) (Math.toDegrees(Math.atan2(bx - ax, by - ay)) + 180.0);
    }

    private static float naturalWindSwing(int part, boolean underwater, boolean waves, double windTimeMs) {
        if (!waves) {
            return 0.0F;
        }
        double windPhase = (windTimeMs / (underwater ? 9.0 : 3.0)) % 360.0;
        float relativePart = (float) (part + 1) / PART_COUNT;
        return (float) (Math.sin(Math.toRadians(relativePart * 360.0 - windPhase)) * 3.0);
    }

    private static void vertex(VertexConsumer consumer, Matrix4f matrix, float x, float y, float z, float u, float v, int light, Vector3f normal) {
        consumer.addVertex(matrix, x, y, z)
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(normal.x, normal.y, normal.z);
    }

    private static void average(Vector3f first, Vector3f second, Vector3f output) {
        output.set(first).add(second);
        if (output.lengthSquared() > 1.0E-12F) {
            output.normalize();
        } else {
            output.set(first);
        }
    }

    private static void normal(Scratch scratch, Matrix4f firstMatrix, Matrix4f secondMatrix, Matrix4f thirdMatrix,
                               float x1, float y1, float z1,
                               float x2, float y2, float z2,
                               float x3, float y3, float z3,
                               Vector3f output) {
        Vector4f first = scratch.first.set(x1, y1, z1, 1.0F);
        Vector4f second = scratch.second.set(x2, y2, z2, 1.0F);
        Vector4f third = scratch.third.set(x3, y3, z3, 1.0F);
        firstMatrix.transform(first);
        secondMatrix.transform(second);
        thirdMatrix.transform(third);
        float abx = second.x - first.x;
        float aby = second.y - first.y;
        float abz = second.z - first.z;
        float acx = third.x - first.x;
        float acy = third.y - first.y;
        float acz = third.z - first.z;
        float nx = aby * acz - abz * acy;
        float ny = abz * acx - abx * acz;
        float nz = abx * acy - aby * acx;
        float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (length > 0.0F) {
            nx /= length;
            ny /= length;
            nz /= length;
        } else {
            nx = 0.0F;
            ny = 0.0F;
            nz = 0.0F;
        }
        output.set(nx, ny, nz);
    }

    private static final class Scratch {
        private final Matrix4f[] matrices = new Matrix4f[PART_COUNT];
        private final Vector3f[] frontNormals = new Vector3f[PART_COUNT];
        private final Vector3f[] backNormals = new Vector3f[PART_COUNT];
        private final Vector4f first = new Vector4f();
        private final Vector4f second = new Vector4f();
        private final Vector4f third = new Vector4f();
        private final Vector3f tempNormal = new Vector3f();

        private Scratch() {
            for (int i = 0; i < PART_COUNT; i++) {
                matrices[i] = new Matrix4f();
                frontNormals[i] = new Vector3f();
                backNormals[i] = new Vector3f();
            }
        }
    }

    private static ModelPart[] buildBlockyParts() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        for (int i = 0; i < PART_COUNT; i++) {
            root.addOrReplaceChild("wavey_part_" + i,
                    CubeListBuilder.create().texOffs(0, i).addBox(-5.0F, i, -1.0F, 10.0F, 1.0F, 1.0F, CubeDeformation.NONE, 1.0F, 0.5F),
                    PartPose.offset(0.0F, 0.0F, 0.0F));
        }
        ModelPart baked = root.bake(64, 64);
        ModelPart[] parts = new ModelPart[PART_COUNT];
        for (int i = 0; i < PART_COUNT; i++) {
            parts[i] = baked.getChild("wavey_part_" + i);
        }
        return parts;
    }
}
