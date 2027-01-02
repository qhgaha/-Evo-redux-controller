package com.evo.mapper;

/** Pure stick math: centre offset, radial dead zone, time-based smoothing. */
public final class Stick {
    public static float[] shape(float x, float y, float cx, float cy, float dz) {
        x -= cx; y -= cy;
        float m = (float) Math.hypot(x, y);
        if (m <= dz) return new float[]{0, 0};
        float k = Math.min(1f, (m - dz) / (1f - dz)) / m;
        return new float[]{x * k, y * k};
    }
    /** smooth: 0..1 means a 0..100 ms time constant. Release is immediate. */
    public static float smooth(float now, float target, float dtMs, float smooth) {
        if (target == 0f || smooth <= 0f) return target;
        return now + (target - now) * (float) (1 - Math.exp(-dtMs / (smooth * 100f)));
    }
}
