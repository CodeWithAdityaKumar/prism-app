package dev.prism.manager.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Base64
import java.util.Locale

/**
 * Resolves multi-hop cloud/file-hoster chains (e.g. shorteners like greenmotors -> hblinks ->
 * hubdrive -> hubcloud -> FSL/FSLv2/Pixeldrain/R2 CDN links) using domain-agnostic HTML and
 * payload heuristics so domain rotations continue working.
 */
object CloudLinkResolver {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val MAX_HOPS = 6
    private const val MAX_ARCHIVE_MIRRORS = 6

    data class DownloadServerOption(
        val id: String,
        val serverName: String,
        val sourceMirror: String,
        val downloadUrl: String,
        val referer: String? = null,
        val fileName: String? = null,
        val fileSize: String? = null,
        val directDownloadable: Boolean = true,
        val note: String? = null,
    )

    data class ResolvedLinkBundle(
        val inputUrl: String,
        val title: String?,
        val fileSize: String?,
        val trace: List<String>,
        val options: List<DownloadServerOption>,
        val mirrorUrls: List<String>,
    )

    internal data class ParsedHubDrivePage(
        val fileName: String?,
        val fileSize: String?,
        val downId: String?,
        val hubCloudUrl: String?,
    )

    internal data class ParsedHubCloudEntry(
        val fileName: String?,
        val fileSize: String?,
        val generateUrl: String?,
    )

    internal data class ArchiveMirrorLink(
        val label: String,
        val url: String,
    )

    internal data class ParsedArchivePage(
        val title: String?,
        val mirrors: List<ArchiveMirrorLink>,
    )

    /**
     * Quick check used by +Add / Share Sheet / Clipboard capture to auto-route
     * HubDrive, HubCloud, HBLinks, Pixeldrain preview URLs, and base64-token shorteners.
     */
    fun isLikelyCloudOrMirrorUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        val path = (uri.rawPath ?: "").lowercase(Locale.ROOT)
        val query = uri.rawQuery ?: ""

