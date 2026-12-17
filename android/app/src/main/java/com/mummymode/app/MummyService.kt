package com.mummymode.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

class MummyService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var wm: WindowManager

    private var currentApp = ""
    private var lastEventTime = 0L
    private var overlay: View? = null
    private var player: MediaPlayer? = null
    private var savedVolume = -1
    private var ringtone: android.media.Ringtone? = null
    private var callPending = false // true while a fake call is ringing or waiting to ring again
    private var missedCalls = 0

    private val tick = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        lastEventTime = System.currentTimeMillis() - 60 * 60 * 1000 // look back 1h once
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "PREVIEW" && overlay == null && !callPending) {
            val n = prefs.nextPreview()
            val blocked = prefs.blocked
            trigger(n, if (blocked.isEmpty()) "com.instagram.android" else blocked[(n - 1) % blocked.size])
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        callPending = false
        handler.removeCallbacksAndMessages(null)
        stopRinging()
        removeOverlay()
        super.onDestroy()
    }

    // ---------- foreground notification ----------

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("mummy", "Mummy Mode", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "mummy")
            .setContentTitle("Mummy Mode is on")
            .setContentText("Mummy is watching 👀")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    // ---------- the 1-second check ----------

    private fun check() {
        if (!prefs.enabled) return // preview-only run: just keep the overlay up
        updateForegroundApp()
        if (overlay != null || callPending) return
        if (currentApp !in prefs.blocked) return
        if (!prefs.testMode && !inTimeWindow()) return
        if (!android.provider.Settings.canDrawOverlays(this)) return
        trigger(prefs.addCatch(), currentApp)
    }

    /** Mummy either rings first (fake call) or goes straight to the full-screen overlay. */
    private fun trigger(count: Int, pkg: String) {
        if (prefs.fakeCall) {
            missedCalls = 0
            showCall(count, pkg)
        } else {
            showOverlay(count, pkg)
        }
    }

    /** Reads usage events since the last check; the latest "resumed" event is the foreground app. */
    private fun updateForegroundApp() {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(lastEventTime + 1, now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) currentApp = e.packageName
            lastEventTime = maxOf(lastEventTime, e.timeStamp)
        }
    }

    private fun inTimeWindow(): Boolean {
        val c = Calendar.getInstance()
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val s = prefs.startMin
        val e = prefs.endMin
        return if (s <= e) m in s until e else (m >= s || m < e) // handles windows past midnight
    }

    // ---------- overlay ----------

    private fun dp(v: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun pill(fill: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
        }

    private fun appLabel(pkg: String) = when (pkg) {
        "com.instagram.android", "" -> "Instagram"
        "com.google.android.youtube" -> "YouTube"
        "com.application.zomato" -> "Zomato"
        "in.swiggy.android" -> "Swiggy"
        else -> try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    /** Mummy reacts to the app you opened. */
    private fun roast(pkg: String) = when (pkg) {
        "com.instagram.android", "" -> "Reels dekh ke kya milega?"
        "com.google.android.youtube" -> "Padhai ki video hai?"
        "com.application.zomato", "in.swiggy.android" -> "Ghar ka khana nahi pasand?"
        else -> "Kitne baje hain dekha?"
    }

    /** Mummy gets angrier: 1-2 calm, 3-4 chappal, 5+ papa. */
    private fun angerLine(count: Int) = when {
        count >= 5 -> "PAPA AA\nGAYE HAIN."
        count >= 3 -> "CHAPPAL KAHAN\nHAI MERI?!"
        else -> "Beta, so ja."
    }

    private fun angerColor(count: Int) = when {
        count >= 5 -> 0xFFF87171.toInt()
        count >= 3 -> 0xFFFBBF77.toInt()
        else -> 0xFFFFF3E6.toInt()
    }

    private fun showOverlay(count: Int, pkg: String) {
        val papa = count >= 5 // Papa takes over from the 5th catch
        val dm = resources.displayMetrics
        val cream = 0xFFFFF3E6.toInt()
        val amber = 0xFFF59E0B.toInt()
        val dark = 0xFF2B1A12.toInt()
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF3B2518.toInt()) }

        // top: mom's photo (mom.jpg), or the app art if the file isn't there yet
        val photoH = (dm.heightPixels * 0.75f).toInt()
        var papaPlaceholder = false
        val photo = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        try {
            val name = if (papa) "papa.jpg" else "mom.jpg"
            val uploaded = java.io.File(filesDir, name)
            val bmp = if (uploaded.exists()) BitmapFactory.decodeFile(uploaded.path)
            else assets.open(name).use { BitmapFactory.decodeStream(it) }
            photo.setImageBitmap(bmp ?: throw IllegalStateException("bad photo"))
        } catch (_: Exception) {
            if (papa) {
                // no papa photo yet: big angry placeholder
                photo.setImageDrawable(null)
                photo.setBackgroundColor(0xFF7F1D1D.toInt())
                papaPlaceholder = true
            } else {
                photo.setBackgroundColor(amber)
                photo.setImageResource(R.drawable.ic_launcher_foreground)
                photo.scaleType = ImageView.ScaleType.FIT_CENTER
            }
        }
        root.addView(photo, FrameLayout.LayoutParams(-1, photoH, Gravity.TOP))
        if (papaPlaceholder) {
            root.addView(TextView(this).apply {
                text = "\uD83D\uDE20\n\uD83D\uDC68"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 96f)
            }, FrameLayout.LayoutParams(-1, photoH, Gravity.TOP))
        }

        // red "MUMMY IS SPEAKING" pill
        root.addView(
            TextView(this).apply {
                text = if (papa) "\uD83D\uDD0A  PAPA IS SPEAKING" else "\uD83D\uDD0A  MUMMY IS SPEAKING"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.06f
                background = pill(if (papa) 0xFF3B0A0A.toInt() else 0xFFB91C1C.toInt(), 30)
                setPadding(dp(18), dp(12), dp(20), dp(12))
            },
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                setMargins(dp(16), dp(56), 0, 0)
            }
        )

        // bottom sheet
        val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF1C100B.toInt())
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(24), dp(24), dp(24), dp(110))
        }
        sheet.addView(TextView(this).apply {
            text = "$time \u00B7 ${appLabel(pkg)} blocked"
            setTextColor(0xFFFBBF77.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })
        sheet.addView(TextView(this).apply {
            text = "Aaj $count baar pakde gaye"
            setTextColor(0xFFF87171.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2), 0, dp(4))
        })
        sheet.addView(TextView(this).apply {
            text = angerLine(count)
            setTextColor(angerColor(count))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 0.95f)
        })
        sheet.addView(TextView(this).apply {
            text = if (papa) "Mummy ne bola tha. Ab Papa bol rahe hain. Phone rakh, seedha so ja."
            else "${roast(pkg)} Kal office hai, phone rakh aur so ja."
            setTextColor(0xFFF3D9C0.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setPadding(0, dp(8), 0, dp(18))
        })
        // Button 1: closes the overlay and goes home
        sheet.addView(Button(this).apply {
            text = if (papa) "Theek hai papa, so raha hoon" else "Theek hai mummy, so raha hoon"
            isAllCaps = false
            stateListAnimator = null
            setTextColor(dark)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            background = pill(amber, 22)
            setOnClickListener { dismissAndGoHome() }
        }, LinearLayout.LayoutParams(-1, dp(56)))
        root.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        // Button 2: runs away whenever touched
        val runaway = Button(this).apply {
            text = "Bas 5 minute"
            isAllCaps = false
            stateListAnimator = null
            setTextColor(cream)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            background = pill(dark, 30, amber, 2)
            setPadding(dp(32), 0, dp(32), 0)
            setOnTouchListener { v, ev ->
                if (ev.action == MotionEvent.ACTION_DOWN || ev.action == MotionEvent.ACTION_HOVER_ENTER) {
                    v.x = Random.nextInt(0, maxOf(1, dm.widthPixels - v.width)).toFloat()
                    v.y = Random.nextInt(dm.heightPixels / 4, maxOf(dm.heightPixels / 4 + 1, dm.heightPixels - v.height - dp(24))).toFloat()
                }
                true // swallow the touch so a click never registers
            }
        }
        root.addView(runaway, FrameLayout.LayoutParams(-2, dp(52), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(36)
        })

        // swallow the back button
        root.isFocusableInTouchMode = true
        root.setOnKeyListener { _, code, _ -> code == KeyEvent.KEYCODE_BACK }

        val lp = WindowManager.LayoutParams(
            -1, -1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(root, lp)
        overlay = root
        root.requestFocus()
        playVoice(papa)
    }


    // ---------- fake incoming call ----------

    private fun showCall(count: Int, pkg: String) {
        callPending = true
        val dm = resources.displayMetrics
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF10100F.toInt()) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(96), dp(24), dp(48))
        }
        col.addView(TextView(this).apply {
            text = if (missedCalls > 0) "Missed calls: $missedCalls" else "Incoming call"
            setTextColor(if (missedCalls > 0) 0xFFF87171.toInt() else 0xFFBDBDBD.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
        })
        col.addView(TextView(this).apply {
            text = "Mummy \u2764\uFE0F"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, dp(4))
            gravity = Gravity.CENTER
        })
        col.addView(TextView(this).apply {
            text = "Mobile"
            setTextColor(0xFFBDBDBD.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
        })
        val size = (dm.widthPixels * 0.5f).toInt()
        val face = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) = o.setOval(0, 0, v.width, v.height)
            }
            val f = java.io.File(filesDir, "mom.jpg")
            val bmp = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
            if (bmp != null) setImageBitmap(bmp) else {
                setBackgroundColor(0xFFF59E0B.toInt())
                setImageResource(R.drawable.ic_launcher_foreground)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
        }
        col.addView(face, LinearLayout.LayoutParams(size, size).apply { topMargin = dp(40) })
        root.addView(col, FrameLayout.LayoutParams(-1, -1))

        fun circle(color: Int, symbol: String, label: String, onClick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(TextView(context).apply {
                text = symbol
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(dp(72), dp(72)))
            addView(TextView(context).apply {
                text = label
                setTextColor(0xFFBDBDBD.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(0, dp(8), 0, 0)
            })
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(circle(0xFFDC2626.toInt(), "\u2715", "Decline") { declineCall(count, pkg) })
            addView(View(context), LinearLayout.LayoutParams(dp(96), 1))
            addView(circle(0xFF16A34A.toInt(), "\u2706", "Accept") { acceptCall(count, pkg) })
        }
        root.addView(buttons, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(96)
        })
        root.isFocusableInTouchMode = true
        root.setOnKeyListener { _, code, _ -> code == KeyEvent.KEYCODE_BACK }

        val lp = WindowManager.LayoutParams(
            -1, -1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        )
        wm.addView(root, lp)
        overlay = root
        root.requestFocus()
        startRinging()
    }

    private fun startRinging() {
        try {
            ringtone = android.media.RingtoneManager.getRingtone(
                this, android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)
            ).apply {
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        } catch (_: Exception) {
        }
        try {
            val vib = if (Build.VERSION.SDK_INT >= 31)
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator
            vib.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0))
        } catch (_: Exception) {
        }
    }

    private fun stopRinging() {
        ringtone?.run { try { stop() } catch (_: Exception) {} }
        ringtone = null
        try {
            val vib = if (Build.VERSION.SDK_INT >= 31)
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator
            vib.cancel()
        } catch (_: Exception) {
        }
    }

    private fun closeCallView() {
        stopRinging()
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
    }

    /** Answering the call = here comes the full-screen Mummy (with her voice). */
    private fun acceptCall(count: Int, pkg: String) {
        closeCallView()
        callPending = false
        showOverlay(count, pkg)
    }

    /** Declining makes Mummy call back; the 3rd time she does not take no for an answer. */
    private fun declineCall(count: Int, pkg: String) {
        closeCallView()
        missedCalls++
        if (missedCalls >= 3) {
            callPending = false
            showOverlay(count, pkg)
            return
        }
        handler.postDelayed({
            if (callPending && overlay == null) showCall(count, pkg)
        }, 4000)
    }

    private fun playVoice(papa: Boolean) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        savedVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
        am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        try {
            val uploaded = java.io.File(filesDir, if (papa) "papa_voice" else "mom_voice")
                .takeIf { it.exists() }
                ?: if (papa) java.io.File(filesDir, "mom_voice").takeIf { it.exists() } else null
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                if (uploaded != null) {
                    setDataSource(uploaded.path)
                } else {
                    val file = if (papa && assets.list("")?.contains("papa_voice.mp3") == true) "papa_voice.mp3" else "mummy_voice.mp3"
                    assets.openFd(file).use { fd -> setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
                }
                setVolume(1f, 1f)
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Exception) {
        }
    }

    private fun removeOverlay() {
        player?.run { try { stop() } catch (_: Exception) {}; release() }
        player = null
        if (savedVolume >= 0) {
            (getSystemService(AUDIO_SERVICE) as AudioManager)
                .setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
            savedVolume = -1
        }
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
    }

    private fun dismissAndGoHome() {
        removeOverlay()
        // forget the blocked app so we don't re-trigger before the launcher's event arrives
        currentApp = ""
        lastEventTime = System.currentTimeMillis()
        if (!prefs.enabled) stopSelf() // was only a preview
        startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
