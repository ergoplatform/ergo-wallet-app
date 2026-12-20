package org.ergoplatform.api.nameservice

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/*
 * Client for Ergo Name Resolution Services: send to a name like "nemo.erg" and a service the
 * user chose answers with the address. This follows RFC-0001 as Nautilus implements it
 * (https://github.com/nautls/nautilus-wallet/discussions/431), so a service that works there
 * works here:
 *
 *   GET <origin>/.well-known/enrs
 *     { "name": "...", "versions": [1], "network": "mainnet",
 *       "capabilities": { "resolution": { "suffixes": [".erg"] } } }     (or "prefixes")
 *   GET <origin>/v1/names/resolve?name=nemo.erg
 *     200 { "name": "nemo.erg", "address": "9f..." }
 *     4xx/5xx { "error": { "code": "not_registered" } }
 *
 * The service is an untrusted third party. Its answer is checked for shape only (a valid address
 * of this network, a name the service claims), never for being right. The app therefore always
 * shows the address it got and says that it is unverified.
 */

/** A name service as its manifest describes it */
data class NameService(
    /** https://host[:port], requests never leave it */
    val origin: String,
    val name: String,
    val version: Int,
    /** which end of a name [affixes] are matched against */
    val isPrefix: Boolean,
    val affixes: List<String>,
) {
    /** Case is ignored, as services may: NEMO.ERG belongs to the service that claims .erg */
    fun claims(name: String): Boolean {
        val lowerName = name.lowercase()
        return affixes.any {
            val affix = it.lowercase()
            if (isPrefix) lowerName.startsWith(affix) else lowerName.endsWith(affix)
        }
    }
}

data class NameResolution(
    /** the name as the user typed it */
    val entered: String,
    /** the service's own spelling of the name */
    val name: String,
    val address: String,
    val serviceName: String,
)

enum class NameServiceError {
    // the service itself
    INSECURE, UNREACHABLE, MALFORMED, WRONG_NETWORK, UNSUPPORTED_VERSION,

    // the name
    NOT_CLAIMED, INVALID_NAME, NOT_REGISTERED, UNRESOLVABLE, EXPIRED, RATE_LIMITED, UNAVAILABLE,
    FAILED
}

class NameServiceException(val error: NameServiceError, val serviceName: String? = null) :
    Exception("Name service: $error")

object NameServiceClient {
    private const val SUPPORTED_VERSION = 1
    private const val TIMEOUT_SECONDS = 10L
    private const val MAX_NAME_LENGTH = 255

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // only the origin the user entered may answer
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    // the manifest is read once per app start and service
    private var cachedService: NameService? = null
    private var cachedIsMainNet = true

