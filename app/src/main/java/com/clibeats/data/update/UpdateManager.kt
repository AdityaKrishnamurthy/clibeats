// ForbiddenImport: the detekt rule is meant for the presentation layer; data classes may use data.
@file:Suppress("ForbiddenImport")

package com.clibeats.data.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import com.clibeats.BuildConfig
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.data.preferences.NO_DOWNLOAD
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-app updater backed by GitHub Releases.
 *
 * - On launch it checks at most once per [UpdateFrequency] interval; failures stay silent.
 * - The APK is downloaded by the system DownloadManager into Downloads (survives leaving the app),
 *   the previous update APK it downloaded is deleted, and the file must match the release's
 *   `SHA256SUMS.txt` before it can be installed.
 * - Installing hands the file to Android's package installer ("Do you want to update this app?").
 */
@Suppress("TooManyFunctions", "LargeClass")
@Singleton
class UpdateManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val client: GitHubReleaseClient,
        private val preferences: AppPreferences,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val checkMutex = Mutex()
        private val started = AtomicBoolean(false)
        private var pollJob: Job? = null
        private val downloadManager: DownloadManager? = context.getSystemService(DownloadManager::class.java)
        private val apkCleaner = UpdateApkCleaner(context, downloadManager)

        private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
        val state: StateFlow<UpdateState> = _state.asStateFlow()

        /** True while the launch pop-up should be on screen. */
        private val _promptVisible = MutableStateFlow(false)
        val promptVisible: StateFlow<Boolean> = _promptVisible.asStateFlow()

        val frequency: Flow<UpdateFrequency> = preferences.updateFrequency.map(::frequencyOf)

        val installedVersion: String = BuildConfig.VERSION_NAME

        /** Called once per app launch: cleans up leftover update APKs, then checks GitHub if due. */
        fun onAppStart() {
            if (!started.compareAndSet(false, true)) return
            scope.launch {
                val record = cleanupLeftoverApks(removeAll = false)
                val frequency = frequencyOf(record.frequency)
                if (frequency == UpdateFrequency.OFF) return@launch
                val cached = UpdateRules.decode(record.cachedReleaseJson)
                if (cached != null && UpdateRules.isNewer(cached.version, installedVersion)) {
                    present(cached, prompt = true)
                }
                if (UpdateRules.isCheckDue(System.currentTimeMillis(), record.lastCheckAt, frequency)) {
                    check(userInitiated = false)
                }
            }
        }

        /**
         * Removes downloaded update APKs from DownloadManager and the Downloads folder.
         * Called automatically on app update (`MY_PACKAGE_REPLACED`), on app launch, and
         * (with [removeAll] = true) right before starting a new update download.
         */
        suspend fun cleanupLeftoverApks(removeAll: Boolean = false): AppPreferences.UpdateRecord {
            var record = preferences.updateRecord()
            if (record.downloadId != NO_DOWNLOAD &&
                (removeAll || UpdateRules.isLeftoverDownload(record.downloadVersion, installedVersion))
            ) {
                removeDownload(record.downloadId)
                record = preferences.updateRecord()
            }
            apkCleaner.purge(installedVersion, removeAll)
            return record
        }

        /** "Check now" in Settings: always hits GitHub and reports errors. */
        fun checkNow() {
            scope.launch { check(userInitiated = true) }
        }

        fun setFrequency(frequency: UpdateFrequency) {
            scope.launch { preferences.setUpdateFrequency(frequency.name) }
            if (frequency == UpdateFrequency.OFF) _promptVisible.value = false
        }

        /** "Later": hide the pop-up for a day. Settings → Updates still works meanwhile. */
        fun later() {
            _promptVisible.value = false
            scope.launch { preferences.setUpdateSnoozeUntil(System.currentTimeMillis() + DAY_MS) }
        }

        /** Hides the pop-up without snoozing (e.g. while the download continues in the background). */
        fun hidePrompt() {
            _promptVisible.value = false
        }

        /** Reopens the pop-up from the download bar, if there's an update to show. */
        fun showPrompt() {
            if (releaseOf(_state.value) != null) _promptVisible.value = true
        }

        fun download() {
            val release = releaseOf(_state.value) ?: return
            if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Verifying) return
            scope.launch { startDownload(release) }
        }

        /**
         * Opens Android's installer for the verified APK. If CLIBeats isn't yet allowed to install apps,
         * opens that settings page first; the user comes back and taps Install again.
         */
        fun install() {
            val ready = _state.value as? UpdateState.ReadyToInstall ?: return
            scope.launch {
                val record = preferences.updateRecord()
                val uri =
                    record.downloadId
                        .takeIf { it != NO_DOWNLOAD }
                        ?.let { runCatching { downloadManager?.getUriForDownloadedFile(it) }.getOrNull() }
                if (uri == null) {
                    preferences.clearUpdateDownload()
                    _state.value = UpdateState.Failed("The downloaded file is gone. Download it again.", ready.release)
                    return@launch
                }
                if (!context.packageManager.canRequestPackageInstalls()) {
                    launch(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                    )
                    return@launch
                }
                val installIntent =
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, APK_MIME_TYPE)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                launch(installIntent)
            }
        }

        private suspend fun check(userInitiated: Boolean) {
            checkMutex.withLock {
                val current = _state.value
                if (current is UpdateState.Downloading || current is UpdateState.Verifying) return
                if (userInitiated) _state.value = UpdateState.Checking
                val record = preferences.updateRecord()
                val cached = UpdateRules.decode(record.cachedReleaseJson)
                val now = System.currentTimeMillis()
                // Only send the ETag when we still hold the release it describes.
                val etag = record.etag.takeIf { cached != null }
                when (val result = client.fetchLatest(etag)) {
                    is GitHubReleaseClient.Result.NotModified -> {
                        preferences.setUpdateLastCheckAt(now)
                        evaluate(cached, userInitiated)
                    }
                    is GitHubReleaseClient.Result.Found -> {
                        // "Later" was for the release seen then: a newer one is worth asking about again.
                        val fresh = result.release
                        if (fresh != null && (cached == null || UpdateRules.isNewer(fresh.version, cached.version))) {
                            preferences.setUpdateSnoozeUntil(0L)
                        }
                        preferences.saveUpdateCheck(now, result.etag, result.release?.let(UpdateRules::encode))
                        evaluate(result.release, userInitiated)
                    }
                    is GitHubReleaseClient.Result.Failed ->
                        if (userInitiated) {
                            _state.value = UpdateState.Failed("Couldn't check for updates (${result.message})")
                        }
                }
            }
        }

        private suspend fun evaluate(
            release: ReleaseInfo?,
            userInitiated: Boolean,
        ) {
            if (release != null && UpdateRules.isNewer(release.version, installedVersion)) {
                present(release, prompt = !userInitiated)
            } else {
                _promptVisible.value = false
                _state.value = if (userInitiated) UpdateState.UpToDate else UpdateState.Idle
            }
        }

        /** Shows [release], resuming a download that already exists for it. */
        private suspend fun present(
            release: ReleaseInfo,
            prompt: Boolean,
        ) {
            val record = preferences.updateRecord()
            val existing =
                record.downloadId.takeIf { it != NO_DOWNLOAD && record.downloadVersion == release.version }
            val status = existing?.let(::queryDownload)
            when {
                existing == null || status == null -> _state.value = UpdateState.Available(release)
                status.status == DownloadManager.STATUS_SUCCESSFUL -> verify(release, existing, record.downloadSha256)
                status.status == DownloadManager.STATUS_FAILED -> {
                    removeDownload(existing)
                    _state.value = UpdateState.Available(release)
                }
                else -> {
                    _state.value = UpdateState.Downloading(release, status.progress)
                    poll(release, existing)
                }
            }
            if (prompt && !UpdateRules.isSnoozed(System.currentTimeMillis(), record.snoozeUntil)) {
                _promptVisible.value = true
            }
        }

        @Suppress("ReturnCount")
        private suspend fun startDownload(release: ReleaseInfo) {
            val manager = downloadManager
            if (manager == null) {
                _state.value = UpdateState.Failed("Downloads aren't available on this device", release)
                return
            }
            _state.value = UpdateState.Downloading(release, UNKNOWN_PROGRESS)
            if (release.checksumsUrl == null) {
                _state.value = UpdateState.Failed(NO_CHECKSUM_MESSAGE, release)
                return
            }
            // The checksum list is fetched while the APK downloads instead of before it: one less round trip
            // before bytes start flowing. verify() still refuses to install without it.
            val expected = scope.async { expectedSha256(release) }
            // Keep only one update APK: delete any previous update APKs from Downloads before enqueueing.
            cleanupLeftoverApks(removeAll = true)

            val id =
                runCatching {
                    val request =
                        DownloadManager
                            .Request(Uri.parse(release.apkUrl))
                            .setTitle("CLIBeats v${release.version}")
                            .setDescription("Downloading update")
                            .setMimeType(APK_MIME_TYPE)
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, release.apkName)
                    } else {
                        // Android 8–9 need a storage permission for public Downloads; use the app's own folder.
                        val downloads = Environment.DIRECTORY_DOWNLOADS
                        request.setDestinationInExternalFilesDir(context, downloads, release.apkName)
                    }
                    manager.enqueue(request)
                }.getOrElse { e ->
                    _state.value = UpdateState.Failed("Couldn't start the download (${e.message})", release)
                    return
                }
            preferences.saveUpdateDownload(id, release.version, null)
            poll(release, id)
            expected.await()?.let { sha ->
                // Only if this download is still the current one (it may have been cancelled meanwhile).
                if (preferences.updateRecord().downloadId == id) {
                    preferences.saveUpdateDownload(id, release.version, sha)
                }
            }
        }

        private fun poll(
            release: ReleaseInfo,
            id: Long,
        ) {
            pollJob?.cancel()
            pollJob =
                scope.launch {
                    while (isActive) {
                        val status = queryDownload(id)
                        when (status?.status) {
                            null -> {
                                // Cancelled from the notification or the Downloads app.
                                preferences.clearUpdateDownload()
                                _state.value = UpdateState.Available(release)
                                return@launch
                            }
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                verify(release, id, preferences.updateRecord().downloadSha256)
                                return@launch
                            }
                            DownloadManager.STATUS_FAILED -> {
                                removeDownload(id)
                                _state.value = UpdateState.Failed(DOWNLOAD_FAILED_MESSAGE, release)
                                return@launch
                            }
                            else -> _state.value = UpdateState.Downloading(release, status.progress)
                        }
                        delay(POLL_INTERVAL_MS)
                    }
                }
        }

        /** SHA-256 of the release's APK from its `SHA256SUMS.txt`, or null when it can't be fetched. */
        private suspend fun expectedSha256(release: ReleaseInfo): String? =
            release.checksumsUrl?.let { client.fetchText(it) }?.let { UpdateRules.sha256For(it, release.apkName) }

        private suspend fun verify(
            release: ReleaseInfo,
            id: Long,
            expectedSha256: String?,
        ) {
            _state.value = UpdateState.Verifying(release)
            // The checksum is fetched during the download; if that hasn't landed (or failed), fetch it now.
            val expected = expectedSha256 ?: expectedSha256(release)
            if (expected == null) {
                removeDownload(id)
                _state.value = UpdateState.Failed(NO_CHECKSUM_MESSAGE, release)
                startedFromPrompt = false
                return
            }
            val temp = File(context.cacheDir, SIGNER_CHECK_FILE)
            val (actual, signerError) =
                try {
                    // One pass over the file: hash it while copying it for the signature check.
                    val hash = copyAndHash(id, temp)
                    hash to if (hash == expected) signerError(temp) else null
                } finally {
                    temp.delete()
                }
            if (actual == expected && signerError == null) {
                _state.value = UpdateState.ReadyToInstall(release)
                // A download started from the pop-up brings it back when it's ready.
                if (_promptVisible.value || startedFromPrompt) _promptVisible.value = true
            } else {
                removeDownload(id)
                _state.value =
                    UpdateState.Failed(signerError ?: DAMAGED_MESSAGE, release)
            }
            startedFromPrompt = false
        }

        /** Copies the downloaded APK to [temp] and returns its SHA-256 (hex), or null if it can't be read. */
        private fun copyAndHash(
            id: Long,
            temp: File,
        ): String? =
            runCatching {
                val uri = downloadManager?.getUriForDownloadedFile(id) ?: return@runCatching null
                val digest = MessageDigest.getInstance("SHA-256")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                    }
                } ?: return@runCatching null
                digest.digest().joinToString("") { "%02x".format(it) }
            }.getOrNull()

        /**
         * Android refuses an in-place update signed with a different certificate, which forces the
         * user to uninstall and lose their library. Compare the downloaded APK's signer with the
         * installed app's before offering INSTALL. Null means "matches / safe to install".
         */
        @Suppress("ReturnCount")
        private fun signerError(apk: File): String? =
            runCatching {
                if (apk.length() == 0L) return@runCatching SIGNING_UNKNOWN_MESSAGE
                val archive =
                    context.packageManager.archiveInfo(apk.absolutePath)
                        ?: return@runCatching SIGNING_UNKNOWN_MESSAGE
                val installed =
                    context.packageManager.installedInfo(context.packageName)
                        ?: return@runCatching SIGNING_UNKNOWN_MESSAGE
                val archiveSigners = archive.signerDigests()
                val installedSigners = installed.signerDigests()
                when {
                    archiveSigners.isEmpty() || installedSigners.isEmpty() -> SIGNING_UNKNOWN_MESSAGE
                    archiveSigners == installedSigners -> null
                    else -> SIGNING_MISMATCH_MESSAGE
                }
            }.getOrDefault(SIGNING_UNKNOWN_MESSAGE)

        @Suppress("DEPRECATION")
        private fun PackageManager.archiveInfo(path: String): PackageInfo? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
            }

        @Suppress("DEPRECATION")
        private fun PackageManager.installedInfo(packageName: String): PackageInfo? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }

        @Suppress("DEPRECATION")
        private fun PackageInfo.signerDigests(): Set<String> {
            val certificates =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    signingInfo?.apkContentsSigners
                } else {
                    signatures
                }
            return certificates.orEmpty().mapTo(HashSet()) { signature ->
                MessageDigest
                    .getInstance("SHA-256")
                    .digest(signature.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }
        }

        /** Set by the pop-up's Download button so the finished download re-opens it with Install. */
        @Volatile
        var startedFromPrompt: Boolean = false

        private suspend fun removeDownload(id: Long) {
            runCatching { downloadManager?.remove(id) }
            preferences.clearUpdateDownload()
        }

        private data class DownloadStatus(
            val status: Int,
            val progress: Int,
        )

        private fun queryDownload(id: Long): DownloadStatus? =
            runCatching {
                downloadManager?.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val doneColumn = DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR
                    val done = cursor.getLong(cursor.getColumnIndexOrThrow(doneColumn))
                    val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val progress = if (total > 0) ((done * PERCENT) / total).toInt() else UNKNOWN_PROGRESS
                    DownloadStatus(status, progress)
                }
            }.getOrNull()

        private fun launch(intent: Intent) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { e -> _state.value = UpdateState.Failed("Couldn't open the installer (${e.message})") }
        }

        private fun releaseOf(state: UpdateState): ReleaseInfo? =
            when (state) {
                is UpdateState.Available -> state.release
                is UpdateState.Failed -> state.release
                is UpdateState.ReadyToInstall -> state.release
                else -> null
            }

        private fun frequencyOf(name: String?): UpdateFrequency =
            UpdateFrequency.entries.firstOrNull { it.name == name } ?: UpdateFrequency.DAILY

        private companion object {
            const val APK_MIME_TYPE = "application/vnd.android.package-archive"
            const val POLL_INTERVAL_MS = 500L
            const val BUFFER_SIZE = 64 * 1024
            const val PERCENT = 100
            const val UNKNOWN_PROGRESS = -1
            const val NO_CHECKSUM_MESSAGE = "Couldn't get this release's checksum, so it can't be verified"
            const val DOWNLOAD_FAILED_MESSAGE = "Download failed. Check your connection and retry."
            const val DAMAGED_MESSAGE = "The download was damaged (checksum mismatch) and was deleted. Try again."
            const val SIGNING_MISMATCH_MESSAGE =
                "This update uses a different signing key and would require uninstalling. " +
                    "Back up your library, then install the APK from the release page."
            const val SIGNING_UNKNOWN_MESSAGE =
                "Couldn't verify the update's signature, so it was not installed. Try downloading it again."
            const val SIGNER_CHECK_FILE = "update-signer-check.apk"
        }
    }
