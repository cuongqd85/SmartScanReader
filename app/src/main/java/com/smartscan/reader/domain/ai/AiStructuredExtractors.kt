package com.smartscan.reader.domain.ai

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract
import com.smartscan.reader.domain.export.ExportFileNameHelper
import com.smartscan.reader.domain.scanner.ImageFilterProcessor
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

@Serializable
data class ExtractedTable(
    val title: String = "",
    val headers: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList()
) {
    val columnCount: Int
        get() = maxOf(
            headers.size,
            rows.maxOfOrNull { it.size } ?: 0
        )

    val isEmpty: Boolean
        get() = headers.none { it.isNotBlank() } && rows.all { row -> row.none { it.isNotBlank() } }

    fun normalized(): ExtractedTable {
        val cols = columnCount
        if (cols == 0) return ExtractedTable(title = title.trim())
        val normHeaders = if (headers.isEmpty()) {
            emptyList()
        } else {
            List(cols) { idx -> headers.getOrNull(idx)?.trim().orEmpty() }
        }
        val normRows = rows
            .map { row -> List(cols) { idx -> row.getOrNull(idx)?.trim().orEmpty() } }
            .filter { row -> row.any { it.isNotEmpty() } }
        return ExtractedTable(
            title = title.trim(),
            headers = normHeaders,
            rows = normRows
        )
    }
}

@Serializable
data class ExtractedBusinessCard(
    val fullName: String = "",
    val organization: String = "",
    val title: String = "",
    val phones: List<String> = emptyList(),
    val emails: List<String> = emptyList(),
    val website: String = "",
    val address: String = "",
    val notes: String = ""
) {
    val hasAnyContactInfo: Boolean
        get() = fullName.isNotBlank() ||
            organization.isNotBlank() ||
            phones.any { it.isNotBlank() } ||
            emails.any { it.isNotBlank() }

    fun sanitized(): ExtractedBusinessCard = ExtractedBusinessCard(
        fullName = fullName.trim(),
        organization = organization.trim(),
        title = title.trim(),
        phones = phones.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        emails = emails.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        website = website.trim(),
        address = address.trim(),
        notes = notes.trim()
    )
}

/**
 * Trình trích xuất Bảng biểu từ ảnh tài liệu (hóa đơn, bảng kê, báo giá, danh sách...)
 * sang định dạng CSV chuẩn Excel (UTF-8 BOM + chống CSV Formula Injection).
 */
object AiTableExtractor {
    const val UTF8_BOM = "\uFEFF"
    private val FORMULA_TRIGGERS = charArrayOf('=', '+', '-', '@', '\t', '\r')
    private val TRIMMED_FORMULA_TRIGGERS = charArrayOf('=', '+', '-', '@')

    const val TABLE_EXTRACTION_PROMPT =
        """You are a high-precision document table extractor for Vietnamese and English invoices, price quotes, schedules, financial statements, and forms.
Inspect the image and extract the main structured table accurately.
Rules:
1. Preserve Vietnamese diacritics, numbers, currency symbols, dates, codes, and units faithfully.
2. Merge multi-line text inside the same cell into a single clean string separated by a space.
3. Ensure every row in "rows" aligns to the exact same column order as "headers". Pad empty cells with "".
4. If the document has multiple related tables of the same columns, combine their data rows in reading order; otherwise extract the primary data table.
5. If there is NO table or tabular list on the page, return {"title":"","headers":[],"rows":[]}.
Return ONLY valid JSON:
{"title":"Short table title","headers":["Column 1","Column 2"],"rows":[["Row1 Col1","Row1 Col2"]]}."""

