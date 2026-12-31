package com.echoflow.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.util.LruCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.floor

enum class EdgeChineseVoice(
    val voiceName: String,
    val displayName: String,
    val style: String,
    val sampleLine: String
) {
    XIAOXIAO("zh-CN-XiaoxiaoNeural", "晓晓", "温暖女声", "放松听，刚才那句话的意思很日常。"),
    YUNXI("zh-CN-YunxiNeural", "云希", "阳光男声", "嗨，这句话用口语听起来更顺耳。"),
    XIAOYI("zh-CN-XiaoyiNeural", "晓伊", "轻柔自然", "别着急，我们慢慢一句一句听懂。"),
    YUNYANG("zh-CN-YunyangNeural", "云扬", "新闻男声", "这一段的核心意思已经帮你译好了。"),
    XIAOBEI_NE("zh-CN-liaoning-XiaobeiNeural", "晓北", "东北特色", "哎呀别紧张，这句话的意思挺简单。");

    companion object {
        fun fromVoiceName(name: String): EdgeChineseVoice =
            entries.firstOrNull { it.voiceName == name } ?: XIAOXIAO
    }
}

/**
 * Pure Kotlin implementation of Microsoft Edge Read-Aloud Sec-MS-GEC v2 token generation.
 * Bit-for-bit matched against edge_tts.drm.generate_sec_ms_gec_v2 (JVM unit-testable).
 */
object EdgeTtsDrm {
    const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    const val SEC_MS_GEC_VERSION = "2-143.0.3650.75"
    private const val WIN_EPOCH = 11644473600.0
    private const val U32 = 0xFFFFFFFFL

    private val SHA256_INITIAL = longArrayOf(
        0x6A09E667L, 0xBB67AE85L, 0x3C6EF372L, 0xA54FF53AL,
        0x510E527FL, 0x9B05688CL, 0x1F83D9ABL, 0x5BE0CD19L
    )
    private val SHA256_STATE = longArrayOf(
        0xFD9FBEA2L, 0x91243CE7L, 0xBE499094L, 0xCD2E1E0AL,
        0x6C006F49L, 0x04BD35ABL, 0xFEB0A7E4L, 0x03EFFBD2L
    )
    private val SHA256_SCHEDULE = longArrayOf(
        0xEB24BF9EL, 0x1558691FL, 0xA0C09EE2L, 0x0CFA32BAL,
        0xA622EE8CL, 0xD1DD9491L, 0xC0DD25A0L, 0xF9E70AB6L,
        0xF0C31573L, 0x7058CE4EL, 0x7188E606L, 0x00E5AB33L,
        0xD258B060L, 0x72766564L
    )
    private val SHA256_K = longArrayOf(
        0x428A2F98L, 0x71374491L, 0xB5C0FBCFL, 0xE9B5DBA5L, 0x3956C25BL, 0x59F111F1L, 0x923F82A4L, 0xAB1C5ED5L,
        0xD807AA98L, 0x12835B01L, 0x243185BEL, 0x550C7DC3L, 0x72BE5D74L, 0x80DEB1FEL, 0x9BDC06A7L, 0xC19BF174L,
        0xE49B69C1L, 0xEFBE4786L, 0x0FC19DC6L, 0x240CA1CCL, 0x2DE92C6FL, 0x4A7484AAL, 0x5CB0A9DCL, 0x76F988DAL,
        0x983E5152L, 0xA831C66DL, 0xB00327C8L, 0xBF597FC7L, 0xC6E00BF3L, 0xD5A79147L, 0x06CA6351L, 0x14292967L,
        0x27B70A85L, 0x2E1B2138L, 0x4D2C6DFCL, 0x53380D13L, 0x650A7354L, 0x766A0ABBL, 0x81C2C92EL, 0x92722C85L,
        0xA2BFE8A1L, 0xA81A664BL, 0xC24B8B70L, 0xC76C51A3L, 0xD192E819L, 0xD6990624L, 0xF40E3585L, 0x106AA070L,
        0x19A4C116L, 0x1E376C08L, 0x2748774CL, 0x34B0BCB5L, 0x391C0CB3L, 0x4ED8AA4AL, 0x5B9CCA4FL, 0x682E6FF3L,
        0x748F82EEL, 0x78A5636FL, 0x84C87814L, 0x8CC70208L, 0x90BEFFFAL, 0xA4506CEBL, 0xBEF9A3F7L, 0xC67178F2L
    )
    private const val SHA256_ADJUSTMENT = 0xC9DC06A7L
    private val SHA256_BLOCK_K = SHA256_K.copyOf().also { it[14] = SHA256_ADJUSTMENT }
    private const val SIGMA0_ADJUST = 0x059C0B80L
    private const val SIGMA1_ADJUST = 0x000B92C0L

