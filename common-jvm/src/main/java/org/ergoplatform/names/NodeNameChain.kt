package org.ergoplatform.names

import org.ergoplatform.restapi.client.ErgoTransactionOutput
import org.ergoplatform.restapi.client.InfoApi
import org.ergoplatform.restapi.client.UtxoApi
import java.io.IOException

/**
 * Reads names' boxes from the node the wallet is set to. The node's UTXO set holds confirmed boxes
 * only, so a box created by a transaction still in the mempool isn't there yet.
 */
class NodeNameChain(private val utxoApi: UtxoApi, private val infoApi: InfoApi) : NameChain {

    override fun getUnspentBox(boxId: String): NameChainBox? {
        val response = utxoApi.getBoxById(boxId).execute()
        if (response.code() == 404) return null
        if (!response.isSuccessful) throw IOException("Node answered ${response.code()}")

        return (response.body() ?: throw IOException("Node sent no box")).toNameChainBox()
    }

    override fun getHeight(): Int =
        infoApi.nodeInfo.execute().body()?.fullHeight ?: throw IOException("Node height unknown")

    private fun ErgoTransactionOutput.toNameChainBox() = NameChainBox(
        boxId = boxId,
        ergoTree = ergoTree,
        creationHeight = creationHeight,
        tokens = assets.orEmpty().map { it.tokenId to it.amount },
        registers = additionalRegisters.orEmpty(),
    )
}
