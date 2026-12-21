# SmartScan Reader

Ứng dụng Android cá nhân kết hợp **Document Scanner chất lượng cao (tốt hơn CamScanner, không quảng cáo, không watermark)** với **Trình đọc & Học tiếng Anh thông minh**.

## Tính năng chính (`v1.3.0`)

1. **Scan tài liệu chuẩn máy scan phẳng & Quản lý trang nâng cao:**
   - Tự động nhận diện 4 góc, căn chỉnh phối cảnh (Google ML Kit Document Scanner API).
   - Tự động khử bóng đổ, chống lóa ánh sáng, lọc màu (Gốc / Magic Color / Đen trắng / Thang xám), xoay 90°, xóa trang.
   - **Tự đặt tên thông minh sau khi Scan (`v1.1.0`):** Tự đọc dòng tiêu đề trang 1 kèm ngày tháng (`dd-MM-yyyy`).
   - **Sắp xếp lại thứ tự trang (`v1.3.0`):** Di chuyển trang lên/xuống hoặc nhảy tới vị trí bất kỳ, tự cập nhật ảnh bìa (Trang 1) và tái tạo `document.pdf`.
   - **Tối ưu Import PDF (`v1.3.0`):** Lưu trang import dạng JPEG chất lượng cao (`92%`), giảm ~60% dung lượng mà vẫn sắc nét cho OCR.
2. **OCR thông minh, Tự động OCR nền & Tìm kiếm toàn văn:**
   - **Offline mặc định:** Google ML Kit Text Recognition v2 (nhanh, miễn phí, lưu bounding box từng đoạn).
   - **AI Pro (tùy chọn BYOK Gemini API):** Hỗ trợ **tải danh sách Gemini Model động (`GET /v1beta/models`)** (`v1.1.0`), tự chuyển model Flash khả dụng khi model cũ ngừng hỗ trợ.
   - **Tự động OCR nền sau Scan / Import (`v1.2.0`):** Tùy chọn bật/tắt, hiển thị tiến trình thời gian thực và chống chạy trùng.
   - **Tìm kiếm toàn văn Full-Text Search (`v1.2.0`):** Tìm trực tiếp trong nội dung OCR & bản dịch, hiển thị đoạn trích nổi bật và chạm vào để nhảy thẳng tới đúng trang.
3. **Đọc & Học tiếng Anh trực tiếp trên tài liệu:**
   - Chạm **1 câu** để dịch theo ngữ cảnh, tra nghĩa từng từ, copy câu/bản dịch/song ngữ và phân tích ngữ pháp/từ vựng khó.
   - Bật **song ngữ Anh – Việt** từng khổ hoặc toàn trang, **cache bản dịch cục bộ (Room)** và **Offline Fallback (ML Kit Translate)**.
   - **Chế độ "Nghe trực tiếp (Read-Along)" (`v1.1.0`):** Giữ nguyên toàn màn hình trang gốc, chạm khổ nào nghe ngay khổ đó kèm phụ đề song ngữ nổi & tự chuyển khổ (`Auto-next`).
   - **Luyện Shadowing / Lặp câu A–B Repeat (`v1.2.0`):** Chọn lặp `1x / 2x / 3x / ∞` và khoảng nghỉ đọc theo (`0.8s / 1.5s / 2.5s`).
   - **Sửa triệt để TTS trên Android 11–16 / HyperOS (`v1.1.0`):** Khai báo `<queries>` `TTS_SERVICE`, chọn TTS engine trực tiếp trong app và mở nhanh cài đặt/tải giọng tiếng Anh.
   - **Giọng đọc AI tự nhiên có cache cục bộ (`v1.2.0`):** Ưu tiên giọng AI qua Gemini API (cache `.wav` phát lại offline) và tự fallback mượt về TTS trên máy.
   - **Sổ tay Từ vựng (Flashcard):** Ôn tập 2 mặt kèm lịch ôn lặp lại ngắt quãng và xuất **CSV / Anki** (UTF-8 BOM).
4. **Cá nhân hóa giao diện & Sao lưu dữ liệu (`v1.3.0`):**
   - Tùy chọn **Giao diện Sáng / Tối / Theo hệ thống**.
   - **Chế độ Giấy vàng Sepia (`#FBF4E4`)** dịu mắt cho `Reader`, có nút chuyển nhanh ngay trên thanh công cụ đọc.
   - **Sao lưu & Khôi phục (`.zip` qua SAF):** Xuất/nhập toàn bộ từ vựng Flashcard + lịch ôn tập, cache bản dịch và cấu hình ứng dụng (**mặc định không xuất Gemini API Key** để bảo mật). Khôi phục theo cơ chế **gộp thông minh** không ghi đè mất từ hiện có.
5. **Interactive PDF & Xuất nâng cao:**
   - Chạm trực tiếp vùng chữ trên trang ảnh PDF để dịch/copy/nghe.
   - Xuất **PDF gốc**, **Searchable PDF**, **PDF Song ngữ Anh – Việt** và **File văn bản (`.txt`)**.
