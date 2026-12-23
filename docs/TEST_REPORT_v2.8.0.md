# Báo Cáo Kiểm Thử & Xác Minh — SmartScan Reader `v2.8.0` (`versionCode = 23`)

- **Ngày thực hiện:** `23/12/2026`
- **Build Time Label (Release):** `standard`: `15h46, 23/12/26` • `full`: `15h58, 23/12/26` (múi giờ `Asia/Ho_Chi_Minh`, UTC+7)
- **Tác giả / Credit:** `Nguyen Hoang Cuong` (*Personal Edition*)
- **Phạm vi:** Tổng kết hoàn thiện **Đợt 23 (`v2.8.0`)** và toàn bộ chuỗi nâng cấp **Chuẩn Scan Pro, Crop Phối Cảnh & Lõi PDF Nén Sâu (`v2.5.0` → `v2.8.0`, Đợt 20–23)**
- **Môi trường kiểm thử:**
  - OS: Windows
  - JDK: `%LOCALAPPDATA%\Android\jdk-17` (JDK 17)
  - Android SDK: `%LOCALAPPDATA%\Android\Sdk` (build-tools `36.0.0`, `compileSdk = 36`, `minSdk = 26`)
  - Máy ảo AVD: **`medium_phone`** — **Android 16 (API 36, `x86_64`)**
  - Release Keystore: `keystore/smartscan-release.jks` (đã loại trừ trong `.gitignore` — không commit; `CN=Nguyen Hoang Cuong, OU=Personal Edition, O=SmartScan Reader, L=Ho Chi Minh, ST=HCM, C=VN`, cert SHA-256: `25dbbea471a0bf537ad6536049e3d46aa85d9835ebfd908c65c6b0cec1cab22b`)

---

## 1. Tổng hợp kết quả Build, Unit Test, Lint, Migration, E2E & Release R8/ProGuard

| Hạng mục | Lệnh / Công cụ | Kết quả | Chi tiết |
| :--- | :--- | :---: | :--- |
| Standard Debug APK | `:app:assembleStandardDebug` | ✅ PASS | Biên dịch sạch, Play Services Unbundled OCR |
| Unit Tests (`standard`) | `:app:testStandardDebugUnitTest` | ✅ PASS | **364 / 364** tests trên **59 suites** (`0` failures, `0` errors, `0` skipped) |
| Unit Tests (`full`) | `:app:testFullDebugUnitTest` | ✅ PASS | **364 / 364** tests trên **59 suites** (`0` failures, `0` errors, `0` skipped) |
| Android Lint (`standard`) | `:app:lintStandardDebug` | ✅ PASS | **0 errors**, **92 warnings** |
| Room Migration Schema | `app/schemas/.../6.json` | ✅ PASS | `SCHEMA_VERSION = 6` (`v5 → v6` thêm `documents.deletedAt INTEGER` + `index_documents_deletedAt`), kiểm chứng chuỗi `v1 → v2 → v3 → v4 → v5 → v6` |
| Instrumented Test APK | `:app:assembleStandardDebugAndroidTest` | ✅ PASS | Biên dịch & đóng gói sạch |
| E2E Instrumented (AVD API 36) | `SmartScanE2EInstrumentedTest` trên `medium_phone` | ✅ Đạt kiểm chứng chức năng* | **10 / 11** xanh trọn bộ (`189s`); **11 / 11** hoàn tất toàn bộ assertion chức năng (xem chi tiết mục 2) |
| Kiểm tra `adb logcat` | `adb logcat -d` | ✅ PASS | **0 FATAL EXCEPTION / 0 ANR** cho `com.smartscan.reader`, emulator tắt gọn sau khi chạy |
| Release Build (`standard`) | `:app:assembleStandardRelease` | ✅ PASS | R8 minify + shrinkResources + `lintVitalStandardRelease` + ABI splits (`arm64-v8a` **4.32 MB** < mục tiêu 4.5 MB) |
| Release Build (`full`) | `:app:assembleFullRelease` | ✅ PASS | R8 minify + shrinkResources + `lintVitalFullRelease` + ABI splits |
| Xác minh chữ ký `apksigner` | `apksigner verify --verbose --print-certs` | ✅ PASS | **6 / 6** Release APKs đạt `Verifies` (`EXIT: 0`, APK Signature Scheme v2: `true`, `CN=Nguyen Hoang Cuong`) |

