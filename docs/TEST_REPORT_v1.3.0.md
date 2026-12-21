# Báo Cáo Kiểm Thử Thực Tế — SmartScan Reader v1.3.0

- **Ngày thực hiện:** 2026-12-21
- **Phiên bản:** `v1.3.0` (`versionCode = 8`, `versionName = "1.3.0"`)
- **Môi trường kiểm thử:**
  - Máy ảo Android: `SmartScan_API34` (Android 14 / API 34, `x86_64`, 1080×2400, RAM 2048 MB, `-gpu swiftshader_indirect`)
  - JDK: Android Studio JBR | Gradle 9.1.0 | AGP 9.0.1 | Kotlin 2.3.20

---

## 1. Unit Tests (JVM)

Lệnh chạy: `.\gradlew.bat :app:testDebugUnitTest`

| Suite | Tests | Failures | Errors |
| --- | ---: | ---: | ---: |
| `ImageFilterProcessorTest` | 7 | 0 | 0 |
| `PdfBuilderTest` | 5 | 0 | 0 |
| `SmartTitleGeneratorTest` | 4 | 0 | 0 |
| `DocumentRepositoryTest` *(+3 test `reorderPages`)* | 7 | 0 | 0 |
| `ReadingOrderSorterTest` | 6 | 0 | 0 |
| `TextNormalizerTest` | 7 | 0 | 0 |
| `SentenceSplitterTest` | 16 | 0 | 0 |
| `OcrRepositoryTest` | 6 | 0 | 0 |
| `GeminiClientTest` | 6 | 0 | 0 |
| `TranslationRepositoryTest` | 6 | 0 | 0 |
| `VocabRepositoryTest` | 2 | 0 | 0 |
| `VocabCsvExporterTest` | 2 | 0 | 0 |
| `SearchablePdfExporterTest` | 4 | 0 | 0 |
| `BilingualPdfExporterTest` | 3 | 0 | 0 |
| `OverlayCoordinateCalculatorTest` | 8 | 0 | 0 |
| `AppVersionComparatorTest` | 3 | 0 | 0 |
| `AppUpdateCheckerTest` | 5 | 0 | 0 |
| `ReadAlongAndTtsLogicTest` | 5 | 0 | 0 |
| `ShadowingControllerTest` | 4 | 0 | 0 |
| `AiVoiceTtsManagerTest` | 5 | 0 | 0 |
| `FullTextSearchHelperTest` | 5 | 0 | 0 |
| `BackupRestoreManagerTest` *(mới v1.3.0)* | 4 | 0 | 0 |
| `ThemeAndImportConfigTest` *(mới v1.3.0)* | 3 | 0 | 0 |
| **Tổng cộng** | **123** | **0** | **0** |

---

## 2. Android Instrumented E2E Tests (máy ảo `SmartScan_API34`)

File test: [SmartScanE2EInstrumentedTest.kt](../app/src/androidTest/java/com/smartscan/reader/SmartScanE2EInstrumentedTest.kt)  
Chạy trực tiếp qua: `adb shell am instrument -w -e class com.smartscan.reader.SmartScanE2EInstrumentedTest com.smartscan.reader.test/androidx.test.runner.AndroidJUnitRunner`

**Kết quả:** `OK (5 tests)` — **Time: 133.273s**

1. `sampleDocument_filters_rotate_reorder_and_importPdfJpeg_workEndToEnd`: **PASS**
   - Tạo tài liệu tiếng Anh mẫu 2 trang, kiểm tra bộ lọc **Magic Color / Đen trắng / Thang xám**, xoay 90°.
   - **v1.3.0 `reorderPages`:** Đổi thứ tự `[Trang 2, Trang 1]`, xác minh `pageIndex` cập nhật `[0, 1]`, `coverImagePath` đổi sang trang 1 mới, và PDF tái tạo đủ 2 trang hợp lệ.
   - **v1.3.0 `PdfImportHelper` JPEG 92%:** Import lại file PDF vừa tạo, xác minh tất cả ảnh trang render ra định dạng `.jpg` chất lượng cao.
