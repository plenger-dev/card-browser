package app.cardbrowser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Foreground service media playback: menjaga proses + CPU + WiFi tetap
 * hidup selama tab YouTube memutar, supaya musik tetap jalan saat pindah
 * tab, aplikasi di-background, atau layar mati.
 *
 * Notifikasi + MediaSession memberi kontrol status bar yang sungguhan:
 * Pause mem-pause video (service tetap hidup dengan tombol Play), Play
 * melanjutkan, Stop mem-pause video lalu mematikan service. Aksi
 * diteruskan ke MainActivity lewat [controlListener].
 */
class PlaybackService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var mediaSession: MediaSession? = null
    private var currentTitle: String = "YouTube tetap diputar"
    private var currentPlaying: Boolean = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "cardbrowser:youtube-playback"
        ).apply {
            setReferenceCounted(false)
            acquire()
        }
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL
            }
            wifiLock = wm.createWifiLock(mode, "cardbrowser:youtube-playback").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
        mediaSession = MediaSession(this, "cardbrowser-youtube").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = dispatchControl(ACTION_PLAY)
                override fun onPause() = dispatchControl(ACTION_PAUSE)
                override fun onStop() = dispatchControl(ACTION_STOP)
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                dispatchControl(ACTION_PAUSE)
                startForegroundWith(currentTitle, playing = false)
                return START_STICKY
            }
            ACTION_PLAY -> {
                dispatchControl(ACTION_PLAY)
                startForegroundWith(currentTitle, playing = true)
                return START_STICKY
            }
            ACTION_STOP -> {
                // Pause videonya dulu lewat listener, baru service mati.
                // Dulu Stop hanya mematikan service, video tetap bunyi dan
                // polling menyalakan service lagi.
                dispatchControl(ACTION_STOP)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?.let { currentTitle = it }
        if (intent?.hasExtra(EXTRA_PLAYING) == true) {
            currentPlaying = intent.getBooleanExtra(EXTRA_PLAYING, true)
        }
        startForegroundWith(currentTitle, currentPlaying)
        return START_STICKY
    }

    private fun dispatchControl(action: String) {
        try {
            controlListener?.invoke(action)
        } catch (_: Exception) {
        }
    }

    private fun startForegroundWith(title: String, playing: Boolean) {
        currentTitle = title
        currentPlaying = playing
        updateMediaSession(title, playing)
        val notification = buildNotification(title, playing)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateMediaSession(title: String, playing: Boolean) {
        val session = mediaSession ?: return
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "YouTube · Card Browser")
                .build()
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_PLAY_PAUSE
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING
                    else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    if (playing) 1f else 0f
                )
                .build()
        )
        session.isActive = true
    }

    override fun onDestroy() {
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {
        }
        mediaSession = null
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        wifiLock = null
        super.onDestroy()
    }

    private fun servicePendingIntent(requestCode: Int, action: String): PendingIntent =
        PendingIntent.getService(
            this, requestCode,
            Intent(this, PlaybackService::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun buildNotification(title: String, playing: Boolean): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Putar YouTube di latar", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga YouTube tetap diputar saat pindah tab atau layar mati"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        builder
            .setSmallIcon(
                if (playing) android.R.drawable.ic_media_play
                else android.R.drawable.ic_media_pause
            )
            .setContentTitle(title)
            .setContentText(
                if (playing) "Tetap diputar di latar · ketuk untuk kembali"
                else "Dijeda dari status bar · ketuk Play untuk lanjut"
            )
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (playing) {
            builder.addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_pause, "Pause",
                    servicePendingIntent(2, ACTION_PAUSE)
                ).build()
            )
        } else {
            builder.addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_play, "Play",
                    servicePendingIntent(3, ACTION_PLAY)
                ).build()
            )
        }
        builder.addAction(
            Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Stop",
                servicePendingIntent(1, ACTION_STOP)
            ).build()
        )
        mediaSession?.let { session ->
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1)
            )
        }
        return builder.build()
    }

    companion object {
        const val ACTION_PLAY = "app.cardbrowser.PLAY_PLAYBACK"
        const val ACTION_PAUSE = "app.cardbrowser.PAUSE_PLAYBACK"
        const val ACTION_STOP = "app.cardbrowser.STOP_PLAYBACK"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PLAYING = "playing"
        private const val CHANNEL_ID = "youtube_playback"
        private const val NOTIFICATION_ID = 1001

        /** Diisi MainActivity selama hidup; dibersihkan saat onDestroy. */
        @Volatile
        var controlListener: ((String) -> Unit)? = null
    }
}
