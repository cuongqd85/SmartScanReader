# Báo Cáo Kiểm Thử & Xác Minh — SmartScan Reader `v2.0.0` (`versionCode = 15`)

- **Ngày thực hiện:** `21/12/2026`
- **Build Time Label (Release):** `standard`: `20h34, 21/12/26` • `full`: `20h41, 21/12/26` (múi giờ `Asia/Ho_Chi_Minh`, UTC+7)
- **Tác giả / Credit:** `Nguyen Hoang Cuong` (*Personal Edition*)
- **Môi trường kiểm thử:**
  - OS: Windows
  - JDK: `C:\Users\Mr Cuong\AppData\Local\Android\jdk-17`
  - Android SDK: `C:\Users\Mr Cuong\AppData\Local\Android\Sdk` (build-tools `36.0.0`)
  - Máy ảo AVD: **`medium_phone`** — **Android 16 (API 36, `google_apis_playstore` `x86_64`)**
  - Git: `C:\Users\Mr Cuong\AppData\Local\Programs\MinGit\cmd\git.exe`
  - Release Keystore: `keystore/smartscan-release.jks` (đã loại trừ trong `.gitignore` — không bao giờ commit; `CN=Nguyen Hoang Cuong, OU=Personal Edition, O=SmartScan Reader, L=Ho Chi Minh, ST=HCM, C=VN`, cert SHA-256: `25dbbea471a0bf537ad6536049e3d46aa85d9835ebfd908c65c6b0cec1cab22b`)

---

## 1. Tổng hợp kết quả Build, Unit Test, Lint, E2E & Release R8/ProGuard

| Hạng mục | Lệnh / Công cụ | Kết quả | Chi tiết |
| :--- | :--- | :---: | :--- |
| Standard Debug APK | `:app:assembleStandardDebug` | ✅ PASS | Biên dịch sạch, Play Services Unbundled OCR |
| Unit Tests (`standard`) | `:app:testStandardDebugUnitTest` | ✅ PASS | **239 / 239** tests trên **42 suites** (`0` failures, `0` errors, `0` skipped) |
| Unit Tests (`full`) | `:app:testFullDebugUnitTest` | ✅ PASS | **239 / 239** tests trên **42 suites** (`0` failures, `0` errors, `0` skipped) |
| Android Lint (`standard`) | `:app:lintStandardDebug` | ✅ PASS | **0 errors**, **69 warnings** (giảm 1 warning so với `v1.7.0`) |
| Instrumented Test APK | `:app:assembleStandardDebugAndroidTest` | ✅ PASS | Biên dịch & đóng gói sạch |
| E2E Instrumented (AVD API 36) | `SmartScanE2EInstrumentedTest` trên `medium_phone` | ✅ PASS | **7 / 7** tests passed trong **`73.126s`** (`pm clear` + `adb install -r -t` + `am instrument`) |
| Kiểm tra `adb logcat` | `adb logcat -d` | ✅ PASS | **0 FATAL EXCEPTION / 0 ANR** cho `com.smartscan.reader` |
| Release Build (`standard`) | `:app:assembleStandardRelease` | ✅ PASS | R8 minify + shrinkResources + `lintVitalStandardRelease` + ABI splits |
| Release Build (`full`) | `:app:assembleFullRelease` | ✅ PASS | R8 minify + shrinkResources + `lintVitalFullRelease` + ABI splits |
| R8 Serialization Seeds | `mapping/standardRelease/seeds.txt` | ✅ PASS | Bảo toàn `BackupManifest`, `SettingsBackup`, `AiProviderBackupItem`, `CloudDestinationBackupItem`, `AiProviderConfig`, `CloudAccountConfig` |
| Xác minh chữ ký `apksigner` | `apksigner verify --verbose --print-certs` | ✅ PASS | **6 / 6** Release APKs đạt `Verifies` (APK Signature Scheme v2: `true`, `CN=Nguyen Hoang Cuong`) |

> Toàn bộ tác vụ Gradle Debug / Test / Lint / AndroidTest / StandardRelease / FullRelease được chạy **tuần tự** để tránh race condition của KSP Room (`exportSchema = true`).

---

## 2. Kết quả 7 kịch bản Instrumented E2E trên Android 16 (`medium_phone`, API 36)

Cài mới sạch (`adb shell pm clear com.smartscan.reader`), chạy trên `app-standard-universal-debug.apk` + `app-standard-debug-androidTest.apk`:

