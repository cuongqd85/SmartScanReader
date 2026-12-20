package com.smartscan.reader.ui.navigation

import android.net.Uri

object Routes {
    const val LIBRARY = "library"
    const val VOCAB = "vocab"
    const val SETTINGS = "settings"
    const val ARG_DOCUMENT_ID = "documentId"
    const val ARG_AUTO_TITLED = "autoTitled"
    const val DOCUMENT_DETAIL = "document_detail/{$ARG_DOCUMENT_ID}?$ARG_AUTO_TITLED={$ARG_AUTO_TITLED}"

    fun documentDetail(documentId: String, autoTitled: Boolean = false): String {
        return "document_detail/${Uri.encode(documentId)}?$ARG_AUTO_TITLED=$autoTitled"
    }
}
