package com.example.nova

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val memory by lazy { Memory(this) }
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var hud: HudView
    private lateinit var clockText: TextView
    private lateinit var dateText: TextView
    private lateinit var statusText: TextView
    private lateinit var statusSub: TextView
    private lateinit var heardText: TextView
    private lateinit var replyText: TextView
    private lateinit var mainButton: TextView
    private lateinit var statBattery: TextView
    private lateinit var statNet: TextView
    private lateinit var statAi: TextView
    private lateinit var rowVoice: TextView
    private lateinit var rowAccess: TextView
    private lateinit var rowPerms: TextView
    private lateinit var rowOverlay: TextView
    private lateinit var rowBattery: TextView
    private lateinit var rowAi: TextView
    private lateinit var keyInput: EditText
    private lateinit var keyStatus: TextView

    private var typeRunnable: Runnable? = null
    private var shownReply = ""
    private var startAfterPermission = false

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refresh()
        if (startAfterPermission) {
            startAfterPermission = false
            startNova()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val now = Date()
            clockText.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
            dateText.text = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
                .format(now).uppercase(Locale.getDefault())
            updateStats()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        WindowCompat.getInsetsController(window, root)?.apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        hud = findViewById(R.id.hud)
        clockText = findViewById(R.id.clockText)
        dateText = findViewById(R.id.dateText)
        statusText = findViewById(R.id.statusText)
        statusSub = findViewById(R.id.statusSub)
        heardText = findViewById(R.id.heardText)
        replyText = findViewById(R.id.replyText)
        mainButton = findViewById(R.id.mainButton)
        statBattery = findViewById(R.id.statBattery)
        statNet = findViewById(R.id.statNet)
        statAi = findViewById(R.id.statAi)
        rowVoice = findViewById(R.id.rowVoice)
        rowAccess = findViewById(R.id.rowAccess)
        rowPerms = findViewById(R.id.rowPerms)
        rowOverlay = findViewById(R.id.rowOverlay)
        rowBattery = findViewById(R.id.rowBattery)
        rowAi = findViewById(R.id.rowAi)
        keyInput = findViewById(R.id.keyInput)
        keyStatus = findViewById(R.id.keyStatus)

        mainButton.setOnClickListener { toggle() }
        rowVoice.setOnClickListener { toggle() }
        rowPerms.setOnClickListener { requestPerms(false) }
        rowAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        rowOverlay.setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        rowBattery.setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }
        rowAi.setOnClickListener { keyInput.requestFocus() }
        findViewById<TextView>(R.id.saveKeyButton).setOnClickListener { saveKey() }
    }

    override fun onResume() {
        super.onResume()
        NovaState.onChange = { refresh() }
        refresh()
        ui.post(ticker)
    }

    override fun onPause() {
        NovaState.onChange = null
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    // ---------- Screen state ----------

    private fun refresh() {
        val running = JarvisService.running
        val mode = if (!running) NovaMode.ASLEEP else NovaState.mode
        val booting = running && NovaState.mode == NovaMode.ASLEEP

        hud.mode = if (booting) NovaMode.THINKING else mode

        val label: String
        val sub: String
        when {
            !running -> { label = "OFFLINE"; sub = "TAP INITIALIZE TO WAKE ME" }
            booting -> { label = "BOOTING"; sub = "LOADING VOICE MODEL…" }
            mode == NovaMode.STANDBY -> { label = "STANDBY"; sub = "SAY “NOVA”, “COMPUTER” OR “JARVIS”" }
            mode == NovaMode.LISTENING -> { label = "LISTENING"; sub = "GO AHEAD, I'M LISTENING" }
            mode == NovaMode.THINKING -> { label = "PROCESSING"; sub = "WORKING ON IT…" }
            else -> { label = "SPEAKING"; sub = " " }
        }
        statusText.text = label
        statusSub.text = sub
        statusText.setTextColor(
            Color.parseColor(
                when {
                    !running -> "#5C7C8A"
                    booting || mode == NovaMode.THINKING -> "#FFB300"
                    else -> "#00E5FF"
                }
            )
        )

        heardText.text = "YOU  ▸  " + NovaState.heard.ifBlank { "—" }
        showReply(NovaState.reply)

        mainButton.text = if (running) "SHUT DOWN" else "INITIALIZE"
        mainButton.setBackgroundResource(
            if (running) R.drawable.bg_hud_button_stop else R.drawable.bg_hud_button
        )
        mainButton.setTextColor(Color.parseColor(if (running) "#FF5252" else "#00E5FF"))

        // Systems panel: 2 = good, 1 = needs attention, 0 = off
        setRow(rowVoice, if (running) 2 else 0, "VOICE CORE",
            if (running) "ONLINE" else "OFFLINE · TAP TO START")
        val connected = NovaAccessibilityService.instance != null
        setRow(
            rowAccess,
            if (connected) 2 else if (accessibilityOn()) 1 else 0,
            "PHONE CONTROL",
            when {
                connected -> "CONNECTED"
                accessibilityOn() -> "ON BUT NOT CONNECTED · TOGGLE IT OFF AND ON"
                else -> "OFF · TAP TO ENABLE"
            }
        )
        setRow(rowPerms, if (permsOk()) 2 else 1, "MICROPHONE AND CONTACTS",
            if (permsOk()) "GRANTED" else "TAP TO GRANT")
        setRow(rowOverlay, if (Settings.canDrawOverlays(this)) 2 else 1, "DISPLAY OVER APPS",
            if (Settings.canDrawOverlays(this)) "GRANTED" else "TAP TO ALLOW")
        setRow(rowBattery, 1, "BACKGROUND POWER", "SET NOVA TO UNRESTRICTED · TAP TO OPEN")

        val hasKey = memory.apiKey.isNotBlank()
        setRow(
            rowAi,
            if (hasKey && memory.aiEnabled) 2 else 1,
            "AI LINK",
            when {
                !hasKey -> "NO KEY · OPTIONAL"
                !memory.aiEnabled -> "SWITCHED OFF BY VOICE"
                else -> "ACTIVE"
            }
        )
        keyStatus.text = if (hasKey) "✅  AI key saved on this phone"
        else "AI is off until you add a key (everything else works without it)"

        updateStats()
    }

    private fun setRow(tv: TextView, state: Int, name: String, status: String) {
        val dot = when (state) {
            2 -> "#00E676"
            1 -> "#FFB300"
            else -> "#FF5252"
        }
        val sb = SpannableStringBuilder()
        sb.append("●  ")
        sb.setSpan(ForegroundColorSpan(Color.parseColor(dot)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val s1 = sb.length
        sb.append(name)
        sb.setSpan(ForegroundColorSpan(Color.parseColor("#E0F7FF")), s1, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append("\n")
        val s2 = sb.length
        sb.append("   $status")
        sb.setSpan(ForegroundColorSpan(Color.parseColor("#6FA8BC")), s2, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(RelativeSizeSpan(0.85f), s2, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        tv.text = sb
    }

    // Types Nova's answer out letter by letter
    private fun showReply(text: String) {
        if (text == shownReply) return
        shownReply = text
        typeRunnable?.let { ui.removeCallbacks(it) }
        val prefix = "NOVA  ▸  "
        val full = text.ifBlank { "—" }
        val cap = if (full.length > 260) full.take(260) + "…" else full
        val delay = (2200L / cap.length).coerceIn(4L, 25L)
        var i = 0
        val r = object : Runnable {
            override fun run() {
                i = (i + 1).coerceAtMost(cap.length)
                replyText.text = prefix + cap.substring(0, i)
                if (i < cap.length) ui.postDelayed(this, delay)
            }
        }
        typeRunnable = r
        r.run()
    }

    private fun updateStats() {
        // battery
        val b = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        statBattery.text = "BATTERY\n" + (if (pct >= 0) "$pct%" else "--") + (if (plugged) " ⚡" else "")

        // network
        val net = try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps == null -> "OFFLINE"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WI-FI"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "MOBILE"
                else -> "ONLINE"
            }
        } catch (e: Exception) {
            "N/A"
        }
        statNet.text = "NETWORK\n$net"

        // AI
        val aiOn = memory.apiKey.isNotBlank() && memory.aiEnabled
        statAi.text = "AI LINK\n" + if (aiOn) "ACTIVE" else "OFF"
    }

    private fun permsOk(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
                PackageManager.PERMISSION_GRANTED

    private fun accessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.contains("$packageName/") && enabled.contains("NovaAccessibilityService")
    }

    // ---------- Actions ----------

    private fun toggle() {
        if (JarvisService.running) {
            stopService(Intent(this, JarvisService::class.java))
            ui.postDelayed({ refresh() }, 400)
        } else {
            requestPerms(true)
        }
    }

    private fun requestPerms(thenStart: Boolean) {
        startAfterPermission = thenStart
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        permLauncher.launch(perms.toTypedArray())
    }

    private fun startNova() {
        val micOk = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!micOk) {
            statusSub.text = "MICROPHONE PERMISSION IS NEEDED"
            return
        }
        ContextCompat.startForegroundService(this, Intent(this, JarvisService::class.java))
        ui.postDelayed({ refresh() }, 800)
    }

    private fun saveKey() {
        memory.apiKey = keyInput.text.toString().trim()
        keyInput.setText("")
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(keyInput.windowToken, 0)
        if (JarvisService.running) {
            // Nova reads the key when it starts, so restart it
            stopService(Intent(this, JarvisService::class.java))
            statusSub.text = "KEY SAVED · TAP INITIALIZE"
        }
        ui.postDelayed({ refresh() }, 400)
    }
}