# SmartScan Reader

> **Designed & Crafted by Nguyen Hoang Cuong** *(Personal Edition)*

Ứng dụng Android cá nhân kết hợp **Document Scanner chất lượng cao (không quảng cáo, không watermark)** với **Trình đọc, Tóm tắt AI & Học tiếng Anh thông minh**.

---

## Tính năng chính (`v2.8.0`)

### 0. Kiến trúc Modular Siêu Nhẹ & Chế độ Scan-first + Add-on (`v1.8.0`–`v1.9.0`, `v2.8.0`)
- **2 biến thể (Product Flavors) trên cùng `applicationId` (`com.smartscan.reader`):**
  - **`Standard` (Siêu nhẹ — `arm64-v8a` 4.32 MB / `universal` 4.34 MB):** Dùng Google Play Services Unbundled ML Kit OCR (`play-services-mlkit-text-recognition:19.0.1`), nén DEFLATE `.so`, tài nguyên WebP, lọc `vi`/`en`, dịch qua AI Online (nhẹ hơn **86.5%** so với `v1.7.0` dù đã có trọn bộ Scan Pro, PDF 1-bit + AES-128, WebDAV & Biometric).
  - **`Full Offline` (`arm64-v8a` 10.88 MB / `armeabi-v7a` 10.13 MB / `universal` 30.30 MB):** Đầy đủ mọi tính năng bản `Standard` kèm thêm **Google ML Kit Translate Offline Anh – Việt**.
- **Chế độ "Scan là chính — Học Tiếng Anh là Add-on" (`v1.9.0`):**
  - Lần đầu cài mới hiện hộp thoại **`OnboardingModeDialog`** chọn nhanh: **Chỉ dùng Scan & Quản lý hồ sơ** (giao diện tối giản 2 tab `Thư viện | Cài đặt`) hoặc **Scan + Tiện ích Học Tiếng Anh** (3 tab `Thư viện | Học TA | Cài đặt`).
  - Người dùng nâng cấp từ `v1.0`–`v1.8` (đã có tài liệu/từ vựng) được tự động giữ nguyên chế độ đầy đủ.
  - Bật/tắt công tắc **Học Tiếng Anh** bất cứ lúc nào trong **Cài đặt → Tiện ích mở rộng (Add-ons)** (0 MB cài thêm).

### 0b. Trung tâm Học Tiếng Anh `StudyHub 2.0` & Flashcard SM-2 (`v2.0.0`, `v2.4.0`)
- **3 phân mục gọn gàng trên tab `Học TA`:**
  - **`Bài học`:** Tự lọc tài liệu trong thư mục `"Tiếng Anh"` / `"English"` hoặc tài liệu được `DocumentLanguageDetector` nhận diện là `EN`; kèm chip số trang & trạng thái (`Văn bản gốc`, `Đã OCR`, `Chưa OCR`).
  - **`Từ vựng`:** Tìm kiếm, **lọc theo bài học/tài liệu nguồn**, nghe phát âm TTS, thêm từ thủ công, xuất CSV/Anki **và nhập danh sách từ vựng `.csv` / `.tsv`** (`VocabCsvImporter` hỗ trợ UTF-8 BOM, dấu phẩy/chấm phẩy `;`, khoảng trắng trước `"..."`, kiểm tra định dạng IPA, batch `@Transaction` chống trùng bằng chỉ mục `UNIQUE normalizedWord`).
  - **`Flashcard` (SM-2 Spaced Repetition — `v2.4.0`):** Thẻ lật 3D với **4 mức đánh giá SM-2** (**Quên** / **Khó** / **Tốt** / **Dễ**) hiển thị sẵn khoảng thời gian ôn kế tiếp (`10 phút` / `1 ngày` / `3 ngày` / `6 ngày`...), chặn nhấn đúp, hàng đợi đến hạn động & **thẻ tóm tắt tiến độ học tập** (**Đến hạn**, **Đã thuộc**, **Chuỗi ôn / Streak** lưu trong `SettingsDataStore`).
