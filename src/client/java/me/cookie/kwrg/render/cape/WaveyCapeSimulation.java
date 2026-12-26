package me.cookie.kwrg.render.cape;

public final class WaveyCapeSimulation {

    public static final int PART_COUNT = 16;

    public record TickInput(float moveX, float moveY, float moveZ, float gravity, boolean sneaking, float swimRotation) {
    }
    private static final int ITERATIONS = 3;
    private static final float FIXED_DELTA_SECONDS = 0.05F;
    private static final float MAX_BEND = 20.0F;
    private static final int MAX_SELF_CLIP_RUNS = 32;

    private final Point[] points = new Point[PART_COUNT];
    private float gravity;
    private float gravityX;
    private float gravityY = -1.0F;
    private boolean sneaking;

    public WaveyCapeSimulation() {
        for (int i = 0; i < PART_COUNT; i++) {
            Point point = new Point();
            point.x = -i;
            point.y = -i;
            point.locked = i == 0;
            points[i] = point;
        }
    }

    public void step(TickInput input) {
        this.gravity = input.gravity();
        this.sneaking = input.sneaking();
        float moveX = input.moveX();
        float moveY = input.moveY();
        float moveZ = input.moveZ();
        float gx = 0.0F;
        float gy = -1.0F;
        float swimRotation = input.swimRotation();
        if (swimRotation != 0.0F) {
            float[] rotatedGravity = rotateDegrees(gx, gy, swimRotation);
            gx = rotatedGravity[0];
            gy = rotatedGravity[1];
            float[] rotatedMove = rotateDegrees(moveX, moveY, swimRotation);
            moveX = rotatedMove[0];
            moveY = rotatedMove[1];
        }
        this.gravityX = gx;
        this.gravityY = gy;
        applyMovement(moveX, moveY, moveZ);
        simulate();
    }

    public void applyMovement(float moveX, float moveY, float moveZ) {
        Point anchor = points[0];
        anchor.prevX = anchor.x;
        anchor.prevY = anchor.y;
        anchor.prevZ = anchor.z;
        anchor.x += moveX;
        anchor.y += moveY;
        anchor.z += moveZ;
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

    private void simulate() {
        applyGravity();
        preventClipping();
        preventSelfClipping();
        applyMotion();
        preventSelfClipping();
        preventHardBends();
        limitLength();
    }

    private void applyGravity() {
        float stepX = gravityX * gravity * FIXED_DELTA_SECONDS;
        float stepY = gravityY * gravity * FIXED_DELTA_SECONDS;
        for (int i = 1; i < PART_COUNT; i++) {
            Point point = points[i];
            point.prevX = point.x;
            point.prevY = point.y;
            point.prevZ = point.z;
            point.x += stepX;
            point.y += stepY;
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

    private void preventHardBends() {
        for (int i = 1; i < PART_COUNT - 2; i++) {
            double angle = angle(points[i], points[i - 1], points[i + 1]);
            if (angle < -MAX_BEND) {
                replaceNext(points[i + 1], points[i], points[i - 1], -MAX_BEND * 2.0F);
            }
            if (angle > MAX_BEND) {
                replaceNext(points[i + 1], points[i], points[i - 1], MAX_BEND * 2.0F);
            }
        }
    }

    private void limitLength() {
        for (int i = 0; i < PART_COUNT - 1; i++) {
            Point first = points[i];
            Point second = points[i + 1];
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
            if (!second.locked) {
                second.x = first.x - nx;
                second.y = first.y - ny;
                second.z = first.z - nz;
            }
        }
    }

    private static double angle(Point a, Point b, Point c) {
        float abx = b.x - a.x;
        float aby = b.y - a.y;
        float cbx = b.x - c.x;
        float cby = b.y - c.y;
        float dot = abx * cbx + aby * cby;
        float cross = abx * cby - aby * cbx;
        return Math.atan2(cross, dot) * 180.0 / Math.PI;
    }

    private static void replaceNext(Point next, Point middle, Point previous, float targetDegrees) {
        float dx = middle.x - previous.x;
        float dy = middle.y - previous.y;
        float radians = (float) Math.toRadians(targetDegrees);
        float cosine = (float) Math.cos(radians);
        float sine = (float) Math.sin(radians);
        next.x = cosine * dx - sine * dy + middle.x;
        next.y = sine * dx + cosine * dy + middle.y;
        next.z = middle.z - previous.z + middle.z;
    }

    private static float[] rotateDegrees(float x, float y, float degrees) {
        float radians = (float) Math.toRadians(degrees);
        float cosine = (float) Math.cos(radians);
        float sine = (float) Math.sin(radians);
        return new float[]{cosine * x - sine * y, sine * x + cosine * y};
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
