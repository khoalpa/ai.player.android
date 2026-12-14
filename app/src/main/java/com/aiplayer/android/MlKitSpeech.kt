package com.aiplayer.android

import android.content.Context
import android.media.AudioFormat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONArray

@OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
internal object MlKitSpeech {
    private const val RATE = 16_000
    private const val BYTES_PER_SECOND = RATE * 2L
    private const val RETRY_WINDOW_SECONDS = 8
    private const val PREFIX = "mlkit-speech:"
    private val locales = linkedMapOf(
        "zh" to "cmn-Hans-CN",
        "zh-TW" to "cmn-Hant-TW",
        "de" to "de-DE",
        "en" to "en-US",
        "es" to "es-ES",
        "fr" to "fr-FR",
        "hi" to "hi-IN",
        "it" to "it-IT",
        "ja" to "ja-JP",
        "ko" to "ko-KR",
        "pl" to "pl-PL",
        "pt-BR" to "pt-BR",
        "ru" to "ru-RU",
        "tr" to "tr-TR",
        "vi" to "vi-VN"
    )
    private val io = CoroutineScope(Dispatchers.IO)
    private val modelLocks = locales.mapValues { Mutex() }

    data class Transfer(val downloaded: Long, val total: Long)
    private val transfers = java.util.concurrent.ConcurrentHashMap<String, Transfer>()
    @JvmStatic fun transfer(language: String) = transfers[language]

    private fun sizes(context: Context) =
        context.getSharedPreferences("mlkit_speech_downloads", Context.MODE_PRIVATE)

    @JvmStatic fun downloadBytes(context: Context, language: String) =
        sizes(context).getLong(language, -1L)

    @JvmStatic fun supportedLanguages(): List<String> = locales.keys.sorted()

    @JvmStatic fun key(language: String) = PREFIX + language

    @JvmStatic fun isKey(model: String?) = model?.startsWith(PREFIX) == true

    @JvmStatic fun status(context: Context, language: String, result: Consumer<String>) {
        io.launch {
            val status = try {
                if (modelLocks[language]?.isLocked == true) FeatureStatus.DOWNLOADING
                else client(language)?.use { withTimeout(5_000) { it.checkStatus() } }
            } catch (error: Exception) {
                Log.d("MlKitSpeech", "Status check failed", error)
                null
            } catch (error: LinkageError) {
                Log.w("MlKitSpeech", "Speech SDK unavailable", error)
                null
            }
            android.os.Handler(context.mainLooper).post {
                result.accept(when (status) {
                    FeatureStatus.AVAILABLE -> "models.mlkit_asr_ready"
                    FeatureStatus.DOWNLOADING -> "models.mlkit_asr_downloading"
                    FeatureStatus.DOWNLOADABLE -> "models.mlkit_asr_downloadable"
                    else -> "models.mlkit_asr_unavailable"
                })
            }
        }
    }

    @JvmStatic fun download(
        context: Context, language: String, wifiOnly: Boolean, started: Runnable, result: Consumer<String?>
    ) {
        io.launch {
            val error = try {
                val recognizer = client(language) ?: throw IOException("ML Kit unavailable")
                recognizer.use {
                    modelLocks.getValue(language).withLock {
                        prepare(context, language, it, wifiOnly) {
                            android.os.Handler(context.mainLooper).post(started)
                        }
                    }
                }
                null
            } catch (failure: Exception) {
                Log.w("MlKitSpeech", "Model download failed", failure)
                if (failure is WifiRequired) "models.mlkit_asr_wifi" else "models.named_download_failed"
            } catch (failure: LinkageError) {
                Log.w("MlKitSpeech", "Speech SDK unavailable", failure)
                "models.mlkit_asr_unavailable"
            }
            android.os.Handler(context.mainLooper).post { result.accept(error) }
        }
    }

