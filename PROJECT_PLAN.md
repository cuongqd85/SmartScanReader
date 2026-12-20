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
│   ├── ocr/                     # MlKitOcrEngine, HybridOcrCoordinator, TextNormalizer, SentenceSplitter
│   ├── translate/               # MlKitTranslator, HybridTranslationService
│   ├── tts/                     # EnglishTtsManager
│   └── export/                  # SearchablePdfExporter, BilingualPdfExporter, VocabCsvExporter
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
   $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
   .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
   ```
2. **Bảo mật:** Không bao giờ commit API key, `local.properties`, hay keystore lên Git.
3. **Commit & Push:** Mỗi đợt hoàn thành phải cập nhật checkbox trong `PROJECT_PLAN.md`, tăng `versionName`/`versionCode` trong `app/build.gradle.kts`, commit rõ ràng và `git push origin main`.
4. **Bàn giao New Conversation:** Sau khi push thành công, tạo conversation cho Đợt tiếp theo bằng `ConversationService/CreateConversation` theo đúng prompt trong `docs/PHASE_PROMPTS.md`.
