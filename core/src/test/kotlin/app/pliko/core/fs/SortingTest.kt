package app.pliko.core.fs

import org.junit.Assert.assertEquals
import org.junit.Test

class SortingTest {
    private fun f(name: String, size: Long = 0, mod: Long = 0) = FileEntry(name, "/$name", false, size, mod)
    private fun d(name: String, mod: Long = 0) = FileEntry(name, "/$name", true, 0, mod, childCount = 0)

    @Test fun naturalNames() {
        val sorted = Sorting.sort(listOf(f("file10"), f("file2"), f("File1"), d("zeta"), d("Alpha")), SortOrder())
        assertEquals(listOf("Alpha", "zeta", "File1", "file2", "file10"), sorted.map { it.name })
    }

    @Test fun polishLetters() {
        val sorted = Sorting.sort(listOf(f("żaba"), f("zebra"), f("ćma"), f("cebula")), SortOrder())
        assertEquals(listOf("cebula", "ćma", "zebra", "żaba"), sorted.map { it.name })
    }

    @Test fun bySizeDescendingKeepsFoldersFirst() {
        val sorted = Sorting.sort(listOf(f("a", 5), f("b", 50), d("x")), SortOrder(SortField.SIZE, ascending = false))
        assertEquals(listOf("x", "b", "a"), sorted.map { it.name })
    }

    @Test fun byDate() {
        val sorted = Sorting.sort(listOf(f("a", mod = 3), f("b", mod = 1), f("c", mod = 2)), SortOrder(SortField.DATE))
        assertEquals(listOf("b", "c", "a"), sorted.map { it.name })
    }
}
