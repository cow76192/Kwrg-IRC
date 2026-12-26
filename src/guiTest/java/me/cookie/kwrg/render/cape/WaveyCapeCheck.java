package me.cookie.kwrg.render.cape;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

import static me.cookie.kwrg.render.cape.WaveyCapeSimulation.PART_COUNT;

/** Exercise the same simulation and mesh submission as the client without opening a game window. */
public final class WaveyCapeCheck {
    public static void main(String[] args) {
        WaveyCapeSimulation cape = new WaveyCapeSimulation();
        for (int tick = 0; tick < 80; tick++) {
            float swim = Math.clamp((tick - 30) * 10, 0, 90);
            cape.step(new WaveyCapeSimulation.TickInput(tick < 10 ? 0 : 1, 0,
                    tick >= 50 ? (float) Math.sin(tick) : 0, 25, false, swim));
            checkLinks(new WaveyCapeRenderData(cape, WaveyCapeStyle.SMOOTH, false, false, tick + 1, 1));
        }
        for (WaveyCapeStyle style : WaveyCapeStyle.values()) {
            WaveyCapeRenderData frame = new WaveyCapeRenderData(cape, style, true, true, 81, 0.25F);
            Mesh mesh = render(frame, 0.1F);
            int quads = style == WaveyCapeStyle.SMOOTH ? PART_COUNT * 4 + 2 : PART_COUNT * 6;
            require(mesh.vertices.size() == quads * 4 && mesh.normals.size() == quads * 4, "missing cape faces");
            mesh.checkNormals();
            WaveyCapeRenderData next = new WaveyCapeRenderData(cape, style, true, true, 81, 0.26F);
            require(!mesh.vertices.equals(render(next, 0.1F).vertices), "fractional wind phase lost");
            cape.step(new WaveyCapeSimulation.TickInput(2, 1, 0, 25, false, 0));
            require(mesh.vertices.equals(render(frame, 0.1F).vertices), "deferred geometry read live simulation");
        }
        System.out.println("WaveyCapeCheck passed.");
    }

    private static void checkLinks(WaveyCapeRenderData frame) {
        Vector3f previous = null;
        for (int i = 1; i < PART_COUNT; i++) {
            Vector3f link = new Vector3f(frame.lerpX(i, 1) - frame.lerpX(i - 1, 1),
                    frame.lerpY(i, 1) - frame.lerpY(i - 1, 1), frame.lerpZ(i, 1) - frame.lerpZ(i - 1, 1));
            require(Math.abs(link.length() - 1) < 0.0001F, "link length at " + i);
            if (previous != null) {
                require(previous.dot(link) >= Math.cos(Math.toRadians(20.01)), "bend at " + i);
            }
            previous = link;
        }
    }

    private static Mesh render(WaveyCapeRenderData frame, float scale) {
        PoseStack pose = new PoseStack();
        pose.scale(scale, scale, scale);
        PoseStack.Pose initial = pose.last();
        Mesh mesh = new Mesh();
        WaveyCapeRenderer.render(pose, mesh, 0, frame);
        require(pose.last() == initial, "unbalanced pose stack");
        return mesh;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Mesh implements VertexConsumer {
        final List<Vector3f> vertices = new ArrayList<>();
        final List<Vector3f> normals = new ArrayList<>();

        void checkNormals() {
            for (int i = 0; i < vertices.size(); i += 4) {
                Vector3f origin = vertices.get(i);
                Vector3f face = new Vector3f(vertices.get(i + 1)).sub(origin)
                        .cross(new Vector3f(vertices.get(i + 3)).sub(origin)).normalize();
                for (int j = i; j < i + 4; j++) {
                    Vector3f n = normals.get(j);
                    require(Math.abs(n.length() - 1) < 0.001F, "invalid normal at " + j);
                    require(face.dot(n) > 0.8F, "normal disagrees with winding at " + j);
                }
            }
        }

        public VertexConsumer addVertex(float x, float y, float z) {
            vertices.add(new Vector3f(x, y, z));
            return this;
        }
        public VertexConsumer setNormal(float x, float y, float z) {
            normals.add(new Vector3f(x, y, z));
            return this;
        }
        public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        public VertexConsumer setColor(int color) { return this; }
        public VertexConsumer setUv(float u, float v) { return this; }
        public VertexConsumer setUv1(int u, int v) { return this; }
        public VertexConsumer setUv2(int u, int v) { return this; }
        public VertexConsumer setLineWidth(float width) { return this; }
    }
}
