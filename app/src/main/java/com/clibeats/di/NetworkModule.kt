@file:Suppress("ForbiddenImport")

package com.clibeats.di

import android.content.Context
import com.clibeats.BuildConfig
import com.clibeats.data.network.NetworkMonitor
import com.clibeats.data.provider.api.InnerTubeApi
import com.clibeats.data.provider.api.InnerTubeHeaderInterceptor
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

private const val INNERTUBE_BASE_URL = "https://music.youtube.com/youtubei/v1/"
private const val READ_TIMEOUT_SECONDS = 15L
private const val CONNECT_TIMEOUT_SECONDS = 10L

// Media streaming reads must tolerate googlevideo's slow-trickle throttling, where the CDN
// pauses between chunks for well over the API client's 15s read timeout.
private const val STREAMING_READ_TIMEOUT_SECONDS = 60L
private const val STREAMING_CONNECT_TIMEOUT_SECONDS = 15L
private const val MAX_IDLE_CONNECTIONS = 10
private const val KEEP_ALIVE_MINUTES = 5L
private const val MAX_REQUESTS = 64
private const val MAX_REQUESTS_PER_HOST = 16

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideJson(): Json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        val dispatcher =
            Dispatcher().apply {
                maxRequests = MAX_REQUESTS
                maxRequestsPerHost = MAX_REQUESTS_PER_HOST
            }
        val builder =
            OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_MINUTES, TimeUnit.MINUTES))
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        if (BuildConfig.DEBUG) {
            builder.addInterceptor(
                HttpLoggingInterceptor().apply {
                    level = HttpLoggingInterceptor.Level.BASIC // BODY buffered + logged every image: big lag
                },
            )
        }
        return builder.build()
    }

    @Provides
    @Singleton
    fun provideInnerTubeHeaderInterceptor(): InnerTubeHeaderInterceptor = InnerTubeHeaderInterceptor()

    @Provides
    @Singleton
    @Named(MEDIA_STREAMING_QUALIFIER)
    fun provideMediaStreamingOkHttpClient(): OkHttpClient {
        val dispatcher =
            Dispatcher().apply {
                maxRequests = MAX_REQUESTS
                maxRequestsPerHost = MAX_REQUESTS_PER_HOST
            }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_MINUTES, TimeUnit.MINUTES))
            .readTimeout(STREAMING_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(STREAMING_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    @Provides
    @Singleton
    @Named(INNERTUBE_OKHTTP_QUALIFIER)
    fun provideInnerTubeOkHttpClient(innerTubeHeaderInterceptor: InnerTubeHeaderInterceptor): OkHttpClient {
        val dispatcher =
            Dispatcher().apply {
                maxRequests = MAX_REQUESTS
                maxRequestsPerHost = MAX_REQUESTS_PER_HOST
            }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_MINUTES, TimeUnit.MINUTES))
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .addInterceptor(innerTubeHeaderInterceptor)
            .build()
    }

    @Provides
    @Singleton
    fun provideInnerTubeApi(
        @Named(INNERTUBE_OKHTTP_QUALIFIER) innerTubeOkHttpClient: OkHttpClient,
        json: Json,
    ): InnerTubeApi =
        Retrofit.Builder()
            .baseUrl(INNERTUBE_BASE_URL)
            .client(innerTubeOkHttpClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(InnerTubeApi::class.java)

    const val INNERTUBE_OKHTTP_QUALIFIER = "innertube_okhttp_client"
    const val MEDIA_STREAMING_QUALIFIER = "media_streaming_okhttp_client"

    @Provides
    @Singleton
    fun provideNetworkMonitor(
        @ApplicationContext context: Context,
    ): NetworkMonitor = NetworkMonitor(context)
}
