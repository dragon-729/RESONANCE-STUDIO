package com.dragon729.resonance

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import com.dragon729.resonance.audio.Player
import com.dragon729.resonance.audio.PlaybackService
import com.dragon729.resonance.ui.MainActivity
import java.util.Calendar

object Notifier {
    const val CH_PLAYBACK = "playback"
    const val CH_REMINDER = "reminder"
    const val CH_COMPLETE = "complete"
    const val ID_PLAYBACK = 4101
    const val ID_COMPLETE = 4102
    const val ID_REMINDER = 4103

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_PLAYBACK, "Playback", NotificationManager.IMPORTANCE_LOW).apply { description = "Controls for the audio that is playing"; setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CH_REMINDER, "Daily reminder", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Daily focus-session reminder" })
        nm.createNotificationChannel(NotificationChannel(CH_COMPLETE, "Session complete", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Tells you when a session or journey has finished" })
    }

    private fun openApp(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun act(ctx: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getService(ctx, code, Intent(ctx, PlaybackService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun playbackNotification(ctx: Context): Notification {
        ensureChannels(ctx)
        val playing = Player.isPlaying
        val title = if (Player.title.isBlank()) "Resonance Studio" else Player.title
        val text = if (Player.subtitle.isBlank()) "Audio experience" else Player.subtitle
        val b = Notification.Builder(ctx, CH_PLAYBACK)
            .setSmallIcon(R.drawable.ic_stat_wave)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(ctx))
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, if (playing) R.drawable.ic_notif_pause else R.drawable.ic_notif_play), if (playing) "Pause" else "Play", act(ctx, PlaybackService.ACTION_TOGGLE, 1)).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_notif_stop), "Stop", act(ctx, PlaybackService.ACTION_STOP, 2)).build())
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1))
        return b.build()
    }

    fun updatePlayback(ctx: Context) {
        if (!Player.hasSession) return
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID_PLAYBACK, playbackNotification(ctx)) } catch (_: Exception) { }
    }

    fun cancelPlayback(ctx: Context) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ID_PLAYBACK) } catch (_: Exception) { }
    }

    fun sessionComplete(ctx: Context, message: String) {
        ensureChannels(ctx)
        val n = Notification.Builder(ctx, CH_COMPLETE).setSmallIcon(R.drawable.ic_stat_wave).setContentTitle("Session complete")
            .setContentText(message).setContentIntent(openApp(ctx)).setAutoCancel(true).build()
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID_COMPLETE, n) } catch (_: Exception) { }
    }

    fun reminder(ctx: Context) {
        ensureChannels(ctx)
        val n = Notification.Builder(ctx, CH_REMINDER).setSmallIcon(R.drawable.ic_stat_wave).setContentTitle("Time for a focus session")
            .setContentText("Open Resonance Studio and start a calm, focused listening session.").setContentIntent(openApp(ctx)).setAutoCancel(true).build()
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID_REMINDER, n) } catch (_: Exception) { }
    }

    /** Schedules (or cancels, when hour < 0) the daily reminder. Inexact alarm → no special permission needed. */
    fun scheduleReminder(ctx: Context, hour: Int, minute: Int) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(ctx, 77, Intent(ctx, ReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        if (hour < 0) return
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, hour); c.set(Calendar.MINUTE, minute); c.set(Calendar.SECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1)
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, c.timeInMillis, AlarmManager.INTERVAL_DAY, pi)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) { Notifier.reminder(context) }
}

class ResonanceApp : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // Each step is isolated: a failure is recorded (and shown on the next screen) instead of killing the app at launch.
        step { com.dragon729.resonance.data.Prefs.init(this) }
        step { com.dragon729.resonance.data.AppConfig.load() }
        step { com.dragon729.resonance.data.Account.load() }
        step { com.dragon729.resonance.data.Catalog.load(this) }
        step { Notifier.ensureChannels(this) }
        step { Player.init(this) }
    }

    private inline fun step(block: () -> Unit) {
        try { block() } catch (t: Throwable) { CrashLog.record(this, t, "startup") }
    }
}
