package com.smartscan.reader.domain.scanner

import com.smartscan.reader.domain.ocr.OcrBlock
import com.smartscan.reader.domain.ocr.OcrEngine
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.time.DateTimeException
import java.time.LocalDate
import java.util.Date
import java.util.Locale

data class TitleNamingOptions(
    val stripAccents: Boolean = true,
    val preferDocumentDate: Boolean = true
)

data class SmartTitleResult(
    val title: String,
    val usedDetectedHeading: Boolean,
    val detectedDateYyMmDd: String = "",
    val docTypeCode: String = "",
    val docNumber: String = "",
    val summary: String = "",
    val extractedText: String = "",
    val isOfficialDocument: Boolean = false
)

/**
 * Tự động đọc nội dung trang 1 và đặt tên file theo chuẩn:
 * - Văn bản có loại & số hiệu: `YYMMDD_<LOAI>_<SO>_<Trich yeu khong dau dung khoang trang>`
 *   (ví dụ: `261221_QD_125_Phe duyet du an`)
 * - Hồ sơ không số hiệu / phi văn bản: `YYMMDD_<Tom tat noi dung khong dau dung khoang trang>`
 *   (ví dụ: `261221_Hoa don dien luc thang 12`)
 *
 * Phần mã đầu nối bằng dấu gạch dưới `_`, phần trích yếu phía sau KHÔNG có dấu gạch dưới.
 * Giữ tương thích ngược với API v1 (`extractTitle`, `extractTitleResult`).
 */
