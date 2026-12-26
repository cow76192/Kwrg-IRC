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
        checkLongRun();
        checkMovingHinges();
        WaveyCapeSimulation cape = new WaveyCapeSimulation();
        for (int tick = 0; tick < 80; tick++) {
            float swim = Math.clamp((tick - 30) * 10, 0, 90);
            cape.step(new WaveyCapeSimulation.TickInput(tick < 10 ? 0 : 1, 0,
                    tick >= 50 ? (float) Math.sin(tick) : 0, 25, false, swim));
            checkLinks(new WaveyCapeRenderData(cape, WaveyCapeStyle.SMOOTH, false, false, tick + 1, 1));
        }
        for (WaveyCapeStyle style : WaveyCapeStyle.values()) {
            checkWindAndEndCaps(style);
            WaveyCapeRenderData frame = new WaveyCapeRenderData(cape, style, true, true, 81, 0.25F);
            Mesh mesh = render(frame, 0.1F);
            int quads = style == WaveyCapeStyle.SMOOTH ? PART_COUNT * 4 + 2 : PART_COUNT * 6;
            require(mesh.vertices.size() == quads * 4 && mesh.normals.size() == quads * 4, "missing cape faces");
            mesh.checkNormals();
            Mesh outline = render(frame, 0.1F, 0xFF48A1CE);
            require(mesh.vertices.equals(outline.vertices), "glowing outline differs from cape");
            cape.step(new WaveyCapeSimulation.TickInput(2, 1, 0, 25, false, 0));
            require(mesh.vertices.equals(render(frame, 0.1F).vertices), "deferred geometry read live simulation");
        }
        System.out.println("WaveyCapeCheck passed.");
    }

    private static void checkLongRun() {
        WaveyCapeSimulation cape = new WaveyCapeSimulation();
        for (int tick = 0; tick < 24_000; tick++) {
            float forward = (float) Math.cos(tick * 0.043) * 0.65F + 0.35F;
            float vertical = tick % 40 < 12 ? (5.4F - tick % 40) * 0.42F : 0;
            float sideways = (float) Math.sin(tick * 0.05) * 0.45F;
            cape.step(new WaveyCapeSimulation.TickInput(forward, vertical, sideways, 25, false, 0));
            WaveyCapeRenderData frame = new WaveyCapeRenderData(cape, WaveyCapeStyle.SMOOTH, false, false, tick + 1, 1);
            require(frame.x(0) == 0 && frame.y(0) == 0 && frame.z(0) == 0, "anchor drift");
            require(frame.y(1) <= 0 && frame.x(1) <= 0, "shoulder folded into player");
            checkLinks(frame);
        }
    }

    private static void checkMovingHinges() {
        WaveyCapeSimulation cape = new WaveyCapeSimulation();
        for (int i = 0; i < 32; i++) {
            if (i >= 12) {
                cape.step(new WaveyCapeSimulation.TickInput(0.7F, 0, 0.5F, 25, false, 0));
            }
            Mesh mesh = render(new WaveyCapeRenderData(cape, WaveyCapeStyle.BLOCKY, true, false, i + 1, 0.8F), 1);
            for (int part = 1; part < PART_COUNT; part++) {
                // Each block emits upper and lower caps before its four vertical faces.
                int start = part * 24;
                int previousEnd = start - 24 + 4;
                for (int edge = 0; edge < 2; edge++) {
                    Vector3f end = mesh.hinge(previousEnd, edge);
                    require(end.distance(mesh.hinge(start, edge)) < 1.0E-5F, "block seam at " + part);
                }
            }
        }
    }

    private static void checkWindAndEndCaps(WaveyCapeStyle style) {
        WaveyCapeSimulation still = new WaveyCapeSimulation();
        // Both instants lie within the same integer degree of the underwater wind cycle.
        for (boolean wind : new boolean[]{false, true}) {
            Mesh a = render(new WaveyCapeRenderData(still, style, wind, true, 81, 0.25F), 1);
            Mesh b = render(new WaveyCapeRenderData(still, style, wind, true, 81, 0.26F), 1);
            require(a.vertices.equals(b.vertices) == !wind, "wind must be the only source of motion");
            int ends = 0;
            for (int i = 0; i < a.normals.size(); i += 4) {
                if (Math.abs(a.normals.get(i).y) < 0.9F) continue;
                ends++;
                for (int j = i; j < i + 4; j++) {
                    require(a.v.get(j) == 0 || a.v.get(j) == 1.0F / 32, "end cap outside texture row zero");
                }
            }
            require(ends == (style == WaveyCapeStyle.SMOOTH ? 2 : PART_COUNT * 2), "end cap count");
        }
    }

    private static void checkLinks(WaveyCapeRenderData frame) {
        Vector3f previous = null;
        for (int i = 1; i <= PART_COUNT; i++) {
            Vector3f link = new Vector3f(frame.x(i) - frame.x(i - 1),
                    frame.y(i) - frame.y(i - 1), frame.z(i) - frame.z(i - 1));
            require(Math.abs(link.length() - 1) < 0.0001F, "link length at " + i);
            if (previous != null) {
                require(previous.dot(link) >= Math.cos(Math.toRadians(20.01)), "bend at " + i);
            }
            previous = link;
        }
    }

    private static Mesh render(WaveyCapeRenderData frame, float scale) {
        return render(frame, scale, -1);
    }

    private static Mesh render(WaveyCapeRenderData frame, float scale, int color) {
        PoseStack pose = new PoseStack();
        pose.scale(scale, scale, scale);
        PoseStack.Pose initial = pose.last();
        Mesh mesh = new Mesh();
        WaveyCapeRenderer.render(pose, mesh, 0, color, frame);
        require(pose.last() == initial, "unbalanced pose stack");
        require(mesh.colors.size() == mesh.vertices.size() && mesh.colors.stream().allMatch(c -> c == color),
                "wrong cape or outline tint");
        return mesh;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Mesh implements VertexConsumer {
        final List<Vector3f> vertices = new ArrayList<>();
        final List<Vector3f> normals = new ArrayList<>();
        final List<Float> v = new ArrayList<>();
        final List<Integer> colors = new ArrayList<>();

        Vector3f hinge(int cap, int edge) {
            return new Vector3f(vertices.get(cap + edge)).lerp(vertices.get(cap + 3 - edge), 0.5F);
        }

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
        public VertexConsumer setColor(int color) { colors.add(color); return this; }
        public VertexConsumer setUv(float u, float v) { this.v.add(v); return this; }
        public VertexConsumer setUv1(int u, int v) { return this; }
        public VertexConsumer setUv2(int u, int v) { return this; }
        public VertexConsumer setLineWidth(float width) { return this; }
    }
}