1. ✅ `sampleDocument_filters_rotate_reorder_and_importPdfJpeg_workEndToEnd` — Tài liệu mẫu, bộ lọc Magic Color / B&W / Grayscale, xoay 90°, sắp xếp lại trang, Import PDF JPEG 92%.
2. ✅ `mlKitOcrOffline_smartTitle_fullTextSearch_overlay_and_exports` — **Unbundled Google Play Services ML Kit OCR** chạy thực tế trên API 36, `SmartTitleGenerator` chuẩn `YYMMDD_<Trich yeu>`, Full-Text Search nhảy Trang 2, tọa độ Overlay khi zoom/pan, xuất Searchable PDF / Bilingual PDF / TXT / Vocab CSV (UTF-8 BOM).
3. ✅ `backupRestore_roomForeignKeySafety_themeSettings_and_updateChecker` — Sao lưu/khôi phục `.zip`, an toàn khóa ngoại Room, bảo toàn từ hiện có, Theme/Sepia, `AppUpdateChecker`.
4. ✅ `ttsQueriesAndEngineDetection_workOnAndroid14` — `<queries>` `TTS_SERVICE` & `EnglishTtsManager` không lỗi trên Android 16 (API 36).
5. ✅ `v140ToV170_sharpText_quality_replacePage_mergeDocuments_presets_language_backupV2` — `SHARP_TEXT` + Auto-Deskew, `ImageQualityAnalyzer`, `replacePage`, `PdfQualityPreset`, `mergeDocuments`, `DocumentLanguageDetector`, Backup Schema v2 (`author = "Nguyen Hoang Cuong"`).
6. ✅ `v180ToV200_textLessonImporter_csvImporter_and_englishLessonFilter` — Kiểm chứng thực tế trên Android `Bitmap`/`Canvas`/`StaticLayout`/`PdfDocument`: `EnglishTextLessonImporter` tự chia ≥ 2 trang sạch (`page_001.jpg`, ...), tạo `document.pdf`, lưu thẳng `OcrStatus.DONE` & `OcrSource.TEXT_IMPORT` không cần OCR, sinh `bbox` hợp lệ cho Overlay/Read-Along, tách đúng câu viết tắt (`Dr. Sarah Jenkins`), `EnglishLessonFilter`, và `VocabCsvImporter` + `VocabRepository.importVocabItems` (UTF-8 BOM, chuỗi ngoặc kép có dấu phẩy, lọc trùng không phân biệt hoa thường, đếm dòng lỗi).
7. ✅ `uiFlow_v130_ocr_sepia_readAlong_fullTextSearch_reorder_vocab_settings` — Toàn bộ luồng Compose UI `v1.8.0`–`v2.0.0`:
   - `OnboardingModeDialog` lần đầu cài mới → chọn **Chỉ dùng Scan & Quản lý hồ sơ** (xác minh 2 tab, ẩn `Học TA`) → vào **Cài đặt** bật công tắc **Tiện ích Học Tiếng Anh** (xác minh hiện 3 tab `Thư viện | Học TA | Cài đặt`).
   - Tab **Học TA** → **Trung tâm Học Tiếng Anh (`StudyHub`: `Bài học | Từ vựng | Flashcard`)** → `+ Thêm bài học` → **Dán đoạn văn tiếng Anh** → tạo `"E2E Pasted Lesson"` và **mở thẳng màn hình Reader** (`Văn bản gốc`, `Copy trang`, không chờ OCR) → chuyển **Ảnh/PDF** bật **Overlay & Read-Along** chạy trực tiếp trên trang dựng từ văn bản!
   - Quay lại `Bài học` thấy `"E2E Pasted Lesson"`, chuyển `Từ vựng` thấy nút **Nhập CSV/TSV**.
   - Tiếp tục toàn bộ luồng Thư viện (`Sample`, `OCR 2 trang`, `Tóm tắt`, `Sepia`, `Overlay Read-Along`, `Full-Text Search`, `Sắp xếp trang`, `Xuất/Chia sẻ`, `Chọn nhiều / Gộp PDF`) và `Cài đặt` (`Tiện ích mở rộng (Add-ons)`, badge `Bản Siêu nhẹ (dịch qua AI Online)`, `Sao lưu & Khôi phục`, `Schema v2 • Nguyen Hoang Cuong`, `Designed & Crafted by Nguyen Hoang Cuong`, `v2.0.0 (15)`).

---

## 3. Các Unit Tests mới bổ sung trong Đợt 15 (`v2.0.0`)

Tăng từ **224 tests** (`v1.9.0`) lên **239 tests / 42 suites** (`v2.0.0`, **+15 unit tests mới**):

