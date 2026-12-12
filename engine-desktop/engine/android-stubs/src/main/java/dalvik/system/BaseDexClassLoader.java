package dalvik.system;

import dev.akash.cs3engine.stubs.DexLoading;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Android's loader of DEX code: here the engine converts it to JVM classes (DexLoading), one loader per file. Its
 * classes come first from the parent, as on Android, then from the files in their order.
 */
public class BaseDexClassLoader extends ClassLoader {
    private final List<ClassLoader> files = new ArrayList<>();

    public BaseDexClassLoader(String dexPath, File optimizedDirectory, String librarySearchPath, ClassLoader parent) {
        super(parent);
        if (dexPath == null) return;
        for (String path : dexPath.split(File.pathSeparator)) {
            if (!path.isEmpty()) open(new File(path));
        }
    }

    public BaseDexClassLoader(ByteBuffer[] dexFiles, String librarySearchPath, ClassLoader parent) {
        super(parent);
        for (ByteBuffer dex : dexFiles) {
            ByteBuffer copy = dex.duplicate();
            byte[] bytes = new byte[copy.remaining()];
            copy.get(bytes);
            open(kept(bytes));
        }
    }

    private void open(File dex) {
        DexLoading.Loader loader = DexLoading.loader();
        if (loader == null || !dex.isFile()) return;
        try {
            // A bare .dex is zipped as a .cs3 is; a zip (.jar, .apk, .cs3) is taken as it is.
            if (!isZip(dex)) dex = kept(java.nio.file.Files.readAllBytes(dex.toPath()));
            files.add(loader.load(dex, getParent()));
        } catch (Exception e) {
            throw new IllegalStateException("cannot load " + dex.getName() + ": " + e, e);
        }
    }

    /** DEX given in memory, as a file named by its contents (so its conversion is found again), zipped as a .cs3 is. */
    private static File kept(byte[] bytes) {
        DexLoading.Loader loader = DexLoading.loader();
        if (loader == null) return new File("");
        try {
            StringBuilder name = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) name.append(String.format("%02x", b));
            File folder = loader.folder();
            folder.mkdirs();
            File file = new File(folder, name + ".dex.zip");
            if (!file.isFile()) {
                File building = new File(folder, name + ".tmp" + System.nanoTime());
                try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(building))) {
                    out.putNextEntry(new ZipEntry("classes.dex"));
                    out.write(bytes);
                    out.closeEntry();
                }
                if (!building.renameTo(file) && !file.isFile()) throw new IOException("cannot write " + file);
                building.delete();
            } else {
                file.setLastModified(System.currentTimeMillis());
            }
            return file;
        } catch (Exception e) {
            throw new IllegalStateException("cannot keep the code given: " + e, e);
        }
    }

    private static boolean isZip(File file) throws IOException {
        try (InputStream in = new java.io.FileInputStream(file)) {
            return in.read() == 'P' && in.read() == 'K';
        }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        for (ClassLoader file : files) {
            try {
                return file.loadClass(name);
            } catch (ClassNotFoundException e) {
                // the next file
            }
        }
        throw new ClassNotFoundException(name);
    }

    @Override
    protected URL findResource(String name) {
        for (ClassLoader file : files) {
            URL url = file.getResource(name);
            if (url != null) return url;
        }
        return null;
    }

    @Override
    protected Enumeration<URL> findResources(String name) throws IOException {
        List<URL> all = new ArrayList<>();
        for (ClassLoader file : files) all.addAll(Collections.list(file.getResources(name)));
        return Collections.enumeration(all);
    }

    public String findLibrary(String name) {
        return null;
    }

    @Override
    public String toString() {
        return getClass().getName() + files;
    }
}
