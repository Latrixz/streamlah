package android.graphics;

/** What a paint fills with in place of its colour: one of the gradients or a bitmap, placed by its own matrix. */
public class Shader {
    public enum TileMode { CLAMP, REPEAT, MIRROR, DECAL }

    final Matrix local = new Matrix();

    public Shader() {}

    public boolean getLocalMatrix(Matrix localM) {
        localM.set(local);
        return !local.isIdentity();
    }

    public void setLocalMatrix(Matrix localM) {
        local.set(localM);
    }
}
