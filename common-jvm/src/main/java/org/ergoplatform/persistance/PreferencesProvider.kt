package org.ergoplatform.persistance

import org.ergoplatform.getDefaultExplorerApiUrl
import org.ergoplatform.MAINNET_BACKUP_EXPLORER_API_URL
import org.ergoplatform.isErgoMainNet

const val NAME_SHAREDPREFS = "ergowallet"
const val KEY_FIAT_CURRENCY = "fiatCurrency"
const val KEY_FIAT_VALUE = "fiatValue"
const val KEY_NODE_URL = "nodeUrl"
const val KEY_NODE_LIST = "nodeList"
const val KEY_BLOCK_HEIGHT = "blockHeight"
const val KEY_EXPLORER_API_URL = "explorerApiUrl"
const val KEY_PREFER_NODE_EXPLORER = "preferNodeExplorerApi"
const val KEY_IPFS_GATEWAY_URL = "ipfsGatewayUrl"
const val KEY_NAME_SERVICE_URL = "nameServiceUrl"
const val KEY_EXPLORER_ORDER_MIGRATED = "explorerOrderMigrated"
const val KEY_TOKEN_VERIFY_URL = "tokenVerificationUrl"
const val KEY_DOWNLOAD_NFT_CONTENT = "downloadNftContent"
const val KEY_SEND_TX_MESSAGES = "sendTxMessages"
const val KEY_INPUT_FIAT_AMOUNT = "inputFiatAmount"
const val KEY_LASTREFRESH = "lastRefreshMs"
const val KEY_LASTNODELISTREFRESH = "lastNodeListRefresh"
const val KEY_MOSAIK_ENABLED = "enableMosaik"
const val KEY_WALLET_HERO_COLLAPSED = "walletHeroCollapsed"
const val KEY_HIDE_BALANCES = "hideBalances"
const val KEY_SHOW_BALANCE_HERO = "showBalanceHero"
const val KEY_EXPLORER_API_FALLBACK_URL = "explorerApiFallbackUrl"
const val KEY_NODE_FALLBACK_URL = "nodeFallbackUrl"
const val KEY_BALANCE_SYNC_INTERVAL = "balanceCheckInterval"
const val KEY_ERG_PRICE_ON_CHAIN = "ergPriceOnChain"
const val KEY_TOKEN_PRICES_ON_MOBILE_DATA = "tokenPricesOnMobileData"
const val KEY_LAST_TOKEN_PRICE_REFRESH = "lastTokenPriceRefreshMs"
const val FIAT_CURRENCY_DEFAULT = "usd"

// "ipfs/" and the content id are appended to the gateway url
private const val DEFAULT_IPFS_GATEWAY = "https://ipfs.orbitor.dev/"
// former default, the service was discontinued
private const val RETIRED_IPFS_GATEWAY = "https://cloudflare-ipfs.com/"
private const val DEFAULT_TOKEN_VERIFY_URL = "https://api.tokenjay.app/"

abstract class PreferencesProvider {

    abstract fun getString(key: String, default: String): String
    abstract fun saveString(key: String, value: String)
    abstract fun getLong(key: String, default: Long): Long
    abstract fun saveLong(key: String, value: Long)
    abstract fun getFloat(key: String, default: Float): Float
    abstract fun saveFloat(key: String, value: Float)

    protected fun getBoolean(key: String, default: Boolean): Boolean =
        getLong(key, if (default) 1 else 0) != 0L

    protected fun saveBoolean(key: String, value: Boolean) {
        saveLong(key, if (value) 1L else 0L)
    }

    var prefDisplayCurrency: String
        get() {
            return getString(KEY_FIAT_CURRENCY, FIAT_CURRENCY_DEFAULT)
        }
        set(currency) {
            saveString(KEY_FIAT_CURRENCY, currency)
            lastFiatValue = 0.0f
        }

    var prefNodeUrl: String
        get() = getString(KEY_NODE_URL, getDefaultNodeApiUrl())
        set(nodeUrl) {
            var savedNodeUrl = nodeUrl
            if (savedNodeUrl.isEmpty()) {
                savedNodeUrl = getDefaultNodeApiUrl()
            } else if (!savedNodeUrl.endsWith("/")) {
                savedNodeUrl += "/"
            }

            saveString(KEY_NODE_URL, savedNodeUrl)
        }

    var knownNodesList: List<String>
        get() = getString(KEY_NODE_LIST, "").split(',').filterNot { it.isBlank() }
        set(value) {
            saveString(KEY_NODE_LIST, value.joinToString(","))
            saveLong(KEY_LASTNODELISTREFRESH, System.currentTimeMillis())
        }

