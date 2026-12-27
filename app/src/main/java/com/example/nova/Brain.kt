package com.example.nova

import android.view.KeyEvent
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class Brain(
    private val apiKey: String,
    private val actions: Actions,
    private val memory: Memory
) {

    // True when the last answer was a plain AI conversation reply.
    // Nova then keeps listening for a follow-up without the wake word.
    var lastWasAi = false
        private set

    // If this model name stops working, open aistudio.google.com and copy a current Flash model name
    private val model = "gemini-flash-lite-latest"

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(75, TimeUnit.SECONDS)
        .build()

    private val history = JSONArray()
    private var notFound: String? = null

    private val needService = "Please turn on the Nova accessibility service in Settings."

    // Commands the AI is never allowed to trigger by itself
    private val blockedForAi = Regex(
        "^(remember|note|save|forget|clear|delete|speak|talk|reply|answer)\\b|^(turn (on|off)|enable|disable) (the )?ai$"
    )
    // What you say -> (names the tile may show in the Control Center, spoken name)
    private val tiles = listOf(
        Triple("mobile data|cellular data|mobile network|data", listOf("Mobile data", "Cellular data", "Mobile network", "Data"), "mobile data"),
        Triple("hotspot|mobile hotspot|personal hotspot|tethering", listOf("Hotspot", "Mobile hotspot", "Personal hotspot", "Tethering"), "hotspot"),
        Triple("airplane mode|flight mode", listOf("Airplane mode", "Aeroplane mode", "Flight mode", "Airplane"), "airplane mode"),
        Triple("auto rotate|auto-rotate|autorotate|screen rotation|rotation", listOf("Auto-rotate", "Auto rotate", "Autorotate", "Rotation", "Portrait"), "auto rotate"),
        Triple("do not disturb|dnd", listOf("Do not disturb", "DND"), "do not disturb"),
        Triple("location|gps", listOf("Location", "GPS"), "location"),
        Triple("battery saver|power saving|power saver|low power mode", listOf("Battery saver", "Power saving", "Power saver", "Super power saving", "Low power"), "battery saver"),
        Triple("nfc", listOf("NFC"), "NFC"),
        Triple("dark mode|dark theme", listOf("Dark mode", "Dark theme", "Dark"), "dark mode"),
        Triple("night light|eye comfort|eye protection|blue light filter", listOf("Night light", "Eye comfort", "Eye protection"), "eye comfort"),
        Triple("silent mode|sound mode|silent", listOf("Silent", "Sound", "Mute", "Ring mode"), "silent mode"),
        Triple("screen recorder|screen recording", listOf("Screen recorder", "Screen record"), "screen recorder"),
        Triple("screenshot", listOf("Screenshot", "Screen shot"), "screenshot")
    )
    private val tileNames = tiles.joinToString("|") { it.first }

    private fun control(block: (NovaAccessibilityService) -> Boolean, ok: String): String {
        val s = NovaAccessibilityService.instance ?: return needService
        return if (block(s)) ok else "I couldn't do that."
    }

    private fun titleCase(s: String): String =
        s.trim().split(" ").joinToString(" ") { w -> w.replaceFirstChar { c -> c.uppercase() } }

    // ================= Main entry =================

    fun ask(userText: String): String {
        lastWasAi = false
        notFound = null
        val t = normalize(userText.lowercase(Locale.ROOT).trim().trimEnd('.', '?', '!', ','))

        tryRules(t)?.let { return it }

        if (!memory.aiEnabled)
            return notFound ?: "The AI is turned off. Say turn on AI to bring it back."

        val keyMissing = apiKey.isBlank() || apiKey.startsWith("PASTE")
        if (keyMissing) return notFound ?: "Sorry, I don't know that command yet."

        return askAi(userText.trim())
    }
    // Fixes common mishearings so the rules still match
    private fun normalize(s: String): String {
        var t = s
        val fixes = listOf(
            "you tube" to "youtube", "u tube" to "youtube",
            "what's app" to "whatsapp", "what’s app" to "whatsapp", "whats app" to "whatsapp",
            "blue tooth" to "bluetooth", "hot spot" to "hotspot",
            "air plane mode" to "airplane mode", "aeroplane mode" to "airplane mode",
            "flight mode" to "airplane mode",
            "insta gram" to "instagram", "face book" to "facebook", "g mail" to "gmail"
        )
        for ((wrong, right) in fixes) t = t.replace(wrong, right)
        return t
    }

    // ================= Fast offline rules =================
    // Returns the reply, or null if no rule matched (then the AI takes over).

    private fun tryRules(t: String): String? {

        // ---- Ending a conversation ----
        if (Regex("^(stop|bye|goodbye|good bye|that's all|that is all|no thanks|never mind|ok bye|okay bye)( nova)?$").matches(t))
            return "Okay, bye!"
        if (Regex("^(thanks|thank you|ok thanks|okay thanks|thanks nova|thank you nova)$").matches(t))
            return "You're welcome!"

        // ---- AI on / off ----
        if (Regex("^(turn off( the)? ai|disable( the)? ai|ai off|stop using ai|go offline)$").matches(t)) {
            memory.aiEnabled = false
            return "Okay, the AI is off. Phone commands still work."
        }
        if (Regex("^(turn on( the)? ai|enable( the)? ai|ai on|use ai)$").matches(t)) {
            memory.aiEnabled = true
            return "Okay, the AI is back on."
        }
        // ---- Language and voice speed ----
        if (Regex("^(speak|talk|reply|answer)( in)? tamil$|^(switch|change) (to )?tamil$|^tamil mode$").matches(t)) {
            memory.language = "ta"
            return "சரி, இனி தமிழில் பேசுகிறேன்."
        }
        if (Regex("^(speak|talk|reply|answer)( in)? english$|^(switch|change) (to )?english$|^english mode$").matches(t) ||
            t.contains("இங்கிலீஷ்") || t.contains("ஆங்கிலம்")) {
            memory.language = "en"
            return "Okay, I'll speak English."
        }
        if (Regex("^(speak|talk) (slower|more slowly|slow)$").matches(t)) {
            memory.speechRate = 0.8f
            return "Okay, I'll speak slower."
        }
        if (Regex("^(speak|talk) (faster|quicker|fast)$").matches(t)) {
            memory.speechRate = 1.25f
            return "Okay, I'll speak faster."
        }
        if (Regex("^(normal speed|(speak|talk) normally|(speak|talk) at normal speed)$").matches(t)) {
            memory.speechRate = 1.0f
            return "Back to normal speed."
        }

        // ---- Private memory ----
        Regex("^my name is (.+)$").find(t)?.let {
            val name = titleCase(it.groupValues[1])
            memory.add("The user's name is $name")
            return "Nice to meet you, $name!"
        }
        Regex("^(?:remember|note|save)(?: that)?\\s+(.+)$").find(t)?.let {
            memory.add(it.groupValues[1].trim())
            return "Okay, I'll remember that."
        }
        if (Regex("^(what do you (remember|know)( about me)?|read my notes|show my notes|what are my notes)$").matches(t)) {
            val notes = memory.notes()
            return if (notes.isEmpty()) "I don't remember anything yet."
            else "Here is what I remember. " + notes.joinToString(". ")
        }
        if (Regex("^(forget everything|forget all|clear (my )?(notes|memory)|delete (my )?(notes|memory))$").matches(t)) {
            memory.clear()
            return "Okay, I've forgotten everything."
        }

        // ---- Phone control ----
        if (Regex("^(lock( the)?( phone| screen)?|lock my phone)$").matches(t))
            return control({ it.lockScreen() }, "Locking.")
        if (Regex("^(go home|go to (the )?home( screen)?|home screen|home)$").matches(t))
            return control({ it.goHome() }, "Going home.")
        if (Regex("^(go back|back)$").matches(t))
            return control({ it.goBack() }, "Going back.")
        if (Regex("^(recent apps|recents|show (the )?(recent )?apps)$").matches(t))
            return control({ it.recents() }, "Showing recent apps.")
        if (Regex("^(open |show |pull down )?(the )?notifications?( panel| bar)?$").matches(t))
            return control({ it.notifications() }, "Opening notifications.")
        if (Regex("^(open |show )?(the )?quick settings$").matches(t))
            return control({ it.quickSettings() }, "Opening quick settings.")
        // ---- Scrolling and swiping (real swipe gestures, work in any app) ----
        if (Regex("^(scroll|go|swipe)( all the way)? (to )?(the )?(bottom|end)$|^scroll all the way down$").matches(t))
            return actions.scroll(true, 6)
        if (Regex("^(scroll|go|swipe)( all the way)? (to )?(the )?(top|start)$|^scroll all the way up$").matches(t))
            return actions.scroll(false, 6)
        Regex("^(scroll down|swipe up)\\b(.*)$").find(t)?.let {
            val more = Regex("a lot|more|lots|fast|further|twice|big").containsMatchIn(it.groupValues[2])
            return actions.scroll(true, if (more) 3 else 1)
        }
        Regex("^(scroll up|swipe down)\\b(.*)$").find(t)?.let {
            val more = Regex("a lot|more|lots|fast|further|twice|big").containsMatchIn(it.groupValues[2])
            return actions.scroll(false, if (more) 3 else 1)
        }
        if (Regex("^(swipe left|next page)$").matches(t)) return actions.swipeSide(true)
        if (Regex("^(swipe right|previous page)$").matches(t)) return actions.swipeSide(false)

        // ---- Control Center tiles (mobile data, hotspot, airplane mode, ...) ----
        Regex("^(?:turn|switch|toggle|enable|disable)(?: on| off)?(?: the| my)? ($tileNames)(?: on| off)?$|^($tileNames) (?:on|off)$").find(t)?.let {
            val said = it.groupValues[1].ifEmpty { it.groupValues[2] }
            val tile = tiles.first { tl -> Regex("^(?:${tl.first})$").matches(said) }
            return actions.toggleTile(tile.second, tile.third)
        }
        // ---- Confirm a WhatsApp message ----
        if (Regex("^(send|send it|send message|send the message)$").matches(t))
            return actions.sendMessage()

        // ---- Flashlight ----
        if (Regex("^((turn|switch)( the| my)? )?(flashlight|flash light|torch)( on| off)?$").matches(t) ||
            Regex("^(turn|switch) (on|off)( the| my)? (flashlight|flash light|torch)$").matches(t))
            return actions.torch(!t.contains("off"))

        // ---- Volume ----
        if (Regex("^(max(imum)? volume|full volume|volume (to )?max(imum)?|set volume to max(imum)?)$").matches(t))
            return actions.volume("max")
        if (Regex("^(volume up|(increase|raise|turn up)( the)? volume|turn it up|louder)$").matches(t))
            return actions.volume("up")
        if (Regex("^(volume down|(decrease|lower|reduce|turn down)( the)? volume|turn it down|quieter)$").matches(t))
            return actions.volume("down")
        if (Regex("^(mute|mute( the)?( phone| volume| sound))$").matches(t))
            return actions.volume("mute")

        // ---- Music and video controls ----
        if (Regex("^(pause|pause( the)?( music| video| song))$").matches(t))
            return actions.media(KeyEvent.KEYCODE_MEDIA_PAUSE)
        if (Regex("^(resume|continue|play|resume( the)?( music| video| song))$").matches(t))
            return actions.media(KeyEvent.KEYCODE_MEDIA_PLAY)
        if (Regex("^(next|next (song|video|track))$").matches(t))
            return actions.media(KeyEvent.KEYCODE_MEDIA_NEXT)
        if (Regex("^(previous|previous (song|video|track))$").matches(t))
            return actions.media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

        // ---- Wi-Fi and Bluetooth (toggle) ----
        if (Regex("^((turn|switch|toggle|enable|disable)( on| off)?( the| my)? )?(wifi|wi-fi|wi fi|wlan)( on| off)?$").matches(t))
            return actions.toggleTile(listOf("WLAN", "Wi-Fi", "Wi\u2011Fi", "Wifi", "Internet"), "Wi-Fi")
        if (Regex("^((turn|switch|toggle|enable|disable)( on| off)?( the| my)? )?(bluetooth|blue tooth)( on| off)?$").matches(t))
            return actions.toggleTile(listOf("Bluetooth"), "Bluetooth")

        // ---- WhatsApp ----
        Regex("^send (.+?) to (.+?)(?: on whatsapp)?$").find(t)?.let {
            return actions.whatsapp(it.groupValues[2].trim(), it.groupValues[1].trim())
        }
        Regex("^(?:whatsapp|message|text)\\s+(.+?)\\s+(?:saying|say|that says)\\s+(.+)$").find(t)?.let {
            return actions.whatsapp(it.groupValues[1].trim(), it.groupValues[2].trim())
        }
        // ---- News ----
        Regex("^(?:(?:what(?:'s| is| are| was| were)|tell me|give me|read(?: me)?|show me|any)\\s+)?(?:the\\s+)?(?:(?:today's|todays|today|yesterday's|yesterdays|yesterday|latest|top|breaking|recent|big)\\s+)*(?:(tamil nadu|tamilnadu|chennai|india|indian|world|international|sports?|cricket|football|business|technology|tech|entertainment|politics|political|science|health|cinema|movies?|kollywood|stock market|market)\\s+)?(?:news|headlines|highlights)(?:\\s+(?:in|from|about|on|for|of)\\s+(.+?))?(?:\\s+(?:today|yesterday|now|right now))?$").find(t)?.let {
            val topic = it.groupValues[1].ifEmpty { it.groupValues[2] }.ifEmpty { null }
            return News.report(topic, t.contains("yesterday"))
        }
        // ---- Weather ----
        Regex("^(?:set|change)(?: my)?(?: home)?(?: city| location) to (.+)$|^my city is (.+)$").find(t)?.let {
            val c = titleCase(it.groupValues[1].ifEmpty { it.groupValues[2] })
            memory.city = c
            return "Okay, your city is $c."
        }
        Regex("^(?:(?:what(?:'s| is)|how(?:'s| is)|tell me|give me|show me|check)\\s+)?(?:the\\s+)?(?:weather|forecast|temperature)(?:\\s+like)?(?:\\s+(?:today|now|right now|tomorrow))?(?:\\s+(?:in|at|for)\\s+(.+?))?(?:\\s+(?:today|now|right now|tomorrow))?$").find(t)?.let {
            val city = it.groupValues[1].ifEmpty { memory.city }
            return Weather.report(city, t.contains("tomorrow"))
        }
        Regex("^(?:will it|is it going to|is it|does it look like it will) rain(?:ing)?(?:\\s+(?:today|tomorrow|now))?(?:\\s+in\\s+(.+?))?(?:\\s+(?:today|tomorrow))?$").find(t)?.let {
            val city = it.groupValues[1].ifEmpty { memory.city }
            return Weather.report(city, t.contains("tomorrow"))
        }
        // ---- Alarms, timers, reminders ----
        Regex("^(?:set|create|add|make)(?: an?| the| my)? alarm(?: for| at)?\\s+(.+)$").find(t)?.let {
            val c = parseClock(it.groupValues[1]) ?: return "Sorry, what time should I set the alarm for?"
            return actions.setAlarm(c.first, c.second)
        }
        Regex("^(?:wake me(?: up)?|alarm)(?: for| at| by)\\s+(.+)$").find(t)?.let {
            val c = parseClock(it.groupValues[1]) ?: return "Sorry, what time should I wake you?"
            return actions.setAlarm(c.first, c.second)
        }
        Regex("^(?:set|start|create)(?: an?| the)? timer(?: for)?\\s+(.+)$|^timer(?: for)?\\s+(.+)$").find(t)?.let {
            val secs = parseDuration(it.groupValues[1].ifEmpty { it.groupValues[2] })
            if (secs <= 0) return "Sorry, how long should the timer be?"
            return actions.setTimer(secs)
        }
        Regex("^(?:set|start|create)(?: an?)? (.+?) timer$").find(t)?.let {
            val secs = parseDuration(it.groupValues[1])
            if (secs <= 0) return "Sorry, how long should the timer be?"
            return actions.setTimer(secs)
        }
        Regex("^remind me (?:in|after) (.+?) (?:to|that) (.+)$").find(t)?.let {
            val secs = parseDuration(it.groupValues[1])
            if (secs <= 0) return "Sorry, how long from now?"
            return actions.setTimer(secs, it.groupValues[2].trim()).replace("Timer", "Reminder")
        }
        Regex("^remind me (?:to|that) (.+?) (?:in|after) (.+)$").find(t)?.let {
            val secs = parseDuration(it.groupValues[2])
            if (secs <= 0) return "Sorry, how long from now?"
            return actions.setTimer(secs, it.groupValues[1].trim()).replace("Timer", "Reminder")
        }
        Regex("^remind me (?:at|on) (.+?) (?:to|that) (.+)$").find(t)?.let {
            val c = parseClock(it.groupValues[1]) ?: return "Sorry, what time should I remind you?"
            return actions.setAlarm(c.first, c.second, it.groupValues[2].trim()).replace("Alarm", "Reminder")
        }
        Regex("^remind me (?:to|that) (.+?) at (.+)$").find(t)?.let {
            val c = parseClock(it.groupValues[2]) ?: return "Sorry, what time should I remind you?"
            return actions.setAlarm(c.first, c.second, it.groupValues[1].trim()).replace("Alarm", "Reminder")
        }
        Regex("^(?:show|open|see)(?: my| the)? (alarms?|timers?)$").find(t)?.let {
            return actions.showClock(it.groupValues[1].startsWith("timer"))
        }

        // ---- Calls: by number or by contact name ----
        Regex("^(call|dial)\\s+(.+)$").find(t)?.let {
            val arg = it.groupValues[2].trim()
            if (arg.replace(" ", "").matches(Regex("[+\\d\\-]+"))) {
                actions.run("dial", JSONObject().put("number", arg.filter { c -> c.isDigit() || c == '+' }))
                return "Opening the dialer."
            }
            return actions.callContact(arg)
        }

        // ---- Tapping and typing ----
        Regex("^(click|tap|press)\\s+(on\\s+)?(.+)$").find(t)?.let {
            val target = it.groupValues[3]
            return control({ s -> s.clickText(target) }, "Tapped $target.")
        }
        Regex("^type\\s+(.+)$").find(t)?.let {
            val text = it.groupValues[1]
            return control({ s -> s.typeText(text) }, "Typed.")
        }
        // ---- Reading the screen ----
        if (Regex("^(read|what(?:'s| is) on)( the| my| this)? screen$|^what can you see$").matches(t))
            return actions.readScreen()
        // ---- Closing apps ----
        if (Regex("^(close|kill|quit|exit) (all|every)( the)?( open| recent| running| background)? apps?$|^(clear|close) (the )?(recent apps|recents|all apps)$|^clean (up )?(my )?(phone|memory|recent apps)$").matches(t))
            return actions.closeAllApps()
        if (Regex("^(close|kill|quit|exit)( this| the current| current)?( app| application| window)$|^close it$").matches(t))
            return actions.closeCurrentApp()
        Regex("^(?:close|kill|quit|exit|force stop|force close)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$").find(t)?.let {
            val r = actions.closeApp(it.groupValues[1])
            if (!r.startsWith("I couldn't find an app")) return r
            notFound = r
        }

        // ---- Apps (if no such app exists, the AI gets a chance) ----
        Regex("^(open|launch|start)\\s+(.+)$").find(t)?.let {
            val r = actions.run("open_app", JSONObject().put("app", it.groupValues[2]))
            if (!r.startsWith("No app found")) return r
            notFound = r
        }

        // ---- YouTube (plays the first video) ----
        Regex("^(play|youtube)\\s+(.+?)(\\s+on youtube)?$").find(t)?.let {
            return actions.playYoutube(it.groupValues[2].trim())
        }

        // ---- Web search ----
        Regex("^(search|google)( for)?\\s+(.+)$").find(t)?.let {
            val q = URLEncoder.encode(it.groupValues[3], "UTF-8")
            actions.run("open_url", JSONObject().put("url", "https://www.google.com/search?q=$q"))
            return "Searching."
        }

        // ---- Time, date, greetings ----
        if (Regex("^(what('s| is) the time( now| right now)?|what time is it( now| right now)?|tell me the time|current time|time please)$").matches(t))
            return "It is " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        if (Regex("^(what('s| is) (the )?(date|day)( today)?|what day is it( today)?|what('s| is) today's date|today's date|which day is it)$").matches(t))
            return "Today is " + SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date())
        if (Regex("^(hello|hi|hey)( nova| there)?$").matches(t))
            return "Hello! How can I help?"

        return null
    }
    // ================= Helpers for alarms and timers =================

    private val numberWords = listOf(
        "forty five" to "45", "forty-five" to "45", "twenty five" to "25", "twenty-five" to "25",
        "thirty five" to "35", "fifteen" to "15", "twenty" to "20", "thirty" to "30",
        "forty" to "40", "fifty" to "50", "twelve" to "12", "eleven" to "11", "ten" to "10",
        "nine" to "9", "eight" to "8", "seven" to "7", "six" to "6", "five" to "5",
        "four" to "4", "three" to "3", "two" to "2", "one" to "1"
    )

    // "six thirty" becomes "6 30" (only when the text has no digits yet)
    private fun digitize(s: String): String {
        if (s.any { it.isDigit() }) return s
        var r = s
        for ((w, d) in numberWords) r = r.replace(Regex("\\b$w\\b"), d)
        return r
    }

    // Returns hour (0-23) and minute, or null if no time was found
    private fun parseClock(raw: String): Pair<Int, Int>? {
        val s = digitize(raw.replace(Regex("\\b([ap])\\.\\s?m\\.?"), "$1m"))
        val m = Regex("(\\d{1,2})(?:[:. ](\\d{2}))?\\s*(am|pm)?").find(s) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        val ap = m.groupValues[3]
        if (ap.isEmpty() && h in 1..11 && Regex("evening|night|afternoon").containsMatchIn(s)) h += 12
        if (ap == "pm" && h < 12) h += 12
        if (ap == "am" && h == 12) h = 0
        if (h > 23 || min > 59) return null
        return Pair(h, min)
    }

    // Returns the length in seconds, or 0 if nothing was understood
    private fun parseDuration(raw: String): Int {
        val s = digitize(raw)
        var total = 0
        Regex("(\\d+)\\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)").findAll(s).forEach {
            val n = it.groupValues[1].toInt()
            val u = it.groupValues[2]
            total += when {
                u.startsWith("h") -> n * 3600
                u.startsWith("m") -> n * 60
                else -> n
            }
        }
        if (total == 0) {
            total = when {
                s.contains("an hour and a half") -> 5400
                s.contains("half an hour") || s.contains("half hour") -> 1800
                s.contains("an hour") -> 3600
                s.contains("a minute") -> 60
                else -> 0
            }
        }
        return total
    }

    // ================= AI brain (Gemini) =================

    private fun systemPrompt(): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale.getDefault()).format(Date())
        val notes = memory.notes()
        val memoryBlock = if (notes.isEmpty()) "" else
            "Things the user asked you to remember (use them naturally when relevant, and do not read them out unless asked):\n" +
                    notes.joinToString("\n") { "- $it" }
        return """
You are Nova, a warm, friendly voice assistant living on the user's Android phone. You talk like a thoughtful, kind person, not like a robot.
Your replies are spoken aloud, so: use plain sentences, no markdown, no bullet points, no emojis, no web addresses. Keep answers short, one to three sentences, unless the user asks you to explain something in detail.
The user's words come from speech recognition and may contain mistakes or wrong words, so work out what they most likely meant. Answer any question honestly. If you do not know something, or it needs live information you do not have, say so plainly.
Reply in the same language the user speaks. If the user speaks Tamil, reply in Tamil script. The phone commands inside "do" must always stay in the English forms listed below.
Current language mode: ${'$'}{if (memory.language == "ta") "Tamil" else "English"}. In Tamil mode, always reply in Tamil script. the user speaks.
You can also control the phone. When the user wants something done, put the commands in "do", in order. Use only these command forms:
open <app name> | search <text> | play <song or video> | call <contact name or number> | send <message> to <contact name> | flashlight on | flashlight off | volume up | volume down | max volume | mute | pause | resume | next song | previous song | turn on wifi | turn on bluetooth | go home | go back | recent apps | open notifications | quick settings | scroll down | scroll up | tap <text on screen> | type <text> | lock the phone | set alarm <time> | set timer <duration> | remind me in <duration> to <task> || remind me at <time> to <task> | close <app name> | close all apps | close this app | turn on or off <mobile data | hotspot | airplane mode | auto rotate | do not disturb | location | battery saver>
Respond ONLY with JSON in this exact shape: {"say": "what you say out loud", "do": ["command 1", "command 2"]}
Use an empty "do" list when no phone action is needed. Never invent other commands.
Current date and time: $now
$memoryBlock
""".trimIndent()
    }

    private fun turn(role: String, text: String): JSONObject =
        JSONObject().put("role", role)
            .put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun trimHistory() {
        while (history.length() > 12) {
            history.remove(0)
            history.remove(0)
        }
    }

    private fun callGemini(): JSONObject {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", systemPrompt()))))
            .put("contents", history)
            .put("generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("temperature", 0.7))

        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(req).execute().use { return JSONObject(it.body!!.string()) }
    }

    private fun askAi(text: String): String {
        history.put(turn("user", text))
        trimHistory()

        val resp = try {
            callGemini()
        } catch (e: Exception) {
            history.remove(history.length() - 1)
            android.util.Log.e("NovaBrain", "Gemini call failed", e)
            return "Network problem: ${e.javaClass.simpleName}."
        }

        val err = resp.optJSONObject("error")
        if (err != null) {
            history.remove(history.length() - 1)
            return when (err.optInt("code")) {
                429 -> "I'm a bit busy right now. Please ask me again in a minute."
                400, 401, 403 -> "There is a problem with my AI key."
                404 -> "My AI model name is not valid. Please check it in the code."
                else -> "I couldn't think of an answer just now."
            }
        }

        val raw = resp.optJSONArray("candidates")
            ?.optJSONObject(0)?.optJSONObject("content")
            ?.optJSONArray("parts")?.optJSONObject(0)
            ?.optString("text") ?: ""
        if (raw.isBlank()) {
            history.remove(history.length() - 1)
            return "I don't have an answer for that."
        }

        history.put(turn("model", raw))
        trimHistory()

        var say = raw
        var commands = emptyList<String>()
        try {
            val clean = raw.trim()
                .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val o = JSONObject(clean)
            say = o.optString("say", "")
            val arr = o.optJSONArray("do")
            if (arr != null) commands = (0 until arr.length()).map { arr.getString(it) }
        } catch (e: Exception) {
            // not JSON: just speak the text as it is
        }

        // Run the phone commands the AI asked for.
        // Never "send" (needs your own confirmation) and never memory or AI-switch commands.
        var lastResult = ""
        for ((i, c) in commands.withIndex()) {
            val cmd = c.lowercase(Locale.ROOT).trim()
            if (Regex("^send( it| message| the message)?$").matches(cmd)) continue
            if (blockedForAi.containsMatchIn(cmd)) continue
            if (i > 0) Thread.sleep(3000)
            lastResult = tryRules(cmd) ?: notFound ?: ""
        }

        // Only plain chat keeps the microphone open for a follow-up
        lastWasAi = commands.isEmpty()
        return say.ifBlank { lastResult.ifBlank { "Done." } }
    }
}