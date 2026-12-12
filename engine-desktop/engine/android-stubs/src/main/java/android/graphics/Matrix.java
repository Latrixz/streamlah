package android.graphics;

/** A 2D affine matrix (Android's 3x3, its last row 0 0 1): what shaders and drawn bitmaps are placed by. */
public class Matrix {
    public static final int MSCALE_X = 0;
    public static final int MSKEW_X = 1;
    public static final int MTRANS_X = 2;
    public static final int MSKEW_Y = 3;
    public static final int MSCALE_Y = 4;
    public static final int MTRANS_Y = 5;
    public static final int MPERSP_0 = 6;
    public static final int MPERSP_1 = 7;
    public static final int MPERSP_2 = 8;

    // x' = a*x + b*y + c, y' = d*x + e*y + f
    float a = 1, b, c, d, e = 1, f;

    public Matrix() {}

    public Matrix(Matrix src) {
        if (src != null) set(src);
    }

    public void set(Matrix src) {
        if (src == null) { reset(); return; }
        a = src.a; b = src.b; c = src.c; d = src.d; e = src.e; f = src.f;
    }

    public void reset() { a = 1; b = 0; c = 0; d = 0; e = 1; f = 0; }
    public boolean isIdentity() { return a == 1 && b == 0 && c == 0 && d == 0 && e == 1 && f == 0; }

    private void setTo(float na, float nb, float nc, float nd, float ne, float nf) { a = na; b = nb; c = nc; d = nd; e = ne; f = nf; }

    /** this = m * this (applied after). */
    private void post(float ma, float mb, float mc, float md, float me, float mf) {
        setTo(ma * a + mb * d, ma * b + mb * e, ma * c + mb * f + mc, md * a + me * d, md * b + me * e, md * c + me * f + mf);
    }

    /** this = this * m (applied before). */
    private void pre(float ma, float mb, float mc, float md, float me, float mf) {
        setTo(a * ma + b * md, a * mb + b * me, a * mc + b * mf + c, d * ma + e * md, d * mb + e * me, d * mc + e * mf + f);
    }

    public void setTranslate(float dx, float dy) { setTo(1, 0, dx, 0, 1, dy); }
    public void setScale(float sx, float sy) { setTo(sx, 0, 0, 0, sy, 0); }
    public void setScale(float sx, float sy, float px, float py) { setTo(sx, 0, px - sx * px, 0, sy, py - sy * py); }

    public void setRotate(float degrees) {
        double r = Math.toRadians(degrees);
        float cos = (float) Math.cos(r), sin = (float) Math.sin(r);
        setTo(cos, -sin, 0, sin, cos, 0);
    }

    public void setRotate(float degrees, float px, float py) { setRotate(degrees); pre(1, 0, -px, 0, 1, -py); post(1, 0, px, 0, 1, py); }
    public boolean postTranslate(float dx, float dy) { post(1, 0, dx, 0, 1, dy); return true; }
    public boolean preTranslate(float dx, float dy) { pre(1, 0, dx, 0, 1, dy); return true; }
    public boolean postScale(float sx, float sy) { post(sx, 0, 0, 0, sy, 0); return true; }
    public boolean preScale(float sx, float sy) { pre(sx, 0, 0, 0, sy, 0); return true; }
    public boolean postScale(float sx, float sy, float px, float py) { post(sx, 0, px - sx * px, 0, sy, py - sy * py); return true; }
    public boolean preScale(float sx, float sy, float px, float py) { pre(sx, 0, px - sx * px, 0, sy, py - sy * py); return true; }

    public boolean postRotate(float degrees) { Matrix m = new Matrix(); m.setRotate(degrees); return postConcat(m); }
    public boolean postRotate(float degrees, float px, float py) { Matrix m = new Matrix(); m.setRotate(degrees, px, py); return postConcat(m); }
    public boolean preRotate(float degrees) { Matrix m = new Matrix(); m.setRotate(degrees); return preConcat(m); }
    public boolean preRotate(float degrees, float px, float py) { Matrix m = new Matrix(); m.setRotate(degrees, px, py); return preConcat(m); }
    public boolean postConcat(Matrix m) { post(m.a, m.b, m.c, m.d, m.e, m.f); return true; }
    public boolean preConcat(Matrix m) { pre(m.a, m.b, m.c, m.d, m.e, m.f); return true; }

    public boolean setConcat(Matrix m1, Matrix m2) {
        Matrix out = new Matrix(m1);
        out.preConcat(m2);
        set(out);
        return true;
    }

    public boolean invert(Matrix inverse) {
        float det = a * e - b * d;
        if (det == 0) return false;
        float ia = e / det, ib = -b / det, id = -d / det, ie = a / det;
        inverse.setTo(ia, ib, -(ia * c + ib * f), id, ie, -(id * c + ie * f));
        return true;
    }

    public void mapPoints(float[] pts) { mapPoints(pts, 0, pts, 0, pts.length / 2); }

    public void mapPoints(float[] dst, float[] src) { mapPoints(dst, 0, src, 0, src.length / 2); }

    public void mapPoints(float[] dst, int dstIndex, float[] src, int srcIndex, int pointCount) {
        for (int i = 0; i < pointCount; i++) {
            float x = src[srcIndex + 2 * i], y = src[srcIndex + 2 * i + 1];
            dst[dstIndex + 2 * i] = a * x + b * y + c;
            dst[dstIndex + 2 * i + 1] = d * x + e * y + f;
        }
    }

    public boolean mapRect(RectF dst, RectF src) {
        float[] p = {src.left, src.top, src.right, src.top, src.left, src.bottom, src.right, src.bottom};
        mapPoints(p);
        dst.set(Math.min(Math.min(p[0], p[2]), Math.min(p[4], p[6])), Math.min(Math.min(p[1], p[3]), Math.min(p[5], p[7])),
                Math.max(Math.max(p[0], p[2]), Math.max(p[4], p[6])), Math.max(Math.max(p[1], p[3]), Math.max(p[5], p[7])));
        return b == 0 && d == 0;
    }

    public boolean mapRect(RectF rect) { return mapRect(rect, rect); }

    public void getValues(float[] values) {
        values[0] = a; values[1] = b; values[2] = c; values[3] = d; values[4] = e; values[5] = f;
        values[6] = 0; values[7] = 0; values[8] = 1;
    }

    public void setValues(float[] values) { setTo(values[0], values[1], values[2], values[3], values[4], values[5]); }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Matrix)) return false;
        Matrix m = (Matrix) o;
        return a == m.a && b == m.b && c == m.c && d == m.d && e == m.e && f == m.f;
    }

    @Override public int hashCode() { return java.util.Arrays.hashCode(new float[]{a, b, c, d, e, f}); }
}
