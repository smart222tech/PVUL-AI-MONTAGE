package com.pvul.montage.editor

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/** Локальная транскрибация: модель загружается один раз, звук декодируется из выбранного видео. */
object SpeechTranscriber {
    private data class Spec(val url: String, val sha: String)
    private val specs = mapOf(
        "ru" to Spec("https://huggingface.co/rhasspy/vosk-models/resolve/e7ac2109d134b5f2404ba95389b2fb51916d4cab/ru/vosk-model-small-ru-0.22.zip", "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4"),
        "de" to Spec("https://huggingface.co/localstack/vosk-models/resolve/main/vosk-model-small-de-0.15.zip", "b7e53c90b1f0a38456f4cd62b366ecd58803cd97cd42b06438e2c131713d5e43"),
        "en" to Spec("https://huggingface.co/rhasspy/vosk-models/resolve/main/en/vosk-model-small-en-us-0.15.zip", "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"),
        "uk" to Spec("https://huggingface.co/rhasspy/vosk-models/resolve/e7ac2109d134b5f2404ba95389b2fb51916d4cab/uk/vosk-model-small-uk-v3-small.zip", "ee05b6a8c796c53c61cd1c821d38e897e5bd67b4d691d8797ec8f9e5100d4247")
    )

    suspend fun transcribe(context: Context, uri: Uri, language: String, progress: (Float, String) -> Unit): List<SubtitleCue> {
        val spec = specs[language] ?: error("Язык не поддерживается.")
        val directory = installModel(context, language, spec, progress)
        coroutineContext.ensureActive()
        return recognize(context, uri, directory, progress)
    }

