package org.ergoplatform.ergoauth

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.ergoplatform.transactions.MessageSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ErgoAuthTest {

    @Test
    fun getErgoAuthRequestSupportsUppercaseSchemeAndMessageOnlyResponse() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"userMessage":"Session expired","messageSeverity":"WARNING"}"""
            )
        )
        server.start()
        try {
            val hostAndPort = "localhost:${server.port}"
            val request = getErgoAuthRequest("ERGOAUTH://$hostAndPort/auth")

            assertEquals("Session expired", request.userMessage)
            assertEquals(MessageSeverity.WARNING, request.messageSeverity)
            assertNull(request.replyToUrl)
            assertEquals("http://$hostAndPort", request.requestHost)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getErgoAuthRequestComparesReplyHostCaseInsensitivelyAndRejectsMismatch() {
        val server = MockWebServer()
        server.start()
        try {
            val port = server.port
            val upperReplyUrl = "HTTP://LOCALHOST:$port/callback"
            val mismatchReplyUrl = "http://other.example.com/callback"
            val prefixSpoofReplyUrl = "http://localhost:$port.evil.example/callback"

            server.enqueue(
                MockResponse().setBody(
                    """{"signingMessage":"login","replyTo":"$upperReplyUrl"}"""
                )
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"signingMessage":"login","replyTo":"$mismatchReplyUrl"}"""
                )
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"signingMessage":"login","replyTo":"$prefixSpoofReplyUrl"}"""
                )
            )

            val okRequest = getErgoAuthRequest("ErgoAuth://localhost:$port/auth")
            assertEquals(upperReplyUrl, okRequest.replyToUrl)

            val mismatchThrew = try {
                getErgoAuthRequest("ergoauth://localhost:$port/auth")
                false
            } catch (e: IllegalStateException) {
                true
            }
            assertTrue("Expected mismatched replyTo host to throw IllegalStateException", mismatchThrew)

            val spoofThrew = try {
                getErgoAuthRequest("ergoauth://localhost:$port/auth")
                false
            } catch (e: IllegalStateException) {
                true
            }
            assertTrue("Expected host prefix mismatch to throw IllegalStateException", spoofThrew)
        } finally {
            server.shutdown()
        }
    }
}
