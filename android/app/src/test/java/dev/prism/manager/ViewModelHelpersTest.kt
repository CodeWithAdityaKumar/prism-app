package dev.prism.manager

import androidx.media3.common.MimeTypes
import dev.prism.manager.ui.Format
import dev.prism.manager.ui.PrismUiState
import dev.prism.manager.ui.buildPreviewSubtitleTracks
import dev.prism.manager.ui.extractPreviewAudioOptions
import dev.prism.manager.ui.isActiveStatus
import dev.prism.manager.ui.isLikelyVideoPage
import dev.prism.manager.ui.jsonArrayToList
import dev.prism.manager.ui.jsonArrayToStringList
import dev.prism.manager.ui.optNullableStr
import dev.prism.manager.ui.optStr
import dev.prism.manager.ui.pickSubtitleDownload
import dev.prism.manager.ui.sortSubtitleTracks
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewModelHelpersTest {
    @Test
    fun activeStatusClassificationMatchesCoreStates() {
        assertTrue(isActiveStatus("connecting"))
        assertTrue(isActiveStatus("downloading"))
        assertTrue(isActiveStatus("retrying"))
        assertTrue(isActiveStatus("processing"))
        assertTrue(isActiveStatus("queued"))

        assertFalse(isActiveStatus("paused"))
        assertFalse(isActiveStatus("completed"))
        assertFalse(isActiveStatus("failed"))
        assertFalse(isActiveStatus(""))
    }

    @Test
    fun jsonArrayConvertersFilterInvalidEntries() {
        assertEquals(emptyList<JSONObject>(), jsonArrayToList(null))
        assertEquals(emptyList<String>(), jsonArrayToStringList(null))

        val objs = JSONArray()
            .put(JSONObject().put("id", "item-1"))
            .put("not-an-object")
            .put(JSONObject().put("id", "item-2"))
        val parsedObjs = jsonArrayToList(objs)
        assertEquals(listOf("item-1", "item-2"), parsedObjs.map { it.getString("id") })

        val strs = JSONArray().put("alpha").put("").put("  ").put(JSONObject.NULL).put("beta")
        assertEquals(listOf("alpha", "beta"), jsonArrayToStringList(strs))

        val item = JSONObject()
            .put("error", JSONObject.NULL)
            .put("detail", "null")
            .put("fileName", "video.mp4")
        assertEquals(null, item.optNullableStr("error"))
        assertEquals(null, item.optNullableStr("detail"))
        assertEquals("fallback", item.optStr("error", "fallback"))
        assertEquals("video.mp4", item.optStr("fileName", "fallback"))
    }

    @Test
    fun uiStateDefaultsAndFormattingAreSane() {
        val state = PrismUiState()
        assertFalse(state.ready)
        assertEquals(0, state.activeTab)
        assertEquals("all", state.filterMode)
        assertEquals("1.4.4", state.version)

        assertEquals("", Format.eta(null))
        assertEquals("", Format.eta(-5))
        assertEquals("45s", Format.eta(45))
        assertEquals("1h 2m", Format.eta(3720))
        assertEquals("", Format.duration(null))
        assertEquals("0:09", Format.duration(9.2))
        assertEquals("1:02:03", Format.duration(3723.0))
    }

    @Test
    fun likelyVideoPageDetectsStreamingSitesAndSkipsDirectFiles() {
        assertTrue(isLikelyVideoPage("https://youtu.be/TVqgDm2sQnw?si=abc"))
        assertTrue(isLikelyVideoPage("https://www.youtube.com/playlist?list=PLu0W_9lII9agq5TrH9XLIKQvv0iaF2X3w"))
        assertTrue(isLikelyVideoPage("https://m.youtube.com/shorts/abcd1234"))
        assertTrue(isLikelyVideoPage("https://www.instagram.com/reel/XYZ123/"))
        assertTrue(isLikelyVideoPage("https://x.com/user/status/12345"))

        assertFalse(isLikelyVideoPage("https://example.com/archive.zip"))
        assertFalse(isLikelyVideoPage("https://cdn.example.com/video.mp4"))
        assertFalse(isLikelyVideoPage("https://example.com/app.apk"))
        assertFalse(isLikelyVideoPage("https://www.youtube.com/api/timedtext?v=abc&lang=en&fmt=srt"))
    }

    @Test
    fun sortAndPickSubtitlesPrioritizesManualAndMainLanguages() {
        val raw = listOf(
            JSONObject().put("lang", "aa").put("name", "Afar").put("auto", true),
            JSONObject().put("lang", "hi").put("name", "Hindi").put("auto", true).put(
                "formats",
                JSONArray()
                    .put(JSONObject().put("ext", "json3").put("url", "https://www.youtube.com/api/timedtext?fmt=json3"))
                    .put(JSONObject().put("ext", "vtt").put("url", "https://www.youtube.com/api/timedtext?fmt=vtt"))
                    .put(JSONObject().put("ext", "srt").put("url", "https://www.youtube.com/api/timedtext?fmt=srt")),
            ),
            JSONObject().put("lang", "en").put("name", "English").put("auto", false).put(
                "formats",
                JSONArray()
                    .put(JSONObject().put("ext", "vtt").put("url", "https://www.youtube.com/api/timedtext?lang=en&fmt=vtt")),
            ),
            JSONObject().put("lang", "en-orig").put("name", "English (Original)").put("auto", true),
        )
        val sorted = sortSubtitleTracks(raw)
        assertEquals(listOf("en", "en-orig", "hi", "aa"), sorted.map { it.getString("lang") })

        val pickedHindi = pickSubtitleDownload(sorted[2])
        assertEquals("srt", pickedHindi?.second)

        val previewTracks = buildPreviewSubtitleTracks(JSONArray(raw))
        assertEquals(2, previewTracks.size)
        assertEquals("en", previewTracks[0].lang)
        assertEquals(MimeTypes.TEXT_VTT, previewTracks[0].mimeType)
        assertEquals("hi", previewTracks[1].lang)
        assertEquals(MimeTypes.TEXT_VTT, previewTracks[1].mimeType)
    }

    @Test
    fun extractPreviewAudioOptionsGroupsByLanguageWithDefaultFirst() {
        val enDefault = JSONObject()
            .put("formatId", "140")
            .put("kind", "audio")
            .put("acodec", "mp4a.40.2")
            .put("language", "en")
            .put("languagePreference", 10)
            .put("abr", 128.0)
            .put("url", "https://cdn.example.com/audio-en.m4a")
        val hiDub = JSONObject()
            .put("formatId", "140-hi")
            .put("kind", "audio")
            .put("acodec", "mp4a.40.2")
            .put("language", "hi")
            .put("formatNote", "Hindi dubbed")
            .put("abr", 128.0)
            .put("url", "https://cdn.example.com/audio-hi.m4a")
        val hiDrc = JSONObject()
            .put("formatId", "140-hi-drc")
            .put("kind", "audio")
            .put("acodec", "mp4a.40.2")
            .put("language", "hi")
            .put("abr", 130.0)
            .put("url", "https://cdn.example.com/audio-hi-drc.m4a")

        val options = extractPreviewAudioOptions(listOf(hiDrc, hiDub, enDefault), enDefault)
        assertEquals(2, options.size)
        assertEquals("en", options[0].lang)
        assertEquals("hi", options[1].lang)
        assertTrue(options[1].url.endsWith("audio-hi.m4a"))
    }
}
