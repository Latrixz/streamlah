package android.graphics;

/** Colours around a centre: drawn as its first colour, as Java2D has no sweep. */
public class SweepGradient extends Shader {
    final float cx, cy;
    final int[] colors;

    public SweepGradient(float cx, float cy, int[] colors, float[] positions) {
        this.cx = cx; this.cy = cy;
        this.colors = colors.clone();
    }

    public SweepGradient(float cx, float cy, int color0, int color1) {
        this(cx, cy, new int[]{color0, color1}, null);
    }
}
