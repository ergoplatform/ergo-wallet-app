package org.ergoplatform

import junit.framework.TestCase
import java.util.concurrent.CancellationException

class ErgoFacadeNodeRetryTest : TestCase() {

    fun testBuildNodeBroadcastSequenceKeepsPreferredFirstAndDeduplicates() {
        assertEquals(
            listOf("https://preferred.example", "https://fallback.example"),
            buildNodeBroadcastSequence(
                " https://preferred.example/ ",
                listOf(
                    "https://preferred.example",
                    "https://fallback.example/",
                    "",
                    "https://fallback.example"
                )
            )
        )
    }

    fun testSendToFirstAvailableNodeFallsBackInOrder() {
        val attemptedNodes = mutableListOf<String>()

        val result = sendToFirstAvailableNode(listOf("preferred", "fallback", "unused")) {
            attemptedNodes.add(it)
            if (it == "preferred") throw IllegalStateException("unavailable")
            "tx-id"
        }

        assertEquals("tx-id", result)
        assertEquals(listOf("preferred", "fallback"), attemptedNodes)
    }

    fun testSendToFirstAvailableNodeStopsAfterPreferredSucceeds() {
        val attemptedNodes = mutableListOf<String>()

        val result = sendToFirstAvailableNode(listOf("preferred", "fallback")) {
            attemptedNodes.add(it)
            "tx-id"
        }

        assertEquals("tx-id", result)
        assertEquals(listOf("preferred"), attemptedNodes)
    }

    fun testSendToFirstAvailableNodeRethrowsLastFailure() {
        val firstFailure = IllegalStateException("first")
        val lastFailure = IllegalArgumentException("last")

        try {
            sendToFirstAvailableNode<String>(listOf("preferred", "fallback")) {
                if (it == "preferred") throw firstFailure else throw lastFailure
            }
            fail("Expected the final node failure")
        } catch (t: IllegalArgumentException) {
            assertSame(lastFailure, t)
        }
    }

    fun testNoConfiguredNodesDoesNotTryToSend() {
        val nodes = buildNodeBroadcastSequence(" ", listOf("", " / "))
        try {
            sendToFirstAvailableNode(nodes) { fail("Unexpected send") }
            fail("Expected a configuration error")
        } catch (e: IllegalStateException) {
            assertEquals("No node URL configured", e.message)
        }
    }

    fun testCancellationDoesNotBroadcastToAnotherNode() {
        val attemptedNodes = mutableListOf<String>()
        val cancelled = CancellationException("cancelled")
        try {
            sendToFirstAvailableNode<String>(listOf("preferred", "fallback")) {
                attemptedNodes.add(it)
                throw cancelled
            }
            fail("Expected cancellation")
        } catch (e: CancellationException) {
            assertSame(cancelled, e)
        }
        assertEquals(listOf("preferred"), attemptedNodes)
    }

    fun testInterruptionStopsRetriesAndPreservesInterruptFlag() {
        try {
            sendToFirstAvailableNode<String>(listOf("preferred", "fallback")) {
                if (it == "preferred") throw InterruptedException()
                fail("Unexpected fallback after interruption")
                "tx-id"
            }
            fail("Expected interruption")
        } catch (e: InterruptedException) {
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }
}