    private val CS64_COEFFS = arrayOf(
        0xE82E91B1L to 0xB32700D0L, 0x44DE24C6L to 0x88DFF51DL,
        0x3BEB65BCL to 0x29514038L, 0xC89C5933L to 0xB328CBDFL,
        0x8D1EC211L to 0xD405B4D5L, 0x314EF5D5L to 0x26E55F3CL,
        0xE92491B1L to 0x607801C6L, 0xF0A5B9D5L to 0x82B2C1FBL,
        0x06064CF3L to 0xFA51A3DAL, 0xDA79FA60L to 0x207CC464L,
        0xBED20560L to 0x3C3C74F3L, 0x89F9C9F8L to 0xD2D14B61L,
        0x35FA38C6L to 0xBB04A2C1L, 0xCB49E3C6L to 0xC5626167L
    )
    private const val CS64_FACTOR = 0x82893933L
    private const val CS64_ADJ0 = 0xF2F90B1AL
    private const val CS64_ADJ1 = 0x0B1A0000L

    private fun rol16(v: Long): Long {
        val x = v and U32
        return ((x shl 16) or (x ushr 16)) and U32
    }

    private fun rotr(v: Long, n: Int): Long {
        val x = v and U32
        return ((x ushr n) or (x shl (32 - n))) and U32
    }

    private fun sigma0(v: Long): Long {
        val x = v and U32
        return ((x ushr 7) xor (x shl 25) xor (x ushr 18) xor (x shl 14) xor (x ushr 3)) and U32
    }

    private fun sigma1(v: Long): Long {
        val x = v and U32
        return ((x ushr 17) xor (x shl 15) xor (x ushr 19) xor (x shl 13) xor (x ushr 10)) and U32
    }

    private fun expandSchedule(words: LongArray, firstWord: Int = 16) {
        for (i in firstWord until 64) {
            val s1 = sigma1(words[i - 2])
            val s0 = sigma0(words[i - 15])
            words[i] = (s1 + words[i - 7] + s0 + words[i - 16]) and U32
        }
    }