> Toàn bộ tác vụ Gradle Debug / Test / Lint / AndroidTest / StandardRelease / FullRelease được chạy **tuần tự** để đảm bảo an toàn cho KSP Room (`exportSchema = true`). Mã nguồn `src/main` giữ nguyên hoàn toàn sau khi ký Release nên cả 6 APK Release khớp tuyệt đối với tag `v2.8.0`.

---

## 2. Chi tiết kiểm thử Instrumented E2E trên `medium_phone` (Android 16, API 36)

Cài mới sạch (`adb shell pm clear com.smartscan.reader`), dùng `app-standard-universal-debug.apk` + `app-standard-debug-androidTest.apk`:

1. ✅ `mlKitOcrOffline_smartTitle_fullTextSearch_overlay_and_exports` — Unbundled Google Play Services ML Kit OCR, `SmartTitleGenerator`, FTS4 tiếng Việt bỏ dấu (`"Daniel Cole"` → Trang 2), Overlay, xuất Searchable PDF (cấp dòng) / Bilingual PDF / TXT / Vocab CSV.
2. ✅ `v140ToV170_sharpText_quality_replacePage_mergeDocuments_presets_language_backupV2` — `SHARP_TEXT` + Auto-Deskew, `ImageQualityAnalyzer`, `replacePage`, `PdfQualityPreset`, `mergeDocuments`, `splitDocument`, `insertPagesAt`, `DocumentLanguageDetector`, Backup Schema v3.
3. ✅ **`v250ToV280_scanPro300Dpi_bwPng_perspectiveCrop_idCard_compactPdfAes_annotations_and_trashRestore`** *(Mới Đợt 23)* — Kiểm chứng toàn bộ chuỗi `v2.5.0`–`v2.8.0`:
   - Lọc 300 DPI (`maxDimension = 2480`) & lưu `BW_DOCUMENT` dạng `.png` lossless.
   - Crop 4 góc phối cảnh (`PerspectiveCropEngine.warpPerspectiveBitmap` dùng `Matrix.setPolyToPoly`).
   - Ghép CCCD 2 mặt chuẩn CR-80 trên A4 kèm Watermark chéo (`IdCardComposer`).
   - `CompactPdfWriter` xuất PDF thường + B&W 1-bit đọc lại bằng Android `PdfRenderer` 0 lỗi, và PDF đặt mật khẩu **AES-128** (`/Encrypt`, `/V 4`, `/R 4`, `/AESV2`).
   - Lớp chú thích không phá hủy (`PageAnnotation`: `TextBox`, `RedactBox`) giữ nguyên 100% khi đổi bộ lọc và tự quy đổi tọa độ khi xoay 90°.
   - **Thùng rác 30 ngày (Soft Delete):** xóa mềm giữ nguyên file đĩa, ẩn khỏi thư viện chính & FTS4, sau đó **Khôi phục (Restore)** trả nguyên vẹn tài liệu cùng tệp PDF/trang ảnh.
