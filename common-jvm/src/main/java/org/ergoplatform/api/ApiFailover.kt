package org.ergoplatform.api

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.ergoplatform.utils.LogUtils
import java.io.IOException

/**
 * Sends requests for the explorer and the node to a backup server when the first one does not
 * answer. Works on all requests made with [OkHttpSingleton].
 *
 * A request to a configured primary server that fails with a connection problem, a timeout or a
 * gateway error (502, 503, 504) is repeated once on the backup server. Requests that change
 * something are only repeated when the first server can't have received them. After such a failure the
 * backup is used right away for [SKIP_PRIMARY_MS], so the user does not wait for the timeout of
 * the primary again and again.
 */
object ApiFailover : Interceptor {
    private const val SKIP_PRIMARY_MS = 2L * 60 * 1000

    private class Route(val primary: HttpUrl, val backup: HttpUrl) {
        @Volatile
        var primaryFailedAt = 0L
    }

    @Volatile
    private var routes: List<Route> = emptyList()

    /**
     * @param primaryAndBackupUrls pairs of the address of a server and the address of its backup.
     *                             Pairs with an empty or unreadable address, or with twice the
     *                             same server, are left out.
     */
    fun configure(vararg primaryAndBackupUrls: Pair<String, String>) {
        routes = primaryAndBackupUrls.mapNotNull { (primaryUrl, backupUrl) ->
            val primary = HttpUrl.parse(primaryUrl)
            val backup = HttpUrl.parse(backupUrl)
            if (primary == null || backup == null || isSameServer(primary, backup)) null
            else Route(primary, backup)
        }
    }

    private fun isSameServer(a: HttpUrl, b: HttpUrl) =
        a.scheme() == b.scheme() && a.host() == b.host() && a.port() == b.port()

    private fun toBackup(request: Request, route: Route): Request =
        request.newBuilder().url(
            request.url().newBuilder()
                .scheme(route.backup.scheme())
                .host(route.backup.host())
                .port(route.backup.port())
                .build()
        ).build()

    /**
     * @return true when the connection could not be set up at all, so the server can't have
     *         received the request
     */
    private fun neverReachedServer(e: IOException) =
        e is java.net.ConnectException || e is java.net.UnknownHostException ||
                e is java.net.NoRouteToHostException ||
                (e is java.net.SocketTimeoutException && e.message?.contains("connect", true) == true)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val route = routes.firstOrNull { isSameServer(it.primary, request.url()) }
            ?: return chain.proceed(request)

        if (System.currentTimeMillis() - route.primaryFailedAt < SKIP_PRIMARY_MS) {
            return chain.proceed(toBackup(request, route))
        }

        // Reading requests can simply be repeated. Requests that change something, like submitting a
        // transaction, are only repeated when it is certain that the first server did not get them
        val safeToRepeat = request.method() == "GET" || request.method() == "HEAD"

        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            route.primaryFailedAt = System.currentTimeMillis()
            if (!safeToRepeat && !neverReachedServer(e)) throw e
            LogUtils.logDebug("ApiFailover", "${route.primary.host()} failed, using ${route.backup.host()}", e)
            return chain.proceed(toBackup(request, route))
        }

        val code = response.code()
        if (code == 502 || code == 503 || (code == 504 && safeToRepeat)) {
            LogUtils.logDebug("ApiFailover", "${route.primary.host()} answered $code, using ${route.backup.host()}")
            response.close()
            route.primaryFailedAt = System.currentTimeMillis()
            return chain.proceed(toBackup(request, route))
        }

        return response
    }
}
