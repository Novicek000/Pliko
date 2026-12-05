package app.pliko.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeToolsTest {
    @Test
    fun parsesSmOutput() {
        val v = VolumeTools.parseVolumes("public:8,1 mounted 1234-ABCD\npublic:179,65 unmountable null\nprivate mounted null\n")
        assertEquals(listOf(PublicVolume("public:8,1", "mounted", "1234-ABCD"), PublicVolume("public:179,65", "unmountable", null)), v)
        assertTrue(v[0].mounted)
        assertEquals("/dev/block/vold/public:8,1", v[0].device)
    }

    @Test
    fun labelsAndScripts() {
        assertEquals("MOJ_PENDRIV", VolumeTools.cleanLabel("mój_pendrive!", FileSystem.FAT32))
        assertEquals("LODZ", VolumeTools.cleanLabel("Łódź", FileSystem.FAT32))
        val vol = PublicVolume("public:8,1", "mounted", "1234-ABCD")
        val s = VolumeTools.formatScript(vol, FileSystem.FAT32, "/system/bin/newfs_msdos", "Pendrive")
        assertTrue(s, s.contains("blockdev --getsize64 '/dev/block/vold/public:8,1'"))
        assertTrue(s, s.contains("/system/bin/newfs_msdos -F 32 -O android -c \$spc -L 'PENDRIVE' '/dev/block/vold/public:8,1' || exit 1"))
        assertTrue(s.startsWith("sm unmount public:8,1"))
        assertTrue(s.contains("sm mount public:8,1"))
        val e = VolumeTools.formatScript(vol, FileSystem.EXFAT, "/system/bin/mkfs.exfat", "")
        assertTrue(e, e.contains("/system/bin/mkfs.exfat '/dev/block/vold/public:8,1'"))
        val n = VolumeTools.formatScript(vol, FileSystem.NTFS, "/system/bin/mkntfs", "Dysk")
        assertTrue(n, n.contains("mkntfs -f -F -L 'Dysk'"))
        val x = VolumeTools.formatScript(vol, FileSystem.EXT4, "/system/bin/mke2fs", "dane")
        assertTrue(x, x.contains("mke2fs -F -t ext4 -L 'dane'"))
    }
}
