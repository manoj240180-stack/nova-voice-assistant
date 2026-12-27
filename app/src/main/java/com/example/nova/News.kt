package com.example.nova

import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

// Headlines from Google News (India edition). No API key needed.
object News {

    private const val EDITION = "hl=en-IN&gl=IN&ceid=IN:en"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    private val ordinals = listOf("First", "Second", "Third", "Fourth", "Fifth", "Sixth", "Seventh")

    private fun get(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Android) Nova")
            .build()
        client.newCall(req).execute().use { return it.body!!.string() }
    }

    // Reads the headline of each <item> in the RSS feed
    private fun parseTitles(xml: String, max: Int): List<String> {
        val titles = mutableListOf<String>()
        val p = android.util.Xml.newPullParser()
        p.setInput(StringReader(xml))
        var inItem = false
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT && titles.size < max) {
            if (event == XmlPullParser.START_TAG) {
                if (p.name == "item") inItem = true
                else if (inItem && p.name == "title") titles.add(p.nextText())
            } else if (event == XmlPullParser.END_TAG && p.name == "item") {
                inItem = false
            }
            event = p.next()
        }
        return titles
    }

    // Google adds " - Publisher name" at the end of each headline. Drop it for speaking.
    private fun clean(raw: String): String {
        var s = raw.trim().replace(Regex("\\s+"), " ")
        val i = s.lastIndexOf(" - ")
        if (i > 20) s = s.substring(0, i)
        if (!s.endsWith(".") && !s.endsWith("?") && !s.endsWith("!")) s += "."
        return s
    }

    private fun queryFor(topic: String?): String? {
        val t = topic?.lowercase(Locale.ROOT)?.trim() ?: return null
        return when (t) {
            "india", "indian" -> "india"
            "tamil nadu", "tamilnadu" -> "tamil nadu"
            "world", "international" -> "world news"
            "sport", "sports" -> "sports india"
            "tech", "technology" -> "technology"
            "business" -> "business india"
            "entertainment" -> "entertainment india"
            "politics", "political" -> "politics india"
            "health" -> "health india"
            "cinema", "movie", "movies", "kollywood" -> "tamil cinema"
            "stock market", "market" -> "stock market india"
            else -> t
        }
    }

    // Runs on a background thread (called from Brain)
    fun report(topic: String?, yesterday: Boolean, count: Int = 5): String {
        return try {
            val query = queryFor(topic)
            val url = if (!yesterday && (query == null || query == "india")) {
                "https://news.google.com/rss?$EDITION"
            } else {
                val q = query ?: "india"
                val range = if (yesterday) {
                    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                    val today = Calendar.getInstance()
                    val day = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
                    "after:${fmt.format(day.time)} before:${fmt.format(today.time)}"
                } else {
                    "when:1d"
                }
                "https://news.google.com/rss/search?q=" +
                        URLEncoder.encode("$q $range", "UTF-8") + "&$EDITION"
            }

            val titles = parseTitles(get(url), count).map { clean(it) }
            if (titles.isEmpty()) return "I couldn't find any headlines for that."

            val label = (query ?: "india").split(" ")
                .joinToString(" ") { w -> w.replaceFirstChar { c -> c.uppercase() } }
            val intro = if (yesterday) "Here are the headlines from yesterday for $label."
            else "Here are today's top headlines for $label."
            val body = titles.mapIndexed { i, t -> "${ordinals.getOrElse(i) { "Next" }}, $t" }
                .joinToString(" ")
            "$intro $body That is from Google News."
        } catch (e: Exception) {
            android.util.Log.e("NovaNews", "News failed", e)
            "I couldn't get the news right now."
        }
    }
}