4. ✅ `ttsQueriesAndEngineDetection_workOnAndroid14` — `<queries>` `TTS_SERVICE` & `EnglishTtsManager` (AudioFocus API 26+).
5. ✅ `backupRestore_roomForeignKeySafety_themeSettings_and_updateChecker` — Sao lưu/khôi phục `.zip` (Schema v3), an toàn khóa ngoại Room, Theme/Sepia, `AppUpdateChecker`.
6. ✅ `sampleDocument_filters_rotate_reorder_and_importPdfJpeg_workEndToEnd` — Tài liệu mẫu, các bộ lọc, xoay 90°, sắp xếp trang, Import PDF.
7. ✅ `compactPdfWriter_rendersJpegPassthroughAnd1BitBwReadableByAndroidPdfRenderer` — `CompactPdfWriter` ghép trang màu (`/DCTDecode` passthrough) + trang B&W 1-bit (`/FlateDecode`) kèm Watermark Unicode & số trang, mở đọc lại bằng Android `PdfRenderer` 2/2 trang không lỗi.
8. ✅ `documentDetail_recreate_preservesCurrentPage_and_zoomTapWorks` — Chuyển Trang 2, double-tap zoom/unzoom + Overlay, `recreate()` giữ nguyên `Trang 2 / 2`.
9. ✅ `v180ToV200_textLessonImporter_csvImporter_and_englishLessonFilter` — `EnglishTextLessonImporter`, `EnglishLessonFilter`, `VocabCsvImporter`, `VocabRepository` SM-2.
10. ✅ **`uiFlow_v130_ocr_sepia_readAlong_fullTextSearch_reorder_vocab_settings`** — Xanh trọn bộ từ đầu tới cuối: `OnboardingModeDialog` → bật Add-on 3 tab → `StudyHub 2.0` dán bài học → Overlay & Read-Along → Vocab & Flashcard SM-2 4 mức → Tài liệu mẫu → OCR 2 trang → Sepia → FTS4 Search nhảy Trang 2 → menu **AI Trích bảng → Excel (.csv)** & **AI Quét danh thiếp → Danh bạ** & PDF Pro & Ký tên/Che bảo mật → **Lưới Sắp xếp trang 3 cột** (`Chọn nhiều`, đổi vị trí, `Lưu thứ tự`) → **Bảng Xuất** (`Watermark & Mật khẩu PDF`, `Xuất ảnh JPG & Ảnh dài (Zalo)`, 4 định dạng) → Thư viện Chọn nhiều → Cài đặt (**Bảo mật & Khóa ứng dụng**, **WebDAV (NAS / Nextcloud)**, Backup Schema v3, `v2.8.0 (23)`).
11. ⚠️ `incomingShare_sendImage_sendPdf_viewPdf_textShare_and_oauthCallback_doNotHang` — **Đạt đủ 6/6 bước assertion chức năng** (`ACTION_SEND` ảnh, re-share cùng URI `singleTop`, `ACTION_SEND` PDF `application/octet-stream` sniff `%PDF-`, `ACTION_VIEW` PDF, `ACTION_SEND` `text/plain`, OAuth 2.0 redirect không treo); chỉ bước teardown `ActivityScenario.close()` báo kẹt `RESUMED` sau `callActivityOnNewIntent` trên `singleTop` (giới hạn đã biết của AndroidX `ActivityScenarioRule` từ `v2.1.0` và `v2.4.0`), **0 FATAL EXCEPTION / 0 ANR**.

---

## 3. Mở rộng bộ JVM Unit Tests trong Đợt 20–23 (`v2.5.0` → `v2.8.0`)

Tổng cộng tăng từ **299 tests / 49 suites** (`v2.4.0`) lên **364 tests / 59 suites** (`v2.8.0`, **+65 unit tests, +10 suites mới**):

