package ch.pedretti.roadbooker.service

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Claims an active MediaSession so car steering-wheel & Bluetooth media buttons
 * (Next / Prev / Play-Pause / Fast-Forward / Rewind) drive the rally roadbook
 * instead of a music player.
 */
class RallyMediaButtonController(
    context: Context,
    private val onNext: () -> Unit,
    private val onPrev: () -> Unit,
    private val onPlayPause: () -> Unit,
    private val onFastForward: () -> Unit,
    private val onRewind: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var session: MediaSession? = null
    private var focusRequest: AudioFocusRequest? = null
    private var lastActionTag: String = ""
    private var lastActionMs: Long = 0L

    private val playbackActions: Long =
        PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_STOP

    private fun dispatchDebounced(tag: String, action: () -> Unit) {
        val now = System.currentTimeMillis()
        if (tag == lastActionTag && now - lastActionMs < 80L) return
        lastActionTag = tag
        lastActionMs = now
        action()
        pinPlayingState()
    }

    private fun pinPlayingState() {
        val state = PlaybackState.Builder()
            .setActions(playbackActions)
            .setState(PlaybackState.STATE_PLAYING, 0L, 1.0f)
            .build()
        runCatching { session?.setPlaybackState(state) }
    }

    fun enable() {
        if (session == null) {
            val ms = MediaSession(appContext, "RoadbookerWheelControls")
            ms.setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val event = IntentCompat.getParcelableExtra(
                        mediaButtonIntent,
                        Intent.EXTRA_KEY_EVENT,
                        KeyEvent::class.java,
                    ) ?: return super.onMediaButtonEvent(mediaButtonIntent)

                    val handled = when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_NEXT -> {
                            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                                dispatchDebounced("NEXT", onNext)
                            }
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                                dispatchDebounced("PREV", onPrev)
                            }
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_PLAY,
                        KeyEvent.KEYCODE_MEDIA_PAUSE,
                        KeyEvent.KEYCODE_HEADSETHOOK -> {
                            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                                dispatchDebounced("PLAY_PAUSE", onPlayPause)
                            }
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            if (event.action == KeyEvent.ACTION_DOWN) {
                                dispatchDebounced("FF", onFastForward)
                            }
                            true
                        }
                        KeyEvent.KEYCODE_MEDIA_REWIND -> {
                            if (event.action == KeyEvent.ACTION_DOWN) {
                                dispatchDebounced("RW", onRewind)
                            }
                            true
                        }
                        else -> false
                    }
                    return if (handled) true else super.onMediaButtonEvent(mediaButtonIntent)
                }

                override fun onSkipToNext() {
                    dispatchDebounced("NEXT", onNext)
                }

                override fun onSkipToPrevious() {
                    dispatchDebounced("PREV", onPrev)
                }

                override fun onPlay() {
                    dispatchDebounced("PLAY_PAUSE", onPlayPause)
                }

                override fun onPause() {
                    dispatchDebounced("PLAY_PAUSE", onPlayPause)
                }

                override fun onFastForward() {
                    dispatchDebounced("FF", onFastForward)
                }

                override fun onRewind() {
                    dispatchDebounced("RW", onRewind)
                }
            })
            session = ms
        }

        requestFocus()
        session?.isActive = true
        pinPlayingState()
        sendSilentAudioKick()
    }

    fun updateMetadata(title: String, subtitle: String) {
        val ms = session ?: return
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, "Roadbooker FIM")
            .build()
        runCatching { ms.setMetadata(meta) }
    }

    fun disable() {
        runCatching {
            session?.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_STOPPED, 0L, 0f)
                    .build()
            )
            session?.isActive = false
            session?.release()
        }
        session = null
        abandonFocus()
    }

    private fun requestFocus() {
        val am = audioManager ?: return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { }
                .build()
                .also { focusRequest = it }
            runCatching { am.requestAudioFocus(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { req -> runCatching { am.abandonAudioFocusRequest(req) } }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(null) }
        }
    }

    /**
     * Plays 100 ms of silent PCM on USAGE_MEDIA so Android Auto immediately promotes
     * this MediaSession as the active target for steering-wheel Next/Prev/Play keys.
     */
    private fun sendSilentAudioKick() {
        scope.launch {
            runCatching {
                val sampleRate = 8000
                val numSamples = sampleRate / 10 // 100 ms
                val silence = ShortArray(numSamples)
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(numSamples * 2)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                try {
                    track.write(silence, 0, silence.size)
                    track.play()
                    Thread.sleep(120L)
                    track.stop()
                } finally {
                    track.release()
                }
            }
        }
    }
}
