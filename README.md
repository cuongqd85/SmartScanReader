# SmartScan Reader

> **Designed & Crafted by Nguyen Hoang Cuong** *(Personal Edition)*

Ứng dụng Android cá nhân kết hợp **Document Scanner chất lượng cao (không quảng cáo, không watermark)** với **Trình đọc, Tóm tắt AI & Học tiếng Anh thông minh**.

---

## Tính năng chính (`v2.0.0`)

### 0. Kiến trúc Modular Siêu Nhẹ & Chế độ Scan-first + Add-on (`v1.8.0`–`v1.9.0`)
- **2 biến thể (Product Flavors) trên cùng `applicationId` (`com.smartscan.reader`):**
  - **`Standard` (Siêu nhẹ — `arm64-v8a` 3.56 MB / `universal` 3.58 MB):** Dùng Google Play Services Unbundled ML Kit OCR (`play-services-mlkit-text-recognition:19.0.1`), nén DEFLATE `.so`, tài nguyên WebP, lọc `vi`/`en`, dịch qua AI Online (nhẹ hơn **88.8%** so với `v1.7.0`).
  - **`Full Offline` (`arm64-v8a` 10.12 MB / `armeabi-v7a` 9.37 MB / `universal` 29.54 MB):** Đầy đủ mọi tính năng bản `Standard` kèm thêm **Google ML Kit Translate Offline Anh – Việt**.
- **Chế độ "Scan là chính — Học Tiếng Anh là Add-on" (`v1.9.0`):**
  - Lần đầu cài mới hiện hộp thoại **`OnboardingModeDialog`** chọn nhanh: **Chỉ dùng Scan & Quản lý hồ sơ** (giao diện tối giản 2 tab `Thư viện | Cài đặt`) hoặc **Scan + Tiện ích Học Tiếng Anh** (3 tab `Thư viện | Học TA | Cài đặt`).
  - Người dùng nâng cấp từ `v1.0`–`v1.8` (đã có tài liệu/từ vựng) được tự động giữ nguyên chế độ đầy đủ.
  - Bật/tắt công tắc **Học Tiếng Anh** bất cứ lúc nào trong **Cài đặt → Tiện ích mở rộng (Add-ons)** (0 MB cài thêm).

### 0b. Trung tâm Học Tiếng Anh `StudyHub` (`v2.0.0`)
- **3 phân mục gọn gàng trên tab `Học TA`:**
  - **`Bài học`:** Tự lọc tài liệu trong thư mục `"Tiếng Anh"` / `"English"` hoặc tài liệu được `DocumentLanguageDetector` nhận diện là `EN`; kèm chip số trang & trạng thái (`Văn bản gốc`, `Đã OCR`, `Chưa OCR`).
  - **`Từ vựng`:** Tìm kiếm, nghe phát âm TTS, thêm từ thủ công, xuất CSV/Anki **và nhập danh sách từ vựng `.csv` / `.tsv`** (hỗ trợ UTF-8 BOM, chuỗi có dấu phẩy trong `"..."`, tự nhận diện header `word,meaning,ipa,context` / SmartScan header / 2 cột Anki-Quizlet, tự bỏ qua từ trùng không phân biệt hoa thường).
  - **`Flashcard`:** Thẻ lật 3D và ôn tập ngắt quãng.
- **Nút `+ Thêm bài học` (`AddEnglishLessonSheet`) với 4 nguồn nhập:**
  1. **Tải file PDF / Ảnh bài đọc** (lưu thẳng vào thư mục `"Tiếng Anh"`).
  2. **Quét trang sách tiếng Anh** (mở ML Kit Document Scanner → lưu thẳng vào `"Tiếng Anh"`).
  3. **Tải file văn bản (`.txt` / `.md`)** — `EnglishTextLessonImporter` tự chia trang (~1.800–2.200 ký tự/trang), vẽ trang đọc sắc nét (`Canvas` + `StaticLayout`), ghép `document.pdf`, lưu `ParagraphEntity` kèm `bbox` + `SentenceEntity` vào Room (`OcrSource.TEXT_IMPORT`) và **mở thẳng màn hình Reader học ngay không cần OCR**.
  4. **Dán đoạn văn tiếng Anh** (`PasteEnglishTextDialog`) — tạo bài học tức thì và mở thẳng Reader, dùng được ngay Overlay & Read-Along.

