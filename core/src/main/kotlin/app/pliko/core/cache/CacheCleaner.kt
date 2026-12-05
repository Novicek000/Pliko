package app.pliko.core.cache

import java.io.File

/**
 * Deletes old temporary files from the app's cache folders.
 *
 * Files newer than [protectNewerThanMs] are always kept, so a file that is being
 * written or edited right now is never removed.
 */
class CacheCleaner(
    /** Top-level folders that manage their own size (e.g. the image cache). */
    private val skip: Set<String> = setOf("image_cache"),
    /** Default maximum age of a file. */
    private val maxAgeMs: Long = 3 * DAY,
    /** Maximum age per top-level folder, e.g. decrypted vault files go away quickly. */
    private val maxAgeFor: Map<String, Long> = mapOf("vault-open" to HOUR, "updates" to DAY, "compress" to DAY),
    /** When the cache is still bigger than this, the oldest files go first. */
    private val maxTotalBytes: Long = 300L * 1024 * 1024,
    private val protectNewerThanMs: Long = HOUR,
) {
    data class Result(val deletedFiles: Int, val freedBytes: Long, val remainingBytes: Long)

    fun clean(dirs: List<File>, now: Long = System.currentTimeMillis()): Result {
        var deleted = 0
        var freed = 0L
        val remaining = mutableListOf<File>()
        for (dir in dirs) {
            val tops = dir.listFiles() ?: continue
            for (top in tops) {
                if (top.name in skip) continue
                val limit = maxAgeFor[top.name] ?: maxAgeMs
                top.walkBottomUp().forEach { f ->
                    if (f.isFile) {
                        val age = now - f.lastModified()
                        if (age > limit && age > protectNewerThanMs) {
                            val size = f.length()
                            if (f.delete()) { deleted++; freed += size }
                        } else {
                            remaining += f
                        }
                    } else if (f != dir) {
                        f.delete() // only succeeds when empty
                    }
                }
            }
        }
        var total = remaining.sumOf { it.length() }
        if (total > maxTotalBytes) {
            for (f in remaining.sortedBy { it.lastModified() }) {
                if (total <= maxTotalBytes) break
                if (now - f.lastModified() <= protectNewerThanMs) continue
                val size = f.length()
                if (f.delete()) { deleted++; freed += size; total -= size }
            }
        }
        return Result(deleted, freed, total)
    }

    companion object {
        const val HOUR = 60L * 60 * 1000
        const val DAY = 24 * HOUR

        /** Size of everything under [dirs], skipping nothing. */
        fun size(dirs: List<File>): Long = dirs.sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
    }
}
