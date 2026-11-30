package com.dragon729.resonance

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Local crash reporter (no network, nothing leaves the phone unless the user taps Share).
 * If the app crashes, the stack trace is saved; on the next launch it is shown on screen so it can be copied or shared.
 * The screen is built from plain framework views so that it still works when the rest of the app is broken.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            record(app, e, thread.name)
            if (previous != null) previous.uncaughtException(thread, e) else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10) }
        }
    }

    fun report(e: Throwable, thread: String = "main"): String =
        "Resonance Studio ${BuildConfig.APP_VERSION} (code ${BuildConfig.APP_VERSION_CODE})\n" +
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "Thread: $thread\n\n" + Log.getStackTraceString(e)

    fun record(ctx: Context, e: Throwable, thread: String = "main") {
        try { File(ctx.applicationContext.filesDir, FILE).writeText(report(e, thread)) } catch (_: Throwable) { }
    }

    fun pending(ctx: Context): String? = try {
        val f = File(ctx.applicationContext.filesDir, FILE)
        if (f.exists()) f.readText().ifBlank { null } else null
    } catch (_: Throwable) { null }

    fun clear(ctx: Context) { try { File(ctx.applicationContext.filesDir, FILE).delete() } catch (_: Throwable) { } }

    /** Shows the report in [act]. [retry] is called when the user taps "Try again". */
    fun show(act: Activity, text: String, retry: () -> Unit) {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(12, 14, 22)); setPadding(dp(16), dp(40), dp(16), dp(16)) }
        root.addView(TextView(act).apply {
            this.text = "Resonance Studio had a problem"
            setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(act).apply {
            this.text = "Please tap Copy or Share and send this text to the developer. It stays on your phone until you share it."
            setTextColor(Color.rgb(170, 176, 196)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setPadding(0, dp(6), 0, dp(10))
        })
        val sv = ScrollView(act)
        sv.addView(TextView(act).apply {
            this.text = text; setTextIsSelectable(true); typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(255, 200, 120)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        })
        root.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun btn(label: String, action: () -> Unit) = Button(act).apply {
            this.text = label; isAllCaps = false; setOnClickListener { action() }
        }.also { row.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        btn("Copy") {
            try {
                (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("crash", text))
                Toast.makeText(act, "Copied", Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) { }
        }
        btn("Share") {
            try {
                act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share crash report"))
            } catch (_: Throwable) { }
        }
        btn("Try again") { clear(act); retry() }
        root.addView(row, LinearLayout.LayoutParams(-1, -2))
        act.setContentView(root)
        root.visibility = View.VISIBLE
    }
}
