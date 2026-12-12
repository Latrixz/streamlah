package android.graphics;

/**
 * Drawing into a bitmap, through Java2D (Mac, Windows, Linux). Where there is no Java2D (an iPhone) or no bitmap
 * (a view's onDraw, which the engine shows as a tree, not as pictures) nothing is drawn.
 */
public class Canvas {
    public static final int ALL_SAVE_FLAG = 0x1F;

    private Bitmap bitmap;
    /** Java2D's drawing state for the bitmap, made on the first draw; false where there is no Java2D. */
    private Object pen;
    private boolean noJava2D;
    /** Java2D's states saved, one for each save() not yet restored. */
    private final java.util.ArrayDeque<Object> saved = new java.util.ArrayDeque<>();
    private int density = 160;

    public Canvas() {}

    public Canvas(Bitmap bitmap) {
        this.bitmap = bitmap;
    }

    public void setBitmap(Bitmap bitmap) {
        if (pen != null) Java2D.dispose(pen);
        pen = null;
        saved.clear();
        this.bitmap = bitmap;
    }

    public int getWidth() { return bitmap == null ? 0 : bitmap.width; }
    public int getHeight() { return bitmap == null ? 0 : bitmap.height; }
    public int getDensity() { return density; }
    public void setDensity(int density) { this.density = density; }
    public boolean isOpaque() { return false; }
    public boolean isHardwareAccelerated() { return false; }

    /** Java2D's pen for the bitmap, or null where nothing can be drawn. */
    private Object pen() {
        if (bitmap == null || noJava2D) return null;
        if (pen == null) {
            try {
                pen = Java2D.pen(bitmap);
            } catch (LinkageError e) {
                noJava2D = true;
                return null;
            }
        }
        return pen;
    }

    public int save() {
        Object p = pen();
        saved.push(p == null ? Boolean.FALSE : Java2D.state(p));
        return saved.size();
    }

    public int save(int saveFlags) { return save(); }
    public int saveLayer(RectF bounds, Paint paint) { return save(); }
    public int saveLayer(RectF bounds, Paint paint, int saveFlags) { return save(); }
    public int saveLayer(float left, float top, float right, float bottom, Paint paint) { return save(); }
    public int saveLayer(float left, float top, float right, float bottom, Paint paint, int saveFlags) { return save(); }
    public int saveLayerAlpha(RectF bounds, int alpha) { return save(); }
    public int saveLayerAlpha(float left, float top, float right, float bottom, int alpha) { return save(); }

    public void restore() {
        if (saved.isEmpty()) throw new IllegalStateException("Underflow in restore - more restores than saves");
        Object state = saved.pop();
        Object p = pen();
        if (p != null && state != Boolean.FALSE) Java2D.restore(p, state);
    }

    public int getSaveCount() { return saved.size() + 1; }

    public void restoreToCount(int saveCount) {
        while (saved.size() + 1 > Math.max(1, saveCount)) restore();
    }

    public void translate(float dx, float dy) { Object p = pen(); if (p != null) Java2D.translate(p, dx, dy); }
    public void scale(float sx, float sy) { Object p = pen(); if (p != null) Java2D.scale(p, sx, sy); }

    public final void scale(float sx, float sy, float px, float py) {
        translate(px, py);
        scale(sx, sy);
        translate(-px, -py);
    }

    public void rotate(float degrees) { Object p = pen(); if (p != null) Java2D.rotate(p, degrees); }

    public final void rotate(float degrees, float px, float py) {
        translate(px, py);
        rotate(degrees);
        translate(-px, -py);
    }

    public void skew(float sx, float sy) { Object p = pen(); if (p != null) Java2D.skew(p, sx, sy); }
    public void concat(Matrix matrix) { Object p = pen(); if (p != null && matrix != null) Java2D.concat(p, matrix); }

    public boolean clipRect(float left, float top, float right, float bottom) {
        Object p = pen();
        if (p != null) Java2D.clipRect(p, left, top, right, bottom);
        return right > left && bottom > top;
    }

    public boolean clipRect(RectF rect) { return clipRect(rect.left, rect.top, rect.right, rect.bottom); }
    public boolean clipRect(Rect rect) { return clipRect(rect.left, rect.top, rect.right, rect.bottom); }
    public boolean clipRect(int left, int top, int right, int bottom) { return clipRect((float) left, top, right, bottom); }

    public boolean clipPath(Path path) {
        Object p = pen();
        if (p != null) Java2D.clipPath(p, path);
        return !path.isEmpty();
    }

