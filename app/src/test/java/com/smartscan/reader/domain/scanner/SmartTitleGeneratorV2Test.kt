package com.smartscan.reader.domain.scanner

import com.smartscan.reader.domain.ai.AiDocumentNamingPayload
import com.smartscan.reader.domain.ai.AiDocumentNamingService
import com.smartscan.reader.domain.ocr.NormalizedRect
import com.smartscan.reader.domain.ocr.OcrBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SmartTitleGeneratorV2Test {

    private fun fixedTs(year: Int, month1Based: Int, day: Int, hour: Int = 9, minute: Int = 30): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun block(text: String, top: Float = 0.1f) =
        OcrBlock(text = text, bbox = NormalizedRect(0.05f, top, 0.95f, (top + 0.08f).coerceAtMost(1f)))

    @Test
    fun t01_quyetDinhWithNationalMottoAndVietnameseDate() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM\nĐộc lập - Tự do - Hạnh phúc", 0.05f),
                block("Số: 125/QĐ-UBND", 0.14f),
                block("Hà Nội, ngày 15 tháng 12 năm 2026", 0.18f),
                block("QUYẾT ĐỊNH\nPhê duyệt dự án", 0.25f)
            ),
            ts
        )
        assertTrue(res.usedDetectedHeading)
        assertTrue(res.isOfficialDocument)
        assertEquals("261215_QD_125_Phe duyet du an", res.title)
    }

    @Test
    fun t02_congVanWithVvPrefix() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("CÔNG TY CỔ PHẦN ABC", 0.04f),
                block("Số: 48/CV-KT", 0.12f),
                block("V/v Báo cáo tiến độ tháng 12", 0.20f)
            ),
            ts
        )
        assertEquals("261221_CV_48_Bao cao tien do thang 12", res.title)
    }

    @Test
    fun t03_congVanWithVeViecAndYearInNumber() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("Số: 48/2026/UBND-KT", 0.10f),
                block("Về việc triển khai kế hoạch năm mới", 0.20f)
            ),
            ts
        )
        assertEquals("261221_CV_48_Trien khai ke hoach nam moi", res.title)
    }

    @Test
    fun t04_hopDongWithHdCode() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM", 0.04f),
                block("Độc lập - Tự do - Hạnh phúc", 0.08f),
                block("Số: 09/HĐ-ABC", 0.15f),
                block("HỢP ĐỒNG\nCung cấp thiết bị văn phòng", 0.22f)
            ),
            ts
        )
        assertEquals("261221_HD_09_Cung cap thiet bi van phong", res.title)
    }

    @Test
    fun t05_thongBaoWithTbCodeAndNumericDate() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("Số: 12/TB-BQL", 0.10f),
                block("Ngày 05/11/2026", 0.14f),
                block("THÔNG BÁO\nLịch nghỉ lễ cuối năm", 0.22f)
            ),
            ts
        )
        assertEquals("261105_TB_12_Lich nghi le cuoi nam", res.title)
    }

    @Test
    fun t06_bienBanWithBbCode() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("Số: 22/BB-KT", 0.10f),
                block("BIÊN BẢN\nNghiệm thu công trình", 0.20f)
            ),
            ts
        )
        assertEquals("261221_BB_22_Nghiem thu cong trinh", res.title)
    }

    @Test
    fun t07_toTrinhPreservesMixedCaseTTr() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("Số: 07/TTr-PKT", 0.10f),
                block("TỜ TRÌNH\nXin phê duyệt kinh phí", 0.20f)
            ),
            ts
        )
        assertEquals("261221_TTr_07_Xin phe duyet kinh phi", res.title)
    }

    @Test
    fun t08_baoCaoWithBcCode() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("Số: 30/BC-UBND", 0.10f),
                block("BÁO CÁO\nTổng kết hoạt động quý 4", 0.20f)
            ),
            ts
        )
        assertEquals("261221_BC_30_Tong ket hoat dong quy 4", res.title)
    }

    @Test
    fun t09_hoaDonWithoutNumberUsesNonDocumentFormat() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(block("Hóa đơn điện lực tháng 12", 0.12f)),
            ts
        )
        assertFalse(res.isOfficialDocument)
        assertEquals("261221_Hoa don dien luc thang 12", res.title)
    }

    @Test
    fun t10_hoaDonWithNumberUsesHdonCode() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("HÓA ĐƠN GIÁ TRỊ GIA TĂNG", 0.10f),
                block("Số: 0012345", 0.16f),
                block("Tiền điện sinh hoạt tháng 12", 0.24f)
            ),
            ts
        )
        assertTrue(res.isOfficialDocument)
        assertEquals("261221_HDON_0012345_Hoa don gia tri gia tang", res.title)
    }

    @Test
    fun t11_banVeMatBangNonDocumentRecord() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(block("Bản vẽ mặt bằng tầng 2", 0.15f)),
            ts
        )
        assertFalse(res.isOfficialDocument)
        assertEquals("261221_Ban ve mat bang tang 2", res.title)
    }

    @Test
    fun t12_stripsVietnameseAccentsIncludingDStroke() {
        assertEquals(
            "Quyet dinh Phe duyet du an dien luc Dao tao",
            SmartTitleGenerator.stripVietnameseAccents("Quyết định Phê duyệt dự án điện lực Đào tạo")
        )
    }

    @Test
    fun t13_preservesAccentsWhenStripAccentsDisabled() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("Số: 125/QĐ-UBND", 0.10f),
                block("QUYẾT ĐỊNH\nPhê duyệt dự án", 0.20f)
            ),
            ts,
            TitleNamingOptions(stripAccents = false, preferDocumentDate = true)
        )
        assertEquals("261221_QD_125_Phê duyệt dự án", res.title)
    }

    @Test
    fun t14_prefersScanDateWhenPreferDocumentDateIsFalse() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("Số: 125/QĐ-UBND", 0.10f),
                block("Hà Nội, ngày 02 tháng 03 năm 2025", 0.15f),
                block("QUYẾT ĐỊNH\nPhê duyệt dự án", 0.22f)
            ),
            ts,
            TitleNamingOptions(stripAccents = true, preferDocumentDate = false)
        )
        assertEquals("261221_QD_125_Phe duyet du an", res.title)
    }

    @Test
    fun t15_summaryNeverContainsUnderscores() {
        val formatted = SmartTitleGenerator.formatStandardizedTitle(
            yyMmDd = "261221",
            docTypeCode = "QD",
            docNumber = "125",
            summary = "Phe_duyet_du_an_nam_2026"
        )!!
        assertEquals("261221_QD_125_Phe duyet du an nam 2026", formatted)
        val summaryPart = formatted.split("_", limit = 4).last()
        assertFalse(summaryPart.contains('_'))
    }

    @Test
    fun t16_convertsAllCapsHeadingToNaturalSentenceCase() {
        val formatted = SmartTitleGenerator.formatStandardizedTitle(
            yyMmDd = "261221",
            summary = "HÓA ĐƠN ĐIỆN LỰC THÁNG 12"
        )
        assertEquals("261221_Hoa don dien luc thang 12", formatted)
    }

    @Test
    fun t17_removesInvalidFilenameCharactersFromSummaryAndNumber() {
        val formatted = SmartTitleGenerator.formatStandardizedTitle(
            yyMmDd = "261221",
            docTypeCode = "QĐ",
            docNumber = "125/QĐ-UBND",
            summary = "Báo cáo: Kết quả/Tháng 12?*"
        )
        assertEquals("261221_QD_125_Bao cao Ket qua Thang 12", formatted)
    }

    @Test
    fun t18_ignoresNationalMottoAndBoilerplateEvenWithoutNumber() {
        val ts = fixedTs(2026, 12, 21)
        val res = SmartTitleGenerator.extractSmartTitleV2(
            listOf(
                block("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM", 0.04f),
                block("Độc lập - Tự do - Hạnh phúc", 0.08f),
                block("Kính gửi: Ban Giám đốc", 0.14f),
                block("Đề xuất mua sắm máy tính mới", 0.22f)
            ),
            ts
        )
        assertEquals("261221_De xuat mua sam may tinh moi", res.title)
    }

    @Test
    fun t19_fallsBackGracefullyOnEmptyOrNoiseOnlyBlocks() {
        val ts = fixedTs(2026, 12, 21, 14, 5)
        val empty = SmartTitleGenerator.extractSmartTitleV2(emptyList(), ts)
        assertFalse(empty.usedDetectedHeading)
        assertEquals("261221_Tai lieu scan 1405", empty.title)

        val noise = SmartTitleGenerator.extractSmartTitleV2(
            listOf(block("Trang 1 / 5", 0.03f), block("--- *** ---", 0.08f), block("https://example.com", 0.12f)),
            ts
        )
        assertFalse(noise.usedDetectedHeading)
        assertEquals("261221_Tai lieu scan 1405", noise.title)
    }

    @Test
    fun t20_extractsDateWithSingleDigitDayAndMonth() {
        val date = SmartTitleGenerator.extractVietnameseDateYyMmDd("TP.HCM, ngày 5 tháng 1 năm 2026")
        assertEquals("260105", date)
        val invalid = SmartTitleGenerator.extractVietnameseDateYyMmDd("ngày 15 tháng 19 năm 2026")
        assertEquals(null, invalid)
    }

    @Test
    fun t21_truncatesLongSummaryAtWordBoundary() {
        val longSummary = "Phe duyet chuong trinh chuyen doi so toan dien giai doan 2026 den 2030 tai cong ty"
        val formatted = SmartTitleGenerator.formatStandardizedTitle("261221", "QD", "10", longSummary)!!
        val summaryPart = formatted.removePrefix("261221_QD_10_")
        assertTrue(summaryPart.length <= SmartTitleGenerator.MAX_SUMMARY_LENGTH)
        assertFalse(summaryPart.endsWith(" "))
        assertFalse(summaryPart.contains("_"))
    }

    @Test
    fun t22_aiDocumentNamingRecommendationFormatsOfficialAndAlternatives() {
        val ts = fixedTs(2026, 12, 21)
        val payload = AiDocumentNamingPayload(
            category = AiDocumentNamingPayload.CATEGORY_OFFICIAL_DOCUMENT,
            docDateYyMmDd = "261215",
            docTypeCode = "QĐ",
            docNumber = "125/QĐ-UBND",
            shortSummary = "Phê duyệt dự án nâng cấp",
            alternativeTitles = listOf("Phê duyệt nâng cấp hệ thống", "QD 125 dự án"),
            suggestedFolder = "Quyết định",
            oneLineSummary = "Quyết định số 125 phê duyệt dự án nâng cấp."
        )
        val rec = AiDocumentNamingService.buildRecommendation(payload, ts)
        assertEquals("261215_QD_125_Phe duyet du an nang cap", rec.title)
        assertEquals(2, rec.alternativeTitles.size)
        assertTrue(rec.alternativeTitles.all { it.startsWith("261215_QD_125_") })
        assertEquals("Quyết định số 125 phê duyệt dự án nâng cấp.", rec.oneLineSummary)
    }
}
