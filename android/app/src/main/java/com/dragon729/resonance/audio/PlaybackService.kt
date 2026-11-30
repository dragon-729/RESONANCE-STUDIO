package com.dragon729.resonance.audio

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.dragon729.resonance.Notifier

/** Foreground service that keeps playback alive in the background and exposes notification controls. */
class PlaybackService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var foreground = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            // headphones unplugged / bluetooth disconnected → pause, never blast the speaker
            if (i?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) Player.pause(200)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        val f = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(noisy, f)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "resonance:playback").apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            Player.handleAction(action)
            goBackground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        // Always satisfy the startForeground() contract first.
        val n = Notifier.playbackNotification(this)
        startFg(n)
        if (action != null && action != ACTION_START) Player.handleAction(action)
        refresh()
        return START_NOT_STICKY
    }

    private fun startFg(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(Notifier.ID_PLAYBACK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(Notifier.ID_PLAYBACK, n)
        foreground = true
    }

    private fun goBackground(remove: Boolean) {
        if (foreground) { stopForeground(if (remove) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH); foreground = false }
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) { }
    }

    private val listener = object : Player.Listener {
        override fun onPlayerChanged() { refresh() }
    }

    private fun refresh() {
        if (!Player.hasSession) { goBackground(true); stopSelf(); return }
        if (Player.isPlaying) {
            try { if (wake?.isHeld != true) wake?.acquire(6 * 60 * 60 * 1000L) } catch (_: Exception) { }
            if (!foreground) startFg(Notifier.playbackNotification(this)) else Notifier.updatePlayback(this)
        } else {
            try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) { }
            if (foreground) { stopForeground(STOP_FOREGROUND_DETACH); foreground = false }
            Notifier.updatePlayback(this)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Player.onTaskRemoved()
    }

    override fun onDestroy() {
        Player.listeners.remove(listener)
        try { unregisterReceiver(noisy) } catch (_: Exception) { }
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) { }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.dragon729.resonance.START"
        const val ACTION_PLAY = "com.dragon729.resonance.PLAY"
        const val ACTION_PAUSE = "com.dragon729.resonance.PAUSE"
        const val ACTION_TOGGLE = "com.dragon729.resonance.TOGGLE"
        const val ACTION_STOP = "com.dragon729.resonance.STOP"

        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, PlaybackService::class.java).setAction(ACTION_START)
                ctx.startForegroundService(i)
            } catch (_: Exception) { /* background-start restriction: playback continues while the app is visible */ }
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, PlaybackService::class.java)) } catch (_: Exception) { }
            Notifier.cancelPlayback(ctx)
        }
    }

    init { Player.listeners.add(listener) }
}