- **Nút `+ Thêm bài học` (`AddEnglishLessonSheet`) với 5 nguồn nhập:**
  1. **Tải file PDF / Ảnh bài đọc** (thống nhất tùy chọn Smart Naming, Auto-OCR & `PostScanSaveSheet`).
  2. **Quét trang sách tiếng Anh** (mở ML Kit Document Scanner → lưu thẳng vào `"Tiếng Anh"` kèm Smart Naming / `PostScanSaveSheet`).
  3. **Tải file văn bản (`.txt` / `.md`)** — `EnglishTextLessonImporter` phân trang theo chiều cao/dòng/khoảng cách đoạn thực tế (không cắt chữ hay lệch bbox với thơ/hội thoại), bọc lưu nguyên tử trong 1 `@Transaction`, vẽ trang sắc nét (`Canvas` + `StaticLayout`), lưu `OcrSource.TEXT_IMPORT` và **mở thẳng Reader học ngay không cần OCR**.
  4. **Dán đoạn văn tiếng Anh** (`PasteEnglishTextDialog`) — tạo bài học tức thì và mở thẳng Reader, dùng được ngay Overlay & Read-Along.
  5. **Nhập từ URL bài báo tiếng Anh (`v2.4.0` — `WebArticleLessonImporter`):** Tải HTML qua `OkHttpClient` dùng chung (giới hạn 2 MB), trích xuất tiêu đề + nội dung bài viết sạch (ưu tiên `<article>`/`<main>`, loại bỏ script/nav/header/footer/aside), tạo bài học tức thì và mở thẳng Reader.
- **TTS, Shadowing, AI Voice & AudioFocus (`v2.4.0`):**
  - `EnglishTtsManager` tích hợp **Android AudioFocus** (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, API 26+) cho cả Device TTS và AI Voice, guard vòng đời `OnInitListener` (`initGeneration`), `@Volatile lastUtteranceId` gán trước `speak()` kèm kiểm tra `TextToSpeech.ERROR`, và sửa triệt để tắt lặp Shadowing khi đang nghỉ.
  - `AiVoiceTtsManager` khóa luồng an toàn cho `AndroidWavAudioPlayer`, cache key tách theo `(providerId, providerType, effectiveAudioModel)`, file `.tmp` duy nhất có dọn lỗi, tự loại trừ `targetFile` khỏi LRU eviction, và chỉ bọc header WAV cho raw PCM (không hỏng OGG/MP3/AAC/Opus).
  - `ReadAlongCaptionBar` hiển thị đúng tốc độ thực (`0.6x` / `0.75x` / `1.0x` / `1.25x`).
- **Dịch thuật thông minh & Room v4 (`v2.4.0`):**
  - `TranslationRepository` tự nâng cấp bản dịch cache `MLKIT_OFFLINE` khi đã cấu hình AI Online (fallback cache nếu mạng lỗi), thêm `forceRefresh` khi tra từ, giữ đúng tên hãng AI trong `explainSentence`, cập nhật từng phần trong `@Transaction` không bao giờ ghi đè `explanationJson`, cắt tỉa cache LRU (tối đa 5.000 dòng).
  - `MlKitTranslator` (`full`) khóa vòng đời bằng `Mutex`, đóng/xóa translator khi `deleteModel()`, rethrow `CancellationException`.
  - Room Migration `v3 → v4`: thêm `vocab.normalizedWord` (`UNIQUE` index kèm dedup dữ liệu cũ an toàn) và cột SM-2 (`easeFactor`, `intervalDays`, `lapses`).

### 1. Scan Pro 300 DPI, Crop 4 Góc Phối Cảnh, Lõi PDF Nén Sâu & Chú Thích Không Phá Hủy (`v1.4.0`–`v2.8.0`)
- **ML Kit Document Scanner API & Chuẩn Scan Pro 300 DPI (`v2.5.0`):**
  - Tự bắt 4 góc, khử bóng đổ/lóa sáng; đồng bộ trần lọc ảnh chuẩn in **300 DPI (`2480 px`)** theo `PdfQualityPreset`.
  - **`PageFilter.SHARP_TEXT` ("Sắc nét văn bản"):** Unsharp Mask (USM) thuần Kotlin chống double-enhancement trên nền giấy sạch + Auto-Deskew `±6°` + nút giữ-để-so-sánh **Trước / Sau**.
  - **`PageFilter.BW_DOCUMENT` (Trắng Đen Lossless PNG):** Lưu `.png` không mất nét có làm mượt biên 4 mức xám, triệt tiêu hoàn toàn nhiễu viền JPEG quanh chữ in nhỏ.
  - **Chỉnh tay Độ sáng / Tương phản / Ngưỡng sắc nét (`PageImageAdjustmentsPanel`):** Xem trước trực tiếp < 60 ms và bảo toàn ảnh gốc khi xoay/lọc lại.
