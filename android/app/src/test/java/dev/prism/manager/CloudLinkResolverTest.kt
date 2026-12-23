package dev.prism.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudLinkResolverTest {

    @Test
    fun `detects rotating cloud and shortener urls`() {
        assertTrue(CloudLinkResolver.isLikelyCloudOrMirrorUrl("https://hubdrive.blog/file/6343754264"))
        assertTrue(CloudLinkResolver.isLikelyCloudOrMirrorUrl("https://hubdrive.dad/file/1938614837"))
        assertTrue(CloudLinkResolver.isLikelyCloudOrMirrorUrl("https://hubcloud.mov/drive/oocnw8g9t8bortb"))
        assertTrue(CloudLinkResolver.isLikelyCloudOrMirrorUrl("https://hubcloud.lol/box/lno595oqbhuw872"))
        assertTrue(CloudLinkResolver.isLikelyCloudOrMirrorUrl("https://hblinks.lol/archives/124676"))
        assertTrue(
            CloudLinkResolver.isLikelyCloudOrMirrorUrl(
                "https://greenmotors.cc/?id=cUk4cEpVbFU1NW8yUVR1ZVFUM3phNm5QS2Z3TTdCSkVpS1pqdjdkTHQ5bDlqUGNSMTVIWDk5d05BZDVIa3R2QnZNMnRPMlRsZVNLUEUvd3JiZkVuVlozUkkxWlZKVFJUUFc2N0dKWmVpSEk9"
            )
        )
        assertTrue(CloudLinkResolver.isLikelyCloudOrMirrorUrl("https://anynewdomain.xyz/?id=" + "A".repeat(48)))
        assertFalse(CloudLinkResolver.isLikelyCloudOrMirrorUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun `decodes greenmotors double base64 rot13 payload`() {
        val raw = "Y214WE0xWjNZbXRhVUdwMmIxQldObFo2ZFRCeFZVOXRRbmxxYVV0UU9XRndla2w1YjNveGFYRlVPV3h3YkRWM1RERnFhVzVVT1dkTlNtdDFiM3BGZVhCNWFtbFdkbXAyYjJ4V05sWjZVMVpJZDA5M1JsSXdNa2RWZURWdk1YbG5jbFZQZG05TFJUWkhWREUwY1hwWFVVSktkWGR2U0RWcFRFbDFibTlVUVRWQ1ZYVkJibmxTYkVkaFkwMURSbGM1"
        assertEquals("https://hblinks.lol/archives/124676", CloudLinkResolver.decodeShortenerPayload(raw))

        val html = """<script>s('o','$raw',180*1000);</script>"""
        assertEquals(
            "https://hblinks.lol/archives/124676",
            CloudLinkResolver.extractShortenerRedirect(html, "https://greenmotors.cc/?id=abc"),
        )
    }

    @Test
    fun `parses hblinks archive mirrors across rotating domains`() {
        val html = """
            <html><head><title>Citizen Vigilante</title></head><body>
            <a href="https://hubcloud.one/box/lno595oqbhuw872"><img src="/logos/Cloud-Logo.png"/></a>
            <a href="https://hubdrive.space/file/1938614837"><img src="/logos/Hubdrive2.png"/></a>
            <a href="https://hblinks.lol/wp-json/">WP</a>
            </body></html>
        """.trimIndent()
        val parsed = CloudLinkResolver.parseHubLinksArchive(html, "https://hblinks.lol/archives/124676")
        assertEquals(2, parsed.mirrors.size)
        assertEquals("https://hubcloud.one/box/lno595oqbhuw872", parsed.mirrors[0].url)
        assertEquals("https://hubdrive.space/file/1938614837", parsed.mirrors[1].url)
    }

    @Test
    fun `parses hubdrive metadata and hubcloud link`() {
        val html = """
            <div id="down-id" hidden="true">6343754264</div>
            <h6 class="m-0 font-weight-bold text-primary">Sample.Movie.2160p.mkv</h6>
            <td>File Size</td><td align="right">13.67 GB</td>
            <h5><a href="https://hubcloud.mov/drive/oocnw8g9t8bortb">[HubCloud Server]</a></h5>
        """.trimIndent()
        val parsed = CloudLinkResolver.parseHubDrivePage(html, "https://hubdrive.blog/file/6343754264")
        assertEquals("Sample.Movie.2160p.mkv", parsed.fileName)
        assertEquals("13.67 GB", parsed.fileSize)
        assertEquals("6343754264", parsed.downId)
        assertEquals("https://hubcloud.mov/drive/oocnw8g9t8bortb", parsed.hubCloudUrl)
    }

    @Test
    fun `parses hubcloud entry and final server options including pixeldrain normalization`() {
        val entryHtml = """
            <title>Movie.2026.mkv</title>
            <li class="list-group-item">File Size<i id="size">2.5 GB</i></li>
            <a id="download" href="https://gamerxyt.com/hubcloud.php?host=hubcloud&amp;id=abc&amp;token=xyz">Generate</a>
        """.trimIndent()
        val entry = CloudLinkResolver.parseHubCloudEntryPage(entryHtml, "https://hubcloud.mov/drive/abc")
        assertEquals("https://gamerxyt.com/hubcloud.php?host=hubcloud&id=abc&token=xyz", entry.generateUrl)

        val serversHtml = """
            <title>Movie.2026.mkv</title>
            <a href="https://701ab41677.r2.cloudflarestorage.com/hub/file.mkv?response-content-disposition=attachment%3B%20filename%3D%22Movie-HDHub4u.Ms.mkv%22&amp;X-Amz-Signature=123" id="s3">Download [FSLv2 Server]</a>
            <a href="https://pixeldrain.dev/u/4Xkz6vSS" id="pxl-1">Download [PixelServer : 2]</a>
            <a href="https://89849b04be.r2.cloudflarestorage.com/hub/file2.mkv?response-content-disposition=attachment%3B%20filename%3D%22Movie-HDHub4u.Ms.mkv%22&amp;X-Amz-Signature=456" id="fsl">Download [FSL Server]</a>
            <a href="https://transfer.it/t/xn46HfwxAZbS">Download [MGT Server]</a>
            <a href="https://gofile.io/d/PoleeiDw">Download [Gofile Server]</a>
            <a href="https://HDhub4u.ms">HDhub4u</a>
            <a href="https://t.me/hubcloudreport">@Telegram Group</a>
        """.trimIndent()
        val opts = CloudLinkResolver.parseHubCloudServerList(
            html = serversHtml,
            pageUrl = "https://gamerxyt.com/hubcloud.php?id=abc",
            sourceMirror = "HubCloud",
            fallbackTitle = null,
            fallbackSize = "2.5 GB",
        )
        assertEquals(5, opts.size)
        val fslv2 = opts[0]
        val pixel = opts[1]
        val fsl = opts[2]
        val mgt = opts[3]
        val gofile = opts[4]
        assertTrue(fslv2.directDownloadable)
        assertTrue(pixel.directDownloadable)
        assertTrue(fsl.directDownloadable)
        assertEquals("https://pixeldrain.dev/api/file/4Xkz6vSS?download", pixel.downloadUrl)
        assertFalse(mgt.directDownloadable)
        assertFalse(gofile.directDownloadable)
        assertNotNull(fslv2.fileName)
    }
}
