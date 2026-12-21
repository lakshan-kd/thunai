package com.lakshankd.thunai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.text.SpannableString
import android.text.style.RelativeSizeSpan
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.Executors

/** Coolors "Sunset" palette, checked for low vision. */
object C {
    val ground = Color.parseColor("#F4F1DE")
    val surface = Color.WHITE
    val ink = Color.parseColor("#2E3044")
    val ink2 = Color.parseColor("#4A4C63")
    val indigo = Color.parseColor("#3D405B")
    val sun = Color.parseColor("#F2CC8F")
    val sunSoft = Color.parseColor("#FAEBD2")
    val sage = Color.parseColor("#81B29A")
    val sageSoft = Color.parseColor("#D5E6DD")
    val danger = Color.parseColor("#924F3E")
    val dangerSoft = Color.parseColor("#FAE4DF")
    val line = Color.parseColor("#D9D5C3")
}

open class SimpleListener : RecognitionListener {
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onError(error: Int) {}
    override fun onResults(results: Bundle?) {}
    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private val prefs by lazy { getSharedPreferences("thunai", Context.MODE_PRIVATE) }
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var rate = 0.9f
    private var recognizer: SpeechRecognizer? = null
    private var pendingMic: (() -> Unit)? = null
    private var onHome = true
    private var captionsOn = false
    private var capLive: TextView? = null
    private var capPrev: TextView? = null
    private var capSize = 34f
    private val transcript = ArrayList<String>()
    private val history = ArrayList<JSONObject>()

    private val name get() = prefs.getString("name", "").orEmpty()
    private val address get() = prefs.getString("address", "அம்மா").orEmpty()
    private val mode get() = prefs.getString("mode", "both").orEmpty()
    private val familyName get() = prefs.getString("familyName", "").orEmpty()
    private val familyPhone get() = prefs.getString("familyPhone", "").orEmpty()
    private fun apiKey(): String? = prefs.getString("key", null)?.let { Vault.open(it) }
    private fun addressOrName() = if (address.isBlank()) name else address
    private fun displayName() = when { name.isBlank() -> address; address.isBlank() -> name; else -> "$name $address" }
    private fun familyWho() = if (familyName.isBlank()) "மகன்" else familyName
    private var screenName = ""
    private var helperSave: (() -> Unit)? = null
    private fun listenerOn() = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true
    private fun guardOn() = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains("$packageName/") == true
    private fun notifyOn() = Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED

    companion object { const val REQ_MIC = 7; const val REQ_CAM = 8; const val REQ_NOTIFY = 9 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = C.indigo
        window.navigationBarColor = C.indigo
        tts = TextToSpeech(this, this)
        if (!prefs.getBoolean("setupDone", false)) setupName() else if (!handleShare(intent)) home()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (prefs.getBoolean("setupDone", false)) handleShare(intent)
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val r = tts?.setLanguage(Locale("ta", "IN")) ?: TextToSpeech.LANG_NOT_SUPPORTED
        ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
    }

    override fun onPause() {
        super.onPause()
        if (captionsOn) stopCaptions()
        helperSave?.invoke()
    }

    override fun onResume() {
        super.onResume()
        if (screenName == "helper") helper()
    }

    override fun onDestroy() {
        captionsOn = false
        recognizer?.destroy()
        tts?.shutdown()
        io.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (onHome || !prefs.getBoolean("setupDone", false)) super.onBackPressed() else { stopCaptions(); recognizer?.cancel(); home() }
    }

