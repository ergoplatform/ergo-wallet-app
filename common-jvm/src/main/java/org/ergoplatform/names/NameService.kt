package org.ergoplatform.names

import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ergoplatform.api.OkHttpSingleton
import org.ergoplatform.appkit.Address
import org.ergoplatform.appkit.ErgoValue
import org.ergoplatform.appkit.NetworkType
import scorex.crypto.hash.Blake2b256
import scorex.util.encode.Base16
import sigma.Coll
import sigmastate.eval.CAvlTreeVerifier
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/*
 * Mew Names (`alice.erg`, `alice.ergo`), https://names.mewfinance.com. A name resolver (Mew
 * Finance's by default, or any server running its open-source service) points to the registrar
 * box and the name's record box, with a proof from the registrar's directory of names. The wallet
 * reads both boxes from its own node and takes every fact from them, so a resolver can't answer
 * anything the chain doesn't say. A box's id is the hash of its contents, so the node, or anyone
 * between it and the wallet, can't alter the boxes the resolver named either: it can only say
 * whether they are unspent, and how high the chain is. Since only the node gives the height, a name
 * pays only if the resolver says it resolves too.
 */

const val DEFAULT_NAME_SERVICE_URL = "https://names.mewfinance.com/api"

/** About 30 days. */
const val NAME_EXPIRY_WARNING_BLOCKS = 21_600

/** The canonical Mew Names registry, pinned in the app. */
object NameRegistry {
    /** `registry` in the resolver's answers. */
    const val ID = "v6"

    /** NFT held by the registrar box, the only one of its kind. */
    const val REGISTRY_NFT_ID = "741b10bf6847e4272f11326466273ac974fb1d36473ed86e747836e4893a553e"

    /**
     * SHA-256 of Registrar V6's ErgoTree bytes, which is compiled with its registry NFT id,
     * operator key and open height.
     */
    const val REGISTRAR_TREE_HASH =
        "6558ca9b3f56e3f000ba3881217a833ee801bd9499978a886b4bbfbaabd09b3b"

    /** SHA-256 of Name Record V3's ErgoTree bytes. */
    const val RECORD_TREE_HASH = "4765fa94ba09cb2b0da3b3a4e5dea413b68bb9781c6298d0020224c7f938b6a7"

    /**
     * The furthest expiry Name Record V3 allows past its box's creation height: three renewal
     * periods plus 1,440 blocks. A record beyond that can only come from a storage-rent spend, and
     * the registrar treats it as released.
     */
    const val MAX_EXPIRY_AHEAD = 789_840
}

sealed class NameResolution {
    abstract val name: String

    data class Resolved(
        override val name: String,
        val address: String,
        val expiryHeight: Long,
        /** Chain height the record was checked at. */
        val height: Int,
    ) : NameResolution()

    data class Unresolved(override val name: String, val status: Status) : NameResolution()

    enum class Status { NOT_REGISTERED, EXPIRED, INVALID }
}

/**
 * The name could not be checked: the service or the chain could not be read ([Reason.UNAVAILABLE]),
 * or their answers do not agree ([Reason.UNVERIFIED]). Never treat it as "not registered".
 */
class NameLookupException(val reason: Reason, message: String, cause: Throwable? = null) :
    Exception(message, cause) {
    enum class Reason { UNAVAILABLE, UNVERIFIED }
}

interface NameResolver {
    /**
     * Resolves a name to the address payments should go to. Throws [NameLookupException] when the
     * name cannot be checked.
     */
    suspend fun resolve(input: String): NameResolution
}

/**
 * A confirmed, unspent box as the wallet's node reports it. [boxId] is computed from the box's
 * contents, not copied from the node's answer. Registers are serialized, in hex.
 */
data class NameChainBox(
    val boxId: String,
    val ergoTree: String,
    val creationHeight: Int,
    val tokens: List<Pair<String, Long>>,
    val registers: Map<String, String>,
)

/** The wallet's own view of the chain. Calls block, and throw when the chain can't be read. */
interface NameChain {
    /** The box if it is confirmed and unspent, `null` if it is spent or unknown. */
    fun getUnspentBox(boxId: String): NameChainBox?

    fun getHeight(): Int
}