1. **`EnglishTextLessonImporterTest`** *(6 tests)*: kiểm tra phần mở rộng `.txt`/`.md`/`.markdown`, từ chối nội dung rỗng/chỉ ký tự phân cách, tự sinh tiêu đề từ tên file / câu đầu & dọn nhẹ Markdown, chia trang văn bản dài & tách đoạn quá dài theo ranh giới câu, đọc UTF-8 BOM + tạo `page_001.jpg` / `document.pdf` / `OcrSource.TEXT_IMPORT` / `bbox` / `SentenceEntity` không cần OCR, từ chối extension không hỗ trợ.
2. **`VocabCsvImporterTest`** *(5 tests)*: UTF-8 BOM + chuỗi có dấu phẩy/ngoặc kép thoát `""`, tương thích đúng thứ tự header xuất của SmartScan (`Word,IPA,Meaning,Context Sentence,Review Count`), TSV & file 2 cột kiểu Anki/Quizlet không header, tự phát hiện delimiter tab không cần đuôi `.tsv`, đầu vào rỗng.
3. **`EnglishLessonFilterTest`** *(3 tests)*: lọc thư mục `"Tiếng Anh"`/`"English"`/`"tieng anh"` không phân biệt hoa thường, giữ bài học theo thư mục HOẶC nhận diện `DocumentLanguage.EN` từ OCR (loại trừ hồ sơ `VI`), nhãn trạng thái `"Văn bản gốc"` / `"Đã OCR"` / `"OCR 1/3"` / `"Chưa OCR"`.
4. **`VocabRepositoryTest`** *(+1 test)*: `importVocabItems` bỏ qua trùng lặp trong DB lẫn trong cùng batch (không phân biệt hoa thường), không ghi đè nghĩa cũ, đếm chính xác `importedCount`, `skippedDuplicateCount`, `invalidRowCount`.

---

## 4. Lỗi phát hiện & xử lý trong quá trình kiểm thử E2E Đợt 15

1. **Dữ liệu bài dài trong test `v180ToV200`:** `repeat(8)` (~1.700 ký tự) vẫn vừa gọn 1 trang (`MAX_PAGE_CHARS = 2200`); tăng lên `repeat(16)` (~3.400 ký tự) để kiểm chứng thật luồng chia nhiều trang (`≥ 2`).
2. **Finder `ExtendedFloatingActionButton` trong Compose Test:** nút `"Thêm bài học"` của FAB nằm trong unmerged tree khi mới chuyển tab; kiểm tra trực tiếp cả nhãn `"Thêm bài học"` (`useUnmergedTree = true`) và bấm nút CTA `"Thêm bài học đầu tiên"` ở empty-state.
3. **Race điều hướng `VocabScreen` → `ReaderPane`:** chờ `hasText("Văn bản gốc")` khớp sớm với chip trên thẻ bài học vừa xuất hiện ở `VocabScreen` trước khi `NavHost` hoàn tất chuyển sang `ReaderPane`; đổi sang chờ `hasText("Copy trang")` trước rồi kiểm tra `"Văn bản gốc"` bên trong `ReaderPane`.

---

## 5. Đầu ra Release APKs `v2.0.0` (đã ký & xác minh `apksigner`)

| Biến thể | Tệp APK | Dung lượng | SHA-256 | So với `v1.7.0` (`arm64`) |
| :--- | :--- | ---: | :--- | :---: |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-arm64-v8a-release.apk` | `3,735,721` B (**3.56 MB**) | `bf23b3713d75d8457d6b41bc4339ef6c0fd2ae51e2258ca6a719e7506c4dd1ad` | **-88.8%** (từ 31.9 MB) |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-armeabi-v7a-release.apk` | `3,734,809` B (**3.56 MB**) | `462a4aaf0f4bf65711e1e911b37d6b00efee62f894175cf603a45cdc24ed23d7` | — |
| **Standard** *(Siêu nhẹ)* | `standard/release/app-standard-universal-release.apk` | `3,756,805` B (**3.58 MB**) | `9543eba1539a73db622ddac246b8945165f870230a18f9535f59d00c16705fe8` | — |
| **Full Offline** | `full/release/app-full-arm64-v8a-release.apk` | `10,609,586` B (**10.12 MB**) | `9c40701d18fec00db63c2daa6705a6a1c1112183166404bd2624104908ea37ad` | **-68.3%** (từ 31.9 MB) |
| **Full Offline** | `full/release/app-full-armeabi-v7a-release.apk` | `9,824,144` B (**9.37 MB**) | `3e01f6be93bc0e6c8375a8200efa4d02c52844981f8d03dc10bdc188877161bc` | — |
| **Full Offline** | `full/release/app-full-universal-release.apk` | `30,975,708` B (**29.54 MB**) | `24075fa7812a36281b0103fb6423f08c3e8001e2df7756904ba3c2806e7dc7be` | — |

---

## 6. Trạng thái phát hành `v2.0.0`

- Toàn bộ chuỗi **Đợt 13–15 (`v1.8.0` → `v2.0.0`)** đã hoàn thành 100%, commit & đẩy lên `origin main` kèm tag `v2.0.0`.
- Máy hiện tại chưa cài `gh` CLI — có thể tạo GitHub Release `v2.0.0` và đính kèm các APK đã ký qua liên kết: `https://github.com/cuongqd85/SmartScanReader/releases/new?tag=v2.0.0`.