- **Crop 4 Góc Phối Cảnh, Ghép CCCD 2 Mặt & Tách Đôi Trang Sách (`v2.6.0`):**
  - **`PerspectiveCropEngine` & `PerspectiveCropDialog` (0 KB dependency):** Tự dò khung tài liệu (Sobel 320 px), kéo 4 điểm góc + 4 trung điểm cạnh kèm **kính lúp phóng đại 2.5× (`Corner Loupe`)**, nắn phối cảnh 1 lần bằng `Matrix.setPolyToPoly` tích hợp cả trong Viewer, Incoming Share & Chèn ảnh.
  - **Quét & Ghép CCCD / Thẻ 2 mặt (`IdCardComposer` & `IdCardScanDialog`):** Chuẩn tỉ lệ **CR-80 (`85.6 × 53.98 mm`)** trên A4 dọc, đổi vị trí Trên/Dưới, chọn bộ lọc & Watermark bảo mật chéo.
  - **Tách đôi trang sách mở ngang (`BookSplitHelper` & `BookSplitDialog`):** Kéo đường gáy `0.25–0.75`, hỗ trợ chiều đọc Trái→Phải / Phải→Trái, cắt biên gáy (`gutterMargin`) & Auto-Deskew từng nửa.
- **Lõi Nén PDF Thuần Kotlin (`CompactPdfWriter`), Mật Khẩu AES-128 & Watermark (`v2.5.0`, `v2.7.0`):**
  - Ghi PDF 1.6 (ISO 32000-1) thuần Kotlin (**0 KB thư viện ngoài**): hỗ trợ **JPEG Passthrough (`/DCTDecode`)** không giải nén lại, và nén **1-bit `/FlateDecode` thực sự** cho trang `BW_DOCUMENT` (giảm 60–80% dung lượng file PDF).
  - **Đặt mật khẩu PDF mã hóa chuẩn AES-128 (`V=4, R=4, AESV2`)** ngay trong `ExportDocumentSheet` & `PostScanSaveSheet`.
  - **Tùy chọn trang & Watermark bảo mật:** Khổ giấy (`A4` / `Auto-fit` / `Letter`), lề trắng, đánh số trang, **Watermark Unicode chéo `-35°`** (`/SMask`).
  - **Xuất Ảnh JPG & Ảnh Dài Zalo (`ImageGalleryExporter`):** Lưu 1 trang/toàn bộ trang vào `Pictures/SmartScanReader` (`MediaStore`), hoặc ghép dọc tối đa 15 trang thành **1 Ảnh dài (`Long Image`)** an toàn bộ nhớ để gửi Zalo.
- **Lớp Chú Thích Không Phá Hủy & Searchable PDF Cấp Dòng (`v2.7.0` — Room v5):**
  - **Studio Chú Thích Đa Đối Tượng (`PageAnnotationStudioOverlay`):** Vẽ chữ ký tay, **chụp chữ ký từ giấy trắng tách nền trong suốt (`extractSignatureFromPaperPixels`)**, con dấu ngày, **Điền chữ (`TextBox`)**, **Bút nhớ (`HighlightRect`)**, và **Che bảo mật (`RedactBox`: Đen / Trắng / Khảm Mosaic)**.
  - Mọi chú thích lưu dạng JSON không phá hủy trong `pages.annotationsJson` — tự quy đổi tọa độ khi xoay 90° và không bao giờ mất khi đổi bộ lọc hay chỉnh sáng/tương phản.
  - **Searchable PDF nâng cấp tọa độ cấp dòng (`OcrLine` / `linesJson`)** giúp bôi đen/copy chữ trên PDF khớp từng dòng chính xác.
