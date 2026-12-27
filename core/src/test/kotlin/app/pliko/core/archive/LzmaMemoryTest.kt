package app.pliko.core.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tukaani.xz.LZMA2Options

class LzmaMemoryTest {
    @Test
    fun packersRunningTogetherShareTheMemory() {
        val limit = 115L shl 20
        LzmaMemory.use(limit) { first ->
            assertEquals(LZMA2Options.DICT_SIZE_DEFAULT, first.dictSize)
            LzmaMemory.use(limit) { second ->
                assertTrue((first.encoderMemoryUsage + second.encoderMemoryUsage) * 1024L <= limit)
                LzmaMemory.use(limit) { third -> assertTrue(third.encoderMemoryUsage < 4096) }
            }
        }
        runCatching { LzmaMemory.use<Unit>(limit) { error("failed") } }
        // All of it is free again.
        LzmaMemory.use(limit) { assertEquals(LZMA2Options.DICT_SIZE_DEFAULT, it.dictSize) }
    }
}
