package org.ergoplatform.names

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.ergoplatform.ApiServiceManager
import org.ergoplatform.appkit.impl.InputBoxImpl
import org.ergoplatform.appkit.impl.ScalaBridge
import org.ergoplatform.isErgoMainNet
import org.ergoplatform.names.NameLookupException.Reason
import org.ergoplatform.restapi.client.ErgoTransactionOutput
import org.ergoplatform.restapi.client.InfoApi
import org.ergoplatform.restapi.client.UtxoApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.mock
import java.security.MessageDigest

/**
 * Runs [NameService] and [NodeNameChain] against a local server playing the name resolver and the
 * node. The boxes and answers were read from mainnet at height 1,928,882, the registrar box and
 * both record boxes unspent at that height, so the proofs check against the real directory.
 */
class NameServiceTest {
    private val server = MockWebServer()
    private var wasMainNet = isErgoMainNet

    /** Resolver answers by name: status code and body. */
    private val answers = HashMap<String, Pair<Int, String>>()

    /** Unspent boxes by id, as the node serves them. */
    private val boxes = HashMap<String, String>()
    private var height = HEIGHT
    private var nodeDown = false
    private val resolverRequests = ArrayList<String>()

    @Before
    fun setUp() {
        wasMainNet = isErgoMainNet
        isErgoMainNet = true

        answers[ACO] = 200 to fixture("resolve-aco.json")
        answers[HQ3R] = 200 to fixture("resolve-hq3r.json")
        answers[NOT_REGISTERED] = 404 to fixture("resolve-not-registered.json")
        listOf("registrar-box.json", "record-box-aco.json", "record-box-hq3r.json").forEach {
            val box = fixture(it)
            boxes[json(box)["boxId"].asString] = box
        }

        server.setDispatcher(object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl
                val path = url.encodedPath()
                return when {
                    path.endsWith("/v1/resolve") -> {
                        val name = url.queryParameter("name")!!
                        resolverRequests.add(path)
                        answers[name]?.let { (code, body) -> response(code, body) }
                            ?: response(404, "{}")
                    }

                    nodeDown -> response(503, "")
                    path == "/info" -> response(200, """{"fullHeight": $height}""")
                    path.startsWith("/utxo/byId/") ->
                        boxes[path.removePrefix("/utxo/byId/")]?.let { response(200, it) }
                            ?: response(404, """{"error": 404, "reason": "not-found"}""")

                    else -> response(404, "")
                }
            }
        })
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        isErgoMainNet = wasMainNet
    }

    private fun service(resolverUrl: String = server.url("/api").toString()): NameService {
        val nodeUrl = server.url("/").toString()
        return NameService(
            resolverUrl,
            NodeNameChain(
                { ApiServiceManager.buildRetrofitForNode(UtxoApi::class.java, nodeUrl) },
                { ApiServiceManager.buildRetrofitForNode(InfoApi::class.java, nodeUrl) },
            )
        )
    }

    private fun resolve(input: String) = runBlocking { service().resolve(input) }

    private fun assertFails(reason: Reason, input: String = ACO) {
        try {
            val result = resolve(input)
            fail("Expected $reason, got $result")
        } catch (e: NameLookupException) {
            assertEquals(e.message, reason, e.reason)
        }
    }

    @Test
    fun pinsRegistrarV6AndNameRecordV3() {
        assertEquals(NameRegistry.REGISTRAR_TREE_HASH, sha256(box(REGISTRAR_BOX_ID)["ergoTree"].asString))
        assertEquals(NameRegistry.RECORD_TREE_HASH, sha256(box(ACO_BOX_ID)["ergoTree"].asString))
        val asset = box(REGISTRAR_BOX_ID)["assets"].asJsonArray[0].asJsonObject
        assertEquals(NameRegistry.REGISTRY_NFT_ID, asset["tokenId"].asString)
    }

    @Test
    fun looksNamesUpInTheRegistrarsDirectory() {
        val directory = box(REGISTRAR_BOX_ID)["additionalRegisters"].asJsonObject["R5"].asString
        val proof = answerOf(ACO)["proof"].asString
        assertEquals(answerOf(ACO)["tokenId"].asString, lookUpNameInDirectory(directory, proof, ACO))
        assertEquals(null, lookUpNameInDirectory(directory, answerOf(NOT_REGISTERED)["proof"].asString, NOT_REGISTERED))
        // the vectors of the MobiVM smoke test (ios/src/test)
        assertTrue(runCatching { lookUpNameInDirectory(directory, proof.replaceRange(100, 102, "00"), ACO) }.isFailure)
        assertTrue(runCatching { lookUpNameInDirectory("0e0100", proof, ACO) }.isFailure)
    }

    @Test
    fun resolvesNamesTheDirectoryAndRecordBoxConfirm() {
        assertEquals(NameResolution.Resolved(ACO, ACO_ADDRESS, EXPIRY, HEIGHT), resolve(ACO))
        assertEquals(NameResolution.Resolved(HQ3R, HQ3R_ADDRESS, EXPIRY, HEIGHT), resolve(HQ3R))
        assertEquals(ACO_ADDRESS, (resolve("  Aco.ERG ") as NameResolution.Resolved).address)
    }

    @Test
    fun takesAddressAndExpiryFromTheRecordBoxNotTheAnswer() {
        editAnswer(ACO) {
            addProperty("address", HQ3R_ADDRESS)
            addProperty("expiryHeight", 9_999_999)
        }
        assertEquals(NameResolution.Resolved(ACO, ACO_ADDRESS, EXPIRY, HEIGHT), resolve(ACO))
    }

    @Test
    fun confirmsANameIsNotRegisteredByTheDirectorysAbsenceProof() {
        assertEquals(
            NameResolution.Unresolved(NOT_REGISTERED, NameResolution.Status.NOT_REGISTERED),
            resolve(NOT_REGISTERED)
        )
    }

    @Test
    fun doesNotTakeTheResolversWordThatARegisteredNameIsNot() {
        // a resolver hiding aco.erg can only send the proof that shows it, and no record box
        answers[ACO] = 404 to json(fixture("resolve-not-registered.json")).apply {
            addProperty("name", ACO)
            addProperty("proof", answerOf(ACO)["proof"].asString)
        }.toString()
        assertFails(Reason.UNVERIFIED)

        // nor does another name's absence proof say anything about aco.erg
        answers[ACO] = 404 to json(fixture("resolve-not-registered.json")).apply {
            addProperty("name", ACO)
        }.toString()
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun failsOnAnAnswerWithoutAProof() {
        editAnswer(NOT_REGISTERED) { remove("proof") }
        assertFails(Reason.UNVERIFIED, NOT_REGISTERED)
        editAnswer(ACO) { remove("proof") }
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsAResolverPointingToAnotherRecordBox() {
        editAnswer(ACO) { addProperty("recordBoxId", HQ3R_BOX_ID) }
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsAResolverPointingToAnotherRegistrarBox() {
        editAnswer(ACO) { addProperty("registrarBoxId", ACO_BOX_ID) }
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsAProofOfAnotherNameOrAnAlteredProof() {
        editAnswer(ACO) { addProperty("proof", answerOf(HQ3R)["proof"].asString) }
        assertFails(Reason.UNVERIFIED)

        val proof = answerOf(HQ3R)["proof"].asString
        val flipped = proof.substring(0, 100) +
                (proof[100].digitToInt(16) xor 1).toString(16) + proof.substring(101)
        editAnswer(HQ3R) { addProperty("proof", flipped) }
        assertFails(Reason.UNVERIFIED, HQ3R)
    }

    @Test
    fun rejectsABoxAlteredOnItsWayFromTheNode() {
        // aco.erg's record box with hq3r.erg's address, under the id the resolver named
        editBox(ACO_BOX_ID) { register("R5", box(HQ3R_BOX_ID)["additionalRegisters"].asJsonObject["R5"].asString) }
        assertFails(Reason.UNVERIFIED)
        boxes[ACO_BOX_ID] = fixture("record-box-aco.json")

        editBox(REGISTRAR_BOX_ID) { addProperty("value", 1_000_000_000L) }
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsAForgedRecordBox() {
        // the same contract and registers, but a token minted to look like the record NFT
        pointToRecordBox(ACO, forgeBox(ACO_BOX_ID) {
            add("assets", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("tokenId", "ee".repeat(32))
                    addProperty("amount", 1)
                })
            })
        })
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsARecordBoxNotGuardedByTheRecordContract() {
        // the record NFT in a box anyone holding the key can spend
        pointToRecordBox(ACO, forgeBox(ACO_BOX_ID) { addProperty("ergoTree", P2PK_TREE) })
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsARecordForAnotherName() {
        pointToRecordBox(ACO, forgeBox(ACO_BOX_ID) {
            register("R7", box(HQ3R_BOX_ID)["additionalRegisters"].asJsonObject["R7"].asString)
        })
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsARecordWithoutAPayableAddress() {
        pointToRecordBox(ACO, forgeBox(ACO_BOX_ID) { register("R5", "0e0100") })
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsARegistrarThatIsNotTheRegistry() {
        val forged = forgeBox(REGISTRAR_BOX_ID) {
            getAsJsonArray("assets").add(JsonObject().apply {
                addProperty("tokenId", "ee".repeat(32))
                addProperty("amount", 5)
            })
        }
        editAnswer(ACO) { addProperty("registrarBoxId", forged) }
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsARegistrarWithAnotherDirectory() {
        val directory = box(REGISTRAR_BOX_ID)["additionalRegisters"].asJsonObject["R5"].asString
        val forged = forgeBox(REGISTRAR_BOX_ID) { register("R5", directory.replaceRange(10, 12, "00")) }
        editAnswer(ACO) { addProperty("registrarBoxId", forged) }
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun treatsARecordAsExpiredAtTheWalletsOwnHeight() {
        height = EXPIRY.toInt()
        assertEquals(NameResolution.Unresolved(ACO, NameResolution.Status.EXPIRED), resolve(ACO))
    }

    @Test
    fun paysOnlyANameTheResolverSaysResolvesToo() {
        // the record box runs to 2,191,710 and the node says 1,928,882, but a node on plain HTTP
        // could have been made to say a lower height than the resolver saw
        for ((status, expected) in listOf(
            "expired" to NameResolution.Status.EXPIRED,
            "invalid" to NameResolution.Status.INVALID,
        )) {
            answers[ACO] = 404 to json(fixture("resolve-aco.json")).apply {
                addProperty("status", status)
            }.toString()
            assertEquals(NameResolution.Unresolved(ACO, expected), resolve(ACO))
        }

        // nor is a name the directory holds "not registered" on the resolver's word
        answers[ACO] = 404 to json(fixture("resolve-aco.json")).apply {
            addProperty("status", "not_registered")
        }.toString()
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun rejectsAnExpiryTheContractCantProduce() {
        pointToRecordBox(ACO, forgeBox(ACO_BOX_ID) {
            addProperty("creationHeight", EXPIRY - NameRegistry.MAX_EXPIRY_AHEAD - 1)
        })
        assertEquals(NameResolution.Unresolved(ACO, NameResolution.Status.INVALID), resolve(ACO))
    }

    @Test
    fun asksAgainLaterWhenABoxWasSpentSinceTheResolverReadTheChain() {
        boxes.remove(ACO_BOX_ID)
        assertFails(Reason.UNAVAILABLE)
        boxes.remove(REGISTRAR_BOX_ID)
        assertFails(Reason.UNAVAILABLE, HQ3R)
    }

    @Test
    fun failsWhenTheChainOrTheResolverCantBeRead() {
        nodeDown = true
        assertFails(Reason.UNAVAILABLE)
        nodeDown = false

        answers[ACO] = 500 to "<html>Bad gateway</html>"
        assertFails(Reason.UNAVAILABLE)
        // a 404 that doesn't say why isn't from a name resolver
        answers[ACO] = 404 to "{}"
        assertFails(Reason.UNAVAILABLE)
    }

    @Test
    fun failsOnAnswersThatDontFit() {
        editAnswer(ACO) { addProperty("name", HQ3R) }
        assertFails(Reason.UNVERIFIED)
        answers[ACO] = 200 to fixture("resolve-aco.json")

        editAnswer(ACO) { addProperty("registry", "v5") }
        assertFails(Reason.UNVERIFIED)
        answers[ACO] = 200 to fixture("resolve-aco.json")

        editAnswer(ACO) { addProperty("recordBoxId", "not a box id") }
        assertFails(Reason.UNVERIFIED)
    }

    @Test
    fun failsTheLookupNotTheCallerOnANodeUrlThatIsNotValid() {
        // Connection settings take a node URL without a scheme
        val resolver = ApiServiceManager(
            mock(), "127.0.0.1:9053", false, mock(), server.url("/api").toString()
        ).nameResolver
        try {
            runBlocking { resolver.resolve(ACO) }
            fail("Resolved without a node")
        } catch (e: NameLookupException) {
            assertEquals(Reason.UNAVAILABLE, e.reason)
        }
    }

    @Test
    fun asksTheResolverInSettings() {
        val result = runBlocking { service(server.url("/other/api/").toString()).resolve(ACO) }
        assertEquals(ACO_ADDRESS, (result as NameResolution.Resolved).address)
        assertEquals(listOf("/other/api/v1/resolve"), resolverRequests)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesInputThatIsNotAName() {
        resolve(ACO_ADDRESS)
    }

    private fun fixture(file: String): String =
        javaClass.getResourceAsStream("/names/$file")!!.reader().use { it.readText() }

    private fun json(text: String): JsonObject = Gson().fromJson(text, JsonObject::class.java)

    private fun answerOf(name: String) = json(answers[name]!!.second)

    private fun box(boxId: String) = json(boxes[boxId]!!)

    private fun editAnswer(name: String, edit: JsonObject.() -> Unit) {
        val (code, body) = answers[name]!!
        answers[name] = code to json(body).apply(edit).toString()
    }

    /** Changes a box but serves it under its old id, as a node or a connection to it could. */
    private fun editBox(boxId: String, edit: JsonObject.() -> Unit) {
        boxes[boxId] = box(boxId).apply(edit).toString()
    }

    /**
     * A copy of a box with [edit] made, served under the id its contents hash to, like a box anyone
     * can make on chain. Returns its id.
     */
    private fun forgeBox(boxId: String, edit: JsonObject.() -> Unit): String {
        val forged = box(boxId).apply(edit)
        val output = Gson().fromJson(forged, ErgoTransactionOutput::class.java)
        val id = InputBoxImpl(ScalaBridge.isoErgoTransactionOutput().to(output)).id.toString()
        assertTrue(id != boxId)
        boxes[id] = forged.apply { addProperty("boxId", id) }.toString()
        return id
    }

    /** The resolver points [name] to [boxId], a box it didn't get from the registrar's directory. */
    private fun pointToRecordBox(name: String, boxId: String) =
        editAnswer(name) { addProperty("recordBoxId", boxId) }

    private fun JsonObject.register(register: String, value: String) =
        getAsJsonObject("additionalRegisters").addProperty(register, value)

    private fun response(code: Int, body: String) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json")
            .setBody(body)

    private fun sha256(hex: String): String =
        MessageDigest.getInstance("SHA-256").digest(
            hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        ).joinToString("") { "%02x".format(it) }

    private companion object {
        const val ACO = "aco.erg"
        const val HQ3R = "hq3r.erg"
        const val NOT_REGISTERED = "zz-not-registered-9.erg"
        const val ACO_ADDRESS = "9hpu8DGHQSE4Myea9DkimHpWBvBu8AMwLBSuNcuS4HNBE2TAQno"
        const val HQ3R_ADDRESS = "9gvDVNy1XvDeFoi4ZHn5v6u3tFRECMXGKbwuHbijJu6Z2hLQTQz"
        const val REGISTRAR_BOX_ID = "04b8902db0717749853b28b5692b3877b1c75ca2a327f5ce722bb3dd47e38830"
        const val ACO_BOX_ID = "b9bf99f165d74455c536d257feea4a57bab05bdb6d178641361825cb6c86c981"
        const val HQ3R_BOX_ID = "e6a9d1018b91b9602299f5e862313b5f2363253a84accb9cb9b58b285cd16a0b"
        const val EXPIRY = 2_191_710L
        const val HEIGHT = 1_928_882

        /** P2PK of aco.erg's address. */
        const val P2PK_TREE = "0008cd03b39785e7aed3c4f40ea2121997858623c3a56b41e8b666abbf2a59557a8ae551"
    }
}
