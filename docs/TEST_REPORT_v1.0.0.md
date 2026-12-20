# Báo Cáo Kiểm Thử Thực Tế — SmartScan Reader v1.0.0

- **Ngày thực hiện:** 2026-12-21
- **Phiên bản:** `v1.0.0` (`versionCode = 5`, `versionName = "1.0.0"`)
- **Môi trường kiểm thử:**
  - Máy ảo Android: `SmartScan_API34` (Android 14 / API 34, `x86_64`, 1080×2400, RAM 2048 MB, `-gpu swiftshader_indirect`)
  - JDK: Android Studio JBR (OpenJDK 25.0.4) | Gradle 9.1.0 | AGP 9.0.1 | Kotlin 2.3.20

---

## 1. Unit Tests (JVM)

Lệnh chạy: `.\gradlew.bat :app:testDebugUnitTest`

| Suite | Tests | Failures | Errors |
| --- | ---: | ---: | ---: |
| `ImageFilterProcessorTest` | 7 | 0 | 0 |
| `PdfBuilderTest` | 5 | 0 | 0 |
| `DocumentRepositoryTest` | 4 | 0 | 0 |
| `ReadingOrderSorterTest` | 6 | 0 | 0 |
| `TextNormalizerTest` | 7 | 0 | 0 |
| `SentenceSplitterTest` | 16 | 0 | 0 |
| `OcrRepositoryTest` | 4 | 0 | 0 |
| `GeminiClientTest` | 4 | 0 | 0 |
| `TranslationRepositoryTest` | 6 | 0 | 0 |
| `VocabRepositoryTest` | 2 | 0 | 0 |
| `VocabCsvExporterTest` | 2 | 0 | 0 |
| `SearchablePdfExporterTest` | 4 | 0 | 0 |
| `BilingualPdfExporterTest` | 3 | 0 | 0 |
| `OverlayCoordinateCalculatorTest` | 8 | 0 | 0 |
| **Tổng cộng** | **78** | **0** | **0** |

---

## 2. Android Instrumented E2E Tests (máy ảo `SmartScan_API34`)

File test: [SmartScanE2EInstrumentedTest.kt](../app/src/androidTest/java/com/smartscan/reader/SmartScanE2EInstrumentedTest.kt)  
Chạy trực tiếp qua: `adb shell am instrument -w -e class com.smartscan.reader.SmartScanE2EInstrumentedTest com.smartscan.reader.test/androidx.test.runner.AndroidJUnitRunner`  
*(Lưu ý: runner UTP mặc định của `:app:connectedDebugAndroidTest` trên AGP 9 gặp lỗi nội bộ với JDK 25 nên suite được chạy trực tiếp bằng `am instrument -w` trên APK androidTest do Gradle build ra.)*

**Kết quả:** `OK (4 tests)` — **Time: 118.409s**

1. `sampleDocument_filters_rotate_and_importPdf_workEndToEnd`: **PASS**
   - Tạo tài liệu tiếng Anh mẫu 2 trang (`SampleDocumentGenerator`), lưu Room & build `document.pdf`.
   - Áp dụng lần lượt bộ lọc **Magic Color**, **Trắng đen (B&W)**, **Thang xám (Grayscale)**, xoay 90° (đổi đúng width/height) và tái tạo PDF hợp lệ (`PdfRenderer.pageCount == 2`).
   - Import lại chính file PDF vừa tạo bằng `PdfImportHelper` → render 2 trang & lưu DB thành công.
2. `mlKitOcrOffline_extractsParagraphs_sentences_overlay_and_exports`: **PASS**
   - Chạy **Google ML Kit Text Recognition v2 (Offline)** trên cả 2 trang mẫu (0 lỗi).
   - Tách đúng khổ & câu: giữ nguyên `Dr. Sarah Jenkins`, `U.S.`, `1.8` trong cùng 1 câu.
   - Xác minh bounding box chuẩn hóa & hit-test **Interactive PDF Overlay** ở tỉ lệ `scale = 2.0` kèm pan offset.
   - Xuất thành công **Searchable PDF** (2 trang, `%PDF-`), **PDF Song ngữ Anh – Việt** (UTF-8 tiếng Việt có dấu), **File văn bản (.txt)**, và lưu/ôn tập từ vựng + xuất **CSV / Anki** có UTF-8 BOM.
3. `ttsManager_initializesOrReportsGracefulStatus`: **PASS**
   - Khởi tạo & shutdown `EnglishTtsManager` an toàn trên máy ảo không crash.
4. `uiFlow_sampleDoc_ocr_reader_overlay_export_vocab_settings`: **PASS**
   - Kiểm thử luồng Compose UI đầu-cuối: `LibraryScreen` → Tạo tài liệu mẫu → `DocumentDetailScreen` → `Reader` → Chạy OCR Offline (ML Kit) → Quay lại `Ảnh/PDF` bật `Overlay` (`Đang tương tác`) → Mở `Xuất / Chia sẻ` kiểm tra đủ 4 định dạng → Quay lại `Từ vựng` (mở dialog thêm từ) → `Cài đặt` (xác minh thẻ `Dịch Offline Anh – Việt (ML Kit)` & phiên bản `v1.0.0 (5)`).

