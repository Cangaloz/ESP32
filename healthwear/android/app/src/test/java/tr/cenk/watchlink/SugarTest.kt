package tr.cenk.watchlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SugarTest {
    @Test fun convertsLikeHealthWear() {
        assertEquals(5.5f, Sugar.mmol(55), 0.001f)
        assertEquals(99f, Sugar.mgdl(55), 0.001f)
        assertTrue(Sugar.valid(11)); assertTrue(Sugar.valid(250))
        assertFalse(Sugar.valid(0)); assertFalse(Sugar.valid(10))
    }
}
