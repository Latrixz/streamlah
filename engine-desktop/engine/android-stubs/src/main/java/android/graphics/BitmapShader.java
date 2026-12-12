package android.graphics;

/** A bitmap as a paint's fill, as Android's: placed by the shader's matrix, beyond it by its tile modes. */
public class BitmapShader extends Shader {
    final Bitmap bitmap;
    final TileMode tileX, tileY;

    public BitmapShader(Bitmap bitmap, TileMode tileX, TileMode tileY) {
        this.bitmap = bitmap;
        this.tileX = tileX;
        this.tileY = tileY;
    }
}