---

## 3. Kiểm thử tương tác thực tế & Logcat

- Mở app bằng `adb shell am start -n com.smartscan.reader/.MainActivity`, tương tác qua tất cả màn hình chính (`Library`, `DocumentDetail`, bộ lọc màu `Màu scan`, `Interactive PDF Overlay`, `ParagraphOverlaySheet`, `ExportDocumentSheet`, `Reader`, `SentenceActionSheet`, `Vocab`, `Settings` ở cả **Light Mode** và **Dark Mode**).
- **Logcat:** **0** `FATAL EXCEPTION`, **0** crash, **0** ANR của `com.smartscan.reader`.
- Kiểm tra OCR thực tế trên câu chứa viết tắt:
  - *"According to Dr. Sarah Jenkins at the U.S. Literacy Institute, adults who read for just 20 minutes daily encounter nearly 1.8 million words each year."* → giữ nguyên thành 1 câu hoàn chỉnh trong cả `ParagraphOverlaySheet`, `ReaderPane` và `SentenceActionSheet`.

---

## 4. Lỗi thực tế phát hiện & đã sửa triệt để trong Đợt 5

1. **Lỗi TopAppBar đè lên status bar (`AppNavGraph.kt`):**
   - Nguyên nhân: `Box` bao ngoài gọi `.consumeWindowInsets(innerPadding)` sau khi chỉ áp dụng `padding(bottom = ...)`, làm mất inset phía trên của `LibraryScreen`, `VocabScreen` và `SettingsScreen`.
   - Khắc phục: Chỉ gọi `.consumeWindowInsets(PaddingValues(bottom = bottomPadding))`. Đã xác minh lại trên ảnh chụp cả Light Mode và Dark Mode.
2. **Thanh trạng thái trang & gợi ý Overlay đè nội dung trang scan (`DocumentDetailScreen.kt`):**
   - Khắc phục: Tách thanh `1/2 • Gốc • Đã OCR` + nút `Overlay` lên thành 1 hàng gọn phía **trên** `HorizontalPager`, và đặt dòng gợi ý tương tác thành dải mảnh phía **dưới** vùng ảnh. Đồng thời gỡ `.navigationBarsPadding()` dư thừa ở thanh công cụ đáy (`DocumentDetailScreen.kt` & `ReaderPane.kt`).
3. **Icon splash bị cắt nhẹ 4 góc khung quét (`ic_launcher_foreground.xml`):**
   - Khắc phục: Thu gọn nhóm vector về tỉ lệ `0.72` quanh tâm `(54, 54)` để nằm trọn trong vùng an toàn tròn của adaptive icon.
4. **Khoảng cách cuối khổ 3 hơi sát footer trong tài liệu mẫu (`SampleDocumentGenerator.kt`):**
   - Khắc phục: Điều chỉnh `lineSpacing(10f, 1.28f)` và khoảng cách giữa các khổ từ `84f` xuống `54f`.

---

## 5. Đóng gói Release & ProGuard/R8

| Build artifact | Kết quả | Kích thước |
| --- | --- | ---: |
| `app/build/outputs/apk/debug/app-debug.apk` | PASS (có chữ ký debug, cài trực tiếp) | 122.89 MB (128,855,193 bytes) |
| `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` | PASS | 1.00 MB (1,050,452 bytes) |
| `app/build/outputs/apk/release/app-release-unsigned.apk` | PASS (`minifyReleaseWithR8`, `shrinkResources`, `lintVitalRelease`, 0 `missing_rules.txt`) | 102.98 MB (107,986,111 bytes) |

*(Ghi chú: Dung lượng APK bao gồm thư viện native của Google ML Kit OCR v2 và ML Kit Translate cho các kiến trúc CPU phổ biến. File `app-release-unsigned.apk` chưa gắn keystore phát hành cá nhân vì không lưu keystore trong repository; người dùng có thể cài trực tiếp `app-debug.apk` từ GitHub Release hoặc tự ký `app-release-unsigned.apk` bằng keystore riêng.)*

### Giới hạn / lưu ý không kiểm thử tự động trong môi trường máy ảo
- Camera vật lý & luồng chụp `ML Kit Document Scanner` không có phần cứng thật trên AVD (đã thay thế kiểm thử OCR/filter/PDF/Overlay bằng `SampleDocumentGenerator` 2 trang và `PdfImportHelper`).
- Gọi live Gemini API & tải gói dịch offline ~30 MB không chạy với API key thật trong CI/báo cáo (đã xác minh unit tests mock + trạng thái báo lỗi/fallback mượt mà khi chưa tải model/chưa có key trên máy ảo).