- **Lưới Quản Lý & Kéo-Thả Trang 3 Cột, Thùng Rác 30 Ngày & Khóa Sinh Trắc Học (`v2.8.0` — Room v6):**
  - **`ReorderPagesSheet` (Lưới 3 cột):** Kéo-thả trực tiếp thumbnail để đổi thứ tự (kèm nút hỗ trợ accessibility & chọn vị trí nhanh), và chế độ **Chọn nhiều trang** để **Xoay hàng loạt**, **Tách thành PDF mới**, hoặc **Xóa nhiều trang cùng lúc** (chặn xóa sạch trang cuối).
  - **Thùng rác 30 ngày (`Soft Delete` — Room v6):** Xóa tài liệu chuyển vào **Thùng rác** (giữ nguyên file đĩa, ẩn khỏi thư viện chính & FTS4), cho phép **Khôi phục**, **Xóa vĩnh viễn**, **Dọn sạch Thùng rác**, và tự động dọn tài liệu quá 30 ngày khi mở app.
  - **Khóa Ứng Dụng Sinh Trắc Học (`androidx.biometric:biometric`):** Bảo vệ bằng vân tay / khuôn mặt / PIN hệ thống, tùy chọn thời gian khóa (`Ngay lập tức` / `30s` / `1 phút` / `5 phút`) kèm `FLAG_SECURE` chống chụp màn hình/lộ nội dung trong Recent Apps.
- **Nhận ảnh / PDF / văn bản qua Share Intent & Thao tác hàng loạt Thư viện (`v1.4.0`–`v2.3.0`):**
  - Hỗ trợ `ACTION_SEND`, `ACTION_SEND_MULTIPLE`, `ACTION_VIEW` (ảnh `.heic`/`.heif`, PDF sniff `%PDF-`, đa PDF, `.txt`/`.md`/`text/plain` vào StudyHub), cảnh báo ảnh mờ (`ImageQualityAnalyzer`), thay thế/chèn/tách trang, xử lý song song `Semaphore(2)`, và thanh chọn nhiều trong Thư viện (**Đẩy Cloud**, **Chuyển thư mục**, **Gộp PDF**, **Chuyển vào Thùng rác**).

### 2. Kiến trúc Đa AI Provider mở, Bảo mật Keystore & NLP Tiếng Việt (`v1.5.0`, `v2.1.0`, `v2.3.0`)
- **8 nhóm AI Provider:** `Google Gemini`, `OpenRouter`, `OpenAI`, `Anthropic (Claude)`, `Groq`, `Mistral AI`, `DeepSeek`, và `Custom OpenAI-Compatible` (Ollama / Local Server).
- **Model động, Auto-Fallback & Chuẩn hóa đa hãng (`v2.3.0`):** Tải model động (kèm phân trang Anthropic), lọc theo **Vision / Text / Audio**, quy đổi `box_2d` `0..1`→`0..1000`, xử lý `finishReason` / `stop_reason`, retry bỏ `response_format` `400`/`422`, bỏ `temperature` cho `o1`/`o3`/`o4`/`gpt-5`, fallback HTTP `402`/`404`/`429`/`SerializationException`, hủy OkHttp theo coroutine & dùng chung 1 `OkHttpClient`.
- **Bảo mật Android Keystore (`AES-256-GCM` — `v2.1.0`):** Fail-closed (loại bỏ `PassThroughSecretCipher`), mã hóa toàn bộ API Key/OAuth Token, loại trừ `files/documents/` & Room DB khỏi Android Auto Backup, hỗ trợ **Import/Export bộ API** (tùy chọn mật khẩu **AES-256-GCM / PBKDF2WithHmacSHA256**).
- **AI Trích Xuất Bảng Biểu → Excel (`.csv`) & Quét Danh Thiếp → Danh Bạ (`v2.8.0` — `AiStructuredExtractors`):**
  - Tận dụng trực tiếp 8 AI Vision Providers sẵn có (**0 KB model offline**) ngay trong menu công cụ của `DocumentDetailScreen`:
  - **Trích bảng → `.csv`:** Xem trước dạng bảng trực quan trong BottomSheet, xuất file `.csv` có **UTF-8 BOM** (mở tiếng Việt chuẩn trên Excel / Google Sheets) và **chống CSV Formula Injection** (`=`, `+`, `-`, `@`, `\t`).
  - **Quét danh thiếp → Danh bạ:** Tự trích Họ tên, Công ty, Chức danh, SĐT, Email, Website, Địa chỉ cho chỉnh sửa nhanh → bấm **Lưu vào Danh bạ** (`ContactsContract.Intents.Insert.ACTION`, không cần quyền `WRITE_CONTACTS`) hoặc chia sẻ file **vCard `.vcf` chuẩn RFC 6350**.