        if (host.contains("hubdrive") || host.contains("hubcloud") || host.contains("hblinks") ||
            host.contains("gamerxyt") || host.contains("greenmotors") || host.contains("gdflix") ||
            host.contains("vcloud") || host.contains("hubcdn")
        ) {
            return true
        }
        if (host.contains("pixeldrain") && Regex("^/(u|l)/[A-Za-z0-9_-]+").containsMatchIn(path)) {
            return true
        }
        if (path.contains("hubcloud.php")) {
            return true
        }
        // Rotating shortener pattern: https://<any-domain>/?id=<long base64 token>
        val idParam = Regex("(?:^|&)id=([A-Za-z0-9+/=_%-]{40,})").find(query)?.groupValues?.get(1)
        if (!idParam.isNullOrBlank()) {
            return true
        }
        // Rotating archive/file mirror slugs when paired with mirror keywords
        if (Regex("^/archives/\\d+/?$").matches(path) && host.contains("link")) {
            return true
        }
        return false
    }

    /**
     * Decodes obfuscated shortener payloads of the form used by greenmotors.cc / mediator pages:
     * 2x Base64 -> ROT13 -> Base64 -> JSON({"w": ..., "l": ..., "o": base64(url)}).
     */
    fun decodeShortenerPayload(rawToken: String): String? {
        val clean = rawToken.trim().trim('\'', '"')
        if (clean.isEmpty()) return null

        // Primary exact pipeline: b64 -> b64 -> rot13 -> b64 -> JSON.o -> b64
        tryDecodePipeline(clean)?.let { return it }

        // Flexible fallback for slight variations across rotating domains
        val candidates = mutableListOf(clean, rot13(clean))
        var cur = clean
        repeat(5) {
            val dec = safeBase64Decode(cur) ?: return@repeat
            candidates += dec
            candidates += rot13(dec)
            cur = dec
        }
        for (c in candidates) {
            extractUrlFromJsonOrText(c)?.let { return it }
        }
        return null
    }

    private fun tryDecodePipeline(token: String): String? {
        val b1 = safeBase64Decode(token) ?: return null
        val b2 = safeBase64Decode(b1) ?: return null
        val r = rot13(b2)
        val jsonStr = safeBase64Decode(r) ?: return null
        return extractUrlFromJsonOrText(jsonStr)
    }

    private fun extractUrlFromJsonOrText(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            val encodedTarget = obj?.optString("o", "")?.trim().orEmpty()
            if (encodedTarget.isNotEmpty()) {
                val decoded = if (encodedTarget.startsWith("http://") || encodedTarget.startsWith("https://")) {
                    encodedTarget
                } else {
                    safeBase64Decode(encodedTarget)
                }
                if (!decoded.isNullOrBlank() &&
                    (decoded.startsWith("http://") || decoded.startsWith("https://"))
                ) {
                    return decoded.trim()
                }
            }
        }
        return null
    }

    internal fun rot13(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in 'a'..'z' -> sb.append((((ch - 'a') + 13) % 26 + 'a'.code).toChar())
                in 'A'..'Z' -> sb.append((((ch - 'A') + 13) % 26 + 'A'.code).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun safeBase64Decode(input: String): String? {
        return runCatching {
            val normalized = input.trim().replace('-', '+').replace('_', '/')
            val padded = when (normalized.length % 4) {
                2 -> "$normalized=="
                3 -> "$normalized="
                else -> normalized
            }
            val bytes = Base64.getDecoder().decode(padded)
            String(bytes, Charsets.UTF_8)
        }.getOrNull()
    }

    internal fun extractShortenerRedirect(html: String, baseUrl: String): String? {
        // Match s('o', '<base64>', ...) or s("o", "<base64>", ...)
        val sCall = Regex("""\bs\(\s*['"]o['"]\s*,\s*['"]([A-Za-z0-9+/=_-]{32,})['"]""")
            .find(html)?.groupValues?.get(1)
        if (!sCall.isNullOrBlank()) {
            decodeShortenerPayload(sCall)?.let { return it }
        }

        // localStorage.setItem('o', JSON.stringify({value: '...'}))
        val setItem = Regex("""localStorage\.setItem\(\s*['"]o['"]\s*,\s*['"]([A-Za-z0-9+/=_-]{32,})['"]""")
            .find(html)?.groupValues?.get(1)
        if (!setItem.isNullOrBlank()) {
            decodeShortenerPayload(setItem)?.let { return it }
        }

        // Standard meta refresh
        val metaRefresh = Regex(
            """<meta[^>]+http-equiv\s*=\s*['"]refresh['"][^>]+content\s*=\s*['"][^'"]*url\s*=\s*([^'">\s]+)""" ,
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.get(1)
        if (!metaRefresh.isNullOrBlank()) {
            val resolved = resolveUrl(baseUrl, unescapeHtml(metaRefresh))
            if (resolved != null && resolved != baseUrl) return resolved
        }
        return null
    }

    internal fun parseHubDrivePage(html: String, baseUrl: String): ParsedHubDrivePage {
        val fileName = Regex("""<h6[^>]*>([^<]{3,})</h6>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.let { unescapeHtml(it).trim() }
            ?: Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)?.let { unescapeHtml(it).trim() }

        val fileSize = Regex(
            """<td>\s*File\s*Size\s*</td>\s*<td[^>]*>\s*([^<]+?)\s*</td>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(html)?.groupValues?.get(1)?.let { unescapeHtml(it).trim() }

        val downId = Regex("""id\s*=\s*['"]down-id['"][^>]*>\s*([^<\s]+)\s*<""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim()

        val hubCloudHref = extractAnchors(html).firstOrNull { (href, label) ->
            val lowHref = href.lowercase(Locale.ROOT)
            val lowLabel = label.lowercase(Locale.ROOT)
            !lowHref.endsWith("/admin") &&
                (lowLabel.contains("hubcloud") ||
                    (lowHref.contains("hubcloud") && (lowHref.contains("/drive/") || lowHref.contains("/box/"))))
        }?.first

        val resolvedHubCloud = hubCloudHref?.let { resolveUrl(baseUrl, it) }
        return ParsedHubDrivePage(
            fileName = cleanTitle(fileName),
            fileSize = fileSize,
            downId = downId,
            hubCloudUrl = resolvedHubCloud,
        )
    }

    internal fun parseHubCloudEntryPage(html: String, baseUrl: String): ParsedHubCloudEntry {
        val title = Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.let { unescapeHtml(it).trim() }
            ?: Regex("""card-header[^>]*>([^<]{4,})</div>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)?.let { unescapeHtml(it).trim() }

        val size = Regex("""File\s*Size\s*<i[^>]*>\s*([^<]+?)\s*</i>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim()

        val downloadAnchor = Regex(
            """<a\b[^>]*\bid\s*=\s*['"]download['"][^>]*\bhref\s*=\s*['"]([^'"]+)['"]""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(html)?.groupValues?.get(1)
            ?: Regex(
                """<a\b[^>]*\bhref\s*=\s*['"]([^'"]+)['"][^>]*\bid\s*=\s*['"]download['"]""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            ).find(html)?.groupValues?.get(1)
            ?: Regex("""var\s+url\s*=\s*['"](https?://[^'"]+)['"]""")
                .find(html)?.groupValues?.get(1)

        val resolved = downloadAnchor?.let { resolveUrl(baseUrl, unescapeHtml(it)) }
        return ParsedHubCloudEntry(
            fileName = cleanTitle(title),
            fileSize = size,
            generateUrl = resolved,
        )
    }

    internal fun parseHubLinksArchive(html: String, baseUrl: String): ParsedArchivePage {
        val title = Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { stripTags(unescapeHtml(it)).trim() }
            ?.ifBlank { null }
            ?: Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)?.let { unescapeHtml(it).trim() }

        val selfHost = runCatching { URI(baseUrl).host?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()
        val seen = LinkedHashSet<String>()
        val mirrors = mutableListOf<ArchiveMirrorLink>()

        for ((rawHref, rawText) in extractAnchors(html)) {
            val resolved = resolveUrl(baseUrl, rawHref) ?: continue
            val low = resolved.lowercase(Locale.ROOT)
            val uri = runCatching { URI(resolved) }.getOrNull() ?: continue
            val parsedHost = uri.host?.lowercase(Locale.ROOT).orEmpty()
            val parsedPath = (uri.rawPath ?: "").lowercase(Locale.ROOT)
            if (parsedHost.isEmpty() || parsedHost == selfHost) continue
            if (parsedHost.contains("wordpress.org") || parsedHost == "t.me" ||
                parsedHost.endsWith(".t.me") || parsedHost == "tinyurl.com" ||
                parsedHost == "one.one.one.one" || parsedHost.contains("bonus") ||
                parsedPath.endsWith("/admin")
            ) {
                continue
            }

            val isKnownMirror = parsedHost.contains("hubcloud") ||
                parsedHost.contains("hubdrive") ||
                parsedHost.contains("gdflix") ||
                parsedHost.contains("vcloud") ||
                parsedHost.contains("filepress") ||
                parsedHost.contains("fastdl") ||
                parsedHost.contains("pixeldrain") ||
                low.contains("/drive/") ||
                low.contains("/box/") ||
                low.contains("/file/") ||
                low.contains("/hubcloud.php")

            if (!isKnownMirror) continue
            if (!seen.add(resolved)) continue

            val label = when {
                rawText.isNotBlank() && !rawText.lowercase(Locale.ROOT).contains("http") -> rawText
                parsedHost.contains("hubcloud") && low.contains("/box/") -> "HubCloud Box"
                parsedHost.contains("hubcloud") -> "HubCloud"
                parsedHost.contains("hubdrive") -> "HubDrive"
                parsedHost.contains("gdflix") -> "GDFlix"
                parsedHost.contains("vcloud") -> "VCloud"
                parsedHost.contains("pixeldrain") -> "Pixeldrain"
                else -> parsedHost
            }
            mirrors += ArchiveMirrorLink(label = label, url = resolved)
        }

        return ParsedArchivePage(title = cleanTitle(title), mirrors = mirrors)
    }

    internal fun parseHubCloudServerList(
        html: String,
        pageUrl: String,
        sourceMirror: String,
        fallbackTitle: String?,
        fallbackSize: String?,
    ): List<DownloadServerOption> {
        val pageTitle = Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.let { cleanTitle(unescapeHtml(it)) }
            ?: fallbackTitle

        val pageSize = Regex("""File\s*Size\s*<i[^>]*>\s*([^<]+?)\s*</i>""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim()
            ?: fallbackSize

        val seenUrls = LinkedHashSet<String>()
        val results = mutableListOf<DownloadServerOption>()

        for ((rawHref, rawText) in extractAnchors(html)) {
            val href = resolveUrl(pageUrl, rawHref) ?: continue
            val lowHref = href.lowercase(Locale.ROOT)
            val lowText = rawText.lowercase(Locale.ROOT)
            val uri = runCatching { URI(href) }.getOrNull()
            val parsedHost = uri?.host?.lowercase(Locale.ROOT).orEmpty()
            val parsedPath = (uri?.rawPath ?: "").lowercase(Locale.ROOT)

            if (lowText.contains("login") || lowText.contains("create an account") ||
                lowText.contains("telegram") || lowText.contains("tutorial") ||
                lowText.contains("copy link") || lowText.contains("vpn") ||
                parsedHost == "t.me" || parsedHost.endsWith(".t.me") ||
                parsedHost == "one.one.one.one" || parsedHost == "tinyurl.com" ||
                parsedHost.contains("hubcloud.fans") || parsedPath.endsWith("/admin") ||
                parsedHost.contains("hdhub4u")
            ) {
                continue
            }

            val looksLikeDownloadButton = lowText.contains("download") ||
                lowText.contains("server") ||
                lowText.contains("fsl") ||
                lowText.contains("pixel") ||
                lowText.contains("10gbps") ||
                lowText.contains("buzz") ||
                lowText.contains("mgt") ||
                lowText.contains("gofile") ||
                lowText.contains("instant") ||
                lowText.contains("zippy") ||
                lowHref.contains("r2.cloudflarestorage.com") ||
                lowHref.contains("workers.dev") ||
                lowHref.contains("pixeldrain") ||
                lowHref.contains("hubcdn") ||
                lowHref.contains("gofile.io") ||
                lowHref.contains("transfer.it") ||
                lowHref.contains("fuckingfast") ||
                lowHref.contains("buzzheavier")

            if (!looksLikeDownloadButton) continue

            val normalized = normalizeServerOption(
                rawUrl = href,
                rawLabel = rawText,
                pageUrl = pageUrl,
                sourceMirror = sourceMirror,
                title = pageTitle,
                size = pageSize,
            )

            if (!seenUrls.add(normalized.downloadUrl)) continue
            results += normalized
        }

        return results
    }

    internal fun normalizeServerOption(
        rawUrl: String,
        rawLabel: String,
        pageUrl: String,
        sourceMirror: String,
        title: String?,
        size: String?,
    ): DownloadServerOption {
        val uri = runCatching { URI(rawUrl) }.getOrNull()
        val host = uri?.host?.lowercase(Locale.ROOT).orEmpty()
        val path = uri?.rawPath.orEmpty()

        // Pixeldrain preview (/u/<id>) -> direct downloadable API endpoint
        val pixelMatch = Regex("^/u/([A-Za-z0-9_-]+)").find(path)
        if (host.contains("pixeldrain") && pixelMatch != null) {
            val fileId = pixelMatch.groupValues[1]
            val scheme = uri?.scheme ?: "https"
            val direct = "$scheme://$host/api/file/$fileId?download"
            return DownloadServerOption(
                id = "${sourceMirror}_${direct}".hashCode().toString(),
                serverName = cleanServerLabel(rawLabel).ifBlank { "Pixeldrain Direct" },
                sourceMirror = sourceMirror,
                downloadUrl = direct,
                referer = "$scheme://$host/u/$fileId",
                fileName = title,
                fileSize = size,
                directDownloadable = true,
                note = "Direct API (Range supported)",
            )
        }

        // Interactive / JS-or-challenge-gated hosts: let user open in Browser Sniffer or external browser
        val isInteractiveOnly = host.contains("gofile.io") ||
            host.contains("transfer.it") ||
            host.contains("fuckingfast") ||
            host.contains("buzzheavier")

        val isDirectCdn = !isInteractiveOnly && (
            host.contains("r2.cloudflarestorage.com") ||
                host.contains("workers.dev") ||
                host.contains("hubcdn") ||
                host.contains("fsl") ||
                rawUrl.contains("response-content-disposition=", ignoreCase = true) ||
                Regex("""\.(mkv|mp4|avi|webm|zip|rar|7z|iso|tar|gz|pdf|apk)(\?|$)""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(rawUrl)
            )

        val cleanedName = cleanServerLabel(rawLabel).ifBlank { host.ifBlank { "Download Server" } }
        val note = when {
            isInteractiveOnly -> "Interactive host — open in Browser Sniffer to capture"
            isDirectCdn -> "Direct CDN (Multi-connection ready)"
            else -> host
        }

        return DownloadServerOption(
            id = "${sourceMirror}_${rawUrl}".hashCode().toString(),
            serverName = cleanedName,
            sourceMirror = sourceMirror,
            downloadUrl = rawUrl,
            referer = if (isDirectCdn) null else pageUrl,
            fileName = extractFilenameFromUrlOrTitle(rawUrl, title),
            fileSize = size,
            directDownloadable = !isInteractiveOnly,
            note = note,
        )
    }

    /**
     * Full async resolver invoked by Prism UI.
     */
    suspend fun resolve(
        inputUrl: String,
        onProgress: (String) -> Unit = {},
    ): ResolvedLinkBundle = withContext(Dispatchers.IO) {
        val trimmed = inputUrl.trim()
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "Enter a valid http:// or https:// URL"
        }

        val cookies = HashMap<String, MutableMap<String, String>>()
        val visited = HashSet<String>()
        val trace = mutableListOf<String>()
        val collectedOptions = mutableListOf<DownloadServerOption>()
        val discoveredMirrors = LinkedHashSet<String>()

        var bestTitle: String? = null
        var bestSize: String? = null

        fun addTrace(url: String) {
            val shortHost = runCatching {
                val u = URI(url)
                val p = (u.rawPath ?: "").take(28)
                "${u.host}$p"
            }.getOrDefault(url)
            if (trace.lastOrNull() != shortHost) trace += shortHost
        }

        suspend fun resolveRecursive(url: String, depth: Int, referer: String?, mirrorLabel: String?) {
            if (depth > MAX_HOPS) return
            if (!visited.add(url)) return

            addTrace(url)
            val hostLabel = runCatching { URI(url).host ?: url }.getOrDefault(url)
            onProgress("Fetching $hostLabel…")

            // Direct Pixeldrain link normalization
            val uri = runCatching { URI(url) }.getOrNull()
            if (uri?.host?.contains("pixeldrain", ignoreCase = true) == true &&
                Regex("^/u/[A-Za-z0-9_-]+").containsMatchIn(uri.rawPath ?: "")
            ) {
                collectedOptions += normalizeServerOption(
                    rawUrl = url,
                    rawLabel = "Pixeldrain",
                    pageUrl = url,
                    sourceMirror = mirrorLabel ?: "Pixeldrain",
                    title = bestTitle,
                    size = bestSize,
                )
                return
            }

            val resp = fetchHttp(url, referer = referer, cookies = cookies)
            val finalUrl = resp.finalUrl
            if (finalUrl != url) {
                visited.add(finalUrl)
                addTrace(finalUrl)
            }

            // If server directly returned a binary/media file, add it directly
            val cType = resp.contentType.lowercase(Locale.ROOT)
            if (!cType.contains("text/html") && !cType.contains("application/xhtml") && resp.status in 200..299) {
                collectedOptions += DownloadServerOption(
                    id = finalUrl.hashCode().toString(),
                    serverName = "Direct File",
                    sourceMirror = mirrorLabel ?: hostLabel,
                    downloadUrl = finalUrl,
                    referer = referer,
                    fileName = bestTitle,
                    fileSize = bestSize,
                    directDownloadable = true,
                    note = resp.contentType,
                )
                return
            }

            val html = resp.body

            // 1. Shortener / mediator page check (greenmotors, etc.)
            extractShortenerRedirect(html, finalUrl)?.let { nextUrl ->
                onProgress("Decoded redirect -> ${runCatching { URI(nextUrl).host }.getOrDefault(nextUrl)}")
                resolveRecursive(nextUrl, depth + 1, referer = finalUrl, mirrorLabel = mirrorLabel)
                return
            }

            // 2. HubCloud server list page (already shows FSLv2 / FSL / PixelServer / etc.)
            val isServerListPage = html.contains("Download Link Generated", ignoreCase = true) ||
                Regex("""id\s*=\s*['"](?:s3|fsl|pxl-1)['"]""", RegexOption.IGNORE_CASE).containsMatchIn(html) ||
                html.contains("r2.cloudflarestorage.com", ignoreCase = true)
            if (isServerListPage) {
                val opts = parseHubCloudServerList(
                    html = html,
                    pageUrl = finalUrl,
                    sourceMirror = mirrorLabel ?: hostLabel,
                    fallbackTitle = bestTitle,
                    fallbackSize = bestSize,
                )
                opts.firstOrNull()?.fileName?.let { if (bestTitle == null) bestTitle = it }
                opts.firstOrNull()?.fileSize?.let { if (bestSize == null) bestSize = it }
                if (opts.isNotEmpty()) {
                    collectedOptions += opts
                    return
                }
            }

            // 3. HubDrive page (down-id + ajax direct-download + [HubCloud Server])
            val isHubDrive = html.contains("id=\"down-id\"", ignoreCase = true) ||
                html.contains("ajax.php?ajax=direct-download", ignoreCase = true) ||
                (finalUrl.contains("hubdrive", ignoreCase = true) && finalUrl.contains("/file/"))
            if (isHubDrive) {
                val hd = parseHubDrivePage(html, finalUrl)
                if (bestTitle == null && !hd.fileName.isNullOrBlank()) bestTitle = hd.fileName
                if (bestSize == null && !hd.fileSize.isNullOrBlank()) bestSize = hd.fileSize

                // Optional HubDrive instant direct download check
                if (!hd.downId.isNullOrBlank()) {
                    tryHubDriveAjax(finalUrl, hd.downId, cookies)?.let { instantUrl ->
                        collectedOptions += DownloadServerOption(
                            id = "hd_${instantUrl}".hashCode().toString(),
                            serverName = "HubDrive Direct",
                            sourceMirror = mirrorLabel ?: "HubDrive",
                            downloadUrl = instantUrl,
                            referer = finalUrl,
                            fileName = hd.fileName ?: bestTitle,
                            fileSize = hd.fileSize ?: bestSize,
                            directDownloadable = !instantUrl.contains("drive.google.com/file/"),
                            note = "HubDrive Instant Download",
                        )
                    }
                }

                hd.hubCloudUrl?.let { hcUrl ->
                    discoveredMirrors += hcUrl
                    resolveRecursive(
                        url = hcUrl,
                        depth = depth + 1,
                        referer = finalUrl,
                        mirrorLabel = mirrorLabel ?: "HubDrive -> HubCloud",
                    )
                }
                return
            }

            // 4. HubCloud entry / box page (<a id="download" href="...">)
            val entry = parseHubCloudEntryPage(html, finalUrl)
            if (bestTitle == null && !entry.fileName.isNullOrBlank()) bestTitle = entry.fileName
            if (bestSize == null && !entry.fileSize.isNullOrBlank()) bestSize = entry.fileSize
            if (!entry.generateUrl.isNullOrBlank() && entry.generateUrl != finalUrl) {
                discoveredMirrors += entry.generateUrl
                val nextLabel = mirrorLabel ?: when {
                    finalUrl.contains("/box/") -> "HubCloud Box"
                    finalUrl.contains("/drive/") -> "HubCloud Drive"
                    else -> "HubCloud"
                }
                resolveRecursive(entry.generateUrl, depth + 1, referer = finalUrl, mirrorLabel = nextLabel)
                return
            }

            // 5. Archive / Link-aggregator page (e.g. hblinks.lol/archives/...)
            val archive = parseHubLinksArchive(html, finalUrl)
            if (bestTitle == null && !archive.title.isNullOrBlank()) bestTitle = archive.title
            if (archive.mirrors.isNotEmpty()) {
                // Prioritize HubCloud mirrors first, then HubDrive mirrors, so duplicate HubCloud pages skip fast
                val ordered = archive.mirrors.sortedBy {
                    when {
                        it.url.contains("hubcloud", ignoreCase = true) -> 0
                        it.url.contains("hubdrive", ignoreCase = true) -> 1
                        else -> 2
                    }
                }.take(MAX_ARCHIVE_MIRRORS)

                for (mirror in ordered) {
                    discoveredMirrors += mirror.url
                    resolveRecursive(mirror.url, depth + 1, referer = finalUrl, mirrorLabel = mirror.label)
                }
            }
        }

        resolveRecursive(trimmed, depth = 0, referer = null, mirrorLabel = null)

        // Deduplicate by downloadUrl, keeping directDownloadable=true options first
        val deduped = collectedOptions
            .distinctBy { it.downloadUrl }
            .sortedByDescending { it.directDownloadable }

        ResolvedLinkBundle(
            inputUrl = trimmed,
            title = bestTitle,
            fileSize = bestSize,
            trace = trace,
            options = deduped,
            mirrorUrls = discoveredMirrors.toList(),
        )
    }

    private fun tryHubDriveAjax(
        pageUrl: String,
        downId: String,
        cookies: MutableMap<String, MutableMap<String, String>>,
    ): String? {
        return runCatching {
            val base = URI(pageUrl)
            val ajaxUrl = "${base.scheme}://${base.authority}/ajax.php?ajax=direct-download"
            val resp = fetchHttp(
                urlStr = ajaxUrl,
                method = "POST",
                formBody = "id=${java.net.URLEncoder.encode(downId, "UTF-8")}",
                referer = pageUrl,
                extraHeaders = mapOf(
                    "X-Requested-With" to "XMLHttpRequest",
                    "X-Tz" to "+5.30",
                ),
                cookies = cookies,
            )
            val json = JSONObject(resp.body)
            if (json.optString("code") == "200" || json.optInt("code") == 200) {
                val data = json.optJSONObject("data")
                val gd = data?.optString("gd", "")?.trim().orEmpty()
                val file = json.optString("file", "").trim()
                when {
                    gd.startsWith("http://") || gd.startsWith("https://") -> gd
                    gd.isNotEmpty() -> "https://drive.usercontent.google.com/download?id=$gd&export=download&authuser=1"
                    file.startsWith("http://") || file.startsWith("https://") -> file
                    else -> null
                }
            } else {
                null
            }
        }.getOrNull()
    }

    private data class HttpFetchResult(
        val finalUrl: String,
        val status: Int,
        val contentType: String,
        val body: String,
    )

    private fun fetchHttp(
        urlStr: String,
        method: String = "GET",
        formBody: String? = null,
        referer: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        cookies: MutableMap<String, MutableMap<String, String>>,
        redirectsLeft: Int = 6,
    ): HttpFetchResult {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            if (!referer.isNullOrBlank()) {
                setRequestProperty("Referer", referer)
            }
            val cookieHeader = buildCookieHeader(url.host, cookies)
            if (cookieHeader.isNotEmpty()) {
                setRequestProperty("Cookie", cookieHeader)
            }
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            if (method == "POST" && formBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
            }
        }

        return try {
            val status = conn.responseCode
            storeCookies(url.host, conn.headerFields, cookies)
            if (status in listOf(301, 302, 303, 307, 308) && redirectsLeft > 0) {
                val loc = conn.getHeaderField("Location")
                if (!loc.isNullOrBlank()) {
                    val nextUrl = resolveUrl(urlStr, loc) ?: loc
                    conn.disconnect()
                    return fetchHttp(
                        urlStr = nextUrl,
                        method = if (status == 303) "GET" else method,
                        formBody = if (status == 303) null else formBody,
                        referer = urlStr,
                        extraHeaders = extraHeaders,
                        cookies = cookies,
                        redirectsLeft = redirectsLeft - 1,
                    )
                }
            }
            val stream = if (status >= 400) conn.errorStream else conn.inputStream
            val bytes = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (total < 1_500_000) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            } ?: ByteArray(0)
            HttpFetchResult(
                finalUrl = conn.url?.toString() ?: urlStr,
                status = status,
                contentType = conn.contentType ?: "",
                body = String(bytes, Charsets.UTF_8),
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun storeCookies(
        host: String,
        headers: Map<String?, List<String>>,
        store: MutableMap<String, MutableMap<String, String>>,
    ) {
        val setCookies = headers.entries
            .filter { it.key.equals("Set-Cookie", ignoreCase = true) }
            .flatMap { it.value }
        if (setCookies.isEmpty()) return
        val key = host.lowercase(Locale.ROOT)
        val jar = store.getOrPut(key) { LinkedHashMap() }
        for (raw in setCookies) {
            val pair = raw.substringBefore(';').trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
                jar[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
            }
        }
    }

    private fun buildCookieHeader(
        host: String,
        store: Map<String, Map<String, String>>,
    ): String {
        val key = host.lowercase(Locale.ROOT)
        val merged = LinkedHashMap<String, String>()
        for ((cookieHost, vals) in store) {
            if (key == cookieHost || key.endsWith(".$cookieHost")) {
                merged.putAll(vals)
            }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun extractAnchors(html: String): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        val regex = Regex(
            """<a\b[^>]*\bhref\s*=\s*(?:"([^"]*)"|'([^']*)')[^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in regex.findAll(html)) {
            val href = unescapeHtml((m.groupValues[1].ifEmpty { m.groupValues[2] })).trim()
            if (href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:", ignoreCase = true)) {
                continue
            }
            val label = stripTags(unescapeHtml(m.groupValues[3])).replace(Regex("""\s+"""), " ").trim()
            list += href to label
        }
        return list
    }

    private fun stripTags(html: String): String = html.replace(Regex("<[^>]+>"), " ")

    private fun cleanTitle(raw: String?): String? {
        val s = raw?.replace(Regex("""\s+"""), " ")?.trim() ?: return null
        if (s.isEmpty() || s.equals("Redirecting ...", ignoreCase = true) ||
            s.equals("HubCloud", ignoreCase = true) || s.equals("HubDrive", ignoreCase = true)
        ) {
            return null
        }
        return s
    }

    private fun cleanServerLabel(raw: String): String {
        var s = raw.replace(Regex("""\s+"""), " ").trim()
        s = s.removePrefix("Download").trim()
        if (s.startsWith("[") && s.endsWith("]") && s.length > 2) {
            s = s.substring(1, s.length - 1).trim()
        }
        return s
    }

    private fun extractFilenameFromUrlOrTitle(url: String, fallbackTitle: String?): String? {
        val decodedDisp = Regex("""filename%3D%22([^%]+(?:%[0-9A-Fa-f]{2}[^&]*)*)""", RegexOption.IGNORE_CASE)
            .find(url)?.groupValues?.get(1)
        if (!decodedDisp.isNullOrBlank()) {
            val name = runCatching {
                java.net.URLDecoder.decode(decodedDisp, "UTF-8").trim('"', ' ')
            }.getOrNull()
            if (!name.isNullOrBlank()) return name
        }
        return fallbackTitle
    }

    private fun resolveUrl(baseUrl: String, ref: String): String? {
        val cleaned = ref.trim()
            .replace(" ", "%20")
            .replace("[", "%5B")
            .replace("]", "%5D")
        return runCatching {
            val u = URI(baseUrl).resolve(cleaned).toString()
            if (u.startsWith("http://") || u.startsWith("https://")) u else null
        }.getOrNull()
    }

    internal fun unescapeHtml(s: String): String {
        return s
            .replace("&amp;", "&")
            .replace("&#038;", "&")
            .replace("&#38;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}
