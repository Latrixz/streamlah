package dev.akash.cs3engine.stubs;

import java.io.File;

/**
 * Code an extension loads itself (dalvik.system's class loaders: MovieFox carries StreamPlay and StreamHubOne inside it
 * so): the engine's side turns a DEX file into JVM classes, as it does a .cs3 (engine-jvm's JvmPluginLoader sets it).
 * Until it's set, such a loader finds nothing of its own.
 */
public final class DexLoading {
    public interface Loader {
        /** A class loader over {@code dex} (a .dex, or a zip or .cs3 holding classes.dex), under {@code parent}. */
        ClassLoader load(File dex, ClassLoader parent) throws Exception;

        /** Where DEX given in memory is kept, by its contents, to be converted (and found converted again). */
        File folder();
    }

    private static volatile Loader loader;

    private DexLoading() {}

    public static void install(Loader value) {
        loader = value;
    }

    public static Loader loader() {
        return loader;
    }
}
