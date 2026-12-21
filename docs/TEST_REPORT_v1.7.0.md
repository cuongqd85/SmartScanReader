# Báo Cáo Kiểm Thử & Xác Minh — SmartScan Reader `v1.7.0` (`versionCode = 12`)

- **Ngày thực hiện:** `21/12/2026`
- **Build Time Label (Release):** `15h01, 21/12/26` (múi giờ `Asia/Ho_Chi_Minh`, UTC+7)
- **Tác giả / Credit:** `Nguyen Hoang Cuong` (*Personal Edition*)
- **Môi trường máy kiểm thử:**
  - OS: Windows
  - JDK: `C:\Users\Mr Cuong\AppData\Local\Android\jdk-17`
  - Android SDK: `C:\Users\Mr Cuong\AppData\Local\Android\Sdk`
  - Git: `C:\Users\Mr Cuong\AppData\Local\Programs\MinGit\cmd\git.exe`
  - Thiết bị ADB / AVD Emulator: **Không khả dụng** (`adb devices` trống, không có `emulator.exe` và không có thư mục AVD trên máy hiện tại)
  - Release Keystore (`C:\Users\cuong\.android\smartscan-release.jks`): **Không có trên máy hiện tại** → APK Release ở trạng thái `unsigned`

---

## 1. Tổng hợp kết quả Build, Unit Test, Lint & R8/ProGuard

| Hạng mục | Lệnh / Công cụ | Kết quả | Chi tiết |
| :--- | :--- | :---: | :--- |
| Debug APK | `:app:assembleDebug` | ✅ PASS | Biên dịch sạch (đã sửa cảnh báo deprecated `Icons.AutoMirrored.Rounded.CallMerge`) |
| Unit Tests (JVM) | `:app:testDebugUnitTest` | ✅ PASS | **209 / 209** tests passed trên **36 test suites** (`0` failures, `0` errors, `0` skipped) |
| AndroidTest Compile | `:app:compileDebugAndroidTestKotlin` | ✅ PASS | `SmartScanE2EInstrumentedTest.kt` biên dịch sạch tương thích API `v1.7.0` |
| Android Lint | `:app:lintDebug` | ✅ PASS | **0 errors**, 70 warnings (đã xử lý lỗi `AppLinkUrlError` giả trên `<intent-filter>` OAuth RFC 8252 `com.smartscan.reader:/oauth2redirect/`) |
| Release Build (R8/ProGuard) | `:app:assembleRelease` | ✅ PASS | `minifyReleaseWithR8`, `shrinkResources`, `lintVitalRelease` & ABI splits thành công |
| Kiểm tra R8 Serialization Seeds | `app/build/outputs/mapping/release/seeds.txt` | ✅ PASS | Đã giữ nguyên `BackupManifest`, `SettingsBackup`, `AiProviderBackupItem`, `CloudDestinationBackupItem`, `AiProviderConfig`, `CloudAccountConfig` |
| Instrumented E2E Tests (AVD) | `connectedDebugAndroidTest` | ⏭️ Bỏ qua | Máy hiện tại không có AVD / `emulator.exe` / thiết bị ADB kết nối |
| Xác minh chữ ký `apksigner` | `apksigner verify` | ⏭️ Bỏ qua | Không có keystore ký release trên máy này (`*-release-unsigned.apk`) |

> **Lưu ý Room `exportSchema = true`:** Debug (`:app:assembleDebug :app:testDebugUnitTest :app:lintDebug`) và Release (`:app:assembleRelease`) đã được chạy **tuần tự** để tránh race condition khi KSP ghi `app/schemas/.../2.json`.

---

## 2. Chi tiết các Unit Tests mới bổ sung trong Đợt 12 (`v1.7.0`)

Tổng số tăng từ **197 tests / 35 suites** (`v1.6.0`) lên **209 tests / 36 suites** (`v1.7.0`), thêm **12 test cases**:

1. **`DocumentLanguageDetectorTest`** *(suite mới — 6 tests)*:
   - `detectsVietnameseOfficialDocumentWithDiacritics`
   - `detectsVietnameseOfficialDocumentWithoutDiacritics`
   - `detectsEnglishReadingPassage`
   - `detectsEnglishWhenMixedWithMinorVietnameseTerms`
   - `detectsVietnameseWhenContainingEnglishTechnicalTerms`
   - `returnsUnknownForEmptyNumericOrTinyText`
