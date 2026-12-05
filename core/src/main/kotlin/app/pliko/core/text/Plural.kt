package app.pliko.core.text

enum class PluralForm { ONE, FEW, MANY }

object Plural {
    /** Polish plural rules: 1 element, 2-4 elementy (but 12-14 elementów), 0/5+ elementów. */
    fun polish(n: Long): PluralForm {
        val abs = if (n < 0) -n else n
        if (abs == 1L) return PluralForm.ONE
        val mod10 = abs % 10
        val mod100 = abs % 100
        return if (mod10 in 2..4 && mod100 !in 12..14) PluralForm.FEW else PluralForm.MANY
    }
}
