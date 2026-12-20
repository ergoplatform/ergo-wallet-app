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
 * NFT of the ERG/SigUSD pool, the largest pool against a stablecoin. Gives the price of ERG in USD.
 */
const val ERG_SIGUSD_POOL_NFT =
    "9916d75132593c8b07fe18bd8d583bda1652eed7565cf41a4738ddd90fc992ec"
const val SIGUSD_TOKEN_ID =
    "03faf2cb329f2e90d6d23b58d91bbb6c046aa143261cc21f52fbe2824bfcbf04"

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
}

class DexPoolPriceApi(explorerApiUrl: String) {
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
     * @return price of one ERG in USD as given by the ERG/SigUSD pool, null if the pool was not found
     * @throws Exception when the explorer could not be asked
     */
    fun getErgPriceInUsd(): Float? {
        val response = api.getUnspentBoxesByTokenId(ERG_SIGUSD_POOL_NFT, 5).execute()
        if (!response.isSuccessful) throw IllegalStateException("Explorer: " + response.code())
        val pool = response.body()?.items?.firstOrNull { box ->
            val assets = box.assets
            assets != null && assets.size == 3 && assets[0].tokenId == ERG_SIGUSD_POOL_NFT
                    && assets[2].tokenId == SIGUSD_TOKEN_ID && box.value > 0
        } ?: return null
        val sigUsd = pool.assets!![2]
        // SigUSD has two decimals, which is what the explorer reports. It is not taken for
        // granted that the field is there.
        return tokensPerErg(sigUsd.amount, sigUsd.decimals ?: 2, pool.value).toFloat()
    }

    /**
     * @return how many whole tokens the pool gives for one ERG
     */
    private fun tokensPerErg(tokenReserve: Long, tokenDecimals: Int, nanoErgReserve: Long): BigDecimal =
        BigDecimal(tokenReserve).movePointRight(NANOERG_DECIMALS - tokenDecimals)
            .divide(BigDecimal(nanoErgReserve), 20, RoundingMode.HALF_UP)
}