6. **Tự động cập nhật trực tiếp trong App (`v1.1.0`):**
   - Kiểm tra phiên bản mới từ GitHub Releases (tự động giãn cách 12 giờ hoặc bấm thủ công trong **Cài đặt**).
   - Tự chọn đúng APK theo kiến trúc ABI (`arm64-v8a` ~31 MB hoặc `universal`), kiểm tra SHA-256 và **cập nhật đè giữ nguyên toàn bộ tài liệu & từ vựng**.

## Yêu cầu môi trường build

- Android Studio / JDK 17+ (Gradle 9.1.0, AGP 9.0.1, Kotlin 2.3.20, `compileSdk = 36`, `minSdk = 26`).
- Build & chạy unit tests:
  ```powershell
  $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
  .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
  ```
- Build bản Release (bật R8/ProGuard, `shrinkResources`, ABI splits & ký số từ `local.properties` / env):
  ```powershell
  .\gradlew.bat :app:assembleRelease
  ```

## Cài đặt & Cập nhật trên điện thoại Android

### Cài mới lần đầu
1. Tải file APK đã ký mới nhất từ mục [**Releases**](https://github.com/cuongqd85/SmartScanReader/releases):
   - Điện thoại đời mới (64-bit): chọn **`app-arm64-v8a-release.apk`** (gọn nhẹ ~31 MB).
   - Thiết bị khác / máy ảo: chọn **`app-universal-release.apk`**.
2. Cho phép **"Cài đặt ứng dụng không rõ nguồn gốc"** khi Android hỏi.
3. Mở **SmartScan Reader** (hỗ trợ Android 8.0 / API 26 trở lên).

### Cập nhật trực tiếp trong App (từ `v1.1.0+`)
1. Mở **Cài đặt** → **Cập nhật ứng dụng** → nhấn **Kiểm tra cập nhật** (hoặc chờ thông báo tự động khi mở app).
2. Nhấn **Tải & Cập nhật**, cấp quyền cài đặt cho SmartScan Reader (chỉ hỏi 1 lần).
3. Android sẽ cài đè lên bản cũ — **giữ nguyên 100% tài liệu, từ vựng và cài đặt**.

## Hướng dẫn sử dụng nhanh

1. **Quét / Nhập / Tìm kiếm (`Thư viện`):**
   - Nhấn **Quét** để chụp nhiều trang qua ML Kit Document Scanner (tự đặt tên theo tiêu đề + ngày).
   - Nhấn icon **Import PDF** để nhập file PDF sẵn có (tự nén JPEG 92% tối ưu bộ nhớ và OCR nền).
   - Nhập từ khóa vào ô tìm kiếm để tìm cả **tên/thư mục** lẫn **nội dung OCR & bản dịch** (chạm kết quả để nhảy thẳng tới đúng trang).
2. **Xem PDF, Sắp xếp trang & Read-Along (`Ảnh/PDF`):**
   - Dùng thanh công cụ đáy để lọc màu (**Gốc / Màu scan / Đen trắng / Xám**), **Xoay**, **Áp hết**, **Sắp xếp** (đổi thứ tự trang) hoặc **Xóa**.
   - Bật **Overlay** → chọn **`Chi tiết`** (xem BottomSheet) hoặc **`Nghe trực tiếp`** (Read-Along kèm phụ đề nổi & Shadowing).
3. **Đọc & Học tiếng Anh (`Reader`):**
   - Dùng nút `<` / `>` chuyển trang, bật **Song ngữ**, **Dịch trang**, lặp **Shadowing**, bật nhanh nền **Sepia**, chỉnh cỡ chữ **A- / A+**, copy nhanh từng khổ/trang.
   - Chạm **1 câu** để dịch theo ngữ cảnh, tra từng từ, nghe TTS/AI Voice, phân tích ngữ pháp (Gemini) và lưu từ.
4. **Sổ tay Từ vựng & Flashcard (`Từ vựng`):**
   - Ôn thẻ lật 2 mặt (**Cần ôn / Tất cả**), nghe phát âm và xuất file **CSV / Anki**.
5. **Cài đặt (`Cài đặt`):**
   - Chọn **Giao diện (Hệ thống / Sáng / Tối)** & **Nền Reader (Mặc định / Giấy vàng Sepia)**.
   - Nhập **Gemini API Key**, bấm **Tải danh sách Model** để chọn model sống từ tài khoản.
   - Quản lý **TTS Engine**, **Giọng đọc AI**, **Gói dịch Offline Anh – Việt**, **Sao lưu & Khôi phục `.zip`**, và **Cập nhật ứng dụng**.

## Kế hoạch & Báo cáo kiểm thử

- Lộ trình 8 đợt (v0.1.0 → v1.3.0): [PROJECT_PLAN.md](PROJECT_PLAN.md) & [docs/PHASE_PROMPTS.md](docs/PHASE_PROMPTS.md).
- Báo cáo kiểm thử End-to-End mới nhất: [docs/TEST_REPORT_v1.3.0.md](docs/TEST_REPORT_v1.3.0.md) (trước đó: [docs/TEST_REPORT_v1.0.0.md](docs/TEST_REPORT_v1.0.0.md)).