    /**
     * blockchain block height last seen when interacting with the rest client
     */
    var lastBlockHeight: Long
        get() = getLong(KEY_BLOCK_HEIGHT, 0)
        set(value) = saveLong(KEY_BLOCK_HEIGHT, value)

    fun getDefaultNodeApiUrl() =
        if (isErgoMainNet) "https://node-p2p.ergoplatform.com/"
        else "http://213.239.193.208:9052/"

    /**
     * Second explorer and node, used when the first ones don't answer (see ApiFailover).
     * There are no defaults on testnet; an empty value means there is no backup.
     */
    fun getDefaultExplorerApiFallbackUrl() =
        if (isErgoMainNet) MAINNET_BACKUP_EXPLORER_API_URL else ""

    /**
     * 2.5.3 and the test builds of 2.5.4 had the two mainnet explorers the other way round.
     * An install that saved exactly that order moves to the new one, once. Anything the user
     * set differently stays, and so does that order when the user sets it again later.
     */
    private fun migrateExplorerOrder() {
        if (!isErgoMainNet || getBoolean(KEY_EXPLORER_ORDER_MIGRATED, false)) return
        val savedPrimary = getString(KEY_EXPLORER_API_URL, "")
        val savedBackup = getString(KEY_EXPLORER_API_FALLBACK_URL, "")
        if (savedPrimary == MAINNET_BACKUP_EXPLORER_API_URL
            && (savedBackup.isEmpty() || savedBackup == getDefaultExplorerApiUrl())
        ) {
            saveString(KEY_EXPLORER_API_URL, getDefaultExplorerApiUrl())
            saveString(KEY_EXPLORER_API_FALLBACK_URL, MAINNET_BACKUP_EXPLORER_API_URL)
        } else if (savedPrimary.isEmpty() && savedBackup == getDefaultExplorerApiUrl()) {
            // only the backup was saved, and it is the new first choice
            saveString(KEY_EXPLORER_API_FALLBACK_URL, MAINNET_BACKUP_EXPLORER_API_URL)
        }
        saveBoolean(KEY_EXPLORER_ORDER_MIGRATED, true)
    }

    fun getDefaultNodeFallbackUrl() =
        if (isErgoMainNet) "http://159.65.11.55:9053/" else ""

    var prefExplorerApiFallbackUrl: String
        get() {
            migrateExplorerOrder()
            return getString(KEY_EXPLORER_API_FALLBACK_URL, getDefaultExplorerApiFallbackUrl())
        }
        set(value) = saveString(KEY_EXPLORER_API_FALLBACK_URL, normalizeFallbackUrl(value))

    var prefNodeFallbackUrl: String
        get() = getString(KEY_NODE_FALLBACK_URL, getDefaultNodeFallbackUrl())
        set(value) = saveString(KEY_NODE_FALLBACK_URL, normalizeFallbackUrl(value))

