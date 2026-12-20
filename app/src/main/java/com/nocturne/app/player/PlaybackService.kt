package com.nocturne.app.player

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.nocturne.app.MainActivity
import com.nocturne.app.data.Library
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var player: ExoPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var reverb: PresetReverb? = null
    private var loudness: LoudnessEnhancer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var sleepJob: Job? = null
    private var fadeJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val renderersFactory = object :
            androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): androidx.media3.exoplayer.audio.AudioSink {
                return androidx.media3.exoplayer.audio.DefaultAudioSink
                    .Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(
                        enableAudioTrackPlaybackParams
                    )
                    .setAudioProcessors(
                        arrayOf(GainAudioProcessor())
                    )
                    .build()
            }
        }
        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this)
                    .setDataSourceFactory(MediaSources.playbackFactory(this))
            )
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // Start after ~1s of audio, then buffer up to 5 minutes
                    // ahead; the background full-song prefetch fills the
                    // cache so mid-song buffering does not happen.
                    .setBufferDurationsMs(60_000, 300_000, 1_000, 2_000)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setSkipSilenceEnabled(Library.skipSilence)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player = exoPlayer

        val sessionIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(sessionIntent)
            .build()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelName(com.nocturne.app.R.string.playback_channel_name)
                .build()
        )

        instance = this
        applyAudioFx()
        startCrossfadeWatcher()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        sleepJob?.cancel()
        fadeJob?.cancel()
        scope.cancel()
        equalizer?.release(); equalizer = null
        bassBoost?.release(); bassBoost = null
        virtualizer?.release(); virtualizer = null
        reverb?.release(); reverb = null
        loudness?.release(); loudness = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    // ---- Sleep timer ----
    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepTimerEndMs = 0L
        if (minutes <= 0) return
        sleepTimerEndMs = System.currentTimeMillis() + minutes * 60_000L
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            // Gentle fade out over 5s, then pause.
            val p = player ?: return@launch
            var v = p.volume
            while (v > 0f) {
                v = (v - 0.05f).coerceAtLeast(0f)
                p.volume = v
                delay(250)
            }
            p.pause()
            p.volume = 1f
            sleepTimerEndMs = 0L
        }
    }

    // ---- Crossfade (volume ramp approximation; Media3 has no true crossfade) ----
    private fun startCrossfadeWatcher() {
        fadeJob = scope.launch {
            while (true) {
                delay(500)
                val p = player ?: continue
                val fadeSec = Library.crossfadeSec
                if (fadeSec <= 0 || !p.isPlaying || p.duration <= 0) {
                    if (p.volume < 1f && sleepTimerEndMs == 0L) p.volume = 1f
                    continue
                }
                val remaining = p.duration - p.currentPosition
                val fadeMs = fadeSec * 1000L
                p.volume = when {
                    remaining in 0..fadeMs && p.hasNextMediaItem() ->
                        (remaining.toFloat() / fadeMs).coerceIn(0.05f, 1f)
                    p.currentPosition in 0..fadeMs && p.currentMediaItemIndex > 0 ->
                        (p.currentPosition.toFloat() / fadeMs).coerceIn(0.05f, 1f)
                    else -> 1f
                }
            }
        }
    }

    // ---- Equalizer (Android audio effects on the player session) ----
    fun setSkipSilence(enabled: Boolean) {
        player?.skipSilenceEnabled = enabled
    }

    /** Apply the Audio Lab kit. EQ/bass/surround/reverb/gain run in
     *  GainAudioProcessor (in-player DSP); only key/tempo go through
     *  playbackParameters. No Android system AudioEffects are used:
     *  attaching/changing them during playback caused low/no sound
     *  and crashes. */
    fun applyAudioFx() {
        val p = player ?: return
        try {
            p.playbackParameters = androidx.media3.common.PlaybackParameters(
                Library.fxTempo.coerceIn(0.5f, 2f),
                AudioFx.pitchRatio()
            )
        } catch (e: Throwable) { /* best effort */ }
    }

    fun equalizer(): Equalizer? {
        val p = player ?: return null
        if (equalizer == null) {
            equalizer = try {
                Equalizer(0, p.audioSessionId).apply { enabled = false }
            } catch (e: Throwable) {
                null
            }
        }
        return equalizer
    }

    companion object {
        @Volatile
        var instance: PlaybackService? = null
            private set

        @Volatile
        var sleepTimerEndMs: Long = 0L
    }
}

/** Song <-> MediaItem conversion; full song JSON rides in metadata extras. */
object MediaItems {
    const val EXTRA_SONG_JSON = "nocturne.songJson"

    fun fromSong(song: com.nocturne.app.data.Song): MediaItem {
        val extras = Bundle().apply { putString(EXTRA_SONG_JSON, song.toJson().toString()) }
        val metadata = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .setArtworkUri(song.thumbnail?.let { android.net.Uri.parse(it) })
            .setExtras(extras)
            .build()
        return MediaItem.Builder()
            .setMediaId(song.key)
            .setUri(MediaSources.uriFor(song))
            .setMimeType(
                if (song.source == com.nocturne.app.data.Source.SOUNDCLOUD)
                    androidx.media3.common.MimeTypes.APPLICATION_M3U8
                else null
            )
            .setMediaMetadata(metadata)
            .build()
    }

    fun songFrom(item: MediaItem?): com.nocturne.app.data.Song? {
        val json = item?.mediaMetadata?.extras?.getString(EXTRA_SONG_JSON) ?: return null
        return try {
            com.nocturne.app.data.Song.fromJson(org.json.JSONObject(json))
        } catch (e: Throwable) {
            null
        }
    }
}
