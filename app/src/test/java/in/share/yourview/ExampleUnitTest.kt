package `in`.share.yourview

import `in`.share.yourview.data.PinParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `extractPin parses yourview share and sharing URLs`() {
        assertEquals("YV84K2", PinParser.extractPin("https://yourview.in/share/?pin=yv84k2"))
        assertEquals("AB12CD", PinParser.extractPin("https://yourview.in/sharing/?foo=1&pin=ab12cd"))
        assertEquals("ZX90QW", PinParser.extractPin("zx90qw"))
        assertNull(PinParser.extractPin("https://yourview.in/share/?pin=123"))
        assertTrue(PinParser.isValidPin("YV84K2"))
    }
}
