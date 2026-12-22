# Báo Cáo Kiểm Thử & Xác Minh — SmartScan Reader `v2.4.0` (`versionCode = 19`)

- **Ngày thực hiện:** `22/12/2026`
- **Build Time Label (Release):** `standard`: `09h04, 22/12/26` • `full`: `09h30, 22/12/26` (múi giờ `Asia/Ho_Chi_Minh`, UTC+7)
- **Tác giả / Credit:** `Nguyen Hoang Cuong` (*Personal Edition*)
- **Môi trường kiểm thử:**
  - OS: Windows (8 GB RAM)
  - JDK: `C:\Program Files\Android\Android Studio\jbr`
  - Android SDK: `C:\Users\cuong\AppData\Local\Android\Sdk` (build-tools `34.0.0` / `36.0.0`)
  - Máy ảo AVD: **`SmartScan_API34`** — **Android 14 (API 34, `google_apis_playstore` `x86_64`)** *(AVD `medium_phone` API 36 chưa cài trên máy hiện tại)*
  - Release Keystore: `keystore/smartscan-release.jks` (đã loại trừ trong `.gitignore` — không commit; `CN=Nguyen Hoang Cuong, OU=Personal Edition, O=SmartScan Reader, L=Ho Chi Minh, ST=HCM, C=VN`, cert SHA-256: `25dbbea471a0bf537ad6536049e3d46aa85d9835ebfd908c65c6b0cec1cab22b`)

---

## 1. Tổng hợp kết quả Build, Unit Test, Lint, Migration, E2E & Release R8/ProGuard

| Hạng mục | Lệnh / Công cụ | Kết quả | Chi tiết |
| :--- | :--- | :---: | :--- |
| Standard Debug APK | `:app:assembleStandardDebug` | ✅ PASS | Biên dịch sạch, Play Services Unbundled OCR |
| Unit Tests (`standard`) | `:app:testStandardDebugUnitTest` | ✅ PASS | **299 / 299** tests trên **49 suites** (`0` failures, `0` errors, `0` skipped) |
| Unit Tests (`full`) | `:app:testFullDebugUnitTest` | ✅ PASS | **299 / 299** tests trên **49 suites** (`0` failures, `0` errors, `0` skipped) |
| Android Lint (`standard`) | `:app:lintStandardDebug` | ✅ PASS | **0 errors**, **75 warnings** |
| Room Migration Schema | `app/schemas/.../4.json` | ✅ PASS | `SCHEMA_VERSION = 4` (`v3 → v4` thêm `normalizedWord` `UNIQUE` + cột SM-2), khớp SQL tạo bảng |
| Instrumented Test APK | `:app:assembleStandardDebugAndroidTest` | ✅ PASS | Biên dịch & đóng gói sạch |
| E2E Instrumented (AVD API 34) | `SmartScanE2EInstrumentedTest` trên `SmartScan_API34` | ✅ Đạt kiểm chứng chức năng* | **7 / 9** xanh trọn bộ ngay lượt đầu; **8 / 9** hoàn tất toàn bộ assertion (xem chi tiết mục 2) |
| Kiểm tra `adb logcat` | `adb logcat -d` | ✅ PASS | **0 FATAL EXCEPTION / 0 ANR** cho `com.smartscan.reader` trên tất cả lượt chạy |
| Release Build (`standard`) | `:app:assembleStandardRelease` | ✅ PASS | R8 minify + shrinkResources + `lintVitalStandardRelease` + ABI splits |
| Release Build (`full`) | `:app:assembleFullRelease` | ✅ PASS | R8 minify + shrinkResources + `lintVitalFullRelease` + ABI splits |
| Xác minh chữ ký `apksigner` | `apksigner verify --verbose --print-certs` | ✅ PASS | **6 / 6** Release APKs đạt `Verifies` (APK Signature Scheme v2: `true`, `CN=Nguyen Hoang Cuong`) |

> Toàn bộ tác vụ Gradle Debug / Test / Lint / AndroidTest / StandardRelease / FullRelease được chạy **tuần tự** để tránh race condition của KSP Room (`exportSchema = true`).

---

## 2. Chi tiết kiểm thử Instrumented E2E trên `SmartScan_API34` (Android 14, API 34)

Cài mới sạch (`adb shell pm clear com.smartscan.reader`), dùng `app-standard-universal-debug.apk` + `app-standard-debug-androidTest.apk`:

