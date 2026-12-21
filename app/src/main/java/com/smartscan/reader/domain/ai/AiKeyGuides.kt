package com.smartscan.reader.domain.ai

data class AiKeyGuide(
    val providerType: AiProviderType,
    val title: String,
    val pricingBadge: String,
    val strengthsForSmartScan: String,
    val steps: List<String>,
    val note: String? = null,
    val portalUrl: String
)

/**
 * Hướng dẫn lấy API Key tiếng Việt tích hợp sẵn cho người mới.
 */
object AiKeyGuides {
    fun forType(type: AiProviderType): AiKeyGuide {
        return when (type) {
            AiProviderType.GEMINI -> AiKeyGuide(
                providerType = type,
                title = "Google Gemini (Khuyên dùng)",
                pricingBadge = "Miễn phí có hạn mức • Dễ nhất cho người mới",
                strengthsForSmartScan = "Hỗ trợ trọn bộ OCR Vision sách 2 cột tiếng Việt/Anh, dịch theo ngữ cảnh, giải thích ngữ pháp, đặt tên văn bản và giọng đọc AI tự nhiên.",
                steps = listOf(
                    "Bấm nút \"Mở trang tạo Key\" bên dưới và đăng nhập bằng tài khoản Google.",
                    "Bấm \"Create API Key\" (hoặc \"Get API Key\" → tạo Key mới).",
                    "Sao chép chuỗi Key bắt đầu bằng \"AIza...\".",
                    "Quay lại SmartScan Reader, dán vào ô API Key rồi bấm \"Tải danh sách Model\"."
                ),
                note = "Mẹo: Dùng model dòng Flash để vừa nhanh, vừa tiết kiệm quota miễn phí.",
                portalUrl = type.keyGuideUrl
            )
            AiProviderType.OPENROUTER -> AiKeyGuide(
                providerType = type,
                title = "OpenRouter (Khuyên dùng dự phòng)",
                pricingBadge = "Có nhiều model miễn phí & trả phí",
                strengthsForSmartScan = "1 API Key duy nhất truy cập hàng trăm model từ Gemini, Claude, GPT, Llama, Qwen... rất lý tưởng làm dự phòng tự động khi quota Gemini tạm hết.",
                steps = listOf(
                    "Mở openrouter.ai/keys và đăng nhập bằng Google/GitHub.",
                    "Bấm \"Create Key\", đặt tên gợi nhớ (ví dụ: SmartScan).",
                    "Sao chép Key bắt đầu bằng \"sk-or-v1-...\".",
                    "Dán vào SmartScan Reader → bấm \"Tải danh sách Model\" và lọc Vision/Text (có thể tìm \":free\" để dùng model miễn phí)."
                ),
                note = "Key OpenRouter giúp đổi model tự do mà không phải tạo tài khoản ở nhiều hãng.",
                portalUrl = type.keyGuideUrl
            )
            AiProviderType.OPENAI -> AiKeyGuide(
                providerType = type,
                title = "OpenAI (ChatGPT API)",
                pricingBadge = "Trả phí theo lượt dùng",
                strengthsForSmartScan = "Độ chính xác cao cho Vision OCR (`gpt-4o`, `gpt-4o-mini`), dịch thuật tự nhiên và giọng đọc AI `/v1/audio/speech` (`tts-1`) mượt mà.",
                steps = listOf(
                    "Mở platform.openai.com/api-keys và đăng nhập tài khoản OpenAI.",
                    "Nạp tối thiểu credit ở mục Billing (tài khoản ChatGPT Plus riêng không kèm API credit).",
                    "Bấm \"Create new secret key\" và sao chép chuỗi \"sk-...\".",
                    "Dán vào SmartScan Reader → bấm \"Tải danh sách Model\" để chọn model phù hợp."
                ),
                portalUrl = type.keyGuideUrl
            )
            AiProviderType.ANTHROPIC -> AiKeyGuide(
                providerType = type,
                title = "Anthropic (Claude)",
                pricingBadge = "Trả phí theo lượt dùng",
                strengthsForSmartScan = "Rất mạnh về phân tích ngữ pháp tiếng Anh chuyên sâu, tóm tắt công văn tiếng Việt dài và đọc bảng biểu qua Vision.",
                steps = listOf(
                    "Mở console.anthropic.com và đăng nhập/tạo tài khoản.",
                    "Vào mục Settings → Billing để nạp credit sử dụng API.",
                    "Vào API Keys → bấm \"Create Key\" và sao chép chuỗi \"sk-ant-...\".",
                    "Dán vào SmartScan Reader → bấm \"Tải danh sách Model\"."
                ),
                note = "Claude không hỗ trợ xuất giọng đọc TTS trực tiếp; SmartScan sẽ tự dùng giọng thiết bị hoặc provider Audio khác.",
                portalUrl = type.keyGuideUrl
            )
            AiProviderType.GROQ -> AiKeyGuide(
                providerType = type,
                title = "Groq (Siêu nhanh)",
                pricingBadge = "Miễn phí có hạn mức • Khuyên dùng tốc độ cao",
                strengthsForSmartScan = "Tốc độ phản hồi cực nhanh cho dịch câu/khổ, giải thích từ vựng và đặt tên văn bản tức thì.",
                steps = listOf(
                    "Mở console.groq.com/keys và đăng nhập bằng Google/GitHub.",
                    "Bấm \"Create API Key\" và đặt tên (ví dụ: SmartScan).",
                    "Sao chép chuỗi Key bắt đầu bằng \"gsk_...\".",
                    "Dán vào SmartScan Reader → bấm \"Tải danh sách Model\" để chọn model đang hoạt động."
                ),
                portalUrl = type.keyGuideUrl
            )
            AiProviderType.MISTRAL -> AiKeyGuide(
                providerType = type,
                title = "Mistral AI",
                pricingBadge = "Có gói miễn phí thử nghiệm / Trả phí",
                strengthsForSmartScan = "Hỗ trợ đa ngôn ngữ châu Âu, tiếng Việt tốt và dòng Pixtral/Mistral Small có Vision OCR ổn định.",
                steps = listOf(
                    "Mở console.mistral.ai và đăng ký/đăng nhập.",
                    "Vào mục API Keys → bấm \"Create new key\".",
                    "Sao chép API Key và dán vào SmartScan Reader.",
                    "Bấm \"Tải danh sách Model\" để chọn model Vision hoặc Text mới nhất."
                ),
                portalUrl = type.keyGuideUrl
            )
            AiProviderType.DEEPSEEK -> AiKeyGuide(
                providerType = type,
                title = "DeepSeek",
                pricingBadge = "Trả phí rất rẻ",
                strengthsForSmartScan = "Rất tiết kiệm cho dịch thuật, giải thích ngữ pháp tiếng Anh và đặt tên/tóm tắt văn bản (không hỗ trợ Vision OCR ảnh).",
                steps = listOf(
                    "Mở platform.deepseek.com và đăng nhập tài khoản.",
                    "Vào mục API Keys → bấm \"Create new API key\".",
                    "Sao chép chuỗi Key \"sk-...\" và dán vào SmartScan Reader.",
                    "Gợi ý gán DeepSeek cho tác vụ \"Dịch & Đặt tên\" trong phần Routing nâng cao."
                ),
                note = "DeepSeek hiện chỉ xử lý Text; hãy giữ Gemini/OpenRouter hoặc ML Kit Offline cho OCR ảnh.",
                portalUrl = type.keyGuideUrl
            )
            AiProviderType.CUSTOM_OPENAI -> AiKeyGuide(
                providerType = type,
                title = "Custom OpenAI-Compatible (Ollama / Proxy)",
                pricingBadge = "Miễn phí tự host / Tùy nhà cung cấp",
                strengthsForSmartScan = "Kết nối trực tiếp Ollama, LM Studio, vLLM, LiteLLM hoặc bất kỳ cổng API tương thích OpenAI nào trong mạng LAN hoặc server riêng.",
                steps = listOf(
                    "Chạy server OpenAI-compatible (ví dụ: Ollama ở http://192.168.1.x:11434/v1).",
                    "Nhập Base URL chính xác kết thúc bằng /v1 (tránh dùng localhost nếu gọi từ điện thoại thật).",
                    "API Key có thể để trống nếu server nội bộ không yêu cầu xác thực.",
                    "Bấm \"Tải danh sách Model\" hoặc gõ trực tiếp Model ID đang chạy."
                ),
                note = "Hỗ trợ thêm Custom Headers (dạng Key: Value) nếu server của bạn dùng header riêng.",
                portalUrl = ""
            )
        }
    }
}