    fun parseTableJson(
        rawText: String,
        json: Json = AiJsonUtils.defaultJson()
    ): ExtractedTable {
        val unwrapped = AiJsonUtils.unwrapJsonText(rawText)
        if (unwrapped.isEmpty()) {
            throw SerializationException("AI trả về kết quả trích bảng trống.")
        }
        val root = try {
            json.parseToJsonElement(unwrapped) as? JsonObject
        } catch (e: Exception) {
            throw SerializationException("Phản hồi JSON bảng biểu từ AI không hợp lệ.", e)
        } ?: throw SerializationException("Phản hồi bảng biểu từ AI không phải đối tượng JSON.")

        val title = (root["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val headers = (root["headers"] as? JsonArray)
            ?.map { elem -> jsonElementToCellText(elem) }
            .orEmpty()
        val rows = (root["rows"] as? JsonArray)
            ?.mapNotNull { rowElem ->
                val arr = rowElem as? JsonArray ?: return@mapNotNull null
                arr.map { cellElem -> jsonElementToCellText(cellElem) }
            }
            .orEmpty()

        val normalized = ExtractedTable(
            title = title,
            headers = headers,
            rows = rows
        ).normalized()

        if (normalized.isEmpty) {
            throw IllegalStateException("Không phát hiện bảng biểu nào trên trang này.")
        }
        return normalized
    }

    fun escapeCsvCell(raw: String): String {
        val cleaned = raw.replace("\r\n", "\n").replace("\r", "\n")
        if (cleaned.isEmpty()) return ""
        val firstChar = cleaned[0]
        val firstNonWs = cleaned.trimStart().firstOrNull()
        // Chống CSV Formula Injection (Excel / LibreOffice / Google Sheets) kể cả khi có khoảng trắng đầu ô.
        val neutralized = if (firstChar in FORMULA_TRIGGERS ||
            (firstNonWs != null && firstNonWs in TRIMMED_FORMULA_TRIGGERS)
        ) {
            "'$cleaned"
        } else {
            cleaned
        }
        val needsQuotes = neutralized.any { it == ',' || it == '"' || it == '\n' || it == ';' }
        if (!needsQuotes) return neutralized
        return "\"${neutralized.replace("\"", "\"\"")}\""
    }

    fun buildCsvContent(table: ExtractedTable): String {
        val norm = table.normalized()
        require(!norm.isEmpty) { "Bảng dữ liệu đang trống, không thể xuất CSV." }
        val sb = StringBuilder()
        sb.append(UTF8_BOM)
        if (norm.headers.isNotEmpty()) {
            sb.append(norm.headers.joinToString(",") { escapeCsvCell(it) }).append("\r\n")
        }
        for (row in norm.rows) {
            sb.append(row.joinToString(",") { escapeCsvCell(it) }).append("\r\n")
        }
        return sb.toString()
    }

    fun buildTsvContent(table: ExtractedTable): String {
        val norm = table.normalized()
        val lines = buildList {
            if (norm.headers.isNotEmpty()) {
                add(norm.headers.joinToString("\t") { sanitizeTsvCell(it) })
            }
            norm.rows.forEach { row ->
                add(row.joinToString("\t") { sanitizeTsvCell(it) })
            }
        }
        return lines.joinToString("\n")
    }

    private fun sanitizeTsvCell(raw: String): String {
        val singleLine = raw.replace("\r\n", " ").replace('\n', ' ').replace('\t', ' ').trim()
        val firstNonWs = singleLine.trimStart().firstOrNull()
        return if (firstNonWs != null && firstNonWs in TRIMMED_FORMULA_TRIGGERS) {
            "'$singleLine"
        } else {
            singleLine
        }
    }

