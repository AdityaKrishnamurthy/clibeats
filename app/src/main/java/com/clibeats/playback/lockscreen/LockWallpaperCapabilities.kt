@file:Suppress("ForbiddenImport")

package com.clibeats.playback.lockscreen

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.clibeats.presentation.lockscreen.ArtworkWallpaper

/**
 * Inspects real Android OS / OEM wallpaper capabilities without relying on hidden APIs.
 * Distinguishes preview availability from whether [ArtworkWallpaper] is actively applied on Lock vs Home.
 */
object LockWallpaperCapabilities {
    fun inspect(context: Context): LockWallpaperCapability {
        val manager = WallpaperManager.getInstance(context)
        val supported = runCatching { manager.isWallpaperSupported }.getOrDefault(false)
        val allowed = supported && runCatching { manager.isSetWallpaperAllowed }.getOrDefault(false)
        val ourComponent = ComponentName(context, ArtworkWallpaper::class.java)
        val pickerIntent =
            Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ourComponent)
        val livePickerAvailable =
            runCatching {
                val pm = context.packageManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.resolveActivity(pickerIntent, PackageManager.ResolveInfoFlags.of(0L)) != null
                } else {
                    @Suppress("DEPRECATION")
                    pm.resolveActivity(pickerIntent, 0) != null
                }
            }.getOrDefault(false)

        val supportsPerScreen = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        val liveStatus = resolveLiveStatus(manager, ourComponent, supported)

        return LockWallpaperCapability(
            supported = supported,
            setWallpaperAllowed = allowed,
            livePickerAvailable = livePickerAvailable,
            liveStatus = liveStatus,
            supportsPerScreenLiveQuery = supportsPerScreen,
        )
    }

    fun isOurLiveWallpaperActiveOnLock(context: Context): Boolean = inspect(context).isOurLiveActiveOnLock

    private fun resolveLiveStatus(
        manager: WallpaperManager,
        ourComponent: ComponentName,
        supported: Boolean,
    ): LiveWallpaperStatus {
        if (!supported) return LiveWallpaperStatus.UNSUPPORTED
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val homeInfo = runCatching { manager.getWallpaperInfo(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
            val lockInfo = runCatching { manager.getWallpaperInfo(WallpaperManager.FLAG_LOCK) }.getOrNull()
            val onHome = homeInfo?.component == ourComponent
            val onLock = lockInfo?.component == ourComponent
            when {
                onLock && !onHome -> LiveWallpaperStatus.ACTIVE_LOCK_ONLY
                onLock && onHome -> LiveWallpaperStatus.ACTIVE_HOME_AND_LOCK
                onHome -> LiveWallpaperStatus.ACTIVE_HOME_ONLY
                else -> LiveWallpaperStatus.INACTIVE
            }
        } else {
            val info = runCatching { manager.wallpaperInfo }.getOrNull()
            if (info?.component == ourComponent) {
                LiveWallpaperStatus.ACTIVE_HOME_AND_LOCK
            } else {
                LiveWallpaperStatus.INACTIVE
            }
        }
    }
}
