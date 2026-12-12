package android.graphics;

/**
 * A paint's flags, size, colour, typeface, style, stroke and shader: what text views read back and what a Canvas
 * draws with. Text is measured through Java2D; on an iPhone, which has none, it measures 0.
 */
public class Paint {
    public static final int ANTI_ALIAS_FLAG = 0x01;
    public static final int FILTER_BITMAP_FLAG = 0x02;
    public static final int DITHER_FLAG = 0x04;
    public static final int UNDERLINE_TEXT_FLAG = 0x08;
    public static final int STRIKE_THRU_TEXT_FLAG = 0x10;
    public static final int FAKE_BOLD_TEXT_FLAG = 0x20;
    public static final int LINEAR_TEXT_FLAG = 0x40;
    public static final int SUBPIXEL_TEXT_FLAG = 0x80;

    public enum Style { FILL, STROKE, FILL_AND_STROKE }

    public enum Cap { BUTT, ROUND, SQUARE }

    public enum Join { MITER, ROUND, BEVEL }

    public enum Align { LEFT, CENTER, RIGHT }

    public static class FontMetrics {
        public float top;
        public float ascent;
        public float descent;
        public float bottom;
        public float leading;

        public FontMetrics() {}
    }

    public static class FontMetricsInt {
        public int top;
        public int ascent;
        public int descent;
        public int bottom;
        public int leading;

        public FontMetricsInt() {}
    }

    private int flags;
    private float textSize = 12f;
    private int color = 0xFF000000;
    private Typeface typeface;
    private Style style = Style.FILL;
    private Cap cap = Cap.BUTT;
    private Join join = Join.MITER;
    private Align align = Align.LEFT;
    private float strokeWidth;
    private float strokeMiter = 4f;
    private float letterSpacing;
    private float textScaleX = 1f;
    private Shader shader;

    public Paint() {}

    public Paint(int flags) {
        this.flags = flags;
    }

    public Paint(Paint paint) {
        set(paint);
    }

    public void set(Paint src) {
        flags = src.flags;
        textSize = src.textSize;
        color = src.color;
        typeface = src.typeface;
        style = src.style;
        cap = src.cap;
        join = src.join;
        align = src.align;
        strokeWidth = src.strokeWidth;
        strokeMiter = src.strokeMiter;
        letterSpacing = src.letterSpacing;
        textScaleX = src.textScaleX;
        shader = src.shader;
    }

    public void reset() { set(new Paint()); }

    public int getFlags() { return flags; }
    public void setFlags(int flags) { this.flags = flags; }
    private void flag(int flag, boolean on) { flags = on ? flags | flag : flags & ~flag; }
    public final boolean isAntiAlias() { return (flags & ANTI_ALIAS_FLAG) != 0; }
    public void setAntiAlias(boolean aa) { flag(ANTI_ALIAS_FLAG, aa); }
    public final boolean isFilterBitmap() { return (flags & FILTER_BITMAP_FLAG) != 0; }
    public void setFilterBitmap(boolean filter) { flag(FILTER_BITMAP_FLAG, filter); }
    public final boolean isDither() { return (flags & DITHER_FLAG) != 0; }
    public void setDither(boolean dither) { flag(DITHER_FLAG, dither); }
    public final boolean isUnderlineText() { return (flags & UNDERLINE_TEXT_FLAG) != 0; }
    public void setUnderlineText(boolean underlineText) { flag(UNDERLINE_TEXT_FLAG, underlineText); }
    public final boolean isStrikeThruText() { return (flags & STRIKE_THRU_TEXT_FLAG) != 0; }
    public void setStrikeThruText(boolean strikeThruText) { flag(STRIKE_THRU_TEXT_FLAG, strikeThruText); }
    public final boolean isFakeBoldText() { return (flags & FAKE_BOLD_TEXT_FLAG) != 0; }
    public void setFakeBoldText(boolean fakeBoldText) { flag(FAKE_BOLD_TEXT_FLAG, fakeBoldText); }
    public float getTextSize() { return textSize; }
    public void setTextSize(float textSize) { if (textSize > 0) this.textSize = textSize; }
    public int getColor() { return color; }
    public void setColor(int color) { this.color = color; }
    public int getAlpha() { return color >>> 24; }
    public void setAlpha(int a) { color = (color & 0x00FFFFFF) | ((a & 0xFF) << 24); }
    public void setARGB(int a, int r, int g, int b) { color = Color.argb(a, r, g, b); }
    public Typeface getTypeface() { return typeface; }
    public Typeface setTypeface(Typeface typeface) { this.typeface = typeface; return typeface; }
    public Style getStyle() { return style; }
    public void setStyle(Style style) { this.style = style == null ? Style.FILL : style; }
    public Cap getStrokeCap() { return cap; }
    public void setStrokeCap(Cap cap) { this.cap = cap == null ? Cap.BUTT : cap; }
    public Join getStrokeJoin() { return join; }
    public void setStrokeJoin(Join join) { this.join = join == null ? Join.MITER : join; }
    public float getStrokeWidth() { return strokeWidth; }
    public void setStrokeWidth(float width) { if (width >= 0) strokeWidth = width; }
    public float getStrokeMiter() { return strokeMiter; }
    public void setStrokeMiter(float miter) { if (miter >= 0) strokeMiter = miter; }
    public Align getTextAlign() { return align; }
    public void setTextAlign(Align align) { this.align = align == null ? Align.LEFT : align; }
    public float getLetterSpacing() { return letterSpacing; }
    public void setLetterSpacing(float letterSpacing) { this.letterSpacing = letterSpacing; }
    public float getTextScaleX() { return textScaleX; }
    public void setTextScaleX(float scaleX) { textScaleX = scaleX; }
    public Shader getShader() { return shader; }
    public Shader setShader(Shader shader) { this.shader = shader; return shader; }

