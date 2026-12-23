package org.ergoplatform.transactions

import org.ergoplatform.ErgoAmount
import org.ergoplatform.TokenAmount
import org.ergoplatform.persistance.AddressTransaction
import org.ergoplatform.persistance.AddressTransactionToken
import org.ergoplatform.persistance.TX_STATE_CONFIRMED_SECURE
import org.ergoplatform.uilogic.transactions.AddressTransactionWithTokens
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.StringWriter

class TransactionsExportTokenNameTest {

    @Test
    fun tokenNameIsQuoted() {
        val transaction = AddressTransaction(
            1, "address", "txId", 100, 0, ErgoAmount.ZERO, "a \"message\"", TX_STATE_CONFIRMED_SECURE
        )
        val token = AddressTransactionToken(
            1, "address", "txId", "tokenId", "Token \"A\"; new", TokenAmount(5, 0)
        )

        val writer = StringWriter()
        TransactionsExport.exportTransactions(
            listOf(AddressTransactionWithTokens(transaction, listOf(token)))
        ) { writer.buffered() }

        val tokenLine = writer.toString().lines()[1]
        assertEquals(
            "5;\"Token \"\"A\"\"; new\";tokenId;\"a \"\"message\"\"\"",
            tokenLine.split(";", limit = 5).last()
        )
    }
}