    fun exportToCsvFile(
        table: ExtractedTable,
        outputDir: File,
        suggestedBaseName: String = "bang_trich_xuat"
    ): Result<File> = runCatching {
        val csvContent = buildCsvContent(table)
        if (!outputDir.exists()) outputDir.mkdirs()
        val fileName = ExportFileNameHelper.buildSafeFileName(
            documentTitle = suggestedBaseName.ifBlank { table.title.ifBlank { "bang_trich_xuat" } },
            suffix = "_table",
            extension = "csv"
        )
        val outFile = File(outputDir, fileName)
        val tempFile = File.createTempFile("$fileName.", ".tmp", outputDir)
        val bytes = csvContent.toByteArray(StandardCharsets.UTF_8)
        try {
            FileOutputStream(tempFile).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            ImageFilterProcessor.replaceFileAtomically(tempFile, outFile)
            outFile
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private fun jsonElementToCellText(element: JsonElement?): String {
        return when (element) {
            null -> ""
            is JsonPrimitive -> element.contentOrNull?.trim().orEmpty()
            is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            else -> element.toString().trim()
        }
    }
}

/**
 * Trình trích xuất Danh thiếp (Name Card) & tạo tệp vCard `.vcf` chuẩn RFC 6350
 * kèm Intent mở ứng dụng Danh bạ hệ thống không cần quyền `WRITE_CONTACTS`.
 */
object BusinessCardVcardBuilder {
    private const val VCARD_MAX_LINE_OCTETS = 75

    const val BUSINESS_CARD_PROMPT =
        """You are an accurate Vietnamese and international business card (name card) parser.
Inspect the image and extract contact details into ONLY valid JSON:
{
  "fullName": "Full person name with accurate Vietnamese diacritics if present",
  "organization": "Company, agency, or organization name",
  "title": "Job title / position / department",
  "phones": ["Primary phone", "Secondary phone"],
  "emails": ["email@example.com"],
  "website": "https://... or domain if printed",
  "address": "Full street/office address on single line",
  "notes": "Tax ID, fax, or extra tagline if useful, else empty string"
}
Rules:
1. Keep phone numbers clean (preserve leading '+' or '0' and digits, strip labels like 'Tel:', 'Mobile:', 'ĐT:').
2. If a field is absent on the card, use "" (or [] for arrays). Do NOT invent information."""

    fun parseBusinessCardJson(
        rawText: String,
        json: Json = AiJsonUtils.defaultJson()
    ): ExtractedBusinessCard {
        val unwrapped = AiJsonUtils.unwrapJsonText(rawText)
        if (unwrapped.isEmpty()) {
            throw SerializationException("AI trả về dữ liệu danh thiếp trống.")
        }
        val root = try {
            json.parseToJsonElement(unwrapped) as? JsonObject
        } catch (e: Exception) {
            throw SerializationException("Phản hồi JSON danh thiếp từ AI không hợp lệ.", e)
        } ?: throw SerializationException("Phản hồi danh thiếp từ AI không phải đối tượng JSON.")

        fun readString(vararg keys: String): String {
            for (k in keys) {
                val v = (root[k] as? JsonPrimitive)?.contentOrNull?.trim()
                if (!v.isNullOrEmpty()) return v
            }
            return ""
        }

        fun readStringList(vararg keys: String): List<String> {
            for (k in keys) {
                when (val elem = root[k]) {
                    is JsonArray -> {
                        val list = elem.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                            .filter { it.isNotEmpty() }
                        if (list.isNotEmpty()) return list
                    }
                    is JsonPrimitive -> {
                        val single = elem.contentOrNull?.trim().orEmpty()
                        if (single.isNotEmpty()) {
                            return single.split(',', ';', '|').map { it.trim() }.filter { it.isNotEmpty() }
                        }
                    }
                    else -> Unit
                }
            }
            return emptyList()
        }

        val parsed = ExtractedBusinessCard(
            fullName = readString("fullName", "full_name", "name"),
            organization = readString("organization", "company", "org"),
            title = readString("title", "jobTitle", "job_title", "position"),
            phones = readStringList("phones", "phone", "tel"),
            emails = readStringList("emails", "email"),
            website = readString("website", "url", "web"),
            address = readString("address", "addr"),
            notes = readString("notes", "note")
        ).sanitized()

        if (!parsed.hasAnyContactInfo) {
            throw IllegalStateException("Không nhận diện được thông tin liên hệ nào trên trang này.")
        }
        return parsed
    }

    /**
     * Escape giá trị thuộc tính vCard chuẩn RFC 6350 §3.4:
     * `\` -> `\\`, newline -> `\n`, `,` -> `\,`, `;` -> `\;`.
     */
    fun escapeVcardValue(raw: String): String {
        if (raw.isEmpty()) return ""
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n")
        val sb = StringBuilder(normalized.length + 8)
        for (ch in normalized) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                ',' -> sb.append("\\,")
                ';' -> sb.append("\\;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Gấp dòng dài theo chuẩn RFC 6350 §3.2 (tối đa 75 octets UTF-8 mỗi dòng, nối bằng `\r\n `),
     * đảm bảo không bao giờ cắt ngang giữa các byte của ký tự UTF-8 tiếng Việt.
     */
    fun foldVcardLine(line: String, maxOctets: Int = VCARD_MAX_LINE_OCTETS): String {
        val safeMax = maxOctets.coerceAtLeast(16)
        val totalBytes = line.toByteArray(StandardCharsets.UTF_8)
        if (totalBytes.size <= safeMax) return line

        val result = StringBuilder(line.length + 16)
        var currentOctets = 0
        var limitForCurrentLine = safeMax
        var index = 0
        while (index < line.length) {
            val codePoint = line.codePointAt(index)
            val charCount = Character.charCount(codePoint)
            val chunk = line.substring(index, index + charCount)
            val chunkOctets = chunk.toByteArray(StandardCharsets.UTF_8).size
            if (currentOctets + chunkOctets > limitForCurrentLine && currentOctets > 0) {
                result.append("\r\n ")
                currentOctets = 0
                // Dòng tiếp nối đã có 1 byte dấu cách ở đầu nên phần nội dung còn (safeMax - 1) octets.
                limitForCurrentLine = (safeMax - 1).coerceAtLeast(8)
            }
            result.append(chunk)
            currentOctets += chunkOctets
            index += charCount
        }
        return result.toString()
    }

    fun buildVcard(card: ExtractedBusinessCard): String {
        val clean = card.sanitized()
        require(clean.hasAnyContactInfo) { "Thông tin danh thiếp đang trống." }

        val displayName = clean.fullName.ifBlank {
            clean.organization.ifBlank {
                clean.phones.firstOrNull() ?: clean.emails.firstOrNull() ?: "Contact"
            }
        }
        val (familyName, givenName) = splitNameForVcard(clean.fullName)

        val lines = mutableListOf<String>()
        lines += "BEGIN:VCARD"
        lines += "VERSION:4.0"
        lines += foldVcardLine("FN:${escapeVcardValue(displayName)}")
        lines += foldVcardLine(
            "N:${escapeVcardValue(familyName)};${escapeVcardValue(givenName)};;;"
        )
        if (clean.organization.isNotBlank()) {
            lines += foldVcardLine("ORG:${escapeVcardValue(clean.organization)}")
        }
        if (clean.title.isNotBlank()) {
            lines += foldVcardLine("TITLE:${escapeVcardValue(clean.title)}")
        }
        clean.phones.forEachIndexed { idx, phone ->
            val cleanPhone = sanitizePhoneValue(phone)
            if (cleanPhone.isNotEmpty()) {
                val typeParam = if (idx == 0) "work,voice" else "cell,voice"
                lines += foldVcardLine("TEL;TYPE=\"$typeParam\":${escapeVcardValue(cleanPhone)}")
            }
        }
        clean.emails.forEach { email ->
            lines += foldVcardLine("EMAIL;TYPE=work:${escapeVcardValue(email)}")
        }
        if (clean.website.isNotBlank()) {
            val normalizedUrl = normalizeWebsiteUrl(clean.website)
            lines += foldVcardLine("URL:${escapeVcardValue(normalizedUrl)}")
        }
        if (clean.address.isNotBlank()) {
            // ADR format (RFC 6350 §6.3.1): pobox;ext;street;locality;region;code;country
            lines += foldVcardLine("ADR;TYPE=work:;;${escapeVcardValue(clean.address)};;;;")
        }
        if (clean.notes.isNotBlank()) {
            lines += foldVcardLine("NOTE:${escapeVcardValue(clean.notes)}")
        }
        lines += "END:VCARD"
        return lines.joinToString("\r\n") + "\r\n"
    }

    fun exportToVcfFile(
        card: ExtractedBusinessCard,
        outputDir: File,
        suggestedBaseName: String = ""
    ): Result<File> = runCatching {
        val vcfContent = buildVcard(card)
        if (!outputDir.exists()) outputDir.mkdirs()
        val baseTitle = suggestedBaseName.ifBlank {
            card.fullName.ifBlank { card.organization.ifBlank { "contact_card" } }
        }
        val fileName = ExportFileNameHelper.buildSafeFileName(
            documentTitle = baseTitle,
            suffix = "",
            extension = "vcf"
        )
        val outFile = File(outputDir, fileName)
        val tempFile = File.createTempFile("$fileName.", ".tmp", outputDir)
        val bytes = vcfContent.toByteArray(StandardCharsets.UTF_8)
        try {
            FileOutputStream(tempFile).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            ImageFilterProcessor.replaceFileAtomically(tempFile, outFile)
            outFile
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    /**
     * Tạo Intent mở trình thêm liên hệ chuẩn của Android — không cần quyền `WRITE_CONTACTS`.
     */
    fun buildInsertContactIntent(card: ExtractedBusinessCard): Intent {
        val clean = card.sanitized()
        return Intent(ContactsContract.Intents.Insert.ACTION).apply {
            type = ContactsContract.RawContacts.CONTENT_TYPE
            if (clean.fullName.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.NAME, clean.fullName)
            }
            if (clean.organization.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.COMPANY, clean.organization)
            }
            if (clean.title.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.JOB_TITLE, clean.title)
            }
            clean.phones.getOrNull(0)?.let {
                putExtra(ContactsContract.Intents.Insert.PHONE, sanitizePhoneValue(it))
                putExtra(
                    ContactsContract.Intents.Insert.PHONE_TYPE,
                    ContactsContract.CommonDataKinds.Phone.TYPE_WORK
                )
            }
            clean.phones.getOrNull(1)?.let {
                putExtra(ContactsContract.Intents.Insert.SECONDARY_PHONE, sanitizePhoneValue(it))
                putExtra(
                    ContactsContract.Intents.Insert.SECONDARY_PHONE_TYPE,
                    ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                )
            }
            clean.phones.getOrNull(2)?.let {
                putExtra(ContactsContract.Intents.Insert.TERTIARY_PHONE, sanitizePhoneValue(it))
                putExtra(
                    ContactsContract.Intents.Insert.TERTIARY_PHONE_TYPE,
                    ContactsContract.CommonDataKinds.Phone.TYPE_OTHER
                )
            }
            clean.emails.getOrNull(0)?.let {
                putExtra(ContactsContract.Intents.Insert.EMAIL, it)
                putExtra(
                    ContactsContract.Intents.Insert.EMAIL_TYPE,
                    ContactsContract.CommonDataKinds.Email.TYPE_WORK
                )
            }
            clean.emails.getOrNull(1)?.let {
                putExtra(ContactsContract.Intents.Insert.SECONDARY_EMAIL, it)
                putExtra(
                    ContactsContract.Intents.Insert.SECONDARY_EMAIL_TYPE,
                    ContactsContract.CommonDataKinds.Email.TYPE_OTHER
                )
            }
            clean.emails.getOrNull(2)?.let {
                putExtra(ContactsContract.Intents.Insert.TERTIARY_EMAIL, it)
            }
            if (clean.address.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.POSTAL, clean.address)
                putExtra(
                    ContactsContract.Intents.Insert.POSTAL_TYPE,
                    ContactsContract.CommonDataKinds.StructuredPostal.TYPE_WORK
                )
            }
            val combinedNotes = buildList {
                if (clean.website.isNotBlank()) add("Website: ${normalizeWebsiteUrl(clean.website)}")
                if (clean.notes.isNotBlank()) add(clean.notes)
            }.joinToString("\n")
            if (combinedNotes.isNotBlank()) {
                putExtra(ContactsContract.Intents.Insert.NOTES, combinedNotes)
            }
        }
    }

    private fun splitNameForVcard(fullName: String): Pair<String, String> {
        val parts = fullName.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> "" to ""
            parts.size == 1 -> "" to parts[0]
            else -> parts.first() to parts.drop(1).joinToString(" ")
        }
    }

    private fun sanitizePhoneValue(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val sb = StringBuilder(trimmed.length)
        trimmed.forEachIndexed { idx, ch ->
            if (ch.isDigit() || (ch == '+' && idx == 0) || ch == '-' || ch == ' ' || ch == '(' || ch == ')') {
                sb.append(ch)
            }
        }
        return sb.toString().trim().ifEmpty { trimmed }
    }

    private fun normalizeWebsiteUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }
}

