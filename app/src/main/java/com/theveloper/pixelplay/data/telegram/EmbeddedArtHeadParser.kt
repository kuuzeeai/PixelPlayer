package com.theveloper.pixelplay.data.telegram

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import org.drinkless.tdlib.TdApi

/**
 * Lee la portada ORIGINAL incrustada en la cabecera de un audio (MP3 con ID3v2 y FLAC)
 * sin necesitar el archivo completo.
 *
 * Telegram solo entrega una miniatura reducida de la portada; la imagen original vive
 * dentro del propio audio, al principio del archivo. Con esto basta descargar los primeros
 * bytes del audio para recuperarla en calidad original.
 */
object EmbeddedArtHeadParser {

    const val NOT_SUPPORTED = -1L
    const val INITIAL_PROBE_BYTES = 256L * 1024L
    const val MAX_HEAD_BYTES = 16L * 1024L * 1024L

    /**
     * Devuelve cuántos bytes (desde el inicio) hacen falta para tener la portada completa.
     * [available] son los bytes contiguos ya descargados desde el offset 0.
     * Devuelve [NOT_SUPPORTED] si el formato no es compatible o no hay portada en la cabecera.
     */
    fun requiredHeadBytes(file: File, available: Long): Long {
        if (available < 10L) return INITIAL_PROBE_BYTES
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(10)
                raf.seek(0)
                raf.readFully(head)
                when {
                    isId3(head) -> {
                        val tagSize = syncSafe(head, 6).toLong()
                        val footer = if ((head[5].toInt() and 0x10) != 0) 10L else 0L
                        val total = 10L + tagSize + footer
                        if (tagSize <= 0L || total > MAX_HEAD_BYTES) NOT_SUPPORTED else total
                    }
                    isFlac(head) -> flacRequiredBytes(raf, available)
                    else -> NOT_SUPPORTED
                }
            }
        } catch (e: Exception) {
            NOT_SUPPORTED
        }
    }

    /** Extrae los bytes de la imagen de portada (JPEG/PNG/WebP) o null si no hay. */
    fun extractPicture(file: File): ByteArray? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 10L) return null
                val head = ByteArray(10)
                raf.seek(0)
                raf.readFully(head)
                when {
                    isId3(head) -> extractFromId3(raf, head)
                    isFlac(head) -> extractFromFlac(raf)
                    else -> null
                }
            }
        } catch (e: Exception) {
            null
        }
    }


    enum class ReadyResult { SAVED, NEED_MORE, FAILED }

    /**
     * Intenta guardar la portada original usando SOLO los bytes que ya estén en disco.
     * Nunca pide descargas a TDLib, así que no interfiere con el streaming.
     */
    fun saveIfReady(audio: TdApi.File, cacheFile: File): ReadyResult {
        return try {
            val path = audio.local.path
            if (path.isNullOrEmpty()) return ReadyResult.NEED_MORE
            // downloadedPrefixSize solo cuenta desde el byte 0 si downloadOffset == 0
            val have = if (audio.local.isDownloadingCompleted) audio.size
            else if (audio.local.downloadOffset == 0L) audio.local.downloadedPrefixSize
            else 0L
            val total = audio.size.takeIf { it > 0L } ?: audio.expectedSize
            val file = File(path)
            val need = requiredHeadBytes(file, have)
            if (need == NOT_SUPPORTED || (total > 0L && need > total)) return ReadyResult.FAILED
            if (have < need) return ReadyResult.NEED_MORE
            val bytes = extractPicture(file) ?: return ReadyResult.FAILED
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return ReadyResult.FAILED
            java.io.FileOutputStream(cacheFile).use { it.write(bytes) }
            ReadyResult.SAVED
        } catch (e: Exception) {
            ReadyResult.FAILED
        }
    }

    // ---------------------------------------------------------------- FLAC

    private fun flacRequiredBytes(raf: RandomAccessFile, available: Long): Long {
        var pos = 4L
        while (true) {
            if (pos + 4L > available) return pos + 4L
            val h = ByteArray(4)
            raf.seek(pos)
            raf.readFully(h)
            val isLast = (h[0].toInt() and 0x80) != 0
            val type = h[0].toInt() and 0x7F
            val len = ((h[1].toInt() and 0xFF) shl 16) or
                ((h[2].toInt() and 0xFF) shl 8) or
                (h[3].toInt() and 0xFF)
            val end = pos + 4L + len
            if (type == 6) {
                return if (end <= MAX_HEAD_BYTES) end else NOT_SUPPORTED
            }
            if (isLast || end > MAX_HEAD_BYTES) return NOT_SUPPORTED
            pos = end
        }
    }

    private fun extractFromFlac(raf: RandomAccessFile): ByteArray? {
        val length = raf.length()
        var pos = 4L
        var fallback: ByteArray? = null
        while (pos + 4L <= length) {
            val h = ByteArray(4)
            raf.seek(pos)
            raf.readFully(h)
            val isLast = (h[0].toInt() and 0x80) != 0
            val type = h[0].toInt() and 0x7F
            val len = ((h[1].toInt() and 0xFF) shl 16) or
                ((h[2].toInt() and 0xFF) shl 8) or
                (h[3].toInt() and 0xFF)
            val bodyStart = pos + 4L
            if (type == 6) {
                if (len <= 0 || len > MAX_HEAD_BYTES || bodyStart + len > length) return fallback
                val body = ByteArray(len)
                raf.seek(bodyStart)
                raf.readFully(body)
                val parsed = parseFlacPicture(body)
                if (parsed != null) {
                    if (parsed.first == 3) return parsed.second
                    if (fallback == null) fallback = parsed.second
                }
            }
            if (isLast) break
            pos = bodyStart + len
        }
        return fallback
    }

    private fun parseFlacPicture(body: ByteArray): Pair<Int, ByteArray>? {
        return try {
            val buf = ByteBuffer.wrap(body) // big-endian por defecto
            val pictureType = buf.int
            val mimeLen = buf.int
            if (mimeLen < 0 || mimeLen > buf.remaining()) return null
            buf.position(buf.position() + mimeLen)
            val descLen = buf.int
            if (descLen < 0 || descLen > buf.remaining()) return null
            buf.position(buf.position() + descLen)
            if (buf.remaining() < 20) return null
            buf.position(buf.position() + 16) // ancho, alto, profundidad, colores
            val dataLen = buf.int
            if (dataLen <= 0 || dataLen > buf.remaining()) return null
            val data = ByteArray(dataLen)
            buf.get(data)
            if (looksLikeImage(data, 0)) pictureType to data else null
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- ID3v2

    private fun extractFromId3(raf: RandomAccessFile, header: ByteArray): ByteArray? {
        val major = header[3].toInt() and 0xFF
        if (major !in 2..4) return null
        val flags = header[5].toInt() and 0xFF
        val tagSize = syncSafe(header, 6)
        if (tagSize <= 0 || tagSize > MAX_HEAD_BYTES) return null
        if (raf.length() < 10L + tagSize) return null

        var data = ByteArray(tagSize)
        raf.seek(10L)
        raf.readFully(data)
        if (major < 4 && (flags and 0x80) != 0) data = removeUnsynchronisation(data)

        var pos = 0
        if ((flags and 0x40) != 0 && major >= 3) {
            if (data.size < 4) return null
            val ext = if (major == 4) syncSafe(data, 0) else readInt32(data, 0) + 4
            pos = ext.coerceAtLeast(0)
        }

        val idLen = if (major == 2) 3 else 4
        val headerLen = if (major == 2) 6 else 10
        var fallback: ByteArray? = null

        while (pos + headerLen <= data.size) {
            if (data[pos].toInt() == 0) break // relleno
            val id = String(data, pos, idLen, Charsets.ISO_8859_1)
            val size = when (major) {
                2 -> ((data[pos + 3].toInt() and 0xFF) shl 16) or
                    ((data[pos + 4].toInt() and 0xFF) shl 8) or
                    (data[pos + 5].toInt() and 0xFF)
                3 -> readInt32(data, pos + 4)
                else -> syncSafe(data, pos + 4)
            }
            val frameFlags = if (major == 2) 0 else
                ((data[pos + 8].toInt() and 0xFF) shl 8) or (data[pos + 9].toInt() and 0xFF)
            val bodyStart = pos + headerLen
            if (size < 0 || bodyStart.toLong() + size > data.size) break

            val isPicture = (major == 2 && id == "PIC") || (major >= 3 && id == "APIC")
            if (isPicture) {
                var body = data.copyOfRange(bodyStart, bodyStart + size)
                var skip = false
                if (major == 3) {
                    if ((frameFlags and 0x00C0) != 0) skip = true // comprimido / cifrado
                    else if ((frameFlags and 0x0020) != 0 && body.isNotEmpty()) body = body.copyOfRange(1, body.size)
                } else if (major == 4) {
                    if ((frameFlags and 0x000C) != 0) skip = true // comprimido / cifrado
                    else {
                        if ((frameFlags and 0x0002) != 0) body = removeUnsynchronisation(body)
                        if ((frameFlags and 0x0040) != 0 && body.isNotEmpty()) body = body.copyOfRange(1, body.size)
                        if ((frameFlags and 0x0001) != 0 && body.size > 4) body = body.copyOfRange(4, body.size)
                    }
                }
                if (!skip) {
                    val parsed = parseId3Picture(body, major)
                    if (parsed != null) {
                        if (parsed.first == 3) return parsed.second
                        if (fallback == null) fallback = parsed.second
                    }
                }
            }
            pos = bodyStart + size
        }
        return fallback
    }

    private fun parseId3Picture(body: ByteArray, major: Int): Pair<Int, ByteArray>? {
        if (body.size < 8) return null
        val encoding = body[0].toInt() and 0xFF
        var p = 1
        if (major == 2) {
            p += 3 // formato de imagen de 3 letras (JPG/PNG)
        } else {
            while (p < body.size && body[p].toInt() != 0) p++ // tipo MIME
            p++
        }
        if (p >= body.size) return null
        val pictureType = body[p].toInt() and 0xFF
        p++
        p = skipTerminatedText(body, p, encoding)
        if (p >= body.size) return null

        if (looksLikeImage(body, p)) {
            return pictureType to body.copyOfRange(p, body.size)
        }
        // Respaldo: buscar la firma de la imagen cerca del inicio del bloque.
        val limit = minOf(body.size - 4, 2048)
        for (i in 1..limit) {
            if (looksLikeImage(body, i)) {
                return pictureType to body.copyOfRange(i, body.size)
            }
        }
        return null
    }

    private fun skipTerminatedText(b: ByteArray, start: Int, encoding: Int): Int {
        var p = start
        return if (encoding == 1 || encoding == 2) {
            while (p + 1 < b.size && !(b[p].toInt() == 0 && b[p + 1].toInt() == 0)) p += 2
            p + 2
        } else {
            while (p < b.size && b[p].toInt() != 0) p++
            p + 1
        }
    }

    // ---------------------------------------------------------------- utilidades

    private fun isId3(h: ByteArray) =
        h[0] == 'I'.code.toByte() && h[1] == 'D'.code.toByte() && h[2] == '3'.code.toByte()

    private fun isFlac(h: ByteArray) =
        h[0] == 'f'.code.toByte() && h[1] == 'L'.code.toByte() &&
            h[2] == 'a'.code.toByte() && h[3] == 'C'.code.toByte()

    private fun syncSafe(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0x7F) shl 21) or
            ((b[off + 1].toInt() and 0x7F) shl 14) or
            ((b[off + 2].toInt() and 0x7F) shl 7) or
            (b[off + 3].toInt() and 0x7F)

    private fun readInt32(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun removeUnsynchronisation(src: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(src.size)
        var i = 0
        while (i < src.size) {
            val v = src[i].toInt() and 0xFF
            out.write(v)
            if (v == 0xFF && i + 1 < src.size && src[i + 1].toInt() == 0) i++ // saltar el 0x00 insertado
            i++
        }
        return out.toByteArray()
    }

    private fun looksLikeImage(b: ByteArray, off: Int): Boolean {
        if (off < 0 || off + 4 > b.size) return false
        val b0 = b[off].toInt() and 0xFF
        val b1 = b[off + 1].toInt() and 0xFF
        val b2 = b[off + 2].toInt() and 0xFF
        val b3 = b[off + 3].toInt() and 0xFF
        val jpeg = b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF
        val png = b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47
        val webp = b0 == 'R'.code && b1 == 'I'.code && b2 == 'F'.code && b3 == 'F'.code
        return jpeg || png || webp
    }
}
