package org.ergoplatform.api

import okhttp3.OkHttpClient

/**
 * manages OkHttp singleton instance
 */
object OkHttpSingleton {
    @Volatile
    private var instance: OkHttpClient? = null

    fun getInstance(): OkHttpClient {
        return instance ?: synchronized(this) {
            instance ?: OkHttpClient.Builder()
                // backup servers for explorer and node, see ApiFailover
                .addInterceptor(ApiFailover)
                .build().also { instance = it }
        }
    }
}