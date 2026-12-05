package app.pliko.core.fs

import org.junit.Test
import org.junit.Assert.assertEquals

class RootPathsTest {
    @Test
    fun mapsSharedStorage() {
        assertEquals("/data/media/0/Android/data/com.x", RootPaths.toRoot("/storage/emulated/0/Android/data/com.x"))
        assertEquals("/data/media/0/Android/obb", RootPaths.toRoot("/sdcard/Android/obb/"))
        assertEquals("/data/media/10", RootPaths.toRoot("/storage/emulated/10"))
        assertEquals("/mnt/media_rw/1A2B-3C4D/Android/data", RootPaths.toRoot("/storage/1A2B-3C4D/Android/data"))
        assertEquals("/system/etc", RootPaths.toRoot("/system/etc"))
    }

    @Test
    fun mapsBack() {
        assertEquals("/storage/emulated/0/Android/data/com.x/f.txt", RootPaths.fromRoot("/data/media/0/Android/data/com.x/f.txt"))
        assertEquals("/storage/1A2B-3C4D/Android", RootPaths.fromRoot("/mnt/media_rw/1A2B-3C4D/Android"))
        for (p in listOf("/storage/emulated/0/Android/data/a/b", "/storage/ABCD-1234/Android/obb/x")) {
            assertEquals(p, RootPaths.fromRoot(RootPaths.toRoot(p)))
        }
    }
}