    private fun sha256Rounds(state: LongArray, words: LongArray, firstRound: Int = 0): LongArray {
        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]
        val constants = if (firstRound == 14) SHA256_BLOCK_K else SHA256_K
        for (i in firstRound until 64) {
            val bigS1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
            val ch = g xor (e and (f xor g))
            val t1 = (h + bigS1 + ch + constants[i] + words[i]) and U32
            val bigS0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
            val maj = (a and b) or (c and (a or b))
            val t2 = (bigS0 + maj) and U32
            h = g
            g = f
            f = e
            e = (d + t1) and U32
            d = c
            c = b
            b = a
            a = (t1 + t2) and U32
        }
        return longArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun sha256Init(first7: ByteArray): LongArray {
        val words = LongArray(64)
        words[14] = ((first7[0].toLong() and 0xFF) shl 16) or
            ((first7[1].toLong() and 0xFF) shl 8) or
            (first7[2].toLong() and 0xFF)
        words[15] = ((first7[3].toLong() and 0xFF) shl 24) or
            ((first7[4].toLong() and 0xFF) shl 16) or
            ((first7[5].toLong() and 0xFF) shl 8) or
            (first7[6].toLong() and 0xFF)
        for (i in 16 until 30) {
            var v = SHA256_SCHEDULE[i - 16]
            if (i - 2 >= 14) {
                val s1 = sigma1(words[i - 2])
                v += if (i == 16) (s1 xor SIGMA1_ADJUST) else s1
            }
            if (i - 7 >= 14) {
                v += words[i - 7]
            }
            if (i - 15 >= 14) {
                val s0 = sigma0(words[i - 15])
                v += if (i == 29) (s0 xor SIGMA0_ADJUST) else s0
            }
            words[i] = v and U32
        }
        words[30] = (
            sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14] +
                SHA256_ADJUSTMENT - SHA256_K[14]
            ) and U32
        expandSchedule(words, 31)
        val working = sha256Rounds(SHA256_STATE, words, 14)
        return LongArray(8) { i -> (SHA256_INITIAL[i] + working[i]) and U32 }
    }

    private fun sha256Digest(data: ByteArray): ByteArray {
        require(data.size >= 7) { "Token salt must contain at least seven bytes" }
        val totalLen = 57 + data.size
        val tail = data.copyOfRange(7, data.size)
        val zeroCount = ((55 - totalLen) % 64 + 64) % 64
        val padded = ByteArray(tail.size + 1 + zeroCount + 8)
        System.arraycopy(tail, 0, padded, 0, tail.size)
        padded[tail.size] = 0x80.toByte()
        val bitLen = totalLen.toLong() * 8L
        for (b in 0 until 8) {
            padded[padded.size - 1 - b] = ((bitLen ushr (b * 8)) and 0xFFL).toByte()
        }

        val state = sha256Init(data.copyOfRange(0, 7))
        val words = LongArray(64)
        var off = 0
        while (off < padded.size) {
            for (i in 0 until 16) {
                val p = off + i * 4
                words[i] = ((padded[p].toLong() and 0xFF) shl 24) or
                    ((padded[p + 1].toLong() and 0xFF) shl 16) or
                    ((padded[p + 2].toLong() and 0xFF) shl 8) or
                    (padded[p + 3].toLong() and 0xFF)
            }
            expandSchedule(words, 16)
            val working = sha256Rounds(state, words, 0)
            for (i in 0 until 8) {
                state[i] = (state[i] + working[i]) and U32
            }
            off += 64
        }

        val out = ByteArray(32)
        for (i in 0 until 8) {
            val w = state[i]
            out[i * 4] = ((w ushr 24) and 0xFFL).toByte()
            out[i * 4 + 1] = ((w ushr 16) and 0xFFL).toByte()
            out[i * 4 + 2] = ((w ushr 8) and 0xFFL).toByte()
            out[i * 4 + 3] = (w and 0xFFL).toByte()
        }
        return out
    }

    private fun readLeU32(bytes: ByteArray, offset: Int): Long {
        return (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
    }

    private fun wordsLe4Even(data: ByteArray): LongArray {
        val padLen = (4 - (data.size % 4)) % 4
        val totalBytes = data.size + padLen
        val padded = ByteArray(totalBytes)
        System.arraycopy(data, 0, padded, 0, data.size)
        var wordCount = totalBytes / 4
        if (wordCount % 2 == 1) wordCount++
        val words = LongArray(wordCount)
        var i = 0
        while (i * 4 < totalBytes) {
            words[i] = readLeU32(padded, i * 4)
            i++
        }
        return words
    }

    private fun cs64Digest(data: ByteArray, digest: ByteArray): Pair<Long, Long> {
        val keyA = readLeU32(digest, 0) or 1L
        val keyB = readLeU32(digest, 4) or 1L
        val factorA = (keyA * CS64_FACTOR) and U32
        val factorB = (keyB * CS64_FACTOR) and U32

        val dataWithZero = ByteArray(data.size + 1)
        System.arraycopy(data, 0, dataWithZero, 1, data.size)
        val extraWords = wordsLe4Even(dataWithZero)

        val totalLen = CS64_COEFFS.size + extraWords.size
        val terms = LongArray(totalLen)
        val offsets = LongArray(totalLen)
        for (i in CS64_COEFFS.indices) {
            val (coeff, off) = CS64_COEFFS[i]
            val f = if (i % 2 == 0) factorA else factorB
            terms[i] = (coeff * f) and U32
            offsets[i] = off
        }
        for (i in extraWords.indices) {
            val w = extraWords[i]
            var term = (w * if (i % 2 == 0) keyA else keyB) and U32
            var off = (rol16(w) * if (i % 2 == 0) 0xEF0569FBL else 0xC31713DBL) and U32
            if (i == 0) {
                term = (term + CS64_ADJ0 * factorA) and U32
                off = (off + CS64_ADJ1) and U32
            }
            terms[CS64_COEFFS.size + i] = term
            offsets[CS64_COEFFS.size + i] = off
        }

        var swapAcc = 0L
        var swapLast = 0L
        var state = 0L
        var acc = 0L
        var i = 0
        while (i < totalLen) {
            val x = terms[i]
            val y = terms[i + 1]
            var t = rol16((offsets[i] + x) and U32)
            var q = (t * 0x76F50F34L) and U32
            swapAcc = (swapAcc + ((rol16(q) * 0xC3EFEA97L + q) and U32)) and U32
            t = rol16((offsets[i + 1] + y) and U32)
            q = (t * 0x1881CE3CL) and U32
            swapLast = (rol16(q) * 0x35BD1EC9L + q) and U32
            swapAcc = (swapAcc + swapLast) and U32

            state = (state * keyA + x) and U32
            state = (rol16(state) * 0xCF98B111L) and U32
            state = (rol16(state) * 0x87085B9FL) and U32
            state = (rol16(state) * 0x12CEB96DL) and U32
            state = (rol16(state) * 0x257E1D83L) and U32
            acc = (acc + state) and U32
            t = (state * keyB + y) and U32
            t = (rol16(t) * 0xA27416F5L) and U32
            t = (rol16(t) * 0xD38396FFL) and U32
            state = (rol16((rol16(t) * 0x7C932B89L) and U32) * 0xBFA49F69L) and U32
            acc = (acc + state) and U32
            i += 2
        }
        return ((swapLast xor state) and U32) to ((swapAcc xor acc) and U32)
    }

    private fun toHexUpper(bytes: ByteArray): String {
        val hex = "0123456789ABCDEF"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(out)
    }

    fun generateSecMsGecV2(unixTimestampSec: Double = System.currentTimeMillis() / 1000.0): String {
        var ticks = unixTimestampSec + WIN_EPOCH
        ticks -= floor(ticks % 300.0)
        val winTicks = ticks * 10_000_000.0
        val input = String.format(Locale.US, "%.0f%s", winTicks, TRUSTED_CLIENT_TOKEN)
            .toByteArray(Charsets.US_ASCII)
        val digest = sha256Digest(input)
        val (csA, csB) = cs64Digest(input, digest)
        val csBytes = byteArrayOf(
            (csA and 0xFFL).toByte(),
            ((csA ushr 8) and 0xFFL).toByte(),
            ((csA ushr 16) and 0xFFL).toByte(),
            ((csA ushr 24) and 0xFFL).toByte(),
            (csB and 0xFFL).toByte(),
            ((csB ushr 8) and 0xFFL).toByte(),
            ((csB ushr 16) and 0xFFL).toByte(),
            ((csB ushr 24) and 0xFFL).toByte()
        )
        return "${toHexUpper(csBytes)}-${toHexUpper(digest)}"
    }
}

