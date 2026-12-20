package com.smartscan.reader.domain.translate

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

interface OfflineTranslator {
    suspend fun isModelDownloaded(): Boolean
    suspend fun downloadModel(requireWifi: Boolean = false): Result<Unit>
    suspend fun deleteModel(): Result<Unit>
    suspend fun translateEnToVi(text: String, autoDownloadIfNeeded: Boolean = false): Result<String>
    fun close()
}

class MlKitTranslator : OfflineTranslator {

    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private val viModel: TranslateRemoteModel by lazy {
        TranslateRemoteModel.Builder(TranslateLanguage.VIETNAMESE).build()
    }

    @Volatile
    private var translator: Translator? = null

    private fun getOrCreateTranslator(): Translator {
        return translator ?: synchronized(this) {
            translator ?: Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.ENGLISH)
                    .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                    .build()
            ).also { translator = it }
        }
    }

    override suspend fun isModelDownloaded(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            modelManager.isModelDownloaded(viModel).await()
        }.getOrDefault(false)
    }

    override suspend fun downloadModel(requireWifi: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val conditionsBuilder = DownloadConditions.Builder()
            if (requireWifi) {
                conditionsBuilder.requireWifi()
            }
            val conditions = conditionsBuilder.build()
            getOrCreateTranslator().downloadModelIfNeeded(conditions).await()
            Unit
        }.recoverCatching { err ->
            throw IllegalStateException(
                "Không thể tải gói dịch Offline Anh–Việt. Hãy kiểm tra kết nối mạng (${err.message ?: "lỗi không rõ"}).",
                err
            )
        }
    }

    override suspend fun deleteModel(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            modelManager.deleteDownloadedModel(viModel).await()
            Unit
        }.recoverCatching { err ->
            throw IllegalStateException(
                "Không thể xóa gói dịch Offline (${err.message ?: "lỗi không rõ"}).",
                err
            )
        }
    }

    override suspend fun translateEnToVi(
        text: String,
        autoDownloadIfNeeded: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Không có nội dung để dịch."))
        }

        runCatching {
            val downloaded = modelManager.isModelDownloaded(viModel).await()
            if (!downloaded) {
                if (!autoDownloadIfNeeded) {
                    throw OfflineModelNotDownloadedException()
                }
                val conditions = DownloadConditions.Builder().build()
                getOrCreateTranslator().downloadModelIfNeeded(conditions).await()
            }
            val translated = getOrCreateTranslator().translate(cleanText).await().trim()
            if (translated.isEmpty()) {
                throw IllegalStateException("Bộ dịch Offline không trả về nội dung.")
            }
            translated
        }
    }

    override fun close() {
        synchronized(this) {
            translator?.close()
            translator = null
        }
    }

    class OfflineModelNotDownloadedException : IllegalStateException(
        "Chưa tải gói dịch Offline Anh–Việt. Hãy vào Cài đặt để tải gói dịch offline (~30MB) hoặc nhập Gemini API Key."
    )
}
