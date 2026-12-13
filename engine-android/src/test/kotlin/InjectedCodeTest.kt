package dev.akash.cs3engine.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** The files an extension added to the app's class loader, read from how Android writes the loader (a Mi Box's, 1.0.0). */
class InjectedCodeTest {
    private val base = "/data/app/com.streamlah.app-aE7npnfmAraTSeQmDvDH8A==/base.apk"
    private val compat = "/data/user/0/com.streamlah.app/files/AniyomiCompat/AniyomiCompat.apk"

    @Test fun `an extension's APK in the app's loader is found`() {
        val loader = "dalvik.system.PathClassLoader[DexPathList[[zip file \"$base\", zip file \"$compat\"]," +
            "nativeLibraryDirectories=[/data/app/com.streamlah.app-aE7npnfmAraTSeQmDvDH8A==/lib/arm, zip file \"$base!/lib/armeabi-v7a\", /system/lib]]]"
        assertEquals(listOf(compat), InjectedCode.added(loader, listOf(base)))
    }

    @Test fun `the app's own files alone are nothing added`() {
        val split = "/data/app/com.streamlah.app-x/split_config.arm64_v8a.apk"
        val loader = "dalvik.system.PathClassLoader[DexPathList[[zip file \"$base\", zip file \"$split\"],nativeLibraryDirectories=[/system/lib64]]]"
        assertEquals(emptyList<String>(), InjectedCode.added(loader, listOf(base, split)))
    }

    @Test fun `a bare dex file counts too`() {
        val loader = "dalvik.system.PathClassLoader[DexPathList[[zip file \"$base\", dex file \"/data/user/0/com.streamlah.app/files/x.dex\"],nativeLibraryDirectories=[]]]"
        assertEquals(listOf("/data/user/0/com.streamlah.app/files/x.dex"), InjectedCode.added(loader, listOf(base)))
    }
}