    private fun normalizeFallbackUrl(url: String): String {
        val trimmed = url.trim()
        return if (trimmed.isEmpty() || trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    var prefExplorerApiUrl: String
        get() {
            migrateExplorerOrder()
            return getString(KEY_EXPLORER_API_URL, getDefaultExplorerApiUrl())
        }
        set(value) {
            var savedExplorerApiUrl = value
            if (savedExplorerApiUrl.isEmpty()) {
                savedExplorerApiUrl = getDefaultExplorerApiUrl()
            } else if (!savedExplorerApiUrl.endsWith("/")) {
                savedExplorerApiUrl += "/"
            }

            saveString(KEY_EXPLORER_API_URL, savedExplorerApiUrl)
        }

    var isPreferNodeExplorer: Boolean
        get() = getBoolean(KEY_PREFER_NODE_EXPLORER, false)
        set(value) {
            saveBoolean(KEY_PREFER_NODE_EXPLORER, value)
        }

    val defaultIpfsGatewayUrl = DEFAULT_IPFS_GATEWAY

    var prefIpfsGatewayUrl: String
        // alts: https://gateway.pinata.cloud https://ipfs.best-practice.se
        get() = getString(KEY_IPFS_GATEWAY_URL, DEFAULT_IPFS_GATEWAY).let {
            // installs that saved the former default move to the new one
            if (it == RETIRED_IPFS_GATEWAY) DEFAULT_IPFS_GATEWAY else it
        }
        set(value) {
            var ipfsGatewayUrl = value
            if (ipfsGatewayUrl.isEmpty()) {
                ipfsGatewayUrl = DEFAULT_IPFS_GATEWAY
            } else if (!ipfsGatewayUrl.endsWith("/")) {
                ipfsGatewayUrl += "/"
            }

            saveString(KEY_IPFS_GATEWAY_URL, ipfsGatewayUrl)
        }

    /**
     * Address of the name service that resolves names to addresses on the send screen, see
     * NameServiceClient. Empty by default: names are only resolved when the user chose a service.
     */
    var prefNameServiceUrl: String
        get() = getString(KEY_NAME_SERVICE_URL, "")
        set(value) {
            saveString(KEY_NAME_SERVICE_URL, value.trim())
        }

    var downloadNftContent: Boolean
        get() = getBoolean(KEY_DOWNLOAD_NFT_CONTENT, false)
        set(value) {
            saveBoolean(KEY_DOWNLOAD_NFT_CONTENT, value)
        }

    /**
     * true when the user collapsed the balance hero on the wallet overview to the balance only
     */
    var walletHeroCollapsed: Boolean
        get() = getBoolean(KEY_WALLET_HERO_COLLAPSED, false)
        set(value) {
            saveBoolean(KEY_WALLET_HERO_COLLAPSED, value)
        }

    /**
     * true when balances on the wallet overview should be masked
     */
    var hideBalances: Boolean
        get() = getBoolean(KEY_HIDE_BALANCES, false)
        set(value) {
            saveBoolean(KEY_HIDE_BALANCES, value)
        }

    /**
     * false when the user turned off the card with the total balance on the wallet overview
     */
    var showBalanceHero: Boolean
        get() = getBoolean(KEY_SHOW_BALANCE_HERO, true)
        set(value) {
            saveBoolean(KEY_SHOW_BALANCE_HERO, value)
        }

    /**
     * true: the price of ERG is read from the ERG/SigUSD pool on chain when the display
     * currency is USD. false, and for all other currencies: CoinGecko.
     */
    var ergPriceOnChain: Boolean
        get() = getBoolean(KEY_ERG_PRICE_ON_CHAIN, false)
        set(value) {
            saveBoolean(KEY_ERG_PRICE_ON_CHAIN, value)
        }

    /**
     * Token prices are read from all DEX pools on chain, which is a larger download. By default
     * this only happens on connections that are not metered.
     */
    var tokenPricesOnMobileData: Boolean
        get() = getBoolean(KEY_TOKEN_PRICES_ON_MOBILE_DATA, false)
        set(value) {
            saveBoolean(KEY_TOKEN_PRICES_ON_MOBILE_DATA, value)
        }

    var lastTokenPriceRefreshMs: Long
        get() = getLong(KEY_LAST_TOKEN_PRICE_REFRESH, 0)
        set(time) {
            saveLong(KEY_LAST_TOKEN_PRICE_REFRESH, time)
        }

    var mosaikEnabled: Boolean
        get() = getBoolean(KEY_MOSAIK_ENABLED, false)
        set(value) {
            saveBoolean(KEY_MOSAIK_ENABLED, value)
        }

    var sendTxMessages: Boolean
        get() = getBoolean(KEY_SEND_TX_MESSAGES, false)
        set(value) {
            saveBoolean(KEY_SEND_TX_MESSAGES, value)
        }

    val defaultTokenVerificationUrl = DEFAULT_TOKEN_VERIFY_URL

    var prefTokenVerificationUrl: String
        get() = getString(KEY_TOKEN_VERIFY_URL, DEFAULT_TOKEN_VERIFY_URL)
        set(value) {
            var tokenVerificationUrl = value
            if (tokenVerificationUrl.isEmpty()) {
                tokenVerificationUrl = DEFAULT_TOKEN_VERIFY_URL
            } else if (!tokenVerificationUrl.endsWith("/")) {
                tokenVerificationUrl += "/"
            }

            saveString(KEY_TOKEN_VERIFY_URL, tokenVerificationUrl)
        }

    var lastRefreshMs: Long
        get() = getLong(KEY_LASTREFRESH, 0)
        set(time) {
            saveLong(KEY_LASTREFRESH, time)
        }

    val lastNodeListRefreshMs: Long
        get() = getLong(KEY_LASTNODELISTREFRESH, 0)

    var lastFiatValue: Float
        get() = getFloat(KEY_FIAT_VALUE, 0f)
        set(value) {
            saveFloat(KEY_FIAT_VALUE, value)
        }

    var isSendInputFiatAmount: Boolean
        get() = getBoolean(KEY_INPUT_FIAT_AMOUNT, false)
        set(value) {
            saveBoolean(KEY_INPUT_FIAT_AMOUNT, value)
        }

    var balanceSyncInterval: Long
        get() = getLong(KEY_BALANCE_SYNC_INTERVAL, 0L)
        set(value) {
            saveLong(KEY_BALANCE_SYNC_INTERVAL, value)
        }
}