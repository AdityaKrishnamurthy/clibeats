@file:Suppress("MatchingDeclarationName")

package com.clibeats.playback

import android.content.Context
import com.clibeats.playback.lockscreen.LockWallpaperController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LockWallpaperEntryPoint {
    fun lockWallpaperController(): LockWallpaperController
}

internal fun lockWallpaperController(context: Context): LockWallpaperController =
    EntryPointAccessors
        .fromApplication(context.applicationContext, LockWallpaperEntryPoint::class.java)
        .lockWallpaperController()
