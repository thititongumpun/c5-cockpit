package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareActivityTest {
    @Test fun link_firstUrlInTheSharedText() {
        assertEquals("https://maps.app.goo.gl/AbC12?g_st=ac", ShareActivity.link("ร้านกาแฟ\nhttps://maps.app.goo.gl/AbC12?g_st=ac"))
        assertEquals("https://www.google.com/maps/dir/13.8,100.5/x", ShareActivity.link("เส้นทาง https://www.google.com/maps/dir/13.8,100.5/x ครับ"))
        assertNull(ShareActivity.link("ไม่มีลิงก์"))
        assertNull(ShareActivity.link(null))
    }
}
