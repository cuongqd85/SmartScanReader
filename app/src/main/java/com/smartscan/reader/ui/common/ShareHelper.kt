package com.smartscan.reader.ui.common

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object ShareHelper {
    fun sharePdf(context: Context, pdfPath: String, title: String): Result<Unit> = runCatching {
        val file = File(pdfPath)
        require(file.exists() && file.length() > 0L) { "Không tìm thấy file PDF để chia sẻ" }

        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            clipData = ClipData.newRawUri(title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "Chia sẻ PDF: $title")
        context.startActivity(chooser)
    }
}
