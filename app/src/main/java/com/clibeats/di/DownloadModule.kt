@file:Suppress("ForbiddenImport")

package com.clibeats.di

import android.content.Context
import com.clibeats.data.download.DownloadExporter
import com.clibeats.data.download.DownloadStore
import com.clibeats.data.download.DownloadStreamFetcher
import com.clibeats.data.download.TrackDownloadManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DownloadModule {
    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideTrackDownloadManager(
        @ApplicationContext context: Context,
        store: DownloadStore,
        fetcher: DownloadStreamFetcher,
        onlineLyrics: dagger.Lazy<com.clibeats.data.lyrics.online.OnlineLyricsRepository>,
        covers: com.clibeats.data.download.DownloadCovers,
        exporter: DownloadExporter,
    ): TrackDownloadManager =
        TrackDownloadManager(
            context = context,
            store = store,
            fetcher = fetcher,
            // Downloads keep their lyrics and covers for offline.
            onlineLyrics = onlineLyrics,
            covers = covers,
            exporter = exporter,
        )
}
