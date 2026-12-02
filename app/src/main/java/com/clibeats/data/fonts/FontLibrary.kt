package com.clibeats.data.fonts

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import com.clibeats.domain.model.FontFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fonts for Settings → Fonts: the ones already on the phone (read in place, nothing copied) and TTF / OTF files
 * imported by the user (copied into the app's own storage, so they keep working if the original moves).
 */
@Singleton
class FontLibrary
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val importedDir get() = File(context.filesDir, IMPORTED_DIR)

        /** The phone's installed font families, one file each (the regular style when there is one), by name. */
        suspend fun deviceFonts(): List<FontFile> =
            withContext(Dispatchers.IO) {
                SYSTEM_FONT_DIRS
                    .flatMap { dir -> File(dir).listFiles()?.toList().orEmpty() }
                    .filter { it.isFile && it.extension.lowercase() in FONT_EXTENSIONS }
                    .filterNot { file -> SKIPPED.any { file.name.contains(it, ignoreCase = true) } }
                    .groupBy { familyName(it.nameWithoutExtension) }
                    .map { (family, files) -> FontFile(family, regularOf(files).absolutePath) }
                    .sortedBy { it.name.lowercase() }
            }

        /** Fonts imported into the app, newest first. */
        suspend fun importedFonts(): List<FontFile> =
            withContext(Dispatchers.IO) {
                importedDir
                    .listFiles()
                    ?.filter { it.isFile }
                    ?.sortedByDescending { it.lastModified() }
                    ?.map { FontFile(displayName(it.nameWithoutExtension), it.absolutePath) }
                    .orEmpty()
            }

        /** Copies the font at [uri] into the app; null when it isn't a font Android can read. */
        suspend fun import(uri: Uri): FontFile? =
            withContext(Dispatchers.IO) {
                val original = fileName(uri) ?: "font.ttf"
                val extension = original.substringAfterLast('.', "ttf").lowercase()
                if (extension !in FONT_EXTENSIONS) return@withContext null
                val base =
                    original
                        .substringBeforeLast('.')
                        .replace(Regex("""[^\p{L}\p{N} _.-]"""), "_")
                        .take(MAX_NAME)
                        .ifBlank { "font" }
                importedDir.mkdirs()
                val target = File(importedDir, "$base.$extension")
                val partial = File(importedDir, "$base.$extension.part")
                val copied =
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            partial.outputStream().use { output -> copyLimited(input, output) }
                        } ?: false
                    }.getOrDefault(false)
                if (!copied || !isReadableFont(partial)) {
                    partial.delete()
                    return@withContext null
                }
                target.delete()
                if (!partial.renameTo(target)) {
                    partial.delete()
                    return@withContext null
                }
                FontFile(displayName(base), target.absolutePath)
            }

        /** Removes an imported font (fonts of the phone itself are never touched). */
        suspend fun deleteImported(path: String) {
            withContext(Dispatchers.IO) {
                val file = File(path)
                if (file.parentFile?.canonicalPath == importedDir.canonicalPath) file.delete()
            }
        }

        private fun fileName(uri: Uri): String? =
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

        private fun copyLimited(
            input: java.io.InputStream,
            output: java.io.OutputStream,
        ): Boolean {
            val buffer = ByteArray(BUFFER_BYTES)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) return true
                total += read
                if (total > MAX_FONT_BYTES) return false
                output.write(buffer, 0, read)
            }
        }

        private fun isReadableFont(file: File): Boolean =
            runCatching {
                Typeface.Builder(file).build() != null
            }.getOrDefault(false)

        private companion object {
            const val IMPORTED_DIR = "fonts"
            const val MAX_NAME = 60
            const val BUFFER_BYTES = 64 * 1024
            const val MAX_FONT_BYTES = 40L * 1024 * 1024
            val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc", "otc")
            val SYSTEM_FONT_DIRS = listOf("/system/fonts", "/product/fonts", "/system_ext/fonts")

            /** Emoji and symbol fonts aren't for reading text. */
            val SKIPPED = listOf("Emoji", "Symbol", "Glyph", "Icon", "Ahem", "Clock")
        }
    }

/** "Roboto-Regular" → "Roboto", "NotoSerifDevanagari-Bold" → "Noto Serif Devanagari". */
internal fun familyName(fileBase: String): String = displayName(fileBase.substringBefore('-').substringBefore('_'))

/** Splits joined words ("NotoSansMono" → "Noto Sans Mono") and tidies separators. */
internal fun displayName(raw: String): String =
    raw
        .replace(Regex("""[_-]+"""), " ")
        .replace(Regex("""(?<=\p{Ll})(?=\p{Lu})"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .ifEmpty { raw }

/** The regular style among one family's files, else the one with the shortest name. */
private fun regularOf(files: List<File>): File =
    files.firstOrNull { it.nameWithoutExtension.endsWith("-Regular", ignoreCase = true) }
        ?: files.firstOrNull { !it.nameWithoutExtension.contains('-') }
        ?: files.minBy { it.name.length }