class NameService(
    private val resolverUrl: String,
    private val chain: NameChain,
    httpClient: OkHttpClient = OkHttpSingleton.getInstance(),
) : NameResolver {

    private val httpClient = httpClient.newBuilder()
        .callTimeout(NAME_SERVICE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    override suspend fun resolve(input: String): NameResolution {
        require(isName(input)) { "Not a name: $input" }

        val name = normalizeName(input)
        return verify(withContext(Dispatchers.IO) { query(name) })
    }

    private fun query(name: String): ApiAnswer {
        val url = HttpUrl.parse(resolverUrl.trimEnd('/') + "/v1/resolve")
            ?.newBuilder()?.addQueryParameter("name", name)?.build()
            ?: throw NameLookupException(Reason.UNAVAILABLE, "Name service URL is not valid")

        val (code, body) = try {
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                response.code() to Gson().fromJson(response.body()?.string(), JsonObject::class.java)
            }
        } catch (e: Exception) {
            throw NameLookupException(Reason.UNAVAILABLE, "Name service unreachable: $e", e)
        }

        // a 404 says why the name doesn't resolve; one that doesn't isn't from a name resolver
        if (code !in 200..299 && (code != 404 || body?.string("status") !in UNRESOLVED_STATUSES.keys)) {
            throw NameLookupException(Reason.UNAVAILABLE, "Name service answered $code")
        }

        val answer = body?.let { parseAnswer(it, resolves = code in 200..299) }
        if (answer == null || answer.name != name) {
            throw NameLookupException(Reason.UNVERIFIED, "Unexpected name service answer")
        }
        return answer
    }

    private suspend fun verify(answer: ApiAnswer): NameResolution {
        if (answer.registry != NameRegistry.ID) {
            throw NameLookupException(Reason.UNVERIFIED, "Unknown registry ${answer.registry}")
        }

        val (registrar, box, height) = try {
            coroutineScope {
                val registrar = async(Dispatchers.IO) { chain.getUnspentBox(answer.registrarBoxId) }
                val box = async(Dispatchers.IO) { answer.recordBoxId?.let(chain::getUnspentBox) }
                val height = async(Dispatchers.IO) { chain.getHeight() }
                Triple(registrar.await(), box.await(), height.await())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw NameLookupException(Reason.UNAVAILABLE, "Chain unreachable: $e", e)
        }

        // a block may have spent a box since the service read the chain, so try again later
        if (registrar == null) throw changed()
        if (registrar.boxId != answer.registrarBoxId) mismatch("registrar box")
        val tokenId = issuedNft(registrar, answer)
            ?: return NameResolution.Unresolved(answer.name, Status.NOT_REGISTERED)

        val recordBoxId = answer.recordBoxId ?: mismatch("record box unknown")
        if (box == null) throw changed()
        if (box.boxId != recordBoxId) mismatch("record box")
        // the registrar makes the NFT the only one of its kind, so the box holding it is the record
        if (treeHash(box.ergoTree) != NameRegistry.RECORD_TREE_HASH) mismatch("contract")
        if (!holdsOnly(box.tokens, tokenId)) mismatch("assets")

        val nameBytes = decodeBytes(box.registers["R7"])
        if (nameBytes == null || !nameBytes.contentEquals(answer.name.toByteArray(Charsets.UTF_8))) {
            mismatch("name")
        }
        val address = decodeP2PKAddress(box.registers["R5"]) ?: mismatch("address")
        val expiryHeight = decodeNumber(box.registers["R6"]) ?: mismatch("expiry")

        return when {
            expiryHeight <= height ->
                NameResolution.Unresolved(answer.name, Status.EXPIRED)

            expiryHeight > box.creationHeight.toLong() + NameRegistry.MAX_EXPIRY_AHEAD ->
                NameResolution.Unresolved(answer.name, Status.INVALID)

            // the directory holds the name and its record checks out
            answer.status == Status.NOT_REGISTERED -> mismatch("registered name")

            // only the node says how high the chain is, and anyone between the wallet and a node on
            // plain HTTP could lower it to make an expired name look current
            answer.status != null -> NameResolution.Unresolved(answer.name, answer.status)

            else -> NameResolution.Resolved(answer.name, address, expiryHeight, height)
        }
    }

    /**
     * The record NFT the registrar issued for the name, `null` if it issued none: the registrar box
     * holds the registry NFT, and the proof shows what its directory, an AVL tree of every name the
     * registrar issued, holds for the name. Throws if any of that doesn't check out.
     */
    private fun issuedNft(registrar: NameChainBox, answer: ApiAnswer): String? {
        if (treeHash(registrar.ergoTree) != NameRegistry.REGISTRAR_TREE_HASH) {
            mismatch("registrar contract")
        }
        if (!holdsOnly(registrar.tokens, NameRegistry.REGISTRY_NFT_ID)) mismatch("registrar assets")

        val directory = registrar.registers["R5"] ?: mismatch("registrar directory")
        return try {
            lookUpNameInDirectory(directory, answer.proof, answer.name)
        } catch (t: Throwable) {
            // a bad proof fails the verifier's checks, some of them assertions
            mismatch("directory proof")
        }
    }

    private fun changed() =
        NameLookupException(Reason.UNAVAILABLE, "Name record changed since the service read it")

    private fun mismatch(why: String): Nothing =
        throw NameLookupException(Reason.UNVERIFIED, "Name record mismatch: $why")

    /**
     * The resolver's answer, `200` for a name that resolves and `404` otherwise. It only points to
     * the boxes to read: the directory proof and the record box decide.
     */
    private data class ApiAnswer(
        val name: String,
        /** Why the name doesn't resolve, as the resolver says in a `404`; `null` if it resolves. */
        val status: Status?,
        val registry: String,
        /** The registrar box [proof] is against. */
        val registrarBoxId: String,
        /** AVL lookup proof of the name in the registrar's directory, in hex. */
        val proof: String,
        /** The box holding the name's record NFT, for a name in the directory. */
        val recordBoxId: String?,
    )

    private fun parseAnswer(body: JsonObject, resolves: Boolean): ApiAnswer? {
        val recordBoxId = body.get("recordBoxId")
        return ApiAnswer(
            name = body.string("name") ?: return null,
            status = if (resolves) null else UNRESOLVED_STATUSES[body.string("status")] ?: return null,
            registry = body.string("registry") ?: return null,
            registrarBoxId = body.string("registrarBoxId")?.takeIf(HEX_ID_PATTERN::matches)
                ?: return null,
            proof = body.string("proof")?.takeIf(PROOF_PATTERN::matches) ?: return null,
            recordBoxId = if (recordBoxId == null || recordBoxId.isJsonNull) null
            else body.string("recordBoxId")?.takeIf(HEX_ID_PATTERN::matches) ?: return null,
        )
    }

    private companion object {
        /** How long the name resolver may take to answer. */
        const val NAME_SERVICE_TIMEOUT_SECONDS = 10L
        val UNRESOLVED_STATUSES = mapOf(
            "not_registered" to Status.NOT_REGISTERED,
            "expired" to Status.EXPIRED,
            "invalid" to Status.INVALID,
        )
        val HEX_ID_PATTERN = Regex("[0-9a-f]{64}")

        /** A lookup proof is under a kilobyte for millions of names. */
        val PROOF_PATTERN = Regex("(?:[0-9a-f]{2}){1,4096}")

        const val SIGMA_PROP_P2PK_PREFIX = "08cd"
        const val P2PK_ERGO_TREE_PREFIX = "00"
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    /** Whether a box holds exactly one unit of [tokenId] and no other token. */
    private fun holdsOnly(tokens: List<Pair<String, Long>>, tokenId: String): Boolean =
        tokens.size == 1 && tokens[0].first == tokenId && tokens[0].second == 1L

    private fun treeHash(ergoTree: String): String? = try {
        Base16.encode(MessageDigest.getInstance("SHA-256").digest(Base16.decode(ergoTree).get()))
    } catch (t: Throwable) {
        null
    }

    /** The bytes of a `Coll[Byte]` register. */
    private fun decodeBytes(serialized: String?): ByteArray? = try {
        (ErgoValue.fromHex(serialized!!).value as Coll<*>).toArray() as ByteArray
    } catch (t: Throwable) {
        null
    }

    private fun decodeNumber(serialized: String?): Long? = try {
        when (val value = ErgoValue.fromHex(serialized!!).value) {
            is Long -> value
            is Int -> value.toLong()
            else -> null
        }
    } catch (t: Throwable) {
        null
    }

    private fun decodeP2PKAddress(serialized: String?): String? {
        if (serialized == null || !serialized.startsWith(SIGMA_PROP_P2PK_PREFIX) ||
            serialized.length != 70
        ) return null

        return try {
            Address.fromPropositionBytes(
                NetworkType.MAINNET,
                Base16.decode(P2PK_ERGO_TREE_PREFIX + serialized).get()
            ).toString()
        } catch (t: Throwable) {
            null
        }
    }
}

/**
 * The registrar's R5: an `AvlTree` of 32-byte keys (blake2b256 of the name) and 32-byte values
 * (the record NFT id), allowing inserts and updates, and its 33-byte digest.
 */
private val DIRECTORY_PATTERN = Regex("64([0-9a-f]{66})03200120")
private const val DIRECTORY_KEY_LENGTH = 32
private const val DIRECTORY_VALUE_LENGTH = 32

/**
 * What the registrar's directory holds for [name]: the id of the record NFT the registrar issued
 * for it, or `null` if it issued none. [directory] is the registrar's R5 and [proof] an AVL lookup
 * proof against it, both in hex. Throws if either doesn't check out.
 */
fun lookUpNameInDirectory(directory: String, proof: String, name: String): String? {
    val digest = DIRECTORY_PATTERN.matchEntire(directory.lowercase())?.groupValues?.get(1)
        ?: throw IllegalArgumentException("Not a name directory")

    // the verifier the interpreter runs for AvlTree.get in the registrar contract
    val verifier = CAvlTreeVerifier(
        Base16.decode(digest).get(),
        Base16.decode(proof).get(),
        DIRECTORY_KEY_LENGTH,
        scala.Option.apply(DIRECTORY_VALUE_LENGTH),
    )
    val found = verifier.performLookup(Blake2b256.hash(name.toByteArray(Charsets.UTF_8))).get()
    return if (found.isDefined) Base16.encode(found.get()) else null
}

private typealias Reason = NameLookupException.Reason
private typealias Status = NameResolution.Status
