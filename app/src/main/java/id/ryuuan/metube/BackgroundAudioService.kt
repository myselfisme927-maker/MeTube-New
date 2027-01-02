package id.ryuuan.metube

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle

class BackgroundAudioService : Service() {

    private var mediaSession: MediaSessionCompat? = null
    private var currentTitle: String = "Audio latar belakang aktif"
    private var isPlaying: Boolean = true

    companion object {
        const val CHANNEL_ID = "metube_bg_audio"
        const val NOTIFICATION_ID = 2401
        const val ACTION_START = "id.ryuuan.metube.ACTION_BG_START"
        const val ACTION_STOP = "id.ryuuan.metube.ACTION_BG_STOP"
        const val ACTION_TOGGLE_PLAY = "id.ryuuan.metube.ACTION_BG_TOGGLE_PLAY"
        const val ACTION_SEEK_BACK = "id.ryuuan.metube.ACTION_BG_SEEK_BACK"
        const val ACTION_SEEK_FWD = "id.ryuuan.metube.ACTION_BG_SEEK_FWD"
        const val ACTION_MEDIA_COMMAND = "id.ryuuan.metube.ACTION_MEDIA_COMMAND"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_COMMAND = "extra_command"

        const val CMD_PLAY = "play"
        const val CMD_PAUSE = "pause"
        const val CMD_SEEK_BACK = "seek_back"
        const val CMD_SEEK_FWD = "seek_fwd"
        const val CMD_STOP = "stop"

        fun start(context: Context, title: String?) {
            try {
                val intent = Intent(context, BackgroundAudioService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_TITLE, title?.take(60) ?: "Pemutaran latar belakang aktif")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                // Jangan crash jika OEM membatasi foreground service
            }
        }

        fun stop(context: Context) {
            try {
                val intent = Intent(context, BackgroundAudioService::class.java).apply {
                    action = ACTION_STOP
                }
                context.stopService(intent)
            } catch (_: Exception) {
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        initMediaSession()
    }

    private fun initMediaSession() {
        mediaSession = MediaSessionCompat(this, "MeTubeMediaSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    isPlaying = true
                    updatePlaybackState()
                    dispatchCommand(CMD_PLAY)
                    updateNotification()
                }

                override fun onPause() {
                    isPlaying = false
                    updatePlaybackState()
                    dispatchCommand(CMD_PAUSE)
                    updateNotification()
                }

                override fun onRewind() {
                    dispatchCommand(CMD_SEEK_BACK)
                }

                override fun onFastForward() {
                    dispatchCommand(CMD_SEEK_FWD)
                }

                override fun onStop() {
                    dispatchCommand(CMD_STOP)
                    stopForegroundCompat()
                    stopSelf()
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PLAY -> {
                isPlaying = !isPlaying
                updatePlaybackState()
                dispatchCommand(if (isPlaying) CMD_PLAY else CMD_PAUSE)
                updateNotification()
                return START_STICKY
            }
            ACTION_SEEK_BACK -> {
                dispatchCommand(CMD_SEEK_BACK)
                return START_STICKY
            }
            ACTION_SEEK_FWD -> {
                dispatchCommand(CMD_SEEK_FWD)
                return START_STICKY
            }
        }

        val rawTitle = intent?.getStringExtra(EXTRA_TITLE)
            ?.replace(" - YouTube", "")
            ?.replace(" - MeTube", "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Audio latar belakang aktif"

        currentTitle = rawTitle
        isPlaying = true
        updateMetadata(currentTitle)
        updatePlaybackState()

        val notification = buildNotification(currentTitle)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
            mediaSession = null
        } catch (_: Exception) {
        }
        stopForegroundCompat()
        super.onDestroy()
    }

    private fun dispatchCommand(cmd: String) {
        try {
            val b = Intent(ACTION_MEDIA_COMMAND).apply {
                setPackage(packageName)
                putExtra(EXTRA_COMMAND, cmd)
            }
            sendBroadcast(b)
        } catch (_: Exception) {
        }
    }

    private fun updateMetadata(title: String) {
        val meta = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "MeTube By Ryuuan")
            .build()
        mediaSession?.setMetadata(meta)
    }

    private fun updatePlaybackState() {
        val state = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val actions = (
            PlaybackStateCompat.ACTION_PLAY
                or PlaybackStateCompat.ACTION_PAUSE
                or PlaybackStateCompat.ACTION_PLAY_PAUSE
                or PlaybackStateCompat.ACTION_REWIND
                or PlaybackStateCompat.ACTION_FAST_FORWARD
                or PlaybackStateCompat.ACTION_STOP
            )
        val ps = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, if (isPlaying) 1.0f else 0f)
            .build()
        mediaSession?.setPlaybackState(ps)
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(currentTitle))
        } catch (_: Exception) {
        }
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Audio Latar Belakang MeTube",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Kontrol pemutaran audio saat aplikasi diminimalkan"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, BackgroundAudioService::class.java).apply {
            this.action = action
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getService(this, requestCode, intent, flags)
    }

    private fun buildNotification(subtitle: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val openPending = PendingIntent.getActivity(this, 0, openIntent, pendingFlags)

        val playPauseIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = if (isPlaying) "Jeda" else "Putar"

        val mediaStyle = MediaStyle()
            .setMediaSession(mediaSession?.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(subtitle)
            .setContentText("MeTube By Ryuuan")
            .setOngoing(isPlaying)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_media_rew,
                "-10d",
                serviceActionPendingIntent(ACTION_SEEK_BACK, 101)
            )
            .addAction(
                playPauseIcon,
                playPauseLabel,
                serviceActionPendingIntent(ACTION_TOGGLE_PLAY, 102)
            )
            .addAction(
                android.R.drawable.ic_media_ff,
                "+10d",
                serviceActionPendingIntent(ACTION_SEEK_FWD, 103)
            )
            .setStyle(mediaStyle)
            .build()
    }
}
