package com.smartscan.reader.domain.translate

interface OfflineTranslator {
    suspend fun isModelDownloaded(): Boolean
    suspend fun downloadModel(requireWifi: Boolean = false): Result<Unit>
    suspend fun deleteModel(): Result<Unit>
    suspend fun translateEnToVi(text: String, autoDownloadIfNeeded: Boolean = false): Result<String>
    fun close()
}

class OfflineModelNotDownloadedException : IllegalStateException(
    "Chưa tải gói dịch Offline Anh–Việt. Hãy vào Cài đặt để tải gói dịch offline (~30MB) hoặc nhập AI API Key."
)

class OfflineTranslateUnavailableException : IllegalStateException(
    "Bạn đang dùng bản Siêu nhẹ (không kèm dịch Offline). Hãy dùng Dịch AI Online trong Cài đặt hoặc cài bản Full Offline nếu cần dịch không mạng."
)

class UnavailableOfflineTranslator : OfflineTranslator {
    override suspend fun isModelDownloaded(): Boolean = false

    override suspend fun downloadModel(requireWifi: Boolean): Result<Unit> =
        Result.failure(OfflineTranslateUnavailableException())

    override suspend fun deleteModel(): Result<Unit> =
        Result.failure(OfflineTranslateUnavailableException())

    override suspend fun translateEnToVi(
        text: String,
        autoDownloadIfNeeded: Boolean
    ): Result<String> = Result.failure(OfflineTranslateUnavailableException())

    override fun close() = Unit
}
