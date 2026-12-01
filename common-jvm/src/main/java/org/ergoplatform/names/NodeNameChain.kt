package org.ergoplatform.names

import org.ergoplatform.appkit.impl.InputBoxImpl
import org.ergoplatform.appkit.impl.ScalaBridge
import org.ergoplatform.restapi.client.ErgoTransactionOutput
import org.ergoplatform.restapi.client.InfoApi
import org.ergoplatform.restapi.client.UtxoApi
import scorex.util.encode.Base16
import java.io.IOException

/**
 * Reads names' boxes from the node the wallet is set to. The node's UTXO set holds confirmed boxes
 * only, so a box created by a transaction still in the mempool isn't there yet.
 *
 * A box's id is the hash of its contents. [NameChainBox.boxId] is worked out from the contents the
 * node sent, so a box altered on its way from the node no longer has the id the name resolver
 * named. The node clients are made when a name is looked up, so a node URL that isn't valid fails
 * the lookup, not the screen.
 */
class NodeNameChain(
    private val utxoApi: () -> UtxoApi,
    private val infoApi: () -> InfoApi,
) : NameChain {

    override fun getUnspentBox(boxId: String): NameChainBox? {
        val response = utxoApi().getBoxById(boxId).execute()
        if (response.code() == 404) return null
        if (!response.isSuccessful) throw IOException("Node answered ${response.code()}")

        return (response.body() ?: throw IOException("Node sent no box")).toNameChainBox()
    }

    override fun getHeight(): Int =
        infoApi().nodeInfo.execute().body()?.fullHeight ?: throw IOException("Node height unknown")

    private fun ErgoTransactionOutput.toNameChainBox(): NameChainBox {
        val box = try {
            // made from an ErgoBox, InputBoxImpl hashes the box for its id instead of taking boxId
            InputBoxImpl(ScalaBridge.isoErgoTransactionOutput().to(this))
        } catch (t: Throwable) {
            throw IOException("Node sent a box that can't be read: $t", t)
        }
        // every fact comes from the box the id is computed over, not from the node's JSON
        return NameChainBox(
            boxId = box.id.toString(),
            ergoTree = Base16.encode(box.ergoTree.bytes()),
            creationHeight = box.creationHeight,
            tokens = box.tokens.map { it.id.toString() to it.value },
            // registers are densely packed from R4
            registers = box.registers.withIndex().associate { (i, value) -> "R${i + 4}" to value.toHex() },
        )
    }
}
