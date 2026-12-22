package com.smartscan.reader.domain.translate

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class MlKitTranslator : OfflineTranslator {

    private val modelManager: RemoteModelManager by lazy { RemoteModelManager.getInstance() }
    private val viModel: TranslateRemoteModel by lazy {
        TranslateRemoteModel.Builder(TranslateLanguage.VIETNAMESE).build()
    }
    private val lifecycleMutex = Mutex()
    private val translatorLock = Any()

    @Volatile
    private var translator: Translator? = null

    private fun getOrCreateTranslator(): Translator {
        return translator ?: synchronized(translatorLock) {
            translator ?: Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.ENGLISH)
                    .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                    .build()
            ).also { translator = it }
        }
    }

    private fun closeTranslatorLocked() {
        val current = synchronized(translatorLock) {
            val existing = translator
            translator = null
            existing
        }
        runCatching { current?.close() }
    }

    override suspend fun isModelDownloaded(): Boolean = withContext(Dispatchers.IO) {
        try {
            modelManager.isModelDownloaded(viModel).await()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun downloadModel(requireWifi: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            try {
                val conditionsBuilder = DownloadConditions.Builder()
                if (requireWifi) {
                    conditionsBuilder.requireWifi()
                }
                val conditions = conditionsBuilder.build()
                getOrCreateTranslator().downloadModelIfNeeded(conditions).await()
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Result.failure(
                    IllegalStateException(
                        "Không thể tải gói dịch Offline Anh–Việt. Hãy kiểm tra kết nối mạng (${err.message ?: "lỗi không rõ"}).",
                        err
                    )
                )
            }
        }
    }

    override suspend fun deleteModel(): Result<Unit> = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            try {
                closeTranslatorLocked()
                modelManager.deleteDownloadedModel(viModel).await()
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Result.failure(
                    IllegalStateException(
                        "Không thể xóa gói dịch Offline (${err.message ?: "lỗi không rõ"}).",
                        err
                    )
                )
            }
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

        lifecycleMutex.withLock {
            try {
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
                Result.success(translated)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Result.failure(err)
            }
        }
    }

    override fun close() {
        closeTranslatorLocked()
    }
}
