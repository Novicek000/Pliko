package app.pliko.core.fs

import java.text.Collator
import java.util.Locale

enum class SortField { NAME, DATE, SIZE, TYPE }

data class SortOrder(val field: SortField = SortField.NAME, val ascending: Boolean = true)

object Sorting {
    private val collator: Collator = Collator.getInstance(Locale("pl", "PL")).apply {
        strength = Collator.SECONDARY
    }

    /** Natural comparison: "file2" < "file10", locale-aware for the rest. */
    fun compareNames(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
            } else {
                val si = i
                val sj = j
                while (i < a.length && !a[i].isDigit()) i++
                while (j < b.length && !b[j].isDigit()) j++
                val c = collator.compare(a.substring(si, i), b.substring(sj, j))
                if (c != 0) return c
            }
        }
        return (a.length - i) - (b.length - j)
    }

    /** Folders always come first, like in the original app. */
    fun sort(entries: List<FileEntry>, order: SortOrder): List<FileEntry> {
        val byName = Comparator<FileEntry> { x, y -> compareNames(x.name, y.name) }
        val primary: Comparator<FileEntry> = when (order.field) {
            SortField.NAME -> byName
            SortField.DATE -> compareBy<FileEntry> { it.lastModified }.then(byName)
            SortField.SIZE -> compareBy<FileEntry> { if (it.isDirectory) it.childCount.toLong() else it.size }.then(byName)
            SortField.TYPE -> compareBy<FileEntry> { it.extension }.then(byName)
        }
        val directed = if (order.ascending) primary else primary.reversed()
        return entries.sortedWith(compareBy<FileEntry> { !it.isDirectory }.then(directed))
    }
}
