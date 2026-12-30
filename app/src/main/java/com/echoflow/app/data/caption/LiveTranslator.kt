package com.echoflow.app.data.caption

import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.settings.AppSettings
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Dual-engine EN -> ZH translator:
 * - Primary offline engine: Google ML Kit (~30MB, 0 RMB, works offline after 1st download)
 * - Optional cloud refinement: Qwen-Flash via AiApiClient (idiomatic spoken phrasing)
 */
class LiveTranslator(private val apiClient: AiApiClient) {
    private val options = TranslatorOptions.Builder()
        .setSourceLanguage(TranslateLanguage.ENGLISH)
        .setTargetLanguage(TranslateLanguage.CHINESE)
        .build()

    private val translator: Translator = Translation.getClient(options)
    private val zhModel = TranslateRemoteModel.Builder(TranslateLanguage.CHINESE).build()

    suspend fun isOfflineModelReady(): Boolean = suspendCancellableCoroutine { cont ->
        RemoteModelManager.getInstance().isModelDownloaded(zhModel)
            .addOnSuccessListener { downloaded ->
                if (cont.isActive) cont.resume(downloaded)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(false)
            }
    }

    suspend fun downloadOfflineModel(): Result<Unit> = suspendCancellableCoroutine { cont ->
        val conditions = DownloadConditions.Builder().build()
        translator.downloadModelIfNeeded(conditions)
            .addOnSuccessListener {
                if (cont.isActive) cont.resume(Result.success(Unit))
            }
            .addOnFailureListener { e ->
                if (cont.isActive) cont.resume(Result.failure(e))
            }
    }

    suspend fun translateOffline(en: String): String? = suspendCancellableCoroutine { cont ->
        if (en.isBlank()) {
            cont.resume("")
            return@suspendCancellableCoroutine
        }
        translator.translate(en)
            .addOnSuccessListener { zh ->
                if (cont.isActive) cont.resume(zh.trim())
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(null)
            }
    }

    suspend fun translate(settings: AppSettings, en: String): String {
        val clean = en.trim()
        if (clean.isEmpty()) return ""
        val preferCloud = settings.captionTranslateMode == "CLOUD_AI"
        if (preferCloud && settings.hasTextKey()) {
            apiClient.translateSentence(settings, clean).getOrNull()?.takeIf { it.isNotBlank() }?.let {
                return it
            }
        }
        if (isOfflineModelReady()) {
            translateOffline(clean)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (settings.hasTextKey()) {
            apiClient.translateSentence(settings, clean).getOrNull()?.takeIf { it.isNotBlank() }?.let {
                return it
            }
        }
        return ""
    }

    fun close() {
        try { translator.close() } catch (_: Exception) {}
    }
}