    public float measureText(String text) {
        return text == null ? 0f : measureText(text, 0, text.length());
    }

    public float measureText(CharSequence text, int start, int end) {
        if (text == null || start >= end) return 0f;
        try {
            return Java2D.advance(this, text.subSequence(start, end).toString());
        } catch (LinkageError noJava2D) {
            return 0f;
        }
    }

    public float measureText(String text, int start, int end) {
        return measureText((CharSequence) text, start, end);
    }

    public float measureText(char[] text, int index, int count) {
        return measureText(new String(text, index, count));
    }

    public void getTextBounds(String text, int start, int end, Rect bounds) {
        getTextBounds((CharSequence) text, start, end, bounds);
    }

    public void getTextBounds(CharSequence text, int start, int end, Rect bounds) {
        if (text == null || start >= end) { bounds.setEmpty(); return; }
        try {
            Java2D.bounds(this, text.subSequence(start, end).toString(), bounds);
        } catch (LinkageError noJava2D) {
            bounds.set(0, Math.round(-textSize * 0.7f), 0, 0);
        }
    }

    public void getTextBounds(char[] text, int index, int count, Rect bounds) {
        getTextBounds(new String(text, index, count), 0, count, bounds);
    }

    public float getFontMetrics(FontMetrics metrics) {
        float top, ascent, descent, bottom, leading;
        try {
            float[] m = Java2D.metrics(this);
            ascent = m[0]; descent = m[1]; leading = m[2];
        } catch (LinkageError noJava2D) {
            ascent = -0.93f * textSize; descent = 0.24f * textSize; leading = 0;
        }
        top = ascent * 1.1f;
        bottom = descent * 1.1f;
        if (metrics != null) {
            metrics.top = top; metrics.ascent = ascent; metrics.descent = descent; metrics.bottom = bottom; metrics.leading = leading;
        }
        return descent - ascent + leading;
    }

    public FontMetrics getFontMetrics() {
        FontMetrics m = new FontMetrics();
        getFontMetrics(m);
        return m;
    }

    public int getFontMetricsInt(FontMetricsInt fmi) {
        FontMetrics m = getFontMetrics();
        if (fmi != null) {
            fmi.top = (int) Math.floor(m.top); fmi.ascent = Math.round(m.ascent); fmi.descent = Math.round(m.descent);
            fmi.bottom = (int) Math.ceil(m.bottom); fmi.leading = Math.round(m.leading);
        }
        return Math.round(m.descent - m.ascent + m.leading);
    }

    public FontMetricsInt getFontMetricsInt() {
        FontMetricsInt m = new FontMetricsInt();
        getFontMetricsInt(m);
        return m;
    }

    public float ascent() { return getFontMetrics().ascent; }
    public float descent() { return getFontMetrics().descent; }
    public float getFontSpacing() { return getFontMetrics(null); }
}
