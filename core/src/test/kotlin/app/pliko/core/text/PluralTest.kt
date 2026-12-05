package app.pliko.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class PluralTest {
    @Test fun polish() {
        assertEquals(PluralForm.MANY, Plural.polish(0))
        assertEquals(PluralForm.ONE, Plural.polish(1))
        assertEquals(PluralForm.FEW, Plural.polish(2))
        assertEquals(PluralForm.FEW, Plural.polish(4))
        assertEquals(PluralForm.MANY, Plural.polish(5))
        assertEquals(PluralForm.MANY, Plural.polish(12))
        assertEquals(PluralForm.MANY, Plural.polish(14))
        assertEquals(PluralForm.FEW, Plural.polish(22))
        assertEquals(PluralForm.MANY, Plural.polish(111))
        assertEquals(PluralForm.FEW, Plural.polish(1003))
    }
}
