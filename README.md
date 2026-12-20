# SmartScan Reader

Ứng dụng Android cá nhân kết hợp **Document Scanner chất lượng cao (tốt hơn CamScanner, không quảng cáo, không watermark)** với **Trình đọc & Học tiếng Anh thông minh**.

## Tính năng chính

1. **Scan tài liệu chuẩn máy scan phẳng:**
   - Tự động nhận diện 4 góc, căn chỉnh phối cảnh (Google ML Kit Document Scanner API).
   - Tự động khử bóng đổ, chống lóa ánh sáng, lọc màu (Color / Grayscale / B&W / Magic Clean) và xóa vết bẩn/ngón tay.
   - Tạo file PDF nhiều trang + hỗ trợ Import file PDF có sẵn trên máy.
2. **OCR thông minh & Tách cấu trúc Khổ/Câu:**
   - **Offline mặc định:** Google ML Kit Text Recognition v2 (nhanh, miễn phí, lưu tọa độ bounding box của từng đoạn/dòng).
   - **AI Pro (tùy chọn BYOK Gemini API):** Xử lý tài liệu 2 cột, bảng biểu, giấy mờ và tiếng Việt có dấu cực chính xác.
   - Tự động nối dòng bị ngắt ngang và tách thành **từng khổ (Paragraph)** & **từng câu (Sentence)** để chọn/copy tức thì.
3. **Dịch & Học tiếng Anh ngay trên tài liệu:**
   - Chạm **1 câu** để dịch câu theo đúng ngữ cảnh của cả khổ + nút copy câu + phân tích ngữ pháp/từ vựng khó.
   - Bật **song ngữ Anh – Việt** cho từng khổ (paragraph) hoặc toàn trang.
   - **Offline Fallback:** Google ML Kit On-Device Translation (Anh – Việt) khi không có mạng.
   - **Cache bản dịch cục bộ (Room SQLite):** Dịch 1 lần, mở lại đọc tức thì.
   - **Nghe phát âm (Android TTS):** Đọc từng câu/từng khổ với tốc độ tùy chỉnh.
   - **Sổ tay Từ vựng (Flashcard):** Lưu từ/cụm từ kèm câu gốc trong tài liệu và xuất CSV/Anki.
4. **Interactive PDF & Xuất nâng cao:**
   - Chạm trực tiếp vùng chữ trên trang ảnh PDF để dịch/copy.
   - Xuất **Searchable PDF** và **PDF Song ngữ Anh – Việt**.

## Yêu cầu môi trường build

- Android Studio / JDK 17+ (máy phát triển dùng JBR của Android Studio + Gradle 9.1.0, AGP 9.0.1, Kotlin 2.3.20, `compileSdk = 36`, `minSdk = 26`).
- Build & chạy unit tests:
  ```powershell
  $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
  .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
  ```
- Build bản Release (bật R8/ProGuard & shrinkResources):
  ```powershell
  .\gradlew.bat :app:assembleRelease
  ```

## Cài đặt trên điện thoại Android

1. Tải file APK mới nhất (`app-debug.apk` có sẵn chữ ký debug để cài trực tiếp) từ mục [**Releases**](https://github.com/cuongqd85/SmartScanReader/releases).
2. Cho phép **"Cài đặt ứng dụng không rõ nguồn gốc"** khi Android hỏi.
3. Mở **SmartScan Reader** (hỗ trợ Android 8.0 / API 26 trở lên).

## Hướng dẫn sử dụng nhanh

1. **Quét / Nhập tài liệu (`Thư viện`):**
   - Nhấn nút **Quét** để chụp nhiều trang qua Google ML Kit Document Scanner (tự bắt 4 góc, khử bóng đổ).
   - Nhấn icon **Import PDF** để mở file PDF có sẵn trên máy.
   - Hoặc chọn menu `⋮` → **Tạo tài liệu mẫu (English)** để dùng thử ngay 2 trang tài liệu tiếng Anh mẫu.
2. **Chỉnh lọc màu & Xem PDF (`Ảnh/PDF`):**
   - Chọn nhanh bộ lọc **Gốc / Màu scan (Magic Color) / Đen trắng / Xám**, xoay 90°, áp dụng cho tất cả trang hoặc xóa trang.
   - Sau khi OCR, bật nút **Overlay** để chạm trực tiếp vào từng khổ trên ảnh trang scan để dịch, copy và nghe TTS.
3. **Đọc & Học tiếng Anh (`Reader`):**
   - Chạy **OCR Offline (ML Kit)** (miễn phí, không cần mạng) hoặc **AI OCR Pro (Gemini)** trong menu `⋮`.
   - Bật **Song ngữ**, nhấn **Dịch trang**, điều chỉnh cỡ chữ **A- / A+**, copy nhanh từng khổ/cả trang.
   - Chạm vào **1 câu** để mở BottomSheet dịch theo ngữ cảnh, chạm từng từ để tra nghĩa, nghe **TTS (US/UK, 0.75x)**, phân tích ngữ pháp (khi có Gemini API Key) và lưu từ vào sổ tay.
4. **Sổ tay Từ vựng & Flashcard (`Từ vựng`):**
   - Ôn tập dạng thẻ lật 2 mặt (**Cần ôn / Tất cả**), nghe phát âm và xuất file **CSV / Anki** (UTF-8 BOM).
5. **Xuất file nâng cao (`Xuất / Chia sẻ`):**
   - Xuất **PDF gốc**, **Searchable PDF (tìm kiếm & copy chữ ẩn)**, **PDF Song ngữ Anh – Việt** (A4 sạch đẹp) hoặc **File văn bản (.txt)**.
6. **Cài đặt (`Cài đặt`):**
   - Nhập & kiểm tra **Gemini API Key** (BYOK, lưu cục bộ trên máy).
   - Tải/xóa gói **Dịch Offline Anh – Việt (ML Kit ~30 MB)** để dịch không cần mạng.
   - Tùy chỉnh chế độ OCR mặc định, bộ lọc ảnh mặc định, cỡ chữ Reader, tốc độ/giọng đọc TTS và dọn cache.

## Kế hoạch & Báo cáo kiểm thử

- Xem chi tiết lộ trình 5 đợt triển khai tại [PROJECT_PLAN.md](PROJECT_PLAN.md) và đặc tả từng đợt tại [docs/PHASE_PROMPTS.md](docs/PHASE_PROMPTS.md).
- Xem kết quả kiểm thử thực tế End-to-End trên máy ảo Android tại [docs/TEST_REPORT_v1.0.0.md](docs/TEST_REPORT_v1.0.0.md).
