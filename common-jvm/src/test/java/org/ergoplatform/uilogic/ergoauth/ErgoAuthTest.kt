package org.ergoplatform.ergoauth

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class ErgoAuthTest {

    @Test
    fun requestWithUpperCaseScheme() {
        val server = MockWebServer()
        server.start()
        val host = "localhost:${server.port}"
        server.enqueue(MockResponse().setBody("{\"replyTo\":\"http://$host/reply\"}"))

        val request = getErgoAuthRequest("ERGOAUTH://$host/auth")
        assertEquals("http://$host", request.requestHost)
        assertEquals("http://$host/reply", request.replyToUrl)
        assertEquals("/auth", server.takeRequest().path)

        server.shutdown()
    }
}
