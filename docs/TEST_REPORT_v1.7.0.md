# Báo Cáo Kiểm Thử & Xác Minh — SmartScan Reader `v1.7.0` (`versionCode = 12`)

- **Ngày thực hiện:** `21/12/2026`
- **Build Time Label (Release):** `18h00, 21/12/26` (múi giờ `Asia/Ho_Chi_Minh`, UTC+7)
- **Tác giả / Credit:** `Nguyen Hoang Cuong` (*Personal Edition*)
- **Môi trường máy kiểm thử:**
  - OS: Windows (`HypervisorPresent = True`, 16 GB RAM)
  - JDK: `C:\Users\Mr Cuong\AppData\Local\Android\jdk-17`
  - Android SDK: `C:\Users\Mr Cuong\AppData\Local\Android\Sdk` (Android CLI `1.1.17123800`)
  - Máy ảo AVD: **`medium_phone`** — **Android 16 (API 36, `google_apis_playstore` `x86_64`)** (`emulator-5554`)
  - Git: `C:\Users\Mr Cuong\AppData\Local\Programs\MinGit\cmd\git.exe`
  - Release Keystore: `keystore/smartscan-release.jks` (trong thư mục dự án, được `.gitignore` bỏ qua qua quy tắc `*.jks`, đồng bộ đa máy qua Google Drive và trỏ bằng đường dẫn tương đối trong `local.properties` — không bao giờ commit; PKCS12 RSA 2048-bit, alias `smartscan`, `CN=Nguyen Hoang Cuong`, cert SHA-256 `25dbbea471a0bf537ad6536049e3d46aa85d9835ebfd908c65c6b0cec1cab22b`)

---

## 1. Tổng hợp kết quả Build, Unit Test, Instrumented E2E, Lint & R8/ProGuard

