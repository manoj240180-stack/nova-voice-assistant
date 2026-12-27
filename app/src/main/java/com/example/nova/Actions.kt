package com.example.nova

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.URLEncoder

class Actions(private val ctx: Context) {

    companion object {
        // Safety switches. false = Nova prepares it and you confirm.
        const val AUTO_CALL = false   // true = "call Amma" dials immediately
        const val AUTO_SEND = false   // true = WhatsApp messages send by themselves
    }

    private val handler = Handler(Looper.getMainLooper())
    private val needService = "Please turn on the Nova accessibility service in Settings."

    private inline fun safe(block: () -> String): String =
        try { block() } catch (e: Exception) { "That failed: ${e.message}" }

    private fun newTask(i: Intent): Intent = i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // ---------- Apps, dialer, links ----------

    fun run(name: String, input: JSONObject): String = safe {
        when (name) {
            "open_app" -> openApp(input.getString("app"))
            "dial" -> {
                ctx.startActivity(newTask(Intent(Intent.ACTION_DIAL,
                    Uri.parse("tel:" + input.getString("number")))))
                "Dialer opened"
            }
            "open_url" -> {
                ctx.startActivity(newTask(Intent(Intent.ACTION_VIEW,
                    Uri.parse(input.getString("url")))))
                "Opened"
            }
            else -> "Unknown tool"
        }
    }

    // Returns (package name, app label) of the first installed app matching the name
    private fun findApp(query: String): Pair<String, String>? {
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = pm.queryIntentActivities(launcher, 0).firstOrNull {
            it.loadLabel(pm).toString().contains(query, ignoreCase = true)
        } ?: return null
        return Pair(match.activityInfo.packageName, match.loadLabel(pm).toString())
    }

    private fun openApp(query: String): String {
        val (pkg, label) = findApp(query) ?: return "No app found matching $query"
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
            ?: return "Cannot launch $query"
        ctx.startActivity(newTask(intent))
        return "Opened $label"
    }

    // ---------- Closing apps ----------

    fun closeApp(query: String): String = safe {
        if (NovaAccessibilityService.instance == null) return@safe needService
        val found = findApp(query) ?: return@safe "I couldn't find an app called $query."
        if (found.first == ctx.packageName)
            return@safe "I can't close myself this way. Use the Stop Nova button."
        forceStop(found.first)
        "Closing ${found.second}."
    }

