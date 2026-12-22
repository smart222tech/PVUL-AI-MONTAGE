package com.pvul.montage.editor

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.max

/** On-device Silero VAD v6.2.1 inference. Model is downloaded once and SHA-256 verified. */
object SileroVadDetector {
    private const val MODEL_URL = "https://raw.githubusercontent.com/snakers4/silero-vad/60b7ffa243625ebdc1070275a29f18c87843786a/src/silero_vad/data/silero_vad.onnx"
    private const val MODEL_SHA256 = "1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3"
    private const val SAMPLE_RATE = 16000
    private const val FRAME_SAMPLES = 512
    private const val CONTEXT_SAMPLES = 64

    fun detect(
        context: Context,
        uri: Uri,
        durationMs: Long,
        onModelProgress: (Float) -> Unit = {},
        onProgress: (Float) -> Unit = {}
    ): List<SpeechRegion> {
        val modelFile = ensureModel(context, onModelProgress)
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(1)
            setInterOpNumThreads(1)
        }
        val session = try {
            environment.createSession(modelFile.absolutePath, options)
        } finally {
            options.close()
        }
        return try {
            val probabilities = mutableListOf<Float>()
            val runner = Runner(environment, session)
            decodeAudio(context, uri, durationMs, runner, probabilities, onProgress)
            SpeechTimestampBuilder.build(probabilities, durationMs)
        } finally {
            session.close()
        }
    }

    private fun ensureModel(context: Context, onProgress: (Float) -> Unit): File {
        val directory = File(context.filesDir, "models").apply { mkdirs() }
        val target = File(directory, "silero_vad_v6_2_1.onnx")
        if (target.isFile && sha256(target) == MODEL_SHA256) {
            onProgress(1f)
            return target
        }
        target.delete()
        val temporary = File(directory, target.name + ".download")
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            requestMethod = "GET"
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Не удалось скачать Silero VAD: HTTP ${connection.responseCode}")
            }
            val total = connection.contentLengthLong
            var received = 0L
            connection.inputStream.use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException("Загрузка модели отменена")
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        if (total > 0L) onProgress((received.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (sha256(temporary) != MODEL_SHA256) {
                throw SecurityException("Контрольная сумма Silero VAD не совпала. Файл отклонён.")
            }
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
            onProgress(1f)
            return target
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun decodeAudio(
        context: Context,
        uri: Uri,
        durationMs: Long,
        runner: Runner,
        probabilities: MutableList<Float>,
        onProgress: (Float) -> Unit
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var codecStarted = false
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("В видео отсутствует аудиодорожка")
            extractor.selectTrack(track)
            val inputFormat = extractor.getTrackFormat(track)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("Неизвестный аудиоформат")
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()
            codecStarted = true

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var outputRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var outputChannels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT
            var resampler = LinearResampler(outputRate) { sample -> runner.push(sample, probabilities) }
            var processedSamples = 0L

            while (!outputDone) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Анализ речи отменён")
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val input = codec.getInputBuffer(inputIndex) ?: error("Audio input buffer unavailable")
                        input.clear()
                        val size = extractor.readSampleData(input, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val outputIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = codec.outputFormat
                        outputRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        outputChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
                            format.getInteger(MediaFormat.KEY_PCM_ENCODING) else android.media.AudioFormat.ENCODING_PCM_16BIT
                        resampler = LinearResampler(outputRate) { sample -> runner.push(sample, probabilities) }
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outputIndex >= 0) {
                        val output = codec.getOutputBuffer(outputIndex)
                        if (output != null && info.size > 0) {
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            val data = output.order(ByteOrder.LITTLE_ENDIAN)
                            val bytesPerSample = if (pcmEncoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                            val frameBytes = bytesPerSample * outputChannels
                            while (data.remaining() >= frameBytes) {
                                var mono = 0f
                                repeat(outputChannels) {
                                    mono += if (bytesPerSample == 4) data.float else data.short.toFloat() / 32768f
                                }
                                resampler.push(mono / outputChannels.coerceAtLeast(1))
                                processedSamples++
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        val decodedMs = if (outputRate > 0) processedSamples * 1000L / outputRate else 0L
                        onProgress((decodedMs.toFloat() / durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f))
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
            }
            runner.flushPartial(probabilities)
            onProgress(1f)
        } finally {
            if (codec != null) {
                if (codecStarted) runCatching { codec.stop() }
                codec.release()
            }
            extractor.release()
        }
    }

    private class LinearResampler(sampleRate: Int, private val emit: (Float) -> Unit) {
        private val step = sampleRate.toDouble() / SAMPLE_RATE.toDouble()
        private var inputIndex = -1L
        private var previous = 0f
        private var nextTarget = 0.0

        fun push(sample: Float) {
            inputIndex++
            if (inputIndex == 0L) {
                previous = sample
                emit(sample)
                nextTarget = step
                return
            }
            while (nextTarget <= inputIndex.toDouble()) {
                val fraction = (nextTarget - (inputIndex - 1L)).toFloat().coerceIn(0f, 1f)
                emit(previous + (sample - previous) * fraction)
                nextTarget += step
            }
            previous = sample
        }
    }

    private class Runner(
        private val environment: OrtEnvironment,
        private val session: OrtSession
    ) {
        private val state = Array(2) { Array(1) { FloatArray(128) } }
        private val context = FloatArray(CONTEXT_SAMPLES)
        private val frame = FloatArray(FRAME_SAMPLES)
        private var framePosition = 0

        fun push(sample: Float, probabilities: MutableList<Float>) {
            frame[framePosition++] = sample.coerceIn(-1f, 1f)
            if (framePosition == FRAME_SAMPLES) {
                probabilities += infer(frame)
                framePosition = 0
            }
        }

        fun flushPartial(probabilities: MutableList<Float>) {
            if (framePosition > 0) {
                probabilities += infer(frame.copyOf())
                framePosition = 0
            }
        }

        private fun infer(samples: FloatArray): Float {
            val input = Array(1) { FloatArray(CONTEXT_SAMPLES + FRAME_SAMPLES) }
            System.arraycopy(context, 0, input[0], 0, CONTEXT_SAMPLES)
            System.arraycopy(samples, 0, input[0], CONTEXT_SAMPLES, FRAME_SAMPLES)
            System.arraycopy(input[0], input[0].size - CONTEXT_SAMPLES, context, 0, CONTEXT_SAMPLES)

            val inputTensor = OnnxTensor.createTensor(environment, input)
            val stateTensor = OnnxTensor.createTensor(environment, state)
            val sampleRateTensor = OnnxTensor.createTensor(environment, longArrayOf(SAMPLE_RATE.toLong()))
            try {
                val outputs = session.run(mapOf("input" to inputTensor, "state" to stateTensor, "sr" to sampleRateTensor))
                try {
                    val output = outputs[0].value as Array<FloatArray>
                    val nextState = outputs[1].value as Array<Array<FloatArray>>
                    for (layer in 0 until 2) {
                        System.arraycopy(nextState[layer][0], 0, state[layer][0], 0, 128)
                    }
                    return output[0][0].coerceIn(0f, 1f)
                } finally {
                    outputs.close()
                }
            } finally {
                inputTensor.close()
                stateTensor.close()
                sampleRateTensor.close()
            }
        }
    }
}