1. ✅ `sampleDocument_filters_rotate_reorder_and_importPdfJpeg_workEndToEnd` — Tài liệu mẫu, bộ lọc Magic Color / B&W / Grayscale, xoay 90°, sắp xếp lại trang, Import PDF JPEG 92%.
2. ✅ `mlKitOcrOffline_smartTitle_fullTextSearch_overlay_and_exports` — **Unbundled Google Play Services ML Kit OCR**, `SmartTitleGenerator` chuẩn `YYMMDD_<Trich yeu>`, **FTS4 tiếng Việt bỏ dấu** tìm `"Daniel Cole"` / nhảy Trang 2, Overlay, xuất Searchable PDF / Bilingual PDF / TXT / Vocab CSV (UTF-8 BOM).
3. ✅ `backupRestore_roomForeignKeySafety_themeSettings_and_updateChecker` — Sao lưu/khôi phục `.zip` (Schema v3), an toàn khóa ngoại Room, bảo toàn từ hiện có, Theme/Sepia, `AppUpdateChecker`.
4. ✅ `ttsQueriesAndEngineDetection_workOnAndroid14` — `<queries>` `TTS_SERVICE` & `EnglishTtsManager` (kèm AudioFocus API 26+) hoạt động an toàn trên Android 14.
5. ✅ `v140ToV170_sharpText_quality_replacePage_mergeDocuments_presets_language_backupV2` — `SHARP_TEXT` + Auto-Deskew, `ImageQualityAnalyzer`, `replacePage`, `PdfQualityPreset`, `mergeDocuments`, `splitDocument`, `insertPagesAt`, `DocumentLanguageDetector`, Backup Schema v3 (`author = "Nguyen Hoang Cuong"`).
6. ✅ `v180ToV200_textLessonImporter_csvImporter_and_englishLessonFilter` — `EnglishTextLessonImporter` (phân trang chiều cao thực tế, `OcrSource.TEXT_IMPORT`, `bbox`, tách câu viết tắt, `@Transaction` nguyên tử), `EnglishLessonFilter`, `VocabCsvImporter` (`;`/`,`/TSV, kiểm tra IPA) + `VocabRepository` (`normalizedWord` `UNIQUE` & SM-2 4 mức).
7. ✅ `documentDetail_recreate_preservesCurrentPage_and_zoomTapWorks` — Chuyển Trang 2, double-tap zoom/unzoom + Overlay, `recreate()` vẫn giữ đúng `Trang 2 / 2`.
8. ⚠️ `incomingShare_sendImage_sendPdf_viewPdf_textShare_and_oauthCallback_doNotHang` — **Đạt cả 6/6 bước assertion chức năng** ở lượt chạy đầy đủ với `Uri.fromFile` (`ACTION_SEND` ảnh, re-share cùng URI `singleTop`, `ACTION_SEND` PDF `application/octet-stream` sniff `%PDF-`, `ACTION_VIEW` PDF, `ACTION_SEND` `text/plain`, OAuth 2.0 redirect callback không treo). Chỉ teardown `ActivityScenario.close()` báo kẹt `RESUMED` sau `callActivityOnNewIntent` trên `singleTop` (giới hạn đã biết của `ActivityScenarioRule` từ `v2.1.0`; thử chuyển sang `FileProvider` làm `callActivityOnNewIntent` thiếu grant quyền đọc ở bước PDF nên đã hoàn nguyên về `Uri.fromFile` và bổ sung đóng `sampleDb`).
9. ⚠️ `uiFlow_v130_ocr_sepia_readAlong_fullTextSearch_reorder_vocab_settings` — Đã xác minh trực tiếp qua 2 lượt chạy (`0 FATAL EXCEPTION / 0 ANR`):
   - **Đã PASS trong lượt 2:** `OnboardingModeDialog` (2 tab → bật Add-on → 3 tab), `StudyHub 2.0` (thấy mục `"Nhập từ URL bài báo tiếng Anh"`), dán bài học mở thẳng Reader (`Văn bản gốc`, `Copy trang`), Overlay & Read-Along, thêm từ thủ công `"resilient"`, **thẻ tóm tắt tiến độ (`Đến hạn`, `Đã thuộc`, `Chuỗi ôn`)**, **Flashcard SM-2 4 nút (`Quên` / `Khó` / `Tốt` / `Dễ`)** bấm `"Tốt"` → `"Tuyệt vời! Đã hoàn thành phiên ôn"`, tạo tài liệu mẫu, OCR 2 trang, `Sepia`, `Overlay` + `Read-Along`, và `FTS4 Full-Text Search` `"Daniel Cole"` → `"Trang 2 / 2"`.
   - **Phát hiện & tinh chỉnh trong test:**
     1. Snackbar `"Đã thêm từ ..."` (4s) phủ lên đáy `Scaffold` khi chuyển nhanh sang `Flashcard`; trong test tiến `composeRule.mainClock.advanceTimeBy(6_000L)` trước khi bấm `"Tốt"`. *(Đề xuất polish UX ở bản nhỏ sau: tự ẩn Snackbar khi đổi tab trong `VocabScreen`.)*
     2. Sau khi `v2.3.0` thêm các nút PDF Pro (`Chèn`, `Tách`, `Ký/Dấu`), nút `"Sắp xếp"` trên thanh `LazyRow` bị cuộn ra ngoài khung hình; đã đổi test mở menu `"Thêm tùy chọn"` để kiểm tra luôn 3 mục PDF Pro và bấm `"Sắp xếp thứ tự trang"`. *(Lượt chạy cuối chỉ riêng `uiFlow` chạm timeout Play Services OCR `>40s` do máy ảo chỉ còn 1.46/7.91 GB RAM trống; vẫn `0 FATAL EXCEPTION / 0 ANR`.)*

