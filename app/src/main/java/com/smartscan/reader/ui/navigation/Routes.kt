package com.smartscan.reader.ui.navigation

import android.net.Uri

object Routes {
    const val LIBRARY = "library"
    const val VOCAB = "vocab"
    const val SETTINGS = "settings"
    const val ARG_DOCUMENT_ID = "documentId"
    const val ARG_AUTO_TITLED = "autoTitled"
    const val ARG_INITIAL_PAGE = "page"
    const val ARG_OPEN_READER = "openReader"
    const val DOCUMENT_DETAIL =
        "document_detail/{$ARG_DOCUMENT_ID}?$ARG_AUTO_TITLED={$ARG_AUTO_TITLED}&$ARG_INITIAL_PAGE={$ARG_INITIAL_PAGE}&$ARG_OPEN_READER={$ARG_OPEN_READER}"

    fun documentDetail(
        documentId: String,
        autoTitled: Boolean = false,
        initialPageIndex: Int = 0,
        openReader: Boolean = false
    ): String {
        val safePage = initialPageIndex.coerceAtLeast(0)
        return "document_detail/${Uri.encode(documentId)}?$ARG_AUTO_TITLED=$autoTitled&$ARG_INITIAL_PAGE=$safePage&$ARG_OPEN_READER=$openReader"
    }
}