- **Chuẩn hóa đặt tên thông minh `YYMMDD` & NLP Tiếng Việt (`v1.5.0`, `v2.3.0`):**
  - Văn bản hành chính: `261221_QD_125_Phe duyet du an` (tự lọc quốc hiệu/tiêu ngữ, không nhầm `Mã số`/`Số ĐT`/`Số TK`/`Số nhà`, hỗ trợ ngày ISO/EN & giữ dấu sau `Về việc`).
  - Hồ sơ phi văn bản (hóa đơn, bản vẽ, ảnh chụp): `261221_Hoa don dien luc thang 12` (AI tự tóm tắt khi có key).
  - Tinh chỉnh `DocumentLanguageDetector` (NFC + đủ `ă/ơ/ư`), `TextNormalizer`, `SentenceSplitter` (`TP.`/`TS.`/`Điều 1.`) và `ReadingOrderSorter` (band-based).

### 3. Hồ sơ Tiếng Việt, Học Tiếng Anh, FTS4 Tiếng Việt & Xuất nâng cao (`v0.2.0`–`v1.3.0`, `v1.7.0`, `v2.3.0`)
- **Tự nhận diện ngôn ngữ chính (`DocumentLanguageDetector` — `v1.7.0`):**
  - **Hồ sơ Tiếng Việt (`VI`):** Ưu tiên nút **Tóm tắt nhanh bằng AI** 1 chạm (lưu vào `documents.aiSummary`, hiển thị ngay đầu `Reader` & `Ảnh/PDF`, hỗ trợ Copy nhanh), **Copy trang**, và **Searchable PDF / Cloud**; vẫn giữ đầy đủ Dịch/Song ngữ khi cần.
  - **Hồ sơ Tiếng Anh (`EN`):** Giữ trọn trải nghiệm học tiếng Anh (**Dịch theo ngữ cảnh**, **Song ngữ Anh – Việt**, **Phân tích ngữ pháp/từ vựng**, **Read-Along nghe trực tiếp trên trang**, **Shadowing A–B Repeat**, **TTS Engine selector & Giọng đọc AI cache offline**, **Sổ tay Flashcard SM-2 & xuất/nhập CSV/Anki**) + thêm nút **Tóm tắt** tiện tra cứu.
- **Tìm kiếm toàn văn FTS4 Tiếng Việt (`v1.2.0`, `v2.3.0`):** Bảng ảo SQLite **FTS4 (`unicode61`)** kết hợp `VietnameseSearchNormalizer` bỏ dấu/NFC + lọc thư mục ngay trong SQL — tìm tức thì tên, nội dung OCR tiếng Việt không dấu lẫn tiếng Anh và nhảy thẳng tới đúng trang.
- **Interactive PDF Overlay & Xuất nâng cao (`v2.3.0`):** Xuất `PDF gốc`, `Searchable PDF` (binary search, chống chồng chéo baseline), `PDF Song ngữ Anh – Việt` (ngắt trang đoạn dài > 1 A4, không tiêu đề mồ côi), `.txt`, và `.csv` (chống CSV Formula Injection).

