package org.ergoplatform.api.dexpools

import com.google.gson.annotations.SerializedName
import org.ergoplatform.api.OkHttpSingleton
import org.ergoplatform.persistance.TokenPrice
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.TimeUnit

/*
 * Prices read from the liquidity pools of the Spectrum (ErgoDEX) AMM, directly from their boxes
 * on chain. No price service is involved, only the explorer the wallet uses anyway.
 *
 * An ERG/token pool ("N2T" pool) is one unspent box:
 *   value     = the pool's ERG reserve
 *   assets[0] = the pool NFT (amount 1), which identifies the pool
 *   assets[1] = the LP token
 *   assets[2] = the token traded against ERG, the amount is the pool's token reserve
 * The price follows from the two reserves.
 *
 * All pools use the same contract, apart from constants like the fee. The explorer finds boxes
 * by the hash of the contract without its constants (the "template hash").
 */

/**
 * sha256 of the template of the N2T pool contract. Derived from the box of the ERG/SigUSD pool:
 * the bytes of its ErgoTree after the constants.
 */
const val N2T_POOL_TEMPLATE_HASH =
    "2dcc7830afe8f355b945850c60ff2b41fdb3e8ade07fde0a7c8a3ec498e8c3f6"

/**
 * NFT of the ERG/USD oracle pool. Its box carries the rate the oracle operators agreed on
 * (register R4: nanoERG for one USD), posted about every 12 minutes from several price services.
 * It is the rate the SigmaUSD bank works with.
 *
 * The ERG/SigUSD pool of the DEX was used for this before. It is a market of its own and its
 * price can be a few percent off (2.6 % when this was written, the oracle 0.5 %).
 */
const val ERG_USD_ORACLE_POOL_NFT =
    "011d3364de07e5a26f0c4eef0852cddb387039a921b7154ef3cab22c6eda887f"

/**
 * An oracle rate older than this many blocks (about a day) is not used: the oracle pool has
 * stopped then, and a price from yesterday is no price.
 */
const val ORACLE_RATE_MAX_AGE_BLOCKS = 720

/**
 * Pools holding less ERG than this are ignored: a few trades move their price a lot, and anyone
 * can open a pool with an arbitrary price for a token by locking this much.
 */
const val MIN_POOL_RESERVE_NANOERGS = 100L * 1000L * 1000L * 1000L

const val DEX_POOL_PRICE_SOURCE = "DEX pool (on chain)"

private const val PAGE_SIZE = 100
private const val MAX_PAGES = 15
private const val NANOERG_DECIMALS = 9

// only the fields that are needed; the explorer sends more
class PoolBoxList {
    @SerializedName("items")
    var items: List<PoolBox>? = null

    @SerializedName("total")
    var total: Int = 0
}

class PoolBox {
    @SerializedName("value")
    var value: Long = 0

    @SerializedName("assets")
    var assets: List<PoolAsset>? = null

    @SerializedName("settlementHeight")
    var settlementHeight: Int = 0

    @SerializedName("additionalRegisters")
    var additionalRegisters: Map<String, BoxRegister>? = null
}

class BoxRegister {
    @SerializedName("sigmaType")
    var sigmaType: String? = null

    @SerializedName("renderedValue")
    var renderedValue: String? = null
}

class NetworkState {
    @SerializedName("height")
    var height: Int = 0
}

// the node's own answers, which differ from the explorer's
class NodeBox {
    @SerializedName("assets")
    var assets: List<PoolAsset>? = null

    @SerializedName("inclusionHeight")
    var inclusionHeight: Int = 0

    /** register name to its serialized value in hex */
    @SerializedName("additionalRegisters")
    var additionalRegisters: Map<String, String>? = null
}

class NodeInfo {
    @SerializedName("fullHeight")
    var fullHeight: Int? = null
}

interface OracleNodeApi {
    // needs a node with the extra index, which the public nodes have
    @GET("blockchain/box/unspent/byTokenId/{tokenId}")
    fun getUnspentBoxesByTokenId(
        @Path("tokenId") tokenId: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int
    ): Call<List<NodeBox>>

