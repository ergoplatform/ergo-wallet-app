package org.ergoplatform.mosaik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MosaikAppUriTest {

    @Test
    fun getMosaikAppHttpUrlHandlesCaseInsensitiveScheme() {
        assertTrue(isMosaikAppUri("mosaikapp://example.com/app"))
        assertTrue(isMosaikAppUri("MOSAIKAPP://example.com/app"))
        assertTrue(isMosaikAppUri("MosaikApp://127.0.0.1:8080/app"))
        assertFalse(isMosaikAppUri("https://example.com/app"))

        assertEquals(
            "https://example.com/app",
            getMosaikAppHttpUrl("mosaikapp://example.com/app")
        )
        assertEquals(
            "https://example.com/app",
            getMosaikAppHttpUrl("MOSAIKAPP://example.com/app")
        )
        assertEquals(
            "https://example.com/app",
            getMosaikAppHttpUrl("MosaikApp://example.com/app")
        )
        assertEquals(
            "http://127.0.0.1:8080/app",
            getMosaikAppHttpUrl("MOSAIKAPP://127.0.0.1:8080/app")
        )
        assertEquals(
            "http://localhost:8080/app",
            getMosaikAppHttpUrl("MosaikApp://localhost:8080/app")
        )
    }
}
