package android.graphics;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Composite;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.MultipleGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferInt;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Everything of android.graphics that Java2D does: the only class here that names java.awt, so that on an iPhone, whose
 * Java has none, only what draws fails (a LinkageError its callers catch) and the rest loads.
 */
final class Java2D {
    private Java2D() {}

    private static final FontRenderContext MEASURE = new FontRenderContext(null, true, true);

    // Pictures.

    /** Java2D's picture over the bitmap's own pixels, so that drawing into one is drawing into the other. */
    static BufferedImage image(Bitmap b) {
        Object made = b.image;
        if (made != null) return (BufferedImage) made;
        ColorModel model = ColorModel.getRGBdefault();
        WritableRaster raster = Raster.createPackedRaster(new DataBufferInt(b.pixels, b.pixels.length), b.width, b.height, b.width,
                new int[]{0x00FF0000, 0x0000FF00, 0x000000FF, 0xFF000000}, null);
        BufferedImage image = new BufferedImage(model, raster, false, null);
        b.image = image;
        return image;
    }

    static boolean compress(Bitmap b, Bitmap.CompressFormat format, int quality, OutputStream out) {
        try {
            if (format == Bitmap.CompressFormat.JPEG) {
                BufferedImage rgb = onBlack(b);
                Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
                if (!writers.hasNext()) return false;
                ImageWriter writer = writers.next();
                // In memory: ImageIO's own way writes a file on the disk first, one for each poster.
                try (ImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
                    ImageWriteParam param = writer.getDefaultWriteParam();
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(Math.max(0, Math.min(100, quality)) / 100f);
                    writer.setOutput(ios);
                    writer.write(null, new IIOImage(rgb, null, null), param);
                } finally {
                    writer.dispose();
                }
                out.flush();
                return true;
            }
            boolean done = ImageIO.write(image(b), "png", out);
            out.flush();
            return done;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The bitmap without its alpha, over black, its bytes as the JPEG writer takes them (red, green, blue): from a packed picture it
     * reads each pixel's colours one by one. LiveSports saves some fifty posters before its Home shows.
     */
    private static BufferedImage onBlack(Bitmap b) {
        byte[] to = new byte[b.width * b.height * 3];
        int[] from = b.pixels;
        for (int i = 0, j = 0; j < to.length; i++) {
            int c = from[i], a = c >>> 24;
            if (a == 255) {
                to[j++] = (byte) (c >> 16); to[j++] = (byte) (c >> 8); to[j++] = (byte) c;
            } else {
                to[j++] = (byte) (((c >> 16 & 255) * a + 127) / 255);
                to[j++] = (byte) (((c >> 8 & 255) * a + 127) / 255);
                to[j++] = (byte) (((c & 255) * a + 127) / 255);
            }
        }
        WritableRaster raster = Raster.createInterleavedRaster(new DataBufferByte(to, to.length), b.width, b.height, b.width * 3, 3, new int[]{0, 1, 2}, null);
        ColorModel model = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE);
        return new BufferedImage(model, raster, false, null);
    }

    private static boolean webp(byte[] d, int off, int len) {
        return len > 12 && d[off] == 'R' && d[off + 1] == 'I' && d[off + 2] == 'F' && d[off + 3] == 'F'
                && d[off + 8] == 'W' && d[off + 9] == 'E' && d[off + 10] == 'B' && d[off + 11] == 'P';
    }

    static Bitmap decode(byte[] data, int offset, int length, BitmapFactory.Options opts) {
        try {
            ImageReader reader;
            String mime;
            if (webp(data, offset, length)) {
                reader = new com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi().createReaderInstance(null);
                mime = "image/webp";
            } else {
                ImageInputStream probe = ImageIO.createImageInputStream(new ByteArrayInputStream(data, offset, length));
                Iterator<ImageReader> readers = ImageIO.getImageReaders(probe);
                probe.close();
                if (!readers.hasNext()) return null;
                reader = readers.next();
                String[] types = reader.getOriginatingProvider() == null ? null : reader.getOriginatingProvider().getMIMETypes();
                mime = types == null || types.length == 0 ? null : types[0];
            }
            try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data, offset, length))) {
                reader.setInput(in);
                if (opts != null) {
                    opts.outWidth = reader.getWidth(0);
                    opts.outHeight = reader.getHeight(0);
                    opts.outMimeType = mime;
                    opts.outConfig = Bitmap.Config.ARGB_8888;
                    if (opts.inJustDecodeBounds) return null;
                }
                BufferedImage read = reader.read(0);
                int sample = opts == null ? 1 : Math.max(1, Integer.highestOneBit(Math.max(1, opts.inSampleSize)));
                int w = Math.max(1, read.getWidth() / sample), h = Math.max(1, read.getHeight() / sample);
                Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                if (sample == 1) read.getRGB(0, 0, w, h, out.pixels, 0, w);
                else {
                    Graphics2D g = image(out).createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.setComposite(AlphaComposite.Src);
                    g.drawImage(read, 0, 0, w, h, null);
                    g.dispose();
                }
                if (opts != null) { opts.outWidth = w; opts.outHeight = h; }
                return out;
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            return null;
        }
    }

    // A canvas's pen.

    static Graphics2D pen(Bitmap b) {
        Graphics2D g = image(b).createGraphics();
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        return g;
    }

    static void dispose(Object pen) { ((Graphics2D) pen).dispose(); }

    static Object state(Object pen) {
        Graphics2D g = (Graphics2D) pen;
        return new Object[]{g.getTransform(), deviceClip(g)};
    }

    static void restore(Object pen, Object state) {
        Graphics2D g = (Graphics2D) pen;
        Object[] s = (Object[]) state;
        g.setTransform(new AffineTransform());
        g.setClip((Shape) s[1]);
        g.setTransform((AffineTransform) s[0]);
    }

    /** The clip where the pixels are, untouched by the transform. */
    private static Shape deviceClip(Graphics2D g) {
        AffineTransform t = g.getTransform();
        g.setTransform(new AffineTransform());
        Shape clip = g.getClip();
        g.setTransform(t);
        return clip;
    }

    static void translate(Object pen, float dx, float dy) { ((Graphics2D) pen).translate(dx, dy); }
    static void scale(Object pen, float sx, float sy) { ((Graphics2D) pen).scale(sx, sy); }
    static void rotate(Object pen, float degrees) { ((Graphics2D) pen).rotate(Math.toRadians(degrees)); }
    static void skew(Object pen, float sx, float sy) { ((Graphics2D) pen).shear(sx, sy); }
    static void concat(Object pen, Matrix m) { ((Graphics2D) pen).transform(transform(m)); }
    static void clipRect(Object pen, float l, float t, float r, float b) { ((Graphics2D) pen).clip(new Rectangle2D.Float(l, t, r - l, b - t)); }
    static void clipPath(Object pen, Path path) { ((Graphics2D) pen).clip(shape(path)); }

    private static AffineTransform transform(Matrix m) {
        return new AffineTransform(m.a, m.d, m.b, m.e, m.c, m.f);
    }

    // Filling and stroking.

    static void fillAll(Object pen, int color) {
        Paint p = new Paint();
        p.setColor(color);
        fillAll(pen, p);
    }

    static void fillAll(Object pen, Paint paint) {
        Graphics2D g = (Graphics2D) pen;
        AffineTransform t = g.getTransform();
        Rectangle2D everywhere;
        try {
            everywhere = t.createInverse().createTransformedShape(new Rectangle2D.Float(0, 0, 1 << 15, 1 << 15)).getBounds2D();
        } catch (Exception e) {
            return;
        }
        Paint fill = new Paint(paint);
        fill.setStyle(Paint.Style.FILL);
        draw(g, everywhere, fill);
    }

    static void clearAll(Object pen, int color) {
        Graphics2D g = (Graphics2D) pen;
        Composite was = g.getComposite();
        AffineTransform t = g.getTransform();
        g.setTransform(new AffineTransform());
        g.setComposite(AlphaComposite.Src);
        g.setColor(new java.awt.Color(color, true));
        g.fillRect(0, 0, 1 << 15, 1 << 15);
        g.setComposite(was);
        g.setTransform(t);
    }

    static void rect(Object pen, float l, float t, float r, float b, float rx, float ry, Paint paint) {
        Shape s = rx > 0 || ry > 0 ? new RoundRectangle2D.Float(l, t, r - l, b - t, rx * 2, ry * 2) : new Rectangle2D.Float(l, t, r - l, b - t);
        draw((Graphics2D) pen, s, paint);
    }

    static void oval(Object pen, float l, float t, float r, float b, Paint paint) {
        draw((Graphics2D) pen, new Ellipse2D.Float(l, t, r - l, b - t), paint);
    }

    static void arc(Object pen, float l, float t, float r, float b, float start, float sweep, boolean center, Paint paint) {
        // Android's angles go clockwise, Java2D's the other way.
        draw((Graphics2D) pen, new Arc2D.Float(l, t, r - l, b - t, -start, -sweep, center ? Arc2D.PIE : Arc2D.OPEN), paint);
    }

    static void line(Object pen, float x0, float y0, float x1, float y1, Paint paint) {
        Paint stroke = new Paint(paint);
        stroke.setStyle(Paint.Style.STROKE);
        draw((Graphics2D) pen, new Line2D.Float(x0, y0, x1, y1), stroke);
    }

    static void path(Object pen, Path path, Paint paint) {
        draw((Graphics2D) pen, shape(path), paint);
    }

    private static Shape shape(Path path) {
        Path2D.Float s = new Path2D.Float(path.fillType == Path.FillType.EVEN_ODD || path.fillType == Path.FillType.INVERSE_EVEN_ODD
                ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO);
        boolean open = false;
        for (Path.Step step : path.steps) {
            float[] a = step.at;
            switch (step.kind) {
                case 'm': s.moveTo(a[0], a[1]); open = true; break;
                case 'l': if (!open) { s.moveTo(0, 0); open = true; } s.lineTo(a[0], a[1]); break;
                case 'q': if (!open) { s.moveTo(0, 0); open = true; } s.quadTo(a[0], a[1], a[2], a[3]); break;
                case 'c': if (!open) { s.moveTo(0, 0); open = true; } s.curveTo(a[0], a[1], a[2], a[3], a[4], a[5]); break;
                case 'z': if (open) s.closePath(); break;
                case 'o': s.append(new Ellipse2D.Float(a[0], a[1], a[2] - a[0], a[3] - a[1]), false); break;
                case 'r': s.append(new RoundRectangle2D.Float(a[0], a[1], a[2] - a[0], a[3] - a[1], a[4] * 2, a[5] * 2), false); break;
                default: break;
            }
        }
        return s;
    }

    /** A shape as the paint has it: filled, stroked or both, in its colour or with its shader, at its alpha. */
    private static void draw(Graphics2D g, Shape shape, Paint paint) {
        if (paint == null) paint = new Paint();
        Composite wasComposite = g.getComposite();
        java.awt.Paint wasPaint = g.getPaint();
        java.awt.Stroke wasStroke = g.getStroke();
        Object wasAa = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, paint.isAntiAlias() ? RenderingHints.VALUE_ANTIALIAS_ON : RenderingHints.VALUE_ANTIALIAS_OFF);
        try {
            Paint.Style style = paint.getStyle();
            Shape outline = null;
            if (style != Paint.Style.FILL) {
                float width = paint.getStrokeWidth();
                outline = new BasicStroke(width <= 0 ? 1f : width, cap(paint.getStrokeCap()), join(paint.getStrokeJoin()), Math.max(1f, paint.getStrokeMiter())).createStrokedShape(shape);
            }
            Shader shader = paint.getShader();
            if (shader != null) {
                g.setComposite(AlphaComposite.SrcOver.derive(paint.getAlpha() / 255f));
                if (style != Paint.Style.STROKE) fillShaded(g, shape, shader);
                if (outline != null) fillShaded(g, outline, shader);
            } else {
                g.setPaint(new java.awt.Color(paint.getColor(), true));
                if (style != Paint.Style.STROKE) g.fill(shape);
                if (outline != null) g.fill(outline);
            }
        } finally {
            g.setComposite(wasComposite);
            g.setPaint(wasPaint);
            g.setStroke(wasStroke);
            if (wasAa != null) g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, wasAa);
        }
    }

    private static void fillShaded(Graphics2D g, Shape shape, Shader shader) {
        if (shader instanceof BitmapShader) {
            // The bitmap where its matrix puts it, within the shape.
            BitmapShader bs = (BitmapShader) shader;
            Shape clip = g.getClip();
            g.clip(shape);
            Object wasInterpolation = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image(bs.bitmap), transform(bs.local), null);
            if (wasInterpolation != null) g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, wasInterpolation);
            g.setClip(clip);
            return;
        }
        g.setPaint(paint(shader));
        g.fill(shape);
    }

    private static java.awt.Paint paint(Shader shader) {
        AffineTransform local = transform(shader.local);
        if (shader instanceof LinearGradient) {
            LinearGradient lg = (LinearGradient) shader;
            if (lg.colors.length < 2 || (lg.x0 == lg.x1 && lg.y0 == lg.y1)) return color(lg.colors[lg.colors.length - 1]);
            Stops s = new Stops(lg.colors, lg.positions);
            return new java.awt.LinearGradientPaint(new Point2D.Float(lg.x0, lg.y0), new Point2D.Float(lg.x1, lg.y1), s.at, s.colors,
                    cycle(lg.tile), MultipleGradientPaint.ColorSpaceType.SRGB, local);
        }
        if (shader instanceof RadialGradient) {
            RadialGradient rg = (RadialGradient) shader;
            if (rg.colors.length < 2 || rg.radius <= 0) return color(rg.colors[rg.colors.length - 1]);
            Stops s = new Stops(rg.colors, rg.positions);
            Point2D.Float c = new Point2D.Float(rg.cx, rg.cy);
            return new java.awt.RadialGradientPaint(c, rg.radius, c, s.at, s.colors, cycle(rg.tile), MultipleGradientPaint.ColorSpaceType.SRGB, local);
        }
        if (shader instanceof SweepGradient) return color(((SweepGradient) shader).colors[0]);
        return new java.awt.Color(0, 0, 0, 0);
    }

    private static java.awt.Color color(int argb) { return new java.awt.Color(argb, true); }

    private static MultipleGradientPaint.CycleMethod cycle(Shader.TileMode tile) {
        if (tile == Shader.TileMode.REPEAT) return MultipleGradientPaint.CycleMethod.REPEAT;
        if (tile == Shader.TileMode.MIRROR) return MultipleGradientPaint.CycleMethod.REFLECT;
        return MultipleGradientPaint.CycleMethod.NO_CYCLE;
    }

    /** A gradient's stops as Java2D takes them: from 0 to 1, each after the one before. */
    private static final class Stops {
        final float[] at;
        final java.awt.Color[] colors;

        Stops(int[] argb, float[] positions) {
            int n = argb.length;
            float[] raw = new float[n];
            for (int i = 0; i < n; i++) raw[i] = positions != null && i < positions.length ? positions[i] : (float) i / (n - 1);
            java.util.List<Float> at = new java.util.ArrayList<>();
            java.util.List<java.awt.Color> colors = new java.util.ArrayList<>();
            if (Math.max(0f, Math.min(1f, raw[0])) > 0f) { at.add(0f); colors.add(color(argb[0])); }
            for (int i = 0; i < n; i++) {
                float p = Math.max(0f, Math.min(1f, raw[i]));
                if (!at.isEmpty() && p <= at.get(at.size() - 1)) p = Math.min(1f, at.get(at.size() - 1) + 1e-4f);
                if (!at.isEmpty() && p <= at.get(at.size() - 1)) { colors.set(colors.size() - 1, color(argb[i])); continue; }
                at.add(p);
                colors.add(color(argb[i]));
            }
            if (at.get(at.size() - 1) < 1f) { at.add(1f); colors.add(colors.get(colors.size() - 1)); }
            if (at.size() < 2) { at.add(1f); colors.add(colors.get(0)); at.set(0, 0f); }
            this.at = new float[at.size()];
            for (int i = 0; i < at.size(); i++) this.at[i] = at.get(i);
            this.colors = colors.toArray(new java.awt.Color[0]);
        }
    }

    private static int cap(Paint.Cap c) {
        return c == Paint.Cap.ROUND ? BasicStroke.CAP_ROUND : c == Paint.Cap.SQUARE ? BasicStroke.CAP_SQUARE : BasicStroke.CAP_BUTT;
    }

    private static int join(Paint.Join j) {
        return j == Paint.Join.ROUND ? BasicStroke.JOIN_ROUND : j == Paint.Join.BEVEL ? BasicStroke.JOIN_BEVEL : BasicStroke.JOIN_MITER;
    }

    // Bitmaps.

    static void bitmap(Object pen, Bitmap b, Rect src, RectF dst, Paint paint) {
        Graphics2D g = (Graphics2D) pen;
        Rect s = src == null ? new Rect(0, 0, b.width, b.height) : src;
        if (s.width() <= 0 || s.height() <= 0 || dst.width() <= 0 || dst.height() <= 0) return;
        Composite was = g.getComposite();
        Object wasInterpolation = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, paint != null && !paint.isFilterBitmap()
                ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        if (paint != null && paint.getAlpha() < 255) g.setComposite(AlphaComposite.SrcOver.derive(paint.getAlpha() / 255f));
        BufferedImage part = image(b).getSubimage(Math.max(0, s.left), Math.max(0, s.top),
                Math.min(b.width, s.right) - Math.max(0, s.left), Math.min(b.height, s.bottom) - Math.max(0, s.top));
        AffineTransform at = new AffineTransform();
        at.translate(dst.left, dst.top);
        at.scale(dst.width() / s.width(), dst.height() / s.height());
        g.drawImage(part, at, null);
        g.setComposite(was);
        if (wasInterpolation != null) g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, wasInterpolation);
    }

    // Text.

    private static final Map<String, Font> created = new HashMap<>();

    /** The paint's font: its typeface's own file, else Java's font of the family; at its size, weight, slant and spacing. */
    static Font font(Paint paint) {
        Typeface face = paint.getTypeface();
        Font base = null;
        boolean ownFile = face != null && face.data != null;
        if (ownFile) {
            Object made = face.font;
            if (made instanceof Font) base = (Font) made;
            else if (made == null) {
                try {
                    base = Font.createFont(Font.TRUETYPE_FONT, new ByteArrayInputStream(face.data));
                    face.font = base;
                } catch (Exception e) {
                    face.font = Boolean.FALSE;
                }
            }
        }
        if (base == null) {
            String family = face == null || face.family == null ? "sans-serif" : face.family.toLowerCase(java.util.Locale.ROOT);
            String name = family.contains("mono") ? Font.MONOSPACED : family.contains("serif") && !family.contains("sans") ? Font.SERIF : Font.SANS_SERIF;
            synchronized (created) {
                base = created.computeIfAbsent(name, n -> new Font(n, Font.PLAIN, 12));
            }
        }
        // Bold where asked and the file isn't bold already; italic where asked.
        boolean bold = paint.isFakeBoldText() || face != null && face.isBold() && (!ownFile || face.getWeight() < 600);
        boolean italic = face != null && face.isItalic();
        int style = (bold ? Font.BOLD : 0) | (italic ? Font.ITALIC : 0);
        Font font = base.deriveFont(style, paint.getTextSize());
        Map<TextAttribute, Object> attrs = new HashMap<>();
        if (paint.getLetterSpacing() != 0) attrs.put(TextAttribute.TRACKING, paint.getLetterSpacing());
        if (paint.getTextScaleX() != 1f) attrs.put(TextAttribute.TRANSFORM, AffineTransform.getScaleInstance(paint.getTextScaleX(), 1));
        return attrs.isEmpty() ? font : font.deriveFont(attrs);
    }

    private static TextLayout layout(Paint paint, String text) {
        return new TextLayout(text, font(paint), MEASURE);
    }

    static float advance(Paint paint, String text) {
        if (text.isEmpty()) return 0f;
        return layout(paint, text).getAdvance();
    }

    static void bounds(Paint paint, String text, Rect out) {
        if (text.isEmpty()) { out.setEmpty(); return; }
        Rectangle2D r = layout(paint, text).getBounds();
        out.set((int) Math.floor(r.getX()), (int) Math.floor(r.getY()), (int) Math.ceil(r.getMaxX()), (int) Math.ceil(r.getMaxY()));
    }

    /** Ascent (above the baseline, so less than 0), descent and leading. */
    static float[] metrics(Paint paint) {
        LineMetrics m = font(paint).getLineMetrics("Hg", MEASURE);
        return new float[]{-m.getAscent(), m.getDescent(), m.getLeading()};
    }

    static void text(Object pen, String text, float x, float y, Paint paint) {
        TextLayout layout = layout(paint, text);
        float advance = layout.getAdvance();
        if (paint.getTextAlign() == Paint.Align.CENTER) x -= advance / 2;
        else if (paint.getTextAlign() == Paint.Align.RIGHT) x -= advance;
        Shape glyphs = layout.getOutline(AffineTransform.getTranslateInstance(x, y));
        // Text is always smoothed, as Android's is whatever the paint says.
        Paint smooth = new Paint(paint);
        smooth.setAntiAlias(true);
        draw((Graphics2D) pen, glyphs, smooth);
    }
}
