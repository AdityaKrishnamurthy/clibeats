@file:Suppress("ForbiddenImport")

package com.clibeats.data.lyrics.online

import com.clibeats.data.local.dao.LyricsCacheDao
import com.clibeats.data.local.entity.LyricsCacheEntity
import com.clibeats.data.provider.api.InnerTubeApi
import com.clibeats.domain.model.LyricLine
import com.clibeats.domain.model.LyricWord
import com.clibeats.domain.model.Lyrics
import com.clibeats.domain.model.LyricsProvider
import com.clibeats.domain.model.SourceStatus
import com.clibeats.domain.model.Track
import com.clibeats.domain.model.withPicked
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.mockito.kotlin.mock
import java.io.IOException

/** Picking a lyrics source and going back to Auto must bring back the automatic (e.g. syllable) version. */
class LyricsPickTest {
    private val track = Track("song", "Song", "Artist", "Album", 0, null, null, "ytmusic")
    private val syllable =
        Lyrics.Synced(
            lines =
                listOf(
                    LyricLine(1_000, 2_000, "Hello world", words = listOf(LyricWord("Hello ", 1_000, 1_300))),
                ),
            source = "LyricsPlus · Apple",
        )
    private val lineTimed = Lyrics.Synced(listOf(LyricLine(1_000, 2_000, "Hello world")), source = "LRCLIB")

    private class FakeDao : LyricsCacheDao {
        val rows = mutableMapOf<String, LyricsCacheEntity>()

        override suspend fun getById(songId: String) = rows[songId]

        override suspend fun delete(songId: String) {
            rows.remove(songId)
        }

        override suspend fun insert(entity: LyricsCacheEntity) {
            rows[entity.songId] = entity
        }

        override fun countFlow(): Flow<Int> = flowOf(rows.size)

        override fun sizeBytesFlow(): Flow<Long> = flowOf(0L)

        override suspend fun trim(keep: Int) = Unit

        override suspend fun clearNotDownloaded() = rows.clear()
    }

    @Test
    fun `a slower syllable answer beats fast line timing`() =
        runTest {
            val client =
                OkHttpClient.Builder().addInterceptor { chain ->
                    val body =
                        when (chain.request().url.host) {
                            "lrclib.net" -> """[{"duration":180,"syncedLyrics":"[00:01.00]Hello world"}]"""
                            "lyrics-api.boidu.dev" -> {
                                Thread.sleep(250)
                                """{"ttml":"<tt itunes:timing=\"Word\"><body>""" +
                                    """<p begin=\"0:01.000\" end=\"0:02.000\">""" +
                                    """<span begin=\"0:01.000\" end=\"0:01.300\">Hello</span> """ +
                                    """<span begin=\"0:01.300\" end=\"0:02.000\">world</span></p></body></tt>"}"""
                            }
                            else -> "{}"
                        }
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body(body.toResponseBody()).build()
                }.build()
            val repo = OnlineLyricsRepository(client, FakeDao(), mock<InnerTubeApi>())
            val result = repo.lyricsFor(track) as OnlineLyricsResult.Found
            assertThat(rank(result.lyrics)).isEqualTo(RANK_APPLE_SYLLABLE)

            val saved = track.copy(id = "saved")
            repo.save(saved.id, lineTimed)
            val upgraded = repo.lyricsFor(saved, preferSyllables = true) as OnlineLyricsResult.Found
            assertThat(rank(upgraded.lyrics)).isEqualTo(RANK_APPLE_SYLLABLE)
            repo.pick(saved, lineTimed)
            val manual = repo.lyricsFor(saved, preferSyllables = true) as OnlineLyricsResult.Found
            assertThat(manual.lyrics).isEqualTo(lineTimed.withPicked(true))
        }

    private fun offlineRepository(dao: LyricsCacheDao) =
        OnlineLyricsRepository(
            OkHttpClient.Builder().addInterceptor { throw IOException("Offline") }.build(),
            dao,
            mock<InnerTubeApi>(),
        )

    @Test
    fun `auto brings back the syllable version even when no service answers`() =
        runTest {
            val dao = FakeDao()
            val repository = offlineRepository(dao)
            repository.save(track.id, syllable)
            repository.pick(track, lineTimed)
            assertThat(repository.cached(track)?.pickedByUser).isTrue()

            repository.unpick(track)
            assertThat(repository.cached(track)).isEqualTo(syllable)
            // Also after the app restarts (from the saved row, not memory).
            assertThat(offlineRepository(dao).cached(track)).isEqualTo(syllable)
        }

    @Test
    fun `picking twice keeps the first automatic version`() =
        runTest {
            val repository = offlineRepository(FakeDao())
            repository.save(track.id, syllable)
            repository.pick(track, lineTimed)
            repository.pick(track, lineTimed.copy(source = "YouTube Music"))
            repository.unpick(track)
            assertThat(repository.cached(track)).isEqualTo(syllable)
        }

    @Test
    fun `translations of a picked version finishing after auto don't bring the pick back`() =
        runTest {
            val repository = offlineRepository(FakeDao())
            repository.save(track.id, syllable)
            repository.pick(track, lineTimed)
            val pickedWithTranslations = lineTimed.withPicked(true)
            repository.unpick(track)
            repository.save(track.id, pickedWithTranslations)
            assertThat(repository.cached(track)).isEqualTo(syllable)
        }

    @Test
    fun `source list shows the saved syllable version when the service now answers with less`() {
        val statuses =
            mapOf<LyricsProvider, SourceStatus>(
                LyricsProvider.LYRICS_PLUS to SourceStatus.Found(lineTimed.copy(source = "LyricsPlus · Deezer")),
                LyricsProvider.LRCLIB to SourceStatus.Found(lineTimed),
            )
        val shown = withSaved(statuses, listOf(syllable))
        assertThat(shown[LyricsProvider.LYRICS_PLUS]).isEqualTo(SourceStatus.Found(syllable))
        assertThat(shown[LyricsProvider.LRCLIB]).isEqualTo(SourceStatus.Found(lineTimed))
    }

    @Test
    fun `from tags are dropped for a second try`() {
        assertThat(withoutFromTag("Flower In A Hurricane [From GTA VI]")).isEqualTo("Flower In A Hurricane")
        assertThat(withoutFromTag("Aalochane (From \"Ambari\")")).isEqualTo("Aalochane")
        assertThat(withoutFromTag("Fromage Song")).isEqualTo("Fromage Song")
    }
}