    @GET("info")
    fun getInfo(): Call<NodeInfo>
}

class PoolAsset {
    @SerializedName("tokenId")
    var tokenId: String? = null

    @SerializedName("amount")
    var amount: Long = 0

    @SerializedName("decimals")
    var decimals: Int? = null

    @SerializedName("name")
    var name: String? = null
}

interface DexPoolExplorerApi {
    @GET("api/v1/boxes/unspent/byErgoTreeTemplateHash/{hash}")
    fun getUnspentBoxesByTemplateHash(
        @Path("hash") templateHash: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int
    ): Call<PoolBoxList>

    @GET("api/v1/boxes/unspent/byTokenId/{tokenId}")
    fun getUnspentBoxesByTokenId(
        @Path("tokenId") tokenId: String,
        @Query("limit") limit: Int
    ): Call<PoolBoxList>

    @GET("api/v1/networkState")
    fun getNetworkState(): Call<NetworkState>
}

/**
 * @param nodeApiUrl the node is asked first for the oracle pool box: it answers in under a
 *                   second, where the explorers take ten seconds or more for that lookup
 */
class DexPoolPriceApi(explorerApiUrl: String, private val nodeApiUrl: String? = null) {
    private val api: DexPoolExplorerApi

    init {
        // listing all pools takes the explorer a while
        val client = OkHttpSingleton.getInstance().newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        api = Retrofit.Builder()
            .baseUrl(explorerApiUrl)
            .addConverterFactory(GsonConverterFactory.create())
            .client(client)
            .build()
            .create(DexPoolExplorerApi::class.java)
    }

    /**
     * @return prices of all tokens that have a pool against ERG of the minimum size. For a token
     *         with several pools, the pool with the largest ERG reserve counts.
     * @throws Exception when the explorer could not be asked
     */
    fun getTokenPrices(): List<TokenPrice> {
        val pools = ArrayList<PoolBox>()
        var page = 0
        while (page < MAX_PAGES) {
            val response =
                api.getUnspentBoxesByTemplateHash(N2T_POOL_TEMPLATE_HASH, page * PAGE_SIZE, PAGE_SIZE)
                    .execute()
            if (!response.isSuccessful) throw IllegalStateException("Explorer: " + response.code())
            val list = response.body()
            val items = list?.items ?: emptyList()
            pools.addAll(items)
            page++
            if (items.isEmpty() || page * PAGE_SIZE >= (list?.total ?: 0)) break
        }

        val largestPoolByToken = HashMap<String, PoolBox>()
        pools.forEach { pool ->
            val assets = pool.assets
            if (assets != null && assets.size == 3 && assets[0].amount == 1L
                && assets[2].amount > 0 && pool.value >= MIN_POOL_RESERVE_NANOERGS
            ) {
                val tokenId = assets[2].tokenId
                if (tokenId != null && (largestPoolByToken[tokenId]?.value ?: 0L) < pool.value)
                    largestPoolByToken[tokenId] = pool
            }
        }

        return largestPoolByToken.map { (tokenId, pool) ->
            val token = pool.assets!![2]
            TokenPrice(
                tokenId, token.name, DEX_POOL_PRICE_SOURCE,
                tokensPerErg(token.amount, token.decimals ?: 0, pool.value)
            )
        }
    }

