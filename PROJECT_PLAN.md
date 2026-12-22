# Kế Hoạch Triển Khai SmartScan Reader

**Thư mục dự án:** `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`  
**Nền tảng:** Android Native (Kotlin + Jetpack Compose + Material 3 + Room + Google ML Kit + Gemini API BYOK)  
**Mô hình triển khai:** Tách 5 đợt độc lập, mỗi đợt chạy trong 1 New Conversation sạch context, build + test + commit & push lên GitHub trước khi bàn giao sang đợt kế tiếp.

---

## Trạng thái tổng quan

- [x] **Khởi tạo (v0.0.1):** Tạo cấu trúc dự án, Gradle 9.1.0 + AGP 9.0.1 + Compose + ML Kit + Room, kiểm tra build nền, đẩy lên GitHub, chuẩn bị AVD.
- [x] **Đợt 1 (v0.1.0):** Core Scanner (ML Kit Document Scanner), Lọc ánh sáng/tạo PDF nhiều trang, Import PDF, Thư viện tài liệu (Room) & Trình xem trang PDF.
- [x] **Đợt 2 (v0.2.0):** Hybrid OCR (ML Kit Offline + Gemini Vision Pro), Chuẩn hóa văn bản, Bộ tách Khổ/Câu thông minh & Màn hình Reader cho Copy từng câu/khổ.
- [x] **Đợt 3 (v0.3.0):** Dịch từng câu/từng khổ (Gemini theo ngữ cảnh + Cache Room + ML Kit Translate Offline), Giải thích ngữ pháp/từ vựng, Đọc phát âm TTS & Sổ tay Flashcard.
- [x] **Đợt 4 (v0.4.0):** Interactive PDF Overlay (chạm trực tiếp trên trang ảnh PDF để dịch/copy), Xuất Searchable PDF & PDF Song ngữ, Cài đặt (Settings) & Hoàn thiện UI/UX.
- [x] **Đợt 5 (v1.0.0):** Chạy máy ảo Android (AVD), cài APK & kiểm thử thực tế End-to-End (Unit + Instrumented + Emulator UI/Logcat/Screenshot), sửa lỗi triệt để & phát hành Release v1.0.0 lên GitHub.

### Giai đoạn Nâng cấp & Cải tạo (v1.1.0 → v1.3.0)

- [x] **Đợt 6 (v1.1.0):** Sửa triệt để TTS trên Android 11–16 / Xiaomi HyperOS (`<queries>` + chọn engine + cài giọng nói), Gemini Model động (`GET /v1beta/models`), Tự đặt tên file sau Scan (OCR tiêu đề + ngày tháng), Chế độ **"Nghe trực tiếp trên trang (Read-Along)"** (giữ nguyên trang gốc + phương án cũ), **Tự động cập nhật trong App (In-App Update qua GitHub Releases)** & tối ưu APK `arm64-v8a` đã ký.
- [x] **Đợt 7 (v1.2.0):** Tự động OCR nền sau Scan/Import, Tìm kiếm toàn văn (Full-Text Search theo nội dung OCR), Chế độ Luyện Shadowing / Lặp câu (A–B Repeat), Tùy chọn Giọng đọc AI tự nhiên (cache cục bộ) & phát hành Release `v1.2.0` (kiểm chứng In-App Update từ `v1.1.0` → `v1.2.0`).
- [x] **Đợt 8 (v1.3.0):** Quản lý trang nâng cao (sắp xếp lại trang + nén JPEG tối ưu Import PDF), Chọn chủ đề Sáng / Tối / Giấy vàng Sepia, Sao lưu & Khôi phục dữ liệu (`.zip` Backup/Restore), Kiểm thử E2E tổng thể trên máy ảo Android & phát hành Release `v1.3.0`.

### Giai đoạn Nâng cấp Toàn diện & Cá nhân hóa (v1.4.0 → v1.7.0)

