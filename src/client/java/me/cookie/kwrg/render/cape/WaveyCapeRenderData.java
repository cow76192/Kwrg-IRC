package me.cookie.kwrg.render.cape;

public final class WaveyCapeRenderData {

    private final float[] x = new float[WaveyCapeSimulation.POINT_COUNT];
    private final float[] y = new float[WaveyCapeSimulation.POINT_COUNT];
    private final float[] z = new float[WaveyCapeSimulation.POINT_COUNT];
    private final WaveyCapeStyle style;
    private final boolean waves;
    private final boolean underwater;
    private final double windTimeMs;

    public WaveyCapeRenderData(WaveyCapeSimulation simulation, WaveyCapeStyle style, boolean waves, boolean underwater, long windTicks, float partialTick) {
        float delta = Math.clamp(partialTick, 0.0F, 1.0F);
        simulation.copyFrame(delta, x, y, z);
        this.style = style;
        this.waves = waves;
        this.underwater = underwater;
        this.windTimeMs = (windTicks - 1.0 + delta) * 50.0;
    }

    public float x(int point) {
        return x[point];
    }

    public float y(int point) {
        return y[point];
    }

    public float z(int point) {
        return z[point];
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

    public double windTimeMs() {
        return windTimeMs;
    }
}