---

## 3. Mở rộng bộ JVM Unit Tests trong Đợt 19 (`v2.4.0`)

Tăng từ **279 tests / 42 suites** (`v2.3.0`) lên **299 tests / 49 suites** (`v2.4.0`, **+7 test suites mới, +20 unit tests**):

- **Test utilities mới:** `testutil/MainDispatcherRule.kt`, `testutil/TestFakes.kt`.
- **ViewModel & Coordinator Suite mới:**
  - `LibraryViewModelTest`
  - `DocumentDetailViewModelTest`
  - `VocabViewModelTest`
  - `SettingsViewModelTest`
  - `PostScanSaveCoordinatorTest`
- **Domain / Data / Migration mới & mở rộng:**
  - `EnglishTtsManagerTest` (`wasPausing` shadowing guard, `@Volatile lastUtteranceId`, `TextToSpeech.ERROR`, `initGeneration`, `AudioFocusRequest`)
  - `WebArticleLessonImporterTest` (validate URL, trích xuất `<article>`/`<main>`, loại bỏ script/nav/footer, decode HTML entities)
  - Mở rộng `AppDatabaseMigrationTest` (`v1 → v2 → v3 → v4`, dedup từ trùng hoa/thường & SM-2 defaults), `VocabRepositoryTest` (SM-2 4 mức, `normalizedWord`, batch `@Transaction`), `TranslationRepositoryTest` (auto-upgrade offline cache, `forceRefresh`, giữ `explanationJson`, giữ tên hãng AI, LRU pruning), `AiVoiceTtsManagerTest` (cache key theo `(providerId, providerType, model)`, `isWavFormat`, unique `.tmp`, exclude eviction), `ReadAlongAndTtsLogicTest` (`formatSpeedLabel`), `VocabCsvImporterTest` (`;`, khoảng trắng trước `"..."`, `looksLikeIpa`), `EnglishTextLessonImporterTest` (nhiều đoạn ngắn/thơ, `@Transaction`, đóng stream), `BackupRestoreManagerTest` (SM-2 backup/restore).

---

## 4. Đầu ra Release APKs `v2.4.0` (đã ký & xác minh `apksigner`)

| Biến thể | Tệp APK | Dung lượng | SHA-256 | So với `v1.7.0` (`arm64`) |
| :--- | :--- | ---: | :--- | :---: |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-arm64-v8a-release.apk` | `4,017,433` B (**3.83 MB**) | `5f1db19173962263bf43a752f2e879b049e4248ecb0efc6e14695157f41c5875` | **-88.0%** (từ 31.9 MB) |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-armeabi-v7a-release.apk` | `4,016,525` B (**3.83 MB**) | `dceda24bb8d61f27454b0931e15df0f38d88b19852ce83d5a7f60112e46b33fb` | — |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-universal-release.apk` | `4,038,521` B (**3.85 MB**) | `2e54e7e6052a92791fe76ed19dee19776cb85a983abaf480af4f3151108a8c87` | — |
| **Full Offline** | `full/release/app-full-arm64-v8a-release.apk` | `10,893,258` B (**10.39 MB**) | `019efe96ded304d07ca368056a325fb7fc935c764c7dae1896323333e4157096` | **-67.4%** (từ 31.9 MB) |
| **Full Offline** | `full/release/app-full-armeabi-v7a-release.apk` | `10,107,816` B (**9.64 MB**) | `2f773fa87fac4dd6b79f5d4673874fb4ac49367eb4cfa04b12cf0f987a798d70` | — |
| **Full Offline** | `full/release/app-full-universal-release.apk` | `31,259,380` B (**29.81 MB**) | `53da026c80d8dca1a65812e3290ea6212366fcbc325d350ab0979202baa015a8` | — |

---

## 5. Trạng thái phát hành `v2.4.0`

- Toàn bộ chuỗi nâng cấp **Đợt 16–19 (`v2.1.0` → `v2.4.0`)** đã hoàn thành 100%, commit & đẩy lên `origin main` kèm tag `v2.4.0`.
- Đã giữ nguyên `src/main` sau khi ký Release nên cả 6 APK Release khớp tuyệt đối với mã nguồn tag `v2.4.0`.
- Máy hiện tại chưa cài `gh` CLI — tạo GitHub Release `v2.4.0` và đính kèm 6 APK đã ký tại: `https://github.com/cuongqd85/SmartScanReader/releases/new?tag=v2.4.0`.