/**
 * 免费免 Key 的微软 Edge 在线神经语音客户端（实测国内纯零代理直连）。
 * 内置 4MB 有界 MP3 缓存，支持随时打断 stop()。
 */
object EdgeTtsClient {
    private const val WSS_BASE = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0"

    private val wsClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val audioCache = object : LruCache<String, ByteArray>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    private val activePlayer = AtomicReference<MediaPlayer?>(null)
    private val activeSocket = AtomicReference<WebSocket?>(null)
    @Volatile
    private var activeCompletion: CompletableDeferred<Unit>? = null

    suspend fun synthesizeMp3(text: String, voiceName: String = EdgeChineseVoice.XIAOXIAO.voiceName): ByteArray? =
        withContext(Dispatchers.IO) {
            val clean = text.trim()
            if (clean.isEmpty()) return@withContext null
            val cacheKey = "$voiceName|$clean"
            audioCache.get(cacheKey)?.let { return@withContext it }

            val bytes = withTimeoutOrNull(6500L) {
                fetchViaWebSocket(clean, voiceName)
            }
            if (bytes != null && bytes.size > 256) {
                audioCache.put(cacheKey, bytes)
                bytes
            } else {
                null
            }
        }

    /** 后台静默预合成 MP3 到指定文件（不抢占 activePlayer） */
    suspend fun synthesizeToFile(
        text: String,
        voiceName: String = EdgeChineseVoice.XIAOXIAO.voiceName,
        outFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        val bytes = synthesizeMp3(text, voiceName) ?: return@withContext false
        runCatching {
            outFile.parentFile?.mkdirs()
            outFile.writeBytes(bytes)
            outFile.exists() && outFile.length() > 256L
        }.getOrDefault(false)
    }