    /**
     * @return price of one ERG in USD as given by the ERG/USD oracle pool. null if its box was
     *         not found, does not hold a usable rate or was not updated for about a day.
     * @throws Exception when the explorer could not be asked
     */
    fun getErgPriceInUsd(): Float? {
        try {
            getErgPriceInUsdFromNode()?.let { return it }
        } catch (t: Throwable) {
            // a node without the index, or one that does not answer: the explorer is asked
        }

        val response = api.getUnspentBoxesByTokenId(ERG_USD_ORACLE_POOL_NFT, 5).execute()
        if (!response.isSuccessful) throw IllegalStateException("Explorer: " + response.code())
        val oracleBox = response.body()?.items?.firstOrNull { box ->
            box.assets?.firstOrNull()?.let { it.tokenId == ERG_USD_ORACLE_POOL_NFT && it.amount == 1L } == true
        } ?: return null

        val rate = oracleBox.additionalRegisters?.get("R4")
            ?.takeIf { it.sigmaType == "SLong" }?.renderedValue?.toLongOrNull()
        val price = oraclePriceOfRate(rate) ?: return null

        val stateResponse = api.getNetworkState().execute()
        if (!stateResponse.isSuccessful) throw IllegalStateException("Explorer: " + stateResponse.code())
        val height = stateResponse.body()?.height ?: 0
        if (!isOracleRateFresh(oracleBox.settlementHeight, height)) return null

        return price
    }

    private fun getErgPriceInUsdFromNode(): Float? {
        val url = nodeApiUrl?.takeIf { it.isNotBlank() } ?: return null
        val nodeApi = Retrofit.Builder()
            .baseUrl(url)
            .addConverterFactory(GsonConverterFactory.create())
            .client(
                OkHttpSingleton.getInstance().newBuilder()
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(8, TimeUnit.SECONDS)
                    .build()
            )
            .build()
            .create(OracleNodeApi::class.java)

        val oracleBox = nodeApi.getUnspentBoxesByTokenId(ERG_USD_ORACLE_POOL_NFT, 0, 5).execute()
            .body()?.firstOrNull { box ->
                box.assets?.firstOrNull()?.let { it.tokenId == ERG_USD_ORACLE_POOL_NFT && it.amount == 1L } == true
            } ?: return null
        val price = oraclePriceOfRate(decodeSigmaLong(oracleBox.additionalRegisters?.get("R4")))
            ?: return null
        val height = nodeApi.getInfo().execute().body()?.fullHeight ?: 0
        return if (isOracleRateFresh(oracleBox.inclusionHeight, height)) price else null
    }

    /**
     * @return how many whole tokens the pool gives for one ERG
     */
    private fun tokensPerErg(tokenReserve: Long, tokenDecimals: Int, nanoErgReserve: Long): BigDecimal =
        BigDecimal(tokenReserve).movePointRight(NANOERG_DECIMALS - tokenDecimals)
            .divide(BigDecimal(nanoErgReserve), 20, RoundingMode.HALF_UP)
}

/**
 * @param nanoErgPerUsd rate of the oracle pool box
 * @return price of one ERG in USD, null for a rate that can't be right
 */
fun oraclePriceOfRate(nanoErgPerUsd: Long?): Float? {
    if (nanoErgPerUsd == null || nanoErgPerUsd <= 0) return null
    val price = BigDecimal(1000L * 1000L * 1000L)
        .divide(BigDecimal(nanoErgPerUsd), 10, RoundingMode.HALF_UP).toFloat()
    // one ERG between a hundredth of a cent and a million dollars
    return if (price > 0.0001f && price < 1000000f) price else null
}

fun isOracleRateFresh(boxSettlementHeight: Int, currentHeight: Int): Boolean =
    boxSettlementHeight > 0 && currentHeight > 0
            && currentHeight - boxSettlementHeight <= ORACLE_RATE_MAX_AGE_BLOCKS

/**
 * @param hex a serialized register value as the node gives it
 * @return its value when it is a Long (type byte 05, then the number as zigzag VLQ), else null
 */
fun decodeSigmaLong(hex: String?): Long? {
    if (hex == null || hex.length < 4 || hex.length > 22 || hex.length % 2 != 0 || !hex.startsWith("05"))
        return null
    var result = 0L
    var shift = 0
    var position = 2
    while (position < hex.length) {
        val byte = hex.substring(position, position + 2).toIntOrNull(16) ?: return null
        result = result or ((byte and 0x7f).toLong() shl shift)
        position += 2
        if (byte and 0x80 == 0) {
            // nothing may follow the last byte of the number
            return if (position == hex.length) (result ushr 1) xor -(result and 1L) else null
        }
        shift += 7
    }
    return null
}