2. **`DocumentRepositoryTest`** *(+3 tests)*:
   - `mergeDocumentsCopiesPagesInOrderAndKeepsOriginalsIntact`: sao chép trang theo đúng thứ tự chọn (dedupe ID trùng), giữ nguyên hoàn toàn tài liệu gốc & ảnh gốc, reset `ocrStatus = NONE`, tạo file PDF ghép sạch.
   - `mergeDocumentsValidatesInputAndCleansUpOnPdfFailure`: từ chối < 2 tài liệu phân biệt / ID không tồn tại và dọn sạch thư mục tạm nếu tạo PDF lỗi.
   - `mapConcurrentlyBoundedCapsConcurrencyAtTwoAndPreservesOrder`: xác minh `Semaphore(2)` giới hạn tối đa 2 luồng xử lý song song và giữ nguyên thứ tự kết quả đầu ra.
3. **`BackupRestoreManagerTest`** *(+2 tests)*:
   - `schemaV2RoundTripsNewSettingsExcludesAllSecretsByDefaultAndSetsAuthor`: xác minh `CURRENT_SCHEMA_VERSION = 2`, `author = "Nguyen Hoang Cuong"`, round-trip App Icon, `autoEnhanceTextOnImport`, quy tắc đặt tên `YYMMDD`, `pdfQualityPreset`, `promptSaveDestinationAfterScan`, thư mục SAF, cấu hình AI Providers/Routing & Cloud destinations; mặc định **không** lộ `geminiApiKey`, `aiProviders[*].apiKey`, `cloudDestinations[*].accessToken/refreshToken` trong `.zip`, và hỗ trợ opt-in khôi phục secret khi người dùng chủ động bật.
   - `restoreSchemaV1BackupRemainsBackwardCompatible`: khôi phục thành công file `.zip` Schema v1 cũ với các giá trị mặc định an toàn cho trường v2 mới.
4. **`AiServiceGatewayTest`** *(+1 test)*:
   - `summarizeDocumentParsesJsonAndFallbacksOn429`: xác minh prompt VI/EN, `AiJsonUtils.parseSummaryPayload` (JSON, code-fence, văn bản thuần), và Auto-Fallback `429` sang provider dự phòng.

---

## 3. Lỗi phát hiện & đã sửa trong quá trình kiểm thử Đợt 12

1. **Android Lint `AppLinkUrlError` (`app/src/main/AndroidManifest.xml:62`):**
   - Nguyên nhân: `<intent-filter>` nhận OAuth 2.0 callback dạng RFC 8252 single-slash (`com.smartscan.reader:/oauth2redirect/...`) không khai báo `android:host` nên Lint đánh dấu error.
   - Khắc phục: Bổ sung `tools:ignore="AppLinkUrlError"` riêng cho `<intent-filter>` single-slash này để giữ nguyên URI callback chuẩn mà không làm gián đoạn OAuth redirect, đồng thời vẫn giữ bộ `<intent-filter>` có `android:host="oauth2redirect"`. Kết quả: `:app:lintDebug` giảm từ 1 error xuống **0 errors**.
2. **Cảnh báo deprecation (`LibraryScreen.kt`):**
   - Đổi `Icons.Rounded.CallMerge` sang `Icons.AutoMirrored.Rounded.CallMerge`.

---

## 4. Đầu ra APK `v1.7.0` (`app/build/outputs/apk/`)

| Tệp APK | Dung lượng | Ghi chú |
| :--- | ---: | :--- |
| `release/app-arm64-v8a-release-unsigned.apk` | `31,681,077` bytes (~30.2 MB) | Đã minify R8 + shrinkResources (chưa ký) |
| `release/app-armeabi-v7a-release-unsigned.apk` | `22,636,237` bytes (~21.6 MB) | Đã minify R8 + shrinkResources (chưa ký) |
| `release/app-universal-release-unsigned.apk` | `109,714,430` bytes (~104.6 MB) | Đa kiến trúc (chưa ký) |
| `debug/app-arm64-v8a-debug.apk` | `55,900,483` bytes (~53.3 MB) | Debug |
| `debug/app-armeabi-v7a-debug.apk` | `46,855,643` bytes (~44.7 MB) | Debug |
| `debug/app-universal-debug.apk` | `132,245,715` bytes (~126.1 MB) | Debug |

---

## 5. Các bước còn lại khi chuyển sang máy có Keystore / AVD / GitHub Auth

1. Chạy `connectedDebugAndroidTest` trên AVD `SmartScan_API34` (hoặc điện thoại thật) và kiểm tra `adb logcat` 0 crash / ANR cho luồng Multi-Select, Gộp PDF, Tóm tắt AI, Hồ sơ Tiếng Việt/Anh và Backup/Restore v2.
2. Ký Release APK bằng keystore `C:\Users\cuong\.android\smartscan-release.jks` và xác minh bằng `apksigner verify`.
3. Push các commit cục bộ (`ceb4d0a`, `d65fe5f`, `81088e1`, và commit `v1.7.0`), tạo tag `v1.7.0` và phát hành GitHub Release `v1.7.0` kèm APK `arm64-v8a` & `universal` đã ký.