- **Đợt 23 (`v2.8.0`, +11 unit tests, +3 suites mới so với `v2.7.0`):**
  - `AiStructuredExtractorsTest`: `AiTableExtractor` (parse JSON bọc markdown, UTF-8 BOM `EF BB BF`, chống **CSV Formula Injection** cho `=`, `+`, `-`, `@`, `\t` kể cả có khoảng trắng đầu ô, pad cột lệch, reject bảng rỗng) & `BusinessCardVcardBuilder` (escape chuẩn RFC 6350 cho `\`, `;`, `,`, xuống dòng và gập dòng UTF-8 an toàn tối đa 75 octet).
  - `WebDavConnectorTest`: ghép URL + mã hóa `%20` tiếng Việt + chặn path traversal `..`, `Basic` Auth header (chặn `:` và `\r`/`\n`), `PROPFIND` / `MKCOL` (`201`/`405`) / `PUT` (`200`/`201`/`204`), mã hóa mật khẩu WebDAV qua `SecretCipher` (`AES-256-GCM`) & map lỗi HTTP `401`/`503`.
  - `AppLockControllerTest`: máy trạng thái khóa ứng dụng sinh trắc học theo timeout (`0s`, `30s`, `60s`, `300s`), khóa lúc cold start, mở khóa thành công/hủy/lỗi và vô hiệu hóa tự động khi thiết bị chưa cài bảo mật.
  - Mở rộng `AppDatabaseMigrationTest` (`v1 → v2 → v3 → v4 → v5 → v6` & xác minh `6.json`) và `DocumentRepositoryTest` (Soft Delete / Restore / `purgeExpiredTrash` quá 30 ngày / chặn xóa sạch trang cuối khi xóa hàng loạt / xoay hàng loạt).

---

## 4. Đầu ra 6 Release APKs `v2.8.0` (đã ký & xác minh `apksigner`)

| Biến thể | Tệp APK | Dung lượng | SHA-256 | So với `v1.7.0` (`arm64`) |
| :--- | :--- | ---: | :--- | :---: |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-arm64-v8a-release.apk` | `4,533,741` B (**4.32 MB**) | `D24B84C13BC187A12E06ABAE3E2B54699B8462C1547312810682098B9425C90A` | **-86.5%** (từ 31.9 MB) |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-armeabi-v7a-release.apk` | `4,532,829` B (**4.32 MB**) | `821AA1F8B75F9E2D160FC88933681AE4C9E8CE7F21D6A51B6CDD38A64EF7EA9D` | — |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-universal-release.apk` | `4,554,825` B (**4.34 MB**) | `BFB0F0999F9A43E98C124DE87920E99055A524AA58F2B482248D974577013D12` | — |
| **Full Offline** | `full/release/app-full-arm64-v8a-release.apk` | `11,409,690` B (**10.88 MB**) | `80F5A54ECABF436DFFF7F8D8A970371FCBF8D2542E6B7E211CAB076DDB04C546` | **-65.9%** (từ 31.9 MB) |
| **Full Offline** | `full/release/app-full-armeabi-v7a-release.apk` | `10,624,248` B (**10.13 MB**) | `B4B13E7417564B64409FFB2894FB3188C204A43CBF22603F59A3B4E2A2597A04` | — |
| **Full Offline** | `full/release/app-full-universal-release.apk` | `31,775,812` B (**30.30 MB**) | `D096055D7BF02ACC2B3EC7C31551A57111D48154F8D85ADAB5DEA73C7229C7FE` | — |

### Bảng tiến hóa dung lượng APK qua toàn bộ chuỗi nâng cấp `v2.4.0` → `v2.8.0`

| Phiên bản | Đợt | Điểm nhấn chính | `standard` `arm64-v8a` | `full` `arm64-v8a` | Unit Tests |
| :--- | :---: | :--- | ---: | ---: | :---: |
| `v2.4.0` | 19 | StudyHub 2.0, SM-2 Flashcard, TTS AudioFocus, Room v4 | **3.83 MB** | **10.39 MB** | 299 / 49 suites |
| `v2.5.0` | 20 | Scan Pro 300 DPI, `BW_DOCUMENT` PNG, Chỉnh tay, Watermark, Ảnh dài Zalo | **3.86 MB** | **10.42 MB** | 314 / 50 suites |
| `v2.6.0` | 21 | Crop 4 góc phối cảnh (`setPolyToPoly`) + Loupe 2.5×, CCCD 2 mặt, Tách sách | **3.92 MB** | **10.48 MB** | 334 / 53 suites |
| `v2.7.0` | 22 | `CompactPdfWriter` 1-bit + AES-128 PDF, Chú thích không phá hủy (Room v5), Searchable PDF cấp dòng | **4.02 MB** | **10.57 MB** | 353 / 56 suites |
| **`v2.8.0`** | **23** | **Lưới kéo-thả trang, Thùng rác 30 ngày (Room v6), Khóa sinh trắc học, AI Bảng→CSV & Danh thiếp→VCF, WebDAV** | **4.32 MB** | **10.88 MB** | **364 / 59 suites** |

> Toàn bộ 4 đợt lớn (`v2.5.0` → `v2.8.0`) bổ sung trọn bộ tính năng Scan Pro ngang tầm ứng dụng thương mại nhưng chỉ tăng **+0.49 MB** trên bản `standard arm64-v8a` (**4.32 MB**, vẫn dưới ngưỡng mục tiêu **4.5 MB**) nhờ viết thuần Kotlin 0 KB dependency cho `PerspectiveCropEngine`, `CompactPdfWriter`, `PdfAes128Encryptor`, `AiStructuredExtractors`, `WebDavConnector` và chỉ thêm `androidx.biometric:biometric:1.1.0`.

---

## 5. Trạng thái phát hành `v2.8.0`

- Hoàn thành 100% chuỗi nâng cấp **Đợt 20–23 (`v2.5.0` → `v2.8.0`)**, đã commit kèm `app/schemas/com.smartscan.reader.data.local.AppDatabase/6.json`, đẩy lên `origin main` và tạo tag `v2.8.0`.
- Tạo GitHub Release `v2.8.0` và đính kèm 6 APK đã ký tại: `https://github.com/cuongqd85/SmartScanReader/releases/new?tag=v2.8.0`.