### 4. Đề xuất nơi lưu & Cloud WorkManager 2 lớp (`v1.6.0`, `v2.2.0`)
- **`PostScanSaveSheet`:** Sau khi Scan / Import / Share (bao gồm cả PDF/ảnh nhập từ `StudyHub`), cho phép sửa nhanh tên (kèm chip gợi ý từ AI), chọn thư mục trong App, định dạng xuất, mức nén PDF và đích lưu bổ sung.
- **Lớp 1 — SAF (`SafStorageConnector`):** Lưu thẳng vào thư mục máy đã chọn sẵn hoặc qua bộ chọn tệp (`ACTION_CREATE_DOCUMENT`, mode `"rwt"` an toàn) vào ứng dụng Google Drive / OneDrive / Dropbox trên máy mà **không cần cấu hình OAuth**.
- **Lớp 2 — OAuth 2.0 PKCE + WebDAV + WorkManager (`v2.2.0`, `v2.8.0`):**
  - `GoogleDriveConnector`, `OneDriveConnector` (redirect `://`, Upload Session, phân trang `@odata.nextLink`) & `DropboxConnector` (chunked upload `>8 MB`), `Mutex` refresh token theo hãng + TTL 15 phút `PendingOAuthSession`, hàng đợi tải lên nền bền vững qua **Android WorkManager (`CloudUploadWorker`)** + tự phục hồi 404 thư mục đã xóa.
  - **WebDAV (`WebDavConnector` — 0 KB dependency, `v2.8.0`):** Kết nối trực tiếp **Nextcloud, Synology NAS, Paperless-ngx, OwnCloud** qua `PROPFIND` / `MKCOL` / `PUT` trên `OkHttpClient` dùng chung; mật khẩu mã hóa bằng **Android Keystore (`AES-256-GCM`)**, tích hợp thẳng vào `CloudUploadWorker`, `PostScanSaveSheet` & `ExportDocumentSheet`.

### 5. Cá nhân hóa, Icon cá nhân & Sao lưu Schema v3 (`v1.3.0`–`v1.4.0`, `v1.7.0`, `v2.2.0`)
- **Bộ Icon cá nhân `MrC PDF Study #03` mặc định** + 4 mẫu chuyển đổi ngay trong Cài đặt (`Obsidian Crimson`, `Pearl Ruby`, `Emerald Champagne`, `Sapphire Scarlet`) hỗ trợ Adaptive Icon, Monochrome Themed Icon (Android 13+) & đồng bộ `setComponentEnabledSettings`.
- **Giao diện Sáng / Tối / Hệ thống** và **Giấy vàng Sepia (`#FBF4E4`)** cho Reader.
- **Credit `Nguyen Hoang Cuong`** & nhãn thời gian build theo giờ Việt Nam (`HH'h'mm, dd/MM/yy`).
- **Sao lưu & Khôi phục `.zip` (Schema v3 — `v2.2.0`):**
  - Tương thích ngược đọc được file backup **v1 / v2** cũ.
  - Sao lưu từ vựng Flashcard (kèm tham số SM-2 `easeFactor`, `intervalDays`, `lapses`), chuỗi ngày ôn tập, cache bản dịch, App Icon, cài đặt tự làm nét, quy tắc đặt tên `YYMMDD`, mức nén PDF, cấu hình AI Provider & thư mục đích Cloud/SAF.
  - Tùy chọn mã hóa mật khẩu **AES-256-GCM / PBKDF2WithHmacSHA256** (`secrets.enc.json`) và tùy chọn **Sao lưu đầy đủ Thư viện PDF/OCR** (merge không ghi đè).
  - Gắn metadata `author = "Nguyen Hoang Cuong"`.
- **Tự động cập nhật trong App (`v1.1.0`, `v2.2.0`):** Kiểm tra GitHub Releases chuẩn hóa ABI regex boundary, không chọn debug/cross-edition, hủy tải giữa chừng, xác minh `contentLength` & SHA-256 trước khi cài đè giữ nguyên dữ liệu.

---

## Hướng dẫn cấu hình nhanh Đa AI & Cloud

### Cấu hình AI Provider
1. Mở **Cài đặt** → **Nhà cung cấp AI (Đa API & Dự phòng)** → bấm **Thêm Provider**.
2. Chọn hãng (khuyên dùng cho người mới: **Google Gemini** hoặc **OpenRouter / Groq**).
3. Bấm **`? Hướng dẫn lấy Key`** để xem hướng dẫn 3–4 bước và mở thẳng trang tạo Key.
4. Dán API Key → bấm **Tải danh sách Model** để lấy danh sách model đang hoạt động và chọn model phù hợp (**Vision / Text / Audio**).
5. Có thể thêm nhiều hãng song song: khi hãng chính lỗi `404` / `429` hoặc mất quota, `AiServiceGateway` sẽ tự chuyển sang hãng dự phòng theo thứ tự ưu tiên.
6. Dùng nút **Xuất API / Nhập API** để chuyển cấu hình sang máy khác (khuyên đặt mật khẩu mã hóa **AES-256-GCM**).

