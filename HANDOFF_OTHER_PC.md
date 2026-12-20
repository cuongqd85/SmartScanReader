# Hướng Dẫn Bàn Giao & Triển Khai Trên Máy Khác (Multi-PC Handoff)

Tài liệu này gom toàn bộ bối cảnh thiết kế từ buổi thảo luận ban đầu và hướng dẫn mở dự án **SmartScan Reader** như một **Project độc lập** trong Antigravity trên bất kỳ máy tính nào khác.

---

## 1. Tóm tắt mục tiêu sản phẩm (Bối cảnh dự án)

Xây dựng ứng dụng Android cá nhân (**SmartScan Reader**) tốt hơn CamScanner (không quảng cáo, không watermark) kết hợp công cụ **đọc & học tiếng Anh**:

1. **Scanner chuẩn máy scan phẳng:**
   - Tự động nhận diện 4 góc, cân chỉnh phối cảnh, xuất PDF nhiều trang (Google ML Kit Document Scanner API).
   - Tự động đổi màu, khử bóng đổ & chống lóa ánh sáng như máy scan thật + bộ lọc hậu kỳ cục bộ (Original, Magic Color, B&W, Grayscale) + hỗ trợ Import PDF có sẵn.
2. **OCR & Chuyển đổi văn bản sạch:**
   - OCR 2 tầng: **ML Kit Text Recognition v2 (Offline)** mặc định + **Gemini Vision Pro (BYOK)** cho sách 2 cột/bảng biểu/tiếng Việt có dấu.
   - Tự nối dòng bị ngắt ngang và tách chính xác theo **Khổ (Paragraph)** và **Câu (Sentence)** để copy từng đoạn/từng câu dễ dàng.
3. **Dịch & Học tiếng Anh trên file PDF:**
   - Dịch **từng câu** (theo ngữ cảnh cả khổ) và **từng khổ** (bật/tắt song ngữ Anh–Việt) bằng Gemini API (có cache SQLite) + dự phòng offline bằng Google ML Kit Translate.
   - Giải thích ngữ pháp & từ vựng khó theo ngữ cảnh, đọc phát âm TTS từng câu/khổ, Sổ tay Flashcard (xuất CSV/Anki).
   - Chạm trực tiếp trên trang ảnh PDF (Interactive Overlay) + xuất Searchable PDF & PDF Song ngữ.

---

## 2. Nguồn mã nguồn & Đồng bộ giữa các máy

- **GitHub Repository (nguồn đồng bộ chính):** `https://github.com/cuongqd85/SmartScanReader`
- **Thư mục trên Google Drive (máy chính):** `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader`

> **Lưu ý quan trọng khi làm việc đa máy:**
> - **Nên đồng bộ code qua GitHub (`git pull` / `git push`)** thay vì dựa vào Google Drive đồng bộ thư mục `.git/` và `build/`.
> - Trên máy phụ, bạn có thể `git clone https://github.com/cuongqd85/SmartScanReader.git` vào ổ cục bộ (ví dụ `D:\Projects\SmartScanReader`), hoặc mở trực tiếp `G:\My Drive\Ca nhan\Antigravaty\SmartScanReader` nếu chỉ làm việc tuần tự (đảm bảo máy cũ đã xong và đã push trước khi mở ở máy mới).

---

## 3. Các bước thiết lập trên máy khác (chỉ 3 phút)

### Bước 1: Lấy mã nguồn mới nhất
```powershell
# Cách khuyên dùng (trên máy phụ, tránh lỗi sync Google Drive khi build Gradle):
git clone https://github.com/cuongqd85/SmartScanReader.git
cd SmartScanReader

# Hoặc nếu đã mở từ Google Drive:
cd "G:\My Drive\Ca nhan\Antigravaty\SmartScanReader"
git pull origin main
```

### Bước 2: Chạy script tự cấu hình SDK, `local.properties` & Máy ảo Android
```powershell
# Chỉ tạo local.properties & kiểm tra SDK/JDK:
.\scripts\setup-dev-env.ps1

# Hoặc cài luôn Emulator + tạo AVD SmartScan_API34 (API 34 Google Play):
.\scripts\setup-dev-env.ps1 -SetupEmulator -RunBuildCheck
```

### Bước 3: Tách thành 1 Project riêng trong Antigravity
1. Mở ứng dụng **Antigravity** trên máy đó.
2. Ở thanh bên trái chọn **Projects** → **Add Project / Open Folder** → chọn thư mục `SmartScanReader`.
3. Tạo **New Conversation** ngay bên trong Project `SmartScanReader` và dán prompt ngắn sau:

```text
Hãy đọc PROJECT_PLAN.md và docs/PHASE_PROMPTS.md, kiểm tra git log và trạng thái hiện tại, sau đó tiếp tục triển khai Đợt kế tiếp chưa hoàn thành. Hoàn tất build + unit tests + cập nhật PROJECT_PLAN.md rồi commit & push lên GitHub.
```

---

## 4. Lệnh nhanh thường dùng

```powershell
# Build debug + chạy toàn bộ Unit Tests
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest

# Khởi động máy ảo Android để test thực tế
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd SmartScan_API34

# Cài APK lên máy ảo đang chạy
.\gradlew.bat :app:installDebug
```