    @JvmStatic fun start(
        context: Context, generator: OriginalAudioCaptionGenerator, video: Uri, track: Int,
        language: String, wifiOnly: Boolean, callback: OriginalAudioCaptionGenerator.Callback
    ) {
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            if (!callback.isCancelled) callback.onFailed(UiText.label("models.mlkit_asr_permission"))
            return
        }
        io.launch {
            try {
                val cues = coroutineScope {
                    val work = coroutineContext[Job]!!
                    val monitor = launch {
                        while (!callback.isCancelled) delay(150)
                        work.cancel()
                    }
                    try {
                        if (callback.isCancelled) throw CancellationException()
                        val recognizer = client(language) ?: throw IOException("ML Kit unavailable")
                        recognizer.use {
                            modelLocks.getValue(language).withLock {
                                prepare(context, language, it, wifiOnly) {
                                    val stage = UiText.label("models.mlkit_asr_downloading")
                                    callback.onModelStage(stage)
                                    callback.onStatus(stage)
                                }
                            }
                            recognize(context, it, generator, video, track, callback)
                        }
                    } finally {
                        monitor.cancel()
                    }
                }
                if (!callback.isCancelled) callback.onFinished(cues, if (cues.isEmpty()) {
                    UiText.label("task.asr_no_speech")
                } else {
                    UiText.label("task.asr_complete", "count", cues.size.toString())
                })
            } catch (error: CancellationException) {
                if (!callback.isCancelled) failed(callback, error)
            } catch (error: Exception) {
                if (!callback.isCancelled) failed(callback, error)
            } catch (error: LinkageError) {
                if (!callback.isCancelled) failed(callback, error)
            }
        }
    }

    private fun failed(callback: OriginalAudioCaptionGenerator.Callback, error: Throwable) {
        Log.w("MlKitSpeech", "On-device recognition unavailable", error)
        callback.onFailed(when (error) {
            is WifiRequired -> UiText.label("models.mlkit_asr_wifi")
            is RecognitionFailure -> UiText.label("task.asr_failed", "detail", error.message)
            else -> UiText.label("models.mlkit_asr_unavailable")
        })
    }

    private class WifiRequired : IOException()

    private class RecognitionFailure(error: com.google.mlkit.genai.common.GenAiException) :
        IOException("ML Kit (" + error.errorCode + ")", error)

    private fun client(language: String): SpeechRecognizer? {
        if (Build.VERSION.SDK_INT < 31) return null
        val tag = locales[language] ?: return null
        return SpeechRecognition.getClient(speechRecognizerOptions {
            locale = Locale.forLanguageTag(tag)
            preferredMode = SpeechRecognizerOptions.Mode.MODE_BASIC
        })
    }

    private suspend fun prepare(
        context: Context, language: String, recognizer: SpeechRecognizer, wifiOnly: Boolean,
        onDownloading: () -> Unit
    ) {
        when (withTimeout(5_000) { recognizer.checkStatus() }) {
            FeatureStatus.AVAILABLE -> return
            FeatureStatus.DOWNLOADABLE -> {
                if (wifiOnly) {
                    val manager = context.getSystemService(ConnectivityManager::class.java)
                    val network = manager?.getNetworkCapabilities(manager.activeNetwork)
                    if (network?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true ||
                        !network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ) throw WifiRequired()
                }
                sizes(context).edit().remove(language).apply()
                var total = -1L
                transfers[language] = Transfer(0, total)
                try {
                    onDownloading()
                    withTimeout(300_000) {
                        recognizer.download().first { event ->
                            when (event) {
                                is DownloadStatus.DownloadFailed -> throw IOException("Model download failed")
                                is DownloadStatus.DownloadStarted -> {
                                    total = event.bytesToDownload
                                    transfers[language] = Transfer(0, total)
                                }
                                is DownloadStatus.DownloadProgress ->
                                    transfers[language] = Transfer(event.totalBytesDownloaded, total)
                                else -> Unit
                            }
                            event is DownloadStatus.DownloadCompleted
                        }
                    }
                    if (total > 0) sizes(context).edit().putLong(language, total).apply()
                } finally {
                    transfers.remove(language)
                }
            }
            FeatureStatus.DOWNLOADING -> {
                onDownloading()
                withTimeout(300_000) {
                    while (recognizer.checkStatus() == FeatureStatus.DOWNLOADING) delay(1_000)
                    if (recognizer.checkStatus() != FeatureStatus.AVAILABLE) {
                        throw IOException("Model download failed")
                    }
                }
            }
            else -> throw IOException("ML Kit unavailable")
        }
    }

    @JvmStatic fun playback(
        context: Context, generator: OriginalAudioCaptionGenerator, video: Uri?, track: Int,
        key: String, start: Long, stop: Long, pcm: ByteArray?, rate: Int,
        callback: OriginalAudioCaptionGenerator.Callback
    ) {
        io.launch {
            try {
                if (callback.isCancelled) return@launch
                val recognizer = client(key.removePrefix(PREFIX)) ?: throw IOException("ML Kit unavailable")
                val cues = recognizer.use {
                    if (withTimeout(5000) { it.checkStatus() } != FeatureStatus.AVAILABLE)
                        throw IOException("ML Kit unavailable")
                    recognize(context, it, generator, video, track, callback, start, stop, pcm, rate)
                }
                if (!callback.isCancelled) callback.onFinished(cues, "")
            } catch (error: LinkageError) {
                if (!callback.isCancelled) failed(callback, error)
            } catch (error: Exception) {
                if (!callback.isCancelled) callback.onFailed(UiText.label("player.buffer_asr_failed"))
            }
        }
    }

    private suspend fun recognize(
        context: Context, recognizer: SpeechRecognizer, generator: OriginalAudioCaptionGenerator,
        video: Uri?, track: Int, callback: OriginalAudioCaptionGenerator.Callback,
        startMs: Long = 0, stopMs: Long = Long.MAX_VALUE, audio: ByteArray? = null, sampleRate: Int = 0
    ): List<TranscriptCue> {
        val file = File.createTempFile("mlkit-audio-", ".pcm", context.cacheDir)
        val timestamps = AudioTimestampMap()
        try {
            callback.onModelStage(UiText.label("models.mlkit_asr"))
            var sourceFrames = 0L
            val mediaEnd = file.outputStream().buffered().use { output ->
                val sink = OriginalAudioCaptionGenerator.PcmOutput { pcm, size, rate, timeUs ->
                    val start = sourceFrames * RATE / rate
                    sourceFrames += size / 2
                    val frames = (sourceFrames * RATE / rate - start).toInt()
                    val converted = ByteArray(frames * 2)
                    for (index in 0 until frames) {
                        val source = (index.toLong() * rate / RATE).toInt().coerceAtMost(size / 2 - 1) * 2
                        converted[index * 2] = pcm[source]
                        converted[index * 2 + 1] = pcm[source + 1]
                    }
                    timestamps.append(timeUs, frames, RATE)
                    output.write(converted)
                }
                if (audio == null) {
                    generator.decodeForMlKit(requireNotNull(video), track, callback, startMs, stopMs, sink)
                } else {
                    sink.write(audio, audio.size, sampleRate, startMs * 1000)
                    stopMs
                }
            }
            if (callback.isCancelled) throw CancellationException()
            if (file.length() == 0L) return emptyList()
            val streamed = try {
                stream(recognizer, file, timestamps, mediaEnd, callback)
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                Log.d("MlKitSpeech", "Streaming recognition timed out", error)
                emptyList()
            } catch (error: IOException) {
                Log.d("MlKitSpeech", "Streaming recognition failed", error)
                emptyList()
            }
            if (streamed.isNotEmpty()) return streamed
            if (callback.isCancelled) throw CancellationException()
            return recognizeFileWindows(context, recognizer, file, timestamps, mediaEnd, callback)
        } finally {
            file.delete()
        }
    }

    private suspend fun stream(
        recognizer: SpeechRecognizer, file: File, timestamps: AudioTimestampMap, mediaEnd: Long,
        callback: OriginalAudioCaptionGenerator.Callback
    ): List<TranscriptCue> = coroutineScope {
        val pipe = ParcelFileDescriptor.createPipe()
        val results = mutableListOf<SpeechRecognizerResponse.FinalTextResponse>()
        val mediaDuration = file.length() * 1_000 / BYTES_PER_SECOND
        pipe[0].use { read ->
            pipe[1].use { write ->
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
                val audio = AudioSource.fromPfd(read, AudioSource.Mode.STREAMING, format)
                try {
                    val request = speechRecognizerRequest {
                        audioSource = audio
                        recognitionOptions { enableWordTiming = true }
                    }
                    val sentAllAudio = AtomicBoolean()
                    val writer = launch {
                        write.use {
                            feedPcm(file, it, timestamps, mediaEnd, callback)
                            sentAllAudio.set(true)
                        }
                    }
                    try {
                        withTimeout(mediaDuration + 30_000) {
                            recognizer.startRecognition(request).first { response ->
                                when (response) {
                                    is SpeechRecognizerResponse.FinalTextResponse -> results.add(response)
                                    is SpeechRecognizerResponse.ErrorResponse -> throw RecognitionFailure(response.e)
                                    else -> Unit
                                }
                                response is SpeechRecognizerResponse.CompletedResponse
                            }
                            if (!sentAllAudio.get()) throw IOException("Recognition ended before audio EOF")
                            writer.join()
                        }
                    } finally {
                        writer.cancel()
                    }
                } finally {
                    audio.close()
                }
            }
        }
        buildCues(results, timestamps, mediaDuration, mediaEnd)
    }

    private suspend fun recognizeFileWindows(
        context: Context, recognizer: SpeechRecognizer, file: File, timestamps: AudioTimestampMap,
        mediaEnd: Long, callback: OriginalAudioCaptionGenerator.Callback
    ): List<TranscriptCue> {
        val window = File.createTempFile("mlkit-window-", ".pcm", context.cacheDir)
        val buffer = ByteArray((BYTES_PER_SECOND * RETRY_WINDOW_SECONDS).toInt())
        val cues = mutableListOf<TranscriptCue>()
        val length = file.length()
        var consumed = 0L
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                while (consumed < length) {
                    if (callback.isCancelled) throw CancellationException()
                    val count = minOf(buffer.size.toLong(), length - consumed).toInt()
                    input.readFully(buffer, 0, count)
                    val started = SystemClock.elapsedRealtime()
                    window.outputStream().use { it.write(buffer, 0, count) }
                    val parts = mutableListOf<String>()
                    AudioSource.fromFile(window).use { audio ->
                        val request = speechRecognizerRequest { audioSource = audio }
                        withTimeout(30_000) {
                            recognizer.startRecognition(request).first { response ->
                                when (response) {
                                    is SpeechRecognizerResponse.FinalTextResponse ->
                                        if (response.text.isNotBlank()) parts.add(response.text.trim())
                                    is SpeechRecognizerResponse.ErrorResponse -> throw RecognitionFailure(response.e)
                                    else -> Unit
                                }
                                response is SpeechRecognizerResponse.CompletedResponse
                            }
                        }
                    }
                    val startMs = consumed * 1_000 / BYTES_PER_SECOND
                    consumed += count
                    val endMs = consumed * 1_000 / BYTES_PER_SECOND
                    val start = timestamps.mediaMs(startMs)
                    val end = minOf(mediaEnd, timestamps.mediaEndMs(endMs))
                    if (parts.isNotEmpty() && end > start) {
                        cues.add(TranscriptSentences.cue(start, end, parts.joinToString(" ")))
                    }
                    callback.onAudioProgress(end, mediaEnd, endMs - startMs,
                        SystemClock.elapsedRealtime() - started)
                }
            }
            return cues
        } finally {
            window.delete()
        }
    }

    private suspend fun feedPcm(
        file: File, pipe: ParcelFileDescriptor, timestamps: AudioTimestampMap, mediaEnd: Long,
        callback: OriginalAudioCaptionGenerator.Callback
    ) {
        val descriptor = pipe.fileDescriptor
        Os.fcntlInt(descriptor, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
        file.inputStream().buffered().use { input ->
            val block = ByteArray(3_200)
            var sent = 0L
            var reported = 0L
            var lastReportAt = SystemClock.elapsedRealtime()
            while (true) {
                val count = input.read(block)
                if (count < 0) break
                var offset = 0
                while (offset < count) {
                    try {
                        offset += Os.write(descriptor, block, offset, count - offset)
                    } catch (error: ErrnoException) {
                        if (error.errno != OsConstants.EAGAIN) throw IOException("Could not stream PCM", error)
                        delay(10)
                    }
                }
                sent += count
                val pcmMs = sent * 1_000 / BYTES_PER_SECOND
                if (pcmMs - reported >= 5_000) {
                    val now = SystemClock.elapsedRealtime()
                    callback.onAudioProgress(timestamps.mediaEndMs(pcmMs), mediaEnd,
                        pcmMs - reported, now - lastReportAt)
                    reported = pcmMs
                    lastReportAt = now
                }
                delay(count * 1_000 / BYTES_PER_SECOND)
            }
        }
    }

    private fun buildCues(
        results: List<SpeechRecognizerResponse.FinalTextResponse>, timestamps: AudioTimestampMap,
        duration: Long, mediaEnd: Long
    ): List<TranscriptCue> {
        val spoken = results.filter { it.text.isNotBlank() }
        return spoken.mapIndexed { index, response ->
            val words = response.wordTimings
            val first = words.firstOrNull()?.timestampMs
                ?: throw IOException("ML Kit did not return word timing")
            val last = words.last().timestampMs
            if (first !in 0 until duration || last < first || last >= duration) {
                throw IOException("ML Kit returned invalid word timing")
            }
            val next = spoken.getOrNull(index + 1)?.wordTimings?.firstOrNull()?.timestampMs ?: duration
            if (next <= last) throw IOException("ML Kit returned overlapping speech segments")
            val start = timestamps.mediaMs(first)
            val end = minOf(mediaEnd, timestamps.mediaEndMs(minOf(next, last + 450)))
            val cue = TranscriptSentences.cue(start, maxOf(start + 1, end), response.text.trim())
            var cursor = 0
            val positions = JSONArray()
            for (word in words) {
                val position = cue.sourceText.indexOf(word.text, cursor, ignoreCase = true)
                if (position < 0) continue
                positions.put(JSONArray().put(position).put(timestamps.mediaMs(word.timestampMs)))
                cursor = position + word.text.length
            }
            if (positions.length() > 0) cue.wordStarts = positions
            cue
        }
    }


}