    suspend fun speakBlocking(
        context: Context,
        text: String,
        voiceName: String = EdgeChineseVoice.XIAOXIAO.voiceName,
        rate: Float = 1.0f
    ): Boolean = withContext(Dispatchers.IO) {
        val mp3Bytes = synthesizeMp3(text, voiceName) ?: return@withContext false
        val tempFile = File(context.cacheDir, "edge_tts_${System.nanoTime()}.mp3")
        val done = CompletableDeferred<Unit>()
        activeCompletion = done
        var mp: MediaPlayer? = null
        try {
            tempFile.writeBytes(mp3Bytes)
            mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(tempFile.absolutePath)
                setOnCompletionListener { done.complete(Unit) }
                setOnErrorListener { _, _, _ ->
                    done.complete(Unit)
                    true
                }
                prepare()
                if (rate != 1.0f) {
                    runCatching { playbackParams = PlaybackParams().setSpeed(rate.coerceIn(0.75f, 1.35f)) }
                }
                start()
            }
            activePlayer.set(mp)
            withTimeoutOrNull(12_000L) { done.await() }
            true
        } catch (_: Throwable) {
            false
        } finally {
            activePlayer.compareAndSet(mp, null)
            if (activeCompletion === done) activeCompletion = null
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            runCatching { tempFile.delete() }
        }
    }

    fun stop() {
        activeSocket.getAndSet(null)?.let { runCatching { it.cancel() } }
        activeCompletion?.complete(Unit)
        activeCompletion = null
        activePlayer.getAndSet(null)?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
    }

    private suspend fun fetchViaWebSocket(text: String, voiceName: String): ByteArray? {
        val result = CompletableDeferred<ByteArray?>()
        val connId = UUID.randomUUID().toString().replace("-", "")
        val gec = EdgeTtsDrm.generateSecMsGecV2()
        val muid = UUID.randomUUID().toString().replace("-", "").uppercase(Locale.US)
        val url = "$WSS_BASE?TrustedClientToken=${EdgeTtsDrm.TRUSTED_CLIENT_TOKEN}" +
            "&ConnectionId=$connId&Sec-MS-GEC=$gec&Sec-MS-GEC-Version=${EdgeTtsDrm.SEC_MS_GEC_VERSION}"

        val req = Request.Builder()
            .url(url)
            .addHeader("Pragma", "no-cache")
            .addHeader("Cache-Control", "no-cache")
            .addHeader("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .addHeader("User-Agent", UA)
            .addHeader("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .addHeader("Cookie", "muid=$muid;")
            .build()

        val audioOut = ByteArrayOutputStream(32 * 1024)
        val escaped = escapeXml(text)
        val timestamp = edgeDateString()
        val reqId = UUID.randomUUID().toString().replace("-", "")

        val ws = wsClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val cfgMsg = "X-Timestamp:$timestamp\r\n" +
                    "Content-Type:application/json; charset=utf-8\r\n" +
                    "Path:speech.config\r\n\r\n" +
                    "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n"
                webSocket.send(cfgMsg)

                val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>" +
                    "<voice name='$voiceName'><prosody pitch='+0Hz' rate='+0%' volume='+0%'>$escaped</prosody></voice></speak>"
                val ssmlMsg = "X-RequestId:$reqId\r\n" +
                    "Content-Type:application/ssml+xml\r\n" +
                    "X-Timestamp:${timestamp}Z\r\n" +
                    "Path:ssml\r\n\r\n$ssml"
                webSocket.send(ssmlMsg)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("Path:turn.end")) {
                    webSocket.close(1000, "done")
                    result.complete(audioOut.toByteArray())
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val arr = bytes.toByteArray()
                if (arr.size < 2) return
                val headerLen = ((arr[0].toInt() and 0xFF) shl 8) or (arr[1].toInt() and 0xFF)
                val headerEnd = 2 + headerLen
                if (headerEnd >= arr.size) return
                val headerStr = String(arr, 2, headerLen, Charsets.UTF_8)
                if (headerStr.contains("Path:audio") && !headerStr.contains("Content-Type:null")) {
                    audioOut.write(arr, headerEnd, arr.size - headerEnd)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                result.complete(null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!result.isCompleted) {
                    val data = audioOut.toByteArray()
                    result.complete(if (data.size > 256) data else null)
                }
            }
        })
        activeSocket.set(ws)
        return try {
            result.await()
        } finally {
            activeSocket.compareAndSet(ws, null)
            runCatching { ws.close(1000, "end") }
        }
    }

    private fun edgeDateString(): String {
        val sdf = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(System.currentTimeMillis())
    }

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
