@file:Suppress("MagicNumber", "TooManyFunctions", "ReturnCount")

package com.clibeats.playback.lockscreen

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * Persists lock-screen album art metadata and the user's private restore wallpaper in device-local,
 * non-backed-up storage ([Context.getNoBackupFilesDir] + excluded device SharedPreferences).
 */
@Singleton
class LockWallpaperStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val prefs: SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        private val dir: File = File(context.noBackupFilesDir, STORAGE_DIR)
        private val restoreFile: File = File(dir, RESTORE_FILE_NAME)
        private val lock = Any()

        private val _state = MutableStateFlow(loadAndMigrate())
        val state: StateFlow<LockWallpaperState> = _state.asStateFlow()

        fun current(): LockWallpaperState = _state.value

        fun restoreImageFile(): File? = restoreFile.takeIf { it.isFile && it.length() > 0L }

        /** Atomically mutates persisted state and notifies observers. */
        fun update(transform: (LockWallpaperState) -> LockWallpaperState): LockWallpaperState =
            synchronized(lock) {
                val next = transform(_state.value)
                writePrefs(next)
                _state.value = next
                next
            }

        /**
         * Imports and validates [uri] from the Android photo picker into private non-backed-up storage.
         * Writes atomically via a temp file so cancellation or decode errors preserve any previous copy.
         */
        suspend fun saveRestoreImage(uri: Uri): Result<LockWallpaperState> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val decoded =
                        decodeValidatedBitmap(uri)
                            ?: error("Could not decode the selected image")
                    try {
                        writeBitmapAtomically(decoded)
                    } finally {
                        decoded.recycle()
                    }
                    update { current ->
                        current.copy(
                            hasRestoreImage = true,
                            restoreRevision = current.restoreRevision + 1L,
                            restoreFocus = LockFocusPoint.CENTER,
                            legacyNeedsRestoreSetup = false,
                        )
                    }
                }
            }

        /** Removes the private restore image and resets restore-specific fields. */
        suspend fun forgetRestoreImage(): LockWallpaperState =
            withContext(Dispatchers.IO) {
                synchronized(lock) {
                    if (restoreFile.exists()) restoreFile.delete()
                    File(dir, TEMP_FILE_NAME).delete()
                }
                update { current ->
                    current.copy(
                        enabled = false,
                        hasRestoreImage = false,
                        restoreRevision = current.restoreRevision + 1L,
                        restoreFocus = LockFocusPoint.CENTER,
                        ownedWallpaperId = 0,
                        baselineWallpaperId = 0,
                        appliedKind = LockAppliedKind.NONE,
                        lastArtKey = null,
                        pendingRecovery = false,
                        legacyNeedsRestoreSetup = false,
                        externallyReplaced = false,
                    )
                }
            }

        /** Decodes the saved private restore image, optionally downsampled for Settings previews. */
        fun decodeRestoreBitmap(maxSidePx: Int? = null): Bitmap? {
            val file = synchronized(lock) { restoreImageFile() } ?: return null
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                val opts =
                    BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        if (maxSidePx != null && maxSidePx > 0) {
                            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxSidePx)
                        }
                    }
                BitmapFactory.decodeFile(file.absolutePath, opts)
            }.getOrNull()
        }

        private fun decodeValidatedBitmap(uri: Uri): Bitmap? {
            val raw =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(context.contentResolver, uri)
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.isMutableRequired = false
                        val maxDim = max(info.size.width, info.size.height)
                        if (maxDim > MAX_STORED_DIMENSION_PX) {
                            val ratio = MAX_STORED_DIMENSION_PX.toFloat() / maxDim
                            decoder.setTargetSize(
                                (info.size.width * ratio).toInt().coerceAtLeast(1),
                                (info.size.height * ratio).toInt().coerceAtLeast(1),
                            )
                        }
                    }
                } else {
                    decodeLegacy(uri)
                } ?: return null
            if (raw.width < MIN_VALID_DIMENSION_PX || raw.height < MIN_VALID_DIMENSION_PX) {
                raw.recycle()
                return null
            }
            return raw
        }

        private fun decodeLegacy(uri: Uri): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                ?: return null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts =
                BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, MAX_STORED_DIMENSION_PX)
                }
            return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }

        private fun writeBitmapAtomically(bitmap: Bitmap) {
            synchronized(lock) {
                if (!dir.exists() && !dir.mkdirs()) error("Could not create private wallpaper folder")
                val tmp = File(dir, TEMP_FILE_NAME)
                val backup = File(dir, BACKUP_FILE_NAME)
                if (tmp.exists()) tmp.delete()
                FileOutputStream(tmp).use { stream ->
                    val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)
                    if (!ok) error("Could not save restore image")
                    stream.flush()
                    runCatching { stream.fd.sync() }
                }
                if (tmp.length() <= 0L) {
                    tmp.delete()
                    error("Saved restore image was empty")
                }
                if (restoreFile.exists()) {
                    if (backup.exists()) backup.delete()
                    restoreFile.renameTo(backup)
                }
                val moved = tmp.renameTo(restoreFile)
                if (!moved) {
                    if (backup.exists() && !restoreFile.exists()) backup.renameTo(restoreFile)
                    tmp.delete()
                    error("Could not commit restore image")
                }
                if (backup.exists()) backup.delete()
            }
        }

        private fun loadAndMigrate(): LockWallpaperState {
            val filePresent = restoreFile.isFile && restoreFile.length() > 0L
            val schema = prefs.getInt(KEY_SCHEMA_VERSION, 0)
            if (schema < SCHEMA_VERSION) {
                val legacyId = prefs.getInt(LEGACY_KEY_WALLPAPER_ID, 0)
                val legacyLast = prefs.getString(LEGACY_KEY_LAST, null)
                val needsSetup = legacyId != 0 && !filePresent
                val migrated =
                    LockWallpaperState(
                        enabled = false,
                        hasRestoreImage = filePresent,
                        restoreRevision = if (filePresent) 1L else 0L,
                        ownedWallpaperId = if (needsSetup) legacyId else 0,
                        baselineWallpaperId = if (needsSetup) legacyId else 0,
                        appliedKind =
                            if (needsSetup && legacyLast != null) {
                                LockAppliedKind.ARTWORK
                            } else {
                                LockAppliedKind.NONE
                            },
                        lastArtKey = null,
                        pendingRecovery = false,
                        legacyNeedsRestoreSetup = needsSetup,
                        externallyReplaced = false,
                    )
                writePrefs(migrated)
                return migrated
            }
            val savedHasRestore = prefs.getBoolean(KEY_HAS_RESTORE, false) && filePresent
            val enabled = prefs.getBoolean(KEY_ENABLED, false) && savedHasRestore
            val migratedFromComplete = schema < FULL_BLEED_SCHEMA_VERSION
            val state =
                LockWallpaperState(
                    enabled = enabled,
                    hasRestoreImage = savedHasRestore,
                    restoreRevision = prefs.getLong(KEY_RESTORE_REVISION, 0L),
                    restoreFocus =
                        LockFocusPoint(
                            prefs.getFloat(KEY_RESTORE_FOCUS_X, LockFocusPoint.DEFAULT_FOCUS),
                            prefs.getFloat(KEY_RESTORE_FOCUS_Y, LockFocusPoint.DEFAULT_FOCUS),
                        ).clamped(),
                    fillAutoSubject = prefs.getBoolean(KEY_FILL_AUTO_SUBJECT, true),
                    fillFocus =
                        LockFocusPoint(
                            prefs.getFloat(KEY_FILL_FOCUS_X, LockFocusPoint.DEFAULT_FOCUS),
                            prefs.getFloat(KEY_FILL_FOCUS_Y, LockFocusPoint.DEFAULT_FOCUS),
                        ).clamped(),
                    pauseGraceSeconds = prefs.getInt(KEY_PAUSE_GRACE_SEC, LockWallpaperState.DEFAULT_PAUSE_GRACE_SEC),
                    ownedWallpaperId = prefs.getInt(KEY_OWNED_ID, 0),
                    baselineWallpaperId = prefs.getInt(KEY_BASELINE_ID, 0),
                    appliedKind = LockAppliedKind.fromStored(prefs.getString(KEY_APPLIED_KIND, null)),
                    // Force fresh full-bleed render when migrating from older COMPLETE framing installs.
                    lastArtKey = if (migratedFromComplete) null else prefs.getString(KEY_LAST_ART_KEY, null),
                    pendingRecovery = prefs.getBoolean(KEY_PENDING_RECOVERY, false),
                    legacyNeedsRestoreSetup = prefs.getBoolean(KEY_LEGACY_NEEDS_SETUP, false) && !savedHasRestore,
                    externallyReplaced = prefs.getBoolean(KEY_EXTERNALLY_REPLACED, false),
                )
            if (migratedFromComplete) writePrefs(state)
            return state
        }

        private fun writePrefs(state: LockWallpaperState) {
            prefs.edit()
                .putInt(KEY_SCHEMA_VERSION, FULL_BLEED_SCHEMA_VERSION)
                .putBoolean(KEY_ENABLED, state.enabled)
                .putBoolean(KEY_HAS_RESTORE, state.hasRestoreImage)
                .putLong(KEY_RESTORE_REVISION, state.restoreRevision)
                .putFloat(KEY_RESTORE_FOCUS_X, state.restoreFocus.x)
                .putFloat(KEY_RESTORE_FOCUS_Y, state.restoreFocus.y)
                .putBoolean(KEY_FILL_AUTO_SUBJECT, state.fillAutoSubject)
                .putFloat(KEY_FILL_FOCUS_X, state.fillFocus.x)
                .putFloat(KEY_FILL_FOCUS_Y, state.fillFocus.y)
                .putInt(KEY_PAUSE_GRACE_SEC, state.pauseGraceSeconds)
                .putInt(KEY_OWNED_ID, state.ownedWallpaperId)
                .putInt(KEY_BASELINE_ID, state.baselineWallpaperId)
                .putString(KEY_APPLIED_KIND, state.appliedKind.name)
                .putString(KEY_LAST_ART_KEY, state.lastArtKey)
                .putBoolean(KEY_PENDING_RECOVERY, state.pendingRecovery)
                .putBoolean(KEY_LEGACY_NEEDS_SETUP, state.legacyNeedsRestoreSetup)
                .putBoolean(KEY_EXTERNALLY_REPLACED, state.externallyReplaced)
                .remove(LEGACY_KEY_WALLPAPER_ID)
                .remove(LEGACY_KEY_LAST)
                .remove(LEGACY_KEY_FRAMING_MODE)
                .apply()
        }

        private fun computeSampleSize(
            width: Int,
            height: Int,
            maxSide: Int,
        ): Int {
            var sample = 1
            while (max(width, height) / sample > maxSide) sample *= 2
            return sample
        }

        private companion object {
            const val PREFS_NAME = "lock_art_device"
            const val STORAGE_DIR = "lock_wallpaper"
            const val RESTORE_FILE_NAME = "restore.jpg"
            const val TEMP_FILE_NAME = "restore.tmp"
            const val BACKUP_FILE_NAME = "restore.bak"
            const val SCHEMA_VERSION = 2
            const val FULL_BLEED_SCHEMA_VERSION = 3
            const val MAX_STORED_DIMENSION_PX = 4096
            const val MIN_VALID_DIMENSION_PX = 64
            const val JPEG_QUALITY = 95

            const val LEGACY_KEY_WALLPAPER_ID = "wallpaper_id"
            const val LEGACY_KEY_LAST = "last"
            const val LEGACY_KEY_FRAMING_MODE = "framing_mode"

            const val KEY_SCHEMA_VERSION = "schema_version"
            const val KEY_ENABLED = "enabled"
            const val KEY_HAS_RESTORE = "has_restore_image"
            const val KEY_RESTORE_REVISION = "restore_revision"
            const val KEY_RESTORE_FOCUS_X = "restore_focus_x"
            const val KEY_RESTORE_FOCUS_Y = "restore_focus_y"
            const val KEY_FILL_AUTO_SUBJECT = "fill_auto_subject"
            const val KEY_FILL_FOCUS_X = "fill_focus_x"
            const val KEY_FILL_FOCUS_Y = "fill_focus_y"
            const val KEY_PAUSE_GRACE_SEC = "pause_grace_sec"
            const val KEY_OWNED_ID = "owned_wallpaper_id"
            const val KEY_BASELINE_ID = "baseline_wallpaper_id"
            const val KEY_APPLIED_KIND = "applied_kind"
            const val KEY_LAST_ART_KEY = "last_art_key"
            const val KEY_PENDING_RECOVERY = "pending_recovery"
            const val KEY_LEGACY_NEEDS_SETUP = "legacy_needs_setup"
            const val KEY_EXTERNALLY_REPLACED = "externally_replaced"
        }
    }
