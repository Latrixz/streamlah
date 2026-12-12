package android.graphics;

import java.util.ArrayList;
import java.util.List;

/** A path's steps, kept as they are given: Java2D draws them (no AWT here, as an iPhone has none). */
public class Path {
    public enum FillType { WINDING, EVEN_ODD, INVERSE_WINDING, INVERSE_EVEN_ODD }

    public enum Direction { CW, CCW }

    /** One step: its kind (m, l, q, c, z, or o for an oval, r for a rounded rectangle) and its numbers. */
    static final class Step {
        final char kind;
        final float[] at;

        Step(char kind, float... at) {
            this.kind = kind;
            this.at = at;
        }
    }

    final List<Step> steps = new ArrayList<>();
    FillType fillType = FillType.WINDING;
    private float lastX, lastY;

    public Path() {}

    public Path(Path src) {
        if (src != null) set(src);
    }

    public void set(Path src) {
        steps.clear();
        steps.addAll(src.steps);
        fillType = src.fillType;
        lastX = src.lastX;
        lastY = src.lastY;
    }

    public void reset() { steps.clear(); fillType = FillType.WINDING; lastX = lastY = 0; }
    public void rewind() { steps.clear(); lastX = lastY = 0; }
    public boolean isEmpty() { return steps.isEmpty(); }
    public FillType getFillType() { return fillType; }
    public void setFillType(FillType ft) { fillType = ft; }
    public boolean isInverseFillType() { return fillType == FillType.INVERSE_WINDING || fillType == FillType.INVERSE_EVEN_ODD; }

    public void moveTo(float x, float y) { steps.add(new Step('m', x, y)); lastX = x; lastY = y; }
    public void rMoveTo(float dx, float dy) { moveTo(lastX + dx, lastY + dy); }
    public void lineTo(float x, float y) { steps.add(new Step('l', x, y)); lastX = x; lastY = y; }
    public void rLineTo(float dx, float dy) { lineTo(lastX + dx, lastY + dy); }
    public void quadTo(float x1, float y1, float x2, float y2) { steps.add(new Step('q', x1, y1, x2, y2)); lastX = x2; lastY = y2; }
    public void rQuadTo(float dx1, float dy1, float dx2, float dy2) { quadTo(lastX + dx1, lastY + dy1, lastX + dx2, lastY + dy2); }

    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        steps.add(new Step('c', x1, y1, x2, y2, x3, y3));
        lastX = x3;
        lastY = y3;
    }

    public void rCubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        cubicTo(lastX + x1, lastY + y1, lastX + x2, lastY + y2, lastX + x3, lastY + y3);
    }

    public void close() { steps.add(new Step('z')); }

    public void addRect(float left, float top, float right, float bottom, Direction dir) {
        moveTo(left, top);
        if (dir == Direction.CCW) { lineTo(left, bottom); lineTo(right, bottom); lineTo(right, top); }
        else { lineTo(right, top); lineTo(right, bottom); lineTo(left, bottom); }
        close();
    }

    public void addRect(RectF rect, Direction dir) { addRect(rect.left, rect.top, rect.right, rect.bottom, dir); }
    public void addOval(float left, float top, float right, float bottom, Direction dir) { steps.add(new Step('o', left, top, right, bottom)); }
    public void addOval(RectF oval, Direction dir) { addOval(oval.left, oval.top, oval.right, oval.bottom, dir); }
    public void addCircle(float x, float y, float radius, Direction dir) { addOval(x - radius, y - radius, x + radius, y + radius, dir); }

    public void addRoundRect(float left, float top, float right, float bottom, float rx, float ry, Direction dir) {
        steps.add(new Step('r', left, top, right, bottom, rx, ry));
    }

    public void addRoundRect(RectF rect, float rx, float ry, Direction dir) { addRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, dir); }

    /** Corners each their own: drawn with the largest radius of them, as Java2D rounds all four alike. */
    public void addRoundRect(float left, float top, float right, float bottom, float[] radii, Direction dir) {
        float rx = 0, ry = 0;
        for (int i = 0; i + 1 < radii.length; i += 2) { rx = Math.max(rx, radii[i]); ry = Math.max(ry, radii[i + 1]); }
        addRoundRect(left, top, right, bottom, rx, ry, dir);
    }

    public void addRoundRect(RectF rect, float[] radii, Direction dir) { addRoundRect(rect.left, rect.top, rect.right, rect.bottom, radii, dir); }
    public void addPath(Path src) { steps.addAll(src.steps); }

    public void addPath(Path src, float dx, float dy) {
        Path moved = new Path(src);
        moved.offset(dx, dy);
        steps.addAll(moved.steps);
    }

    public void offset(float dx, float dy) {
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            float[] at = s.at.clone();
            int pairs = s.kind == 'r' ? 2 : at.length / 2;
            for (int p = 0; p < pairs; p++) { at[2 * p] += dx; at[2 * p + 1] += dy; }
            steps.set(i, new Step(s.kind, at));
        }
        lastX += dx;
        lastY += dy;
    }

    public void computeBounds(RectF bounds, boolean exact) {
        float l = Float.MAX_VALUE, t = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
        for (Step s : steps) {
            int pairs = s.kind == 'r' ? 2 : s.at.length / 2;
            for (int p = 0; p < pairs; p++) {
                l = Math.min(l, s.at[2 * p]); r = Math.max(r, s.at[2 * p]);
                t = Math.min(t, s.at[2 * p + 1]); b = Math.max(b, s.at[2 * p + 1]);
            }
        }
        if (l > r) bounds.setEmpty(); else bounds.set(l, t, r, b);
    }
}
