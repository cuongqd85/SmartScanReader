package com.smartscan.reader.domain.sample

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream

data class SamplePageImage(
    val pageIndex: Int,
    val jpegBytes: ByteArray
)

data class SampleDocumentBundle(
    val title: String,
    val folderName: String,
    val pages: List<SamplePageImage>
)

/**
 * Tạo tài liệu tiếng Anh mẫu (2 trang A4 sắc nét vẽ bằng Android Canvas)
 * để kiểm thử nhanh OCR offline, Reader, dịch câu/khổ, TTS, Flashcard, Overlay và Export
 * ngay cả trên máy ảo không có camera vật lý.
 */
class SampleDocumentGenerator {

    fun generateSampleEnglishDocument(): SampleDocumentBundle {
        val pageSpecs = listOf(
            SamplePageSpec(
                header = "CHAPTER 1  •  SMART READING GUIDE",
                title = "The Power of Daily Reading",
                paragraphs = listOf(
                    "Reading every day is one of the most effective ways to expand your vocabulary and sharpen critical thinking. According to Dr. Sarah Jenkins at the U.S. Literacy Institute, adults who read for just 20 minutes daily encounter nearly 1.8 million words each year.",
                    "When learners read engaging material in context, they naturally absorb grammar patterns without memorizing endless rules. For example, noticing how phrases such as \"in contrast,\" \"nevertheless,\" and \"as a result\" connect ideas makes both writing and speaking far more fluent.",
                    "To build momentum, keep a concise notebook of unfamiliar expressions instead of translating every single word. Review those notes briefly before sleep, e.g. for five minutes, and your long-term retention will improve dramatically."
                )
            ),
            SamplePageSpec(
                header = "CHAPTER 2  •  PRACTICAL LEARNING HABITS",
                title = "Building Sustainable Habits",
                paragraphs = listOf(
                    "Lasting improvement rarely comes from dramatic overnight effort. Mr. Daniel Cole, a cognitive coach, argues that tiny daily routines compound over time, just like interest earned in a savings account at 2.5 percent.",
                    "Create an environment that reduces friction for good decisions and increases friction for distractions. Leave a printed article on your desk, keep your phone in another room, and set a gentle timer for 15 minutes.",
                    "Progress feels slow during the first two weeks, yet consistent practice produces remarkable results. Do not worry about perfection—focus on showing up, asking curious questions, reviewing difficult sentences, etc., and celebrate every small milestone!"
                )
            )
        )

        val images = pageSpecs.mapIndexed { index, spec ->
            SamplePageImage(
                pageIndex = index,
                jpegBytes = renderPageToJpeg(spec, pageNumber = index + 1, totalPages = pageSpecs.size)
            )
        }

        return SampleDocumentBundle(
            title = SAMPLE_TITLE,
            folderName = SAMPLE_FOLDER,
            pages = images
        )
    }

    private fun renderPageToJpeg(
        spec: SamplePageSpec,
        pageNumber: Int,
        totalPages: Int
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(PAGE_WIDTH_PX, PAGE_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)

            val marginX = 110f
            val contentWidth = (PAGE_WIDTH_PX - marginX * 2f).toInt()
            var cursorY = 120f

            val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(70, 90, 92)
                textSize = 26f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                letterSpacing = 0.08f
            }
            canvas.drawText(spec.header, marginX, cursorY, headerPaint)
            cursorY += 26f

            val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(15, 107, 102)
                strokeWidth = 4f
            }
            canvas.drawLine(marginX, cursorY, PAGE_WIDTH_PX - marginX, cursorY, rulePaint)
            cursorY += 86f

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(18, 24, 24)
                textSize = 62f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
            val titleLayout = StaticLayout.Builder.obtain(
                spec.title,
                0,
                spec.title.length,
                titlePaint,
                contentWidth
            ).setLineSpacing(0f, 1.15f).setIncludePad(false).build()
            canvas.save()
            canvas.translate(marginX, cursorY)
            titleLayout.draw(canvas)
            canvas.restore()
            cursorY += titleLayout.height + 72f

            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(24, 28, 28)
                textSize = 38f
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            }

            spec.paragraphs.forEach { paragraphText ->
                val layout = StaticLayout.Builder.obtain(
                    paragraphText,
                    0,
                    paragraphText.length,
                    bodyPaint,
                    contentWidth
                )
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(14f, 1.38f)
                    .setIncludePad(false)
                    .build()
                canvas.save()
                canvas.translate(marginX, cursorY)
                layout.draw(canvas)
                canvas.restore()
                cursorY += layout.height + 84f
            }

            // Footer nhẹ rõ nét tách xa khổ văn cuối để OCR không ghép dính.
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(120, 130, 132)
                textSize = 24f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val footerText = "SmartScan Sample English Document — Page $pageNumber of $totalPages"
            canvas.drawText(footerText, marginX, PAGE_HEIGHT_PX - 80f, footerPaint)

            val output = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)
            return output.toByteArray()
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private data class SamplePageSpec(
        val header: String,
        val title: String,
        val paragraphs: List<String>
    )

    companion object {
        const val PAGE_WIDTH_PX = 1240
        const val PAGE_HEIGHT_PX = 1754
        const val SAMPLE_TITLE = "Sample: Daily Reading & Habits"
        const val SAMPLE_FOLDER = "Mẫu thử"
    }
}
