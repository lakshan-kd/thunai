package com.lakshankd.thunai

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Free, on-phone first check. Only suspicious messages are flagged; the AI check runs when the user taps. */
object Scam {
    private val words = listOf(
        "kyc", "upi pin", "blocked", "block your", "suspend", "deactivat", "arrest", "police", "cbi", "customs", "court", "lottery",
        "prize", "winner", "you won", "refund", "cashback", "electricity", "disconnect", "aadhaar", "pan card", "update now",
        "verify now", "click", "apk", "urgent", "immediately", "expire", "parcel", "fedex", "digital arrest", "work from home",
        "பரிசு", "லாட்டரி", "கைது", "முடக்க", "உடனே", "அவசர"
    )
    private val link = Regex("(https?://|www\\.|bit\\.ly|tinyurl|wa\\.me|t\\.me|\\.apk\\b)", RegexOption.IGNORE_CASE)

    fun score(text: String): Int {
        val s = text.lowercase()
        var n = words.count { s.contains(it) }
        if (link.containsMatchIn(text)) n += 2
        if (s.contains("otp") && (s.contains("share") || s.contains("call") || s.contains("tell"))) n += 1
        return n
    }

    fun suspicious(text: String) = score(text) >= 3
}

object Alerts {
    private const val CHANNEL = "scam_alerts"

    fun buzz(ctx: Context, pattern: LongArray = longArrayOf(0, 300, 150, 300, 150, 300)) {
        @Suppress("DEPRECATION")
        val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }

    fun scam(ctx: Context, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Scam alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Warns when a message looks like a fraud"
            enableVibration(true)
        })
        val open = Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, text.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("⚠ கவனம்! Fraud மாதிரி message வந்திருக்கு")
            .setContentText("தொட்டு பாருங்க. Link-அ தொடாதீங்க, OTP யாருக்கும் சொல்லாதீங்க.")
            .setStyle(Notification.BigTextStyle().bigText("தொட்டு பாருங்க. Link-அ தொடாதீங்க, OTP யாருக்கும் சொல்லாதீங்க.\n\n" + text.take(300)))
            .setContentIntent(pi).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE)
            .build()
        try { nm.notify(text.hashCode(), n) } catch (e: SecurityException) { /* notifications not allowed */ }
        buzz(ctx)
    }
}

/** Reads incoming notifications (SMS, WhatsApp...) only to spot fraud. Nothing is stored or sent unless the user taps. */
class ScamWatch : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val ex = sbn.notification.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (body.isBlank()) return
        val all = if (title.isBlank()) body else "$title\n$body"
        if (!Scam.suspicious(all)) return
        val key = all.hashCode()
        if (key == last) return
        last = key
        Alerts.scam(this, all)
    }

    companion object { private var last = 0 }
}

/** Payment Guard: watches UPI apps only, and warns on the UPI PIN screen before money leaves. */
class PayGuard : AccessibilityService() {
    private var overlay: View? = null
    private var lastShown = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || overlay != null) return
        val root = rootInActiveWindow ?: return
        val sb = StringBuilder()
        collect(root, sb, 0)
        val text = sb.toString()
        val low = text.lowercase()
        val pinScreen = low.contains("upi pin") || low.contains("enter pin") || low.contains("4-digit") || low.contains("6-digit") || low.contains("4 digit") || low.contains("6 digit")
        if (!pinScreen) return
        val now = System.currentTimeMillis()
        if (now - lastShown < 20000) return
        lastShown = now
        val amount = Regex("(₹|rs\\.?|inr)\\s?[0-9][0-9,]*(\\.[0-9]{1,2})?", RegexOption.IGNORE_CASE).find(text)?.value.orEmpty()
        val collectRequest = low.contains("collect") || low.contains("requested") || low.contains("request from") || low.contains("requesting")
        show(amount, collectRequest)
    }

    private fun collect(n: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int) {
        if (n == null || depth > 30 || sb.length > 6000) return
        n.text?.let { sb.append(it).append('\n') }
        n.contentDescription?.let { sb.append(it).append('\n') }
        for (i in 0 until n.childCount) collect(n.getChild(i), sb, depth + 1)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun show(amount: String, collectRequest: Boolean) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(18))
            background = GradientDrawable().apply { setColor(Color.parseColor("#F4F1DE")); cornerRadius = dp(22).toFloat(); setStroke(dp(4), Color.parseColor("#924F3E")) }
        }
        fun line(s: String, sp: Float, bold: Boolean, color: Int) = TextView(this).apply {
            text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color); setLineSpacing(0f, 1.2f)
            if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }
        val ink = Color.parseColor("#2E3044")
        box.addView(line(if (collectRequest) "⚠ நில்லுங்க! PIN போடாதீங்க" else "⚠ PIN போடுறதுக்கு முன்னாடி ஒரு நிமிஷம்", 26f, true, Color.parseColor("#924F3E")))
        box.addView(line(if (amount.isNotBlank()) "நீங்க $amount அனுப்பப் போறீங்க. PIN போட்டா பணம் போயிடும்." else "PIN போட்டா உங்க account-ல இருந்து பணம் போகும்.", 21f, true, ink))
        if (collectRequest) box.addView(line("இது பணம் வாங்குற request இல்லங்க. பணம் வாங்க PIN தேவையே இல்லை.", 19f, false, ink))
        box.addView(line("You never need a PIN to receive money.", 14f, false, Color.parseColor("#4A4C63")))
        fun action(label: String, fill: Int, fg: Int, onTap: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; setTextColor(fg); setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f); setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            background = GradientDrawable().apply { setColor(fill); cornerRadius = dp(16).toFloat() }
            minHeight = dp(60); minimumHeight = dp(60); stateListAnimator = null
            setOnClickListener { onTap() }
        }
        val lp = { top: Int -> LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) } }
        box.addView(action("வேண்டாம், நிறுத்துங்க", Color.parseColor("#3D405B"), Color.WHITE) {
            hide(); performGlobalAction(GLOBAL_ACTION_BACK); performGlobalAction(GLOBAL_ACTION_BACK)
        }, lp(14))
        box.addView(action("தெரிஞ்சவங்கதான், தொடருங்க", Color.WHITE, ink) { hide() }, lp(10))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP; x = 0; y = dp(40); horizontalMargin = 0.03f }
        try { wm.addView(box, params); overlay = box } catch (e: Exception) { overlay = null }
        Alerts.buzz(this)
    }

    private fun hide() {
        overlay?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (e: Exception) { } }
        overlay = null
    }

    override fun onInterrupt() {}

    override fun onDestroy() { hide(); super.onDestroy() }
}