    // ---------------------------------------------------------------- small UI kit
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun shape(fill: Int, radius: Int = 18, strokeDp: Int = 0, stroke: Int = 0) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); if (strokeDp > 0) setStroke(dp(strokeDp), stroke)
    }

    private fun tv(s: String, sp: Float = 20f, bold: Boolean = false, color: Int = C.ink, center: Boolean = false) = TextView(this).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setLineSpacing(0f, 1.25f)
        if (center) gravity = Gravity.CENTER
    }

    private fun btn(label: String, sub: String? = null, fill: Int = C.indigo, fg: Int = Color.WHITE, strokeColor: Int = 0, sp: Float = 20f, action: () -> Unit) = Button(this).apply {
        val full = if (sub == null) label else "$label\n$sub"
        val span = SpannableString(full)
        if (sub != null) span.setSpan(RelativeSizeSpan(0.62f), label.length + 1, full.length, 0)
        text = span
        isAllCaps = false; setTextColor(fg); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        background = shape(fill, 18, if (strokeColor != 0) 2 else 0, strokeColor)
        minHeight = dp(66); minimumHeight = dp(66); setPadding(dp(14), dp(10), dp(14), dp(10)); stateListAnimator = null
        setOnClickListener { buzz(); action() }
    }

    private fun field(hintText: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText = EditText(this).apply {
        hint = hintText; setText(value); inputType = type; setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        setTextColor(C.ink); setHintTextColor(C.ink2)
        background = shape(C.surface, 14, 2, C.line); setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun col(padDp: Int = 18): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
    }

    private fun matchWrap(top: Int = 0) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun LinearLayout.put(v: View, topDp: Int = 12, weight: Float = 0f) {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (weight > 0f) 0 else ViewGroup.LayoutParams.WRAP_CONTENT, weight)
        lp.topMargin = dp(topDp)
        addView(v, lp)
    }

    private fun row(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) leftMargin = dp(10) })
        }
    }

    private fun card(fill: Int, vararg views: View): LinearLayout = col(16).apply {
        background = shape(fill, 18, if (fill == C.surface) 2 else 0, C.line)
        views.forEachIndexed { i, v -> addView(v, matchWrap(if (i == 0) 0 else 6)) }
    }

    private fun screen(content: LinearLayout, scroll: Boolean = true, bgColor: Int = C.ground, name: String = "") {
        screenName = name
        if (name != "helper") helperSave = null
        content.setBackgroundColor(bgColor)
        val root: View = if (scroll) ScrollView(this).apply { isFillViewport = true; setBackgroundColor(bgColor); addView(content) } else content
        root.fitsSystemWindows = true
        setContentView(root)
    }

    private fun brand(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_fg); background = shape(C.indigo, 26) }, LinearLayout.LayoutParams(dp(52), dp(52)))
        val t = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        t.addView(tv("துணை", 26f, true)); t.addView(tv("கண்ணுக்கும் காதுக்கும்", 13f, false, C.ink2))
        addView(t)
    }

    private fun header(title: String, sub: String? = null): LinearLayout {
        val h = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val back = Button(this).apply {
            text = "←"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); setTextColor(C.ink); background = shape(C.surface, 28, 2, C.line)
            contentDescription = "பின்னாடி போங்க (Back)"; setOnClickListener { buzz(); stopCaptions(); recognizer?.cancel(); home() }
        }
        h.addView(back, LinearLayout.LayoutParams(dp(56), dp(56)))
        val t = col(0).apply { setPadding(dp(12), 0, 0, 0) }
        t.addView(tv(title, 24f, true)); if (sub != null) t.addView(tv(sub, 14f, false, C.ink2))
        h.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return h
    }

    // ---------------------------------------------------------------- voice out
    private fun buzz(ms: Long = 40) {
        @Suppress("DEPRECATION")
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** Ears mode: vibrate and show; speak only when asked. */
    private fun say(s: String, force: Boolean = false) {
        if (mode == "ears" && !force) { buzz(250); return }
        if (ttsReady) { tts?.setSpeechRate(rate); tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "thunai") }
    }

    // ---------------------------------------------------------------- voice in
    /** Goes back to Home, or to the first setup screen if setup is not finished yet. */
    private fun back(msg: String? = null) {
        if (prefs.getBoolean("setupDone", false)) home(msg) else { setupName(); if (msg != null) say(msg, force = true) }
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun askMic(then: () -> Unit) { pendingMic = then; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC) }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            val ok = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            val p = pendingMic; pendingMic = null
            if (ok) p?.invoke() else back("Mic permission இல்லாம கேக்க முடியாதுங்க.")
        }
        if (requestCode == REQ_NOTIFY && screenName == "helper") helper()
    }

    private fun recIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ta-IN")
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ta-IN")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
    }

    private fun first(b: Bundle?): String? = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun listen(prompt: String, onText: (String) -> Unit) {
        if (!hasMic()) { askMic { listen(prompt, onText) }; return }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { back("இந்த phone-ல பேச்சு கேக்குற வசதி இல்லங்க. Google app-ஐ update பண்ணுங்க."); return }
        tts?.stop(); stopCaptions(); onHome = false
        val c = col(24); c.gravity = Gravity.CENTER
        c.put(tv("🎙", 72f, false, Color.WHITE, center = true), 0)
        c.put(tv(prompt, 34f, true, Color.WHITE, center = true), 12)
        val live = tv("", 26f, false, C.sun, center = true)
        c.put(live, 20)
        c.put(tv("நிறுத்த தொடுங்க · Tap to stop", 16f, false, C.sunSoft, center = true), 30)
        var done = false
        c.setOnClickListener { done = true; recognizer?.destroy(); recognizer = null; back() }
        screen(c, scroll = false, bgColor = C.indigo)
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this); recognizer = r
        r.setRecognitionListener(object : SimpleListener() {
            override fun onReadyForSpeech(params: Bundle?) { buzz() }
            override fun onPartialResults(partialResults: Bundle?) { first(partialResults)?.let { live.text = it } }
            override fun onResults(results: Bundle?) {
                if (done) return
                done = true
                val t = first(results).orEmpty()
                if (t.isBlank()) back("சரியா கேக்கலங்க. மறுபடி தொட்டு பேசுங்க.") else onText(t)
            }
            override fun onError(error: Int) {
                if (done) return
                done = true
                back(if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) "Internet இல்லங்க போல. மறுபடி try பண்ணுங்க."
                else "சரியா கேக்கலங்க. மறுபடி தொட்டு பேசுங்க.")
            }
        })
        r.startListening(recIntent())
    }

    // ---------------------------------------------------------------- setup
    private fun cleanName(s: String) = s.replace("என் பேர்", "").replace("என் பெயர்", "").replace("என்னோட பேர்", "")
        .replace("நான்", "").replace(Regex("[.,!?]"), "").trim()

    private fun setupName() {
        onHome = false
        val c = col()
        c.put(brand(), 0)
        c.put(card(C.surface, tv("வணக்கம்! நான் துணை.", 28f, true),
            tv("உங்களுக்கு படிச்சு சொல்லுவேன். பேசுறதை எழுதிக் காட்டுவேன். ஏமாத்துறவங்க கிட்ட இருந்து காப்பாத்துவேன்.", 19f)), 14)
        c.put(tv("உங்க பேர் என்ன?", 30f, true), 16)
        val input = field("பேர் · Name", name)
        c.put(input, 8)
        c.put(btn("🎙  தொட்டு உங்க பேர் சொல்லுங்க", "Tap and say your name", C.indigo, Color.WHITE, sp = 21f) {
            prefs.edit().putString("name", input.text.toString().trim()).apply()
            listen("உங்க பேர் சொல்லுங்க") { heard -> prefs.edit().putString("name", cleanName(heard)).apply(); setupName() }
        }, 10)
        c.put(tv("உங்களை எப்படி கூப்பிடட்டும்?", 22f, true), 18)
        fun chip(label: String): Button {
            val value = if (label == "பேர் சொல்லி") "" else label
            val sel = prefs.getString("address", "அம்மா") == value
            return btn(label, null, if (sel) C.sunSoft else C.surface, C.ink, if (sel) C.ink else C.line, 18f) {
                prefs.edit().putString("name", input.text.toString().trim()).putString("address", value).apply(); setupName()
            }
        }
        c.put(row(chip("அம்மா"), chip("அப்பா"), chip("பாட்டி")), 8)
        c.put(row(chip("தாத்தா"), chip("பேர் சொல்லி")), 8)
        c.put(btn("அடுத்து  →", "Next", C.indigo, Color.WHITE, sp = 22f) {
            val n = input.text.toString().trim()
            if (n.isEmpty()) { say("உங்க பேர் சொல்லுங்க.", force = true); return@btn }
            prefs.edit().putString("name", n).apply(); setupMode()
        }, 20)
        screen(c)
        if (name.isEmpty()) say("வணக்கம்! நான் துணை. உங்க பேர் என்ன?")
    }

    private fun setupMode() {
        onHome = false
        val c = col()
        c.put(brand(), 0)
        c.put(tv("சந்தோஷம், ${displayName()}!", 20f), 14)
        c.put(tv("எதுல நான் உதவணும்?", 30f, true), 4)
        fun pick(m: String) { prefs.edit().putString("mode", m).apply(); setupWho() }
        c.put(btn("👁  கண்ணு", "சின்ன எழுத்து படிக்க கஷ்டம் · Eyes", C.surface, C.ink, C.line, 24f) { pick("eyes") }, 16)
        c.put(btn("👂  காது", "பேசுறது சரியா கேக்கல · Ears", C.surface, C.ink, C.line, 24f) { pick("ears") })
        c.put(btn("👁 👂  ரெண்டுமே", "ரெண்டுக்குமே உதவுங்க · Both", C.surface, C.ink, C.line, 24f) { pick("both") })
        c.put(card(C.sageSoft, tv("எதை தொட்டாலும் எல்லா வசதியும் இருக்கும். நான் பதில் சொல்ற விதம் மட்டும் மாறும்.", 17f)), 18)
        screen(c)
        say("எதுல நான் உதவணும்? கண்ணு, காது, இல்லனா ரெண்டுமே.")
    }

    private fun setupWho() {
        onHome = false
        val c = col()
        c.put(brand(), 0)
        c.put(card(C.surface, tv("இன்னும் 5 நிமிஷம் setup இருக்கு.", 24f, true), tv("Phone settings-ல எழுத்து சின்னதா இருக்கும்.", 18f)), 14)
        c.put(tv("யார் பண்ணப் போறீங்க?", 28f, true), 14)
        c.put(btn("👪  வீட்ல ஒருத்தர் கிட்ட போனை கொடுக்கறேன்", "Hand the phone to family", C.indigo, Color.WHITE, sp = 21f) { helper() }, 14)
        c.put(btn("🧑  நானே பண்றேன், சொல்லிக் குடுங்க", "I'll do it myself", C.surface, C.ink, C.ink2, 20f) {
            helper(); say("முதல்ல உங்க பையன் அல்லது பொண்ணு பேரும் phone number-உம் போடுங்க. அப்புறம் AI key போடுங்க.", force = true)
        }, 12)
        c.put(tv("அப்புறமும் பண்ணலாம்.", 15f, false, C.ink2, center = true), 14)
        screen(c)
        say("இன்னும் கொஞ்சம் setup இருக்கு. வீட்ல யாராவது இருந்தா, அவங்க கிட்ட போனை கொடுங்க.")
    }

    private fun helper() {
        onHome = false; stopCaptions()
        val c = col()
        c.put(card(C.sageSoft, tv("FAMILY HELPER", 13f, true, C.ink2), tv("${displayName()}-க்காக setup", 24f, true),
            tv("Fill these once, turn on each permission, then give the phone back.", 15f, false, C.ink2)), 0)
        val fName = field("Family member name (e.g. Ravi)", familyName)
        val fPhone = field("Family WhatsApp number", familyPhone, InputType.TYPE_CLASS_PHONE)
        val fKey = field(if (apiKey().isNullOrBlank()) "AICredits key" else "AI key saved ✓ (type to replace)", "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val save = {
            val e = prefs.edit().putString("familyName", fName.text.toString().trim()).putString("familyPhone", fPhone.text.toString().trim())
            val k = fKey.text.toString().trim()
            if (k.isNotEmpty()) e.putString("key", Vault.seal(k))
            e.apply()
        }
        c.put(tv("1. Family contact", 18f, true), 16); c.put(fName, 6); c.put(fPhone, 8)
        c.put(tv("2. AI key", 18f, true), 16); c.put(fKey, 6)
        c.put(tv("Stored encrypted on this phone only. Never share it.", 13f, false, C.ink2), 4)
        c.put(tv("3. Permissions", 18f, true), 18)
        fun perm(on: Boolean, title: String, why: String, go: () -> Unit) = btn(if (on) "✓  $title" else "○  $title",
            if (on) "On · $why" else "Tap to turn on · $why", if (on) C.sageSoft else C.surface, C.ink, if (on) C.sage else C.ink2, 17f) { save(); go() }
        c.put(perm(hasMic(), "Microphone", "to hear Amma and for live captions") { if (!hasMic()) askMic { helper() } }, 8)
        c.put(perm(notifyOn(), "Show alerts", "scam warnings on screen") {
            if (!notifyOn()) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), REQ_NOTIFY)
        }, 8)
        c.put(perm(listenerOn(), "Read notifications", "spots fraud SMS and WhatsApp messages") { openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }, 8)
        c.put(perm(guardOn(), "Payment Guard (screen reading)", "warns on UPI PIN screens") { openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }, 8)
        if (!guardOn()) {
            c.put(tv("If Payment Guard is greyed out (Android 13+): open App info, tap ⋮ (top right), choose Allow restricted settings, then try again.", 14f, true, C.danger), 6)
            c.put(btn("Open App info", null, C.surface, C.ink, C.ink2, 16f) { save(); openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true) }, 6)
        }
        c.put(btn("▶  Test Tamil voice", if (ttsReady) "You should hear வணக்கம்" else "No Tamil voice: tap to install one", C.surface, C.ink, C.ink2, 17f) {
            save()
            if (ttsReady) say("வணக்கம், ${displayName()}. நான் துணை. உங்களுக்கு துணையா இருப்பேன்.", force = true)
            else openSettings("com.android.settings.TTS_SETTINGS")
        }, 14)
        c.put(btn("▶  Test scam alert", "Shows a sample warning", C.surface, C.ink, C.ink2, 17f) {
            save(); Alerts.scam(this, "SAMPLE: Dear customer, your KYC has expired. Your account will be blocked today. Update now: bit.ly/sbi-kyc-upd")
        }, 8)
        c.put(tv("Sound alerts (cooker, doorbell) come in the next version.", 13f, false, C.ink2), 8)
        c.put(btn("முடிஞ்சது, போனை ${addressOrName()} கிட்ட கொடுங்க", "Done: give the phone back", C.indigo, Color.WHITE, sp = 19f) {
            save(); prefs.edit().putBoolean("setupDone", true).apply()
            home(); say("வணக்கம், ${displayName()}. எப்போ வேணும்னாலும் தொட்டு பேசுங்க.")
        }, 18)
        screen(c, name = "helper")
        helperSave = save
    }

    private fun openSettings(action: String, appDetails: Boolean = false) {
        try { startActivity(if (appDetails) Intent(action, Uri.parse("package:$packageName")) else Intent(action)) }
        catch (e: Exception) { try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (e2: Exception) { } }
    }

    // ---------------------------------------------------------------- home: one giant button
    private fun home(message: String? = null) {
        onHome = true; stopCaptions()
        val c = col(14)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(brand(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Button(this).apply {
            text = "⚙"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f); setTextColor(C.ink); background = shape(C.surface, 28, 2, C.line)
            contentDescription = "Family settings"; setOnClickListener { buzz(); helper() }
        }, LinearLayout.LayoutParams(dp(56), dp(56)))
        c.put(head, 0)
        val big = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = shape(C.indigo, 30); setPadding(dp(18), dp(22), dp(18), dp(18))
            isClickable = true; isFocusable = true
            contentDescription = "எங்க வேணும்னாலும் தொட்டு பேசுங்க. Tap anywhere and speak."
            setOnClickListener { buzz(); talkFlow() }
            setOnLongClickListener { menu(); true }
        }
        big.addView(tv("வணக்கம், ${displayName()}", 28f, true, Color.WHITE, center = true), matchWrap())
        val tall = resources.configuration.screenHeightDp >= 740
        val micSize = if (tall) 136 else 104
        val mic = ImageView(this).apply { setImageResource(R.drawable.ic_mic); background = shape(C.sun, micSize / 2); setPadding(dp(micSize / 4), dp(micSize / 4), dp(micSize / 4), dp(micSize / 4)) }
        big.addView(mic, LinearLayout.LayoutParams(dp(micSize), dp(micSize)).apply { topMargin = dp(if (tall) 20 else 12); gravity = Gravity.CENTER_HORIZONTAL })
        big.addView(tv("எங்க வேணும்னாலும்\nதொட்டு பேசுங்க", 30f, true, Color.WHITE, center = true), matchWrap(20))
        big.addView(tv("Tap anywhere on this screen and speak", 15f, false, C.sunSoft, center = true), matchWrap(4))
        val hints = col(14).apply { background = shape(Color.argb(40, 255, 255, 255), 18) }
        hints.addView(tv("இப்படி சொல்லலாம்:", 15f, true, Color.WHITE))
        listOf("“இந்த bill-அ படிச்சு சொல்லுங்க”", "“யார் என்ன பேசுறாங்க, எழுதிக் காட்டுங்க”", "“${familyWho()}-க்கு call பண்ணுங்க”")
            .take(if (tall) 3 else 2).forEach { hints.addView(tv(it, if (tall) 17f else 15f, false, Color.WHITE)) }
        big.addView(hints, matchWrap(18))
        if (message != null) big.addView(tv(message, 19f, true, C.sun, center = true), matchWrap(14))
        big.addView(tv(if (listenerOn()) "🛡 Fraud பாதுகாப்பு: ஆன்" else "🛡 Message சந்தேகமா? Share → துணை", 16f, true, Color.WHITE, center = true), matchWrap(14))
        if (guardOn()) big.addView(tv("💳 Payment Guard: ஆன்", 16f, true, Color.WHITE, center = true), matchWrap(4))
        c.put(big, 12, weight = 1f)
        screen(c, scroll = false)
        if (message != null) say(message)
    }

    private fun menu() {
        AlertDialog.Builder(this).setItems(arrayOf("📷  படிக்க · Read a photo", "👂  கேட்டு எழுத · Live captions", "📞  ${familyWho()}-க்கு call", "⚙  Settings")) { _, w ->
            when (w) { 0 -> takePhoto(); 1 -> captions(); 2 -> callFamily(); else -> helper() }
        }.show()
    }

    private fun talkFlow() = listen("கேக்குறேன்… பேசுங்க") { route(it) }

    private fun route(heard: String) {
        val t = heard.lowercase(Locale.ROOT)
        fun has(vararg w: String) = w.any { t.contains(it) }
        when {
            has("message", "மெசேஜ்", "sms") && has("படி", "உண்மை", "fraud", "ஏமாத்து", "சரியா") ->
                talkScreen(heard, "${addressOrName()}, அந்த message-ஐ long press பண்ணி, Share அழுத்தி, துணை-னு தொடுங்க. அது fraud-ஆ இல்லையானு நான் சொல்றேன்.", true)
            has("bill", "பில்", "photo", "போட்டோ", "label", "letter", "கடிதம்") || (has("படி") && !has("message")) -> takePhoto()
            has("எழுதி", "caption", "கேக்கல", "பேசுறாங்க", "பேசறாங்க") -> captions()
            has("call", "கால்", "கூப்பிடு", "போன் பண்ண", "phone பண்ண") -> callFamily()
            else -> ask(heard)
        }
    }

    private fun thinking(what: String) {
        onHome = false
        val c = col(24); c.gravity = Gravity.CENTER
        c.put(tv("யோசிக்கிறேன்…", 34f, true, Color.WHITE, center = true), 0)
        c.put(tv("Thinking", 16f, false, C.sunSoft, center = true), 6)
        if (what.isNotBlank()) c.put(tv("“$what”", 20f, false, C.sun, center = true), 24)
        screen(c, scroll = false, bgColor = C.indigo)
    }

    private fun withKey(then: (String) -> Unit) {
        val k = apiKey()
        if (k.isNullOrBlank()) { home("AI key இன்னும் போடலங்க. ⚙ Settings-ல family-ஐ போட சொல்லுங்க."); return }
        then(k)
    }

    private fun fail(e: Exception) {
        main.post {
            home(when {
                e is BrainError && (e.code == 401 || e.code == 403) -> "AI key சரியில்லங்க. Settings-ல மறுபடி போடுங்க."
                e is BrainError && e.code == 402 -> "AI credits முடிஞ்சு போச்சுங்க. Family கிட்ட சொல்லுங்க."
                else -> "Internet இல்லங்க போல. கொஞ்சம் கழிச்சு try பண்ணுங்க."
            })
        }
    }

    // ---------------------------------------------------------------- talk
    private fun ask(q: String) = withKey { key ->
        thinking(q)
        io.execute {
            try {
                history.add(Brain.msg("user", q))
                while (history.size > 8) history.removeAt(0)
                val msgs = JSONArray().put(Brain.msg("system", Brain.system(displayName(), addressOrName())))
                history.forEach { msgs.put(it) }
                val reply = Brain.chat(key, msgs)
                history.add(Brain.msg("assistant", reply))
                main.post { talkScreen(q, reply, true) }
            } catch (e: Exception) { fail(e) }
        }
    }

    private fun talkScreen(q: String, reply: String, speak: Boolean) {
        onHome = false
        val c = col()
        c.put(header("துணை கூட பேச்சு"), 0)
        c.put(card(C.surface, tv("நீங்க சொன்னது · You said", 13f, true, C.ink2), tv(q, 20f)), 14)
        c.put(card(C.sunSoft, tv("துணை", 15f, true), tv(reply, 25f, true)), 12)
        c.put(tv("🔊 பேசியும் சொல்றேன், எழுதியும் காட்டறேன்", 15f, true, C.ink2), 10)
        c.put(row(btn("மெதுவா சொல்லுங்க", "Slower", C.surface, C.ink, C.ink2, 17f) { rate = 0.65f; say(reply, force = true) },
            btn("திரும்ப சொல்லுங்க", "Repeat", C.surface, C.ink, C.ink2, 17f) { say(reply, force = true) }), 12)
        c.put(btn("👪  ${familyWho()} கிட்ட கேளுங்க", "Ask family", C.sageSoft, C.ink, C.sage, 19f) {
            sendToFamily("${displayName()} கேட்டது: $q\n\nதுணை சொன்னது: $reply")
        }, 12)
        c.put(btn("🎙  மறுபடி பேசுங்க", "Tap to speak again", C.indigo, Color.WHITE, sp = 22f) { talkFlow() }, 12)
        screen(c)
        if (speak) say(reply)
    }

    // ---------------------------------------------------------------- scam shield (Share to Thunai)
    private fun handleShare(i: Intent?): Boolean {
        if (i?.action != Intent.ACTION_SEND) return false
        val type = i.type.orEmpty()
        if (type.startsWith("text/")) {
            val t = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if (t.isNotBlank()) { i.action = null; checkScam(t, null); return true }
        }
        if (type.startsWith("image/")) {
            @Suppress("DEPRECATION")
            val u = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (u != null) {
                val bmp = loadScaled { contentResolver.openInputStream(u) }
                if (bmp != null) { i.action = null; checkScam(null, bmp); return true }
            }
        }
        return false
    }

    private fun checkScam(text: String?, bmp: Bitmap?) = withKey { key ->
        thinking(text?.take(80) ?: "Photo")
        io.execute {
            try {
                val msgs = JSONArray().put(Brain.msg("system", Brain.SCAM))
                if (bmp != null) msgs.put(Brain.imageMsg("Check this screenshot or photo of a message for fraud.", b64(bmp)))
                else msgs.put(Brain.msg("user", "Message:\n$text"))
                val reply = Brain.chat(key, msgs, 800)
                val j = Brain.json(reply)
                main.post { scamScreen(text, bmp, j, reply) }
            } catch (e: Exception) { fail(e) }
        }
    }

    private fun scamScreen(text: String?, bmp: Bitmap?, j: JSONObject?, raw: String) {
        onHome = false
        val verdict = j?.optString("verdict", "unsure") ?: "unsure"
        val headline = j?.optString("headline").takeUnless { it.isNullOrBlank() } ?: when (verdict) {
            "fraud" -> "இது fraud message மாதிரி இருக்கு"; "safe" -> "இது சாதாரண message மாதிரி தான் இருக்கு"; else -> "உறுதியா சொல்ல முடியலங்க"
        }
        val reasons = mutableListOf<String>()
        j?.optJSONArray("reasons")?.let { for (k in 0 until minOf(it.length(), 3)) reasons.add(it.optString(k)) }
        val advice = j?.optString("advice").takeUnless { it.isNullOrBlank() } ?: if (j == null) raw else ""
        val (bgc, title) = when (verdict) {
            "fraud" -> C.danger to "⚠ கவனம்!"
            "safe" -> Color.parseColor("#3F6F58") to "✓ பயப்பட வேண்டாம்"
            else -> Color.parseColor("#8A5A00") to "? சந்தேகமா இருக்கு"
        }
        val c = col()
        val top = col(18).apply { background = shape(bgc, 22) }
        top.addView(tv(title, 30f, true, Color.WHITE)); top.addView(tv(headline, 22f, true, Color.WHITE), matchWrap(6))
        c.put(top, 0)
        if (text != null) c.put(card(C.surface, tv("Message", 13f, true, C.ink2), tv(text.take(500), 16f)), 12)
        if (bmp != null) c.put(ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true; maxHeight = dp(220) }, 12)
        if (reasons.isNotEmpty()) { c.put(tv("ஏன்னா", 22f, true), 14); reasons.forEach { c.put(tv("•  $it", 19f), 6) } }
        if (advice.isNotBlank()) c.put(card(if (verdict == "fraud") C.dangerSoft else C.sunSoft, tv(advice, 20f, true, if (verdict == "fraud") C.danger else C.ink)), 14)
        c.put(btn("📤  ${familyWho()}-க்கு அனுப்புங்க", "Send to family", C.sageSoft, C.ink, C.sage, 19f) {
            sendToFamily("துணை சொன்னது: $headline\n${reasons.joinToString("\n") { "• $it" }}\n\nMessage:\n${text ?: "(photo)"}")
        }, 16)
        c.put(btn("சரி, புரிஞ்சுது", "OK", C.indigo, Color.WHITE, sp = 20f) { home() }, 10)
        screen(c)
        say(listOf(title.drop(2), headline, advice).filter { it.isNotBlank() }.joinToString(". "))
    }

    // ---------------------------------------------------------------- read with the camera
    private fun takePhoto() {
        File(cacheDir, "photo.jpg").delete()
        val uri = Uri.parse("content://com.lakshankd.thunai.photo/photo.jpg")
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("photo", uri)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_CAM)
            say("Bill-ஐ camera முன்னாடி காட்டி, photo எடுங்க.")
        } catch (e: Exception) { home("Camera திறக்க முடியலங்க.") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAM) return
        if (resultCode != RESULT_OK) { home(); return }
        val f = File(cacheDir, "photo.jpg")
        val bmp = if (f.length() > 0) loadScaled { f.inputStream() }?.let { rotate(it, f) } else null
        if (bmp == null) { home("Photo வரலங்க. மறுபடி try பண்ணுங்க."); return }
        readPhoto(bmp)
    }

    private fun readPhoto(bmp: Bitmap) = withKey { key ->
        thinking("Photo")
        io.execute {
            try {
                val msgs = JSONArray().put(Brain.msg("system", Brain.system(displayName(), addressOrName()))).put(Brain.imageMsg(Brain.READ, b64(bmp)))
                val reply = Brain.chat(key, msgs, 700)
                main.post { readScreen(bmp, reply) }
            } catch (e: Exception) { fail(e) }
        }
    }

    private fun readScreen(bmp: Bitmap, reply: String) {
        onHome = false
        val c = col()
        c.put(header("படிச்சு சொல்றேன்", "Reading your photo"), 0)
        c.put(ImageView(this).apply {
            setImageBitmap(bmp); adjustViewBounds = true; maxHeight = dp(240)
            background = shape(C.surface, 14, 2, C.line); setPadding(dp(6), dp(6), dp(6), dp(6))
        }, 12)
        c.put(card(C.sunSoft, tv(reply, 25f, true)), 12)
        c.put(row(btn("திரும்ப சொல்லுங்க", "Repeat", C.surface, C.ink, C.ink2, 17f) { say(reply, force = true) },
            btn("இன்னொரு photo", "Another", C.surface, C.ink, C.ink2, 17f) { takePhoto() }), 12)
        c.put(btn("📤  ${familyWho()}-க்கு அனுப்புங்க", "Send to family", C.sageSoft, C.ink, C.sage, 19f) { sendToFamily("துணை படிச்சது: $reply") }, 12)
        c.put(btn("🏠  Home", null, C.indigo, Color.WHITE, sp = 20f) { home() }, 12)
        screen(c)
        say(reply)
    }

    private fun loadScaled(open: () -> InputStream?): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (o.outWidth / (s * 2) >= 1280 || o.outHeight / (s * 2) >= 1280) s *= 2
        val b = open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
        b?.let {
            val k = 1280f / maxOf(it.width, it.height)
            if (k < 1f) Bitmap.createScaledBitmap(it, (it.width * k).toInt(), (it.height * k).toInt(), true) else it
        }
    } catch (e: Exception) { null }

    private fun rotate(b: Bitmap, f: File): Bitmap = try {
        val deg = when (ExifInterface(f.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (deg == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg) }, true)
    } catch (e: Exception) { b }

    private fun b64(bmp: Bitmap): String {
        val o = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, 82, o)
        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    // ---------------------------------------------------------------- live captions (for ears)
    private fun captions() {
        onHome = false
        val c = col()
        c.put(header("கேட்டு எழுதறேன்", "Live captions"), 0)
        val panel = col(20).apply { background = shape(C.indigo, 24); gravity = Gravity.BOTTOM }
        val prev = tv(transcript.takeLast(2).joinToString("\n"), 20f, false, C.sun); capPrev = prev
        val live = tv("பேசுங்க… நான் எழுதறேன்", capSize, true, Color.WHITE); capLive = live
        panel.addView(prev, matchWrap()); panel.addView(live, matchWrap(12))
        c.put(panel, 12, weight = 1f)
        c.put(row(btn("நிறுத்துங்க / தொடருங்க", "Pause / resume", C.surface, C.ink, C.ink2, 16f) {
            if (captionsOn) stopCaptions() else { captionsOn = true; captionLoop() }
        }, btn("பெருசா காட்டுங்க", "Bigger text", C.surface, C.ink, C.ink2, 16f) {
            capSize = if (capSize >= 46f) 30f else capSize + 6f; capLive?.setTextSize(TypedValue.COMPLEX_UNIT_SP, capSize)
        }), 12)
        c.put(btn("முன்னாடி சொன்னது", "Earlier captions", C.surface, C.ink, C.ink2, 17f) {
            AlertDialog.Builder(this).setTitle("முன்னாடி சொன்னது")
                .setMessage(if (transcript.isEmpty()) "இன்னும் எதுவும் இல்லங்க." else transcript.takeLast(40).joinToString("\n\n"))
                .setPositiveButton("சரி", null).show()
        }, 10)
        screen(c, scroll = false)
        captionsOn = true
        if (hasMic()) captionLoop() else askMic { captionLoop() }
    }

    private fun captionLoop() {
        if (!captionsOn) return
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this); recognizer = r
        r.setRecognitionListener(object : SimpleListener() {
            override fun onPartialResults(partialResults: Bundle?) { first(partialResults)?.let { capLive?.text = it } }
            override fun onResults(results: Bundle?) {
                first(results)?.takeIf { it.isNotBlank() }?.let {
                    transcript.add(it); capLive?.text = it
                    capPrev?.text = transcript.dropLast(1).takeLast(2).joinToString("\n")
                }
                main.postDelayed({ captionLoop() }, 150)
            }
            override fun onError(error: Int) { main.postDelayed({ captionLoop() }, if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 700 else 250) }
        })
        r.startListening(recIntent())
    }

    private fun stopCaptions() { captionsOn = false; recognizer?.cancel() }

    // ---------------------------------------------------------------- family
    private fun sendToFamily(text: String) {
        val digits = familyPhone.filter { it.isDigit() }
        val full = if (digits.length == 10) "91$digits" else digits
        val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "அனுப்புங்க")
        try {
            if (full.isNotEmpty()) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$full?text=" + Uri.encode(text))))
            else startActivity(share)
        } catch (e: Exception) {
            try { startActivity(share) } catch (e2: Exception) { home("அனுப்ப முடியலங்க.") }
        }
    }

    private fun callFamily() {
        if (familyPhone.isBlank()) { home("Family number இன்னும் போடலங்க. ⚙ Settings-ல போடுங்க."); return }
        try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$familyPhone"))) } catch (e: Exception) { home("Call பண்ண முடியலங்க.") }
    }
}