- [x] **Đợt 9 (v1.4.0):** Bộ Icon cá nhân **MrC PDF Study (#03 mặc định)** + các mẫu chuyển đổi trong App (`<activity-alias>` + `<monochrome>`), Credit **`Nguyen Hoang Cuong`** & Hiển thị giờ nâng cấp (`HH'h'mm, dd/MM/yy`), Tự làm nét văn bản (`PageFilter.SHARP_TEXT` + Unsharp Mask + Auto-Deskew), Cảnh báo ảnh mờ (`ImageQualityAnalyzer`) + Chụp lại/thay thế 1 trang, Nhận ảnh/PDF trực tiếp qua Share Intent (`ACTION_SEND` / `ACTION_SEND_MULTIPLE` / `ACTION_VIEW`), & Room Migration `v1 → v2`.
- [x] **Đợt 10 (v1.5.0):** Kiến trúc **Đa AI Provider mở** (`Gemini`, `OpenRouter`, `OpenAI`, `Claude`, `Groq`, `Mistral`, `DeepSeek`, `Custom OpenAI-Compatible`), Model động không cố định + Auto-Fallback `404`/`429`, Mã hóa API Key bằng **Android Keystore (AES-256-GCM)**, **Import/Export bộ API** (tùy chọn mật khẩu AES-256) + **Hướng dẫn lấy Key cho người mới**, & Chuẩn hóa đặt tên **`261221_QD_125_Phe duyet du an`** (tự tóm tắt hồ sơ phi văn bản).
- [x] **Đợt 11 (v1.6.0):** **Đề xuất lưu tùy chọn sau khi Scan/Import/Share (`PostScanSaveSheet`)**, tối ưu mức nén PDF (`PdfQualityPreset`), và tích hợp lưu trữ ngoài 2 lớp: **Lớp 1 SAF** (lưu ngay thư mục máy / app Cloud hệ thống) + **Lớp 2 OAuth 2.0 PKCE & REST API trực tiếp** cho **Google Drive, OneDrive, Dropbox** kèm hàng đợi upload nền.
- [x] **Đợt 12 (v1.7.0):** Thao tác hàng loạt trong Thư viện (đẩy Cloud, chuyển thư mục, gộp PDF, xóa), Tối ưu ngữ cảnh Hồ sơ Tiếng Việt (tóm tắt AI 1 chạm) song song Học Tiếng Anh, Tối ưu xử lý ảnh nhiều trang song song (`Semaphore(2)`), Nâng cấp Backup/Restore Schema v2 (tương thích ngược v1, metadata `Nguyen Hoang Cuong`), Unit Tests + Lint + Release R8/ProGuard verification & hoàn thiện tài liệu `v1.7.0`.

### Giai đoạn Kiến trúc Modular Siêu Nhẹ & Trung Tâm Học Tiếng Anh (v1.8.0 → v2.0.0)

- [x] **Đợt 13 (v1.8.0):** Tối ưu dung lượng APK siêu nhẹ theo **Phương án A** — chuyển ML Kit OCR sang **Google Play Services Unbundled (`play-services-mlkit-text-recognition:19.0.1`)**, tách 2 productFlavors `standard` & `full` trên cùng `applicationId`/keystore, bật `jniLibs.useLegacyPackaging = true` (DEFLATE `.so`), lọc tài nguyên `vi`/`en`, chuyển 11 PNG lớn trong `drawable-nodpi/` sang WebP (giảm 483 KB, -89.0%), tự dọn `cacheDir/updates/` khi khởi động & cập nhật `AppUpdateChecker` nhận diện đúng flavor. **Dung lượng Release thực tế đo được:** `standard` **`arm64-v8a` = 3.53 MB** / `armeabi-v7a` = 3.53 MB / `universal` = 3.55 MB; `full` **`arm64-v8a` = 10.08 MB** / `armeabi-v7a` = 9.33 MB / `universal` = 29.50 MB (cả 2 đã ký v2 hợp lệ bằng `apksigner`, `testStandardDebugUnitTest` & `testFullDebugUnitTest` 218/218 pass, `lintStandardDebug` pass).
- [x] **Đợt 14 (v1.9.0):** Chế độ **"Scan là chính — Học Tiếng Anh là Add-on"** — thêm `englishStudyAddonEnabled`/`hasCompletedOnboarding` vào `SettingsDataStore`, `OnboardingResolver` tự động giữ tab Học TA cho người dùng cũ (`vocabCount > 0` hoặc `documentCount > 0`), hộp thoại chọn nhanh lần đầu `OnboardingModeDialog` (Phương án 2), ẩn/hiện động tab thứ 3 (`Học TA`) & điều hướng an toàn khi tắt, ẩn Read-Along/Shadowing/Lưu Flashcard/PDF song ngữ trong Viewer/Reader/ExportSheet & thu gọn TTS trong Cài đặt khi tắt Add-on, thẻ nổi bật **Tiện ích mở rộng (Add-ons)** trong Cài đặt (kèm badge bản Siêu nhẹ vs tải model Offline ở bản Full), đồng bộ `englishStudyAddonEnabled: Boolean?` vào Backup Schema v2 (tương thích ngược v1 & v2 cũ). **Xác minh:** `testStandardDebugUnitTest` & `testFullDebugUnitTest` **224/224 pass**, `lintStandardDebug` pass, `standard` Release `arm64-v8a` = **3.53 MB** / `armeabi-v7a` = **3.53 MB** / `universal` = **3.55 MB**.
- [x] **Đợt 15 (v2.0.0):** Nâng cấp tab Từ vựng thành **Trung tâm Học Tiếng Anh (`StudyHub`: `Bài học` | `Từ vựng` | `Flashcard`)** — cho phép upload trực tiếp bài học tiếng Anh (**PDF / Ảnh / Quét trang sách**, **File văn bản `.txt`/`.md`**, **Dán đoạn văn** tạo bài học tức thì không cần OCR qua `EnglishTextLessonImporter` + `Canvas`/`StaticLayout` + `bbox` chuẩn hóa & mở thẳng Reader) & **Nhập danh sách từ vựng `.csv`/`.tsv`** (`VocabCsvImporter` + `VocabRepository.importVocabItems`); hoàn tất kiểm thử **239/239 unit tests (42 suites)** trên cả 2 flavor, `lintStandardDebug` **0 errors**, **7/7 E2E instrumented tests** trên Android 16 AVD (`medium_phone`, **0 FATAL EXCEPTION / 0 ANR**), ký & xác minh `apksigner` **6/6 Release APKs** (`standard` `arm64-v8a` = **3.56 MB**, `universal` = **3.58 MB**; `full` `arm64-v8a` = **10.12 MB**, `armeabi-v7a` = **9.37 MB**, `universal` = **29.54 MB**), cập nhật `docs/TEST_REPORT_v2.0.0.md` & `README.md`, phát hành tag `v2.0.0`.

### Giai đoạn Ổn Định Lõi, Hạ Tầng Bền Vững, FTS5/PDF Pro & StudyHub 2.0 (`v2.1.0` → `v2.4.0`)

- [x] **Đợt 16 (`v2.1.0`):** **Hotfix Khẩn Cấp & Ổn Định Nền Tảng (P0)** — sửa triệt để lỗi tự hủy `LaunchedEffect` gây treo vô tận cho **Incoming Share Intent** & **Cloud OAuth 2.0 Redirect** (`AppSessionViewModel` + `Channel(BUFFERED)` + `finally`), sửa chặn share lại cùng tệp trên `MainActivity`, mở rộng Share (PDF magic-byte `%PDF-` / `*/*` / `application/octet-stream`, đa PDF/batch, `.heic`/`.heif`, `.txt`/`.md`/`text/plain` vào StudyHub, progress + nút Hủy, đồng bộ `PdfQualityPreset` & đặt tên thông minh); sửa `ZoomablePageImage` chạm Overlay & double-tap khi đang phóng to; sửa `decodeSampledBitmap` không làm giảm phân giải/ghi đè ảnh gốc khi `autoDeskew`/`rotate`, tối ưu RAM `applySharpTextPixels` (`ByteArray` in-place), sửa `ImageQualityResult.fromPersisted`, ghi file nguyên tử POSIX (`File.createTempFile` + `fd.sync()` + `renameTo`) & xóa OCR cũ / thêm `rotationDegrees`+`lastModified()` vào Coil cache key khi xoay trang; vá bảo mật Keystore (bỏ hạ cấp `PassThroughSecretCipher`), khóa fail-closed mật khẩu xuất API trong `SettingsViewModel`, bọc `Request.Builder` trong `runCatching`, sửa đồng bộ `KEY_GEMINI_API_KEY`, loại trừ `files/documents/` & Room DB khỏi Android Auto Backup; xóa độ trễ 4 giây `showSnackbar` trước navigation, đẩy PBKDF2/CSV/IO khỏi Main thread, giữ trạng thái xoay màn hình, chuyển one-shot events sang `Channel(BUFFERED)`, gộp 1 collector TTS, sửa các lỗi UI nhỏ + thêm `@RequiresApi(P)` cho `ImageDecoder`. **Xác minh:** `testStandardDebugUnitTest` & `testFullDebugUnitTest` **247/247 pass**, `lintStandardDebug` **0 errors**, **6/6 Release APKs** (`standard`: `arm64-v8a` **3.59 MB**, `armeabi-v7a` **3.59 MB**, `universal` **3.61 MB**; `full`: `arm64-v8a` **10.15 MB**, `armeabi-v7a` **9.40 MB**, `universal` **29.57 MB**); `SmartScanE2EInstrumentedTest` trên AVD `SmartScan_API34` ghi nhận **0 FATAL EXCEPTION / 0 ANR** (**9/9 kịch bản hoàn tất assertion**, 8/9 xanh toàn phần, `incomingShare_...` pass đủ 6 bước nhưng `ActivityScenario.close()` teardown báo kẹt `RESUMED` sau `callActivityOnNewIntent` trên `singleTop`).
- [x] **Đợt 17 (`v2.2.0`):** **Cloud WorkManager Bền Vững, Tối Ưu Đĩa, Updater Chuẩn & Backup Schema v3 (P1)** — `Mutex` refresh OAuth token theo hãng + cập nhật snapshot token + TTL 15 phút `PendingOAuthSession` + chống trộn refresh token + không đóng băng BuildConfig Client ID + atomic `upsertCloudAccount`/`mutateCloudAccount`; sửa OneDrive redirect `://` (Microsoft Entra ID), xóa `android:pathPrefix` vô hiệu trong Manifest, tra thư mục theo path, phân trang `@odata.nextLink` (`$filter=folder ne null`) & Upload Session (`application/octet-stream`) kèm tên file server; Dropbox chunked `upload_session` (`>8 MB`), phân biệt `conflict/folder` vs `conflict/file`, escape ký tự điều khiển `< 0x20`/`>= 0x7F` & phân trang; Google Drive `'root' in parents`, phân trang `nextPageToken` & tự phục hồi 404 thư mục đã xóa (áp dụng cả OneDrive); chuyển hàng đợi upload sang **Android WorkManager (`work-runtime-ktx:2.10.5`, `CloudUploadWorker`)** + `filesDir/pending_uploads/`, tự hồi phục `STATUS_UPLOADING` & đồng bộ `Mutex`; khử nhân đôi file ảnh `originals/` vs `pages/` khi `ORIGINAL`, đồng bộ `PdfQualityPreset` mọi thao tác trang & `exportDocument` (`ORIGINAL_PDF`+`HIGH`), sửa `SafStorageConnector` mode `"rwt"` (fallback `"w"`+`truncate(0)`), hoàn thiện `PostScanSaveCoordinator` `AppOnly` (atomic replace `SEARCHABLE_PDF` & nén lại `ORIGINAL_PDF`); chuẩn hóa `AppUpdateChecker` (ABI regex boundary loại `"x86"` khớp `"x86_64"`, không chọn debug/cross-edition, hex SHA-256) & `AppUpdateDownloader` (hủy OkHttp Call, kiểm tra `contentLength`/`sizeBytes`, `Mutex`, nút Hủy tải & indeterminate bar, chỉ ghi `lastUpdateCheckMs` khi thành công); đồng bộ `AppIconManager.detectActiveIcon`, lưu DataStore trước khi đổi & API 33+ `setComponentEnabledSettings`; nâng cấp **Backup Schema v3** (tương thích ngược v1/v2, tùy chọn mã hóa mật khẩu **AES-256-GCM / PBKDF2WithHmacSHA256** cho `secrets.enc.json` & tùy chọn **Sao lưu đầy đủ Thư viện PDF/OCR** merge không ghi đè, đồng bộ `OnboardingResolver` + kiểm tra quyền SAF + `AppIconManager` + tránh ghi đè Gemini legacy key). **Xác minh:** `testStandardDebugUnitTest` & `testFullDebugUnitTest` **256/256 pass (42 suites)**, `lintStandardDebug` **0 errors** (71 warnings), **6/6 Release APKs** (`standard`: `arm64-v8a` **3.72 MB**, `armeabi-v7a` **3.72 MB**, `universal` **3.74 MB**; `full`: `arm64-v8a` **10.28 MB**, `armeabi-v7a` **9.53 MB**, `universal` **29.71 MB**).
- [x] **Đợt 18 (`v2.3.0`):** **Tìm Kiếm FTS4 Tiếng Việt, Chuẩn Hóa Đa AI + NLP Tiếng Việt & Bộ Công Cụ PDF Pro (P1/P2)** — Room Migration `v2 → v3` với bảng ảo **FTS4 (`unicode61` + `VietnameseSearchNormalizer` bỏ dấu/NFC)** + trigger `paragraphs_ad` + backfill Kotlin tìm tức thì không phân biệt hoa/thường & dấu tiếng Việt + lọc thư mục ngay trong SQL trước `LIMIT` + `observeOcrSearchTrigger`, thay `@Insert(REPLACE)` sang `@Upsert`, xử lý N+1 DAO & bulk queries + `@Transaction` `clearPageOcr` + bulk `UPDATE` `deletePageAndReindex`; chuẩn hóa đa AI Provider (`box_2d: List<Double>?` tự quy đổi `0..1`→`0..1000` cho GPT-4o/Claude/Qwen-VL/Pixtral, `finishReason` `SAFETY`/`RECITATION`/`PROHIBITED_CONTENT`/`MAX_TOKENS` & `stop_reason == "max_tokens"`, fallback HTTP `402` & `SerializationException`, `JsonNull` safe cast, retry bỏ `response_format` `400`/`422`, bỏ `temperature` cho `o1`/`o3`/`o4`/`gpt-5`, phân trang Anthropic `listModels`, OkHttp `enqueue` có hủy theo coroutine + `CancellationException` propagation & dùng chung 1 `OkHttpClient`, sửa rò rỉ key `customEndpoint` & hỗ trợ keyless custom TTS, fallback đặt tên text-only, `Base64.getMimeDecoder()`, dọn `GeminiOcrEngine`/legacy Gemini `SettingsViewModel`, cải thiện `AiConfigPortability` zeroing/validation); tinh chỉnh toàn diện NLP Tiếng Việt (`DocumentLanguageDetector` NFC + đủ 18 ký tự `ă/ơ/ư`, `TextNormalizer` giữ từ ghép tiếng Việt & tiền tố EN, `SentenceSplitter` viết tắt hành chính `TP.`/`TS.`/`Điều 1.`, `SmartTitleGenerator` không nhầm `Mã số`/`Số ĐT`/`Số TK`/`Số nhà`/`Số lượng` + hỗ trợ ngày ISO/EN + giữ dấu sau `Về việc`, `ReadingOrderSorter` band-based); sửa `BilingualPdfExporter` (ngắt trang đoạn dài >1 A4, không tiêu đề mồ côi, gộp dịch từng câu), `PlainTextExporter`, `SearchablePdfExporter` (binary search + không chồng chéo baseline) & `VocabCsvExporter` (chống CSV Formula Injection + ghi nguyên tử); bổ sung **Tách trang PDF (Split)**, **Chèn trang vào vị trí bất kỳ (Insert)** và **Chữ ký tay / Con dấu ngày (Signature & Date Stamp)**. **Xác minh:** `testStandardDebugUnitTest` & `testFullDebugUnitTest` **279/279 pass (42 suites)**, `lintStandardDebug` **0 errors** (74 warnings), schema `app/schemas/.../3.json` khớp từng ký tự, **6/6 Release APKs** (`standard`: `arm64-v8a` **3.80 MB**, `armeabi-v7a` **3.80 MB**, `universal` **3.82 MB**; `full`: `arm64-v8a` **10.36 MB**, `armeabi-v7a` **9.61 MB**, `universal` **29.78 MB**).
- [ ] **Đợt 19 (`v2.4.0`):** **StudyHub 2.0, TTS AudioFocus, Flashcard SM-2 & Kiểm Thử Toàn Diện `v2.4.0` (P2)** — sửa toàn diện `EnglishTtsManager` (dead guard tắt Shadowing pause, `@Volatile lastUtteranceId` + kiểm tra mã trả về `speak()`, `OnInitListener` generation guard), `AndroidWavAudioPlayer` thread-safety + **Android AudioFocus**, `AiVoiceTtsManager` cache key theo đúng `(providerId, model)` + unique `.tmp` + tự loại trừ eviction + chỉ bọc WAV cho raw PCM, sửa tốc độ hiển thị `ReadAlongCaptionBar`; `TranslationRepository` tự nâng cấp cache offline lên AI + `forceRefresh` tra từ + chống race xóa `explanationJson` + LRU pruning, sửa `MlKitTranslator` lifecycle race; Room Migration `v3 → v4` thêm `vocab.normalizedWord` (`UNIQUE` index loại bỏ full-scan O(N²)) + cột SM-2 (`easeFactor`, `intervalDays`, `lapses`), batch `@Transaction` nhập CSV & cải tiến `VocabCsvImporter`; `EnglishTextLessonImporter` phân trang theo chiều cao thực tế (không cắt chữ/lệch bbox) + `@Transaction` nguyên tử + **nhập bài học từ Share văn bản / URL bài báo**; nâng cấp Flashcard lên **SM-2 (Quên / Khó / Tốt / Dễ)** kèm lọc theo bài học & thống kê chuỗi ngày học; bổ sung bộ **ViewModel Unit Tests**, chạy toàn bộ Unit + Lint + AVD E2E + `apksigner` 6 Release APKs, viết `docs/TEST_REPORT_v2.4.0.md`, cập nhật `README.md` & phát hành tag `v2.4.0`.

---

## Kiến trúc gói mã nguồn (`com.smartscan.reader`)

```text
app/src/main/java/com/smartscan/reader/
├── SmartScanApp.kt              # Application & manual DI container
├── MainActivity.kt              # Single-activity Compose host + Navigation
├── data/
│   ├── local/
│   │   ├── AppDatabase.kt       # Room database
│   │   ├── entity/              # DocumentEntity, PageEntity, ParagraphEntity, SentenceEntity, TranslationCacheEntity, VocabEntity
│   │   ├── dao/                 # DocumentDao, OcrDao, TranslationDao, VocabDao
│   │   └── SettingsDataStore.kt # Preferences (Gemini API key, model, TTS speed, default filter/mode)
│   ├── remote/
│   │   └── GeminiClient.kt      # OkHttp REST client cho Gemini Vision OCR, Translate & Explain
│   └── repository/              # DocumentRepository, OcrRepository, TranslationRepository, VocabRepository
├── domain/
│   ├── scanner/                 # DocumentScannerHelper, ImageFilterProcessor, PdfBuilder, PdfImportHelper
│   ├── ai/                      # AiProviderModels, AiPrompts, AiServiceGateway, AiConfigPortability, AiDocumentNamingService (v1.5)
│   ├── cloud/                   # OAuthPkceHelper, SafStorageConnector, GoogleDrive/OneDrive/DropboxConnector, CloudUploadManager (v1.6)
│   ├── branding/                # AppIconOption, AppIconManager (v1.4)
│   ├── share/                   # IncomingShareHandler (v1.4)
│   ├── ocr/                     # MlKitOcrEngine, HybridOcrCoordinator, TextNormalizer, SentenceSplitter, DocumentLanguageDetector (v1.7)
│   ├── translate/               # MlKitTranslator, HybridTranslationService
│   ├── tts/                     # EnglishTtsManager, AiVoiceTtsManager (v1.2)
│   ├── update/                  # AppVersionComparator, AppUpdateChecker, AppUpdateDownloader (v1.1)
│   ├── backup/                  # BackupRestoreManager (v1.3)
│   └── export/                  # SearchablePdfExporter, BilingualPdfExporter, PlainTextExporter, VocabCsvExporter
└── ui/
    ├── theme/                   # Color, Type, Theme (Material 3)
    ├── navigation/              # AppNavGraph, Routes
    ├── library/                 # LibraryScreen, LibraryViewModel (Scan FAB, Import PDF, Search, Folders)
    ├── viewer/                  # DocumentDetailScreen (Switch PDF View / Interactive Overlay / Reader View)
    ├── reader/                  # ReaderPane, ParagraphCard, SentenceActionSheet (Copy, Translate, Explain, TTS, Save Word)
    ├── vocab/                   # VocabScreen (Flashcards, Review mode, Export CSV/Anki)
    └── settings/                # SettingsScreen (Gemini API Key, Offline Translation Model manager, TTS speed)
```

## Quy ước chung cho mọi Đợt

1. **Build & Test bắt buộc trước khi commit:**
   ```powershell
   # Tự chọn JDK 17 sẵn có trên máy (Android Studio JBR hoặc Local Android JDK 17)
   $env:JAVA_HOME = if (Test-Path "C:\Program Files\Android\Android Studio\jbr") {
       "C:\Program Files\Android\Android Studio\jbr"
   } else {
       "$env:LOCALAPPDATA\Android\jdk-17"
   }
   .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
   ```
   *(Lưu ý: Nếu `local.properties` đang trỏ `sdk.dir` của máy khác thì cập nhật tạm `sdk.dir` sang `$env:LOCALAPPDATA\Android\Sdk` trên máy hiện tại; tuyệt đối không commit `local.properties`.)*
2. **Bảo mật:** Không bao giờ commit API key, `local.properties`, hay keystore lên Git.
3. **Commit & Push:** Mỗi đợt hoàn thành phải cập nhật checkbox trong `PROJECT_PLAN.md`, tăng `versionName`/`versionCode` trong `app/build.gradle.kts`, commit rõ ràng và `git push origin main` (dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`).
4. **Bàn giao New Conversation:** Sau khi push thành công, tạo conversation cho Đợt tiếp theo bằng `ConversationService/CreateConversation` (nhớ truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`) theo đúng prompt trong `docs/PHASE_PROMPTS.md`.
