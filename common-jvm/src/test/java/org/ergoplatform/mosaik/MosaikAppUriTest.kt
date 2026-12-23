package org.ergoplatform.mosaik

import org.junit.Assert.assertEquals
import org.junit.Test

class MosaikAppUriTest {

    @Test
    fun getMosaikAppHttpUrlTest() {
        assertEquals("https://example.com/App", getMosaikAppHttpUrl("mosaikapp://example.com/App"))
        assertEquals("https://example.com/App", getMosaikAppHttpUrl("MOSAIKAPP://example.com/App"))
        assertEquals("http://127.0.0.1:8080/", getMosaikAppHttpUrl("MosaikApp://127.0.0.1:8080/"))
    }
}
