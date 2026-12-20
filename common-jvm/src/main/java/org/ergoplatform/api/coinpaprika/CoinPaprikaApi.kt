package org.ergoplatform.api.coinpaprika

import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

/*
 * ERG price from CoinPaprika, the backup for CoinGecko. It is the only backup for display
 * currencies other than USD, for which the oracle pool on chain has no rate.
 *
 *   GET https://api.coinpaprika.com/v1/tickers/efyt-ergo?quotes=EUR
 *     { "id": "efyt-ergo", "symbol": "ERG", "quotes": { "EUR": { "price": 0.1387, ... } } }
 *
 * One currency per request; a currency CoinPaprika does not know is answered with an error.
 */

/** Ergo's id at CoinPaprika. "erg-ergo" does not exist there. */
const val COINPAPRIKA_ERGO_ID = "efyt-ergo"

class CoinPaprikaTicker {
    @SerializedName("symbol")
    var symbol: String? = null

    @SerializedName("quotes")
    var quotes: Map<String, CoinPaprikaQuote>? = null
}

class CoinPaprikaQuote {
    @SerializedName("price")
    var price: Double? = null
}

interface CoinPaprikaApi {
    @GET("v1/tickers/$COINPAPRIKA_ERGO_ID")
    fun getErgTicker(@Query("quotes") currency: String): Call<CoinPaprikaTicker>
}

object CoinPaprikaPriceApi {
    private val api: CoinPaprikaApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.coinpaprika.com/")
            .addConverterFactory(GsonConverterFactory.create())
            .client(
                OkHttpClient.Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .build()
            )
            .build()
            .create(CoinPaprikaApi::class.java)
    }

    /**
     * @param currency display currency, like "usd" or "eur"
     * @return price of one ERG in that currency, null when CoinPaprika has none for it
     * @throws Exception when CoinPaprika could not be asked
     */
    fun getErgPrice(currency: String): Float? {
        val ticker = api.getErgTicker(currency.uppercase()).execute().body() ?: return null
        return priceOfTicker(ticker, currency)
    }

    internal fun priceOfTicker(ticker: CoinPaprikaTicker, currency: String): Float? {
        // an answer for another coin is not a price for ERG
        if (!"ERG".equals(ticker.symbol, ignoreCase = true)) return null
        val price = ticker.quotes?.entries
            ?.firstOrNull { it.key.equals(currency, ignoreCase = true) }?.value?.price
        return price?.toFloat()?.takeIf { it > 0f && !it.isNaN() && !it.isInfinite() }
    }
}
