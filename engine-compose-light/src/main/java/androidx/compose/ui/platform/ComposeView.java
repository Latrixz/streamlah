package androidx.compose.ui.platform;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;
import androidx.compose.runtime.Composer;
import com.streamlah.compose.light.Page;
import dev.akash.cs3engine.stubs.MainThread;
import kotlin.Unit;
import kotlin.jvm.functions.Function2;
import kotlin.jvm.internal.DefaultConstructorMarker;

/**
 * Android's ComposeView, for an extension's screen made with Compose: what it composes shows here as the engine's own
 * stand-in views ({@link Page}). In Java, as Kotlin won't extend the stand-in LinearLayout.
 */
public class ComposeView extends LinearLayout {
    private Page page;

    public ComposeView(Context context) { this(context, null, 0); }
    public ComposeView(Context context, AttributeSet attrs) { this(context, attrs, 0); }
    public ComposeView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(VERTICAL);
    }
    /** Kotlin's, for its defaults. */
    public ComposeView(Context context, AttributeSet attrs, int defStyleAttr, int mask, DefaultConstructorMarker marker) {
        this(context, (mask & 2) != 0 ? null : attrs, (mask & 4) != 0 ? 0 : defStyleAttr);
    }

    public void setContent(Function2<? super Composer, ? super Integer, Unit> content) {
        Runnable run = () -> {
            if (page == null) page = new Page(this);
            page.setContent(content);
        };
        if (MainThread.isMainThread()) run.run(); else MainThread.post(run);
    }
    public void setViewCompositionStrategy(ViewCompositionStrategy strategy) {}
    public void disposeComposition() { if (page != null) page.close(); }
    public void createComposition() {}
    public boolean getHasComposition() { return page != null; }
    /** The page let go of itself. */
    public void forget(Page p) { if (page == p) page = null; }
}