### Cấu hình Lưu trữ ngoài & Cloud
- **Cách nhanh (không cần OAuth):** Mở **Cài đặt** → **Liên kết Cloud & Nơi lưu mặc định** → chọn **Thư mục lưu mặc định trên máy (SAF)**, hoặc chọn **Lưu qua bộ chọn tệp** sau khi quét để lưu trực tiếp vào app Drive / OneDrive / Dropbox đã cài trên điện thoại.
- **Cách trực tiếp (OAuth 2.0 PKCE):**
  - Bấm biểu tượng **`?`** trên từng thẻ **Google Drive / OneDrive / Dropbox** trong Cài đặt để xem hướng dẫn từng bước và Redirect URI (`com.smartscan.reader:/oauth2redirect/<provider>`).
  - Nhập Client ID trực tiếp trong app (BYOK) hoặc khai báo trong `local.properties` trước khi build:
    ```properties
    SMARTSCAN_GDRIVE_CLIENT_ID=<your-google-client-id>
    SMARTSCAN_ONEDRIVE_CLIENT_ID=<your-azure-client-id>
    SMARTSCAN_DROPBOX_CLIENT_ID=<your-dropbox-app-key>
    ```

---

## Yêu cầu môi trường build

- JDK 17+ (`Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), Gradle 9.1.0, AGP 9.0.1, Kotlin 2.3.20, `compileSdk = 36`, `minSdk = 26`.
- **Lưu ý Room `exportSchema = true`:** Chạy tuần tự Debug/Test rồi từng flavor Release (không chạy nhiều KSP task song song):
  ```powershell
  $env:JAVA_HOME = if (Test-Path "C:\Program Files\Android\Android Studio\jbr") {
      "C:\Program Files\Android\Android Studio\jbr"
  } else {
      "$env:LOCALAPPDATA\Android\jdk-17"
  }
  .\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest
  .\gradlew.bat :app:testFullDebugUnitTest
  .\gradlew.bat :app:lintStandardDebug
  .\gradlew.bat :app:assembleStandardRelease
  .\gradlew.bat :app:assembleFullRelease
  ```
- *Bảo mật:* Không bao giờ commit `local.properties`, keystore (`.jks`), API key hoặc OAuth token lên Git.

## Cài đặt & Cập nhật

- Tải APK từ mục [**Releases**](https://github.com/cuongqd85/SmartScanReader/releases):
  - **`app-standard-arm64-v8a-release.apk`** (**4.32 MB**) — khuyên dùng cho đa số máy Android 64-bit (dịch qua AI Online).
  - **`app-full-arm64-v8a-release.apk`** (**10.88 MB**) — bản đầy đủ kèm **Dịch Offline Anh – Việt (ML Kit)**.
  - Cả 2 bản dùng chung `applicationId` và cùng chữ ký keystore nên có thể cài đè qua lại giữ nguyên toàn bộ tài liệu & từ vựng.
- Từ `v1.1.0+`, mở **Cài đặt → Cập nhật ứng dụng → Kiểm tra cập nhật** để tải đúng bản `standard`/`full` + ABI và cài đè giữ nguyên dữ liệu.

## Lộ trình & Báo cáo kiểm thử

- Kế hoạch tổng thể 23 đợt (`v0.1.0` → `v2.8.0`): [PROJECT_PLAN.md](PROJECT_PLAN.md) & [docs/PHASE_PROMPTS.md](docs/PHASE_PROMPTS.md).
- Báo cáo kiểm thử mới nhất: [docs/TEST_REPORT_v2.8.0.md](docs/TEST_REPORT_v2.8.0.md) (trước đó: [docs/TEST_REPORT_v2.4.0.md](docs/TEST_REPORT_v2.4.0.md), [docs/TEST_REPORT_v2.0.0.md](docs/TEST_REPORT_v2.0.0.md), [docs/TEST_REPORT_v1.7.0.md](docs/TEST_REPORT_v1.7.0.md), [docs/TEST_REPORT_v1.3.0.md](docs/TEST_REPORT_v1.3.0.md), [docs/TEST_REPORT_v1.0.0.md](docs/TEST_REPORT_v1.0.0.md)).

---

© **Nguyen Hoang Cuong** — SmartScan Reader Personal Edition.
