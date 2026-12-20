package org.ergoplatform.api

import retrofit2.Call
import retrofit2.http.GET
import retrofit2.http.Path

/**
 * Whether tokens are checked against the token verification service.
 *
 * SWITCHED OFF in 2.5.3 (December 2026). The only implementation of the service is TokenJay
 * (https://api.tokenjay.app/), run by one person and not certain to stay online. The check is
 * one request per token, about once an hour, made one after the other while a wallet's tokens
 * are loaded: with many tokens that is slow, and if the service stops answering every single
 * request waits for its timeout.
 *
 * While this is false:
 * - no request is made, tokens are neither "verified" nor "suspicious" (GENUINE_UNKNOWN), and
 *   verdicts stored earlier are cleared the next time a token is refreshed
 * - the service URL is hidden in the connection settings, and the settings tell users that
 *   tokens are not checked
 *
 * TO BRING IT BACK: point DEFAULT_TOKEN_VERIFY_URL (PreferencesProvider) at a service we run,
 * or better, replace the service with a list kept in our own git repository and shipped with
 * the app (the bundled token icons in tools/token-icons already identify well-known tokens by
 * id), then set this to true. Everything else, API, database fields and UI, is still in place.
 */
const val TOKEN_VERIFICATION_ENABLED = false

/**
 * TokenVerification API as proposed on EIP-0021 PR#61
 * https://github.com/ergoplatform/eips/pull/61
 */
interface TokenVerificationApi {
    @GET("tokens/check/{tokenId}/{tokenName}")
    fun checkToken(
        @Path("tokenId") tokenId: String,
        @Path("tokenName") tokenName: String
    ): Call<TokenCheckResponse>

}

data class GenuineToken(
    val tokenId: String,
    val tokenName: String,
    val uniqueName: Boolean,
    val issuer: String?
)

data class TokenCheckResponse(
    val genuine: Int,
    val token: GenuineToken?
)