    private suspend fun installModel(context: Context, language: String, spec: Spec, progress: (Float, String) -> Unit): File {
        val root = File(context.filesDir, "speech-models").apply { mkdirs() }
        val destination = File(root, language)
        if (File(destination, "am/final.mdl").isFile) return destination
        val archive = File(root, language + ".zip")
        val staging = File(root, language + "-tmp")
        archive.delete()
        staging.deleteRecursively()
        var connection: HttpURLConnection? = null
        try {
            progress(0f, "Загрузка языковой модели " + language.uppercase() + "…")
            connection = (URL(spec.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                setRequestProperty("User-Agent", "PVUL-AI-MONTAGE/0.6")
            }
            if (connection.responseCode !in 200..299) error("Не удалось скачать модель: HTTP " + connection.responseCode)
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(archive).use { output ->
                    val buffer = ByteArray(65536)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        output.write(buffer, 0, n)
                        done += n
                        val fraction = if (total > 0) done.toFloat() / total else 0f
                        progress(fraction.coerceIn(0f, 1f) * 0.55f, "Скачано " + (done / 1048576) + " МБ")
                    }
                }
            }
            val digest = MessageDigest.getInstance("SHA-256")
            archive.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!hash.equals(spec.sha, true)) error("SHA-256 модели не совпадает. Архив отклонён.")
            progress(0.58f, "Распаковка языковой модели…")
            staging.mkdirs()
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                val buffer = ByteArray(65536)
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zip.nextEntry ?: break
                    val file = File(staging, entry.name).canonicalFile
                    if (!file.path.startsWith(staging.canonicalPath + File.separator)) error("Недопустимый путь в архиве.")
                    if (entry.isDirectory) file.mkdirs() else {
                        file.parentFile?.mkdirs()
                        FileOutputStream(file).use { output ->
                            while (true) {
                                val n = zip.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            val modelRoot = staging.walkTopDown().firstOrNull { it.isDirectory && File(it, "am/final.mdl").isFile }
                ?: error("Архив не содержит рабочую модель Vosk.")
            destination.deleteRecursively()
            if (modelRoot == staging) {
                if (!staging.renameTo(destination)) error("Не удалось установить модель.")
            } else if (!modelRoot.renameTo(destination)) {
                modelRoot.copyRecursively(destination, overwrite = true)
            }
            if (!File(destination, "am/final.mdl").isFile) error("Установка модели завершилась неполностью.")
            progress(0.65f, "Модель готова.")
            return destination
        } catch (e: Exception) {
            archive.delete()
            staging.deleteRecursively()
            throw e
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun recognize(context: Context, uri: Uri, modelDir: File, progress: (Float, String) -> Unit): List<SubtitleCue> {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var model: Model? = null
        var recognizer: Recognizer? = null
        val result = mutableListOf<SubtitleCue>()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("В видео нет аудиодорожки.")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: error("Неизвестный аудиоформат.")
            val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val loadedModel = Model(modelDir.absolutePath)
            model = loadedModel
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            fun startRecognizer() {
                if (recognizer == null) recognizer = Recognizer(loadedModel, rate.toFloat()).apply { setWords(true) }
            }
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var id = 0
            var position = 0L
            while (!outputEnded) {
                coroutineContext.ensureActive()
                if (!inputEnded) {
                    val index = decoder.dequeueInputBuffer(10000)
                    if (index >= 0) {
                        val buffer = decoder.getInputBuffer(index) ?: error("Не удалось получить аудиобуфер.")
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val out = decoder.dequeueOutputBuffer(info, 10000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val decoded = decoder.outputFormat
                        rate = decoded.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = decoded.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        encoding = if (decoded.containsKey(MediaFormat.KEY_PCM_ENCODING)) decoded.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                        if (recognizer == null) startRecognizer()
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (out >= 0) {
                        try {
                            if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                startRecognizer()
                                val buffer = decoder.getOutputBuffer(out) ?: error("Пустой буфер декодера.")
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val pcm = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                                val samples = when (encoding) {
                                    AudioFormat.ENCODING_PCM_FLOAT -> {
                                        val floats = pcm.asFloatBuffer()
                                        ShortArray(floats.remaining()) { (floats.get() * 32767f).roundToInt().coerceIn(-32768, 32767).toShort() }
                                    }
                                    AudioFormat.ENCODING_PCM_8BIT -> ShortArray(pcm.remaining()) { (((pcm.get().toInt() and 255) - 128) shl 8).toShort() }
                                    else -> {
                                        val shorts = pcm.asShortBuffer()
                                        ShortArray(shorts.remaining()).also { shorts.get(it) }
                                    }
                                }
                                val channelCount = channels.coerceAtLeast(1)
                                val mono = ShortArray(samples.size / channelCount)
                                for (frame in mono.indices) {
                                    var sum = 0
                                    for (channel in 0 until channelCount) sum += samples[frame * channelCount + channel].toInt()
                                    mono[frame] = (sum / channelCount).coerceIn(-32768, 32767).toShort()
                                }
                                var offset = 0
                                while (offset < mono.size) {
                                    val count = minOf(4096, mono.size - offset)
                                    if (recognizer!!.acceptWaveForm(mono.copyOfRange(offset, offset + count), count)) {
                                        id = collectWords(recognizer!!.result, result, id, sentenceEnd = true)
                                    }
                                    offset += count
                                }
                            }
                            position = maxOf(position, info.presentationTimeUs)
                            if (duration > 0) progress(0.65f + 0.34f * (position.toFloat() / duration).coerceIn(0f, 1f), "Распознано " + (position / 1000000) + " сек.")
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputEnded = true
                        } finally {
                            decoder.releaseOutputBuffer(out, false)
                        }
                    }
                }
            }
            recognizer?.let { id = collectWords(it.finalResult, result, id, sentenceEnd = true) }
            progress(1f, "Готово. Создано субтитров: " + result.size)
            return result.sortedBy { it.startMs }
        } finally {
            runCatching { recognizer?.close() }
            runCatching { model?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun collectWords(json: String, output: MutableList<SubtitleCue>, initialId: Int, sentenceEnd: Boolean = false): Int {
        val words = runCatching { JSONObject(json).optJSONArray("result") }.getOrNull() ?: return initialId
        val group = mutableListOf<Triple<String, Long, Long>>()
        var id = initialId
        fun flush(addPeriod: Boolean = false) {
            if (group.isNotEmpty()) {
                var text = group.joinToString(" ") { it.first }
                    .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                if (addPeriod && text.lastOrNull()?.let { it in ".!?。！？" } == false) text += "."
                if (text.isNotBlank()) output += SubtitleCue(++id, group.first().second, group.last().third, text, isAutoGenerated = true)
                group.clear()
            }
        }
        for (i in 0 until words.length()) {
            val item = words.optJSONObject(i) ?: continue
            val word = item.optString("word").trim()
            if (word.isEmpty()) continue
            val start = (item.optDouble("start", 0.0) * 1000).toLong().coerceAtLeast(0)
            val end = (item.optDouble("end", start / 1000.0) * 1000).toLong().coerceAtLeast(start + 1)
            val currentLength = group.sumOf { it.first.length + 1 }
            val phraseTooLong = currentLength + word.length > 42
            val phraseTooLongInTime = group.isNotEmpty() && end - group.first().second > 4000L
            if (group.isNotEmpty() && (start - group.last().third > 650L || group.size >= 7 || phraseTooLong || phraseTooLongInTime)) flush()
            group += Triple(word, start, end)
        }
        flush(addPeriod = sentenceEnd)
        return id
    }
}
