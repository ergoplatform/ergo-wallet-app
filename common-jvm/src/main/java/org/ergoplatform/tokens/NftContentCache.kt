package org.ergoplatform.tokens

import org.ergoplatform.persistance.THUMBNAIL_TYPE_NFT_AUDIO
import org.ergoplatform.persistance.THUMBNAIL_TYPE_NFT_VID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.ergoplatform.appkit.Eip4Token
import org.ergoplatform.persistance.CacheFileManager
import org.ergoplatform.persistance.PreferencesProvider
import org.ergoplatform.persistance.TokenInformation
import org.ergoplatform.utils.LogUtils
import org.ergoplatform.utils.ProgressListener
import org.ergoplatform.utils.fetchHttpGetWithListener
import java.security.MessageDigest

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

    // tokens a download was already done or tried for since the app was started
    private val handledTokenIds = HashSet<String>()

    /**
     * @return true when the app tried to get a picture for this NFT and there is none to show:
     *         the download failed, the content is not a picture, too big or does not match its hash
     */
    fun hasNoPicture(cacheFileManager: CacheFileManager, tokenInformation: TokenInformation): Boolean {
        if (tokenInformation.thumbnailBytes != null)
            return false
        // audio and video NFTs are shown with their own icon
        if (tokenInformation.thumbnailType == THUMBNAIL_TYPE_NFT_AUDIO ||
            tokenInformation.thumbnailType == THUMBNAIL_TYPE_NFT_VID
        )
            return false
        val handled = synchronized(handledTokenIds) { handledTokenIds.contains(tokenInformation.tokenId) }
        return handled && !cacheFileManager.fileExists(getFileId(tokenInformation.tokenId))
    }

    /**
     * Downloads the pictures of the given NFTs that are not cached yet, one after the other.
     * Does nothing unless the user turned on downloading NFT content in the settings.
     * [lastCachedTokenId] changes for every picture that was downloaded.
     * @return true when at least one of the NFTs turned out to have no picture, see [hasNoPicture]
     */
    suspend fun downloadMissing(
        tokens: List<TokenInformation>,
        preferencesProvider: PreferencesProvider,
        cacheFileManager: CacheFileManager
    ): Boolean {
        if (!preferencesProvider.downloadNftContent)
            return false

        var foundNftWithoutPicture = false
        withContext(Dispatchers.IO) {
            tokens.forEach { tokenInformation ->
                val tokenId = tokenInformation.tokenId
                val isNew = synchronized(handledTokenIds) { handledTokenIds.add(tokenId) }
                if (!isNew)
                    return@forEach

                var finished = false
                try {
                    if (!cacheFileManager.fileExists(getFileId(tokenId))) {
                        val eip4Token = tokenInformation.toEip4Token()
                        val contentLink =
                            if (eip4Token.assetType == Eip4Token.AssetType.NFT_PICTURE)
                                eip4Token.getHttpContentLink(preferencesProvider)
                            else null

                        if (contentLink != null) {
                            val content = fetchHttpGetWithListener(contentLink, object : ProgressListener {
                                override fun update(bytesRead: Long, contentLength: Long, done: Boolean) {
                                }
                            })
                            // content that does not match its hash is not kept
                            val hashMismatch = eip4Token.nftContentHash?.let {
                                !MessageDigest.getInstance("SHA-256").digest(content).contentEquals(it)
                            } ?: false
                            if (!hashMismatch)
                                save(cacheFileManager, tokenId, content)
                        }
                    }
                    finished = true
                    if (hasNoPicture(cacheFileManager, tokenInformation)) foundNftWithoutPicture = true
                } catch (t: Exception) {
                    // not available right now, not tried again until the next app start
                    finished = t !is kotlinx.coroutines.CancellationException
                    LogUtils.logDebug("NFT-Content", "Error downloading NFT content", t)
                    if (!finished) throw t
                    foundNftWithoutPicture = true
                } finally {
                    // a cancelled download is tried again next time
                    if (!finished) synchronized(handledTokenIds) { handledTokenIds.remove(tokenId) }
                }
            }
        }
        return foundNftWithoutPicture
    }
}
