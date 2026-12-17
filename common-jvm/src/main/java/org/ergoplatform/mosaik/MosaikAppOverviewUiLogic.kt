package org.ergoplatform.mosaik

import org.ergoplatform.isErgoMainNet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.ergoplatform.api.OkHttpSingleton
import org.ergoplatform.persistance.IAppDatabase
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

abstract class MosaikAppOverviewUiLogic {
    abstract val coroutineScope: CoroutineScope

    // TODO Mosaik way to delete mosaik_host entries and non-favorite apps
    //  TODO delete cached icon files not linked any more

    val lastVisitedFlow = MutableStateFlow<List<MosaikAppEntry>>(emptyList())
    val favoritesFlow = MutableStateFlow<List<MosaikAppEntry>>(emptyList())
    private var downloadedAppSuggestions = emptyList<MosaikAppSuggestion>()

    // Suggestions that ship with the wallet and are shown without loading the list from the web.
    // Mainnet apps, so they are not suggested on testnet.
    private val builtInAppSuggestions: List<MosaikAppSuggestion> =
        if (!isErgoMainNet) emptyList()
        else listOf(
            MosaikAppSuggestion(
                "SigmaSwap",
                "Swap ERG and tokens on the ErgoDEX liquidity pools",
                "https://my.ergoport.dev/cgi-bin/sigmaswap/"
            ),
            MosaikAppSuggestion(
                "SigmaLP",
                "Add and remove liquidity on the ErgoDEX pools",
                "https://my.ergoport.dev/cgi-bin/sigmaswap/sigmalp/"
            ),
            MosaikAppSuggestion(
                "SigmaMint",
                "Mint your own token or NFT",
                "https://my.ergoport.dev/cgi-bin/sigmaswap/sigmamint/"
            ),
            MosaikAppSuggestion(
                "SigmaBridge",
                "Move ERG and tokens to other chains over the Rosen bridge, or sell ERG through Swapuz",
                "https://my.ergoport.dev/cgi-bin/sigmaswap/sigmabridge/"
            ),
            MosaikAppSuggestion(
                "SigmaStats",
                "Network figures, portfolio of any address and price alerts. Read-only",
                "https://my.ergoport.dev/cgi-bin/sigmaswap/sigmastats/"
            ),
            MosaikAppSuggestion(
                "SigmaLithos",
                "Lithos mining pool: dashboard, earnings, LIT trading, liquidity and lending",
                "https://my.ergoport.dev/cgi-bin/sigmaswap/sigmalithos/"
            ),
            MosaikAppSuggestion(
                "SigmaFi",
                "Peer-to-peer loans: borrow ERG against tokens, lend it, or post an offer to lend",
                "https://my.ergoport.dev/cgi-bin/sigmaswap/sigmafi/"
            ),
            MosaikAppSuggestion(
                "SigmaContribute",
                "Write, publish and edit posts on ergoplatform.org with a community contributor token",
                "https://my.ergoport.dev/cgi-bin/sigmaswap/sigmacontribute/"
            ),
        )
    val suggestionFlow = MutableStateFlow<List<MosaikAppSuggestion>>(emptyList())

    private var initialized = false

    fun init(db: IAppDatabase): Boolean {
        if (initialized)
            return false

        initialized = true

        setupDbFlows(db)
        coroutineScope.launch(Dispatchers.IO) {
            try {
                downloadedAppSuggestions = getSuggestionRetrofit().getAppSuggestions().execute().body()!!
                filterAppSuggestions()
            } catch (t: Throwable) {
                // swallow
            }

        }

        return true
    }

    fun setupDbFlows(db: IAppDatabase) {
        coroutineScope.launch(Dispatchers.IO) {
            db.mosaikDbProvider.getAllAppsByLastVisited(5).collect { lastVisited ->
                lastVisited.lastOrNull()?.lastVisited?.let { oldestShownEntry ->
                    db.mosaikDbProvider.deleteAppsNotFavoriteVisitedBefore(oldestShownEntry)
                }

                lastVisitedFlow.value = lastVisited
                filterAppSuggestions()
            }
        }
        coroutineScope.launch {
            db.mosaikDbProvider.getAllAppFavoritesByLastVisited().collect { favorites ->
                favoritesFlow.value = favorites
                filterAppSuggestions()
            }
        }
    }

    private fun filterAppSuggestions() {
        // this makes sure app suggestions will not show elements already listed in favorites
        // or last visited lists
        val isSameUrl: (x: String, y: String) -> Boolean =
            { x, y -> x.trimEnd('/') == y.trimEnd('/') }

        // built-in suggestions first, then the downloaded ones that are not among them
        val allSuggestions = builtInAppSuggestions + downloadedAppSuggestions.filter { downloaded ->
            builtInAppSuggestions.none { isSameUrl(it.appUrl, downloaded.appUrl) }
        }

        suggestionFlow.value =
            allSuggestions.filter { suggestion ->
                favoritesFlow.value.none { isSameUrl(it.url, suggestion.appUrl) }
                        && lastVisitedFlow.value.none { isSameUrl(it.url, suggestion.appUrl) }
            }
    }

    private fun getSuggestionRetrofit(): AppSuggestionApi {
        val retrofit = Retrofit.Builder().baseUrl("https://raw.githubusercontent.com/MrStahlfelge/")
            .addConverterFactory(GsonConverterFactory.create())
            .client(OkHttpSingleton.getInstance())
            .build()

        return retrofit.create(AppSuggestionApi::class.java)
    }

}