### 1. Scan tài liệu, Làm nét thông minh & Quản lý trang nâng cao (`v0.1.0`–`v1.4.0`, `v1.6.0`–`v1.7.0`)
- **ML Kit Document Scanner API:** Tự bắt 4 góc, căn chỉnh phối cảnh, khử bóng đổ và lóa sáng.
- **Bộ lọc `SHARP_TEXT` ("Sắc nét văn bản" — `v1.4.0`):** Unsharp Mask (USM) thuần Kotlin có ngưỡng chống nhiễu + khử bóng nhẹ + **Auto-Deskew** góc nghiêng nhỏ `±6°` + nút giữ-để-so-sánh **Trước / Sau**.
- **Cảnh báo ảnh kém nét (`ImageQualityAnalyzer` — `v1.4.0`):** Đo độ nét Laplacian + Sobel cục bộ (< 30 ms/trang), cảnh báo thiếu sáng/chói lóa/độ phân giải thấp kèm nút **Chụp lại / Thay thế 1 trang** (`replacePage`) hoặc **Tự làm nét**.
- **Nhận ảnh / PDF trực tiếp qua Share Intent (`v1.4.0`):** Hỗ trợ `ACTION_SEND`, `ACTION_SEND_MULTIPLE` và `ACTION_VIEW` (`application/pdf`) kèm màn hình xem trước/sắp xếp/xoay `IncomingShareSheet`.
- **Quản lý trang & Tối ưu dung lượng (`v1.3.0`, `v1.6.0`, `v1.7.0`):**
  - Sắp xếp lại thứ tự trang, tự nén Import PDF dạng JPEG 92%.
  - **Mức nén PDF (`PdfQualityPreset` — `v1.6.0`):** `Nhẹ` (max 1400 px), `Cân bằng` (max 1800 px), `Cao` (max 2480 px).
  - **Xử lý song song giới hạn 2 luồng (`Semaphore(2)` — `v1.7.0`):** Tăng tốc lọc ảnh/kiểm tra chất lượng/ghép trang nhiều trang mà không gây tràn bộ nhớ (OOM).
- **Thao tác hàng loạt trong Thư viện (`LibraryScreen` Multi-Select — `v1.7.0`):**
  - Nhấn giữ 1 tài liệu hoặc bấm nút **Chọn nhiều** để chọn nhiều tài liệu theo thứ tự.
  - Thanh thao tác nhanh: **Đẩy lên Cloud** | **Chuyển thư mục** | **Gộp thành 1 PDF mới** (`mergeDocuments`, giữ nguyên tài liệu gốc) | **Xóa hàng loạt**.

### 2. Kiến trúc Đa AI Provider mở, Mã hóa Keystore & Đặt tên `YYMMDD` (`v1.5.0`)
- **8 nhóm AI Provider:** `Google Gemini`, `OpenRouter`, `OpenAI`, `Anthropic (Claude)`, `Groq`, `Mistral AI`, `DeepSeek`, và `Custom OpenAI-Compatible` (Ollama / Local Server).
- **Model động & Auto-Fallback:** Tải danh sách model trực tiếp từ API (`GET /models`), lọc theo **Vision / Text / Audio**, cho phép gõ tự do Model ID và tự động chuyển sang provider dự phòng khi gặp lỗi `404` / `429` / mạng.
- **Bảo mật Android Keystore (`AES-256-GCM`):** Toàn bộ API Key và OAuth Token được mã hóa khi lưu trong DataStore và loại trừ khỏi Android Auto Backup.
- **Import / Export bộ API:** Xuất/nhập file `.json` hoặc chuỗi JSON, tùy chọn mã hóa bằng mật khẩu **AES-256-GCM (PBKDF2WithHmacSHA256)** kèm **Hướng dẫn lấy Key cho người mới**.
- **Chuẩn hóa đặt tên thông minh `YYMMDD`:**
  - Văn bản hành chính: `261221_QD_125_Phe duyet du an` (tự lọc quốc hiệu/tiêu ngữ, ưu tiên ngày ban hành trên văn bản).
  - Hồ sơ phi văn bản (hóa đơn, bản vẽ, ảnh chụp): `261221_Hoa don dien luc thang 12` (AI tự tóm tắt khi có key).

### 3. Hồ sơ Tiếng Việt, Học Tiếng Anh & Tóm tắt AI 1 chạm (`v0.2.0`–`v1.3.0`, `v1.7.0`)
- **Tự nhận diện ngôn ngữ chính (`DocumentLanguageDetector` — `v1.7.0`):**
  - **Hồ sơ Tiếng Việt (`VI`):** Ưu tiên nút **Tóm tắt nhanh bằng AI** 1 chạm (lưu vào `documents.aiSummary`, hiển thị ngay đầu `Reader` & `Ảnh/PDF`, hỗ trợ Copy nhanh), **Copy trang**, và **Searchable PDF / Cloud**; vẫn giữ đầy đủ Dịch/Song ngữ khi cần.
  - **Hồ sơ Tiếng Anh (`EN`):** Giữ trọn trải nghiệm học tiếng Anh (**Dịch theo ngữ cảnh**, **Song ngữ Anh – Việt**, **Phân tích ngữ pháp/từ vựng**, **Read-Along nghe trực tiếp trên trang**, **Shadowing A–B Repeat**, **TTS Engine selector & Giọng đọc AI cache offline**, **Sổ tay Flashcard & xuất CSV/Anki**) + thêm nút **Tóm tắt** tiện tra cứu.
