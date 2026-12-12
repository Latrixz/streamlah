package android.graphics;

/**
 * A typeface's style and weight (a sheet's text is bold or not), its family's name, and an extension's own font file's
 * bytes: what Java2D draws an extension's own pictures with (Eclipsia's LiveSports posters).
 */
public class Typeface {
    public static final int NORMAL = 0;
    public static final int BOLD = 1;
    public static final int ITALIC = 2;
    public static final int BOLD_ITALIC = 3;

    public static final Typeface DEFAULT = new Typeface(NORMAL, 400);
    public static final Typeface DEFAULT_BOLD = new Typeface(BOLD, 700);
    public static final Typeface SANS_SERIF = new Typeface(NORMAL, 400, "sans-serif", null);
    public static final Typeface SERIF = new Typeface(NORMAL, 400, "serif", null);
    public static final Typeface MONOSPACE = new Typeface(NORMAL, 400, "monospace", null);

    private final int style;
    private final int weight;
    /** "sans-serif", "serif", "monospace" or another family's name; null for the default. */
    final String family;
    /** The font file's bytes, for one of an extension's own. */
    final byte[] data;
    /** Java2D's font for it, made when first drawn with. */
    volatile Object font;

    private Typeface(int style, int weight) {
        this(style, weight, null, null);
    }

    private Typeface(int style, int weight, String family, byte[] data) {
        this.style = style;
        this.weight = weight;
        this.family = family;
        this.data = data;
    }

    public static Typeface create(Typeface family, int style) {
        if (family == null) return defaultFromStyle(style);
        int s = style & BOLD_ITALIC;
        // An extension's own file keeps its weight: bold asked of a regular one is drawn bolder (Java2D's font).
        return new Typeface(s, family.data != null ? family.weight : (s & BOLD) != 0 ? 700 : 400, family.family, family.data);
    }

    public static Typeface create(String familyName, int style) {
        int s = style & BOLD_ITALIC;
        return new Typeface(s, (s & BOLD) != 0 ? 700 : 400, familyName, null);
    }

    public static Typeface create(Typeface family, int weight, boolean italic) {
        return new Typeface((weight >= 600 ? BOLD : NORMAL) | (italic ? ITALIC : NORMAL), weight,
                family == null ? null : family.family, family == null ? null : family.data);
    }

    /**
     * A font of the extension's own (Eclipsia's Inter): the sheet draws the app's, so only its weight is kept,
     * guessed from the file's name. Never null, as Android's never is (Eclipsia's settings failed on null).
     */
    public static Typeface createFromAsset(android.content.res.AssetManager assets, String path) {
        byte[] data = null;
        if (assets != null && path != null) {
            try (java.io.InputStream in = assets.open(path)) { data = in.readAllBytes(); } catch (Exception ignored) {}
        }
        return named(path, data);
    }

    public static Typeface createFromFile(java.io.File file) {
        byte[] data = null;
        try { if (file != null) data = java.nio.file.Files.readAllBytes(file.toPath()); } catch (Exception ignored) {}
        return named(file == null ? null : file.getName(), data);
    }

    public static Typeface createFromFile(String path) {
        return createFromFile(path == null ? null : new java.io.File(path));
    }

    private static Typeface named(String path, byte[] data) {
        String name = path == null ? "" : path.toLowerCase(java.util.Locale.ROOT);
        int weight = name.contains("black") || name.contains("heavy") ? 900
                : name.contains("extrabold") || name.contains("extra-bold") ? 800
                : name.contains("semibold") || name.contains("semi-bold") ? 600
                : name.contains("bold") ? 700
                : name.contains("medium") ? 500
                : name.contains("light") || name.contains("thin") ? 300
                : 400;
        return new Typeface((weight >= 600 ? BOLD : NORMAL) | (name.contains("italic") ? ITALIC : NORMAL), weight, null, data);
    }

    public static Typeface defaultFromStyle(int style) {
        return new Typeface(style & BOLD_ITALIC, (style & BOLD) != 0 ? 700 : 400);
    }

    public int getStyle() { return style; }
    public final boolean isBold() { return (style & BOLD) != 0; }
    public final boolean isItalic() { return (style & ITALIC) != 0; }
    public int getWeight() { return weight; }
}
