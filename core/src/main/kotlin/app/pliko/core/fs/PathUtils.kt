package app.pliko.core.fs

object PathUtils {
    fun normalize(path: String): String {
        val parts = ArrayDeque<String>()
        for (p in path.split('/')) {
            when (p) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(p)
            }
        }
        return "/" + parts.joinToString("/")
    }

    fun join(dir: String, name: String): String = normalize("$dir/$name")

    fun parent(path: String): String? {
        val n = normalize(path)
        if (n == "/") return null
        val idx = n.lastIndexOf('/')
        return if (idx <= 0) "/" else n.substring(0, idx)
    }

    fun name(path: String): String = normalize(path).substringAfterLast('/')

    /** True when [child] is [parent] itself or lies somewhere below it. */
    fun isSameOrDescendant(parent: String, child: String): Boolean {
        val p = normalize(parent)
        val c = normalize(child)
        return c == p || c.startsWith(if (p == "/") "/" else "$p/")
    }

    /**
     * Breadcrumb segments below [root]: for root=/storage/emulated/0 and
     * path=/storage/emulated/0/DCIM/Camera returns [DCIM -> .../DCIM, Camera -> .../Camera].
     */
    fun segmentsBelow(root: String, path: String): List<Pair<String, String>> {
        val r = normalize(root)
        val p = normalize(path)
        if (!isSameOrDescendant(r, p) || r == p) return emptyList()
        val rest = p.removePrefix(if (r == "/") "/" else "$r/")
        var current = r
        return rest.split('/').map { seg ->
            current = join(current, seg)
            seg to current
        }
    }
}