- **Tìm kiếm toàn văn (Full-Text Search — `v1.2.0`):** Tìm cả tên/thư mục lẫn nội dung OCR & bản dịch, nhảy thẳng tới đúng trang.
- **Interactive PDF Overlay & Xuất nâng cao:** Xuất `PDF gốc`, `Searchable PDF`, `PDF Song ngữ Anh – Việt`, và `.txt`.

### 4. Đề xuất nơi lưu & Cloud 2 lớp (`v1.6.0`)
- **`PostScanSaveSheet`:** Sau khi Scan / Import / Share, cho phép sửa nhanh tên (kèm chip gợi ý từ AI), chọn thư mục trong App, định dạng xuất, mức nén PDF và đích lưu bổ sung.
- **Lớp 1 — SAF (`SafStorageConnector`):** Lưu thẳng vào thư mục máy đã chọn sẵn hoặc qua bộ chọn tệp (`ACTION_CREATE_DOCUMENT`) vào ứng dụng Google Drive / OneDrive / Dropbox trên máy mà **không cần cấu hình OAuth**.
- **Lớp 2 — OAuth 2.0 PKCE + REST API (`GoogleDriveConnector`, `OneDriveConnector`, `DropboxConnector`):** Liên kết tài khoản trực tiếp, chọn thư mục đích mặc định, hàng đợi tải lên nền tự thử lại khi có mạng và huy hiệu trạng thái đồng bộ trên từng thẻ tài liệu.

### 5. Cá nhân hóa, Icon cá nhân & Sao lưu Schema v2 (`v1.3.0`–`v1.4.0`, `v1.7.0`)
- **Bộ Icon cá nhân `MrC PDF Study #03` mặc định** + 4 mẫu chuyển đổi ngay trong Cài đặt (`Obsidian Crimson`, `Pearl Ruby`, `Emerald Champagne`, `Sapphire Scarlet`) hỗ trợ Adaptive Icon & Monochrome Themed Icon (Android 13+).
- **Giao diện Sáng / Tối / Hệ thống** và **Giấy vàng Sepia (`#FBF4E4`)** cho Reader.
- **Credit `Nguyen Hoang Cuong`** & nhãn thời gian build theo giờ Việt Nam (`HH'h'mm, dd/MM/yy`).
- **Sao lưu & Khôi phục `.zip` (Schema v2 — `v1.7.0`):**
  - Tương thích ngược đọc được file backup **v1** cũ.
  - Sao lưu từ vựng Flashcard, lịch ôn tập, cache bản dịch, App Icon, cài đặt tự làm nét, quy tắc đặt tên `YYMMDD`, mức nén PDF, danh sách cấu hình AI Provider & thư mục đích Cloud/SAF.
  - Gắn metadata `author = "Nguyen Hoang Cuong"`.
  - **Mặc định KHÔNG xuất API Key / OAuth Token** trừ khi người dùng bật tùy chọn nhạy cảm rõ ràng kèm cảnh báo.
- **Tự động cập nhật trong App (`v1.1.0`):** Kiểm tra GitHub Releases (giãn cách 12 giờ hoặc thủ công), tự chọn APK đúng ABI (`arm64-v8a` / `universal`), kiểm tra SHA-256 và cập nhật đè giữ nguyên dữ liệu.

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
  - **`app-standard-arm64-v8a-release.apk`** (**~3.6 MB**) — khuyên dùng cho đa số máy Android 64-bit (dịch qua AI Online).
  - **`app-full-arm64-v8a-release.apk`** (**~10.1 MB**) — bản đầy đủ kèm **Dịch Offline Anh – Việt (ML Kit)**.
  - Cả 2 bản dùng chung `applicationId` và cùng chữ ký keystore nên có thể cài đè qua lại giữ nguyên toàn bộ tài liệu & từ vựng.
- Từ `v1.1.0+`, mở **Cài đặt → Cập nhật ứng dụng → Kiểm tra cập nhật** để tải đúng bản `standard`/`full` + ABI và cài đè giữ nguyên dữ liệu.

## Lộ trình & Báo cáo kiểm thử

- Kế hoạch tổng thể 15 đợt (`v0.1.0` → `v2.0.0`): [PROJECT_PLAN.md](PROJECT_PLAN.md) & [docs/PHASE_PROMPTS.md](docs/PHASE_PROMPTS.md).
- Báo cáo kiểm thử mới nhất: [docs/TEST_REPORT_v2.0.0.md](docs/TEST_REPORT_v2.0.0.md) (trước đó: [docs/TEST_REPORT_v1.7.0.md](docs/TEST_REPORT_v1.7.0.md), [docs/TEST_REPORT_v1.3.0.md](docs/TEST_REPORT_v1.3.0.md), [docs/TEST_REPORT_v1.0.0.md](docs/TEST_REPORT_v1.0.0.md)).

---

© **Nguyen Hoang Cuong** — SmartScan Reader Personal Edition.