class SmartTitleGenerator(
    private val ocrEngine: OcrEngine? = null
) {

    suspend fun generateTitleFromImage(
        firstPageFile: File,
        timestampMillis: Long = System.currentTimeMillis(),
        options: TitleNamingOptions = TitleNamingOptions()
    ): SmartTitleResult {
        val fallback = SmartTitleResult(
            title = formatFallbackTitleV2(timestampMillis, options.stripAccents),
            usedDetectedHeading = false,
            detectedDateYyMmDd = formatYyMmDd(timestampMillis)
        )
        val engine = ocrEngine ?: return fallback
        if (!firstPageFile.exists() || !firstPageFile.isFile) return fallback

        return runCatching {
            val result = engine.recognize(firstPageFile).getOrNull() ?: return fallback
            extractSmartTitleV2(result.blocks, timestampMillis, options)
        }.getOrDefault(fallback)
    }

    companion object {
        const val MAX_HEADING_LENGTH = 45
        const val MAX_SUMMARY_LENGTH = 48
        private const val UPPER_HALF_MAX_TOP = 0.52f
        private val MULTI_SPACE_REGEX = Regex("""\s+""")
        private val COMBINING_MARKS_REGEX = Regex("""\p{InCombiningDiacriticalMarks}+""")
        private val EDGE_DECORATION_REGEX = Regex(
            """^[\s•·▪◦|—–\-=*#~_"'`.,:;!?()\[\]{}]+|[\s•·▪◦|—–\-=*#~_"`.,:;()\[\]{}]+$"""
        )
        private val INVALID_FILE_CHARS_REGEX = Regex("""[/\\:*?"<>|]+""")
        private val PAGE_HEADER_REGEX = Regex(
            """^(?:page|trang|p\.?|pg\.?|ch\.?)\s*\d+(?:\s*(?:of|/|trên|tren)\s*\d+)?$""",
            RegexOption.IGNORE_CASE
        )
        private val PAGE_FRACTION_REGEX = Regex("""^\d+\s*[/\-–—]\s*\d+$""")
        private val DATE_ONLY_REGEX = Regex("""^\d{1,4}[\-/.\s]\d{1,2}[\-/.\s]\d{1,4}$""")
        private val URL_OR_EMAIL_REGEX = Regex("""(?:https?://|www\.|@\w+\.\w+)""", RegexOption.IGNORE_CASE)

        // Nhận diện ngày tháng văn bản tiếng Việt: "ngày 15 tháng 12 năm 2026" (có hoặc không dấu)
        private val VI_LONG_DATE_REGEX = Regex(
            """ngay\s+(\d{1,2})\s+thang\s+(\d{1,2})\s+nam\s+(\d{4})""",
            RegexOption.IGNORE_CASE
        )
        // Nhận diện ngày dạng dd/MM/yyyy hoặc dd-MM-yyyy hoặc dd.MM.yyyy
        private val NUMERIC_DMY_DATE_REGEX = Regex(
            """\b(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4})\b"""
        )
        // Nhận diện ngày ISO: YYYY-MM-DD hoặc YYYY/MM/DD
        private val ISO_YMD_DATE_REGEX = Regex(
            """\b(\d{4})[/\-.](\d{1,2})[/\-.](\d{1,2})\b"""
        )
        // Nhận diện ngày tiếng Anh: "21 Dec 2026", "21 December 2026" hoặc "Dec 21, 2026"
        private val EN_MONTH_MAP = mapOf(
            "jan" to 1, "january" to 1,
            "feb" to 2, "february" to 2,
            "mar" to 3, "march" to 3,
            "apr" to 4, "april" to 4,
            "may" to 5,
            "jun" to 6, "june" to 6,
            "jul" to 7, "july" to 7,
            "aug" to 8, "august" to 8,
            "sep" to 9, "sept" to 9, "september" to 9,
            "oct" to 10, "october" to 10,
            "nov" to 11, "november" to 11,
            "dec" to 12, "december" to 12
        )
        private val EN_DMY_DATE_REGEX = Regex(
            """\b(\d{1,2})\s+(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)[,.]?\s+(\d{4})\b""",
            RegexOption.IGNORE_CASE
        )
        private val EN_MDY_DATE_REGEX = Regex(
            """\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\s+(\d{1,2})[,.]?\s+(\d{4})\b""",
            RegexOption.IGNORE_CASE
        )
        // Nhận diện số hiệu văn bản: "Số: 125/QĐ-UBND", "So 48/2026/HD-ABC", "Số: 001234"
        // Loại trừ Mã số, Số ĐT, Số TK, Số nhà, Số lượng.
        private val DOC_NUMBER_REGEX = Regex(
            """(?<!\bma\s)(?:^|\s)so\s*[:.]?\s*(?!(?:dt|dien\s+thoai|tk|tai\s+khoan|nha|luong|cmnd|cccd|thu\s+tu)\b)([0-9][0-9A-Za-z\-]{0,12})(?:\s*/\s*([0-9A-Za-zĐđ\-]{1,20}))?(?:\s*/\s*([0-9A-Za-zĐđ\-]{1,20}))?""",
            RegexOption.IGNORE_CASE
        )
        private val EXCLUDED_NUMBER_PREFIX_REGEX = Regex(
            """\b(?:ma\s+so|so\s+dt|so\s+dien\s+thoai|so\s+tk|so\s+tai\s+khoan|so\s+nha|so\s+luong|so\s+thue|mst|so\s+cmnd|so\s+cccd|so\s+thu\s+tu)\b""",
            RegexOption.IGNORE_CASE
        )
        // Nhận diện trích yếu "V/v ..." hoặc "Về việc ..." (giữ dấu gốc khi match NFC)
        private val SUBJECT_PREFIX_UNICODE_REGEX = Regex(
            """^(?:v\s*/\s*v|về\s+việc|ve\s+viec|trích\s+yếu|trich\s+yeu|chủ\s+đề|chu\s+de)\s*[:\-–—.]?\s*(.+)$""",
            setOf(RegexOption.IGNORE_CASE)
        )
        private val SUBJECT_PREFIX_REGEX = Regex(
            """^(?:v\s*/\s*v|ve\s+viec|trich\s+yeu|chu\s+de)\s*[:\-–—.]?\s*(.+)$""",
            RegexOption.IGNORE_CASE
        )
        private val NATIONAL_OR_BOILERPLATE_PATTERNS = listOf(
            Regex("""cong\s+hoa\s+xa\s+hoi\s+chu\s+nghia\s+viet\s+nam""", RegexOption.IGNORE_CASE),
            Regex("""doc\s+lap\s*[\-–—,.]?\s*tu\s+do\s*[\-–—,.]?\s*hanh\s+phuc""", RegexOption.IGNORE_CASE),
            Regex("""^kinh\s+gui\b""", RegexOption.IGNORE_CASE),
            Regex("""^noi\s+nhan\b""", RegexOption.IGNORE_CASE),
            Regex("""^can\s+cu\b""", RegexOption.IGNORE_CASE),
            Regex("""^xet\s+de\s+nghi\b""", RegexOption.IGNORE_CASE),
            Regex("""^mau\s+so\b""", RegexOption.IGNORE_CASE),
            Regex("""^ky\s+hieu\b""", RegexOption.IGNORE_CASE),
            Regex("""^dieu\s+\d+\b""", RegexOption.IGNORE_CASE)
        )
        // So khớp tiêu đề cơ quan CÓ XÉT DẤU TIẾNG VIỆT (không xóa nhầm "Số liệu...", "Phong cách...", "So sánh...").
        private val AGENCY_HEADER_UNICODE_REGEX = Regex(
            """^(?:ủy\s+ban\s+nhân\s+dân|uy\s+ban\s+nhan\s+dan|ubnd|hđnd|hdnd|hội\s+đồng\s+nhân\s+dân|hoi\s+dong\s+nhan\s+dan|bộ\s+\p{L}|sở\s+\p{L}|phòng\s+\p{L}|ban\s+quản\s+lý|ban\s+quan\s+ly|công\s+ty\s+(?:tnhh|cổ\s+phần|cp)|cong\s+ty\s+(?:tnhh|co\s+phan|cp))""",
            RegexOption.IGNORE_CASE
        )
        private val PURE_TYPE_HEADINGS = setOf(
            "quyet dinh", "cong van", "hop dong", "thong bao", "bien ban",
            "to trinh", "bao cao", "chi thi", "nghi quyet", "ke hoach",
            "giay moi", "giay uy quyen", "phieu thu", "phieu chi", "de xuat"
        )
        private val TYPE_CODE_MAP = linkedMapOf(
            "HDON" to "HDON",
            "HDGT" to "HDON",
            "HDKT" to "HD",
            "TTR" to "TTr",
            "GUQ" to "GUQ",
            "QD" to "QD",
            "CV" to "CV",
            "HD" to "HD",
            "TB" to "TB",
            "BB" to "BB",
            "BC" to "BC",
            "CT" to "CT",
            "NQ" to "NQ",
            "KH" to "KH",
            "GM" to "GM",
            "PT" to "PT",
            "PC" to "PC",
            "DX" to "DX"
        )

        // region API v1 (giữ tương thích ngược)
        fun formatDateSuffix(timestampMillis: Long): String {
            val formatter = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault())
            return formatter.format(Date(timestampMillis))
        }

        fun formatFallbackTitle(timestampMillis: Long): String {
            val formatter = SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.getDefault())
            return "Scan ${formatter.format(Date(timestampMillis))}"
        }

        fun extractTitle(
            blocks: List<OcrBlock>,
            timestampMillis: Long = System.currentTimeMillis()
        ): String = extractTitleResult(blocks, timestampMillis).title

        fun extractTitleResult(
            blocks: List<OcrBlock>,
            timestampMillis: Long = System.currentTimeMillis()
        ): SmartTitleResult {
            val heading = pickHeadingLine(blocks)
            return if (heading != null) {
                SmartTitleResult(
                    title = "$heading (${formatDateSuffix(timestampMillis)})",
                    usedDetectedHeading = true
                )
            } else {
                SmartTitleResult(
                    title = formatFallbackTitle(timestampMillis),
                    usedDetectedHeading = false
                )
            }
        }
        // endregion

        // region API v2 (YYMMDD_LOAI_SO_Trich yeu / YYMMDD_Tom tat)
        fun formatYyMmDd(timestampMillis: Long): String {
            val formatter = SimpleDateFormat("yyMMdd", Locale.US)
            return formatter.format(Date(timestampMillis))
        }

        fun formatFallbackTitleV2(
            timestampMillis: Long,
            stripAccents: Boolean = true
        ): String {
            val yyMmDd = formatYyMmDd(timestampMillis)
            val hhMm = SimpleDateFormat("HHmm", Locale.US).format(Date(timestampMillis))
            val label = if (stripAccents) "Tai lieu scan $hhMm" else "Tài liệu scan $hhMm"
            return "${yyMmDd}_$label"
        }

        fun isValidYyMmDd(value: String): Boolean {
            if (value.length != 6 || !value.all { it.isDigit() }) return false
            val month = value.substring(2, 4).toIntOrNull() ?: return false
            val day = value.substring(4, 6).toIntOrNull() ?: return false
            return month in 1..12 && day in 1..31
        }

        fun stripVietnameseAccents(input: String): String {
            if (input.isEmpty()) return ""
            val replaced = input.replace('đ', 'd').replace('Đ', 'D')
            val normalized = Normalizer.normalize(replaced, Normalizer.Form.NFD)
            return COMBINING_MARKS_REGEX.replace(normalized, "")
        }

        fun normalizeDocTypeCode(raw: String): String {
            val ascii = stripVietnameseAccents(raw)
                .replace(Regex("""[^A-Za-z]"""), "")
                .uppercase(Locale.US)
            if (ascii.isEmpty()) return ""
            return TYPE_CODE_MAP[ascii] ?: ascii.take(6)
        }

        fun sanitizeDocNumber(raw: String): String {
            val beforeSlash = raw.trim().substringBefore('/').trim()
            return stripVietnameseAccents(beforeSlash)
                .replace(Regex("""[^0-9A-Za-z\-]"""), "")
                .trim('-')
                .take(12)
        }

        fun sanitizeSummary(
            rawSummary: String,
            stripAccents: Boolean = true,
            maxLength: Int = MAX_SUMMARY_LENGTH
        ): String {
            if (rawSummary.isBlank()) return ""
            var cleaned = rawSummary
                .replace('\u00A0', ' ')
                .replace('_', ' ') // Tuyệt đối không dùng dấu gạch dưới trong phần nội dung sau mã đầu
                .replace(INVALID_FILE_CHARS_REGEX, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
            cleaned = EDGE_DECORATION_REGEX.replace(cleaned, "").trim()
            if (stripAccents) {
                cleaned = stripVietnameseAccents(cleaned)
            }
            // Nếu toàn chữ in hoa (ví dụ tiêu đề "PHÊ DUYỆT DỰ ÁN"), chuyển sang sentence case tự nhiên
            val letters = cleaned.filter { it.isLetter() }
            if (letters.length >= 4 && letters.all { it.isUpperCase() }) {
                cleaned = cleaned.lowercase(Locale.getDefault())
            }
            cleaned = cleaned.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
            }
            cleaned = cleaned.replace('_', ' ').replace(MULTI_SPACE_REGEX, " ").trim()
            return truncateAtWordBoundary(cleaned, maxLength)
        }

        fun formatStandardizedTitle(
            yyMmDd: String,
            docTypeCode: String = "",
            docNumber: String = "",
            summary: String,
            stripAccents: Boolean = true
        ): String? {
            val cleanSummary = sanitizeSummary(summary, stripAccents = stripAccents)
            if (cleanSummary.isEmpty()) return null
            val safeDate = if (isValidYyMmDd(yyMmDd)) yyMmDd else formatYyMmDd(System.currentTimeMillis())
            val cleanType = normalizeDocTypeCode(docTypeCode)
            val cleanNumber = sanitizeDocNumber(docNumber)
            return if (cleanType.isNotEmpty() && cleanNumber.isNotEmpty()) {
                "${safeDate}_${cleanType}_${cleanNumber}_$cleanSummary"
            } else {
                "${safeDate}_$cleanSummary"
            }
        }

        fun extractSmartTitleV2(
            blocks: List<OcrBlock>,
            timestampMillis: Long = System.currentTimeMillis(),
            options: TitleNamingOptions = TitleNamingOptions()
        ): SmartTitleResult {
            val orderedBlocks = if (blocks.any { it.bbox.isValid }) {
                blocks.sortedWith(compareBy<OcrBlock>({ it.bbox.top }, { it.bbox.left }))
            } else {
                blocks
            }
            val allLines = orderedBlocks.flatMap { block ->
                block.text.lines().map { it.replace('\u00A0', ' ').trim() }
            }.filter { it.isNotEmpty() }

            val fullText = allLines.joinToString("\n")
            val scanDate = formatYyMmDd(timestampMillis)
            val docDate = if (options.preferDocumentDate) extractVietnameseDateYyMmDd(fullText) else null
            val resolvedDate = docDate ?: scanDate

            if (allLines.isEmpty()) {
                return SmartTitleResult(
                    title = formatFallbackTitleV2(timestampMillis, options.stripAccents),
                    usedDetectedHeading = false,
                    detectedDateYyMmDd = resolvedDate,
                    extractedText = ""
                )
            }

            val (detectedNumber, typeFromNumber) = extractDocNumberAndType(allLines)
            val typeFromHeading = detectDocTypeFromLines(allLines)
            val subjectFromVv = extractSubjectAfterVv(allLines)

            val docTypeCode = when {
                typeFromNumber.isNotEmpty() -> typeFromNumber
                typeFromHeading.isNotEmpty() -> typeFromHeading
                detectedNumber.isNotEmpty() && subjectFromVv != null -> "CV"
                else -> ""
            }

            val isOfficial = docTypeCode.isNotEmpty() && detectedNumber.isNotEmpty()
            val summaryRaw = subjectFromVv
                ?: pickBodySummaryLine(allLines, docTypeCode)
                ?: pickHeadingLine(blocks)

            val formattedTitle = summaryRaw?.let { raw ->
                formatStandardizedTitle(
                    yyMmDd = resolvedDate,
                    docTypeCode = if (isOfficial) docTypeCode else "",
                    docNumber = if (isOfficial) detectedNumber else "",
                    summary = raw,
                    stripAccents = options.stripAccents
                )
            }

            return if (formattedTitle != null) {
                SmartTitleResult(
                    title = formattedTitle,
                    usedDetectedHeading = true,
                    detectedDateYyMmDd = resolvedDate,
                    docTypeCode = if (isOfficial) docTypeCode else docTypeCode,
                    docNumber = if (isOfficial) detectedNumber else "",
                    summary = sanitizeSummary(summaryRaw, stripAccents = options.stripAccents),
                    extractedText = fullText,
                    isOfficialDocument = isOfficial
                )
            } else {
                SmartTitleResult(
                    title = formatFallbackTitleV2(timestampMillis, options.stripAccents),
                    usedDetectedHeading = false,
                    detectedDateYyMmDd = resolvedDate,
                    extractedText = fullText
                )
            }
        }

        internal fun extractVietnameseDateYyMmDd(text: String): String? {
            val ascii = stripVietnameseAccents(text)
            VI_LONG_DATE_REGEX.find(ascii)?.let { match ->
                val day = match.groupValues[1].toIntOrNull()
                val month = match.groupValues[2].toIntOrNull()
                val year = match.groupValues[3].toIntOrNull()
                formatValidDate(year, month, day)?.let { return it }
            }
            // Chỉ lấy ngày hợp lệ đầu tiên ở nửa đầu văn bản để tránh nhầm ngày tham chiếu phía cuối
            val headText = ascii.take(1200)
            for (match in ISO_YMD_DATE_REGEX.findAll(headText)) {
                val year = match.groupValues[1].toIntOrNull()
                val month = match.groupValues[2].toIntOrNull()
                val day = match.groupValues[3].toIntOrNull()
                formatValidDate(year, month, day)?.let { return it }
            }
            for (match in NUMERIC_DMY_DATE_REGEX.findAll(headText)) {
                val day = match.groupValues[1].toIntOrNull()
                val month = match.groupValues[2].toIntOrNull()
                val year = match.groupValues[3].toIntOrNull()
                formatValidDate(year, month, day)?.let { return it }
            }
            for (match in EN_DMY_DATE_REGEX.findAll(headText)) {
                val day = match.groupValues[1].toIntOrNull()
                val month = EN_MONTH_MAP[match.groupValues[2].lowercase(Locale.ROOT)]
                val year = match.groupValues[3].toIntOrNull()
                formatValidDate(year, month, day)?.let { return it }
            }
            for (match in EN_MDY_DATE_REGEX.findAll(headText)) {
                val month = EN_MONTH_MAP[match.groupValues[1].lowercase(Locale.ROOT)]
                val day = match.groupValues[2].toIntOrNull()
                val year = match.groupValues[3].toIntOrNull()
                formatValidDate(year, month, day)?.let { return it }
            }
            return null
        }

        private fun formatValidDate(year: Int?, month: Int?, day: Int?): String? {
            if (year == null || month == null || day == null) return null
            if (year !in 1990..2099 || month !in 1..12 || day !in 1..31) return null
            val validDate = try {
                LocalDate.of(year, month, day)
            } catch (_: DateTimeException) {
                return null
            }
            val yy = validDate.year % 100
            return String.format(Locale.ROOT, "%02d%02d%02d", yy, validDate.monthValue, validDate.dayOfMonth)
        }

        internal fun extractDocNumberAndType(lines: List<String>): Pair<String, String> {
            for (line in lines.take(18)) {
                val ascii = stripVietnameseAccents(line)
                if (ascii.contains("mau so", ignoreCase = true)) continue
                val cleanedForMatch = EXCLUDED_NUMBER_PREFIX_REGEX.replace(ascii, "   ")
                val match = DOC_NUMBER_REGEX.find(cleanedForMatch) ?: continue
                val numberCandidate = sanitizeDocNumber(match.groupValues[1])
                if (numberCandidate.isEmpty()) continue
                val segments = listOf(match.groupValues[2], match.groupValues[3])
                    .filter { it.isNotBlank() }
                var detectedType = ""
                for (seg in segments) {
                    val parts = seg.split('-').map { it.trim() }.filter { it.isNotEmpty() }
                    for (part in parts) {
                        if (part.matches(Regex("""^\d{4}$"""))) continue
                        val upper = part.uppercase(Locale.ROOT)
                        val mapped = TYPE_CODE_MAP[upper]
                        if (mapped != null) {
                            detectedType = mapped
                            break
                        }
                    }
                    if (detectedType.isNotEmpty()) break
                }
                return numberCandidate to detectedType
            }
            return "" to ""
        }

        internal fun detectDocTypeFromLines(lines: List<String>): String {
            for (line in lines.take(18)) {
                val rawAscii = stripVietnameseAccents(cleanCandidateLine(line)).lowercase(Locale.US)
                if (SUBJECT_PREFIX_REGEX.containsMatchIn(rawAscii)) continue
                when {
                    rawAscii == "quyet dinh" || rawAscii.startsWith("quyet dinh ") -> return "QD"
                    rawAscii == "cong van" || rawAscii.startsWith("cong van ") -> return "CV"
                    rawAscii == "hop dong" || rawAscii.startsWith("hop dong ") -> return "HD"
                    rawAscii == "thong bao" || rawAscii.startsWith("thong bao ") -> return "TB"
                    rawAscii == "bien ban" || rawAscii.startsWith("bien ban ") -> return "BB"
                    rawAscii == "to trinh" || rawAscii.startsWith("to trinh ") -> return "TTr"
                    rawAscii == "bao cao" || rawAscii.startsWith("bao cao ") -> return "BC"
                    rawAscii == "hoa don" || rawAscii.startsWith("hoa don ") -> return "HDON"
                    rawAscii == "chi thi" || rawAscii.startsWith("chi thi ") -> return "CT"
                    rawAscii == "nghi quyet" || rawAscii.startsWith("nghi quyet ") -> return "NQ"
                    rawAscii == "ke hoach" || rawAscii.startsWith("ke hoach ") -> return "KH"
                    rawAscii == "giay moi" || rawAscii.startsWith("giay moi ") -> return "GM"
                    rawAscii == "giay uy quyen" || rawAscii.startsWith("giay uy quyen ") -> return "GUQ"
                    rawAscii == "phieu thu" || rawAscii.startsWith("phieu thu ") -> return "PT"
                    rawAscii == "phieu chi" || rawAscii.startsWith("phieu chi ") -> return "PC"
                    rawAscii == "de xuat" || rawAscii.startsWith("de xuat ") -> return "DX"
                }
            }
            return ""
        }

        private fun extractSubjectAfterVv(lines: List<String>): String? {
            for (i in lines.indices) {
                // Match trực tiếp trên chuỗi NFC gốc để giữ trọn dấu tiếng Việt khi stripAccents = false
                val originalNfc = Normalizer.normalize(lines[i].trim(), Normalizer.Form.NFC)
                val unicodeMatch = SUBJECT_PREFIX_UNICODE_REGEX.find(originalNfc)
                val rawContent = if (unicodeMatch != null) {
                    unicodeMatch.groupValues[1]
                } else {
                    val ascii = stripVietnameseAccents(originalNfc)
                    if (!SUBJECT_PREFIX_REGEX.containsMatchIn(ascii)) continue
                    val colonIdx = originalNfc.indexOf(':').takeIf { it in 0..18 }
                    if (colonIdx != null) {
                        originalNfc.substring(colonIdx + 1)
                    } else {
                        val vvIdx = originalNfc.lowercase(Locale.ROOT).indexOf("v/v")
                        if (vvIdx >= 0) originalNfc.substring(vvIdx + 3) else continue
                    }
                }.trim()
                val cleaned = cleanCandidateLine(rawContent)
                if (cleaned.length >= 3) return cleaned
            }
            return null
        }

        private fun pickBodySummaryLine(lines: List<String>, detectedTypeCode: String): String? {
            // 1. Nếu có dòng tiêu đề loại văn bản thuần (VD: "QUYẾT ĐỊNH"), ưu tiên dòng kế tiếp mang nội dung trích yếu
            val typeHeadingIdx = lines.indexOfFirst { line ->
                val ascii = stripVietnameseAccents(cleanCandidateLine(line)).lowercase(Locale.US)
                ascii in PURE_TYPE_HEADINGS
            }
            if (typeHeadingIdx >= 0) {
                for (j in (typeHeadingIdx + 1) until minOf(lines.size, typeHeadingIdx + 5)) {
                    if (isRawNoiseLine(lines[j])) continue
                    val candidate = cleanCandidateLine(lines[j])
                    if (isUsefulSummaryLine(candidate, skipAgencyHeader = true)) {
                        return candidate
                    }
                }
            }

            // 2. Bỏ qua quốc hiệu, tiêu ngữ, số hiệu, ngày tháng, tên cơ quan, URL/email, header số trang
            val firstPass = lines.firstOrNull { line ->
                if (isRawNoiseLine(line)) return@firstOrNull false
                val cleaned = cleanCandidateLine(line)
                isUsefulSummaryLine(cleaned, skipAgencyHeader = true)
            }
            if (firstPass != null) return cleanCandidateLine(firstPass)

            // 3. Nếu hồ sơ ngắn chỉ có 1 dòng tên cơ quan / loại văn bản (VD: "Hóa đơn điện lực tháng 12")
            return lines.firstOrNull { line ->
                if (isRawNoiseLine(line)) return@firstOrNull false
                val cleaned = cleanCandidateLine(line)
                isUsefulSummaryLine(cleaned, skipAgencyHeader = false)
            }?.let { cleanCandidateLine(it) }
        }

        private fun isRawNoiseLine(rawLine: String): Boolean {
            val trimmed = rawLine.trim().replace(MULTI_SPACE_REGEX, " ")
            if (trimmed.isEmpty()) return true
            if (URL_OR_EMAIL_REGEX.containsMatchIn(trimmed)) return true
            if (PAGE_HEADER_REGEX.matches(trimmed)) return true
            if (PAGE_FRACTION_REGEX.matches(trimmed)) return true
            if (DATE_ONLY_REGEX.matches(trimmed)) return true
            return false
        }

        private fun isUsefulSummaryLine(line: String, skipAgencyHeader: Boolean): Boolean {
            if (!isMeaningfulHeading(line)) return false
            val lineNfc = Normalizer.normalize(line, Normalizer.Form.NFC)
            val ascii = stripVietnameseAccents(lineNfc)
            if (NATIONAL_OR_BOILERPLATE_PATTERNS.any { it.containsMatchIn(ascii) }) return false
            if (VI_LONG_DATE_REGEX.containsMatchIn(ascii)) return false
            val cleanedForDocNo = EXCLUDED_NUMBER_PREFIX_REGEX.replace(ascii, "   ")
            if (cleanedForDocNo.trimStart() == ascii.trimStart() &&
                DOC_NUMBER_REGEX.find(cleanedForDocNo)?.range?.first == 0
            ) return false
            val lowerAscii = ascii.lowercase(Locale.ROOT)
            if (lowerAscii.startsWith("so:") || lowerAscii.startsWith("so ")) {
                if (ascii.contains('/') && !EXCLUDED_NUMBER_PREFIX_REGEX.containsMatchIn(lowerAscii)) return false
            }
            if (lowerAscii in PURE_TYPE_HEADINGS) return false
            if (skipAgencyHeader && AGENCY_HEADER_UNICODE_REGEX.containsMatchIn(lineNfc)) return false
            return true
        }
        // endregion

        internal fun pickHeadingLine(blocks: List<OcrBlock>): String? {
            if (blocks.isEmpty()) return null

            val hasValidBboxes = blocks.any { it.bbox.isValid }
            val candidates = if (hasValidBboxes) {
                blocks
                    .filter { !it.bbox.isValid || it.bbox.top <= UPPER_HALF_MAX_TOP }
                    .sortedWith(compareBy<OcrBlock>({ it.bbox.top }, { it.bbox.left }))
                    .ifEmpty { blocks.sortedWith(compareBy<OcrBlock>({ it.bbox.top }, { it.bbox.left })).take(4) }
            } else {
                blocks.take(5)
            }

            for (block in candidates) {
                val lines = block.text.lines()
                for (rawLine in lines) {
                    if (isRawNoiseLine(rawLine)) continue
                    val cleaned = cleanCandidateLine(rawLine)
                    if (isMeaningfulHeading(cleaned)) {
                        return truncateAtWordBoundary(cleaned, MAX_HEADING_LENGTH)
                    }
                }
            }
            return null
        }

        internal fun cleanCandidateLine(raw: String): String {
            val collapsed = raw
                .replace('\u00A0', ' ')
                .replace(INVALID_FILE_CHARS_REGEX, " ")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim()
            return EDGE_DECORATION_REGEX.replace(collapsed, "").trim()
        }

        internal fun isMeaningfulHeading(line: String): Boolean {
            if (line.length < 3) return false
            if (PAGE_HEADER_REGEX.matches(line)) return false
            if (PAGE_FRACTION_REGEX.matches(line)) return false
            if (DATE_ONLY_REGEX.matches(line)) return false
            if (URL_OR_EMAIL_REGEX.containsMatchIn(line)) return false

            val nonSpaceChars = line.filterNot { it.isWhitespace() }
            if (nonSpaceChars.isEmpty()) return false
            val letterCount = nonSpaceChars.count { it.isLetter() }
            if (letterCount < 2) return false
            val letterRatio = letterCount.toFloat() / nonSpaceChars.length.toFloat()
            return letterRatio >= 0.45f
        }

        internal fun truncateAtWordBoundary(text: String, maxLength: Int): String {
            val clean = text.trim()
            if (clean.length <= maxLength) return clean

            val slice = clean.substring(0, maxLength)
            val lastSpace = slice.lastIndexOf(' ')
            val truncated = if (lastSpace >= maxLength / 3) {
                slice.substring(0, lastSpace)
            } else {
                slice
            }
            return truncated.trimEnd { ch ->
                ch.isWhitespace() || ch in charArrayOf(',', ':', ';', '-', '–', '—', '(', '[', '{', '.', '•')
            }.ifBlank { slice.trim() }
        }
    }
}
