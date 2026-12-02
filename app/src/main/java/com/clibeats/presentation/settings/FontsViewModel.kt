@file:Suppress("ForbiddenImport")

package com.clibeats.presentation.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clibeats.data.fonts.FontLibrary
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.model.FontFile
import com.clibeats.presentation.theme.FontChoice
import com.clibeats.presentation.theme.LYRICS_SCALE_MAX
import com.clibeats.presentation.theme.LYRICS_SCALE_MIN
import com.clibeats.presentation.theme.NOW_PLAYING_SCALE_MAX
import com.clibeats.presentation.theme.NOW_PLAYING_SCALE_MIN
import com.clibeats.presentation.theme.forgetFontFile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where a picked font is used. */
enum class FontTarget { LYRICS, NOW_PLAYING }

/** Settings → Fonts: the lyrics font and size, and the Now Playing font. */
@HiltViewModel
class FontsViewModel
    @Inject
    constructor(
        private val appPreferences: AppPreferences,
        private val fontLibrary: FontLibrary,
    ) : ViewModel() {
        val lyricsFont: StateFlow<FontChoice> =
            appPreferences.lyricsFont
                .map(FontChoice::parse)
                .stateIn(viewModelScope, SharingStarted.Eagerly, FontChoice.Default)

        val lyricsScale: StateFlow<Float> =
            appPreferences.lyricsFontScale.stateIn(viewModelScope, SharingStarted.Eagerly, 1f)

        val nowPlayingScale: StateFlow<Float> =
            appPreferences.nowPlayingFontScale.stateIn(viewModelScope, SharingStarted.Eagerly, 1f)

        val nowPlayingFont: StateFlow<FontChoice> =
            appPreferences.nowPlayingFont
                .map(FontChoice::parse)
                .stateIn(viewModelScope, SharingStarted.Eagerly, FontChoice.Default)

        private val _deviceFonts = MutableStateFlow<List<FontFile>?>(null)

        /** The phone's installed fonts; null until first listed. */
        val deviceFonts: StateFlow<List<FontFile>?> = _deviceFonts.asStateFlow()

        private val _importedFonts = MutableStateFlow<List<FontFile>>(emptyList())
        val importedFonts: StateFlow<List<FontFile>> = _importedFonts.asStateFlow()

        private val _message = MutableStateFlow<String?>(null)

        /** A short note after importing (e.g. the file wasn't a font). */
        val message: StateFlow<String?> = _message.asStateFlow()

        init {
            refreshImported()
        }

        /** Lists the phone's fonts (once; it takes a moment on phones with many). */
        fun loadDeviceFonts() {
            if (_deviceFonts.value != null) return
            viewModelScope.launch { _deviceFonts.value = fontLibrary.deviceFonts() }
        }

        fun choose(
            target: FontTarget,
            choice: FontChoice,
        ) {
            viewModelScope.launch {
                when (target) {
                    FontTarget.LYRICS -> appPreferences.setLyricsFont(choice.stored)
                    FontTarget.NOW_PLAYING -> appPreferences.setNowPlayingFont(choice.stored)
                }
            }
        }

        fun setLyricsScale(scale: Float) {
            viewModelScope.launch {
                appPreferences.setLyricsFontScale(scale.coerceIn(LYRICS_SCALE_MIN, LYRICS_SCALE_MAX))
            }
        }

        fun setNowPlayingScale(scale: Float) {
            viewModelScope.launch {
                appPreferences.setNowPlayingFontScale(scale.coerceIn(NOW_PLAYING_SCALE_MIN, NOW_PLAYING_SCALE_MAX))
            }
        }

        /** Imports a TTF / OTF file and uses it for [target]. */
        fun import(
            uri: Uri,
            target: FontTarget,
        ) {
            viewModelScope.launch {
                val font = fontLibrary.import(uri)
                if (font == null) {
                    _message.value = "That file isn't a font CLIBeats can read (use a .ttf or .otf file)."
                    return@launch
                }
                forgetFontFile(font.path)
                _message.value = "Imported ${font.name}."
                refreshImported()
                choose(target, FontChoice.FromFile(font.path))
            }
        }

        /** Deletes an imported font; places using it go back to their default font. */
        fun delete(font: FontFile) {
            viewModelScope.launch {
                val used = FontChoice.FromFile(font.path)
                if (lyricsFont.value == used) appPreferences.setLyricsFont(FontChoice.Default.stored)
                if (nowPlayingFont.value == used) appPreferences.setNowPlayingFont(FontChoice.Default.stored)
                fontLibrary.deleteImported(font.path)
                forgetFontFile(font.path)
                refreshImported()
            }
        }

        fun clearMessage() {
            _message.value = null
        }

        private fun refreshImported() {
            viewModelScope.launch { _importedFonts.value = fontLibrary.importedFonts() }
        }
    }