| Hạng mục | Lệnh / Công cụ | Kết quả | Chi tiết |
| :--- | :--- | :---: | :--- |
| Debug APK | `:app:assembleDebug` | ✅ PASS | Biên dịch sạch, không còn cảnh báo deprecated `CallMerge` |
| Unit Tests (JVM) | `:app:testDebugUnitTest` | ✅ PASS | **209 / 209** tests passed trên **36 test suites** (`0` failures, `0` errors, `0` skipped) |
| Instrumented E2E Tests (AVD API 36) | `SmartScanE2EInstrumentedTest` trên `medium_phone` (`emulator-5554`) | ✅ PASS | **6 / 6** E2E tests passed trong `52.821s` (`adb install` + `am instrument`, vượt qua lỗi đường dẫn dấu cách của AGP UTP) |
| Kiểm tra `adb logcat` | `adb logcat -d` (`FATAL EXCEPTION` / `ANR`) | ✅ PASS | **0 FATAL EXCEPTION / 0 ANR** cho `com.smartscan.reader` |
| Android Lint | `:app:lintDebug` | ✅ PASS | **0 errors**, 70 warnings (đã xử lý lỗi `AppLinkUrlError` giả trên `<intent-filter>` OAuth RFC 8252 `com.smartscan.reader:/oauth2redirect/`) |
| Release Build (R8/ProGuard) | `:app:assembleRelease` | ✅ PASS | `minifyReleaseWithR8`, `shrinkResources`, `lintVitalRelease` & ABI splits thành công |
| Kiểm tra R8 Serialization Seeds | `app/build/outputs/mapping/release/seeds.txt` | ✅ PASS | Đã giữ nguyên `BackupManifest`, `SettingsBackup`, `AiProviderBackupItem`, `CloudDestinationBackupItem`, `AiProviderConfig`, `CloudAccountConfig` |
| Xác minh chữ ký `apksigner` | `build-tools/36.0.0/apksigner verify --verbose --print-certs` | ✅ PASS | **3 / 3** Release APKs đạt `Verifies` (APK Signature Scheme v2: `true`, Signer #1: `CN=Nguyen Hoang Cuong`) |

> **Lưu ý Room `exportSchema = true`:** Debug (`:app:assembleDebug :app:testDebugUnitTest :app:lintDebug`) và Release (`:app:assembleRelease`) đã được chạy **tuần tự** để tránh race condition khi KSP ghi `app/schemas/.../2.json`.

---

## 2. Kết quả 6 kịch bản Instrumented E2E trên máy ảo Android 16 (`medium_phone`, API 36)

Chạy bằng `adb install -r -t` (`app-universal-debug.apk` + `app-debug-androidTest.apk`) và `adb shell am instrument -w -e class com.smartscan.reader.SmartScanE2EInstrumentedTest com.smartscan.reader.test/androidx.test.runner.AndroidJUnitRunner`:

1. ✅ `sampleDocument_filters_rotate_reorder_and_importPdfJpeg_workEndToEnd` — Tạo tài liệu mẫu, lọc Magic Color / B&W / Grayscale, xoay 90°, sắp xếp lại trang, Import PDF dạng JPEG 92%, kiểm tra số trang bằng Android `PdfRenderer`.
2. ✅ `mlKitOcrOffline_smartTitle_fullTextSearch_overlay_and_exports` — ML Kit OCR Offline thật trên ảnh trang, `SmartTitleGenerator` chuẩn `YYMMDD_<Trich yeu>`, Full-Text Search nhảy đúng Trang 2, tính tọa độ Interactive Overlay khi zoom/pan, xuất Searchable PDF, Bilingual PDF, TXT, Vocab & CSV (UTF-8 BOM).
3. ✅ `backupRestore_roomForeignKeySafety_themeSettings_and_updateChecker` — Sao lưu/khôi phục `.zip` an toàn khóa ngoại Room, bảo toàn từ hiện có, khôi phục Theme/Sepia, kiểm tra `AppUpdateChecker`.
4. ✅ `ttsQueriesAndEngineDetection_workOnAndroid14` — Xác minh `<queries>` `TTS_SERVICE` & `EnglishTtsManager` không throw `SecurityException` trên Android 16 (API 36).
5. ✅ `v140ToV170_sharpText_quality_replacePage_mergeDocuments_presets_language_backupV2` — Xác minh thực tế trên Android: bộ lọc `SHARP_TEXT` + Auto-Deskew, `ImageQualityAnalyzer` chấm điểm nét trên `Bitmap` thật, `replacePage`, `PdfQualityPreset` (`COMPACT` & `HIGH`), `DocumentRepository.mergeDocuments` ghép 2 tài liệu thành PDF 3 trang giữ nguyên tài liệu gốc, `DocumentLanguageDetector` (`VI` / `EN`), và `BackupRestoreManager` Schema v2 (`author = "Nguyen Hoang Cuong"`, không rò rỉ API Key / OAuth Token mặc định).
6. ✅ `uiFlow_v130_ocr_sepia_readAlong_fullTextSearch_reorder_vocab_settings` — Kịch bản Compose UI E2E đầy đủ: tạo tài liệu mẫu → Reader → OCR toàn bộ 2 trang → xác minh nút **Tóm tắt** (`v1.7.0`) → chuyển trang & bật/tắt **Sepia** → **Overlay Read-Along** → **Full-Text Search** nhảy Trang 2 → **Sắp xếp trang** → bảng **Xuất/Chia sẻ** → chế độ **Chọn nhiều (`Multi-Select` + nút `Gộp PDF`)** → **Từ vựng** → **Cài đặt** (xác minh `Định dạng: Schema v2 • Nguyen Hoang Cuong`, `Designed & Crafted by Nguyen Hoang Cuong`, `v1.7.0 (12)`).

---

## 3. Chi tiết các Unit Tests mới bổ sung trong Đợt 12 (`v1.7.0`)

Tổng số tăng từ **197 tests / 35 suites** (`v1.6.0`) lên **209 tests / 36 suites** (`v1.7.0`), thêm **12 test cases**:

1. **`DocumentLanguageDetectorTest`** *(suite mới — 6 tests)*: tiếng Việt có dấu, tiếng Việt hành chính mất dấu, tiếng Anh, văn bản trộn VI/EN, và chuỗi rỗng/số/ngắn.
2. **`DocumentRepositoryTest`** *(+3 tests)*: `mergeDocuments` ghép trang theo thứ tự & giữ nguyên bản gốc, kiểm tra đầu vào & dọn thư mục khi lỗi PDF, và `mapConcurrentlyBounded` giới hạn tối đa 2 luồng `Semaphore(2)`.
3. **`BackupRestoreManagerTest`** *(+2 tests)*: round-trip Schema v2 (App Icon, `autoEnhanceTextOnImport`, quy tắc `YYMMDD`, `PdfQualityPreset`, SAF, AI Providers, Cloud Destinations, `author = "Nguyen Hoang Cuong"`, loại trừ toàn bộ API Key & OAuth Token mặc định, hỗ trợ opt-in) và tương thích ngược khôi phục file backup v1 cũ.
4. **`AiServiceGatewayTest`** *(+1 test)*: prompt tóm tắt VI/EN, `AiJsonUtils.parseSummaryPayload` và Auto-Fallback `429`.

---

## 4. Lỗi phát hiện & đã sửa trong quá trình kiểm thử Đợt 12

1. **Android Lint `AppLinkUrlError` (`app/src/main/AndroidManifest.xml:62`):**
   - Bổ sung `tools:ignore="AppLinkUrlError"` cho `<intent-filter>` OAuth RFC 8252 single-slash (`com.smartscan.reader:/oauth2redirect/`) để giữ nguyên URI callback chuẩn; `:app:lintDebug` giảm từ 1 error xuống **0 errors**.
2. **Cảnh báo deprecation (`LibraryScreen.kt`):** Đổi `Icons.Rounded.CallMerge` → `Icons.AutoMirrored.Rounded.CallMerge`.
3. **Cập nhật E2E Test cho chuẩn `v1.5.0+`–`v1.7.0` (`SmartScanE2EInstrumentedTest.kt`):**
   - Cập nhật kiểm tra `SmartTitleGenerator` theo định dạng mới `YYMMDD_<Trich yeu>` thay cho hậu tố `(dd-MM-yyyy)` cũ của `v1.1.0`.
   - Bổ sung kiểm thử E2E đầy đủ chuỗi `v1.4.0`–`v1.7.0` và sửa selector `"Định dạng: Schema v2 • Nguyen Hoang Cuong"` tránh trùng 2 node `Schema v2`.
4. **Lỗi đóng gói ABI-split của AGP 9.0.1 (`optimizeReleaseResources` làm thiếu `AndroidManifest.xml` trên `arm64-v8a` / `armeabi-v7a`):**
   - Phát hiện khi chạy `apksigner verify` trên Release APK: `optimizeReleaseResources` trên ổ Google Drive làm rơi file `.ap_` của 2 bản ABI-split (chỉ còn lại của bản `universal`).
   - Đã khắc phục triệt để bằng `android.enableResourceOptimizations=false` trong `gradle.properties` và build lại `:app:assembleRelease`. Kết quả: **cả 3/3 Release APKs** (`arm64-v8a`, `armeabi-v7a`, `universal`) đều đóng gói đầy đủ `AndroidManifest.xml` + resources và **PASS `apksigner verify`**.

---

## 5. Đầu ra APK `v1.7.0` (`app/build/outputs/apk/`)

| Tệp APK | Dung lượng | SHA-256 / Ghi chú |
| :--- | ---: | :--- |
| `release/app-arm64-v8a-release.apk` | `33,420,288` bytes (~31.9 MB) | ✅ Signed & Verified (`apksigner`) • SHA-256: `added76daddf7b67f0eb7c213034ae5819fbb9725581ded14d877b700699f094` |
| `release/app-armeabi-v7a-release.apk` | `24,375,448` bytes (~23.2 MB) | ✅ Signed & Verified (`apksigner`) • SHA-256: `af3cd0db85b21e8358eb88b4cd8f3b6d4d8e7948ccfda9a3037783f2b377efc0` |
| `release/app-universal-release.apk` | `109,765,520` bytes (~104.7 MB) | ✅ Signed & Verified (`apksigner`) • SHA-256: `8c117801d32ce629bec9ae750a93aaf45acfeff27b2444677e55f5b4b91f797a` |
| `debug/app-arm64-v8a-debug.apk` | `55,900,483` bytes (~53.3 MB) | Debug |
| `debug/app-armeabi-v7a-debug.apk` | `46,855,643` bytes (~44.7 MB) | Debug |
| `debug/app-universal-debug.apk` | `132,245,715` bytes (~126.1 MB) | Debug (đã kiểm thử trực tiếp trên AVD API 36) |

---

## 6. Trạng thái phát hành & lưu ý nâng cấp Keystore

1. **Ký Release APK (`smartscan-release.jks` + `apksigner verify`):** ✅ **Đã hoàn tất** — Keystore được lưu tại `keystore/smartscan-release.jks` (trong thư mục dự án, được `.gitignore` loại trừ hoàn toàn khỏi Git) để đồng bộ đa máy qua Google Drive.
   - *Lưu ý cài đặt lần đầu từ keystore mới:* Nếu điện thoại đang cài bản `v1.3.0` ký bằng keystore cũ ở máy trước, hãy vào **Cài đặt → Sao lưu dữ liệu (`.zip`)**, gỡ bản cũ 1 lần rồi cài `app-arm64-v8a-release.apk` (sau đó khôi phục `.zip`). Từ `v1.7.0` trở đi, mọi bản cập nhật ký bằng keystore Google Drive này sẽ In-App Update đè mượt mà (hoặc có thể chép đè keystore cũ lên đúng `keystore/smartscan-release.jks` và build lại nếu muốn nâng đè trực tiếp từ `v1.3.0`).
2. **Đẩy GitHub (`main` + tag `v1.7.0`):** ✅ **Đã đẩy lên `origin`** (`https://github.com/cuongqd85/SmartScanReader.git`). Máy hiện tại chưa cài `gh` CLI nên tạo trang GitHub Release `v1.7.0` và đính kèm APK qua liên kết trực tiếp: `https://github.com/cuongqd85/SmartScanReader/releases/new?tag=v1.7.0`.
