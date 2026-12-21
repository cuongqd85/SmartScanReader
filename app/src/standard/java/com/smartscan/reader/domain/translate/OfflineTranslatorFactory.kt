package com.smartscan.reader.domain.translate

object OfflineTranslatorFactory {
    fun create(): OfflineTranslator = UnavailableOfflineTranslator()
}
