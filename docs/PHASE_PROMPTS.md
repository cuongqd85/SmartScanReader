# Đặc Tả Triển Khai Từng Đợt (New Conversation Prompts)

Tài liệu này lưu prompt chuẩn cho từng đợt (Đợt 1 → Đợt 5) để các conversation nối tiếp nhau triển khai tự động mà không xung đột file.

---

## Hướng dẫn kích hoạt Đợt tiếp theo (dành cho Agent ở cuối mỗi Đợt)

Khi Đợt hiện tại đã pass `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest`, cập nhật `PROJECT_PLAN.md`, và `git push origin main` thành công, hãy gọi `ConversationService/CreateConversation` bằng PowerShell:

```powershell
$headers = @{
    "Content-Type" = "application/json"
    "Connect-Protocol-Version" = "1"
    "x-antigravity-csrf-token" = $env:ANTIGRAVITY_CSRF_TOKEN
}
$body = @{
    projectId = $env:ANTIGRAVITY_PROJECT_ID
    title = "<TIÊU ĐỀ ĐỢT TIẾP THEO>"
    model = "<MODEL_ID THEO MỤC ĐỢT TIẾP THEO, VD: gemini-4-neon-high / gemini-4-neon-xhigh / gemini-4-carbon-high / gemini-4-carbon-medium>"
    tags  = @("SmartScanReader", "phase-<N>")
    prompt = @(@{ text = "<NỘI DUNG PROMPT ĐỢT TIẾP THEO>" })
} | ConvertTo-Json -Depth 5 -Compress

Invoke-RestMethod -Method Post `
    -Uri "http://$($env:ANTIGRAVITY_LS_ADDRESS)/product.v1.ConversationService/CreateConversation" `
    -Headers $headers `
    -Body ([System.Text.Encoding]::UTF8.GetBytes($body))
```

---

## ĐỢT 1 (v0.1.0) — Core Scanner, Lọc ánh sáng, Tạo/Import PDF & Thư viện

- **Title:** `Đợt 1 (v0.1.0): SmartScan Reader — Core Scanner, PDF & Thư viện`
- **Tag:** `SmartScanReader`, `phase-1`
- **Prompt:**

> Bạn đang triển khai **Đợt 1 (v0.1.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md` và `docs/PHASE_PROMPTS.md` trước khi code.
>
> **Phạm vi Đợt 1:**
> 1. Thiết lập nền tảng kiến trúc: `SmartScanApp` (manual DI container), Material 3 Theme (Light/Dark tinh tế, sạch đẹp cho đọc tài liệu), Navigation Compose (`Library`, `DocumentDetail`, `Vocab`, `Settings` placeholder cho các màn hình đợt sau).
> 2. Thiết kế đầy đủ Room Database (`AppDatabase`) và DAO cho toàn bộ ứng dụng ngay từ đầu để các đợt sau không phải phá vỡ schema:
>    - `DocumentEntity` (id, title, pdfPath, coverImagePath, pageCount, sourceType [SCAN/IMPORT], folderName, createdAt, updatedAt)
>    - `PageEntity` (id, documentId, pageIndex, imagePath, ocrStatus, ocrSource [NONE/MLKIT/GEMINI], imageWidth, imageHeight)
>    - `ParagraphEntity` (id, pageId, orderIndex, text, translatedText, bboxLeft, bboxTop, bboxRight, bboxBottom)
>    - `SentenceEntity` (id, paragraphId, orderIndex, text, translatedText, explanationJson)
>    - `TranslationCacheEntity` (hashKey, sourceText, contextHash, translatedText, explanationJson, provider, updatedAt)
>    - `VocabEntity` (id, word, meaning, ipa, contextSentence, documentId, createdAt, reviewCount, nextReviewAt)
> 3. **Core Scanner (tốt hơn CamScanner):**
>    - Tích hợp **Google ML Kit Document Scanner API** (`GmsDocumentScanning` ở `SCANNER_MODE_FULL`, `RESULT_FORMAT_JPEG` + `RESULT_FORMAT_PDF`, cho phép chọn từ thư viện ảnh + quét nhiều trang + tự bắt 4 góc + lọc ánh sáng/khử lóa/xóa vết bẩn).
>    - Bổ sung bộ lọc hậu kỳ cục bộ (`ImageFilterProcessor.kt`) cho phép người dùng chuyển đổi lại từng trang sau khi scan nếu muốn: **Gốc (Original)**, **Máy Scan Màu (Magic Color - khử bóng/tăng tương phản)**, **Trắng Đen Sắc Nét (B&W Document)**, **Thang Xám (Grayscale)**, xoay 90 độ, rồi tái tạo file PDF bằng Android `PdfDocument`.
> 4. **Import PDF có sẵn:**
>    - Dùng SAF (`ActivityResultContracts.OpenDocument` với `application/pdf`), copy file PDF vào thư mục nội bộ `files/documents/<docId>/document.pdf`, dùng `PdfRenderer` render từng trang ra ảnh PNG lưu vào `pages/` và tạo bản ghi `DocumentEntity` + `PageEntity` trong Room.
> 5. **Thư viện tài liệu (`LibraryScreen`) & Trình xem PDF (`DocumentDetailScreen`):**
>    - Danh sách tài liệu dạng lưới/danh sách đẹp mắt kèm ảnh bìa, số trang, ngày tạo, tìm kiếm theo tên, đổi tên, phân thư mục, xóa, chia sẻ file PDF (`FileProvider` + Intent Share).
>    - Trình xem tài liệu hiển thị danh sách trang zoomable, chuyển đổi bộ lọc màu cho từng trang, xoay/xóa/thêm trang, và tạo lại PDF.
> 6. Viết Unit Tests cho `ImageFilterProcessor`, `PdfBuilder`, và `DocumentRepository`.
> 7. Xác minh build & unit tests:
>    ```powershell
>    $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
>    .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
>    ```
> 8. Cập nhật `PROJECT_PLAN.md` (đánh dấu xong Đợt 1), đảm bảo `versionCode = 1`, `versionName = "0.1.0"`, commit & `git push origin main`.
> 9. **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 2** bằng `ConversationService/CreateConversation` theo đúng hướng dẫn và prompt Đợt 2 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 2 (v0.2.0) — Hybrid OCR, Tách Khổ/Câu Thông Minh & Reader Copy

- **Title:** `Đợt 2 (v0.2.0): SmartScan Reader — Hybrid OCR, Tách Khổ/Câu & Reader Copy`
- **Tag:** `SmartScanReader`, `phase-2`
- **Prompt:**

