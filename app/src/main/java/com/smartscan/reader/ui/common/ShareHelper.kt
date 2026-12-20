package com.smartscan.reader.ui.common

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object ShareHelper {
    fun sharePdf(context: Context, pdfPath: String, title: String): Result<Unit> {
        return shareFile(
            context = context,
            filePath = pdfPath,
            mimeType = "application/pdf",
            subject = title,
            chooserTitle = "Chia sẻ PDF: $title"
        )
    }

    fun shareCsv(context: Context, csvPath: String, title: String): Result<Unit> {
        return shareFile(
            context = context,
            filePath = csvPath,
            mimeType = "text/csv",
            subject = title,
            chooserTitle = "Xuất sổ tay từ vựng (CSV / Anki)"
        )
    }

    fun shareText(context: Context, textPath: String, title: String): Result<Unit> {
        return shareFile(
            context = context,
            filePath = textPath,
            mimeType = "text/plain",
            subject = title,
            chooserTitle = "Chia sẻ file văn bản: $title"
        )
    }

    fun shareFile(
        context: Context,
        filePath: String,
        mimeType: String,
        subject: String,
        chooserTitle: String
    ): Result<Unit> = runCatching {
        val file = File(filePath)
        require(file.exists() && file.length() > 0L) { "Không tìm thấy file để chia sẻ" }

        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(subject, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, chooserTitle)
        context.startActivity(chooser)
    }
}
