package android.graphics;

/** Colours out from a centre, as Android's. */
public class RadialGradient extends Shader {
    final float cx, cy, radius;
    final int[] colors;
    final float[] positions;
    final TileMode tile;

    public RadialGradient(float centerX, float centerY, float radius, int[] colors, float[] stops, TileMode tileMode) {
        this.cx = centerX; this.cy = centerY; this.radius = radius;
        this.colors = colors.clone();
        this.positions = stops == null ? null : stops.clone();
        this.tile = tileMode;
    }

    public RadialGradient(float centerX, float centerY, float radius, int centerColor, int edgeColor, TileMode tileMode) {
        this(centerX, centerY, radius, new int[]{centerColor, edgeColor}, null, tileMode);
    }
}