2. `mlKitOcrOffline_smartTitle_fullTextSearch_overlay_and_exports`: **PASS**
   - **v1.1.0 `SmartTitleGenerator`:** Nhận diện tiêu đề dòng đầu trang 1 kèm hậu tố ngày tháng (`CHAPTER 1 • SMART READING GUIDE (dd-MM-yyyy)`).
   - Chạy **ML Kit Text Recognition v2 (Offline)** cả 2 trang, tách đúng khổ/câu (giữ nguyên `Dr. Sarah Jenkins`, `U.S.`, `1.8`).
   - **v1.2.0 Full-Text Search:** `ocrRepo.searchContent("Daniel Cole")` trả về đúng `pageIndex = 1` và snippet chứa từ khóa.
   - Xác minh **Interactive PDF Overlay** ở `scale = 2.0` + pan offset, xuất **Searchable PDF**, **PDF Song ngữ Anh – Việt**, `.txt`, lưu/ôn tập Flashcard và xuất **CSV BOM**.
3. `backupRestore_roomForeignKeySafety_themeSettings_and_updateChecker`: **PASS**
   - **v1.3.0 `BackupRestoreManager`:** Round-trip export/import `.zip` trên 2 Room DB thật (`sourceDb` → `targetDb`). Xác minh **mặc định không xuất Gemini API Key**, gộp thông minh không ghi đè từ vựng hiện có (`Eloquent`), và xử lý an toàn khóa ngoại `ForeignKey` (`documentId` không tồn tại trên máy đích tự động chuyển `null`).
   - **v1.3.0 `ThemeMode` / `ReaderTheme`:** Xác minh lưu và khôi phục `DARK` & `SEPIA` qua `SettingsDataStore`.
   - **v1.1.0 In-App Update:** Xác minh `AppVersionComparator.isNewer` và `AppUpdateChecker.checkLatestRelease` xử lý an toàn không crash.
4. `ttsQueriesAndEngineDetection_workOnAndroid14`: **PASS**
   - **v1.1.0 `<queries>` TTS:** `PackageManager.queryIntentServices(Intent("android.intent.action.TTS_SERVICE"))` hoạt động trên API 34; kiểm tra giao diện Cài đặt nhận diện sẵn sàng `Speech Services by Google • Tiếng Anh (US) sẵn sàng`.
5. `uiFlow_v130_ocr_sepia_readAlong_fullTextSearch_reorder_vocab_settings`: **PASS**
   - Toàn trình UI Compose đầu-cuối: `Thư viện` (empty state) → Tạo tài liệu mẫu → `Reader` → `OCR toàn bộ (2 trang)` (chờ hộp thoại tiến trình hoàn tất) → chuyển `Trang sau`/`Trang trước` ngay trong `ReaderPane` → bật/tắt nhanh `Sepia` → `Ảnh/PDF` → bật `Overlay` → chuyển `Nghe trực tiếp` (**Read-Along**) → quay lại `Thư viện` → **Full-Text Search** `"Daniel Cole"` nhảy thẳng tới `Trang 2 / 2` → mở **`Sắp xếp trang`** đưa Trang 2 lên đầu và lưu → mở `Xuất / Chia sẻ` (đủ 4 định dạng) → `Từ vựng` (`Ôn Flashcard`) → `Cài đặt` (xác minh `Giao diện ứng dụng`, `Giấy vàng Sepia`, `Dịch Offline Anh – Việt (ML Kit)`, `Sao lưu & Khôi phục`, `Cập nhật ứng dụng`, phiên bản `v1.3.0 (8)`).

---

## 3. Kiểm thử Logcat & Xác minh Trực quan

- Chạy toàn bộ E2E trên `emulator-5554` (trạng thái sạch sau `pm clear com.smartscan.reader`).
- **Logcat:** **0** `FATAL EXCEPTION`, **0** crash, **0** `ANR in com.smartscan.reader`, **0** `AndroidRuntime:E`.
- Kiểm tra ảnh chụp màn hình:
  - `LibraryScreen` hiển thị đúng ảnh bìa mới (`Building Sustainable Habits`) sau khi `reorderPages`.
  - `LibraryScreen` Full-Text Search hiển thị đúng `Khớp trong nội dung tài liệu (1)` với highlight từ khóa (`vocabulary`).
  - `DocumentDetailScreen` 4 nút thanh dưới (`Xoay`, `Áp hết`, `Sắp xếp`, `Xóa`) cân đối trên 1 hàng.
  - `SettingsScreen` nhận diện `Speech Services by Google • Tiếng Anh (US) sẵn sàng` và hiển thị đẹp khung xem trước **Giấy vàng Sepia (`#FBF4E4`)**.

