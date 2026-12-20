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
- Build debug APK:
  ```powershell
  $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
  .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
  ```

## Kế hoạch triển khai

Xem chi tiết lộ trình 5 đợt triển khai tại [PROJECT_PLAN.md](PROJECT_PLAN.md) và đặc tả từng đợt tại [docs/PHASE_PROMPTS.md](docs/PHASE_PROMPTS.md).
