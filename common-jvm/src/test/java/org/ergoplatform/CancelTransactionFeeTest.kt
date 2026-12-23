package org.ergoplatform

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.ergoplatform.appkit.Address
import org.ergoplatform.appkit.Parameters
import org.ergoplatform.explorer.client.model.InputInfo
import org.ergoplatform.explorer.client.model.OutputInfo
import org.ergoplatform.explorer.client.model.TransactionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CancelTransactionFeeTest {
    private val boxValue = Parameters.OneErg
    private val address = getPublicErgoAddressFromMnemonic(
        SigningSecrets(
            "slow silly start wash bundle suffer bulb ancient height spin express remind today effort helmet",
            false
        )
    )

    @Test
    fun cancelTransactionPaysHigherFee() {
        // the fee is raised by a tenth of the minimum fee, everything else is sent back
        assertEquals(
            listOf(boxValue - 1_100_000, 1_100_000),
            getCancelTransactionOutputs(orgTxFee = 1_000_000)
        )
        assertEquals(
            listOf(boxValue - 10_100_000, 10_100_000),
            getCancelTransactionOutputs(orgTxFee = 10_000_000)
        )

        // it is never below the minimum fee
        assertEquals(
            listOf(boxValue - Parameters.MinFee, Parameters.MinFee),
            getCancelTransactionOutputs(orgTxFee = 500_000)
        )
    }

    /**
     * @return values of the outputs of the transaction that cancels a transaction with one input
     */
    private fun getCancelTransactionOutputs(orgTxFee: Long): List<Long> {
        val transaction = TransactionInfo()
            .addInputsItem(
                InputInfo().boxId(HASH).address(address).value(boxValue).assets(emptyList())
            )
            .addOutputsItem(OutputInfo().address(getFeeAddressAsString()).value(orgTxFee))

        val node = MockWebServer()
        node.setDispatcher(NodeDispatcher())
        node.start()
        try {
            val prefs = TestPreferencesProvider().apply {
                prefNodeUrl = node.url("/").toString()
                prefExplorerApiUrl = node.url("/").toString()
                knownNodesList = emptyList() // the list was refreshed just now
            }
            val result =
                ErgoFacade.buildCancelTransaction(address, transaction, prefs, TestStringProvider())
            assertTrue(result.errorMsg, result.success)

            return ErgoFacade.deserializeUnsignedTxOffline(result.serializedTx!!).outputs
                .map { it.value }
        } finally {
            node.shutdown()
        }
    }

    /**
     * Answers like a node that knows the input box
     */
    private inner class NodeDispatcher : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.substringBefore('?')
            return when {
                path == "/info" -> jsonResponse(nodeInfo)
                path.startsWith("/blocks/lastHeaders/") ->
                    jsonResponse("[${header(100_000, HASH)}, ${header(100_001, PARENT_ID)}]")
                path == "/transactions/unconfirmed" -> jsonResponse("[]")
                path == "/utxo/byId/$HASH" -> jsonResponse(inputBox)
                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun jsonResponse(body: String) =
            MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    }

    private val nodeInfo = """{
        "network": "${getErgoNetworkType().verboseName}",
        "fullHeight": 100001,
        "headersHeight": 100001,
        "parameters": {
            "storageFeeFactor": 1250000,
            "minValuePerByte": 360,
            "maxBlockSize": 524288,
            "maxBlockCost": 1000000,
            "blockVersion": 4,
            "tokenAccessCost": 100,
            "inputCost": 2000,
            "dataInputCost": 100,
            "outputCost": 100
        }
    }"""

    private fun header(height: Int, parentId: String) = """{
        "id": "$HASH",
        "parentId": "$parentId",
        "height": $height,
        "version": 4,
        "timestamp": 1700000000000,
        "nBits": 19857408,
        "difficulty": 1,
        "votes": "000000",
        "adProofsRoot": "$HASH",
        "stateRoot": "${HASH}00",
        "transactionsRoot": "$HASH",
        "extensionHash": "$HASH",
        "powSolutions": { "pk": "$POINT", "w": "$POINT", "n": "0000000000000000", "d": 0 }
    }"""

    private val inputBox = """{
        "boxId": "$HASH",
        "value": $boxValue,
        "ergoTree": "${Address.create(address).toErgoContract().ergoTree.bytesHex()}",
        "assets": [],
        "creationHeight": 100000,
        "additionalRegisters": {},
        "transactionId": "$HASH",
        "index": 0
    }"""
}

private const val HASH = "78a76fb6c8ac11e7e9da01f2c916b82dd1220a370d7fcfe2df94caa675c21926"

// id that is calculated from the content of the first header
private const val PARENT_ID = "789dda50170ac64b75ba5d03c98d057bb5b0fc38238049e41b839694a050fcd8"
private const val POINT = "0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798"