---

## 4. Lỗi thực tế phát hiện & đã sửa triệt để trong Đợt 8

1. **Chặn điều hướng do `showSnackbar()` suspend trong collector (`LibraryScreen.kt`, `DocumentDetailScreen.kt`):**
   - Nguyên nhân: `snackbarHostState.showSnackbar(...)` chạy trực tiếp trong `viewModel.events.collect`, khiến sự kiện `OpenDocument`, `ShareExportedFile`, `DocumentDeleted` bị hoãn ~4 giây chờ snackbar tự ẩn.
   - Khắc phục: Bọc `snackbarHostState.showSnackbar(...)` vào `scope.launch { ... }` để điều hướng/chia sẻ phản hồi tức thì.
2. **Reset vị trí cuộn khi bật/tắt Sepia (`ReaderPane.kt`):**
   - Nguyên nhân: `if (isSepia) SepiaReaderTheme { readerBody() } else readerBody()` làm Compose hủy và tái tạo cây composable mỗi khi đổi nền đọc, làm mất vị trí cuộn `LazyColumn` và thanh công cụ ngang.
   - Khắc phục: Giữ cố định một `MaterialTheme(colorScheme = if (isSepia) SepiaReaderColors else baseColorScheme)` tại cùng slot composable.
3. **Nút chuyển trang `<` / `>` trong `ReaderPane` không hoạt động (`DocumentDetailScreen.kt`):**
   - Nguyên nhân: Khi ở tab `Reader`, `HorizontalPager` bị tách khỏi composition nên gọi `pagerState.animateScrollToPage(...)` không đổi được trang hiện tại.
   - Khắc phục: Quản lý `activePageIndex` (`rememberSaveable`) + `pendingPagerSync` + `snapshotFlow { pagerState.settledPage }`, đồng bộ 2 chiều ổn định giữa `Reader`, `Ảnh/PDF`, ảnh thu nhỏ và nhảy trang từ Full-Text Search.

---

## 5. Đóng gói Release ký số & R8/ProGuard

- `minifyReleaseWithR8` + `shrinkResources`: **PASS** (`missing_rules.txt` không phát sinh).
- Chữ ký phát hành: `CN=SmartScan Reader, OU=Mobile, O=SmartScan, L=Hanoi, C=VN` (SHA-256 cert digest: `58cfb7653e28cc6958c475c4ad5f8c83e6ca03463b1e4f73d87c307e1338aa80`).
- Lưu ý build trên Google Drive: `optimizeReleaseResources` chạy đa luồng có thể bỏ sót file `.ap_` cho một số ABI split → chạy với `--max-workers=1` đảm bảo đầy đủ cả 3 file `.ap_` (`447,303 bytes` mỗi file).

| Build artifact | Kích thước | `AndroidManifest.xml` & `resources.arsc` | `apksigner verify` | SHA-256 |
| --- | ---: | :---: | :---: | --- |
| `app-arm64-v8a-release.apk` | 30.3 MB (31,817,147 bytes) | Đầy đủ | PASS | `2f28d667a3e8af27ebb715cb44abf00f14d107998abc7cef848dd79c780c81be` |
| `app-universal-release.apk` | 103.2 MB (108,162,379 bytes) | Đầy đủ | PASS | `b1476479c5d286e9f3bf8e53932963d5e4aed46d1d5587bd9b2984d3997a6d0d` |
| `app-armeabi-v7a-release.apk` | 21.7 MB (22,772,307 bytes) | Đầy đủ | PASS | `b7b38ead4922ebf3fb5f2179752dac831f41c1e5e23a66ae60cb1bf6a65c7cc7` |

### Giới hạn không kiểm thử tự động trên máy ảo
- Camera vật lý & luồng chụp `ML Kit Document Scanner` không có phần cứng thật trên AVD (đã thay thế kiểm thử bằng `SampleDocumentGenerator` 2 trang + `PdfImportHelper` JPEG 92%).
- Gọi live Gemini API & tải gói dịch offline ~30 MB không chạy với API key thật (đã xác minh unit tests mock + trạng thái báo lỗi/fallback an toàn).
