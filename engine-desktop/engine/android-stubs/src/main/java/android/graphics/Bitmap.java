package android.graphics;

import java.io.OutputStream;

/**
 * A bitmap's pixels, ARGB and not premultiplied, as Android's getPixels gives them. Drawn into and saved through Java2D
 * (Mac, Windows, Linux); an iPhone's Java has no Java2D, so there it is kept but neither drawn into nor saved.
 * Extensions draw their own posters so (Eclipsia's LiveSports).
 */
public final class Bitmap {
    public static final int DENSITY_NONE = 0;

    public enum Config { ALPHA_8, RGB_565, ARGB_4444, ARGB_8888, RGBA_F16, HARDWARE, RGBA_1010102 }

    public enum CompressFormat { JPEG, PNG, WEBP, WEBP_LOSSY, WEBP_LOSSLESS }

    final int width;
    final int height;
    final int[] pixels;
    private final Config config;
    private boolean recycled;
    private boolean mutable = true;
    private int density = 160;
    /** Java2D's picture over the same pixels, made when first drawn into or with. */
    Object image;

    Bitmap(int width, int height, Config config, int[] pixels) {
        this.width = width;
        this.height = height;
        this.config = config == null ? Config.ARGB_8888 : config;
        this.pixels = pixels;
    }

    private static Bitmap blank(int width, int height, Config config) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("width and height must be > 0");
        return new Bitmap(width, height, config, new int[width * height]);
    }

    public static Bitmap createBitmap(int width, int height, Config config) { return blank(width, height, config); }
    public static Bitmap createBitmap(int width, int height, Config config, boolean hasAlpha) { return blank(width, height, config); }

    public static Bitmap createBitmap(int[] colors, int width, int height, Config config) {
        return createBitmap(colors, 0, width, width, height, config);
    }

    public static Bitmap createBitmap(int[] colors, int offset, int stride, int width, int height, Config config) {
        Bitmap b = blank(width, height, config);
        for (int y = 0; y < height; y++) System.arraycopy(colors, offset + y * stride, b.pixels, y * width, width);
        b.mutable = false;
        return b;
    }

    public static Bitmap createBitmap(Bitmap src) { return createBitmap(src, 0, 0, src.width, src.height); }

    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height) {
        Bitmap b = blank(width, height, source.config);
        source.getPixels(b.pixels, 0, width, x, y, width, height);
        b.mutable = false;
        return b;
    }

    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height, Matrix m, boolean filter) {
        if (m == null || m.isIdentity()) return createBitmap(source, x, y, width, height);
        RectF bounds = new RectF(0, 0, width, height);
        m.mapRect(bounds);
        Bitmap out = blank(Math.max(1, Math.round(bounds.width())), Math.max(1, Math.round(bounds.height())), source.config);
        Matrix place = new Matrix(m);
        place.postTranslate(-bounds.left, -bounds.top);
        Canvas c = new Canvas(out);
        c.concat(place);
        c.drawBitmap(source, new Rect(x, y, x + width, y + height), new RectF(0, 0, width, height), filter ? new Paint(Paint.FILTER_BITMAP_FLAG) : null);
        return out;
    }

    public static Bitmap createScaledBitmap(Bitmap src, int dstWidth, int dstHeight, boolean filter) {
        if (src.width == dstWidth && src.height == dstHeight) return src;
        Bitmap out = blank(dstWidth, dstHeight, src.config);
        new Canvas(out).drawBitmap(src, null, new RectF(0, 0, dstWidth, dstHeight), filter ? new Paint(Paint.FILTER_BITMAP_FLAG) : null);
        return out;
    }

    public Bitmap copy(Config config, boolean isMutable) {
        Bitmap b = new Bitmap(width, height, config, pixels.clone());
        b.mutable = isMutable;
        return b;
    }

    public final int getWidth() { return width; }
    public final int getHeight() { return height; }
    public final Config getConfig() { return config; }
    public final boolean isMutable() { return mutable; }
    public final boolean isRecycled() { return recycled; }
    public void recycle() { recycled = true; }
    public final int getRowBytes() { return width * 4; }
    public final int getByteCount() { return width * height * 4; }
    public final int getAllocationByteCount() { return getByteCount(); }
    public final boolean hasAlpha() { return config != Config.RGB_565; }
    public void setHasAlpha(boolean hasAlpha) {}
    public int getDensity() { return density; }
    public void setDensity(int density) { this.density = density; }
    public int getScaledWidth(int targetDensity) { return density == 0 ? width : (width * targetDensity + density / 2) / density; }
    public int getScaledHeight(int targetDensity) { return density == 0 ? height : (height * targetDensity + density / 2) / density; }
    public void prepareToDraw() {}
    public int getGenerationId() { return System.identityHashCode(pixels); }

    public int getPixel(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) throw new IllegalArgumentException("x and y must be within the bitmap");
        return pixels[y * width + x];
    }

    public void setPixel(int x, int y, int color) {
        if (x < 0 || y < 0 || x >= width || y >= height) throw new IllegalArgumentException("x and y must be within the bitmap");
        pixels[y * width + x] = color;
    }

    public void getPixels(int[] out, int offset, int stride, int x, int y, int w, int h) {
        for (int row = 0; row < h; row++) System.arraycopy(pixels, (y + row) * width + x, out, offset + row * stride, w);
    }

    public void setPixels(int[] in, int offset, int stride, int x, int y, int w, int h) {
        for (int row = 0; row < h; row++) System.arraycopy(in, offset + row * stride, pixels, (y + row) * width + x, w);
    }

    public void eraseColor(int c) { java.util.Arrays.fill(pixels, c); }

    public boolean sameAs(Bitmap other) {
        return other != null && other.width == width && other.height == height && java.util.Arrays.equals(other.pixels, pixels);
    }

    /** JPEG or PNG; WebP is saved as PNG, which whoever reads it tells by its bytes. False where there is no Java2D. */
    public boolean compress(CompressFormat format, int quality, OutputStream stream) {
        try {
            return Java2D.compress(this, format, quality, stream);
        } catch (LinkageError noJava2D) {
            return false;
        }
    }
}