    /**
     * @return https://host[:port] of what the user entered. A bare host name is taken as https.
     *         null when it is not a usable https address.
     */
    fun getOrigin(serviceUrl: String): String? {
        val trimmed = serviceUrl.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val uri = URI(if (trimmed.contains("://")) trimmed else "https://$trimmed")
            val host = uri.host
            if (!"https".equals(uri.scheme, ignoreCase = true) || host.isNullOrEmpty()) null
            else "https://" + host.lowercase() + (if (uri.port > 0 && uri.port != 443) ":" + uri.port else "")
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * @return true when the input may be a name. Addresses, mistyped ones included, are letters
     *         and digits only, and every name a service may claim has some other character.
     */
    fun couldBeName(input: String): Boolean {
        return input.length in 2..MAX_NAME_LENGTH
                && input.none { it.isWhitespace() }
                && input.any { !it.isLetterOrDigit() }
                && !input.contains("://") && !input.contains('?') // payment requests, links
    }

    /** Reads the manifest of the service. Blocking, throws [NameServiceException] */
    fun fetchService(serviceUrl: String, isMainNet: Boolean): NameService {
        val origin = getOrigin(serviceUrl) ?: throw NameServiceException(NameServiceError.INSECURE)
        synchronized(this) {
            cachedService?.let { if (it.origin == origin && cachedIsMainNet == isMainNet) return it }
        }

        val manifest = try {
            val (code, body) = get("$origin/.well-known/enrs")
            if (code !in 200..299) throw NameServiceException(NameServiceError.UNREACHABLE)
            body
        } catch (e: NameServiceException) {
            throw e
        } catch (t: Throwable) {
            throw NameServiceException(NameServiceError.UNREACHABLE)
        }
        val service = parseManifest(origin, manifest, isMainNet)
        synchronized(this) {
            cachedService = service
            cachedIsMainNet = isMainNet
        }
        return service
    }

    internal fun parseManifest(origin: String, json: JsonObject?, isMainNet: Boolean): NameService {
        val name = json?.text("name")
        val versions = json?.get("versions")
        if (json == null || name == null || versions == null || !versions.isJsonArray)
            throw NameServiceException(NameServiceError.MALFORMED)

        if (json.text("network") != (if (isMainNet) "mainnet" else "testnet"))
            throw NameServiceException(NameServiceError.WRONG_NETWORK, name)

        val supported = versions.asJsonArray.any {
            it.isJsonPrimitive && it.asJsonPrimitive.isNumber && it.asDouble == SUPPORTED_VERSION.toDouble()
        }
        if (!supported) throw NameServiceException(NameServiceError.UNSUPPORTED_VERSION, name)

        val resolution = json.obj("capabilities")?.obj("resolution")
            ?: throw NameServiceException(NameServiceError.MALFORMED, name)
        val prefixes = resolution.get("prefixes")
        val suffixes = resolution.get("suffixes")
        // one of the two, not both
        if ((prefixes == null) == (suffixes == null))
            throw NameServiceException(NameServiceError.MALFORMED, name)
        val affixElements = (prefixes ?: suffixes)!!
        val affixes = if (affixElements.isJsonArray) affixElements.asJsonArray.map {
            if (it.isJsonPrimitive && it.asJsonPrimitive.isString) it.asString else ""
        } else emptyList()
        // a claim without a character that no address has would also match addresses
        if (affixes.isEmpty() || affixes.any { affix -> affix.isBlank() || affix.all { it.isLetterOrDigit() } })
            throw NameServiceException(NameServiceError.MALFORMED, name)

        return NameService(origin, name.trim(), SUPPORTED_VERSION, prefixes != null, affixes)
    }

    /**
     * Asks the service for the address of a name. Blocking, throws [NameServiceException] for
     * every other outcome.
     * @param isValidAddress checks an address for this network
     */
    fun resolve(
        serviceUrl: String,
        input: String,
        isMainNet: Boolean,
        isValidAddress: (String) -> Boolean,
    ): NameResolution {
        val service = fetchService(serviceUrl, isMainNet)
        if (!service.claims(input)) throw NameServiceException(NameServiceError.NOT_CLAIMED, service.name)

        val (code, body) = try {
            get(
                service.origin + "/v" + service.version + "/names/resolve?name=" +
                        URLEncoder.encode(input, "UTF-8").replace("+", "%20")
            )
        } catch (t: Throwable) {
            throw NameServiceException(NameServiceError.FAILED, service.name)
        }
        return parseResolution(service, input, code, body, isValidAddress)
    }

    internal fun parseResolution(
        service: NameService,
        input: String,
        httpCode: Int,
        json: JsonObject?,
        isValidAddress: (String) -> Boolean,
    ): NameResolution {
        if (httpCode !in 200..299) {
            val error = when (json?.obj("error")?.text("code")) {
                "invalid_name" -> NameServiceError.INVALID_NAME
                "not_registered" -> NameServiceError.NOT_REGISTERED
                "unresolvable" -> NameServiceError.UNRESOLVABLE
                "expired" -> NameServiceError.EXPIRED
                "rate_limited" -> NameServiceError.RATE_LIMITED
                "unavailable" -> NameServiceError.UNAVAILABLE
                else -> NameServiceError.FAILED
            }
            throw NameServiceException(error, service.name)
        }

        val name = json?.text("name")
        val address = json?.text("address")
        if (name == null || address == null || !service.claims(name) || !isValidAddress(address))
            throw NameServiceException(NameServiceError.FAILED, service.name)

        return NameResolution(input, name, address, service.name)
    }

    /** @return HTTP status and the body when it is a JSON object */
    private fun get(url: String): Pair<Int, JsonObject?> {
        val request = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body()?.string()
            val json = try {
                body?.let { Gson().fromJson(it, JsonElement::class.java) }?.takeIf { it.isJsonObject }?.asJsonObject
            } catch (t: Throwable) {
                null
            }
            return Pair(response.code(), json)
        }
    }

    private fun JsonObject.text(key: String): String? {
        val element = get(key) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isString)
            element.asString.takeIf { it.isNotBlank() } else null
    }

    private fun JsonObject.obj(key: String): JsonObject? {
        val element = get(key) ?: return null
        return if (element.isJsonObject) element.asJsonObject else null
    }
}
