# Báo Cáo Kiểm Thử & Xác Minh — SmartScan Reader `v1.7.0` (`versionCode = 12`)

- **Ngày thực hiện:** `21/12/2026`
- **Build Time Label (Release):** `15h01, 21/12/26` (múi giờ `Asia/Ho_Chi_Minh`, UTC+7)
- **Tác giả / Credit:** `Nguyen Hoang Cuong` (*Personal Edition*)
- **Môi trường máy kiểm thử:**
  - OS: Windows (`HypervisorPresent = True`, 16 GB RAM)
  - JDK: `C:\Users\Mr Cuong\AppData\Local\Android\jdk-17`
  - Android SDK: `C:\Users\Mr Cuong\AppData\Local\Android\Sdk` (Android CLI `1.1.17123800`)
  - Máy ảo AVD: **`medium_phone`** — **Android 16 (API 36, `google_apis_playstore` `x86_64`)** (`emulator-5554`)
  - Git: `C:\Users\Mr Cuong\AppData\Local\Programs\MinGit\cmd\git.exe`
  - Release Keystore (`C:\Users\cuong\.android\smartscan-release.jks`): **Không có trên máy hiện tại** → APK Release ở trạng thái `unsigned`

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
| Xác minh chữ ký `apksigner` | `apksigner verify` | ⏭️ Chờ Keystore | Không có `smartscan-release.jks` trên máy này (`*-release-unsigned.apk`) |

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

---

## 5. Đầu ra APK `v1.7.0` (`app/build/outputs/apk/`)

| Tệp APK | Dung lượng | Ghi chú |
| :--- | ---: | :--- |
| `release/app-arm64-v8a-release-unsigned.apk` | `31,681,077` bytes (~30.2 MB) | Đã minify R8 + shrinkResources (chưa ký) |
| `release/app-armeabi-v7a-release-unsigned.apk` | `22,636,237` bytes (~21.6 MB) | Đã minify R8 + shrinkResources (chưa ký) |
| `release/app-universal-release-unsigned.apk` | `109,714,430` bytes (~104.6 MB) | Đa kiến trúc (chưa ký) |
| `debug/app-arm64-v8a-debug.apk` | `55,900,483` bytes (~53.3 MB) | Debug |
| `debug/app-armeabi-v7a-debug.apk` | `46,855,643` bytes (~44.7 MB) | Debug |
| `debug/app-universal-debug.apk` | `132,245,715` bytes (~126.1 MB) | Debug (đã kiểm thử trực tiếp trên AVD API 36) |

---

## 6. Hai hạng mục còn phụ thuộc tệp/xác thực từ người dùng

1. **Ký Release APK (`smartscan-release.jks` + `apksigner verify`):** Tệp keystore gốc `C:\Users\cuong\.android\smartscan-release.jks` nằm ở máy cũ và không tồn tại trên máy hiện tại (cần đúng keystore gốc để giữ khả năng In-App Update đè từ `v1.3.0` lên `v1.7.0` không mất dữ liệu).
2. **Đẩy GitHub & Tạo Release `v1.7.0`:** Máy hiện tại chưa đăng nhập GitHub (`git push` / `gh`) nên cần xác thực tài khoản GitHub 1 lần trước khi push các commit cục bộ và tạo GitHub Release `v1.7.0`.
