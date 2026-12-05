package app.pliko.core.fs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PathUtilsTest {
    @Test fun normalize() {
        assertEquals("/a/b", PathUtils.normalize("/a//b/"))
        assertEquals("/a", PathUtils.normalize("/a/b/.."))
        assertEquals("/", PathUtils.normalize("/.."))
    }

    @Test fun parent() {
        assertEquals("/storage/emulated", PathUtils.parent("/storage/emulated/0"))
        assertEquals("/", PathUtils.parent("/storage"))
        assertNull(PathUtils.parent("/"))
    }

    @Test fun descendant() {
        assertTrue(PathUtils.isSameOrDescendant("/a/b", "/a/b/c"))
        assertTrue(PathUtils.isSameOrDescendant("/a/b", "/a/b"))
        assertFalse(PathUtils.isSameOrDescendant("/a/b", "/a/bc"))
        assertTrue(PathUtils.isSameOrDescendant("/", "/x"))
    }

    @Test fun segments() {
        val s = PathUtils.segmentsBelow("/storage/emulated/0", "/storage/emulated/0/DCIM/Camera")
        assertEquals(listOf("DCIM" to "/storage/emulated/0/DCIM", "Camera" to "/storage/emulated/0/DCIM/Camera"), s)
        assertTrue(PathUtils.segmentsBelow("/storage/emulated/0", "/storage/emulated/0").isEmpty())
    }
}
