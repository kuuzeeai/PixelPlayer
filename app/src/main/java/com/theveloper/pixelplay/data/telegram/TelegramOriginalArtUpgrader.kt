package com.theveloper.pixelplay.data.telegram

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Mejora la portada de la canción que está sonando a calidad original, esperando a que el
 * streaming ya haya bajado la cabecera del audio. Solo LEE el archivo que TDLib ya está
 * descargando para la reproducción: no pide descargas propias, así que no afecta al audio
 * ni a la velocidad de carga de otras portadas.
 */
object TelegramOriginalArtUpgrader {

    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun schedule(
        scope: CoroutineScope,
        context: Context,
        repository: TelegramRepository,
        cacheManager: TelegramCacheManager,
        chatId: Long,
        messageId: Long,
        audioFileId: Int
    ) {
        val key = "${chatId}_$messageId"
        val cacheFile = File(context.cacheDir, "telegram_embedded_art_$key.jpg")
        if (cacheFile.exists() && cacheFile.length() > 0L) return
        if (!inFlight.add(key)) return

        scope.launch(Dispatchers.IO) {
            try {
                val deadline = System.currentTimeMillis() + 25_000L
                while (System.currentTimeMillis() < deadline) {
                    val audio = repository.getFile(audioFileId) ?: return@launch
                    when (EmbeddedArtHeadParser.saveIfReady(audio, cacheFile)) {
                        EmbeddedArtHeadParser.ReadyResult.SAVED -> {
                            cacheManager.notifyEmbeddedArtExtracted(chatId, messageId)
                            return@launch
                        }
                        EmbeddedArtHeadParser.ReadyResult.FAILED -> return@launch
                        EmbeddedArtHeadParser.ReadyResult.NEED_MORE -> delay(400L)
                    }
                }
            } finally {
                inFlight.remove(key)
            }
        }
    }
}
