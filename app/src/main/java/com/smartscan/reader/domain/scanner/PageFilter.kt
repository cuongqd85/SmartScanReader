package com.smartscan.reader.domain.scanner

enum class PageFilter(
    val displayName: String,
    val shortLabel: String
) {
    ORIGINAL("Gốc", "Gốc"),
    SHARP_TEXT("Sắc nét văn bản", "Sắc nét"),
    MAGIC_COLOR("Magic Color", "Màu scan"),
    BW_DOCUMENT("Trắng đen sắc nét", "Đen trắng"),
    GRAYSCALE("Thang xám", "Xám");

    companion object {
        fun fromName(name: String?): PageFilter {
            return entries.firstOrNull { it.name == name } ?: ORIGINAL
        }
    }
}

data class ImageSize(
    val width: Int,
    val height: Int
)

class PixelBuffer(
    val pixels: IntArray,
    val width: Int,
    val height: Int
) {
    init {
        require(width > 0 && height > 0) { "Kích thước ảnh phải lớn hơn 0 ($width x $height)" }
        require(pixels.size == width * height) {
            "Số lượng pixel (${pixels.size}) không khớp với kích thước ${width}x$height"
        }
    }
}
