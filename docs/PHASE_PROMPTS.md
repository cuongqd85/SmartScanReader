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
    title = "<TIÊU ĐỀ ĐỢT TIẾP THEO>"
    model = "pro"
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