    public void drawColor(int color) { Object p = pen(); if (p != null) Java2D.fillAll(p, color); }
    public void drawRGB(int r, int g, int b) { drawColor(Color.rgb(r, g, b)); }
    public void drawARGB(int a, int r, int g, int b) { drawColor(Color.argb(a, r, g, b)); }
    public void drawPaint(Paint paint) { Object p = pen(); if (p != null) Java2D.fillAll(p, paint); }

    public void drawRect(float left, float top, float right, float bottom, Paint paint) {
        Object p = pen();
        if (p != null) Java2D.rect(p, left, top, right, bottom, 0, 0, paint);
    }

    public void drawRect(RectF rect, Paint paint) { drawRect(rect.left, rect.top, rect.right, rect.bottom, paint); }
    public void drawRect(Rect r, Paint paint) { drawRect(r.left, r.top, r.right, r.bottom, paint); }

    public void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {
        drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, paint);
    }

    public void drawRoundRect(float left, float top, float right, float bottom, float rx, float ry, Paint paint) {
        Object p = pen();
        if (p != null) Java2D.rect(p, left, top, right, bottom, rx, ry, paint);
    }

    public void drawOval(RectF oval, Paint paint) { drawOval(oval.left, oval.top, oval.right, oval.bottom, paint); }

    public void drawOval(float left, float top, float right, float bottom, Paint paint) {
        Object p = pen();
        if (p != null) Java2D.oval(p, left, top, right, bottom, paint);
    }

    public void drawCircle(float cx, float cy, float radius, Paint paint) {
        drawOval(cx - radius, cy - radius, cx + radius, cy + radius, paint);
    }

    public void drawArc(RectF oval, float startAngle, float sweepAngle, boolean useCenter, Paint paint) {
        drawArc(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle, useCenter, paint);
    }

    public void drawArc(float left, float top, float right, float bottom, float startAngle, float sweepAngle, boolean useCenter, Paint paint) {
        Object p = pen();
        if (p != null) Java2D.arc(p, left, top, right, bottom, startAngle, sweepAngle, useCenter, paint);
    }

    public void drawLine(float startX, float startY, float stopX, float stopY, Paint paint) {
        Object p = pen();
        if (p != null) Java2D.line(p, startX, startY, stopX, stopY, paint);
    }

    public void drawLines(float[] pts, int offset, int count, Paint paint) {
        for (int i = offset; i + 3 < offset + count; i += 4) drawLine(pts[i], pts[i + 1], pts[i + 2], pts[i + 3], paint);
    }

    public void drawLines(float[] pts, Paint paint) { drawLines(pts, 0, pts.length, paint); }

    public void drawPoint(float x, float y, Paint paint) {
        float r = Math.max(0.5f, paint.getStrokeWidth() / 2);
        if (paint.getStrokeCap() == Paint.Cap.ROUND) {
            Paint fill = new Paint(paint);
            fill.setStyle(Paint.Style.FILL);
            drawCircle(x, y, r, fill);
        } else {
            Paint fill = new Paint(paint);
            fill.setStyle(Paint.Style.FILL);
            drawRect(x - r, y - r, x + r, y + r, fill);
        }
    }

    public void drawPath(Path path, Paint paint) {
        Object p = pen();
        if (p != null) Java2D.path(p, path, paint);
    }

    public void drawText(String text, float x, float y, Paint paint) {
        Object p = pen();
        if (p != null && text != null && !text.isEmpty()) Java2D.text(p, text, x, y, paint);
    }

    public void drawText(String text, int start, int end, float x, float y, Paint paint) {
        drawText(text.substring(start, end), x, y, paint);
    }

    public void drawText(CharSequence text, int start, int end, float x, float y, Paint paint) {
        drawText(text.subSequence(start, end).toString(), x, y, paint);
    }

    public void drawText(char[] text, int index, int count, float x, float y, Paint paint) {
        drawText(new String(text, index, count), x, y, paint);
    }

    public void drawBitmap(Bitmap bitmap, float left, float top, Paint paint) {
        drawBitmap(bitmap, null, new RectF(left, top, left + bitmap.width, top + bitmap.height), paint);
    }

    public void drawBitmap(Bitmap bitmap, Rect src, RectF dst, Paint paint) {
        Object p = pen();
        if (p != null && bitmap != null && !bitmap.isRecycled()) Java2D.bitmap(p, bitmap, src, dst, paint);
    }

    public void drawBitmap(Bitmap bitmap, Rect src, Rect dst, Paint paint) {
        drawBitmap(bitmap, src, new RectF(dst), paint);
    }

    public void drawBitmap(Bitmap bitmap, Matrix matrix, Paint paint) {
        save();
        concat(matrix);
        drawBitmap(bitmap, 0, 0, paint);
        restore();
    }
}