> Bạn đang triển khai **Đợt 2 (v0.2.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và kiểm tra code hiện có từ Đợt 1 trước khi bắt đầu.
>
> **Phạm vi Đợt 2:**
> 1. **SettingsDataStore (DataStore Preferences):**
>    - Lưu cấu hình Gemini API Key (BYOK), Gemini model mặc định (`gemini-2.5-flash`), chế độ OCR mặc định (`MLKIT_OFFLINE` / `GEMINI_PRO`), tốc độ TTS, cỡ chữ Reader.
>    - Màn hình `SettingsScreen` cơ bản cho phép nhập/kiểm tra Gemini API Key và chọn chế độ OCR.
> 2. **Engine OCR 2 tầng (`domain/ocr/`):**
>    - `MlKitOcrEngine`: Chạy **Google ML Kit Text Recognition v2** hoàn toàn offline trên ảnh trang, trích xuất từng `TextBlock` kèm bounding box chuẩn hóa (tỉ lệ `0f..1f` so với kích thước ảnh) và sắp xếp thứ tự đọc thông minh (hỗ trợ phát hiện bố cục 2 cột đơn giản bằng heuristic tọa độ X/Y).
>    - `GeminiClient` + `GeminiOcrEngine`: Khi người dùng chọn "AI OCR Pro" (và có API key), gửi ảnh JPEG nén tối ưu tới Gemini API (`generateContent` với structured JSON output) để trích xuất chính xác danh sách đoạn văn (`paragraphs`) theo đúng thứ tự đọc (xử lý sách 2 cột, tiêu đề, chữ mờ, tiếng Việt có dấu).
> 3. **Bộ chuẩn hóa văn bản & Tách Khổ/Câu (`TextNormalizer.kt`, `SentenceSplitter.kt`):**
>    - Nối các từ bị gạch nối cuối dòng (`exam-\nple` → `example`), dọn khoảng trắng thừa, nối các dòng trong cùng 1 khổ văn (tránh ngắt dòng giả do chiều rộng cột giấy).
>    - Tách mỗi khổ thành danh sách câu (`SentenceEntity`) chuẩn tiếng Anh: xử lý đúng các viết tắt (`Mr.`, `Mrs.`, `Ms.`, `Dr.`, `Prof.`, `e.g.`, `i.e.`, `etc.`, `vs.`, `U.S.`, `U.K.`, `No.`, `Fig.`), số thập phân (`3.14`), dấu ba chấm (`...`), và câu kết thúc bằng dấu ngoặc kép (`."`, `?"`, `!"`).
> 4. **OcrRepository & Lưu kết quả vào Room:**
>    - Cho phép chạy OCR 1 trang hoặc OCR toàn bộ tài liệu (kèm thanh tiến trình, chạy nền bằng Coroutines).
>    - Cho phép người dùng **chỉnh sửa lại text OCR** của một khổ nếu cần.
> 5. **Giao diện Reader trong `DocumentDetailScreen`:**
>    - Thêm thanh chuyển chế độ (SegmentedButton / Tab): **Ảnh/PDF** | **Reader (Văn bản)**.
>    - Trong chế độ **Reader**:
>      - Hiển thị văn bản sạch theo từng trang → từng khổ (Card rõ ràng, font đọc sách dễ nhìn, chỉnh cỡ chữ A-/A+).
>      - Cho phép **Copy toàn trang**, **Copy từng khổ** (1 chạm vào nút Copy trên mỗi khổ), và **chạm vào từng câu** để chọn/highlight câu đó với thanh hành động nhanh (**Copy câu** — nút Dịch/Nghe/Lưu từ sẽ hoàn thiện ở Đợt 3).
> 6. Viết Unit Tests toàn diện cho `TextNormalizer`, `SentenceSplitter` (ít nhất 12 test cases bao gồm các trường hợp ngoại lệ viết tắt/số/ngoặc kép/2 cột), và `OcrRepository`.
> 7. Xác minh build & unit tests:
>    ```powershell
>    $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
>    .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
>    ```
> 8. Cập nhật `PROJECT_PLAN.md` (đánh dấu xong Đợt 2), tăng `versionCode = 2`, `versionName = "0.2.0"`, commit & `git push origin main`.
> 9. **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 3** bằng `ConversationService/CreateConversation` theo đúng hướng dẫn và prompt Đợt 3 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 3 (v0.3.0) — Dịch Từng Câu/Khổ, Giải Thích Tiếng Anh, TTS & Sổ Tay Từ Vựng

- **Title:** `Đợt 3 (v0.3.0): SmartScan Reader — Dịch Câu/Khổ, Giải Thích Ngữ Pháp, TTS & Flashcard`
- **Tag:** `SmartScanReader`, `phase-3`
- **Prompt:**

> Bạn đang triển khai **Đợt 3 (v0.3.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và rà soát code Đợt 1–2 trước khi bắt đầu.
>
> **Phạm vi Đợt 3:**
> 1. **Dịch 2 tầng + Cache Room (`domain/translate/` & `TranslationRepository`):**
>    - **Tầng 1 – Cache SQLite (`TranslationCacheEntity`):** Kiểm tra hash `(sourceText + contextHash)` trước khi gọi mạng/model — đã dịch rồi trả về ngay lập tức.
>    - **Tầng 2 – Online AI (Gemini Flash):** Khi có Gemini API Key & có mạng:
>      - `translateSentence(sentence, paragraphContext)`: Dịch câu sát nghĩa theo đúng ngữ cảnh của cả khổ.
>      - `translateParagraph(paragraph)`: Dịch mượt cả khổ văn Anh → Việt.
>      - `explainSentenceForLearner(sentence, paragraphContext)`: Trả về JSON gồm: bản dịch tự nhiên, phân tích cấu trúc ngữ pháp ngắn gọn, danh sách 2–5 từ/cụm từ quan trọng (kèm loại từ, IPA, nghĩa trong ngữ cảnh này).
>      - `lookupWordInContext(word, sentence)`: Tra nghĩa 1 từ/cụm từ trong đúng câu gốc.
>    - **Tầng 3 – Offline Fallback (`MlKitTranslator`):** Dùng **Google ML Kit On-Device Translation** (`ENGLISH → VIETNAMESE`) khi không có API key hoặc mất mạng. Thêm quản lý tải/xóa gói dịch offline trong `SettingsScreen` kèm hiển thị trạng thái đã tải hay chưa.
> 2. **Tích hợp học tiếng Anh vào `ReaderPane`:**
>    - **Chế độ Song ngữ (Bilingual Mode):** Nút bật/tắt hiển thị bản dịch tiếng Việt xen kẽ ngay dưới từng khổ (có nút "Dịch cả khổ" trên từng khổ và "Dịch cả trang").
>    - **Sentence Action BottomSheet (khi chạm vào 1 câu):**
>      - Hiển thị câu tiếng Anh (cho phép chạm trực tiếp từng từ để tra nghĩa nhanh + nút Lưu từ).
>      - Hiển thị bản dịch tiếng Việt theo ngữ cảnh (có nút Copy câu gốc / Copy bản dịch / Copy song ngữ).
>      - Nút **Phân tích ngữ pháp & từ vựng** (hiển thị đẹp theo thẻ gọn gàng, mỗi từ có nút `+ Lưu`).
>      - Nút **Nghe phát âm (TTS)** đọc câu đó (có thể lặp lại chậm 0.75x).
> 3. **Trình đọc phát âm (`EnglishTtsManager`):**
>    - Dùng Android `TextToSpeech` (Locale US/UK), hỗ trợ đọc 1 câu, đọc cả khổ (highlight câu đang đọc), chỉnh tốc độ 0.6x / 0.75x / 1.0x / 1.25x, dừng gọn khi rời màn hình.
> 4. **Sổ tay Từ vựng & Flashcard (`VocabScreen`):**
>    - Xem danh sách từ đã lưu kèm phiên âm IPA, nghĩa, câu ví dụ trích từ tài liệu, nút nghe phát âm TTS.
>    - Chế độ **Ôn tập Flashcard** (lật thẻ 2 mặt: mặt trước Từ + Câu ví dụ, mặt sau Nghĩa + IPA; nút "Nhớ rồi" / "Ôn lại" cập nhật lịch ôn đơn giản).
>    - Nút **Xuất CSV / Anki** chia sẻ file `.csv` (UTF-8 BOM) qua `FileProvider`.
> 5. Viết Unit Tests cho `TranslationRepository` (test cache hit/miss, fallback logic), parsing JSON từ Gemini explain, và `VocabCsvExporter`.
> 6. Xác minh build & unit tests:
>    ```powershell
>    $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
>    .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
>    ```
> 7. Cập nhật `PROJECT_PLAN.md` (đánh dấu xong Đợt 3), tăng `versionCode = 3`, `versionName = "0.3.0"`, commit & `git push origin main`.
> 8. **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 4** bằng `ConversationService/CreateConversation` theo đúng hướng dẫn và prompt Đợt 4 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 4 (v0.4.0) — Interactive PDF Overlay, Xuất Searchable/Song Ngữ PDF & Hoàn Thiện UI

- **Title:** `Đợt 4 (v0.4.0): SmartScan Reader — Interactive PDF Overlay, Export PDF & Hoàn thiện UI`
- **Tag:** `SmartScanReader`, `phase-4`
- **Prompt:**

> Bạn đang triển khai **Đợt 4 (v0.4.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và rà soát code Đợt 1–3 trước khi bắt đầu.
>
> **Phạm vi Đợt 4:**
> 1. **Interactive PDF Overlay (chạm trực tiếp trên ảnh/trang PDF để dịch & copy):**
>    - Trong tab **Ảnh/PDF** của `DocumentDetailScreen`, khi trang đã có kết quả OCR kèm bounding box, thêm nút bật/tắt **Chế độ Tương tác (Overlay)**.
>    - Vẽ các vùng chọn bán trong suốt nhẹ nhàng đúng tọa độ từng khổ (`ParagraphEntity`) lên trên trang ảnh (đồng bộ chuẩn khi zoom/pan hoặc scale fit-width).
>    - Chạm vào bất kỳ khổ nào ngay trên trang ảnh → mở BottomSheet hiển thị text gốc (cho chọn từng câu), bản dịch tiếng Việt, nút Copy, Nghe TTS, và Phân tích câu!
> 2. **Xuất file nâng cao (`domain/export/`):**
>    - **Xuất Searchable PDF (`SearchablePdfExporter`):** Tạo file PDF chứa ảnh trang scan sắc nét kèm lớp text ẩn (alpha = 0) đúng vị trí bounding box để người dùng mở bằng bất kỳ app PDF nào khác vẫn tìm kiếm và bôi đen copy chữ được.
>    - **Xuất PDF Song ngữ Anh – Việt (`BilingualPdfExporter`):** Tạo file PDF trình bày sạch đẹp (hỗ trợ đầy đủ font tiếng Việt UTF-8), mỗi khổ tiếng Anh đi kèm ngay bên dưới là khung dịch tiếng Việt — cực tiện để in ra hoặc gửi sang máy tính học.
>    - Tích hợp nút **Xuất / Chia sẻ** trong `DocumentDetailScreen` (chọn: PDF gốc / Searchable PDF / PDF Song ngữ / File Text `.txt`).
> 3. **Hoàn thiện Settings & Polish UI/UX:**
>    - Hoàn thiện `SettingsScreen`: Kiểm tra kết nối Gemini API Key (nút Test Key), tải/xóa gói dịch offline Anh–Việt, chọn chế độ màu lọc mặc định, tốc độ TTS mặc định, cỡ chữ Reader, thông tin dung lượng lưu trữ & dọn cache.
>    - Bổ sung **Dữ liệu mẫu thử nhanh (Sample English Document)** có thể tạo bằng 1 nút trong `LibraryScreen` (hoặc trang Settings) để dễ kiểm thử trên máy ảo Android không có camera vật lý (tạo sẵn ảnh trang tài liệu tiếng Anh sắc nét có nhiều khổ/câu bằng Android Canvas + lưu thành PDF mẫu!).
>    - Kiểm tra kỹ Edge-to-edge padding, Dark Mode, trạng thái loading/empty/error thân thiện bằng tiếng Việt.
> 4. Viết Unit Tests cho `SearchablePdfExporter`, `BilingualPdfExporter`, và tính toán tọa độ Overlay.
> 5. Xác minh build & unit tests:
>    ```powershell
>    $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
>    .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
>    ```
> 6. Cập nhật `PROJECT_PLAN.md` (đánh dấu xong Đợt 4), tăng `versionCode = 4`, `versionName = "0.4.0"`, commit & `git push origin main`.
> 7. **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 5** bằng `ConversationService/CreateConversation` theo đúng hướng dẫn và prompt Đợt 5 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 5 (v1.0.0) — Chạy Máy Ảo Android (AVD), Kiểm Thử Thực Tế E2E & Release v1.0.0

- **Title:** `Đợt 5 (v1.0.0): SmartScan Reader — Kiểm thử máy ảo Android & Release GitHub v1.0.0`
- **Tag:** `SmartScanReader`, `phase-5`
- **Prompt:**

> Bạn đang triển khai **Đợt 5 (v1.0.0)** — giai đoạn kiểm thử thực tế trên máy ảo Android và phát hành của dự án **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` trước khi bắt đầu.
>
> **Phạm vi Đợt 5:**
> 1. **Kiểm tra & khởi động máy ảo Android (AVD):**
>    - Kiểm tra danh sách AVD hiện có trong `C:\Users\cuong\AppData\Local\Android\Sdk` (như `SmartScan_API34`). Nếu chưa có AVD nào, tự động cài thành phần SDK còn thiếu (`cmdline-tools`, `emulator`, system-image phù hợp `x86_64`) và tạo AVD (RAM hợp lý ~2048MB phù hợp máy 8GB RAM).
>    - Khởi động máy ảo (dùng `-gpu swiftshader_indirect` hoặc `auto` nếu cần, kiểm tra `adb devices` cho đến khi `sys.boot_completed=1`).
> 2. **Build, Cài đặt & Kiểm thử thực tế End-to-End trên máy ảo:**
>    - Chạy toàn bộ unit tests: `.\gradlew.bat :app:testDebugUnitTest`.
>    - Build APK debug và cài lên máy ảo: `.\gradlew.bat :app:installDebug`.
>    - Mở app bằng `adb shell am start -n com.smartscan.reader/.MainActivity`, kiểm tra `adb logcat` đảm bảo **0 crash / 0 ANR / 0 FATAL EXCEPTION**.
>    - Thực thi kịch bản kiểm thử thực tế (qua Compose UI Instrumented Tests `connectedDebugAndroidTest` và/hoặc tương tác `adb` + chụp ảnh màn hình bằng `adb exec-out screencap -p`):
>      1. Mở LibraryScreen → tạo tài liệu tiếng Anh mẫu (Sample Document) & test Import PDF.
>      2. Kiểm tra chế độ lọc màu trang scan (Original / Magic Color / B&W) và xuất PDF.
>      3. Chạy **OCR offline (ML Kit)** trên tài liệu mẫu → kiểm tra tách đúng khổ & câu.
>      4. Chuyển sang **Reader**, thử chọn/copy câu & khổ, mở BottomSheet dịch câu, kiểm tra TTS & lưu 1 từ vào Sổ tay từ vựng (`VocabScreen`).
>      5. Kiểm tra **Interactive PDF Overlay** và xuất **Searchable PDF / Bilingual PDF**.
>    - Nếu phát hiện bất kỳ lỗi UI, crash, hay bug logic nào khi chạy thật → **sửa triệt để**, build lại và verify lại trên máy ảo cho đến khi xanh 100%.
>    - Đóng máy ảo gọn gàng sau khi hoàn tất kiểm thử (trừ khi cần giữ) và xóa ảnh chụp tạm ngoài repo (hoặc lưu báo cáo test vào `docs/TEST_REPORT_v1.0.0.md`).
> 3. **Đóng gói & Phát hành GitHub v1.0.0:**
>    - Build cả `assembleDebug` và `assembleRelease` (kiểm tra ProGuard/R8 không làm gãy Kotlinx Serialization / ML Kit / Room).
>    - Cập nhật `PROJECT_PLAN.md` (đánh dấu hoàn thành 100%), cập nhật `README.md` (thêm hướng dẫn cài đặt & sử dụng ngắn gọn), nâng `versionCode = 5`, `versionName = "1.0.0"`.
>    - Commit & `git push origin main`, tạo git tag `v1.0.0`, push tag và tạo **GitHub Release `v1.0.0`** kèm file APK bằng `gh release create`!
>    - Báo cáo tóm tắt kết quả kiểm thử thực tế, link repo GitHub và link Release cho người dùng.

---

## ĐỢT 6 (v1.1.0) — Sửa TTS & Gemini Model Động, Đặt Tên Thông Minh, Học Trực Tiếp Trên Trang & In-App Update

- **Title:** `Đợt 6 (v1.1.0): SmartScan Reader — Sửa TTS, Gemini Model Động, Read-Along & In-App Update`
- **Tag:** `SmartScanReader`, `phase-6`
- **Prompt:**

> Bạn đang triển khai **Đợt 6 (v1.1.0)** — chặng nâng cấp đầu tiên từ phản hồi sử dụng thực tế trên thiết bị thật (Xiaomi 15 Pro) của dự án **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và kiểm tra code hiện có từ `v1.0.0` trước khi bắt đầu.
>
> **Phạm vi Đợt 6 (`v1.1.0`, `versionCode = 6`):**
> 1. **Sửa triệt để TTS trên Android 11–16 / Xiaomi HyperOS:**
>    - Bổ sung thẻ `<queries><intent><action android:name="android.intent.action.TTS_SERVICE" /></intent></queries>` vào `app/src/main/AndroidManifest.xml` (nguyên nhân gốc khiến Android 11+ ẩn TTS engine của hệ thống).
>    - Nâng cấp `EnglishTtsManager`:
>      - Hỗ trợ liệt kê các TTS engine đã cài trên thiết bị (`getAvailableEngines()`), cho phép chọn engine (ưu tiên tự động chọn engine hỗ trợ tiếng Anh như `com.google.android.tts` nếu engine mặc định của ROM không có tiếng Anh).
>      - Kiểm tra chính xác `isLanguageAvailable(Locale.US / Locale.UK / Locale.ENGLISH)` và phân biệt rõ lỗi *chưa cài engine* vs *thiếu dữ liệu giọng nói tiếng Anh*.
>      - Lưu `preferredTtsEngine` trong `SettingsDataStore`.
>      - Trong `SettingsScreen` và khi có lỗi TTS: hiển thị trạng thái engine hiện tại, danh sách chọn engine, và nút 1 chạm mở **Cài đặt TTS hệ thống (`com.android.settings.TTS_SETTINGS`)** / **Tải dữ liệu giọng đọc (`TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA`)** (có xử lý an toàn `ActivityNotFoundException`).
> 2. **Gemini Model động (`GET /v1beta/models`) — bỏ phụ thuộc cứng `gemini-2.5-flash` cũ:**
>    - Bổ sung `listAvailableModels(apiKey)` trong `GeminiClient` gọi `GET https://generativelanguage.googleapis.com/v1beta/models` (trả về danh sách model có `supportedGenerationMethods` chứa `"generateContent"`, lọc các model Gemini phù hợp và sắp xếp ưu tiên dòng mới nhất lên đầu).
>    - Cập nhật `verifyApiKey(apiKey, preferredModel)`: xác thực API Key bằng `GET /v1beta/models` (độc lập với tên model cũ!), trả về danh sách model còn hoạt động của Key đó; nếu `preferredModel` không có trong danh sách hoặc bị deprecated/404 thì tự động đề xuất/chuyển sang model Flash mới nhất còn hoạt động.
>    - Cập nhật `SettingsDataStore`: đổi `DEFAULT_GEMINI_MODEL` và `PRESET_GEMINI_MODELS` khỏi `gemini-2.5-flash` / `gemini-2.0-flash` sang dòng Gemini 3 Flash mới nhất (đồng thời giữ cho người dùng chọn trực tiếp từ danh sách model sống tải về từ API Key trong `SettingsScreen`, kèm nút **"Tải danh sách Model"**).
>    - Khi gọi `generateContent` gặp HTTP `404` / model deprecated: báo lỗi rõ ràng gợi ý bấm "Tải danh sách Model" trong Cài đặt.
> 3. **Tự động đọc nội dung & đề xuất tên file sau khi Scan kèm ngày tháng (`domain/scanner/SmartTitleGenerator.kt`):**
>    - Tạo `SmartTitleGenerator` (tách phần heuristic trích tiêu đề thuần Kotlin để dễ unit test + phần gọi `MlKitOcrEngine` trên trang 1):
>      - Phân tích các khối chữ ở nửa trên trang 1, chọn dòng tiêu đề rõ nghĩa đầu tiên (bỏ dòng toàn số/ký tự rác/header số trang), cắt gọn tối đa ~45 ký tự theo ranh giới từ và gắn hậu tố ngày tháng `dd-MM-yyyy` (ví dụ: `The Power of Daily Reading (21-12-2026)`). Fallback về `Scan dd-MM-yyyy HH:mm` nếu trang không có chữ.
>    - Tích hợp vào `LibraryViewModel.saveScanResult` (có tùy chọn bật/tắt `autoNameAfterScan: Boolean = true` trong `SettingsDataStore` & `SettingsScreen`), hiển thị thông báo tên đã tự đặt kèm nút đổi tên nhanh khi cần.
> 4. **Chế độ học tiếng Anh *"Nghe trực tiếp trên trang (Read-Along)"*** trong `DocumentDetailScreen` (giữ nguyên 100% phương án cũ):**
>    - Giữ nguyên tab **Reader** và phương án chạm khổ Overlay → mở **BottomSheet chi tiết** (`ParagraphOverlaySheet`).
>    - Khi bật **Overlay** trên tab **Ảnh/PDF**, thêm nút chuyển nhanh 2 chế độ tương tác: **`Chi tiết`** (BottomSheet cũ) | **`Nghe trực tiếp`** (Read-Along).
>    - Trong chế độ **Nghe trực tiếp**:
>      - Giữ nguyên toàn màn hình trang ảnh/PDF gốc (vẫn zoom/pan bình thường).
>      - Chạm vào bất kỳ khổ nào trên trang → **phát âm TTS ngay lập tức** và tô sáng nổi bật đúng vùng khổ đang đọc trên ảnh gốc.
>      - Hiện **Thanh phụ đề nổi gọn gàng (Live Caption Bar)** ở mép dưới màn hình (không che khuất trang):
>        - Hiển thị câu tiếng Anh đang đọc (đồng bộ realtime theo `ttsState.activeSentenceId`).
>        - Hiển thị bản dịch tiếng Việt ngay bên dưới (tự lấy từ `translatedText` / tự dịch nếu bật, có nút **Ẩn/Hiện bản dịch** để luyện nghe chay).
>        - Điều khiển nhanh: `Khổ trước` | `Phát / Dừng` | `Khổ sau` | `Tự chạy tiếp (Auto-next)` (tự động đọc sang khổ kế tiếp khi đọc xong khổ hiện tại!) | `Tốc độ 0.75x / 1.0x` | nút **`Chi tiết`** mở `ParagraphOverlaySheet` / `SentenceActionSheet` khi muốn xem ngữ pháp & lưu từ.
> 5. **Tự động kiểm tra & Cập nhật ngay trong App (`domain/update/` — không cần gỡ/cài lại mất dữ liệu):**
>    - Khai báo `<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />` trong `AndroidManifest.xml` và thêm `<cache-path name="updates" path="updates/" />` trong `app/src/main/res/xml/file_paths.xml`.
>    - Tạo `AppVersionComparator` (thuần Kotlin, so sánh semantic version `v1.1.0` vs `1.0.0`), `AppUpdateChecker` (gọi GitHub Releases API `https://api.github.com/repos/cuongqd85/SmartScanReader/releases/latest`, parse tag, changelog, và tự chọn asset APK khớp kiến trúc ABI thiết bị như `arm64-v8a` hoặc fallback universal APK + đọc `digest` SHA-256 nếu có), và `AppUpdateDownloader` (tải file APK về `cacheDir/updates/` có `Flow` tiến độ %, kiểm tra SHA-256 nếu có, rồi gọi `Intent(Intent.ACTION_VIEW)` + `FileProvider` mở trình cài đặt cập nhật đè; tự kiểm tra `canRequestPackageInstalls()` để hướng dẫn cấp quyền 1 lần nếu chưa bật).
>    - Tích hợp kiểm tra cập nhật tự động nhẹ nhàng khi mở app (giãn cách tối thiểu 12 giờ, lưu timestamp vào `SettingsDataStore`, tắt được) + nút **"Kiểm tra cập nhật"** ngay trong `SettingsScreen` + Dialog/Banner hiển thị phiên bản mới, changelog, dung lượng và thanh tiến độ tải.
> 6. **Cấu hình Ký Release & Tối ưu APK (`app/build.gradle.kts`):**
>    - Thêm cấu hình `signingConfigs.release` đọc an toàn từ `local.properties` hoặc biến môi trường (`SMARTSCAN_RELEASE_STORE_FILE`, `SMARTSCAN_RELEASE_STORE_PASSWORD`, `SMARTSCAN_RELEASE_KEY_ALIAS`, `SMARTSCAN_RELEASE_KEY_PASSWORD`) — **không bao giờ hardcode hay commit keystore/mật khẩu lên Git**; nếu không có thì vẫn build unsigned bình thường.
>    - Bật `splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a"); isUniversalApk = true } }` để có bản `arm64-v8a` gọn nhẹ cài lên điện thoại đời mới (và vẫn giữ bản `universal` cho mọi máy / máy ảo).
>    - Nâng `versionCode = 6`, `versionName = "1.1.0"`.
> 7. **Unit Tests toàn diện:**
>    - Viết unit test cho `AppVersionComparator`, `AppUpdateChecker` (parse GitHub JSON & chọn đúng ABI asset), `SmartTitleGenerator`, `GeminiClient.listAvailableModels` & fallback 404, và logic điều hướng/auto-next của Read-Along.
> 8. **Xác minh Build, Test & Phát hành GitHub Release `v1.1.0`:**
>    ```powershell
>    $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
>    .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:assembleRelease
>    ```
>    - Kiểm tra `app/build/outputs/apk/release/` có APK `arm64-v8a` & `universal` đã ký hợp lệ bằng `apksigner verify` (khi `local.properties` có keystore).
>    - Cập nhật `PROJECT_PLAN.md` (đánh dấu xong Đợt 6), commit & `git push origin main`, tạo tag `v1.1.0`, push tag và tạo **GitHub Release `v1.1.0`** bằng `gh release create v1.1.0` đính kèm file APK `arm64-v8a` và `universal` đã ký (để In-App Update tải được ngay!).
> 9. **Chỉ khi build + test + push + release thành công**, tự động khởi tạo **New Conversation cho Đợt 7 (`v1.2.0`)** bằng `ConversationService/CreateConversation` theo đúng hướng dẫn và prompt Đợt 7 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 7 (v1.2.0) — Tự Động OCR Nền, Tìm Kiếm Toàn Văn, Shadowing & Giọng Đọc AI

- **Title:** `Đợt 7 (v1.2.0): SmartScan Reader — Auto OCR, Full-Text Search, Shadowing & AI Voice`
- **Tag:** `SmartScanReader`, `phase-7`
- **Prompt:**

> Bạn đang triển khai **Đợt 7 (v1.2.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và rà soát code từ Đợt 6 (`v1.1.0`) trước khi bắt đầu.
>
> **Phạm vi Đợt 7 (`v1.2.0`, `versionCode = 7`):**
> 1. **Tự động OCR nền sau Scan / Import PDF:**
>    - Thêm tùy chọn `autoOcrAfterImport: Boolean = true` trong `SettingsDataStore` & `SettingsScreen`.
>    - Khi người dùng scan xong hoặc import PDF xong (và tùy chọn đang bật), tự động khởi chạy OCR Offline (ML Kit) chạy nền bằng `CoroutineScope` ở tầng ứng dụng/repository (không làm đóng băng UI, hiển thị badge tiến trình nhỏ hoặc cập nhật trạng thái trang theo thời gian thực khi người dùng mở tài liệu).
>    - Tránh chạy trùng lặp OCR nếu người dùng bấm OCR thủ công trên cùng tài liệu/trang.
> 2. **Tìm kiếm toàn văn (Full-Text Search) trong Thư viện (`LibraryScreen`):**
>    - Mở rộng `OcrDao` / `DocumentDao` với truy vấn tìm kiếm chuỗi trong `paragraphs.text` và `paragraphs.translatedText` (kèm `documentId`, `pageIndex`, và đoạn trích ngữ cảnh ngắn chứa từ khóa).
>    - Khi người dùng gõ từ khóa ở ô tìm kiếm `LibraryScreen`, hiển thị kết quả khớp theo tên/thư mục VÀ phần **"Khớp trong nội dung tài liệu"** (hiển thị tên tài liệu, `Trang X`, đoạn trích nổi bật từ khóa).
>    - Chạm vào một kết quả khớp nội dung → mở `DocumentDetailScreen` và **nhảy thẳng tới đúng `initialPageIndex`** (mở rộng route `document/{documentId}?page={pageIndex}`).
> 3. **Chế độ Luyện Shadowing / Lặp câu (A–B Repeat):**
>    - Bổ sung bộ điều khiển lặp trong `EnglishTtsManager` & `DocumentDetailViewModel` cho cả chế độ **Nghe trực tiếp (Read-Along)** và **Reader / SentenceActionSheet**:
>      - Chọn số lần lặp câu/khổ: `1x` (bình thường) | `2x` | `3x` | `∞` (lặp liên tục).
>      - Chọn khoảng nghỉ giữa các lần lặp để người học kịp đọc đuổi theo (`0.8s` / `1.5s` / `2.5s`).
>      - Hiển thị rõ tiến trình lặp (ví dụ `Lần 2/3 • Nghỉ đọc theo...`) và dừng sạch khi đổi câu/rời màn hình.
> 4. **Tùy chọn Giọng đọc AI tự nhiên (AI Voice Fallback & Audio Cache):**
>    - Tạo `AiVoiceTtsManager` (trong `domain/tts/`):
>      - Hỗ trợ tổng hợp giọng đọc tiếng Anh tự nhiên qua Gemini API (audio output khi model hỗ trợ, hoặc cấu hình endpoint audio) kèm **bộ nhớ đệm file âm thanh cục bộ** (`cacheDir/tts_audio/<sha256>.wav`) để phát lại tức thì không tốn API và dùng được offline.
>      - Cho phép chọn trong `SettingsScreen`: **Giọng đọc thiết bị (Offline)** | **Giọng đọc AI (Ưu tiên AI, tự về Offline nếu mất mạng/không có key)** + hiển thị dung lượng & nút dọn cache audio trong mục Bộ nhớ.
>      - Nếu giọng AI không khả dụng (không có key, mất mạng, hoặc model hiện tại không trả audio) → tự fallback mượt mà về `EnglishTtsManager` trên máy mà không làm gián đoạn trải nghiệm học.
> 5. **Unit Tests toàn diện:**
>    - Viết unit tests cho tìm kiếm toàn văn & tạo snippet trích đoạn, logic Shadowing repeat/pause controller, cache key & quản lý bộ nhớ đệm `AiVoiceTtsManager`, và chống chạy trùng Auto-OCR.
> 6. **Xác minh Build, Test & Phát hành GitHub Release `v1.2.0`:**
>    - Nâng `versionCode = 7`, `versionName = "1.2.0"`.
>    - Chạy:
>      ```powershell
>      $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
>      .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:assembleRelease
>      ```
>    - Cập nhật `PROJECT_PLAN.md` (đánh dấu xong Đợt 7), commit & `git push origin main`, tạo tag `v1.2.0`, push tag và tạo **GitHub Release `v1.2.0`** kèm APK `arm64-v8a` & `universal` đã ký bằng `gh release create` (giúp người dùng đang cài `v1.1.0` nhận thông báo cập nhật ngay trong app!).
> 7. **Chỉ khi build + test + push + release thành công**, tự động khởi tạo **New Conversation cho Đợt 8 (`v1.3.0`)** bằng `ConversationService/CreateConversation` theo đúng hướng dẫn và prompt Đợt 8 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 8 (v1.3.0) — Quản Lý Trang Nâng Cao, Sáng/Tối/Sepia, Sao Lưu `.zip` & Kiểm Thử E2E Máy Ảo

- **Title:** `Đợt 8 (v1.3.0): SmartScan Reader — Quản Lý Trang, Theme/Sepia, Backup/Restore & E2E v1.3.0`
- **Tag:** `SmartScanReader`, `phase-8`
- **Prompt:**

> Bạn đang triển khai **Đợt 8 (v1.3.0)** — chặng hoàn thiện quản lý tài liệu, cá nhân hóa giao diện, sao lưu dữ liệu và kiểm thử End-to-End toàn diện trên máy ảo của dự án **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và rà soát code từ Đợt 6–7 (`v1.1.0`–`v1.2.0`) trước khi bắt đầu.
>
> **Phạm vi Đợt 8 (`v1.3.0`, `versionCode = 8`):**
> 1. **Quản lý trang nâng cao & tối ưu dung lượng Import PDF:**
>    - Cho phép **sắp xếp lại thứ tự trang** trong `DocumentDetailScreen` (nút/sheet "Sắp xếp trang": di chuyển trang lên/xuống hoặc đổi vị trí, cập nhật `pageIndex` trong Room + cover ảnh trang 1 + tự tái tạo `document.pdf`).
>    - Tối ưu `PdfImportHelper`: lưu ảnh trang import dạng JPEG chất lượng cao (`92%`) thay vì PNG nặng cho các trang sách thông thường, giúp giảm ~60% dung lượng lưu trữ mà vẫn giữ chữ cực sắc nét cho OCR.
> 2. **Tùy chọn Giao diện thủ công (Sáng / Tối / Theo hệ thống) & Chế độ Giấy vàng Sepia cho Reader:**
>    - Thêm `themeMode` (`SYSTEM`, `LIGHT`, `DARK`) và `readerTheme` (`DEFAULT`, `SEPIA`) vào `SettingsDataStore`, áp dụng ngay ở `MainActivity` (`SmartScanReaderTheme`) và `ReaderPane` (nền giấy ấm `#FBF4E4`, chữ mực nâu trầm dịu mắt cho đọc sách lâu).
>    - Thêm mục chọn nhanh trong `SettingsScreen` và nút chuyển nhanh Sepia ngay trên thanh công cụ của `ReaderPane`.
> 3. **Sao lưu & Khôi phục dữ liệu (`domain/backup/BackupRestoreManager.kt`):**
>    - Cho phép xuất gói sao lưu `.zip` qua SAF (`ActivityResultContracts.CreateDocument`) gồm: toàn bộ sổ tay từ vựng Flashcard + lịch ôn tập, bản dịch cache, cấu hình ứng dụng (mặc định **không** xuất Gemini API Key để đảm bảo bảo mật!).
>    - Cho phép khôi phục từ file `.zip` qua SAF (`ActivityResultContracts.OpenDocument`) với chế độ gộp thông minh (không ghi đè mất từ vựng hiện có, kiểm tra tính toàn vẹn file JSON và báo rõ số mục đã khôi phục).
>    - Tích hợp thẻ **Sao lưu & Khôi phục** gọn gàng trong `SettingsScreen`.
> 4. **Unit Tests + Kiểm thử thực tế End-to-End trên máy ảo Android (`SmartScan_API34`):**
>    - Viết unit tests cho `reorderPages` trong `DocumentRepository`, `BackupRestoreManager` (round-trip export/import & loại trừ API Key), và `themeMode`/`readerTheme`.
>    - Khởi động AVD `SmartScan_API34`, chạy toàn bộ Unit Tests (`:app:testDebugUnitTest`), cập nhật và chạy Instrumented E2E Tests kiểm chứng các tính năng mới của `v1.1.0`–`v1.3.0` (TTS `<queries>` & engine detection, Smart Title sau tạo tài liệu mẫu, Read-Along trên trang gốc, Full-Text Search nhảy đúng trang, Theme/Sepia, Backup/Restore, In-App Update check).
>    - Kiểm tra `adb logcat` đảm bảo **0 crash / 0 ANR / 0 FATAL EXCEPTION**, lưu báo cáo vào `docs/TEST_REPORT_v1.3.0.md`, đóng máy ảo gọn gàng.
> 5. **Đóng gói & Phát hành GitHub Release `v1.3.0`:**
>    - Nâng `versionCode = 8`, `versionName = "1.3.0"`.
>    - Build cả `assembleDebug` và `assembleRelease` (xác minh APK `arm64-v8a` & `universal` đã ký hợp lệ bằng `apksigner verify`, kiểm tra R8/ProGuard không thiếu rule).
>    - Cập nhật `PROJECT_PLAN.md` (đánh dấu hoàn thành Đợt 8), cập nhật `README.md` (bổ sung tính năng `v1.1.0`–`v1.3.0` & hướng dẫn cập nhật trực tiếp trong app).
>    - Commit & `git push origin main`, tạo tag `v1.3.0`, push tag và tạo **GitHub Release `v1.3.0`** kèm file APK đã ký bằng `gh release create`.
>    - Báo cáo tóm tắt toàn bộ quá trình nâng cấp, kết quả test và link GitHub Release `v1.3.0` cho người dùng.

---

## ĐỢT 9 (v1.4.0) — Icon Cá Nhân MrC PDF Study (#03), Credit & Giờ Nâng Cấp, Tự Làm Nét, Cảnh Báo Ảnh Mờ & Nhận Ảnh Share

- **Title:** `Đợt 9 (v1.4.0): SmartScan Reader — Icon MrC PDF Study, Tự Làm Nét, Cảnh Báo Mờ & Share Intent`
- **Tag:** `SmartScanReader`, `phase-9`
- **Prompt:**

> Bạn đang triển khai **Đợt 9 (v1.4.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md` và `docs/PHASE_PROMPTS.md` trước khi code.
>
> **Lưu ý môi trường máy hiện tại:**
> - Nếu `C:\Program Files\Android\Android Studio\jbr` không tồn tại, dùng `$env:JAVA_HOME = "$env:LOCALAPPDATA\Android\jdk-17"`.
> - Nếu `local.properties` đang trỏ `sdk.dir` không tồn tại trên máy này, cập nhật `sdk.dir` thành đường dẫn `$env:LOCALAPPDATA\Android\Sdk` (nhớ escape `\\` và `\:`, giữ nguyên các dòng khác và không bao giờ commit `local.properties`).
> - Nếu `git` chưa có trong PATH, dùng `"$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe"`.
>
> **Phạm vi Đợt 9 (`v1.4.0`, `versionCode = 9`):**
> 1. **Bộ Icon Cá Nhân Sang Trọng (`MrC PDF Study #03` làm mặc định), Credit `Nguyen Hoang Cuong` & Giờ Nâng Cấp Phiên Bản:**
>    - Dùng ảnh nguồn đã chuẩn bị sẵn tại `docs/assets/icons/icon_mrc_pdf_study.png` (`_fg.png` / `_bg.png`) làm **Icon mặc định** của ứng dụng, sinh đầy đủ mipmap (`mdpi`..`xxxhdpi`) + `<adaptive-icon>` + `<monochrome>` (Android 13+ Themed Icon).
>    - Đóng gói thêm 4 biến thể icon chuyển đổi (`icon_v2_1_obsidian_crimson_pdf.png`, `icon_v2_2_pearl_ruby_pdf.png`, `icon_v2_3_emerald_champagne_pdf.png`, `icon_v2_4_sapphire_scarlet_pdf.png`) qua `<activity-alias>` trong `AndroidManifest.xml` (chú ý cấu hình launcher alias chuẩn để không mất icon khi đổi, không ảnh hưởng Intent nhận Share ở `MainActivity`). Thêm bộ chọn **Biểu tượng ứng dụng (App Icon)** có ảnh xem trước ngay trong `SettingsScreen → Giao diện ứng dụng`.
>    - Tự động sinh `BuildConfig.BUILD_TIME_LABEL` theo múi giờ Việt Nam (`Asia/Ho_Chi_Minh`, UTC+7) định dạng **`HH'h'mm, dd/MM/yy`** (ví dụ `21h30, 12/12/26`) trong `app/build.gradle.kts`.
>    - Nâng cấp thẻ **Thông tin ứng dụng** & **Cập nhật ứng dụng** trong `SettingsScreen` và `UpdateDialog`:
>      - Hiển thị biểu tượng MrC PDF Study, dòng credit sang trọng **`Designed & Crafted by Nguyen Hoang Cuong`** (*Personal Edition*), `Phiên bản: v1.4.0 (9)`, và `Cập nhật lúc: <BUILD_TIME_LABEL>`.
>      - Trong `AppUpdateChecker` & `UpdateDialog`, parse thêm `published_at` của GitHub Release sang định dạng `HH'h'mm, dd/MM/yy` (UTC+7) để so sánh trực quan giờ phát hành bản mới.
> 2. **Tự động cải thiện hình ảnh & Tăng độ sắc nét văn bản (`ImageFilterProcessor`, `PageFilter`):**
>    - Bổ sung thuật toán **Unsharp Mask (USM) có ngưỡng chống nhiễu** thuần Kotlin trên kênh độ sáng (`IntArray`, chạy nhanh `O(W*H)` và dễ unit test trên JVM) để làm sắc nét biên chữ mà không tăng hạt nhiễu nền giấy.
>    - Thêm `PageFilter.SHARP_TEXT` (**"Sắc nét văn bản"**): kết hợp khử bóng đổ cục bộ + làm trắng nền nhẹ + USM làm nét chữ + giữ màu mực/con dấu.
>    - Bổ sung **Auto-Deskew nhẹ** (căn thẳng góc nghiêng nhỏ `±6°` dựa trên projection profile) cho ảnh đưa vào từ thư viện/Share.
>    - Thêm cài đặt `autoEnhanceTextOnImport: Boolean = true` trong `SettingsDataStore` & `SettingsScreen` (tự động áp dụng `SHARP_TEXT` cho ảnh quét/nhận Share nếu bật, mặc định bật cho trải nghiệm sắc nét ngay) + nút giữ-để-so-sánh **Trước / Sau (Original vs Enhanced)** trong `DocumentDetailScreen`.
> 3. **Cảnh báo ảnh không sắc nét & Chụp lại / Thay thế 1 trang (`domain/scanner/ImageQualityAnalyzer.kt`):**
>    - Xây dựng `ImageQualityAnalyzer` chạy cục bộ 100% offline (< 30 ms/trang trên ảnh lấy mẫu ~700 px): đo **Laplacian Variance + Sobel tập trung trên top các ô có nét chữ** (tránh báo nhầm trang ít chữ/lề trắng), kiểm tra **độ sáng/chói lóa** (`TOO_DARK`, `OVEREXPOSED`), và kiểm tra **độ phân giải thấp** (`LOW_RESOLUTION` khi cạnh ngắn < 600 px) → trả về điểm `0..100`, mức `SHARP` / `BORDERLINE` / `BLURRY`, và danh sách lý do tiếng Việt dễ hiểu.
>    - Chạy phân tích chất lượng tự động sau khi Scan / Import ảnh / Nhận ảnh Share, lưu `qualityScore` & `qualityIssues` vào `PageEntity`.
>    - Khi phát hiện trang `BLURRY` hoặc lỗi nặng: hiện **Quality Warning Sheet/Dialog** liệt kê đúng các trang kém nét kèm thumbnail, lý do và 3 nút: **Chụp lại trang này** | **Thử tự làm nét** | **Vẫn giữ nguyên**.
>    - Bổ sung **`replacePage(documentId, pageId, newImageStreamProvider)`** trong `DocumentRepository` & nút **"Chụp lại / Thay trang"** ngay trên thanh công cụ trang của `DocumentDetailScreen` (kèm huy hiệu cảnh báo nhỏ trên thumbnail trang kém nét).
> 4. **Nhận hình ảnh & PDF chia sẻ trực tiếp từ ứng dụng khác (Share Intent):**
>    - Cập nhật `AndroidManifest.xml`: đặt `android:launchMode="singleTop"` cho `MainActivity` và thêm `<intent-filter>` cho `ACTION_SEND` (`image/*`, `application/pdf`), `ACTION_SEND_MULTIPLE` (`image/*`), và `ACTION_VIEW` (`application/pdf`).
>    - Xây dựng `IncomingShareHandler` xử lý an toàn cả `onCreate` và `onNewIntent` (copy ngay stream từ `content://` vào thư mục tạm trước khi quyền URI hết hạn, kiểm tra lỗi file rỗng/quá lớn).
>    - Tạo **`IncomingShareSheet`**: xem trước danh sách ảnh nhận được, cho phép sắp xếp/xoay/xóa bớt ảnh, hiển thị điểm độ nét từng ảnh (cảnh báo ảnh mờ), bật/tắt tự làm nét `SHARP_TEXT`, và chọn **Tạo tài liệu mới** hoặc **Thêm trang vào tài liệu có sẵn**.
> 5. **Room Database Migration `v1 → v2` (`AppDatabase.kt`):**
>    - Nâng `@Database(version = 2, exportSchema = true)` (cấu hình KSP `room.schemaLocation` trong `app/build.gradle.kts`).
>    - Thêm các cột metadata chuẩn bị sẵn cho Đợt 9–11 với giá trị mặc định an toàn:
>      - `pages`: `qualityScore INTEGER NOT NULL DEFAULT -1`, `qualityIssues TEXT NOT NULL DEFAULT ''`
>      - `documents`: `docCategory TEXT NOT NULL DEFAULT ''`, `aiSummary TEXT NOT NULL DEFAULT ''`, `cloudSyncStatus TEXT NOT NULL DEFAULT 'LOCAL_ONLY'`, `cloudRemotePath TEXT NOT NULL DEFAULT ''`
>    - Viết `MIGRATION_1_2` thủ công và gắn `.addMigrations(MIGRATION_1_2)` trong `AppDatabase.create()` (tuyệt đối không dùng `fallbackToDestructiveMigration`).
> 6. **Unit Tests toàn diện:**
>    - Viết unit test cho `ImageFilterProcessor` (USM `SHARP_TEXT` tăng biên độ nét trên cạnh chữ & không phá nền trắng), `ImageQualityAnalyzer` (ảnh nét vs ảnh mờ gaussian vs ảnh quá tối vs ảnh nhỏ), `IncomingShareHandler`, `DocumentRepository.replacePage`, format `BUILD_TIME_LABEL` / GitHub `published_at`, và SQL `MIGRATION_1_2`.
> 7. **Build, Test, Commit & Push:**
>    - Nâng `versionCode = 9`, `versionName = "1.4.0"`.
>    - Chạy `:app:assembleDebug :app:testDebugUnitTest :app:assembleRelease` đảm bảo 100% xanh.
>    - Cập nhật checkbox Đợt 9 trong `PROJECT_PLAN.md`, commit & `git push origin main` (và tạo tag `v1.4.0` + GitHub Release nếu `gh` khả dụng; nếu máy này chưa có `gh` hoặc keystore ký release thì ghi chú rõ trong báo cáo).
> 8. **Tự động khởi tạo New Conversation cho Đợt 10 (`v1.5.0`)** bằng `ConversationService/CreateConversation` (nhớ truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`) theo đúng prompt Đợt 10 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 10 (v1.5.0) — Đa AI Provider Mở, Mã Hóa Keystore, Import/Export API + Hướng Dẫn & Đặt Tên `261221_QD_125_Phe duyet du an`

- **Title:** `Đợt 10 (v1.5.0): SmartScan Reader — Đa AI Mở, Import/Export API & Đặt Tên YYMMDD`
- **Tag:** `SmartScanReader`, `phase-10`
- **Prompt:**

> Bạn đang triển khai **Đợt 10 (v1.5.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và rà soát code từ Đợt 9 (`v1.4.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường:** Tự chọn `$env:JAVA_HOME` (`Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), đảm bảo `local.properties` đúng SDK máy hiện tại (không commit), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`.
>
> **Phạm vi Đợt 10 (`v1.5.0`, `versionCode = 10`):**
> 1. **Mã hóa API Key & Secret bằng Android Keystore (`data/local/SecretCipher.kt`):**
>    - Dùng Android Keystore (`AES/GCM/NoPadding`, fallback an toàn khi chạy JVM unit test qua interface) để mã hóa toàn bộ API Key trước khi lưu vào `SettingsDataStore` (tự động migrate mượt mà `geminiApiKey` cũ đang lưu plaintext sang dạng mã hóa ở lần đọc đầu tiên).
>    - Tạo `res/xml/backup_rules.xml` và `res/xml/data_extraction_rules.xml` loại trừ DataStore chứa secret khỏi Android Auto Backup / Device Transfer, khai báo trong `AndroidManifest.xml`.
> 2. **Kiến trúc Đa AI Provider Mở (`domain/ai/` & `data/remote/`):**
>    - Định nghĩa `AiProviderType`: `GEMINI`, `OPENROUTER`, `OPENAI`, `ANTHROPIC`, `GROQ`, `MISTRAL`, `DEEPSEEK`, `CUSTOM_OPENAI`.
>    - Định nghĩa `AiProviderConfig` (id, type, displayName, baseUrl, encryptedApiKey, selectedModel, enabled, priority, customHeaders) lưu dưới dạng JSON trong `SettingsDataStore`, hỗ trợ lưu **nhiều API Key của nhiều hãng cùng lúc**.
>    - Xây dựng 3 adapter thuần OkHttp + Kotlinx Serialization (`AiProviderClient`):
>      1. `GeminiNativeAdapter` (tái sử dụng/mở rộng `GeminiClient` hiện có).
>      2. `OpenAiCompatibleAdapter` (phủ toàn bộ OpenAI, OpenRouter, Groq, Mistral, DeepSeek, Ollama/Custom OpenAI-compatible — hỗ trợ Vision `image_url` base64, JSON mode, `GET /models`, và OpenAI-compatible TTS `/v1/audio/speech`).
>      3. `AnthropicAdapter` (Anthropic Messages API `v1/messages`, hỗ trợ Vision base64 image block, structured JSON prompt, `GET /v1/models`).
>    - Xây dựng **`AiServiceGateway`**:
>      - Bỏ hoàn toàn việc khóa cứng `gemini-3-flash-preview` — mọi provider đều hỗ trợ bấm **"Tải danh sách Model"** (`GET /models`) có ô tìm kiếm + lọc theo khả năng (**Vision / Text / Audio**) + **cho phép gõ tự do bất kỳ Model ID nào**.
>      - Hỗ trợ **Auto-Fallback thông minh**: nếu provider/model chính trả `404` (model ngừng hỗ trợ) hoặc `429` (hết quota), tự động thử sang provider dự phòng còn hoạt động trong danh sách (hoặc fallback về ML Kit Offline cho OCR/Dịch) và báo rõ nguồn đã xử lý.
>      - Cho phép cấu hình linh hoạt provider mặc định (và tùy chọn nâng cao chọn riêng provider cho Vision OCR / Dịch & Đặt tên / Giọng đọc AI).
>    - Kết nối `GeminiOcrEngine` (đổi/mở rộng thành `AiVisionOcrEngine`), `HybridTranslationService`, và `AiVoiceTtsManager` chạy qua `AiServiceGateway` (giữ tương thích ngược 100% với cấu hình Gemini cũ).
> 3. **Import / Export Bộ API & Hướng Dẫn Lấy Key Cho Người Mới (`domain/ai/AiConfigPortability.kt` + UI trong `SettingsScreen`):**
>    - **Import / Export cấu hình AI API riêng biệt:**
>      - Xuất file `.json` qua SAF (`CreateDocument`) hoặc sao chép chuỗi JSON; có tùy chọn **đặt mật khẩu mã hóa AES-256-GCM (PBKDF2WithHmacSHA256)** trước khi xuất để đảm bảo an toàn khi chuyển máy/gửi lưu trữ.
>      - Nhập từ file `.json` qua SAF (`OpenDocument`) hoặc dán trực tiếp text JSON (tự nhận diện bản mã hóa để hỏi mật khẩu giải mã, hỗ trợ chế độ Gộp không làm mất key cũ).
>    - **Hướng dẫn lấy API Key tích hợp sẵn cho người mới (`AiKeyGuideSheet`):**
>      - Trên mỗi thẻ Provider có nút **`? Hướng dẫn lấy Key`**: hiện BottomSheet tiếng Việt trực quan 3–4 bước (ghi rõ *Miễn phí / Trả phí*, *Điểm mạnh cho SmartScan*, *Gợi ý cho người mới: Gemini & OpenRouter/Groq*), kèm nút 1 chạm mở đúng trang tạo Key bằng trình duyệt (`aistudio.google.com/apikey`, `openrouter.ai/keys`, `platform.openai.com/api-keys`, `console.anthropic.com`, `console.groq.com/keys`, `console.mistral.ai`, `platform.deepseek.com`).
> 4. **Chuẩn hóa Đặt Tên `261221_QD_125_Phe duyet du an` & Tóm Tắt Hồ Sơ Phi Văn Bản (`SmartTitleGenerator` v2 + `AiDocumentNamingService`):**
>    - **Định dạng chuẩn mặc định (theo đúng yêu cầu người dùng):**
>      - Văn bản có loại & số hiệu: `YYMMDD_<LOAI>_<SO>_<Trich yeu khong dau dung khoang trang>` — ví dụ **`261221_QD_125_Phe duyet du an`**, **`261221_CV_48_Bao cao tien do thang 12`** *(phần mã đầu nối gạch dưới `_`, phần nội dung trích yếu phía sau KHÔNG gạch dưới, dùng khoảng trắng tự nhiên)*.
>      - Hồ sơ không có số hiệu / hồ sơ phi văn bản: `YYMMDD_<Tom tat noi dung khong dau dung khoang trang>` — ví dụ **`261221_Hoa don dien luc thang 12`**, **`261221_Ban ve mat bang tang 2`**.
>    - Thêm tùy chọn đặt tên trong `SettingsDataStore` & `SettingsScreen`: `namingStripAccents: Boolean = true` (bật mặc định cho đúng mẫu không dấu), `namingPreferDocumentDate: Boolean = true` (ưu tiên ngày ban hành trên văn bản nếu đọc được, fallback ngày quét), `namingUseAiWhenAvailable: Boolean = true`.
>    - Nâng cấp **Tầng 1 (Offline Heuristic)**: tự loại bỏ quốc hiệu/tiêu ngữ (*"CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM"*, *"Độc lập - Tự do - Hạnh phúc"*), trích ngày tháng văn bản tiếng Việt (`ngày 15 tháng 12 năm 2026` → `261215`), nhận diện viết tắt loại văn bản (`QD`, `CV`, `HD`, `TB`, `BB`, `TTr`, `BC`, `HDON`...) & số hiệu, chuẩn hóa bỏ dấu tiếng Việt an toàn (`đ → d`).
>    - Xây dựng **Tầng 2 (`AiDocumentNamingService`)**: gửi văn bản trang 1 (hoặc ảnh trang 1 nếu ít chữ/phi văn bản) qua `AiServiceGateway` trả JSON chuẩn gồm: `category` (`OFFICIAL_DOCUMENT` / `NON_DOCUMENT_RECORD`), `doc_date_yymmdd`, `doc_type_code`, `doc_number`, `short_summary` (4–8 từ), `alternative_titles` (2–3 gợi ý), `suggested_folder`, và `one_line_summary` (lưu vào `documents.docCategory` & `documents.aiSummary`).
> 5. **Unit Tests toàn diện:**
>    - Test 3 AI adapters (mock HTTP/JSON parsing), `AiServiceGateway` auto-fallback `404`/`429`, `AiConfigPortability` (round-trip plain & password-encrypted AES-256 + sai mật khẩu báo lỗi rõ), và ≥ 20 test case cho `SmartTitleGenerator` v2 (Quyết định, Công văn, Hợp đồng, Hóa đơn, Bản vẽ, lọc quốc hiệu, bỏ dấu tiếng Việt, giữ khoảng trắng phần nội dung sau `_`).
> 6. **Build, Test, Commit & Push:**
>    - Nâng `versionCode = 10`, `versionName = "1.5.0"`.
>    - Chạy `:app:assembleDebug :app:testDebugUnitTest :app:assembleRelease`.
>    - Cập nhật checkbox Đợt 10 trong `PROJECT_PLAN.md`, commit & `git push origin main` (và tag/release `v1.5.0` nếu khả dụng).
> 7. **Tự động khởi tạo New Conversation cho Đợt 11 (`v1.6.0`)** bằng `ConversationService/CreateConversation` (truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`) theo đúng prompt Đợt 11 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 11 (v1.6.0) — Liên Kết Google Drive, OneDrive, Dropbox & Đề Xuất Lưu Tùy Chọn Sau Scan

- **Title:** `Đợt 11 (v1.6.0): SmartScan Reader — Liên Kết Cloud (Drive/OneDrive/Dropbox) & Chọn Nơi Lưu`
- **Tag:** `SmartScanReader`, `phase-11`
- **Prompt:**

> Bạn đang triển khai **Đợt 11 (v1.6.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và rà soát code từ Đợt 9–10 (`v1.4.0`–`v1.5.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường:** Tự chọn `$env:JAVA_HOME` (`Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), đảm bảo `local.properties` đúng SDK máy hiện tại (không commit), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`.
>
> **Phạm vi Đợt 11 (`v1.6.0`, `versionCode = 11`):**
> 1. **Tối ưu dung lượng PDF theo mức nén (`PdfQualityPreset` trong `PdfBuilder`):**
>    - Thêm `PdfQualityPreset`: `COMPACT` (nhẹ — max 1400 px, tối ưu đẩy Cloud/Zalo), `STANDARD` (cân bằng — max 1800 px), `HIGH` (sắc nét in ấn — max 2480 px).
>    - Cho phép chọn mức nén mặc định trong Cài đặt và ngay trên hộp thoại lưu sau Scan.
> 2. **Luồng "Hoàn tất & Đề xuất lưu tùy chọn" (`PostScanSaveSheet`) sau khi Scan / Import / Share:**
>    - Thay vì chỉ lưu cố định im lặng và nhảy thẳng vào viewer, sau khi lưu bản gốc vào thư viện app + chạy đặt tên thông minh (`261221_...`), mở **`PostScanSaveSheet`** gọn gàng (có công tắc bật/tắt `promptSaveDestinationAfterScan: Boolean = true` trong Cài đặt):
>      - Ô sửa nhanh **Tên tài liệu** kèm chip **2–3 tên gợi ý từ AI** (nếu có) & chip chọn nhanh **Thư mục trong App**.
>      - Chọn **Định dạng xuất bổ sung** (`PDF gốc` / `Searchable PDF`) và **Mức nén PDF**.
>      - Chọn **Đích lưu bổ sung tùy chọn**:
>        - `Chỉ lưu trong App` (mặc định nhanh 1 chạm)
>        - `Lưu vào thư mục máy (SAF)` (lưu thẳng vào thư mục đã chọn sẵn trên máy, không hỏi lại!)
>        - `Lưu qua bộ chọn tệp (Drive/OneDrive/Dropbox/Máy)` (Lớp 1 SAF `CreateDocument`, chạy ngay không cần OAuth)
>        - `Google Drive` / `OneDrive` / `Dropbox` (Lớp 2 Direct API nếu đã liên kết — đẩy thẳng vào thư mục Cloud đã chọn!)
>        - `Chia sẻ ngay` (Share Sheet)
> 3. **Tích hợp Lưu trữ Ngoài & Cloud 2 Lớp (`domain/cloud/`):**
>    - **Lớp 1 — SAF Storage (`SafStorageConnector.kt`):**
>      - Cho phép chọn và lưu bền vững thư mục mặc định trên thiết bị (`ACTION_OPEN_DOCUMENT_TREE` + `takePersistableUriPermission`) trong Cài đặt; tự động tạo file PDF với tên an toàn `261221_...pdf` (tự tránh trùng tên) mà không cần hỏi lại.
>      - Hỗ trợ lưu 1 chạm qua `ACTION_CREATE_DOCUMENT` vào các DocumentProvider của app Google Drive / OneDrive / Dropbox đã cài trên điện thoại.
>    - **Lớp 2 — Liên kết API Trực tiếp bằng OAuth 2.0 PKCE + OkHttp REST (`domain/cloud/`):**
>      - Xây dựng `OAuthPkceHelper` (sinh `code_verifier`/`code_challenge` S256, mở Chrome Custom Tab / Browser, nhận callback deep link `com.smartscan.reader:/oauth2redirect/<provider>` khai báo trong `AndroidManifest.xml`), lưu token mã hóa bằng `SecretCipher` (Android Keystore).
>      - **`GoogleDriveConnector`**: Google Drive API v3 (scope `https://www.googleapis.com/auth/drive.file`), liệt kê/tạo thư mục đích, upload multipart/resumable PDF, tự refresh access token.
>      - **`OneDriveConnector`**: Microsoft Graph API (`Files.ReadWrite` / `offline_access`), liệt kê/tạo thư mục đích, upload file PDF (simple & upload session), tự refresh token.
>      - **`DropboxConnector`**: Dropbox API v2 (`files.content.write`, `files.metadata.read`, `token_access_type=offline`), liệt kê/tạo thư mục đích, upload PDF, tự refresh token.
>      - Hỗ trợ cả OAuth Client ID đọc từ `local.properties` lúc build (`BuildConfig`) lẫn **nhập BYOK Client ID trong Cài đặt** + **Hướng dẫn thiết lập OAuth 1 lần cho người mới** (từng bước ngắn gọn cho Google Cloud / Azure / Dropbox).
>    - **Hàng đợi tải lên nền (`CloudUploadManager.kt`):**
>      - Lưu hàng đợi upload nền, tự thử lại khi có mạng, cập nhật `documents.cloudSyncStatus` (`LOCAL_ONLY`, `UPLOADING`, `SYNCED`, `FAILED`) và `cloudRemotePath` trong Room.
>      - Hiển thị badge trạng thái đồng bộ nhỏ gọn trên thẻ tài liệu ở `LibraryScreen`, và tích hợp nút **Lưu lên Cloud / Thư mục máy** ngay trong `ExportDocumentSheet` của `DocumentDetailScreen`.
> 4. **Mục "Liên kết Cloud & Nơi lưu mặc định" trong `SettingsScreen`:**
>    - Quản lý kết nối 3 tài khoản (Google Drive, OneDrive, Dropbox): trạng thái kết nối, chọn thư mục đích mặc định trên từng Cloud, nút Kiểm tra / Ngắt kết nối.
>    - Quản lý thư mục lưu SAF trên thiết bị & công tắc *"Hỏi nơi lưu sau khi quét"*.
> 5. **Unit Tests toàn diện:**
>    - Test `OAuthPkceHelper` (PKCE S256 & redirect parsing), `GoogleDriveConnector`, `OneDriveConnector`, `DropboxConnector` (mock HTTP upload, folder creation, token refresh, lỗi 401/network), `CloudUploadManager` (trạng thái & retry), và `PdfQualityPreset`.
> 6. **Build, Test, Commit & Push:**
>    - Nâng `versionCode = 11`, `versionName = "1.6.0"`.
>    - Chạy `:app:assembleDebug :app:testDebugUnitTest :app:assembleRelease`.
>    - Cập nhật checkbox Đợt 11 trong `PROJECT_PLAN.md`, commit & `git push origin main` (và tag/release `v1.6.0` nếu khả dụng).
> 7. **Tự động khởi tạo New Conversation cho Đợt 12 (`v1.7.0`)** bằng `ConversationService/CreateConversation` (truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`) theo đúng prompt Đợt 12 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 12 (v1.7.0) — Thao Tác Hàng Loạt, Tối Ưu Hồ Sơ VN/EN, Backup v2 & Kiểm Thử E2E Toàn Diện

- **Title:** `Đợt 12 (v1.7.0): SmartScan Reader — Batch Ops, Tóm Tắt AI, Backup v2 & E2E v1.7.0`
- **Tag:** `SmartScanReader`, `phase-12`
- **Prompt:**

> Bạn đang triển khai **Đợt 12 (v1.7.0)** — chặng hoàn thiện, đánh bóng trải nghiệm và kiểm thử tổng thể cho chuỗi nâng cấp `v1.4.0`–`v1.7.0` của dự án **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md`, và rà soát code từ Đợt 9–11 (`v1.4.0`–`v1.6.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường:** Tự chọn `$env:JAVA_HOME` (`Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), đảm bảo `local.properties` đúng SDK máy hiện tại (không commit), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`.
>
> **Phạm vi Đợt 12 (`v1.7.0`, `versionCode = 12`):**
> 1. **Thao tác hàng loạt trong Thư viện (`LibraryScreen` Multi-Select):**
>    - Nhấn giữ 1 tài liệu (hoặc bấm nút "Chọn nhiều") để vào chế độ chọn nhiều tài liệu, hiện thanh thao tác nhanh: **Đẩy lên Cloud** | **Chuyển thư mục** | **Gộp thành 1 PDF mới** | **Xóa**.
>    - Thêm hàm `mergeDocuments(documentIds, newTitle, folderName)` trong `DocumentRepository` (sao chép trang theo thứ tự, ghép PDF sạch, giữ nguyên các tài liệu gốc).
> 2. **Tối ưu song song Hồ sơ Tiếng Việt & Học Tiếng Anh + Tóm tắt AI 1 chạm:**
>    - Tự nhận diện ngôn ngữ chính (`VI` / `EN`) từ văn bản OCR (`DocumentLanguageDetector` thuần Kotlin):
>      - Với tài liệu **Tiếng Việt** (công văn, quyết định, báo cáo): hiện nút **Tóm tắt nhanh bằng AI** 1 chạm (lưu vào `documents.aiSummary`, hiển thị thẻ tóm tắt gọn ngay đầu Reader/Chi tiết, hỗ trợ copy nhanh) và ưu tiên thao tác Copy / Searchable PDF / Đẩy Cloud; vẫn giữ đầy đủ tùy chọn Dịch nếu cần.
>      - Với tài liệu **Tiếng Anh**: giữ trọn trải nghiệm học tiếng Anh (Dịch câu/khổ, Read-Along, Shadowing, Từ vựng Flashcard) + thêm nút **Tóm tắt tài liệu** tiện tra cứu.
>    - Tối ưu hiệu năng xử lý ảnh nhiều trang trong `ImageFilterProcessor` / `DocumentRepository` (xử lý song song giới hạn 2 luồng bằng `Semaphore(2)` khi lọc/kiểm tra chất lượng nhiều trang để tăng tốc mà không gây OOM).
> 3. **Nâng cấp Sao lưu & Khôi phục (`BackupRestoreManager` Schema v2):**
>    - Nâng `CURRENT_SCHEMA_VERSION = 2` (tương thích ngược đọc được cả file backup v1 cũ!).
>    - Bổ sung vào `SettingsBackup`: lựa chọn App Icon, cài đặt tự làm nét, quy tắc đặt tên `YYMMDD`, danh sách cấu hình AI Provider (mặc định **không** xuất API Key/OAuth Token trừ khi người dùng bật tùy chọn rõ ràng kèm cảnh báo), và cấu hình thư mục đích Cloud/SAF.
>    - Gắn metadata `author = "Nguyen Hoang Cuong"` trong `BackupManifest`.
> 4. **Unit Tests + Kiểm thử tổng thể E2E:**
>    - Viết unit tests cho `mergeDocuments`, `DocumentLanguageDetector`, `BackupRestoreManager` v2 (tương thích ngược v1 + round-trip v2), và kiểm tra đầy đủ toàn bộ test suite (`:app:testDebugUnitTest`).
>    - Nếu máy hiện tại có AVD/Emulator hoặc thiết bị ADB kết nối, chạy Instrumented Tests (`connectedDebugAndroidTest`) kiểm chứng luồng E2E `v1.4.0`–`v1.7.0` và kiểm tra `adb logcat` 0 crash/ANR; nếu máy không có Emulator thì chạy đầy đủ JVM Unit Test + Lint + Release R8/ProGuard verification và ghi nhận rõ trong `docs/TEST_REPORT_v1.7.0.md`.
> 5. **Đóng gói, Cập nhật Tài liệu & Phát hành `v1.7.0`:**
>    - Nâng `versionCode = 12`, `versionName = "1.7.0"`.
>    - Build `:app:assembleDebug :app:testDebugUnitTest :app:assembleRelease` (kiểm tra R8/ProGuard không gãy serialization cho AI providers, Cloud connectors, Backup v2, và verify chữ ký bằng `apksigner` nếu có keystore).
>    - Cập nhật `PROJECT_PLAN.md` (đánh dấu hoàn thành 100% Đợt 9–12), cập nhật `README.md` (giới thiệu đầy đủ tính năng `v1.4.0`–`v1.7.0`, hướng dẫn cấu hình đa AI & Cloud, credit **Nguyen Hoang Cuong**).
>    - Commit & `git push origin main` (tạo tag `v1.7.0` và GitHub Release `v1.7.0` kèm APK nếu `gh` khả dụng).
>    - Báo cáo tổng kết đầy đủ toàn bộ chuỗi nâng cấp `v1.4.0` → `v1.7.0` cho người dùng.

---

## ĐỢT 13 (v1.8.0) — Tối Ưu APK Siêu Nhẹ (Phương Án A: Standard ~4.5 MB & Full Offline ~11 MB)

- **Title:** `Đợt 13 (v1.8.0): SmartScan Reader — Tối Ưu APK Siêu Nhẹ (Play Services OCR + Flavor Standard/Full)`
- **Tag:** `SmartScanReader`, `phase-13`
- **Prompt:**

> Bạn đang triển khai **Đợt 13 (v1.8.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md` và `docs/PHASE_PROMPTS.md` (phần ĐỢT 13) trước khi bắt đầu.
>
> **Lưu ý môi trường máy hiện tại:**
> - Nếu `C:\Program Files\Android\Android Studio\jbr` không tồn tại, đặt `$env:JAVA_HOME = "C:\Users\Mr Cuong\AppData\Local\Android\jdk-17"`.
> - Nếu `git` chưa có trong PATH, dùng `"C:\Users\Mr Cuong\AppData\Local\Programs\MinGit\cmd\git.exe"`. Khi `git push`, luôn đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Keystore ký Release đang ở `keystore/smartscan-release.jks` (đã có trong `.gitignore`, trỏ bằng đường dẫn tương đối trong `local.properties` — **tuyệt đối không commit** `local.properties` hay `*.jks`).
> - **Lưu ý Room `exportSchema = true`:** Luôn chạy các task Gradle Debug/Release/Flavor **tuần tự**, KHÔNG gộp nhiều KSP task chạy song song cùng lúc để tránh race condition khi ghi `app/schemas/.../2.json`.
> - Giữ `android.enableResourceOptimizations=false` trong `gradle.properties` (tránh lỗi AGP 9.0.1 làm thiếu `AndroidManifest.xml` trên ABI-split Release APKs).
>
> **Phạm vi Đợt 13 (`v1.8.0`, `versionCode = 13`):**
> 1. **Chuyển ML Kit OCR sang bản Google Play Services Unbundled (~giảm 11.8 MB):**
>    - Trong `gradle/libs.versions.toml`, chuyển `mlkit-text-recognition` từ `com.google.mlkit:text-recognition` sang `com.google.android.gms:play-services-mlkit-text-recognition` (phiên bản tương thích mới nhất, ví dụ `19.0.1`).
>    - Trong `app/src/main/AndroidManifest.xml`, bổ sung `<meta-data android:name="com.google.mlkit.vision.DEPENDENCIES" android:value="ocr" />` bên trong `<application>` để Google Play Services tự động tải trước module OCR.
>    - Trong `MlKitOcrEngine.kt`, bổ sung xử lý lỗi thân thiện bằng tiếng Việt nếu Google Play Services đang tải module OCR lần đầu (hướng dẫn đợi vài giây khi có mạng rồi thử lại).
> 2. **Tách 2 biến thể (Product Flavors) Phương Án A trên cùng 1 `applicationId` (`com.smartscan.reader`):**
>    - Trong `app/build.gradle.kts`, thêm `flavorDimensions += "edition"` với 2 productFlavors:
>      - `standard` *(Bản chính siêu nhẹ ~4.5–5 MB để chia sẻ)*: `buildConfigField("Boolean", "HAS_OFFLINE_TRANSLATE", "false")`, `buildConfigField("String", "APP_EDITION", "\"standard\"")`, **không** kéo `libs.mlkit.translate`.
>      - `full` *(Bản đầy đủ kèm Dịch Offline ~10–12 MB)*: `buildConfigField("Boolean", "HAS_OFFLINE_TRANSLATE", "true")`, `buildConfigField("String", "APP_EDITION", "\"full\"")`, kéo `fullImplementation(libs.mlkit.translate)`.
>    - Tách `OfflineTranslator` (đã có interface trong `domain/translate/MlKitTranslator.kt`) ra file riêng `OfflineTranslator.kt` trong `src/main`:
>      - `src/full/java/com/smartscan/reader/domain/translate/OfflineTranslatorFactory.kt` + `MlKitTranslator.kt` (cài đặt ML Kit Translate thật).
>      - `src/standard/java/com/smartscan/reader/domain/translate/OfflineTranslatorFactory.kt` (trả về `UnavailableOfflineTranslator` báo lỗi thân thiện: đang dùng bản Siêu nhẹ, hãy dùng Dịch AI hoặc cài bản Full Offline).
>    - Cập nhật `SmartScanApp.kt` và `HybridTranslationService` dùng `OfflineTranslatorFactory.create()` (đảm bảo khi `!BuildConfig.HAS_OFFLINE_TRANSLATE`, fallback dịch AI hoạt động mượt và UI không báo lỗi khó hiểu).
> 3. **Tối ưu dung lượng APK & Tự dọn cache Update:**
>    - Trong `app/build.gradle.kts`:
>      - Bật `packaging { jniLibs { useLegacyPackaging = true } }` để nén DEFLATE các thư viện `.so` trong APK.
>      - Bổ sung lọc ngôn ngữ tài nguyên `androidResources { localeFilters += listOf("vi", "en") }` (kiểm tra cú pháp chuẩn AGP 9.0.1).
>    - Nén các ảnh PNG dung lượng lớn trong `app/src/main/res/drawable-nodpi/` (`ic_launcher_*_fg.png`, `icon_preview_*.png`) sang **WebP** chất lượng cao (giữ nguyên tên resource để không hỏng tham chiếu XML/Kotlin; xóa file `.png` trùng tên).
>    - Trong `AppUpdateDownloader.kt`: thêm hàm `cleanupStaleUpdateApks()` (xóa các file `.apk` / `.part` cũ trong `cacheDir/updates/`) và gọi nhẹ trên luồng nền khi `SmartScanApp` khởi động.
>    - Trong `AppUpdateChecker.kt`: nâng cấp `selectBestApkAsset(assets, supportedAbis, preferredEdition = BuildConfig.APP_EDITION)` để bản `standard` ưu tiên APK có chứa `standard` (nếu có), bản `full` ưu tiên `full`, đồng thời vẫn tương thích ngược với tên APK cũ (`app-arm64-v8a-release.apk`).
> 4. **Unit Tests, Build Tuần Tự & Đo Dung Lượng Thực Tế:**
>    - Bổ sung unit tests cho `AppUpdateChecker` (chọn đúng asset theo `edition` `standard`/`full` + tương thích ngược), `AppUpdateDownloader.cleanupStaleUpdateApks()`, và `UnavailableOfflineTranslator`.
>    - Nâng `versionCode = 13`, `versionName = "1.8.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Kiểm tra chữ ký `apksigner verify` cho cả `standard` và `full` `arm64-v8a` Release APKs và đo dung lượng thực tế (kỳ vọng `standard` ~4–6 MB, `full` ~10–13 MB).
> 5. **Cập nhật `PROJECT_PLAN.md`, Commit, Push & Bàn giao Đợt 14:**
>    - Đánh dấu xong Đợt 13 trong `PROJECT_PLAN.md` (ghi kèm dung lượng thực tế đo được của `standard` & `full`), commit & `git push origin main`.
>    - **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 14 (`v1.9.0`)** bằng `ConversationService/CreateConversation` (nhớ truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`, `tags = @("SmartScanReader", "phase-14")`) theo đúng prompt Đợt 14 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 14 (v1.9.0) — Chế Độ "Scan Là Chính — Học Tiếng Anh Là Add-on" & Hộp Thoại Chọn Nhanh Lần Đầu

- **Title:** `Đợt 14 (v1.9.0): SmartScan Reader — Add-on Học Tiếng Anh & Hộp Thoại Chọn Chế Độ Lần Đầu`
- **Tag:** `SmartScanReader`, `phase-14`
- **Prompt:**

> Bạn đang triển khai **Đợt 14 (v1.9.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 14), và rà soát code từ Đợt 13 (`v1.8.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường máy hiện tại:**
> - Nếu `C:\Program Files\Android\Android Studio\jbr` không tồn tại, đặt `$env:JAVA_HOME = "C:\Users\Mr Cuong\AppData\Local\Android\jdk-17"`.
> - Nếu `git` chưa có trong PATH, dùng `"C:\Users\Mr Cuong\AppData\Local\Programs\MinGit\cmd\git.exe"`. Khi `git push`, luôn đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Luôn chạy các lệnh Gradle Debug/Release/Flavor **tuần tự** (tránh KSP Room `exportSchema = true` race condition). Không commit `local.properties` hay `*.jks`.
>
> **Phạm vi Đợt 14 (`v1.9.0`, `versionCode = 14`):**
> 1. **Trạng thái Add-on Học Tiếng Anh & Onboarding trong `SettingsDataStore`:**
>    - Bổ sung vào `AppSettings` và `SettingsDataStore`:
>      - `englishStudyAddonEnabled: Boolean = false`
>      - `hasCompletedOnboarding: Boolean = false`
>    - Thêm hàm `completeOnboarding(enableEnglishAddon: Boolean)` và `setEnglishStudyAddonEnabled(enabled: Boolean)`.
>    - **Tương thích ngược cho người dùng nâng cấp từ `v1.0`–`v1.8`:** Trong `AppNavGraph` (hoặc khởi tạo app), nếu `!hasCompletedOnboarding` nhưng Room đã có sẵn từ vựng (`vocabCount > 0`) hoặc đã có tài liệu (`documentCount > 0`), không làm mất tab Học Tiếng Anh của người cũ đang dùng (nếu `vocabCount > 0` thì tự bật `englishStudyAddonEnabled = true` và đánh dấu `hasCompletedOnboarding = true`; chỉ hiện hộp thoại chọn lần đầu cho người cài mới chưa có dữ liệu!).
> 2. **Hộp thoại Chọn nhanh lần đầu (`OnboardingModeDialog`) — Phương án 2:**
>    - Tạo composable `OnboardingModeDialog` sạch đẹp, Material 3, hiển thị 1 lần duy nhất cho người dùng mới (`!hasCompletedOnboarding` và chưa có dữ liệu cũ):
>      - Tiêu đề: *"Chào mừng đến với SmartScan"* — *"Chọn chế độ sử dụng phù hợp với bạn"*
>      - Lựa chọn 1 (Card nhấn trực tiếp): **Chỉ dùng Scan & Quản lý hồ sơ** *(Quét sắc nét, OCR tiếng Việt/Anh, gộp PDF, tóm tắt AI, đẩy Cloud — giao diện tối giản 2 tab)*
>      - Lựa chọn 2 (Card nhấn trực tiếp): **Scan + Tiện ích Học Tiếng Anh** *(Đầy đủ tính năng Scan kèm thêm tab Học Tiếng Anh: bài đọc, nghe Read-Along, Shadowing, dịch song ngữ & Flashcard)*
>      - Ghi chú nhỏ bên dưới: *"Bạn có thể bật hoặc tắt Tiện ích Học Tiếng Anh bất cứ lúc nào trong Cài đặt."*
> 3. **Điều chỉnh Giao diện Động theo `englishStudyAddonEnabled`:**
>    - **`AppNavGraph.kt`:**
>      - Khi `englishStudyAddonEnabled == false`: `NavigationBar` chỉ hiển thị **2 tab (`Thư viện` | `Cài đặt`)**. Nếu đang ở route `VOCAB` khi tắt công tắc, điều hướng an toàn về `LIBRARY` / `SETTINGS`.
>      - Khi `englishStudyAddonEnabled == true`: `NavigationBar` hiển thị **3 tab (`Thư viện` | `Học TA` | `Cài đặt`)** (biểu tượng `Icons.Rounded.School` hoặc `Icons.Rounded.Style` rõ ràng).
>    - **`DocumentDetailScreen.kt` & `ReaderPane.kt`:**
>      - Truyền `englishStudyAddonEnabled` vào trình xem/đọc tài liệu:
>      - Khi **TẮT**: Ẩn các thành phần chuyên biệt học Tiếng Anh (*nút Read-Along trên trang*, *chế độ Shadowing*, *nút Lưu Flashcard*, *Xuất PDF song ngữ* trong ExportSheet) để trải nghiệm đọc hồ sơ/công văn gọn sạch (vẫn giữ *OCR, Copy, Tóm tắt AI, Searchable PDF, TXT, Chia sẻ, Đẩy Cloud* và nút *Dịch nhanh* cơ bản khi cần).
>      - Khi **BẬT**: Hiển thị đầy đủ toàn bộ trải nghiệm Học Tiếng Anh như cũ.
>    - **`SettingsScreen.kt` & `SettingsViewModel.kt`:**
>      - Thêm thẻ nổi bật **Tiện ích mở rộng (Add-ons)** ở đầu phần tính năng:
>        - Công tắc **Học Tiếng Anh** (mô tả rõ: *"0 MB cài thêm — mở khóa tab Học TA, luyện nghe Read-Along, Shadowing, Flashcard & PDF song ngữ"*).
>        - Thông tin **Gói Dịch Offline**: nếu `!BuildConfig.HAS_OFFLINE_TRANSLATE` (`standard`), hiển thị badge *"Bản Siêu nhẹ (dịch qua AI Online)"* + hướng dẫn ngắn gọn rằng có thể cài đè bản `full` từ GitHub Releases nếu cần dịch không mạng; nếu `BuildConfig.HAS_OFFLINE_TRANSLATE` (`full`), giữ nguyên phần tải/xóa model ML Kit Translate Offline.
>      - Khi `englishStudyAddonEnabled == false`, thu gọn/ẩn thẻ cài đặt giọng đọc TTS & Shadowing cho màn hình Cài đặt sạch sẽ.
> 4. **Cập nhật `BackupRestoreManager.kt` (Schema v2 — tương thích ngược):**
>    - Bổ sung `val englishStudyAddonEnabled: Boolean? = null` vào `SettingsBackup` (tương thích ngược hoàn toàn với file backup v1 & v2 trước đó).
> 5. **Unit Tests, Build Tuần Tự, Commit, Push & Bàn giao Đợt 15:**
>    - Viết unit tests cho `SettingsDataStore`/onboarding state, `BackupRestoreManager` round-trip giữ `englishStudyAddonEnabled` + tương thích ngược file v2 cũ không có field này, và logic tự nhận diện người dùng cũ vs người cài mới.
>    - Nâng `versionCode = 14`, `versionName = "1.9.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>    - Đánh dấu xong Đợt 14 trong `PROJECT_PLAN.md`, commit & `git push origin main`.
>    - **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 15 (`v2.0.0`)** bằng `ConversationService/CreateConversation` (nhớ truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`, `tags = @("SmartScanReader", "phase-15")`) theo đúng prompt Đợt 15 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 15 (v2.0.0) — Trung Tâm Học Tiếng Anh (Upload Bài Học PDF/Ảnh/TXT/MD/Dán Văn Bản + Nhập CSV Từ Vựng), E2E & Phát Hành v2.0.0

- **Title:** `Đợt 15 (v2.0.0): SmartScan Reader — Trung Tâm Học Tiếng Anh (Upload Bài Học & CSV) & Phát Hành v2.0.0`
- **Tag:** `SmartScanReader`, `phase-15`
- **Prompt:**

> Bạn đang triển khai **Đợt 15 (v2.0.0)** — chặng hoàn thiện chuỗi nâng cấp Modular Siêu Nhẹ & Trung Tâm Học Tiếng Anh (`v1.8.0` → `v2.0.0`) của dự án **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 15), và rà soát code từ Đợt 13–14 (`v1.8.0`–`v1.9.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường máy hiện tại:**
> - Nếu `C:\Program Files\Android\Android Studio\jbr` không tồn tại, đặt `$env:JAVA_HOME = "C:\Users\Mr Cuong\AppData\Local\Android\jdk-17"`.
> - Nếu `git` chưa có trong PATH, dùng `"C:\Users\Mr Cuong\AppData\Local\Programs\MinGit\cmd\git.exe"`. Khi `git push`, luôn đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Keystore ký Release đang ở `keystore/smartscan-release.jks` (đã có trong `.gitignore` — không bao giờ commit `local.properties` hay `*.jks`).
> - Luôn chạy các lệnh Gradle Debug/Release/Flavor **tuần tự** (tránh KSP Room `exportSchema = true` race condition).
> - Máy đã có sẵn AVD `medium_phone` (Android 16 / API 36) và Android CLI (`C:\Users\Mr Cuong\AppData\AndroidCLI\android.exe`). Lưu ý nếu `:app:connected*AndroidTest` lỗi AGP UTP vì dấu cách `Mr Cuong`, hãy khởi động emulator và chạy `adb install -r -t` + `adb shell am instrument` rồi kiểm tra `adb logcat` và tắt emulator gọn trong 1 phiên lệnh như đã làm ở `v1.7.0`.
>
> **Phạm vi Đợt 15 (`v2.0.0`, `versionCode = 15`):**
> 1. **Nhập Bài Học Tiếng Anh từ Văn Bản (`EnglishTextLessonImporter.kt` trong `domain/study/`):**
>    - Hỗ trợ tạo tài liệu học Tiếng Anh tức thì từ:
>      - File văn bản **`.txt` / `.md`** (đọc UTF-8/UTF-8 BOM qua SAF `OpenDocument` với `text/plain`, `text/markdown`, `*/*` lọc phần mở rộng).
>      - **Dán đoạn văn / bài báo tiếng Anh** (nhập Tiêu đề + Nội dung trực tiếp trong hộp thoại).
>    - Quy trình chuẩn sạch, tương thích 100% với toàn bộ tính năng Reader/PDF hiện có:
>      - Chuẩn hóa đoạn văn & tách câu bằng `TextNormalizer` + `SentenceSplitter`, chia thành 1 hoặc nhiều trang sạch (~1.800–2.200 ký tự/trang để hiển thị đẹp như trang sách).
>      - Dùng Android `Canvas` + `StaticLayout` vẽ ảnh trang đọc sạch (`pages/page_001.jpg`, ...) và ghép `document.pdf` qua `PdfBuilder` (kèm ảnh bìa), đồng thời lưu trực tiếp `PageEntity` (`ocrStatus = OcrStatus.DONE`), `ParagraphEntity` (kèm `bbox` ước lượng hợp lệ theo dòng vẽ để Overlay/Read-Along hoạt động mượt!) và `SentenceEntity` vào Room **ngay lập tức không cần chờ OCR**.
>      - Tự gắn thư mục `"Tiếng Anh"` (`DEFAULT_ENGLISH_FOLDER = "Tiếng Anh"`).
> 2. **Nhập Danh Sách Từ Vựng CSV/TSV (`VocabCsvImporter.kt` trong `domain/study/` hoặc `domain/export/`):**
>    - Parse file `.csv` và `.tsv` (hỗ trợ UTF-8 & UTF-8 BOM, chuỗi có dấu phẩy nằm trong ngoặc kép `"..."`, tự nhận diện dòng header `word,meaning,ipa,context` hoặc file 2 cột kiểu Anki/Quizlet `word,meaning`).
>    - Thêm vào `VocabRepository.importVocabItems(...)`: tự bỏ qua từ trống hoặc trùng từ đã có (so khớp không phân biệt hoa thường), trả về `VocabImportResult(importedCount, skippedDuplicateCount, invalidRowCount)`.
> 3. **Nâng cấp Tab Học Tiếng Anh (`VocabScreen` → Trung tâm Học Tiếng Anh `StudyHub`):**
>    - Giữ route `Routes.VOCAB` (để không vỡ điều hướng/deep link) nhưng nâng cấp tiêu đề thành **"Học Tiếng Anh"** với **3 phân mục** trong `SingleChoiceSegmentedButtonRow`:
>      - **`Bài học`**: Hiển thị danh sách bài đọc tiếng Anh (tự lọc các tài liệu trong thư mục `"Tiếng Anh"` / `"English"` HOẶC có nội dung OCR được `DocumentLanguageDetector` nhận diện là `EN`; kèm nút bấm mở thẳng vào `DocumentDetailScreen`, chip trạng thái số trang / đã OCR, và empty-state hướng dẫn tải bài học lên).
>      - **`Từ vựng`**: Giữ nguyên toàn bộ tìm kiếm, danh sách, nghe phát âm, thêm từ, xuất CSV/Anki + **thêm nút Nhập CSV/TSV** trên TopAppBar (hoặc thanh thao tác) với thông báo kết quả rõ ràng (*"Đã nhập X từ mới, bỏ qua Y từ trùng"*).
>      - **`Flashcard`**: Giữ nguyên thẻ lật 3D & ôn tập ngắt quãng.
>    - Nút **`+ Thêm bài học`** (FAB ở mục `Bài học` + nút hành động trên empty-state) mở **`AddEnglishLessonSheet`** với 4 tùy chọn rõ ràng:
>      1. **Tải file PDF / Ảnh bài đọc** (chọn PDF hoặc nhiều ảnh → nhập vào thư mục `"Tiếng Anh"` và mở ngay màn hình học).
>      2. **Quét trang sách tiếng Anh** (mở ML Kit Document Scanner → lưu thẳng vào `"Tiếng Anh"` và mở ngay màn hình học).
>      3. **Tải file văn bản (`.txt` / `.md`)** (dùng `EnglishTextLessonImporter` → mở thẳng màn hình Reader học ngay!).
>      4. **Dán đoạn văn tiếng Anh** (mở `PasteEnglishTextDialog` → tạo bài học & mở thẳng màn hình Reader học ngay!).
> 4. **Unit Tests + Kiểm Thử Tổng Thể E2E (Android 16 AVD):**
>    - Viết unit tests đầy đủ cho `EnglishTextLessonImporter` (tách trang/khổ/câu, văn bản dài, tiêu đề tự sinh, đầu vào rỗng), `VocabCsvImporter` (UTF-8 BOM, dấu phẩy trong ngoặc kép, TSV, 2 cột Anki/Quizlet, trùng lặp), và bộ lọc bài học tiếng Anh.
>    - Cập nhật `SmartScanE2EInstrumentedTest.kt` kiểm chứng chuỗi `v1.8.0`–`v2.0.0`: hộp thoại Onboarding lần đầu, bật/tắt Add-on Học Tiếng Anh, tạo bài học tiếng Anh từ văn bản không cần OCR, nhập từ vựng CSV, kiểm tra `adb logcat` = `0 FATAL EXCEPTION / 0 ANR`.
> 5. **Đóng Gói, Xác Minh Chữ Ký, Tài Liệu & Phát Hành `v2.0.0`:**
>    - Nâng `versionCode = 15`, `versionName = "2.0.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Xác minh `apksigner verify --verbose --print-certs` cho tất cả Release APKs (`standard` & `full`), tính SHA-256 và dung lượng thực tế.
>    - Viết `docs/TEST_REPORT_v2.0.0.md`, cập nhật `PROJECT_PLAN.md` (hoàn thành 100% Đợt 13–15) & `README.md` (mô tả rõ 2 bản `Standard ~4.5 MB` vs `Full Offline ~11 MB`, chế độ Scan-first + Add-on Học Tiếng Anh, và tính năng Upload bài học/CSV).
>    - Commit, `git push origin main`, tạo & đẩy tag `v2.0.0` (`GIT_TERMINAL_PROMPT=0`, `GCM_INTERACTIVE=never`), và báo cáo tổng kết đầy đủ kèm link tạo GitHub Release `v2.0.0` cho người dùng.

---

## ĐỢT 16 (v2.1.0) — Hotfix Khẩn Cấp & Ổn Định Nền Tảng (Share, OAuth, Zoom/Overlay, Ảnh Gốc & Bảo Mật)

- **Title:** `Đợt 16 (v2.1.0): SmartScan Reader — Sửa Triệt Để Share/OAuth/Zoom, Bảo Toàn Ảnh Gốc & Vá Bảo Mật`
- **Tag:** `SmartScanReader`, `phase-16`
- **Prompt:**

> Bạn đang triển khai **Đợt 16 (v2.1.0)** — chặng mở đầu cho chuỗi ổn định nền tảng & nâng cấp `v2.1.0` → `v2.4.0` của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 16) trước khi code.
>
> **Lưu ý môi trường & quy chuẩn chung (áp dụng trên mọi máy Windows):**
> - Tự chọn `$env:JAVA_HOME`: ưu tiên `"C:\Program Files\Android\Android Studio\jbr"`, nếu không có thì dùng `"$env:LOCALAPPDATA\Android\jdk-17"`.
> - Đảm bảo `local.properties` trỏ đúng `sdk.dir` trên máy hiện tại (tuyệt đối không commit `local.properties` hay `*.jks`). Keystore ký Release ở `keystore/smartscan-release.jks`.
> - Dùng `git` trong PATH hoặc `"$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe"`. Trước khi commit hãy kiểm tra `git status` sạch (nếu `.git/index` bị lệch do Google Drive sync mà working tree không đổi thì chạy `git reset` nhẹ trước khi `git add` đúng các file bạn đã sửa). Khi `git push`, đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - **Room `exportSchema = true`:** Luôn chạy các lệnh Gradle Debug / Test / Lint / Release / Flavor **tuần tự**, KHÔNG chạy song song nhiều task KSP. Giữ nguyên `android.enableResourceOptimizations=false` trong `gradle.properties`.
>
> **Phạm vi Đợt 16 (`v2.1.0`, `versionCode = 16`):**
>
> 1. **Sửa triệt để lỗi treo vĩnh viễn Share Intent & Cloud OAuth 2.0 Redirect + Nâng cấp toàn diện luồng Share:**
>    - **Nguyên nhân gốc đã xác minh:** Trong `AppNavGraph.kt` (`L175-188` & `L211-220`), `LaunchedEffect(incomingShareIntent)` và `LaunchedEffect(oauthRedirectUri)` gọi `onConsume...()` (đặt `MutableStateFlow` về `null`) *trước* khi chạy tác vụ `suspend` trên IO/Network, làm Compose recompose với key `null` ở frame kế tiếp và **tự hủy coroutine giữa chừng**, khiến `shareBusyMessage` kẹt mãi trên `BusyProgressDialog` (`dismissOnBackPress = false`).
>    - **Giải pháp kiến trúc:** Tạo `AppSessionViewModel` (scoped theo Activity, sống sót qua xoay màn hình!) để quản lý toàn bộ trạng thái & coroutine cho: Incoming Share (`sharePayload`, `shareBusyMessage`, `sharePostScanDraft`, `pendingShareSafCreate`, `shareJob` có thể hủy), OAuth 2.0 Callback (`handleOAuthRedirect`), và In-App Auto-Update (`autoUpdateInfo`, `autoDownloadState`, `autoDownloadJob`). Dùng `Channel(Channel.BUFFERED)` hoặc truyền trực tiếp lệnh từ `MainActivity` vào `AppSessionViewModel` (hoặc `onConsume` *sau khi* đã launch trên `viewModelScope` với `try { ... } finally { ... }`), đảm bảo KHÔNG BAO GIỜ tự hủy hoặc kẹt `BusyProgressDialog`.
>    - **Sửa `MainActivity.kt`:** Không chặn vĩnh viễn cùng 1 file khi người dùng share/mở lại trong cùng phiên `singleTop` (chỉ chống xử lý lặp khi recreate bằng `savedInstanceState != null`, không dùng `lastHandledShareFingerprint` chặn `onNewIntent`).
>    - **Mở rộng `AndroidManifest.xml` & `IncomingShareHandler.kt`:**
>      - Hỗ trợ nhận PDF gửi với MIME `application/octet-stream` hoặc `*/*` (thêm hàm sniff magic bytes `%PDF-` trong `IncomingShareHandler`/`IncomingShareValidator`).
>      - Hỗ trợ `ACTION_SEND_MULTIPLE` cho nhiều PDF hoặc hỗn hợp ảnh + PDF (nếu nhiều PDF thì nhập tuần tự hoặc hiển thị danh sách rõ ràng; nếu toàn ảnh giữ nguyên `IncomingShareSheet`).
>      - Hỗ trợ ảnh `.heic` / `.heif` (nhận diện phần mở rộng & chuyển đổi/giải mã sạch bằng `ImageDecoder`/`BitmapFactory` khi cần thay vì gán sai đuôi `.jpg`).
>      - Hỗ trợ nhận chia sẻ file `.txt`/`.md` và `ACTION_SEND` `text/plain` → đề xuất tạo nhanh bài học trong StudyHub (hoặc tài liệu văn bản) bằng `EnglishTextLessonImporter`.
>      - Thêm callback tiến độ từng ảnh/file khi đọc share + cho phép nút **Hủy** trên hộp thoại chờ nhận tệp chia sẻ (`BusyProgressDialog` nhận tùy chọn `onCancel: (() -> Unit)? = null`).
>      - Khi xác nhận nhập ảnh/PDF từ Share: tôn trọng `appSettings.pdfQualityPreset` và chạy `SmartTitleGenerator` / `AiDocumentNamingService` (khi bật `autoNameAfterScan`) đồng bộ với luồng Scan.
>    - **Sửa `IncomingShareSheet.kt`:** Đổi `selectedDocId` thành `remember(payload.sessionId)` (không bị reset khi Room cập nhật nền); bọc bố cục ảnh bằng scroll hợp lý + `navigationBarsPadding()` để không bị cắt nút trên màn hình ngang/nhỏ.
>
> 2. **Sửa Viewer Zoom/Overlay & Bảo Toàn Chất Lượng Ảnh Gốc + Chống OOM + Ghi File Nguyên Tử:**
>    - **`DocumentDetailScreen.kt` (`ZoomablePageImage` `L1557-1619`):** Chỉ gọi `change.consume()` khi `pointerCount >= 2` hoặc tổng khoảng kéo vượt `viewConfiguration.touchSlop`, để sự kiện chạm đứng yên vẫn đi tới `detectTapGestures` → khôi phục hoàn toàn **double-tap để thu nhỏ** và **chạm chọn khổ OCR Overlay khi đang phóng to**.
>    - **`ImageFilterProcessor.kt`:**
>      - Sửa `decodeSampledBitmap` (`L644-655`): chọn lũy thừa 2 lớn nhất sao cho kích thước giải mã vẫn `>= maxDimension`, sau đó scale chính xác xuống `maxDimension` bằng `Bitmap.createScaledBitmap` (tránh giảm 16× pixel như ảnh 2800×3800 tụt về 700×950 px).
>      - Không phá hủy/ghi đè giảm chất lượng `originalFile` trong `autoDeskewFileIfNeeded` và `rotateImageFile` (giữ độ phân giải gốc & tránh cắt góc khi xoay góc nhỏ; deskew áp dụng lên bản hiển thị hoặc giữ canvas mở rộng hợp lý, chỉ giảm kích thước nếu thật sự vượt giới hạn an toàn như >3600 px).
>      - Giảm đỉnh RAM trong `applySharpTextPixels` / `applyUnsharpMaskLuminance` / `applyBlackAndWhitePixels`: dùng `ByteArray` cho kênh luminance (`lum`/`horiz`/`blur`) và tái sử dụng mảng in-place thay vì giữ 8 mảng `IntArray`/`FloatArray` song song (~310 MB → <80 MB).
>      - Sửa `writeBitmapAtomically`, `copyAtomically` (và tương tự ở `PdfBuilder.kt`, `SearchablePdfExporter.kt`, `BilingualPdfExporter.kt`): tạo file tạm tên duy nhất (`File.createTempFile`), gọi `fd.sync()`, và `renameTo(destinationFile)` trực tiếp **không** gọi `destinationFile.delete()` trước (fallback copy chỉ khi `renameTo` trả `false`). Xóa biến `matrix` thừa.
>    - **`ImageQualityAnalyzer.kt`:** Sửa `ImageQualityResult.fromPersisted` (`L71-88`) khớp 100% logic của `analyzePixels` (`BLURRY in parsedIssues || score < 42 -> BLURRY`, `score < 65 || parsedIssues.isNotEmpty() -> BORDERLINE`), và chuẩn hóa kích thước bitmap phân tích về đúng `700 px` (không phụ thuộc bước nhảy lũy thừa 2).
>    - **Xoay trang (`DocumentRepository.rotatePage` & `DocumentDetailViewModel.rotatePage` & `DocumentDetailScreen`):** Khi xoay trang 90°, xóa (hoặc xoay chuẩn 90° tọa độ) `ParagraphEntity` OCR cũ & reset `ocrStatus = NONE` nếu xóa, đồng thời đưa `rotationDegrees` và `lastModified` vào Coil `memoryCacheKey` / `diskCacheKey` để giữ-so-sánh `"So sánh"` luôn hiện đúng ảnh đã xoay.
>
> 3. **Vá Bảo Mật, Chống Crash Adapter AI & Auto Backup:**
>    - **`SecretCipher.kt`:** Không bao giờ hạ cấp âm thầm về `PassThroughSecretCipher` trên Android production (chỉ dùng `PassThroughSecretCipher` khi inject từ JVM test). Xử lý khởi tạo Keystore lười (lazy retry), bắt `KeyPermanentlyInvalidatedException` / `AEADBadTagException` / `KeyStoreException` rõ ràng (không crash uncaught khi `encrypt`, và không nuốt âm thầm thành `""` mà có kết quả phân biệt/log cảnh báo).
>    - **`SettingsScreen.kt` & `SettingsViewModel.kt` (Export AI có mật khẩu):** Chuyển trạng thái chờ xuất SAF (`pendingExportPassword` hoặc payload JSON đã mã hóa sẵn + cờ `requireEncryption`) vào `SettingsViewModel` (sống qua xoay màn hình) theo nguyên tắc **fail-closed**: nếu người dùng bật mã hóa mà mất mật khẩu/payload thì hủy và báo lỗi, tuyệt đối không ghi plaintext JSON.
>    - **`OpenAiCompatibleAdapter.kt`, `AnthropicAdapter.kt`, `GeminiClient.kt`:** Đưa toàn bộ `Request.Builder().url(...).header(...)...build()` vào bên trong `runCatching` (và validate URL/header đầu vào) để không bao giờ crash app khi nhập sai Base URL / ký tự lạ trong API key/header.
>    - **`SettingsDataStore.kt` & `AiServiceGateway.kt`:** Trong `setAiProviders()`, chỉ đồng bộ `KEY_GEMINI_API_KEY` từ provider Gemini **đang bật (`enabled = true`)**, ngược lại xóa rỗng `KEY_GEMINI_API_KEY = ""`. Trong `AppSettings`, chỉ fallback về `geminiApiKey` legacy khi `aiProviders.isEmpty()`. Trong `AiServiceGateway.resolveCandidates`, luôn giải mã `cfg.encryptedApiKey` của từng provider (không ghi đè key của `legacy-gemini` bằng `settings.geminiApiKey`).
>    - **Backup XML & FileProvider:** Loại trừ `files/documents/` (và cân nhắc `smartscan_reader.db` vì đã có Backup `.zip` riêng) trong `res/xml/backup_rules.xml` & `res/xml/data_extraction_rules.xml`; xóa `<cache-path name="incoming_shares" ... />` không dùng trong `res/xml/file_paths.xml`.
>
> 4. **Xóa Độ Trễ 4 Giây UI, Dọn Tác Vụ Main-Thread, Giữ Trạng Thái Xoay Màn Hình & Sửa Lỗi UI Nhỏ:**
>    - **Không chặn điều hướng bởi Snackbar:** Trong `VocabScreen.kt` (`L205`) và `AppNavGraph.kt` (`L145, 537, 571, 613, 650`), chạy `showSnackbar` trong `launch { ... }` không chặn, điều hướng `navController.navigate` / mở SAF / mở Share ngay lập tức.
>    - **Đẩy tác vụ nặng khỏi Main thread:** Chuyển `AiConfigPortability` (120k PBKDF2 + Keystore), `VocabCsvExporter.exportToFile`, `IncomingShareHandler.cleanupSession`/`cleanupStaleSessions`, `deleteRecursively`, `ContentResolver` queries, và `VocabViewModel.lessonsFlow` (`.flowOn(Dispatchers.Default)`) sang `Dispatchers.Default`/`Dispatchers.IO`. Đổi `importAiConfigJson` thành `suspend` để chờ lưu DataStore xong trước khi báo thành công.
>    - **One-shot Events & Vòng đời xoay màn hình:** Đổi `MutableSharedFlow()` (buffer=0) sang `Channel<Event>(Channel.BUFFERED)` + `receiveAsFlow()` ở `LibraryViewModel`, `DocumentDetailViewModel`, `VocabViewModel` (dùng `trySend` khi hủy OCR). Dùng `rememberSaveable` cho `didApplyInitialPage`, `dismissedQualityWarning`, `autoTitleNoticeShown` trong `DocumentDetailScreen`; chuyển `pagePendingReplace`, `pendingSafCreate` lên ViewModel; bỏ `DisposableEffect(Unit) { onDispose { viewModel.stopTts() } }` ở `DocumentDetailScreen` & `VocabScreen` (chỉ dừng TTS khi rời route thật sự hoặc trong `ViewModel.onCleared()`).
>    - **Gộp 1 collector TTS duy nhất:** Giữ 1 `LaunchedEffect(Unit)` duy nhất trong `AppNavGraph` dùng `.map { Triple(it.ttsSpeed, it.ttsAccent, it.preferredTtsEngine) }.distinctUntilChanged()`, bỏ 2 collector trùng ở `DocumentDetailViewModel` & `VocabViewModel`.
>    - **Sửa lỗi UI nhỏ đã xác minh:** `ExportDocumentSheet` thêm `enabled = enabled` vào `.clickable`; `ReaderPane` truyền đúng `hasTextAiProvider` cho `AiSummaryHeaderCard`; `ReorderPagesSheet` key `workingPages` theo `pages.map { it.id }`; `AiProviderEditorSheet` xóa `loadedModels`/`checkStatus` khi đổi hãng & chặn lưu khi thiếu API key bắt buộc; `LibraryScreen` ẩn `NavigationBar` khi ở chế độ chọn nhiều & cho phép chọn kết quả Content Search hợp lệ; thêm `verticalScroll` + `navigationBarsPadding()` cho các sheet/dialog dễ bị cắt ở màn hình ngang (`AddEnglishLessonSheet`, `AddVocabDialog`, `TtsFixDialog`, `ReorderPagesSheet`, `QualityWarningSheet`); bọc `try/finally` cho `holdingCompareOriginal`; rethrow `CancellationException` trong `LibraryViewModel`/`VocabViewModel`/`PostScanSaveCoordinator`.
>
> 5. **Unit Tests, E2E Verification, Build Tuần Tự, Commit, Push & Bàn Giao Đợt 17:**
>    - Viết unit tests mới cho: `IncomingShareValidator`/`IncomingShareHandler` (PDF magic bytes `%PDF-`, HEIC, TXT/MD, re-share), `ImageFilterProcessor.decodeSampledBitmap` (không bị nhảy giảm phân giải quá tay), `ImageQualityResult.fromPersisted`, `SettingsDataStore.setAiProviders` (xóa stale Gemini key), `OpenAiCompatibleAdapter`/`AnthropicAdapter`/`GeminiClient` (malformed Base URL/header không crash), và `AppSessionViewModel`.
>    - Bổ sung vào `SmartScanE2EInstrumentedTest.kt` các kịch bản test thực tế: gửi `ACTION_SEND` (ảnh & PDF) và `ACTION_VIEW` PDF vào `MainActivity` (xác minh `IncomingShareSheet` hiện ra sạch, KHÔNG treo `BusyProgressDialog`, và nhập thành công), gửi OAuth redirect callback (không treo loading), Zoom + chạm Overlay, và `ActivityScenario.recreate()` không mất trang đang xem.
>    - Nâng `versionCode = 16`, `versionName = "2.1.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>      *(Nếu máy có AVD như `medium_phone`, chạy luôn `SmartScanE2EInstrumentedTest` kiểm chứng 0 crash/ANR rồi tắt emulator gọn.)*
>    - Đánh dấu xong Đợt 16 trong `PROJECT_PLAN.md`, commit & `git push origin main`.
>    - **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 17 (`v2.2.0`)** bằng `ConversationService/CreateConversation` (truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`, `model = "pro"`, `tags = @("SmartScanReader", "phase-17")`) theo đúng prompt Đợt 17 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 17 (v2.2.0) — Cloud WorkManager Bền Vững, Tối Ưu Dung Lượng Đĩa, Updater Chuẩn & Backup Schema v3

- **Title:** `Đợt 17 (v2.2.0): SmartScan Reader — Cloud WorkManager, Tối Ưu Đĩa, Updater Chuẩn & Backup v3`
- **Tag:** `SmartScanReader`, `phase-17`
- **Prompt:**

> Bạn đang triển khai **Đợt 17 (v2.2.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 17), và rà soát code từ Đợt 16 (`v2.1.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường & quy chuẩn chung:**
> - Tự chọn `$env:JAVA_HOME` (`C:\Program Files\Android\Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`. Khi `git push`, đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Kiểm tra `git status` sạch trước khi commit (không commit `local.properties` hay `*.jks`). Chạy các lệnh Gradle Debug / Test / Lint / Release / Flavor **tuần tự**.
>
> **Phạm vi Đợt 17 (`v2.2.0`, `versionCode = 17`):**
>
> 1. **Chuẩn hóa Cloud OAuth 2.0 & Hàng Đợi Tải Lên Bền Vững Bằng WorkManager:**
>    - **`CloudConnectorRegistry.kt` & `SettingsDataStore.kt`:**
>      - Thêm `Mutex` riêng cho từng `CloudProviderType` bao bọc toàn bộ luồng `withValidAccessToken` / `refreshAndPersist` (chống gửi trùng `refresh_token` làm vô hiệu hóa token xoay vòng của OneDrive/Dropbox).
>      - Cập nhật ngay biến `account` và `refreshToken` cục bộ sau khi proactive refresh thành công để lỗi 403/429/5xx sau đó không ghi đè lại token cũ vào DataStore.
>      - Đưa read-modify-write trong `SettingsDataStore.upsertCloudAccount` vào hẳn bên trong `dataStore.edit { ... }` để nguyên tử.
>      - Kiểm tra hạn dùng TTL 15 phút cho `PendingOAuthSession.createdAtMs`; không giữ lại `encryptedRefreshToken` cũ khi người dùng đăng nhập sang tài khoản khác; chỉ lưu `clientId` vào `CloudAccountConfig` khi do người dùng nhập BYOK (không đóng băng BuildConfig Client ID).
>    - **Sửa 3 Cloud Connectors & `OAuthPkceHelper`:**
>      - **OneDrive (`OAuthPkceHelper.kt` & `OneDriveConnector.kt` & `AndroidManifest.xml`):** Dùng redirect URI chuẩn `com.smartscan.reader://oauth2redirect/onedrive` cho OneDrive (tương thích Microsoft Entra ID) và giữ nguyên đúng redirect URI đã khớp trong `parseRedirectUri`; xóa `android:pathPrefix` vô hiệu ở `<data>` không có `host` trong Manifest; trong `OneDriveConnector.ensureFolder`, tra trực tiếp theo đường dẫn `GET /me/drive/root:/{name}?$select=id,name,folder`; phân trang `@odata.nextLink` kèm `$filter=folder ne null` trong `listFolders`; dùng Upload Session (với `Content-Type: application/octet-stream` cho từng chunk) để tương thích cả OneDrive cá nhân lẫn Business và lấy tên file thực do server trả về.
>      - **Dropbox (`DropboxConnector.kt` & `CloudModels.kt`):** Bổ sung chunked `upload_session` (`start`/`append_v2`/`finish`) cho file >150 MB (hoặc >8 MB); phân trang `has_more` / `list_folder/continue`; phân biệt rõ `conflict/folder` vs `conflict/file` trong `ensureFolder`; escape đầy đủ `ch.code < 0x20 || ch.code >= 0x7F` trong `escapeDropboxHeaderJson`.
>      - **Google Drive (`GoogleDriveConnector.kt`):** Bổ sung `'root' in parents` khi `parentId == null` trong `listFolders`/`ensureFolder`, phân trang `nextPageToken`, và tự động tạo lại thư mục (`ensureFolder`) nếu upload gặp 404 do `defaultFolderId` đã bị xóa trên Cloud (áp dụng tương tự cho OneDrive).
>    - **`CloudUploadManager.kt` + Android WorkManager (`androidx.work:work-runtime-ktx`):**
>      - Chuyển file tạm chờ upload từ `cacheDir/exports/` sang `filesDir/pending_uploads/` để Android không xóa mất khi offline lâu.
>      - Bảo vệ mọi thao tác đọc-sửa-ghi queue (`enqueueUpload`, `retryAllPendingAndFailed`, `retryDocument`, `clearFailedTasks`, `replaceTask`, `removeTask`) bằng `Mutex` & `dataStore.edit` nguyên tử; tự dọn file tạm cũ khi thay thế task trùng `(documentId, provider)`.
>      - Tự đặt lại mọi task kẹt ở `STATUS_UPLOADING` về `STATUS_PENDING` khi mở lại app sau crash/kill.
>      - Tích hợp `CloudUploadWorker` (`CoroutineWorker` với `NetworkType.CONNECTED` + exponential backoff) để hàng đợi tiếp tục tải lên tin cậy ngay cả khi người dùng thu nhỏ/thoát app.
>    - **`CloudSettingsSection.kt`:** Hiện nút `"Lưu Client ID"` ngay cả khi `account.isConnected == true` nếu người dùng thay đổi nội dung (hoặc khóa chỉ đọc có nút sửa rõ ràng).
>
> 2. **Tối Ưu Dung Lượng Đĩa, Sửa SAF Truncation & Đồng Bộ `PdfQualityPreset` / `PostScanSave`:**
>    - **Khử nhân đôi ảnh khi giữ bản gốc (`DocumentRepository.kt` & `PdfImportHelper.kt`):** Khi `initialFilter == PageFilter.ORIGINAL`, không tạo thêm bản copy 100% giống hệt nhau trong `pages/` — trỏ `imagePath` và `originalImagePath` cùng về file ảnh duy nhất, chỉ tạo file hiển thị riêng khi người dùng thực sự áp bộ lọc khác `ORIGINAL` (đảm bảo logic xóa file cũ kiểm tra `oldDisplayFile != originalFile` luôn an toàn). Kiểm chứng giảm ~35–45% dung lượng thư mục tài liệu.
>    - **Đồng bộ `PdfQualityPreset`:** Truyền `qualityPreset` từ `AppSettings` vào `appendScannedPages`, `replacePage`, `deletePage`, `reorderPages`, `rebuildDocumentPdf`, `PdfImportHelper`, và sửa `DocumentDetailViewModel.exportDocument` để chọn `ORIGINAL_PDF` + `HIGH` thực sự tái tạo ở mức `HIGH` khi có ảnh trang.
>    - **`SafStorageConnector.kt`:** Sửa `writeFileToDocumentUri` mở stream với mode `"rwt"` (fallback `"w"` + `channel.truncate(0L)`) để không làm hỏng file PDF ghi đè trên Android 10+; trong `saveFileToTreeUri`, chỉ ép đuôi `.pdf` khi `mimeType == "application/pdf"`.
>    - **`PostScanSaveCoordinator.kt` & `PostScanSaveSheet.kt`:** Khi chọn `AppOnly` + `SEARCHABLE_PDF`, thay thế nguyên tử file `doc.pdfPath` bằng bản Searchable PDF đã tạo (và xóa file tạm), đồng thời nếu chọn `AppOnly` + `ORIGINAL_PDF` nhưng thay đổi `PdfQualityPreset` so với lúc lưu thì nén lại `doc.pdfPath` theo preset mới (không bỏ rơi file rác trong `cacheDir/exports/`).
>
> 3. **Chuẩn Hóa In-App Updater & Đổi App Icon Nguyên Tử:**
>    - **`AppUpdateChecker.kt`:** Khớp ABI bằng ranh giới token regex (`(^|[^a-z0-9])<abi>([^a-z0-9]|$)` — tránh `"x86"` khớp `"x86_64"`), trả `null` nếu không có ABI/universal tương thích (không fallback bừa sang `candidatePool.first()`), không bao giờ chọn APK `debug` hoặc tự chuyển đổi `full` ↔ `standard`, kiểm tra ký tự hex trong `parseSha256Digest`.
>    - **`AppUpdateDownloader.kt` & `UpdateDialog.kt` & `AppSessionViewModel`:** Rethrow `CancellationException`, hỗ trợ hủy OkHttp Call (`invokeOnCancellation`) + xóa `.part` khi lỗi/hủy, kiểm tra `downloaded == totalBytes` khi `totalBytes > 0`, thêm `Mutex` chống xóa đụng thư mục `updatesDir`, hiện nút **"Hủy tải"** & `LinearProgressIndicator()` không xác định khi `totalBytes <= 0`, và chỉ ghi `lastUpdateCheckMs` sau khi kiểm tra cập nhật thành công (`UpdateAvailable` hoặc `UpToDate`).
>    - **`AppIconOption.kt` & `SettingsScreen.kt`:** Gọi `AppIconManager.detectActiveIcon(context)` để đồng bộ UI/DataStore với trạng thái `PackageManager` thực tế; lưu DataStore trước khi đổi alias; trên Android 13+ (API 33+) dùng `PackageManager.setComponentEnabledSettings(...)` để bật/tắt nguyên tử 1 lần.
>
> 4. **Sao Lưu & Khôi Phục Schema v3 (Mã Hóa Secrets + Tùy Chọn Sao Lưu Đầy Đủ Thư Viện):**
>    - Nâng `BackupRestoreManager.CURRENT_SCHEMA_VERSION = 3` (giữ **100% tương thích ngược** đọc được cả file backup v1 & v2).
>    - Khi người dùng bật xuất kèm API Key / OAuth Token, hỗ trợ đặt mật khẩu mã hóa **AES-256-GCM (PBKDF2WithHmacSHA256)** cho khối `secrets` trong file `.zip` (không còn ghi API Key/OAuth Token dạng plaintext khi đặt mật khẩu).
>    - Bổ sung tùy chọn **Sao lưu đầy đủ Thư viện** (đóng gói thêm `documents.json` + ảnh trang/PDF + bảng OCR vào `.zip` có kiểm tra giới hạn an toàn, kèm chế độ gộp không ghi đè tài liệu hiện có khi khôi phục) bên cạnh **Sao lưu nhẹ (Cài đặt + Từ vựng + Cache dịch)**.
>    - Khi khôi phục: đánh dấu `hasCompletedOnboarding = true` đúng theo `englishStudyAddonEnabled` (không bị `OnboardingResolver` ghi đè lại ở lần mở sau), kích hoạt `AppIconManager.applyIcon(...)` nếu có `Context`, xác thực lại quyền persistable URI cho `safDefaultTreeUri` (nếu máy mới chưa có quyền thì xóa rỗng và nhắc người dùng chọn lại), và tránh `setGeminiApiKey` ghi đè sai key khi đã có `aiProviders`.
>
> 5. **Unit Tests, Build Tuần Tự, Commit, Push & Bàn Giao Đợt 18:**
>    - Viết unit tests cho: `CloudConnectorRegistry` (concurrent refresh Mutex + giữ token mới khi gặp 5xx + TTL session), `CloudUploadManager` (reset `STATUS_UPLOADING` khi khởi động + concurrent enqueue), `OneDriveConnector` / `DropboxConnector` / `GoogleDriveConnector` (pagination, path lookup, header control-char escape, 404 folder recreate), `AppUpdateChecker` (ABI boundary, no debug/edition cross-fallback), `AppUpdateDownloader` (truncation check), `BackupRestoreManager` v3 (encrypted secrets, full library round-trip, tương thích ngược v1/v2, onboarding sync), và disk deduplication trong `DocumentRepository`.
>    - Nâng `versionCode = 17`, `versionName = "2.2.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Đánh dấu xong Đợt 17 trong `PROJECT_PLAN.md`, commit & `git push origin main`.
>    - **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 18 (`v2.3.0`)** bằng `ConversationService/CreateConversation` (truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`, `model = "pro"`, `tags = @("SmartScanReader", "phase-18")`) theo đúng prompt Đợt 18 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 18 (v2.3.0) — Tìm Kiếm FTS5 Tiếng Việt, Chuẩn Hóa Đa AI + NLP Tiếng Việt & Bộ Công Cụ PDF Pro

- **Title:** `Đợt 18 (v2.3.0): SmartScan Reader — FTS5 Tiếng Việt, Đa AI Chuẩn Mực & PDF Pro (Split/Insert/Sign)`
- **Tag:** `SmartScanReader`, `phase-18`
- **Prompt:**

> Bạn đang triển khai **Đợt 18 (v2.3.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 18), và rà soát code từ Đợt 16–17 (`v2.1.0`–`v2.2.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường & quy chuẩn chung:**
> - Tự chọn `$env:JAVA_HOME` (`C:\Program Files\Android\Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`. Khi `git push`, đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Kiểm tra `git status` sạch trước khi commit (không commit `local.properties` hay `*.jks`). Chạy các lệnh Gradle Debug / Test / Lint / Release / Flavor **tuần tự** (đặc biệt vì Đợt này có Room Migration `v2 → v3` và `exportSchema = true`, hãy đảm bảo file schema `app/schemas/.../3.json` được commit sạch).
>
> **Phạm vi Đợt 18 (`v2.3.0`, `versionCode = 18`):**
>
> 1. **Tìm Kiếm Toàn Văn FTS4/FTS5 Tiếng Việt Có Dấu & Không Dấu + Tối Ưu Room (`v2 → v3`):**
>    - Tạo Room Migration `MIGRATION_2_3` (`AppDatabase.SCHEMA_VERSION = 3`):
>      - Bổ sung bảng chỉ mục tìm kiếm toàn văn (`paragraphs_fts` dùng `@Fts4` với `tokenizer = FtsOptions.TOKENIZER_UNICODE61` hoặc FTS + cột chuẩn hóa `normalizedText` không dấu chữ thường) và tự động backfill dữ liệu `paragraphs` hiện có trong migration + cập nhật đồng bộ khi OCR / sửa khổ văn / dịch khổ văn.
>      - Hỗ trợ tìm **tức thì (<10 ms)** cả có dấu lẫn không dấu, không phân biệt hoa/thường tiếng Việt (`"quyet dinh"` hoặc `"quyết định"` đều khớp `"QUYẾT ĐỊNH"` và `"Quyết định"`).
>      - Đưa bộ lọc thư mục (`selectedFolder`, gồm cả `FOLDER_FILTER_UNCATEGORIZED`) vào thẳng mệnh đề `WHERE` của SQL **trước** `LIMIT` (không bao giờ rơi mất kết quả trong thư mục đang chọn).
>      - Cho phép `LibraryViewModel.contentSearchFlow` cập nhật live khi có trang OCR mới hoàn tất (observe trigger nhẹ từ `OcrDao`), và tối ưu `FullTextSearchHelper.buildSnippet` (hoist `WHITESPACE_REGEX`, chuẩn hóa khoảng trắng cả `query`).
>    - **Tối ưu an toàn & hiệu năng Room DAO:**
>      - Thay `@Insert(onConflict = OnConflictStrategy.REPLACE)` trên các bảng cha (`DocumentDao`, `OcrDao`) sang `@Upsert` để tránh vô tình kích hoạt `ON DELETE CASCADE` mất dữ liệu con.
>      - Xóa vòng lặp N+1 `deleteSentencesForParagraph` thừa (dựa vào `ON DELETE CASCADE` hoặc 1 câu lệnh bulk), bọc `clearPageOcr` trong `@Transaction`, bổ sung bulk query `getParagraphsForDocument`/`getSentencesForDocument` cho `OcrRepository.getDocumentExportPages`, dùng 1 câu bulk `UPDATE` trong `DocumentDao.deletePageAndReindex`.
>
> 2. **Chuẩn Hóa Toàn Diện Đa AI Provider & Nâng Cấp NLP Tiếng Việt / Tiếng Anh:**
>    - **Đa AI Provider (`GeminiClient`, `OpenAiCompatibleAdapter`, `AnthropicAdapter`, `AiServiceGateway`, `AiPrompts`, `AiDocumentNamingService`):**
>      - Sửa `GeminiParagraphDto.box2d` thành `List<Double>?` (kèm helper tự làm tròn về `Int` và tự quy đổi tọa độ `0..1` sang `0..1000`) → tương thích hoàn hảo Vision OCR trên GPT-4o, Claude, Pixtral, Qwen-VL.
>      - Kiểm tra `finishReason` (`SAFETY`, `RECITATION`, `PROHIBITED_CONTENT`, `MAX_TOKENS`) trong `GeminiClient` và `stop_reason == "max_tokens"` trong `AnthropicAdapter` để báo lỗi/chuyển provider dự phòng thay vì trả rỗng im lặng.
>      - Bổ sung HTTP `402` (OpenRouter/DeepSeek hết credit) vào `AiRequestException.isRetryableFallbackError` và `SerializationException` vào `AiServiceGateway.shouldFallbackForError`.
>      - Trong `OpenAiCompatibleAdapter` & `AnthropicAdapter`: thay mọi `.jsonObject`/`.jsonArray` dễ crash khi gặp `JsonNull` sang safe cast (`as? JsonObject` / `as? JsonArray`); mở rộng retry bỏ `response_format` cho HTTP `400`/`422`; không gửi `temperature` với reasoning models (`o1`/`o3`/`o4`/`gpt-5`); hỗ trợ phân trang `listModels` Anthropic.
>      - Sửa `AiServiceGateway.synthesizeSpeech`: chỉ áp dụng `customEndpoint` cho provider chính (không gửi API key của provider dự phòng sang `customEndpoint`), và hỗ trợ custom TTS endpoint không cần API key khi `effectiveProviderConfigs()` rỗng; sửa `AiDocumentNamingService` tự fallback về `TEXT_TRANSLATE_NAME` cho provider chỉ hỗ trợ Text (như DeepSeek) khi trang 1 có text ngắn (<40 ký tự).
>      - Trong `AiPrompts`/`AiJsonUtils`: không chấp nhận chuỗi JSON vỡ (bắt đầu bằng `{`/`[`) làm bản dịch/tóm tắt lưu vào DB — ném `SerializationException` để kích hoạt fallback; bỏ trùng lặp prompt/parser trong `GeminiClient`; dùng `Base64.getMimeDecoder()`.
>      - Chuyển toàn bộ lệnh gọi OkHttp từ `.execute()` chặn luồng sang `suspendCancellableCoroutine` + `call.enqueue` + `invokeOnCancellation { call.cancel() }`, rethrow `CancellationException` trong `AiServiceGateway`, và dùng chung **1 `OkHttpClient` gốc** (chia sẻ connection/thread pool) cho cả AI, Cloud, Updater. Dọn dead code (`GeminiOcrEngine` thừa, trường Gemini legacy không dùng trong `SettingsViewModel`).
>      - Cải thiện `AiConfigPortability`: chuẩn hóa URL/model & chống trùng `id` ở cả 2 chế độ gộp/thay thế, xác thực `kdf`/`cipher` khi giải mã, xóa mảng `password`/`keyBytes` trong `finally`.
>    - **Tinh chỉnh NLP Tiếng Việt & Bố Cục OCR:**
>      - `DocumentLanguageDetector.kt`: chuẩn hóa `Normalizer.Form.NFC`, bổ sung đầy đủ 18 ký tự có dấu của `ă`/`ơ`/`ư` vào `VIETNAMESE_STRONG_CHARS`, xóa `"chủ tịch"` chết và các từ ngắn gây nhiễu tiếng Anh (`"an"`, `"so"`, `"to"`, `"can"`), đối chiếu cụm từ theo ranh giới từ.
>      - `TextNormalizer.kt`: nhận diện văn bản tiếng Việt để không dán dính từ ghép xuống dòng (`kinh tế-\nxã hội` không biến thành `kinh tếxã hội`), giữ đúng dấu gạch nối của tiền tố tiếng Anh phổ biến (`well-`, `long-`, `self-`, `non-`).
>      - `SentenceSplitter.kt`: bổ sung viết tắt tiếng Việt (`TP.`, `TS.`, `ThS.`, `GS.`, `PGS.`, `KS.`, `BS.`, `VD.`, `Q.`, `P.`, `TX.`, `TT.`, `STT.`), không cắt tiêu đề đánh số (`1. Mở đầu`, `Điều 1. Phạm vi`), dùng `Locale.ROOT`.
>      - `SmartTitleGenerator.kt`: loại trừ `Mã số`, `Số ĐT`, `Số TK`, `Số nhà`, `Số lượng` khỏi `DOC_NUMBER_REGEX`; so khớp tiêu đề cơ quan (`Sở `, `Bộ `, `Phòng `) có xét dấu tiếng Việt để không xóa nhầm `"Số liệu..."`/`"Phong cách..."`/`"So..."`; giữ đúng dấu tiếng Việt sau `"Về việc"` khi `stripAccents = false`; kiểm tra ngày hợp lệ bằng `LocalDate.of(...)` và hỗ trợ thêm ngày ISO (`YYYY-MM-DD`) & ngày tiếng Anh (`21 Dec 2026`).
>      - `ReadingOrderSorter.kt`: không hủy sắp xếp cả trang chỉ vì 1 block thiếu bbox; yêu cầu đủ mật độ/chiều cao cột theo dải (band-based) mới bật chế độ 2 cột để không bị lỗi ở trang hành chính có header 2 bên.
>
> 3. **Sửa Lỗi Xuất PDF/CSV & Bổ Sung Bộ Công Cụ PDF Pro (Split / Insert / Signature & Stamp):**
>    - **Xuất file chuẩn in ấn:**
>      - `BilingualPdfExporter.kt`: tách các khổ văn dài quá 1 trang A4 (không cắt cụt bản dịch tiếng Việt), chống rớt tiêu đề `"Trang X"` mồ côi cuối trang, đồng bộ chính xác `TextPaint`/chiều rộng giữa bước đo và bước vẽ; cả `BilingualPdfExporter` và `PlainTextExporter` tự ghép bản dịch từng câu (`SentenceEntity.translatedText`) khi `paragraph.translatedText` chưa có.
>      - `SearchablePdfExporter.kt`: dùng binary search chọn cỡ chữ lớp text ẩn và phân bổ đều `lineHeight` không chồng chéo baseline khi văn bản dày.
>      - `VocabCsvExporter.kt`: chống CSV Formula Injection (chèn tiền tố an toàn với ô bắt đầu bằng `=`, `+`, `-`, `@`, `\t`), làm sạch tên file & ghi nguyên tử.
>    - **Bộ công cụ PDF Pro trong `DocumentDetailScreen` & `DocumentRepository`:**
>      - **Tách trang PDF (`splitDocument`):** Chọn các trang hoặc nhập khoảng trang (ví dụ `1-3, 5`) để tách thành một tài liệu PDF mới trong thư viện (tùy chọn giữ nguyên hoặc xóa trang đã tách ở tài liệu gốc).
>      - **Chèn trang vào vị trí bất kỳ (`insertPagesAt`):** Cho phép chèn ảnh từ thư viện, quét trang mới hoặc chèn từ PDF khác vào **trước/sau trang đang xem** (thay vì chỉ nối cuối).
>      - **Chữ ký tay & Con dấu ngày (`SignatureStampOverlay`):** Bảng vẽ chữ ký bằng tay mượt (`Canvas` Path + lưu nhiều chữ ký tái sử dụng dạng PNG trong suốt ở `filesDir/signatures/`) hoặc con dấu ngày nhanh (`dd/MM/yyyy`), cho phép kéo/phóng to đặt lên đúng vị trí trên trang PDF rồi áp vĩnh viễn vào trang hiển thị & tái tạo PDF (vẫn giữ `originalImagePath` để khôi phục nếu cần!).
>
> 4. **Unit Tests, Build Tuần Tự, Commit, Push & Bàn Giao Đợt 19:**
>    - Viết unit tests cho: `AppDatabaseMigrationTest` (`v1 → v2 → v3` + FTS tiếng Việt có dấu/không dấu + lọc thư mục SQL), `AiAdaptersTest`/`GeminiClientTest`/`AiServiceGatewayTest` (float `box_2d`, `finishReason`, `JsonNull`, HTTP `402`, `SerializationException` fallback, reasoning model không gửi `temperature`, `customEndpoint` không rò key), `DocumentLanguageDetector`/`TextNormalizer`/`SentenceSplitter`/`SmartTitleGenerator`/`ReadingOrderSorter` (các ca tiếng Việt mới), `BilingualPdfExporter` (đoạn dài >1 trang + dịch từng câu) & `VocabCsvExporter` (chống formula injection), và `DocumentRepository.splitDocument` / `insertPagesAt` / áp chữ ký.
>    - Nâng `versionCode = 18`, `versionName = "2.3.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Đánh dấu xong Đợt 18 trong `PROJECT_PLAN.md`, commit & `git push origin main`.
>    - **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 19 (`v2.4.0`)** bằng `ConversationService/CreateConversation` (truyền `projectId = $env:ANTIGRAVITY_PROJECT_ID`, `model = "pro"`, `tags = @("SmartScanReader", "phase-19")`) theo đúng prompt Đợt 19 trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 19 (v2.4.0) — StudyHub 2.0, TTS AudioFocus, Flashcard SM-2, ViewModel Tests & Phát Hành `v2.4.0`

- **Title:** `Đợt 19 (v2.4.0): SmartScan Reader — StudyHub 2.0, TTS AudioFocus, Flashcard SM-2 & E2E v2.4.0`
- **Tag:** `SmartScanReader`, `phase-19`
- **Prompt:**

> Bạn đang triển khai **Đợt 19 (v2.4.0)** — chặng hoàn thiện chuỗi nâng cấp `v2.1.0` → `v2.4.0` của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 19), và rà soát code từ Đợt 16–18 (`v2.1.0`–`v2.3.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường & quy chuẩn chung:**
> - Tự chọn `$env:JAVA_HOME` (`C:\Program Files\Android\Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`. Khi `git push`, đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Kiểm tra `git status` sạch trước khi commit (không commit `local.properties` hay `*.jks`). Keystore ký Release ở `keystore/smartscan-release.jks`.
> - Chạy các lệnh Gradle Debug / Test / Lint / AndroidTest / StandardRelease / FullRelease **tuần tự** (Đợt này có Room Migration `v3 → v4`, đảm bảo commit schema `app/schemas/.../4.json`).
> - Nếu máy có AVD (như `medium_phone`, Android 16 API 36), chạy trọn bộ Instrumented E2E bằng `adb install -r -t` + `adb shell am instrument`, kiểm tra `adb logcat` = `0 FATAL EXCEPTION / 0 ANR`, rồi tắt emulator gọn.
>
> **Phạm vi Đợt 19 (`v2.4.0`, `versionCode = 19`):**
>
> 1. **Hoàn Thiện TTS, Shadowing, AI Voice & AudioFocus:**
>    - **`EnglishTtsManager.kt`:**
>      - Sửa bug tắt lặp Shadowing (`setShadowingRepeat(RepeatCount.ONCE)`): lưu `wasPausing` *trước* `_state.update` rồi gọi `stop()` khi đang nghỉ.
>      - Đánh dấu `@Volatile` và gán `lastUtteranceId` (trong khóa `utteranceMeta`) *trước* khi gọi `engine.speak(...)`; kiểm tra giá trị trả về `TextToSpeech.ERROR` để báo lỗi sạch thay vì treo `isSpeaking = true`.
>      - Thêm `initGeneration` đơn điệu bảo vệ `OnInitListener` trước `shutdown()` / `reinitializeWithEngineSelection()`; hủy `shadowingJob`/`aiSynthesisJob` khi reinit và hủy `managerScope` trong `shutdown()`.
>      - Tích hợp **Android `AudioFocus`** (`AudioFocusRequest` với `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, API 26+) cho cả Device TTS và AI Voice playback, tự trả focus khi xong/dừng/lỗi.
>    - **`AiVoiceTtsManager.kt` & `ReadAlongCaptionBar.kt`:**
>      - Đồng bộ toàn bộ trạng thái `AndroidWavAudioPlayer.mediaPlayer` an toàn luồng (chống race giữa Main và `clearCache` trên IO).
>      - Đưa `(providerId, providerType, effectiveAudioModel)` vào `computeCacheKey` (không phát nhầm cache giữa các hãng/model AI); dùng tên `.tmp` duy nhất có dọn lỗi; loại trừ `targetFile` khỏi `evictIfNeeded`; chỉ gọi `pcmToWav` khi bytes thực sự là raw PCM (kiểm tra `isWavFormat(rawBytes)` thay vì tin mù `mimeType.contains("wav")`, tránh tạo nhiễu với OGG/Opus/AAC).
>      - Sửa `ReadAlongCaptionBar` hiển thị đúng tốc độ thực (`0.6x` / `0.75x` / `1.0x` / `1.25x`) thay vì cứng `"1.0x"`.
>
> 2. **Nâng Cấp Dịch Thuật, Sổ Tay Từ Vựng & StudyHub 2.0:**
>    - **`TranslationRepository.kt` & `MlKitTranslator.kt`:**
>      - Tự động nâng cấp bản dịch cache `MLKIT_OFFLINE` khi người dùng đã cấu hình AI Online; thêm `forceRefresh` cho `lookupWordInContext`; giữ đúng tên hãng AI trong `explainSentence` (không ghi cứng `GEMINI`); dùng `@Transaction` / partial update để `translateSentence` không bao giờ ghi đè `explanationJson = null`; thêm cơ chế cắt tỉa LRU (ví dụ giữ tối đa 5.000 dòng theo index `updatedAt`) trong `TranslationDao`.
>      - Trong `MlKitTranslator.kt` (flavor `full`): đóng & xóa `translator` đang cache bên trong `deleteModel()`, bảo vệ vòng đời bằng `Mutex`, rethrow `CancellationException`.
>    - **Room Migration `v3 → v4` (`VocabEntity` & `VocabDao` & `VocabRepository`):**
>      - Thêm cột `normalizedWord` (Kotlin `word.trim().lowercase(Locale.ROOT)`) kèm chỉ mục **`UNIQUE`** (loại bỏ full-scan O(N²) trong `findByWordIgnoreCase` và chống race lưu trùng từ), đồng thời thêm cột **SM-2 Spaced Repetition**: `easeFactor: Float = 2.5f`, `intervalDays: Int = 0`, `lapses: Int = 0` (backfill `normalizedWord` an toàn khi migrate dữ liệu cũ, xử lý gọn trường hợp đã lỡ có từ trùng hoa/thường trong DB cũ).
>      - Bổ sung `@Upsert` batch `upsertAll(entries: List<VocabEntity>)` trong `@Transaction` cho `VocabRepository.importVocabItems`; bọc `saveWord`/`recordReview` trong `runCatching`; giữ `reviewCount.coerceAtLeast(0)`.
>      - Cải tiến `VocabCsvImporter.kt`: kiểm tra `looksLikeIpa(c2)` ở nhánh ≥4 cột không header, cho phép khoảng trắng trước ngoặc kép `"..."`, và hỗ trợ thêm dấu phân cách `;` (Excel khu vực châu Âu/VN).
>    - **`EnglishTextLessonImporter.kt` & StudyHub Import từ URL / Share Text:**
>      - Nâng cấp phân trang theo **chiều cao thực tế ước tính / số dòng & khoảng cách đoạn** (không bao giờ tràn cắt chữ hay sinh bbox `1.0f..1.0f` với thơ, hội thoại, danh sách ngắn).
>      - Bọc lưu `document + pages + paragraphs + sentences` trong 1 `@Transaction` nguyên tử (không để lại ghost document khi lỗi) và luôn đóng `InputStream` an toàn ngay đầu `importFromStream`.
>      - Bổ sung nguồn nhập mới trong `AddEnglishLessonSheet`: **Nhập bài đọc từ URL bài báo tiếng Anh** (`WebArticleLessonImporter` — tải HTML bằng `OkHttpClient` dùng chung, trích xuất tiêu đề + nội dung bài viết sạch, tạo bài học tức thì qua `EnglishTextLessonImporter` và mở thẳng Reader).
>      - Thống nhất tùy chọn Smart Naming / Post-Scan cho PDF/ảnh nhập từ StudyHub.
>
> 3. **Flashcard SM-2, Lọc Theo Bài Học & Thống Kê Học Tập (`VocabScreen` & `VocabViewModel`):**
>    - Nâng cấp `FlashcardReviewTab` lên **4 mức đánh giá SM-2** (**Quên** / **Khó** / **Tốt** / **Dễ**) hiển thị sẵn khoảng thời gian ôn kế tiếp trên từng nút (`10 phút` / `1 ngày` / `3 ngày` / `6 ngày`...), chặn nhấn đúp nhanh `answerFlashcard`, cập nhật động danh sách thẻ đến hạn (không đóng băng timestamp cũ).
>    - Thêm bộ lọc từ vựng **theo tài liệu / bài học nguồn** và thẻ tóm tắt tiến độ học tập gọn đẹp (**Số từ đến hạn hôm nay**, **Đã thuộc**, **Chuỗi ngày ôn tập / Streak** lưu nhẹ trong `SettingsDataStore`).
>
> 4. **Mở Rộng Unit Tests (ViewModel Suite), E2E Verification & Phát Hành `v2.4.0`:**
>    - Viết bộ JVM Unit Tests mới cho các ViewModel & điều phối trọng yếu (hiện đang 0%): `LibraryViewModelTest`, `DocumentDetailViewModelTest`, `VocabViewModelTest`, `SettingsViewModelTest`, `PostScanSaveCoordinatorTest`, cùng unit tests cho SM-2 scheduler, `AppDatabaseMigrationTest` (`v1 → v2 → v3 → v4`), `EnglishTtsManager` shadowing/guard logic, `AiVoiceTtsManager` provider cache key, `TranslationRepository` offline upgrade & `explanationJson` safety, `EnglishTextLessonImporter` nhiều đoạn ngắn, `WebArticleLessonImporter`.
>    - Cập nhật `SmartScanE2EInstrumentedTest.kt` kiểm chứng tổng thể chuỗi `v2.1.0`–`v2.4.0`: Share Intent (ảnh & PDF), Zoom + Overlay, FTS5 tìm tiếng Việt không dấu, Split/Insert PDF, Flashcard SM-2, xoay màn hình, `0 FATAL EXCEPTION / 0 ANR`.
>    - Nâng `versionCode = 19`, `versionName = "2.4.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Xác minh chữ ký `apksigner verify --verbose --print-certs` cho đủ 6 Release APKs (`standard` & `full`), tính SHA-256 và đo dung lượng thực tế.
>    - Viết `docs/TEST_REPORT_v2.4.0.md`, cập nhật `PROJECT_PLAN.md` (hoàn thành 100% Đợt 16–19) & `README.md` (cập nhật tính năng mới `v2.1.0`–`v2.4.0`).
>    - Commit, `git push origin main`, tạo & đẩy tag `v2.4.0` (`GIT_TERMINAL_PROMPT=0`, `GCM_INTERACTIVE=never`), và báo cáo tổng kết đầy đủ toàn bộ chuỗi nâng cấp `v2.1.0` → `v2.4.0` kèm link tạo GitHub Release `v2.4.0` cho người dùng.

---

## ĐỢT 20 (v2.5.0) — Sửa Lỗi Lõi Scan, Nâng Chất Lượng Ảnh 300 DPI, Chỉnh Tay, Watermark & Xuất JPG/Ảnh Dài

- **Title:** `Đợt 20 (v2.5.0): SmartScan Reader — Nâng Chất Lượng Ảnh 300 DPI, Chỉnh Tay, Watermark & Xuất JPG/Ảnh Dài`
- **Model đề xuất:** `gemini-4-neon-high` (*Gemini 4 Neon — High*)
- **Tag:** `SmartScanReader`, `phase-20`
- **Prompt:**

> Bạn đang triển khai **Đợt 20 (v2.5.0)** — chặng mở đầu chuỗi nâng cấp **Chuẩn Scan Pro & Lõi PDF Nén Sâu (`v2.5.0` → `v2.8.0`)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 20), và rà soát code hiện tại từ `v2.4.0` trước khi bắt đầu.
>
> **Lưu ý môi trường & quy chuẩn chung:**
> - Tự chọn `$env:JAVA_HOME` (`C:\Program Files\Android\Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`. Khi `git push`, đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Kiểm tra không bao giờ commit `local.properties` hay `*.jks`. Chạy các lệnh Gradle Debug / Test / Lint / Release / Flavor **tuần tự** (tránh KSP race condition).
> - Giữ triết lý siêu nhẹ: **0 thư viện native nặng**, giữ APK `standard` `arm64-v8a` quanh ~3.9–4.2 MB.
> - **Không đổi Room Schema** ở Đợt này (giữ `SCHEMA_VERSION = 4`).
>
> **Phạm vi Đợt 20 (`v2.5.0`, `versionCode = 20`):**
>
> 1. **Sửa Triệt Để Các Lỗi & Điểm Nghẽn Scan Phát Hiện Ở `v2.4.0`:**
>    - **`DocumentDetailScreen.kt`:** Xóa cụm 4 nút bị khai báo trùng lặp (`Chèn`, `Tách`, `Ký/Dấu`, `Bỏ dấu`) ở thanh `LazyRow` dưới cùng (lặp sau nút `Sắp xếp`), sắp xếp thứ tự nút hợp lý gọn gàng.
>    - **Đồng bộ độ phân giải lọc ảnh đạt chuẩn 300 DPI (`2480 px`):** Cập nhật `ImageFilterProcessor.renderFilteredPage(...)` nhận tham số `maxDimension: Int` (mặc định tối thiểu `2480` thay vì chặn cứng `DEFAULT_MAX_DIMENSION = 2200`) và truyền theo `qualityPreset.maxBitmapDimension.coerceAtLeast(2200)` trong `DocumentRepository` để chế độ *Sắc nét in ấn* (`HIGH = 2480 px`) không bao giờ bị tụt phân giải khi áp bộ lọc `SHARP_TEXT` / `MAGIC_COLOR` / `BW_DOCUMENT` / `GRAYSCALE`.
>    - **Chống Double-Enhancement cho `SHARP_TEXT` (`ImageFilterProcessor.kt`):** Viết hàm thuần Kotlin `isAlreadyCleanWhiteBackground(pixels, width, height)` kiểm tra nhanh tỉ lệ điểm nền sáng đều & độ lệch màu nền trước khi chia lưới nền: nếu ảnh từ ML Kit `SCANNER_MODE_FULL` đã có nền trắng phẳng sẵn, bỏ qua bước chia lưới nền gắt & chỉ áp giãn tương phản nhẹ + USM dịu (`amount = 1.0f`, `threshold = 8`) để tránh cháy sáng / viền hào quang (*halo*) quanh chữ hoặc làm bạc hình minh họa.
>    - **Nâng chất lượng `BW_DOCUMENT` (hết nhiễu viền JPEG):**
>      - Cải tiến `applyBlackAndWhitePixels` với vùng chuyển tiếp mềm chống răng cưa nhẹ quanh ngưỡng (soft-threshold / anti-aliased 3–4 mức xám sát biên hoặc tùy chọn nhị phân sạch) để nét chữ mảnh/dấu tiếng Việt sắc gọn, không đứt nét.
>      - Khi `filter == PageFilter.BW_DOCUMENT`, lưu file hiển thị ra đuôi **`.png` (lossless)** thay vì `.jpg` Q=90 trong `DocumentRepository` (`renderPageWithFilter`, `saveScannedDocument`, `appendScannedPages`, `replacePage`, `insertPagesAt`, `applyFilterToPagesInternal`, `rotatePage`, `restoreOriginalPage`), triệt tiêu hoàn toàn *JPEG mosquito ringing*.
>    - **Bảo vệ trang đã đóng dấu & chống suy hao xoay lặp:**
>      - Trong `DocumentDetailScreen` / `DocumentDetailViewModel`: nếu trang hiện tại đã có dấu/chữ ký (`imagePath.contains("_stamped_")`), hiện hộp thoại xác nhận rõ khi người dùng bấm đổi bộ lọc, *"Áp hết"*, hoặc xoay trang (tránh mất chữ ký âm thầm).
>      - Kiểm tra `rotateImageFile` luôn dùng `jpegQuality = 96` (hoặc PNG lossless nếu nguồn là PNG) và bảo toàn kích thước gốc tới `SAFE_ORIGINAL_MAX_DIMENSION`.
>
> 2. **Thanh Kéo Tinh Chỉnh Ảnh Thủ Công (`PageImageAdjustments`):**
>    - Tạo data class thuần Kotlin `ImageAdjustments(brightness: Float = 0f, contrast: Float = 1f, sharpnessOrThreshold: Float = 0f)` kèm hàm `ImageFilterProcessor.applyAdjustmentsPixels(...)` (chạy thuần `IntArray`, dễ unit test JVM).
>    - Trong `DocumentDetailScreen` (tab `Ảnh/PDF`), thêm nút **"Chỉnh sáng/nét"** mở panel gọn ngay dưới trang ảnh gồm 3 thanh trượt **Độ sáng (`-40..+40`)**, **Tương phản (`0.7..1.5`)**, **Độ sắc nét / Ngưỡng Đen-Trắng (`-1..+1`)** kèm xem trước nhanh trên bitmap thu nhỏ (< 60 ms), nút **Đặt lại** và nút **Áp dụng** (ghi đè display file + tái tạo PDF, vẫn giữ nguyên `originalImagePath`).
>
> 3. **Watermark Bảo Mật Chéo + Tùy Chọn Khổ Giấy, Lề & Đánh Số Trang PDF:**
>    - Tạo `PdfExportOptions` (thuần Kotlin) gồm:
>      - `pageSizeMode`: `A4` (mặc định), `AUTO_FIT` (khít tỉ lệ từng ảnh, không dải trắng thừa), `LETTER`.
>      - `marginPreset`: `NONE` (0 pt), `NARROW` (18 pt), `NORMAL` (32 pt).
>      - `showPageNumbers`: `Boolean = false` (in chân trang gọn `1 / N`).
>      - `watermarkText`: `String = ""` (ví dụ preset nhanh *"CHỈ DÙNG ĐỂ ĐỐI CHIẾU"*, *"BẢN SAO"*, *"BẢO MẬT"* hoặc nhập tùy ý + ngày hôm nay) với góc chéo `-35°`, độ mờ `alpha` tinh tế lặp lưới đều không che mất chữ gốc.
>    - Mở rộng `PdfLayoutCalculator`, `AndroidPdfWriterBackend`, `PdfBuilder` và `ExportDocumentSheet` (thêm mục mở rộng gọn *"Tùy chọn trang & Watermark bảo mật"* để không làm rối giao diện mặc định).
>
> 4. **Xuất Ảnh JPG Ra Thư Viện (Gallery) & Ghép Ảnh Dài (`Long Image`) Gửi Zalo:**
>    - Tạo `ImageGalleryExporter` (`domain/export/ImageGalleryExporter.kt`):
>      - **Lưu ảnh trang hiện tại / Toàn bộ trang ra Thư viện máy** (`MediaStore.Images.Media` vào thư mục `Pictures/SmartScanReader`, API 26+ an toàn, API 29+ dùng `RELATIVE_PATH` + `IS_PENDING`).
>      - **Xuất Ảnh dài (`Long Image`):** Nối dọc các trang đã chọn (hoặc toàn bộ tài liệu, tự tính scale an toàn để tổng chiều cao không vượt trần bộ nhớ/Canvas ~16.000 px, tối đa 15 trang/ảnh dài, có khoảng ngăn mảnh giữa các trang) rồi mở Share Sheet hoặc lưu Gallery — cực tiện gửi hợp đồng/hóa đơn nhiều trang qua Zalo.
>    - Tích hợp 2 tùy chọn xuất này vào `ExportDocumentSheet` & `DocumentDetailViewModel`.
>
> 5. **Unit Tests, Build Tuần Tự, Commit, Push & Bàn Giao Đợt 21:**
>    - Viết unit tests mới cho: `ImageFilterProcessor` (`isAlreadyCleanWhiteBackground`, `applyAdjustmentsPixels`, `BW_DOCUMENT` không vỡ biên, `maxDimension = 2480`), `PdfLayoutCalculator` (`AUTO_FIT`, `LETTER`, `marginPreset`), `PdfWatermarkLayout` & `LongImageLayoutCalculator` (tính chiều cao an toàn chống OOM), và `DocumentRepository` (lưu `.png` cho `BW_DOCUMENT`).
>    - Nâng `versionCode = 20`, `versionName = "2.5.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Kiểm tra dung lượng `app-standard-arm64-v8a-release.apk` (mục tiêu < 4.2 MB), cập nhật checkbox Đợt 20 trong `PROJECT_PLAN.md`, commit & `git push origin main`.
>    - **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 21 (`v2.6.0`)** bằng `ConversationService/CreateConversation` với:
>      - `projectId = $env:ANTIGRAVITY_PROJECT_ID`
>      - `title = "Đợt 21 (v2.6.0): SmartScan Reader — Crop 4 Góc Phối Cảnh, CCCD 2 Mặt & Tách Sách Đôi"`
>      - `model = "gemini-4-neon-xhigh"` *(Gemini 4 Neon — Extra)*
>      - `tags = @("SmartScanReader", "phase-21")`
>      - `prompt`: nội dung mục **ĐỢT 21** trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 21 (v2.6.0) — Crop 4 Góc Phối Cảnh (`Matrix.setPolyToPoly`), Chế Độ CCCD 2 Mặt & Tách Đôi Trang Sách

- **Title:** `Đợt 21 (v2.6.0): SmartScan Reader — Crop 4 Góc Phối Cảnh, CCCD 2 Mặt & Tách Sách Đôi`
- **Model đề xuất:** `gemini-4-neon-xhigh` (*Gemini 4 Neon — Extra*)
- **Tag:** `SmartScanReader`, `phase-21`
- **Prompt:**

> Bạn đang triển khai **Đợt 21 (v2.6.0)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 21), và rà soát code từ Đợt 20 (`v2.5.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường & quy chuẩn chung:**
> - Tự chọn `$env:JAVA_HOME` (`C:\Program Files\Android\Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`. Khi `git push`, đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Không commit `local.properties` hay `*.jks`. Chạy các lệnh Gradle Debug / Test / Lint / Release / Flavor **tuần tự**.
> - **0 thư viện native nặng (KHÔNG nhúng OpenCV):** Toàn bộ xử lý phối cảnh dùng thuần Kotlin + `android.graphics.Matrix.setPolyToPoly` có sẵn của Android để giữ APK Standard < 4.3 MB.
> - **Không đổi Room Schema** ở Đợt này (giữ `SCHEMA_VERSION = 4`).
>
> **Phạm vi Đợt 21 (`v2.6.0`, `versionCode = 21`):**
>
> 1. **Lõi Hình Học & Trình Cắt 4 Góc Phối Cảnh (`domain/scanner/PerspectiveCropEngine.kt` & `ui/viewer/PerspectiveCropSheet.kt`):**
>    - **Thuật toán thuần Kotlin (dễ unit test trên JVM):**
>      - `NormalizedQuad(topLeft, topRight, bottomRight, bottomLeft)` trong hệ `[0f..1f]`, kèm hàm kiểm tra tính lồi (`isConvex`), chuẩn hóa thứ tự 4 đỉnh theo chiều kim đồng hồ (`orderCornersClockwise`), chống tự cắt.
>      - `estimateOutputDimensions(quad, srcW, srcH, maxDimension)`: tính kích thước hình chữ nhật đích chuẩn từ độ dài cạnh trên/dưới/trái/phải của tứ giác (tránh kéo dãn méo chữ) và giữ tỷ lệ hình học chính xác.
>      - `autoDetectDocumentQuad(pixels, width, height)`: bộ ước lượng 4 góc khởi tạo nhẹ thuần Kotlin trên ảnh lấy mẫu ~320 px (gradient Sobel + quét biên tương phản giấy/nền + fallback an toàn `0.06f..0.94f` nếu ảnh đã sạch biên sẵn — tuyệt đối không cắt mất nội dung).
>      - `warpPerspectiveBitmap(sourceFile, quad, outputFile, maxDimension = 2480)`: dùng `Matrix.setPolyToPoly` + `Paint(ANTI_ALIAS_FLAG or FILTER_BITMAP_FLAG)` trên `Canvas` để nắn thẳng 4 góc sắc nét, ghi nguyên tử.
>    - **Giao diện `PerspectiveCropDialog / Screen` (Jetpack Compose):**
>      - Vẽ khung tứ giác có 4 điểm kéo góc + 4 điểm kéo trung điểm cạnh, tự ngăn tạo tứ giác lõm/chồng chéo.
>      - **Kính lúp phóng đại góc (`Corner Loupe`):** Khi ngón tay đang kéo 1 góc, hiển thị ô tròn zoom 2.5× vùng quanh góc đó ở góc trên đối diện kèm tâm chữ thập để đặt chính xác từng milimet.
>      - Nút **Tự dò góc**, **Toàn ảnh (Reset)**, **Xoay 90°**, **Hủy** và **Áp dụng**.
>    - **Tích hợp vào 3 luồng thực tế:**
>      1. `DocumentDetailScreen` + `DocumentRepository.cropPagePerspective(...)`: nút **"Cắt góc"** trên thanh công cụ trang (cập nhật lại trang hiển thị + ảnh gốc đã cắt an toàn, xóa OCR cũ để tránh lệch bbox, tái tạo PDF).
>      2. `IncomingShareSheet` (`AppSessionViewModel`): thêm nút **"Cắt góc"** trên từng ảnh nhận từ Share Intent (Zalo/Messenger/Thư viện) trước khi lưu thành PDF!
>      3. `InsertPagesSheet` / luồng chèn ảnh từ Thư viện: cho phép cắt góc nhanh ngay sau khi chèn hoặc từ trình xem.
>
> 2. **Chế Độ Quét & Ghép CCCD / Giấy Tờ 2 Mặt (`domain/scanner/IdCardComposer.kt` & `ui/library/IdCardScanDialog.kt`):**
>    - Bổ sung lối vào rõ ràng trên `LibraryScreen` (menu trên FAB Quét hoặc nút chọn chế độ Quét: **Quét tài liệu** | **Quét CCCD / Thẻ 2 mặt** | **Tách 2 trang sách**).
>    - **Luồng CCCD 2 mặt:**
>      - Cho phép quét bằng ML Kit single-page (hoặc chọn từ Thư viện + cắt 4 góc) cho **Mặt trước** và **Mặt sau**.
>      - Cho phép đổi vị trí Trên/Dưới, chọn kiểu khung (**A4 dọc — 2 mặt xếp dọc chuẩn CR-80 `85.6 × 53.98 mm`**, có khoảng cách căn giữa đẹp + viền mờ tinh tế), chọn bộ lọc (`ORIGINAL` / `SHARP_TEXT` / `MAGIC_COLOR`), và bật ngay **Watermark bảo mật chéo** (ví dụ *"CHỈ DÙNG ĐỂ ĐỐI CHIẾU • dd/MM/yyyy"*).
>      - Lưu thành 1 tài liệu PDF 1 trang hoàn chỉnh vào thư viện + mở `PostScanSaveSheet` (hoặc chia sẻ ngay).
>
> 3. **Chế Độ Tách Đôi Trang Sách (`domain/scanner/BookSplitHelper.kt` & `ui/viewer/BookSplitDialog.kt`):**
>    - Hoạt động ở cả 2 chỗ: (a) nút **"Tách đôi trang sách"** trên `DocumentDetailScreen` cho trang đang xem (khi chụp ảnh ngang 2 trang sách liền nhau), và (b) lối vào nhanh từ `LibraryScreen` (quét 1 hoặc nhiều tờ đôi → tách thành từng trang đơn liên tiếp).
>    - Giao diện hiển thị đường chia dọc màu nổi ở giữa ảnh cho người dùng **kéo chỉnh vị trí gáy sách (`splitRatio` từ `0.25f..0.75f`)**, tùy chọn hướng đọc (**Trái → Phải** mặc định hoặc **Phải → Trái**), tùy chọn chừa/cắt biên gáy (`gutterMargin`) và bật **Auto-Deskew** cho từng nửa trang.
>    - Khi áp dụng trên 1 trang trong `DocumentDetailScreen`: thay 1 trang đôi thành 2 trang đơn liên tiếp ngay tại vị trí `pageIndex` (`DocumentRepository.splitPageIntoTwo(...)`), cập nhật lại `pageIndex` & tái tạo PDF.
>
> 4. **Unit Tests, Build Tuần Tự, Commit, Push & Bàn Giao Đợt 22:**
>    - Viết unit tests toàn diện cho: `PerspectiveCropEngine` (`isConvex`, `orderCornersClockwise`, `estimateOutputDimensions`, `autoDetectDocumentQuad` trên ảnh synthetic nền tối/giấy sáng), `IdCardComposer` (tính layout CR-80 trên A4, khoảng cách đối xứng, không tràn lề), `BookSplitHelper` (tính vùng crop trái/phải, hướng đọc, `gutterMargin`), và `DocumentRepository.splitPageIntoTwo`.
>    - Nâng `versionCode = 21`, `versionName = "2.6.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Kiểm tra dung lượng `app-standard-arm64-v8a-release.apk`, cập nhật checkbox Đợt 21 trong `PROJECT_PLAN.md`, commit & `git push origin main`.
>    - **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 22 (`v2.7.0`)** bằng `ConversationService/CreateConversation` với:
>      - `projectId = $env:ANTIGRAVITY_PROJECT_ID`
>      - `title = "Đợt 22 (v2.7.0): SmartScan Reader — CompactPdfWriter (1-bit/AES-128), Annotation Layer & Line-level Searchable PDF"`
>      - `model = "gemini-4-carbon-high"` *(Gemini 4 Carbon — High)*
>      - `tags = @("SmartScanReader", "phase-22")`
>      - `prompt`: nội dung mục **ĐỢT 22** trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 22 (v2.7.0) — Lõi Nén PDF Thuần Kotlin (`CompactPdfWriter`), Mật Khẩu PDF AES-128, Lớp Chú Thích Không Phá Hủy (`Room v4 → v5`) & Searchable PDF Cấp Dòng

- **Title:** `Đợt 22 (v2.7.0): SmartScan Reader — CompactPdfWriter (1-bit/AES-128), Annotation Layer & Line-level Searchable PDF`
- **Model đề xuất:** `gemini-4-carbon-high` (*Gemini 4 Carbon — High*)
- **Tag:** `SmartScanReader`, `phase-22`
- **Prompt:**

> Bạn đang triển khai **Đợt 22 (v2.7.0)** — chặng lõi kỹ thuật sâu nhất của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 22), và rà soát code từ Đợt 20–21 (`v2.5.0`–`v2.6.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường & quy chuẩn chung:**
> - Tự chọn `$env:JAVA_HOME` (`C:\Program Files\Android\Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`. Khi `git push`, đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Không commit `local.properties` hay `*.jks`. Chạy các lệnh Gradle Debug / Test / Lint / Release / Flavor **tuần tự**.
> - **Đợt này có Room Migration `v4 → v5` (`exportSchema = true`):** bắt buộc tạo và commit file schema `app/schemas/com.smartscan.reader.data.local.AppDatabase/5.json` khớp 100% SQL tạo bảng.
> - **0 thư viện PDF nặng bên ngoài:** Cài đặt `CompactPdfWriter` & `PdfAes128Encryptor` bằng thuần Kotlin + `java.util.zip.Deflater` + `javax.crypto.Cipher` có sẵn trong Android SDK.
>
> **Phạm vi Đợt 22 (`v2.7.0`, `versionCode = 22`):**
>
> 1. **Lõi Ghi PDF Nén Sâu Thuần Kotlin (`domain/scanner/CompactPdfWriter.kt`):**
>    - Xây dựng trình sinh PDF chuẩn **PDF 1.6 (ISO 32000-1)** thuần Kotlin có bảng `xref` tính byte offset chính xác tuyệt đối, `trailer`, `/Info`, `/Root`, `/Pages`, `/Page`, `/Resources`, `/XObject`:
>      - **JPEG Passthrough (`/Filter /DCTDecode`):** Nếu ảnh nguồn là JPEG có kích thước `<= maxBitmapDimension` và không cần vẽ watermark/số trang lên ảnh → nhúng trực tiếp byte JPEG vào `/XObject` mà **không decode/re-encode lại**; nếu cần resize thì nén JPEG đúng hệ số theo `PdfQualityPreset` (`COMPACT` Q=72, `STANDARD` Q=82, `HIGH` Q=90).
>      - **Nén 1-bit Thực Sự Cho Trang Đen-Trắng (`BW_DOCUMENT`):** Đọc pixel ảnh đen trắng, đóng gói 8 pixel/byte (MSB-first, pad byte cuối mỗi hàng theo chuẩn PDF §8.9.3), nén bằng `Deflater(BEST_COMPRESSION)` thành `/ColorSpace /DeviceGray /BitsPerComponent 1 /Filter /FlateDecode` → giảm 60–80% dung lượng PDF so với Skia JPEG mà chữ sắc tuyệt đối!
>      - **Hỗ trợ đầy đủ `PdfExportOptions`:** Khổ giấy (`A4` / `AUTO_FIT` / `LETTER`), lề trắng, số trang (vector PDF text hoặc raster sạch), và Watermark bảo mật chéo.
>      - **Mã Hóa Mật Khẩu PDF (`PdfAes128Encryptor` — Standard Security Handler V=4, R=4, AESV2 128-bit theo ISO 32000-1 §7.6.3):**
>        - Hỗ trợ đặt mật khẩu mở file (`userPassword`, dùng `SecureRandom` cho file `/ID` và IV 16 byte mỗi stream/string; mã hóa từng đối tượng theo object/generation number `MD5(key + objNum[3] + genNum[2] + "sAlT")` + `AES/CBC/PKCS5Padding`).
>        - Tích hợp tùy chọn **"Đặt mật khẩu bảo vệ PDF"** (có ô nhập & xác nhận mật khẩu) vào `ExportDocumentSheet` & `PostScanSaveSheet` (mặc định tắt).
>      - Dùng `CompactPdfWriter` làm backend mặc định cho `PdfBuilder` (kèm fallback an toàn về `AndroidPdfWriterBackend` nếu gặp định dạng đặc biệt). Xác minh PDF sinh ra đọc ngon lành bằng Android `PdfRenderer` trong test!
>
> 2. **Kiến Trúc Lớp Chú Thích & Chỉnh Sửa Không Phá Hủy (`Room Migration v4 → v5`):**
>    - Nâng `AppDatabase.SCHEMA_VERSION = 5` với `MIGRATION_4_5`:
>      - Thêm cột vào bảng `pages`: `annotationsJson TEXT NOT NULL DEFAULT ''`, `adjustmentsJson TEXT NOT NULL DEFAULT ''`.
>      - Thêm cột vào bảng `paragraphs`: `linesJson TEXT NOT NULL DEFAULT ''` (phục vụ Searchable PDF cấp dòng ở mục 3).
>    - Thiết kế `PageAnnotation` (`@Serializable sealed interface` trong `domain/scanner/PageAnnotations.kt`):
>      - `ImageStamp` (chữ ký tay PNG hoặc con dấu ngày, có tọa độ chuẩn hóa `normCenterX/Y`, `normWidth`, `rotationDeg`, `opacity`).
>      - `TextBox` (chèn chữ điền biểu mẫu PDF: nội dung, màu mực, cỡ chữ tương đối, căn lề).
>      - `RedactBox` (che mờ / bôi đen / làm nhòe kiểu Mosaic bảo mật để che số CCCD, số tài khoản, số điện thoại).
>      - `HighlightRect` (tô sáng bán trong suốt màu vàng/xanh/hồng).
>    - **Pipeline render không phá hủy (`PageRenderPipeline`):**
>      - Luôn giữ `originalImagePath` sạch 100%; khi áp bộ lọc, xoay trang, chỉnh sáng/tối (`adjustmentsJson`), hoặc thêm/sửa/xóa bất kỳ annotation nào trong `annotationsJson` → luôn render từ `originalImagePath` → áp `filter` → áp `adjustments` → vẽ tuần tự toàn bộ `annotations`!
>      - **Đổi bộ lọc hoặc xoay trang KHÔNG BAO GIỜ làm mất chữ ký/chú thích** (tự chuyển đổi tọa độ `normCenterX/Y` theo góc xoay 90°!).
>    - **Mở rộng UI Chú Thích trong `DocumentDetailScreen`:**
>      - Cho phép đặt **nhiều** đối tượng trên 1 trang, chạm để chọn/kéo/zoom hoặc xóa từng đối tượng riêng lẻ, hoàn tác gọn gàng.
>      - Bổ sung vào `SignatureStampSheet`: tab/nút **"Chụp chữ ký từ giấy"** (chọn/chụp ảnh chữ ký viết bút xanh/đen trên giấy trắng → tự tách nền thành PNG trong suốt bằng thuật toán ước lượng nền cục bộ trong `ImageFilterProcessor`!).
>      - Cập nhật `BackupRestoreManager` (vẫn tương thích ngược v1/v2/v3) sao lưu & khôi phục trọn vẹn `annotationsJson`, `adjustmentsJson`, `linesJson`.
>
> 3. **Nâng Cấp Searchable PDF Lên Cấp Dòng (`Line-level Bbox`):**
>    - Mở rộng `OcrBlock` & `MlKitOcrEngine`: trích xuất danh sách `OcrLine(text, bbox)` từ `block.lines` của ML Kit và lưu JSON gọn vào `ParagraphEntity.linesJson`.
>    - Nâng cấp `SearchablePdfLayoutPlanner` & `AndroidSearchablePdfBackend`: ưu tiên vẽ từng `OcrLine` đúng tọa độ `bbox` thực tế của từng dòng (fallback về thuật toán wrap cấp đoạn cũ nếu `linesJson` rỗng, ví dụ với tài liệu OCR cũ hoặc từ AI Vision) → mở trên Chrome / Adobe Acrobat bôi đen copy chữ chuẩn khớp sát từng dòng!
>
> 4. **Unit Tests, Build Tuần Tự, Commit, Push & Bàn Giao Đợt 23:**
>    - Viết unit tests toàn diện cho:
>      - `CompactPdfWriterTest`: kiểm tra header `%PDF-1.6`, bảng `xref` offset hợp lệ, `%%EOF`, kích thước PDF 1-bit `BW_DOCUMENT` nhỏ hơn nhiều so với JPEG, JPEG passthrough giữ nguyên luồng bytes, watermark/lề/số trang.
>      - `PdfAes128EncryptorTest`: kiểm tra chuẩn khóa mã hóa MD5 + padding key theo vector chuẩn ISO 32000-1, output có `/Encrypt` + `/V 4 /R 4 /CFM /AESV2`, giải mã ngược lại stream khớp 100% plaintext.
>      - `PageAnnotationsTest`: serialize/deserialize, xoay tọa độ 90° CW/CCW bảo toàn vị trí chữ ký/che mờ, tách nền chữ ký giấy thành alpha trong suốt.
>      - `SearchablePdfExporterTest`: xác minh ưu tiên `linesJson` cấp dòng & fallback mượt khi rỗng.
>      - `AppDatabaseMigrationTest`: kiểm tra chuỗi `v1 → v2 → v3 → v4 → v5` giữ trọn dữ liệu cũ.
>    - Nâng `versionCode = 22`, `versionName = "2.7.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Kiểm tra dung lượng `app-standard-arm64-v8a-release.apk`, cập nhật checkbox Đợt 22 trong `PROJECT_PLAN.md`, commit & `git push origin main`.
>    - **Chỉ khi build + test + push thành công**, tự động khởi tạo **New Conversation cho Đợt 23 (`v2.8.0`)** bằng `ConversationService/CreateConversation` với:
>      - `projectId = $env:ANTIGRAVITY_PROJECT_ID`
>      - `title = "Đợt 23 (v2.8.0): SmartScan Reader — Grid Drag&Drop, Biometric Lock, Trash, AI Table/vCard, WebDAV & E2E v2.8.0"`
>      - `model = "gemini-4-carbon-medium"` *(Gemini 4 Carbon — Medium)*
>      - `tags = @("SmartScanReader", "phase-23")`
>      - `prompt`: nội dung mục **ĐỢT 23** trong `docs/PHASE_PROMPTS.md`.

---

## ĐỢT 23 (v2.8.0) — Lưới Kéo-Thả Trang, Khóa Sinh Trắc Học, Thùng Rác 30 Ngày, AI Trích Bảng/Danh Thiếp, WebDAV & Phát Hành `v2.8.0`

- **Title:** `Đợt 23 (v2.8.0): SmartScan Reader — Grid Drag&Drop, Biometric Lock, Trash, AI Table/vCard, WebDAV & E2E v2.8.0`
- **Model đề xuất:** `gemini-4-carbon-medium` (*Gemini 4 Carbon — Medium*)
- **Tag:** `SmartScanReader`, `phase-23`
- **Prompt:**

> Bạn đang triển khai **Đợt 23 (v2.8.0)** — chặng hoàn thiện chuỗi nâng cấp **Chuẩn Scan Pro & PDF Nén Sâu (`v2.5.0` → `v2.8.0`)** của dự án Android **SmartScan Reader** tại `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`.
> Hãy đọc `PROJECT_PLAN.md`, `docs/PHASE_PROMPTS.md` (phần ĐỢT 23), và rà soát code từ Đợt 20–22 (`v2.5.0`–`v2.7.0`) trước khi bắt đầu.
>
> **Lưu ý môi trường & quy chuẩn chung:**
> - Tự chọn `$env:JAVA_HOME` (`C:\Program Files\Android\Android Studio\jbr` hoặc `$env:LOCALAPPDATA\Android\jdk-17`), dùng `git` trong PATH hoặc `$env:LOCALAPPDATA\Programs\MinGit\cmd\git.exe`. Khi `git push`, đặt `$env:GIT_TERMINAL_PROMPT = "0"` và `$env:GCM_INTERACTIVE = "never"`.
> - Kiểm tra không bao giờ commit `local.properties` hay `*.jks`. Keystore ký Release ở `keystore/smartscan-release.jks`.
> - Chạy các lệnh Gradle Debug / Test / Lint / AndroidTest / StandardRelease / FullRelease **tuần tự**.
> - **Đợt này có Room Migration `v5 → v6` (`exportSchema = true`):** bắt buộc commit file schema `app/schemas/com.smartscan.reader.data.local.AppDatabase/6.json`.
> - Nếu máy có AVD (`SmartScan_API34` hoặc `medium_phone`), chạy trọn bộ `SmartScanE2EInstrumentedTest` kiểm chứng `0 FATAL EXCEPTION / 0 ANR` rồi tắt emulator gọn.
>
> **Phạm vi Đợt 23 (`v2.8.0`, `versionCode = 23`):**
>
> 1. **Lưới Quản Lý & Kéo-Thả Trang Trực Quan (`PageOrganizerSheet` / nâng cấp `ReorderPagesSheet`):**
>    - Nâng cấp màn hình sắp xếp trang sang **lưới thumbnail 3 cột (`LazyVerticalGrid`)** hỗ trợ **nhấn giữ kéo-thả (Drag & Drop)** trực tiếp đổi thứ tự trang (vẫn giữ nút hỗ trợ accessibility / chọn vị trí nhanh), kèm chế độ **Chọn nhiều trang** để **Xoay hàng loạt**, **Tách thành PDF mới**, hoặc **Xóa nhiều trang cùng lúc** (chặn xóa sạch trang cuối).
>
> 2. **Thùng Rác 30 Ngày (Soft Delete) & Khóa Ứng Dụng Sinh Trắc Học (`Room Migration v5 → v6`):**
>    - Nâng `AppDatabase.SCHEMA_VERSION = 6` với `MIGRATION_5_6`:
>      - Thêm cột `deletedAt INTEGER` (nullable, mặc định `NULL`) vào bảng `documents` kèm index `deletedAt`.
>      - Mọi truy vấn hiển thị thư viện chính & FTS4 chỉ lấy `deletedAt IS NULL`; xóa tài liệu chuyển vào **Thùng rác** (giữ nguyên file đĩa) thay vì xóa mất ngay.
>      - Thêm mục **Thùng rác** trong `LibraryScreen` (menu đầu trang) cho phép **Khôi phục (Restore)**, **Xóa vĩnh viễn**, **Dọn sạch Thùng rác**, và tự động dọn tài liệu quá 30 ngày khi khởi động app.
>    - **Khóa Ứng Dụng bằng Sinh Trắc Học (`androidx.biometric:biometric` — ~150 KB):**
>      - Thêm cài đặt `appLockEnabled: Boolean = false` và `appLockTimeoutSeconds: Int = 60` trong `SettingsDataStore` & `SettingsScreen` (chỉ bật được khi thiết bị đã cài vân tay/khuôn mặt/PIN qua `BiometricManager.canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)`).
>      - Khi bật: dùng `FragmentActivity` (cập nhật nhẹ `MainActivity : FragmentActivity()` tương thích 100% Jetpack Compose) + màn che bảo mật (`AppLockOverlay`) tự hiện khi mở app hoặc quay lại sau thời gian chờ; hỗ trợ mở khóa bằng vân tay / khuôn mặt / PIN hệ thống.
>
> 3. **AI Trích Xuất Bảng Biểu → CSV/Excel & Danh Thiếp → Danh Bạ (`domain/ai/AiStructuredExtractors.kt`):**
>    - Tận dụng trực tiếp `AiServiceGateway` (8 AI Vision Providers sẵn có — **0 KB model offline**):
>      - **Trích Bảng → `.csv` (mở trực tiếp Excel / Google Sheets):** Prompt JSON trích bảng gồm `headers` + `rows` từ ảnh trang hóa đơn/bảng kê/báo giá → xem trước dạng bảng trong BottomSheet → xuất file `.csv` (UTF-8 BOM, chống CSV Formula Injection) & chia sẻ ngay.
>      - **Quét Danh Thiếp → Danh Bạ (`.vcf` / `ContactsContract`):** Prompt JSON trích `fullName`, `organization`, `title`, `phones`, `emails`, `website`, `address` → cho kiểm tra/chỉnh sửa nhanh → bấm **Lưu vào Danh bạ** (mở `Intent(ContactsContract.Intents.Insert.ACTION)` không cần xin quyền `WRITE_CONTACTS`) hoặc chia sẻ file `.vcf`.
>    - Thêm 2 hành động này vào menu công cụ thông minh của `DocumentDetailScreen` (ẩn lịch sự hoặc nhắc thêm API Key nếu chưa cấu hình AI Vision).
>
> 4. **Đẩy File Qua WebDAV (`domain/cloud/WebDavConnector.kt`):**
>    - Tận dụng `OkHttpClient` dùng chung sẵn có (~250 dòng thuần Kotlin, **0 KB dependency**): hỗ trợ cấu hình URL máy chủ WebDAV (Nextcloud, Synology NAS, Paperless-ngx, OwnCloud...), Username + Password mã hóa bằng **Android Keystore (`AES-256-GCM`)**, kiểm tra kết nối (`PROPFIND`), tạo thư mục (`MKCOL`), tải file lên (`PUT`) và tích hợp thẳng vào `CloudUploadWorker` / `PostScanSaveSheet` / `ExportDocumentSheet`.
>
> 5. **Unit Tests, Kiểm Thử E2E Trên AVD, Xác Minh 6 Release APKs & Phát Hành `v2.8.0`:**
>    - Viết unit tests cho: `AppDatabaseMigrationTest` (`v1 → v2 → v3 → v4 → v5 → v6`), Soft Delete / Restore / Auto-purge 30 ngày trong `DocumentRepository`, `AiTableExtractor` (CSV BOM + chống formula injection) & `BusinessCardVcardBuilder` (escape chuẩn RFC 6350), `WebDavConnector` (URL join, Basic auth header, `MKCOL`/`PUT` status handling), và `AppLockController` (timeout lock/unlock).
>    - Cập nhật `SmartScanE2EInstrumentedTest.kt` bổ sung kiểm chứng chuỗi `v2.5.0`–`v2.8.0`: bộ lọc 300 DPI + `BW_DOCUMENT` PNG, Crop 4 góc phối cảnh (`setPolyToPoly`), ghép CCCD 2 mặt + Watermark, `CompactPdfWriter` (đọc lại bằng Android `PdfRenderer` 0 lỗi, kể cả B&W 1-bit & file có mật khẩu/không mật khẩu), lớp chú thích không mất khi đổi filter/xoay, Thùng rác khôi phục tài liệu, `0 FATAL EXCEPTION / 0 ANR`.
>    - Nâng `versionCode = 23`, `versionName = "2.8.0"`.
>    - Chạy **tuần tự**:
>      1. `.\gradlew.bat :app:assembleStandardDebug :app:testStandardDebugUnitTest`
>      2. `.\gradlew.bat :app:testFullDebugUnitTest`
>      3. `.\gradlew.bat :app:lintStandardDebug`
>      4. `.\gradlew.bat :app:assembleStandardRelease`
>      5. `.\gradlew.bat :app:assembleFullRelease`
>    - Xác minh chữ ký `apksigner verify --verbose --print-certs` cho đủ 6 Release APKs (`standard` & `full`), tính SHA-256 và đo dung lượng thực tế (mục tiêu `standard` `arm64-v8a` < 4.5 MB).
>    - Viết `docs/TEST_REPORT_v2.8.0.md`, cập nhật `PROJECT_PLAN.md` (hoàn thành 100% Đợt 20–23) & `README.md` (cập nhật tính năng `v2.5.0`–`v2.8.0`).
>    - Commit, `git push origin main`, tạo & đẩy tag `v2.8.0` (`GIT_TERMINAL_PROMPT=0`, `GCM_INTERACTIVE=never`), và báo cáo tổng kết toàn bộ chuỗi nâng cấp `v2.5.0` → `v2.8.0` kèm bảng so sánh dung lượng & link tạo GitHub Release `v2.8.0` cho người dùng.
