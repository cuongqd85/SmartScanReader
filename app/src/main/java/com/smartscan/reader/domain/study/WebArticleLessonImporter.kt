package com.smartscan.reader.domain.study

import com.smartscan.reader.data.local.entity.DocumentEntity
import com.smartscan.reader.data.remote.SharedHttpClient
import com.smartscan.reader.data.remote.SharedHttpClient.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ExtractedWebArticle(
    val title: String,
    val content: String,
    val sourceUrl: String
)

/**
 * Bộ bóc tách bài báo tiếng Anh thuần Kotlin từ HTML (không cần thư viện ngoài nặng).
 */
object HtmlArticleExtractor {
    private const val MIN_ARTICLE_CONTAINER_CHARS = 150
    private val COMMENT_REGEX = Regex("""<!--.*?-->""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val NON_CONTENT_BLOCK_REGEX = Regex(
        """<(script|style|noscript|svg|nav|header|footer|aside|form|iframe|button)[^>]*>.*?</\1>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val ARTICLE_TAG_REGEX = Regex(
        """<article[^>]*>(.*?)</article>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val MAIN_TAG_REGEX = Regex(
        """<main[^>]*>(.*?)</main>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val BODY_TAG_REGEX = Regex(
        """<body[^>]*>(.*?)</body>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val OG_TITLE_REGEX = Regex(
        """<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["'][^>]*>""",
        RegexOption.IGNORE_CASE
    )
    private val OG_TITLE_ALT_REGEX = Regex(
        """<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:title["'][^>]*>""",
        RegexOption.IGNORE_CASE
    )
    private val TWITTER_TITLE_REGEX = Regex(
        """<meta[^>]+name=["']twitter:title["'][^>]+content=["']([^"']+)["'][^>]*>""",
        RegexOption.IGNORE_CASE
    )
    private val TITLE_TAG_REGEX = Regex(
        """<title[^>]*>(.*?)</title>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val H1_REGEX = Regex(
        """<h1[^>]*>(.*?)</h1>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val BLOCK_ELEMENT_REGEX = Regex(
        """<(h[1-4]|p|li|blockquote)(?:\s[^>]*)?>(.*?)</\1>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val TAG_REGEX = Regex("""<[^>]+>""")
    private val BR_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val NUMERIC_HEX_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")
    private val NUMERIC_DEC_ENTITY_REGEX = Regex("""&#(\d+);""")
    private val SITE_SUFFIX_REGEX = Regex("""\s[|\-–—]\s[^|\-–—]{2,40}$""")

    fun validateArticleUrl(rawUrl: String): Result<String> = runCatching {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "Vui lòng nhập đường dẫn URL bài báo tiếng Anh." }
        val normalized = if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) {
            if (trimmed.contains("://")) {
                error("Chỉ hỗ trợ liên kết http:// hoặc https://.")
            }
            "https://$trimmed"
        } else {
            trimmed
        }
        val parsed = normalized.toHttpUrlOrNull()
            ?: error("Đường dẫn URL không hợp lệ.")
        require(parsed.scheme == "http" || parsed.scheme == "https") {
            "Chỉ hỗ trợ liên kết http:// hoặc https://."
        }
        val host = parsed.host.lowercase(Locale.ROOT)
        require(host.isNotBlank() && host.contains('.')) {
            "Tên miền URL không hợp lệ."
        }
        require(host != "localhost" && !host.startsWith("127.") && host != "0.0.0.0") {
            "Không hỗ trợ tải URL nội bộ."
        }
        parsed.toString()
    }

    fun extract(html: String, sourceUrl: String): Result<ExtractedWebArticle> = runCatching {
        require(html.isNotBlank()) { "Trang web không có nội dung HTML." }

        val withoutComments = COMMENT_REGEX.replace(html, " ")
        val title = extractTitle(withoutComments, sourceUrl)

        val articleCandidate = ARTICLE_TAG_REGEX.find(withoutComments)?.groupValues?.get(1)
        val mainCandidate = MAIN_TAG_REGEX.find(withoutComments)?.groupValues?.get(1)
        val bodyCandidate = BODY_TAG_REGEX.find(withoutComments)?.groupValues?.get(1) ?: withoutComments

        val articleParas = articleCandidate?.let { extractParagraphs(it) }.orEmpty()
        val mainParas = mainCandidate?.let { extractParagraphs(it) }.orEmpty()

        val chosenParas = when {
            articleParas.sumOf { it.length } >= MIN_ARTICLE_CONTAINER_CHARS || articleParas.size >= 2 -> articleParas
            mainParas.sumOf { it.length } >= MIN_ARTICLE_CONTAINER_CHARS || mainParas.size >= 2 -> mainParas
            else -> extractParagraphs(bodyCandidate)
        }

        // Bỏ tiêu đề lặp lại ở đoạn đầu tiên nếu trùng khớp chính xác với title đã trích
        val cleanedParas = if (chosenParas.size > 1 && chosenParas.first().equals(title, ignoreCase = true)) {
            chosenParas.drop(1)
        } else {
            chosenParas
        }

        val content = cleanedParas.joinToString("\n\n").trim()
        require(content.isNotBlank()) {
            "Không trích xuất được nội dung bài viết từ trang web này (trang có thể yêu cầu JavaScript hoặc đăng nhập)."
        }

        ExtractedWebArticle(
            title = title,
            content = content,
            sourceUrl = sourceUrl
        )
    }

    private fun extractTitle(html: String, sourceUrl: String): String {
        val raw = OG_TITLE_REGEX.find(html)?.groupValues?.get(1)
            ?: OG_TITLE_ALT_REGEX.find(html)?.groupValues?.get(1)
            ?: TWITTER_TITLE_REGEX.find(html)?.groupValues?.get(1)
            ?: H1_REGEX.find(html)?.groupValues?.get(1)?.let { stripTagsAndDecode(it) }
            ?: TITLE_TAG_REGEX.find(html)?.groupValues?.get(1)?.let { stripTagsAndDecode(it) }
            ?: ""

        val decoded = decodeHtmlEntities(stripTags(raw)).replace(WHITESPACE_REGEX, " ").trim()
        val trimmedSuffix = SITE_SUFFIX_REGEX.replace(decoded, "").trim()
        return trimmedSuffix.ifBlank { decoded }.ifBlank {
            sourceUrl.toHttpUrlOrNull()?.host ?: "English Article"
        }
    }

    private fun extractParagraphs(fragment: String): List<String> {
        val scrubbed = NON_CONTENT_BLOCK_REGEX.replace(fragment, " ")
        val result = mutableListOf<String>()
        val seen = mutableSetOf<String>()

        BLOCK_ELEMENT_REGEX.findAll(scrubbed).forEach { match ->
            val tag = match.groupValues[1].lowercase(Locale.ROOT)
            val inner = match.groupValues[2]
            val text = stripTagsAndDecode(inner)
            if (text.isBlank()) return@forEach

            // Bỏ rác điều hướng ngắn ở thẻ p/li nhưng giữ heading ngắn
            val isHeading = tag.startsWith("h")
            if (!isHeading && text.length < 18 && !text.contains('.') && !text.contains('?') && !text.contains('!')) {
                return@forEach
            }
            val dedupeKey = text.lowercase(Locale.ROOT)
            if (seen.add(dedupeKey)) {
                result.add(text)
            }
        }
        return result
    }

    private fun stripTagsAndDecode(htmlFragment: String): String {
        val withNewlines = BR_REGEX.replace(htmlFragment, " ")
        return decodeHtmlEntities(stripTags(withNewlines))
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun stripTags(input: String): String = TAG_REGEX.replace(input, " ")

    fun decodeHtmlEntities(input: String): String {
        var out = input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&rdquo;", "”")
            .replace("&ldquo;", "“")
            .replace("&hellip;", "...")
            .replace("&copy;", "©")

        out = NUMERIC_HEX_ENTITY_REGEX.replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        out = NUMERIC_DEC_ENTITY_REGEX.replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return out
    }
}

/**
 * Tải HTML bài báo tiếng Anh bằng OkHttpClient dùng chung, trích xuất tiêu đề + nội dung sạch
 * rồi dựng bài học tức thì qua [EnglishTextLessonImporter] để mở thẳng Reader.
 */
class WebArticleLessonImporter(
    private val textLessonImporter: EnglishTextLessonImporter,
    private val httpClient: OkHttpClient = SharedHttpClient.base.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    suspend fun importFromUrl(
        rawUrl: String,
        explicitTitle: String? = null,
        folderName: String = TextLessonPlanner.DEFAULT_ENGLISH_FOLDER,
        onProgress: (String) -> Unit = {}
    ): Result<DocumentEntity> = withContext(Dispatchers.IO) {
        try {
            val validatedUrl = HtmlArticleExtractor.validateArticleUrl(rawUrl).getOrThrow()
            onProgress("Đang tải nội dung bài báo...")
            val html = downloadHtml(validatedUrl).getOrThrow()
            onProgress("Đang trích xuất văn bản sạch...")
            val article = HtmlArticleExtractor.extract(html, validatedUrl).getOrThrow()
            val chosenTitle = explicitTitle?.trim()?.takeIf { it.isNotEmpty() } ?: article.title
            textLessonImporter.importFromText(
                rawContent = article.content,
                explicitTitle = chosenTitle,
                folderName = folderName,
                onProgress = { cur, tot ->
                    onProgress("Đang dựng trang bài học $cur/$tot...")
                }
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private suspend fun downloadHtml(url: String): Result<String> {
        val request = try {
            Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) SmartScanReader/2.4.0"
                )
                .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
        } catch (err: Throwable) {
            return Result.failure(IllegalArgumentException("Đường dẫn URL không hợp lệ.", err))
        }

        return try {
            httpClient.awaitResponse(request).use { response ->
                if (!response.isSuccessful) {
                    return Result.failure(
                        IllegalStateException("Không thể tải trang web (HTTP ${response.code}).")
                    )
                }
                val body = response.body
                    ?: return Result.failure(IllegalStateException("Trang web trả về nội dung rỗng."))
                val contentType = body.contentType()
                val subtype = contentType?.subtype?.lowercase(Locale.ROOT).orEmpty()
                if (subtype.isNotEmpty() &&
                    !subtype.contains("html") &&
                    !subtype.contains("xhtml") &&
                    !subtype.contains("xml") &&
                    !subtype.contains("plain")
                ) {
                    return Result.failure(
                        IllegalArgumentException("URL không phải trang bài viết HTML ($contentType).")
                    )
                }
                val declaredLength = body.contentLength()
                if (declaredLength > MAX_HTML_BYTES) {
                    return Result.failure(
                        IllegalArgumentException("Trang web quá lớn (tối đa ${MAX_HTML_BYTES / (1024 * 1024)} MB).")
                    )
                }
                val bytes = body.byteStream().use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_HTML_BYTES) {
                            throw IllegalArgumentException(
                                "Trang web quá lớn (tối đa ${MAX_HTML_BYTES / (1024 * 1024)} MB)."
                            )
                        }
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                val charset: Charset = contentType?.charset(StandardCharsets.UTF_8) ?: StandardCharsets.UTF_8
                Result.success(String(bytes, charset))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(
                IllegalStateException(
                    "Lỗi kết nối khi tải bài viết: ${err.message ?: "không xác định"}.",
                    err
                )
            )
        }
    }

    companion object {
        const val MAX_HTML_BYTES = 2 * 1024 * 1024 // 2 MB
    }
}
