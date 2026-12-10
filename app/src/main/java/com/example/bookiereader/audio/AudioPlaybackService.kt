package com.example.bookiereader.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.bookiereader.MainActivity
import com.example.bookiereader.R

data class AudioPlaybackState(
    val title: String,
    val subtitle: String,
    val album: String,
    val isPlaying: Boolean,
    val isLoading: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val playbackSpeed: Float,
    val artwork: Bitmap? = null
)

interface AudioPlaybackCallbacks {
    fun onPlay()
    fun onPause()
    fun onTogglePlayPause()
    fun onStop()
    fun onRewind()
    fun onFastForward()
    fun onSeekTo(positionMs: Int)
}

object AudioPlaybackController {
    @Volatile
    var callbacks: AudioPlaybackCallbacks? = null

    @Volatile
    var currentState: AudioPlaybackState? = null

    @Volatile
    internal var activeService: AudioPlaybackService? = null

    fun startOrUpdate(context: Context, state: AudioPlaybackState) {
        currentState = state
        val service = activeService
        if (service != null) {
            service.syncState(state, forceForeground = state.isPlaying || state.isLoading)
            return
        }
        val intent = Intent(context, AudioPlaybackService::class.java).apply {
            action = AudioPlaybackService.ACTION_SYNC
        }
        try {
            if (state.isPlaying || state.isLoading) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        } catch (e: Exception) {
            Log.w("AudioPlaybackController", "Unable to start AudioPlaybackService", e)
        }
    }

    fun stop(context: Context) {
        currentState = null
        val service = activeService
        if (service != null) {
            service.stopAndDismiss()
        } else {
            try {
                context.stopService(Intent(context, AudioPlaybackService::class.java))
            } catch (_: Exception) {}
        }
    }
}

class AudioPlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "bookie_audio_playback"
        const val NOTIFICATION_ID = 2001

        const val ACTION_SYNC = "com.example.bookiereader.action.AUDIO_SYNC"
        const val ACTION_TOGGLE_PLAY_PAUSE = "com.example.bookiereader.action.AUDIO_TOGGLE"
        const val ACTION_REWIND = "com.example.bookiereader.action.AUDIO_REWIND"
        const val ACTION_FAST_FORWARD = "com.example.bookiereader.action.AUDIO_FAST_FORWARD"
        const val ACTION_STOP = "com.example.bookiereader.action.AUDIO_STOP"
    }

    private lateinit var mediaSession: MediaSession
    private lateinit var notificationManager: NotificationManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isForeground = false
    private var noisyReceiverRegistered = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                AudioPlaybackController.callbacks?.onPause()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AudioPlaybackController.activeService = this
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()

        mediaSession = MediaSession(this, "BookieAudioSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    AudioPlaybackController.callbacks?.onPlay()
                }

                override fun onPause() {
                    AudioPlaybackController.callbacks?.onPause()
                }

                override fun onStop() {
                    AudioPlaybackController.callbacks?.onStop()
                }

                override fun onRewind() {
                    AudioPlaybackController.callbacks?.onRewind()
                }

                override fun onFastForward() {
                    AudioPlaybackController.callbacks?.onFastForward()
                }

                override fun onSkipToPrevious() {
                    AudioPlaybackController.callbacks?.onRewind()
                }

                override fun onSkipToNext() {
                    AudioPlaybackController.callbacks?.onFastForward()
                }

                override fun onSeekTo(pos: Long) {
                    AudioPlaybackController.callbacks?.onSeekTo(pos.toInt())
                }
            })
            isActive = true
        }

        try {
            ContextCompat.registerReceiver(
                this,
                becomingNoisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            noisyReceiverRegistered = true
        } catch (e: Exception) {
            Log.w("AudioPlaybackService", "Failed to register becoming-noisy receiver", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_PLAY_PAUSE -> AudioPlaybackController.callbacks?.onTogglePlayPause()
            ACTION_REWIND -> AudioPlaybackController.callbacks?.onRewind()
            ACTION_FAST_FORWARD -> AudioPlaybackController.callbacks?.onFastForward()
            ACTION_STOP -> {
                AudioPlaybackController.callbacks?.onStop()
                stopAndDismiss()
                return START_NOT_STICKY
            }
        }

        val state = AudioPlaybackController.currentState
        if (state == null) {
            stopAndDismiss()
            return START_NOT_STICKY
        }

        syncState(state, forceForeground = state.isPlaying || state.isLoading)
        return START_NOT_STICKY
    }

    fun syncState(state: AudioPlaybackState, forceForeground: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { syncState(state, forceForeground) }
            return
        }

        val metadataBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, state.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, state.subtitle)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, state.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs.coerceAtLeast(0L))

        if (state.artwork != null) {
            metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, state.artwork)
        }
        mediaSession.setMetadata(metadataBuilder.build())

        val playbackStateCode = when {
            state.isLoading -> PlaybackState.STATE_BUFFERING
            state.isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val allowedActions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT

        val playbackState = PlaybackState.Builder()
            .setActions(allowedActions)
            .setState(
                playbackStateCode,
                state.positionMs.coerceAtLeast(0L),
                if (state.isPlaying) state.playbackSpeed else 0f
            )
            .build()
        mediaSession.setPlaybackState(playbackState)

        val notification = buildNotification(state)

        if (state.isPlaying || state.isLoading || forceForeground) {
            try {
                val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
                isForeground = true
            } catch (e: Exception) {
                Log.w("AudioPlaybackService", "Failed to start foreground notification", e)
            }
        } else {
            if (isForeground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
                isForeground = false
            }
            try {
                notificationManager.notify(NOTIFICATION_ID, notification)
            } catch (e: Exception) {
                Log.w("AudioPlaybackService", "Failed to post paused notification", e)
            }
        }
    }

    fun stopAndDismiss() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { stopAndDismiss() }
            return
        }
        try {
            mediaSession.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_STOPPED, 0L, 0f)
                    .build()
            )
            mediaSession.isActive = false
        } catch (_: Exception) {}

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(NOTIFICATION_ID)
        isForeground = false
        stopSelf()
    }

    private fun buildNotification(state: AudioPlaybackState): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val deleteIntent = servicePendingIntent(ACTION_STOP, 10)
        val rewindAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_rew),
            getString(R.string.skip_backward),
            servicePendingIntent(ACTION_REWIND, 1)
        ).build()
        val playPauseAction = Notification.Action.Builder(
            Icon.createWithResource(
                this,
                if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            ),
            getString(if (state.isPlaying) R.string.pause else R.string.play),
            servicePendingIntent(ACTION_TOGGLE_PLAY_PAUSE, 2)
        ).build()
        val forwardAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_ff),
            getString(R.string.skip_forward),
            servicePendingIntent(ACTION_FAST_FORWARD, 3)
        ).build()

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(state.title)
            .setContentText(state.subtitle)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(state.isPlaying || state.isLoading)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .setDeleteIntent(deleteIntent)
            .addAction(rewindAction)
            .addAction(playPauseAction)
            .addAction(forwardAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )

        if (state.artwork != null) {
            builder.setLargeIcon(state.artwork)
        }

        return builder.build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, AudioPlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.audio_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.audio_channel_desc)
                setShowBadge(false)
                setSound(null, null)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        if (noisyReceiverRegistered) {
            try {
                unregisterReceiver(becomingNoisyReceiver)
            } catch (_: Exception) {}
            noisyReceiverRegistered = false
        }
        if (AudioPlaybackController.activeService === this) {
            AudioPlaybackController.activeService = null
        }
        try {
            mediaSession.isActive = false
            mediaSession.release()
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
