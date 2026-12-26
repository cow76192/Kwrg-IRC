package me.cookie.kwrg.render.cape;

import net.minecraft.util.Mth;

public final class WaveyCapeRenderData {

    private final float[] prevX;
    private final float[] prevY;
    private final float[] prevZ;
    private final float[] currentX;
    private final float[] currentY;
    private final float[] currentZ;
    private final WaveyCapeStyle style;
    private final boolean waves;
    private final boolean underwater;
    private final long previousWindTimeMs;
    private final long windTimeMs;

    public WaveyCapeRenderData(WaveyCapeSimulation simulation, WaveyCapeStyle style, boolean waves, boolean underwater, long previousWindTimeMs, long windTimeMs) {
        int count = WaveyCapeSimulation.PART_COUNT;
        this.prevX = new float[count];
        this.prevY = new float[count];
        this.prevZ = new float[count];
        this.currentX = new float[count];
        this.currentY = new float[count];
        this.currentZ = new float[count];
        simulation.copyFrame(prevX, prevY, prevZ, currentX, currentY, currentZ);
        this.style = style;
        this.waves = waves;
        this.underwater = underwater;
        this.previousWindTimeMs = previousWindTimeMs;
        this.windTimeMs = windTimeMs;
    }

    public float lerpX(int part, float delta) {
        return Mth.lerp(delta, prevX[part], currentX[part]);
    }

    public float lerpY(int part, float delta) {
        return Mth.lerp(delta, prevY[part], currentY[part]);
    }

    public float lerpZ(int part, float delta) {
        return Mth.lerp(delta, prevZ[part], currentZ[part]);
    }

    public WaveyCapeStyle style() {
        return style;
    }

    public boolean waves() {
        return waves;
    }

    public boolean underwater() {
        return underwater;
    }

    public double windTimeMs(float partialTick) {
        return Mth.lerp(Mth.clamp(partialTick, 0.0F, 1.0F), (double) previousWindTimeMs, (double) windTimeMs);
    }
}
