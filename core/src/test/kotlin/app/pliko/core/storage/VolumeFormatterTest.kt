package app.pliko.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeFormatterTest {
    /** Fake vold: a whole-disk volume that becomes a partition after `sm partition`. */
    private class FakeVold {
        var volumes = mutableListOf("public:253,80 mounted 0000-0000")
        val disks = mutableListOf("disk:253,80")
        val commands = mutableListOf<String>()
        fun exec(cmd: String): Pair<Int, String> {
            commands += cmd
            return when {
                cmd == "sm list-volumes public" -> 0 to volumes.joinToString("\n")
                cmd == "sm list-disks" -> 0 to disks.joinToString("\n")
                cmd.contains("sm partition disk:253,80 public") -> { volumes = mutableListOf("public:253,81 mounted 1111-2222"); 0 to "" }
                cmd.contains("mkfs") || cmd.contains("newfs_msdos") -> { volumes = mutableListOf("public:253,81 mounted 3333-4444"); 0 to "" }
                else -> 0 to ""
            }
        }
    }

    @Test
    fun repartitionsWholeDiskThenFormatsPartition() {
        val vold = FakeVold()
        val f = VolumeFormatter(vold::exec, sleep = {})
        val result = f.format(PublicVolume("public:253,80", "mounted", "0000-0000"), FileSystem.EXFAT, "/system/bin/mkfs.exfat", "X")
        assertEquals("public:253,81", result.id)
        assertTrue(vold.commands.any { it.contains("sm partition disk:253,80 public") })
        assertTrue(vold.commands.any { it.contains("mkfs.exfat 'X' '/dev/block/vold/public:253,81'") || it.contains("mkfs.exfat -n 'X' '/dev/block/vold/public:253,81'") })
    }

    @Test
    fun partitionFormatsDirectly() {
        val vold = FakeVold().apply { volumes = mutableListOf("public:8,1 mounted AAAA-BBBB"); disks.clear(); disks += "disk:8,0" }
        val f = VolumeFormatter({ cmd -> if (cmd.contains("newfs_msdos")) { vold.volumes = mutableListOf("public:8,1 mounted CCCC-DDDD"); 0 to "" } else vold.exec(cmd) }, sleep = {})
        val r = f.format(PublicVolume("public:8,1", "mounted", "AAAA-BBBB"), FileSystem.FAT32, "/system/bin/newfs_msdos", "pen")
        assertEquals("CCCC-DDDD", r.uuid)
        assertTrue(vold.commands.none { it.contains("sm partition") })
    }
}
