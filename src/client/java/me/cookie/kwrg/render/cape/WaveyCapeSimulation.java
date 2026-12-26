package me.cookie.kwrg.render.cape;

public final class WaveyCapeSimulation {

    public static final int PART_COUNT = 16;

    public record TickInput(float moveX, float moveY, float moveZ, float gravity, boolean sneaking, float swimRotation) {
    }
    private static final int ITERATIONS = 3;
    private static final float FIXED_DELTA_SECONDS = 0.05F;
    private static final float MAX_BEND_COS = (float) Math.cos(Math.toRadians(20.0));
    private static final float MAX_BEND_SIN = (float) Math.sin(Math.toRadians(20.0));
    private static final int MAX_SELF_CLIP_RUNS = 32;

    private final Point[] points = new Point[PART_COUNT];
    private boolean sneaking;

    public WaveyCapeSimulation() {
        for (int i = 0; i < PART_COUNT; i++) {
            Point point = new Point();
            point.prevY = point.y = -i;
            point.locked = i == 0;
            points[i] = point;
        }
    }

    public void step(TickInput input) {
        this.sneaking = input.sneaking();
        float moveX = input.moveX();
        float moveY = input.moveY();
        float moveZ = input.moveZ();
        double angle = Math.toRadians(input.swimRotation());
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);
        // Positive X points into the torso. At full swim the back supports the cape.
        float vertical = moveY + input.gravity() * FIXED_DELTA_SECONDS;
        // Keep the anchor at the origin instead of accumulating world motion in floats.
        movePoints(sin * vertical - cos * moveX, -cos * vertical - sin * moveX, -moveZ);
        preventClipping();
        preventSelfClipping();
        applyMotion();
        preventSelfClipping();
        // Collision separation may have pushed the shoulder link through the back.
        preventClipping();
        constrainSegments();
    }

    public boolean isSneaking() {
        return sneaking;
    }

    public void copyFrame(float[] prevX, float[] prevY, float[] prevZ, float[] currentX, float[] currentY, float[] currentZ) {
        for (int i = 0; i < PART_COUNT; i++) {
            Point point = points[i];
            prevX[i] = point.prevX;
            prevY[i] = point.prevY;
            prevZ[i] = point.prevZ;
            currentX[i] = point.x;
            currentY[i] = point.y;
            currentZ[i] = point.z;
        }
    }

    private void movePoints(float stepX, float stepY, float stepZ) {
        for (int i = 1; i < PART_COUNT; i++) {
            Point point = points[i];
            point.prevX = point.x;
            point.prevY = point.y;
            point.prevZ = point.z;
            point.x += stepX;
            point.y += stepY;
            point.z += stepZ;
        }
    }

    private void preventClipping() {
        Point anchor = points[0];
        for (int i = 1; i < PART_COUNT; i++) {
            Point point = points[i];
            if (point.x - anchor.x > 0.0F) {
                point.x = anchor.x;
            }
            float relative = (float) i / PART_COUNT;
            float maxZ = relative * relative * 5.0F;
            float z = anchor.z - point.z;
            if (z > maxZ) {
                point.z = anchor.z - maxZ;
            }
            if (z < -maxZ) {
                point.z = anchor.z + maxZ;
            }
        }
    }

    private void preventSelfClipping() {
        boolean clipped;
        int runs = 0;
        do {
            clipped = false;
            for (int a = 0; a < PART_COUNT; a++) {
                for (int b = a + 1; b < PART_COUNT; b++) {
                    Point first = points[a];
                    Point second = points[b];
                    float dx = first.x - second.x;
                    float dy = first.y - second.y;
                    float dz = first.z - second.z;
                    float distanceSq = dx * dx + dy * dy + dz * dz;
                    if (distanceSq < 0.99F) {
                        clipped = true;
                        runs++;
                        float length = (float) Math.sqrt(distanceSq);
                        float nx = 0.0F;
                        float ny = 0.0F;
                        float nz = 0.0F;
                        if (length >= 1.0E-4F) {
                            nx = dx / length;
                            ny = dy / length;
                            nz = dz / length;
                        }
                        float centerX = (first.x + second.x) * 0.5F;
                        float centerY = (first.y + second.y) * 0.5F;
                        float centerZ = (first.z + second.z) * 0.5F;
                        if (!first.locked) {
                            first.x = centerX + nx * 0.5F;
                            first.y = centerY + ny * 0.5F;
                            first.z = centerZ + nz * 0.5F;
                        }
                        if (!second.locked) {
                            second.x = centerX - nx * 0.5F;
                            second.y = centerY - ny * 0.5F;
                            second.z = centerZ - nz * 0.5F;
                        }
                    }
                }
            }
        } while (clipped && runs < MAX_SELF_CLIP_RUNS);
    }

    private void applyMotion() {
        for (int iteration = 0; iteration < ITERATIONS; iteration++) {
            for (int i = PART_COUNT - 2; i >= 0; i--) {
                Point first = points[i];
                Point second = points[i + 1];
                float centerX = (first.x + second.x) * 0.5F;
                float centerY = (first.y + second.y) * 0.5F;
                float centerZ = (first.z + second.z) * 0.5F;
                float dx = first.x - second.x;
                float dy = first.y - second.y;
                float dz = first.z - second.z;
                float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                float nx = 0.0F;
                float ny = 0.0F;
                float nz = 0.0F;
                if (length >= 1.0E-4F) {
                    nx = dx / length;
                    ny = dy / length;
                    nz = dz / length;
                }
                if (!first.locked) {
                    first.x = centerX + nx * 0.5F;
                    first.y = centerY + ny * 0.5F;
                    first.z = centerZ + nz * 0.5F;
                }
                if (!second.locked) {
                    second.x = centerX - nx * 0.5F;
                    second.y = centerY - ny * 0.5F;
                    second.z = centerZ - nz * 0.5F;
                }
            }
        }
    }

    // Finalize links from the anchor down so that correcting length cannot undo the bend limit.
    private void constrainSegments() {
        float prevX = 0.0F, prevY = -1.0F, prevZ = 0.0F;
        for (int i = 0; i < PART_COUNT - 1; i++) {
            Point first = points[i];
            Point second = points[i + 1];
            float dx = second.x - first.x;
            float dy = second.y - first.y;
            float dz = second.z - first.z;
            if (i == 0 && dy >= 0.0F) {
                // A sudden drop can flip the attachment straight up through the player's head.
                dx = -1.0F;
                dy = 0.0F;
            }
            float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (length < 1.0E-5F) {
                dx = prevX;
                dy = prevY;
                dz = prevZ;
            } else {
                dx /= length;
                dy /= length;
                dz /= length;
            }
            float dot = prevX * dx + prevY * dy + prevZ * dz;
            if (i > 0 && dot < MAX_BEND_COS) {
                // Preserve the plane of the turn, including lateral motion.
                float tx = dx - dot * prevX;
                float ty = dy - dot * prevY;
                float tz = dz - dot * prevZ;
                float tangent = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (tangent > 1.0E-5F) {
                    float scale = MAX_BEND_SIN / tangent;
                    dx = prevX * MAX_BEND_COS + tx * scale;
                    dy = prevY * MAX_BEND_COS + ty * scale;
                    dz = prevZ * MAX_BEND_COS + tz * scale;
                    // Near a reversal the tangent is tiny. Don't propagate its rounding error.
                    float norm = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                    dx /= norm;
                    dy /= norm;
                    dz /= norm;
                } else {
                    dx = prevX;
                    dy = prevY;
                    dz = prevZ;
                }
            }
            second.x = first.x + dx;
            second.y = first.y + dy;
            second.z = first.z + dz;
            prevX = dx;
            prevY = dy;
            prevZ = dz;
        }
    }

    private static final class Point {
        private float x;
        private float y;
        private float z;
        private float prevX;
        private float prevY;
        private float prevZ;
        private boolean locked;
    }
}
