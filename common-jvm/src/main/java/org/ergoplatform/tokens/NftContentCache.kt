package org.ergoplatform.tokens

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ergoplatform.persistance.CacheFileManager
import org.ergoplatform.utils.LogUtils

/**
 * Keeps downloaded NFT pictures in the app's cache directory, so they are fetched from the IPFS
 * gateway only once and can be shown as thumbnails in token lists.
 */
object NftContentCache {
    // bigger files are not kept
    private const val MAX_CACHED_BYTES = 8 * 1024 * 1024

    private val _lastCachedTokenId = MutableStateFlow<String?>(null)

    /**
     * Token id of the content that was cached most recently. Screens showing NFT thumbnails
     * observe this to show a picture as soon as it is available.
     */
    val lastCachedTokenId: StateFlow<String?> get() = _lastCachedTokenId

    private fun getFileId(tokenId: String) = "nft_$tokenId"

    fun read(cacheFileManager: CacheFileManager, tokenId: String): ByteArray? =
        try {
            cacheFileManager.readFileContent(getFileId(tokenId))
        } catch (t: Throwable) {
            LogUtils.logDebug("NFT-Content", "Error reading cached NFT content", t)
            null
        }

    fun save(cacheFileManager: CacheFileManager, tokenId: String, content: ByteArray) {
        if (content.isEmpty() || content.size > MAX_CACHED_BYTES)
            return

        try {
            cacheFileManager.saveFileContent(getFileId(tokenId), content)
            _lastCachedTokenId.value = tokenId
        } catch (t: Throwable) {
            LogUtils.logDebug("NFT-Content", "Error caching NFT content", t)
        }
    }
}
