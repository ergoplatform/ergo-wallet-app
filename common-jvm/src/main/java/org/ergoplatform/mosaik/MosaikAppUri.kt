package org.ergoplatform.mosaik

import org.ergoplatform.utils.isLocalOrIpAddress

private const val uriSchemePrefix = "mosaikapp://"

fun isMosaikAppUri(uri: String) = uri.startsWith(uriSchemePrefix, true)

fun getMosaikAppHttpUrl(mosaikAppUri: String): String {
    val httpProtocolPrefix = if (isLocalOrIpAddress(mosaikAppUri)) "http://" else "https://"
    val urlWithoutPrefix = if (isMosaikAppUri(mosaikAppUri))
        mosaikAppUri.substring(uriSchemePrefix.length)
    else
        mosaikAppUri.substringAfter(uriSchemePrefix)
    return httpProtocolPrefix + urlWithoutPrefix
}