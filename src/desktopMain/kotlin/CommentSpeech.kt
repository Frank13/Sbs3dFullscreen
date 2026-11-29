import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent
import javax.sound.sampled.Mixer

/** Longest a comment's synthesis may take before it's given up (PowerShell startup included). */
private const val SynthesisTimeoutS = 60L

/**
 * Turns the text file named by SBS3D_TTS_TEXT into the WAV file SBS3D_TTS_WAV with the Windows
 * (SAPI) voice of the SBS3D_TTS_LANGUAGE language - exact culture first (fr-FR), then any voice of
 * the same language (fr-CA), else the Windows default voice, like CameraSync3D falls back to the
 * device language. The values go through environment variables rather than the command line so a
 * comment can't be interpreted as PowerShell code.
 */
private val SynthesisScript = """
    ${'$'}ErrorActionPreference = 'Stop'
    Add-Type -AssemblyName System.Speech
    ${'$'}s = New-Object System.Speech.Synthesis.SpeechSynthesizer
    try {
        ${'$'}lang = ${'$'}env:SBS3D_TTS_LANGUAGE
        ${'$'}voices = @(${'$'}s.GetInstalledVoices() | Where-Object { ${'$'}_.Enabled })
        ${'$'}v = ${'$'}voices | Where-Object { ${'$'}_.VoiceInfo.Culture.Name -eq ${'$'}lang } | Select-Object -First 1
        if (-not ${'$'}v) {
            ${'$'}two = ${'$'}lang.Split('-')[0]
            ${'$'}v = ${'$'}voices | Where-Object { ${'$'}_.VoiceInfo.Culture.TwoLetterISOLanguageName -eq ${'$'}two } | Select-Object -First 1
        }
        if (${'$'}v) { ${'$'}s.SelectVoice(${'$'}v.VoiceInfo.Name) }
        ${'$'}text = [System.IO.File]::ReadAllText(${'$'}env:SBS3D_TTS_TEXT, [System.Text.Encoding]::UTF8)
        ${'$'}s.SetOutputToWaveFile(${'$'}env:SBS3D_TTS_WAV)
        ${'$'}s.Speak(${'$'}text)
    } finally {
        ${'$'}s.Dispose()
    }
""".trimIndent()

/**
 * Reads the playlist photo comments aloud (Playlist.isCommentTts), the desktop counterpart of
 * CameraSync3D's SlideshowViewModel text-to-speech:
 * - synthesis: the Windows built-in voices (System.Speech/SAPI, driven through the always-present
 *   Windows PowerShell, so no extra dependency) render the comment into a WAV file, cached per
 *   text+language so [prefetch]ing the next slide's comment hides the ~1 s synthesis delay;
 * - playback: Java Sound, on the device chosen in the app's "Audio output" picker (matched by name),
 *   so it's heard where videos and the soundtrack are. Java Sound plays in another Windows audio
 *   session than libVLC, so ducking the soundtrack (SoundtrackPlayer.setVolume, which acts on
 *   libVLC's session) doesn't lower the voice.
 * Never throws: a failed synthesis or playback just reads nothing (and is logged once).
 */
class CommentSpeech {
    /** True from a [speak] call until its reading ends or is cancelled - the soundtrack is lowered meanwhile. */
    var isSpeaking by mutableStateOf(false)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val synthesized = ConcurrentHashMap<Pair<String, String>, Deferred<File?>>()
    private val mixerNameCache = ConcurrentHashMap<String, String>()
    @Volatile private var failureLogged = false

    private val workDir: File by lazy {
        File(System.getProperty("java.io.tmpdir"), "sbs3d-tts").apply {
            // leftovers of a previous run that didn't exit normally
            listFiles()?.forEach { it.delete() }
            mkdirs()
        }
    }

