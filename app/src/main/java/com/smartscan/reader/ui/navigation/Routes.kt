package com.smartscan.reader.ui.navigation

import android.net.Uri

object Routes {
    const val LIBRARY = "library"
    const val VOCAB = "vocab"
    const val SETTINGS = "settings"
    const val ARG_DOCUMENT_ID = "documentId"
    const val DOCUMENT_DETAIL = "document_detail/{$ARG_DOCUMENT_ID}"

    fun documentDetail(documentId: String): String {
        return "document_detail/${Uri.encode(documentId)}"
    }
}