    fun closeCurrentApp(): String = safe {
        val svc = NovaAccessibilityService.instance ?: return@safe needService
        val pkg = svc.currentPackage() ?: return@safe "I couldn't tell which app is open."
        val home = ctx.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
        )?.activityInfo?.packageName
        if (pkg == ctx.packageName || pkg == home || pkg == "com.android.systemui" ||
            pkg.contains("launcher", ignoreCase = true)
        ) return@safe "There is no app to close right now."
        forceStop(pkg)
        "Closing this app."
    }

    fun closeAllApps(): String {
        val svc = NovaAccessibilityService.instance ?: return needService
        svc.recents()
        handler.postDelayed({
            svc.clickAnyText(listOf("Clear all", "Close all", "Clean up", "Clean all"))
            handler.postDelayed({ svc.goHome() }, 900)
        }, 1300)
        return "Closing all recent apps."
    }

    // Opens the app's info page in Settings and presses "Force stop" and then confirms
    private fun forceStop(pkg: String) {
        val svc = NovaAccessibilityService.instance ?: return
        if (pkg == "com.android.settings") { svc.goHome(); return }
        ctx.startActivity(newTask(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$pkg"))))
        handler.postDelayed({
            svc.clickExact(listOf("Force stop", "Force close"))
            handler.postDelayed({
                svc.clickExact(listOf("OK", "Force stop", "Yes", "Confirm"))
                handler.postDelayed({ svc.goHome() }, 900)
            }, 900)
        }, 1400)
    }

    // ---------- Scrolling and swiping (real gestures) ----------

    fun scroll(down: Boolean, times: Int = 1): String {
        val svc = NovaAccessibilityService.instance ?: return needService
        for (i in 0 until times) {
            handler.postDelayed({ svc.scrollPage(down) }, i * 600L)
        }
        return if (down) "Scrolling down." else "Scrolling up."
    }

    fun swipeSide(left: Boolean): String {
        val svc = NovaAccessibilityService.instance ?: return needService
        handler.post { if (left) svc.swipeLeft() else svc.swipeRight() }
        return "Okay."
    }
    // ---------- Reading the screen (also helps me fix wrong button names) ----------

    fun readScreen(): String {
        val svc = NovaAccessibilityService.instance ?: return needService
        val texts = svc.screenTexts(30)
        android.util.Log.i("NovaScreen", texts.joinToString(" | "))
        if (texts.isEmpty()) return "I can't see any text on this screen."
        return "I can see: " + texts.take(15).joinToString(", ") + "."
    }

    // ---------- YouTube that really plays ----------

    fun playYoutube(query: String): String = safe {
        val q = URLEncoder.encode(query, "UTF-8")
        val intent = Intent(Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/results?search_query=$q"))
        intent.setPackage("com.google.android.youtube")
        try {
            ctx.startActivity(newTask(intent))
        } catch (e: Exception) {
            intent.setPackage(null)
            ctx.startActivity(newTask(intent))
        }
        handler.postDelayed({ tryClickVideo(0) }, 3500)
        "Playing $query."
    }

    private fun tryClickVideo(attempt: Int) {
        val svc = NovaAccessibilityService.instance ?: return
        if (svc.clickFirstVideo()) return
        if (attempt < 4) {
            handler.postDelayed({ tryClickVideo(attempt + 1) }, 2000)
        } else {
            svc.tapScreen(0.5f, 0.32f)   // last try: tap where the first video usually is
        }
    }

    // ---------- Contacts, calls, WhatsApp ----------

    private fun findContact(name: String): Pair<String, String>? {
        val granted = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        val cursor = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"),
            null
        )
        cursor?.use {
            if (it.moveToFirst()) return Pair(it.getString(0), it.getString(1))
        }
        return null
    }

    private fun contactsAllowed() = ContextCompat.checkSelfPermission(
        ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun callContact(name: String): String = safe {
        if (!contactsAllowed()) return@safe "Please allow the contacts permission for Nova."
        val (display, number) = findContact(name)
            ?: return@safe "I couldn't find $name in your contacts."
        val canCall = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val action = if (AUTO_CALL && canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        ctx.startActivity(newTask(Intent(action, Uri.parse("tel:" + Uri.encode(number)))))
        if (action == Intent.ACTION_CALL) "Calling $display." else "Dialer opened for $display."
    }

    fun whatsapp(name: String, message: String): String = safe {
        if (!contactsAllowed()) return@safe "Please allow the contacts permission for Nova."
        val (display, number) = findContact(name)
            ?: return@safe "I couldn't find $name in your contacts."
        val digits = number.filter { it.isDigit() }
        val full = when {
            digits.length == 10 -> "91$digits"                       // Indian number without code
            digits.length == 11 && digits.startsWith("0") -> "91" + digits.drop(1)
            else -> digits
        }
        val text = URLEncoder.encode(message, "UTF-8").replace("+", "%20")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$full?text=$text"))
        intent.setPackage("com.whatsapp")
        ctx.startActivity(newTask(intent))
        if (AUTO_SEND) {
            handler.postDelayed({ trySend(0) }, 3500)
            "Sending your message to $display."
        } else {
            "Message ready for $display. Say send it to send."
        }
    }

    private fun trySend(attempt: Int) {
        val svc = NovaAccessibilityService.instance ?: return
        if (svc.clickSend()) return
        if (attempt < 3) handler.postDelayed({ trySend(attempt + 1) }, 1500)
    }

    fun sendMessage(): String {
        val svc = NovaAccessibilityService.instance ?: return needService
        return if (svc.clickSend()) "Sent." else "I couldn't find the send button."
    }

    // ---------- Flashlight, volume, media ----------

    fun torch(on: Boolean): String = safe {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return@safe "I couldn't find a flashlight."
        cm.setTorchMode(id, on)
        if (on) "Flashlight on." else "Flashlight off."
    }

    fun volume(mode: String): String = safe {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (mode) {
            "up" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "down" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "max" -> am.setStreamVolume(AudioManager.STREAM_MUSIC,
                am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)
            "mute" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
        }
        "Okay."
    }

    fun media(keyCode: Int): String = safe {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        "Okay."
    }

    // ---------- Alarms, timers, reminders (they use the phone's Clock app) ----------

    fun setAlarm(hour: Int, minute: Int, label: String = ""): String = safe {
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        ctx.startActivity(newTask(i))
        val h12 = if (hour % 12 == 0) 12 else hour % 12
        val ap = if (hour < 12) "AM" else "PM"
        "Alarm set for $h12:${"%02d".format(minute)} $ap."
    }

    fun setTimer(seconds: Int, label: String = ""): String = safe {
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        ctx.startActivity(newTask(i))
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        val parts = mutableListOf<String>()
        if (h > 0) parts.add("$h hour" + if (h > 1) "s" else "")
        if (m > 0) parts.add("$m minute" + if (m > 1) "s" else "")
        if (s > 0) parts.add("$s second" + if (s > 1) "s" else "")
        "Timer set for ${parts.joinToString(" ")}."
    }

    fun showClock(timers: Boolean): String = safe {
        val action = if (timers) AlarmClock.ACTION_SHOW_TIMERS else AlarmClock.ACTION_SHOW_ALARMS
        ctx.startActivity(newTask(Intent(action)))
        if (timers) "Here are your timers." else "Here are your alarms."
    }

    // ---------- Control Center tiles (Wi-Fi, mobile data, hotspot, ...) ----------

    private fun tileClick(svc: NovaAccessibilityService, labels: List<String>): Boolean =
        svc.clickExact(labels) || svc.clickAnyText(labels)

    fun toggleTile(labels: List<String>, niceName: String): String {
        val svc = NovaAccessibilityService.instance ?: return needService
        svc.quickSettings()
        handler.postDelayed({
            if (tileClick(svc, labels)) {
                handler.postDelayed({ svc.goBack() }, 900)
            } else {
                // not on the first page of tiles: look at the next page
                svc.swipeLeft()
                handler.postDelayed({
                    tileClick(svc, labels)
                    handler.postDelayed({ svc.goBack() }, 900)
                }, 800)
            }
        }, 1300)
        return "Toggling $niceName."
    }
}