    /** Starts synthesizing [text] in the background, so a later [speak] of it starts at once. */
    fun prefetch(text: String, language: String) {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) synthesis(trimmed, language)
    }

    /**
     * Reads [text] aloud in [language] (a BCP 47 tag, "" for the app language) on [audioOutputDeviceId]
     * ("" for the Windows default device), suspending until the reading ends. Cancelling the calling
     * coroutine (e.g. the slide changed) stops it at once. The voice starts at least [leadInMs] after
     * this call (the synthesis runs meanwhile), leaving the soundtrack time to fade down, as
     * [isSpeaking] turns true at once.
     */
    suspend fun speak(text: String, language: String, audioOutputDeviceId: String, leadInMs: Long = 0) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        isSpeaking = true
        try {
            val startMs = System.currentTimeMillis()
            val wav = synthesis(trimmed, language).await() ?: return
            delay(leadInMs - (System.currentTimeMillis() - startMs))
            play(wav, audioOutputDeviceId)
        } finally {
            isSpeaking = false
        }
    }

    private fun synthesis(text: String, language: String): Deferred<File?> {
        val voiceLanguage = language.ifBlank { Locale.getDefault().toLanguageTag() }
        val key = text to voiceLanguage
        return synthesized.computeIfAbsent(key) {
            scope.async {
                synthesize(text, voiceLanguage).also { if (it == null) synthesized.remove(key) }
            }
        }
    }

    private fun synthesize(text: String, language: String): File? {
        var textFile: File? = null
        return try {
            textFile = File.createTempFile("comment", ".txt", workDir).apply { writeText(text, Charsets.UTF_8) }
            val wav = File.createTempFile("comment", ".wav", workDir).apply { deleteOnExit() }
            val powershell = File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\WindowsPowerShell\\v1.0\\powershell.exe")
            val encoded = Base64.getEncoder().encodeToString(SynthesisScript.toByteArray(Charsets.UTF_16LE))
            val process = ProcessBuilder(powershell.path, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .apply {
                    environment()["SBS3D_TTS_TEXT"] = textFile.absolutePath
                    environment()["SBS3D_TTS_WAV"] = wav.absolutePath
                    environment()["SBS3D_TTS_LANGUAGE"] = language
                }
                .start()
            if (!process.waitFor(SynthesisTimeoutS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                logFailure("timeout")
                null
            } else if (process.exitValue() != 0 || wav.length() <= 44) { // 44 = WAV header alone
                logFailure("synthesis")
                null
            } else wav
        } catch (e: Exception) {
            logFailure("synthesis")
            null
        } finally {
            textFile?.delete()
        }
    }

    private suspend fun play(wav: File, audioOutputDeviceId: String) {
        val clip = withContext(Dispatchers.IO) { openClip(wav, audioOutputDeviceId) } ?: return
        val ended = CompletableDeferred<Unit>()
        clip.addLineListener { event -> if (event.type == LineEvent.Type.STOP) ended.complete(Unit) }
        try {
            clip.start()
            ended.await()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                clip.stop()
                clip.close()
            }
        }
    }

    /** A Clip loaded with [wav] on the chosen device, else on the default device; null if neither works. */
    private fun openClip(wav: File, audioOutputDeviceId: String): Clip? {
        val mixerInfo = mixerFor(audioOutputDeviceId)
        val candidates: List<Mixer.Info?> = if (mixerInfo != null) listOf(mixerInfo, null) else listOf(null)
        for (info in candidates) {
            try {
                val clip = if (info != null) AudioSystem.getClip(info) else AudioSystem.getClip()
                try {
                    AudioSystem.getAudioInputStream(wav).use { clip.open(it) }
                    return clip
                } catch (e: Exception) {
                    clip.close()
                }
            } catch (e: Exception) {
                // try the next one
            }
        }
        logFailure("playback")
        return null
    }

    /**
     * The Java Sound mixer of the libVLC (mmdevice) device [deviceId], found by its name - Java Sound has
     * no access to the mmdevice ids. Null for "" (Windows default) or when no mixer matches.
     */
    private fun mixerFor(deviceId: String): Mixer.Info? {
        if (deviceId.isEmpty()) return null
        val name = mixerNameCache[deviceId]
            ?: listAudioOutputDevices().firstOrNull { it.deviceId == deviceId }?.longName?.also { mixerNameCache[deviceId] = it }
            ?: return null
        val playbackMixers = AudioSystem.getMixerInfo().filter { info ->
            runCatching { AudioSystem.getMixer(info).isLineSupported(javax.sound.sampled.Line.Info(Clip::class.java)) }.getOrDefault(false)
        }
        return playbackMixers.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: playbackMixers.firstOrNull { it.name.startsWith(name, ignoreCase = true) || name.startsWith(it.name, ignoreCase = true) }
    }

    private fun logFailure(step: String) {
        if (failureLogged) return
        failureLogged = true
        Analytics.logEvent("app_error", mapOf("type" to "comment_tts_$step"))
    }
}

/** Whether this item's comment is read aloud (in a playlist with isCommentTts on): not over a video's own sound, as on CameraSync3D. */
fun fr.camera3d.camera.feature_playlists.domain.PlaylistItem.isCommentSpoken(): Boolean = comment.isNotBlank() && !(isVideo && !isMuted)