object AiVisionImagePreparer {
    private const val MAX_DIRECT_JPEG_BYTES = 2_400_000L

    fun encodeFileToJpegBytes(
        imageFile: File,
        maxDimension: Int = 2048,
        jpegQuality: Int = 88
    ): ByteArray {
        require(imageFile.exists() && imageFile.length() > 0L) {
            "Không tìm thấy tệp ảnh trang cần phân tích."
        }
        val isJpegExt = imageFile.extension.lowercase() in setOf("jpg", "jpeg")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imageFile.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight

        if (isJpegExt &&
            srcW in 1..maxDimension &&
            srcH in 1..maxDimension &&
            imageFile.length() <= MAX_DIRECT_JPEG_BYTES
        ) {
            return imageFile.readBytes()
        }

        var inSampleSize = 1
        val longest = maxOf(srcW, srcH)
        while (longest / (inSampleSize * 2) >= maxDimension) {
            inSampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(imageFile.absolutePath, decodeOpts)
            ?: error("Không thể giải mã tệp ảnh trang để gửi AI Vision.")
        try {
            val maxDecoded = maxOf(decoded.width, decoded.height)
            val targetBitmap = if (maxDecoded > maxDimension && maxDimension > 0) {
                val scale = maxDimension.toFloat() / maxDecoded.toFloat()
                val dstW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val dstH = (decoded.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, dstW, dstH, true)
            } else {
                decoded
            }
            try {
                val out = ByteArrayOutputStream()
                targetBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(60, 96), out)
                return out.toByteArray()
            } finally {
                if (targetBitmap !== decoded && !targetBitmap.isRecycled) {
                    targetBitmap.recycle()
                }
            }
        } finally {
            if (!decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }
}
