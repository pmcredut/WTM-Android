




package org.wtm.monitor

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.MotionEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import org.json.JSONArray
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.common.model.DownloadConditions
import android.util.Xml
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {

    private val worker = Executors.newSingleThreadExecutor()

    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var score: TextView
    private lateinit var scoreNote: TextView
    private lateinit var feed: LinearLayout
    private lateinit var refreshButton: Button
    private lateinit var mapView: MapView

    private var allEvents = mutableListOf<Event>()
    private var selectedRegion = "Весь мир"

    private val cachePrefs by lazy {
        getSharedPreferences("wtm_cache", MODE_PRIVATE)
    }

    private var nextGdeltAttemptAt = 0L
    private var gdeltBackoffMs = 5 * 60 * 1000L

    private val bg = Color.rgb(9, 15, 26)
    private val panelColor = Color.rgb(19, 29, 45)
    private val accent = Color.rgb(92, 160, 230)
    private val muted = Color.rgb(153, 170, 192)

    data class Event(
        val title: String,
        val url: String,
        val source: String,
        val date: String,
        val region: String,
        val tone: Int,
        val translatedTitle: String? = null
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = bg
        window.navigationBarColor = bg

        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }

        MapLibre.getInstance(this)
        buildUi(savedInstanceState)
        loadSavedState()

        if (allEvents.isNotEmpty()) {
            updateScore()
            status.text = "Сохранённые новости: ${allEvents.size}"
            renderEvents()
        }

        refresh()
    }

    private fun buildUi(savedInstanceState: Bundle?) {

        val page = ScrollView(this).apply {
            setBackgroundColor(bg)
            clipToPadding = false
        }

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }

        page.addView(root)
        setContentView(page)

        if (android.os.Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars()
                )
                view.setPadding(0, bars.top, 0, bars.bottom)
                insets
            }
        }

        root.addView(text("WTM", 25, Color.WHITE, true))

        root.addView(
            text("WORLD TENSION MONITOR", 10, accent, true).apply {
                setPadding(0, dp(3), 0, dp(8))
            }
        )

        root.addView(
            text("Мировая обстановка", 23, Color.WHITE, true).apply {
                setPadding(0, dp(12), 0, dp(4))
            }
        )

        root.addView(
            text(
                "Мониторинг открытых международных публикаций",
                13, muted, false
            )
        )

        // WORLD MAP
        val mapContainer = FrameLayout(this).apply {
            background = rounded(Color.rgb(15, 28, 44), dp(18))
            clipToOutline = true
        }

        root.addView(
            mapContainer,
            LinearLayout.LayoutParams(-1, dp(230)).apply {
                topMargin = dp(20)
            }
        )

        mapView = MapView(this)

        mapContainer.addView(
            mapView,
            FrameLayout.LayoutParams(-1, -1)
        )

        mapView.onCreate(savedInstanceState)

        mapView.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_MOVE ->
                    view.parent.requestDisallowInterceptTouchEvent(true)

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL ->
                    view.parent.requestDisallowInterceptTouchEvent(false)
            }
            false
        }

        mapView.getMapAsync { map ->
            map.setStyle("https://tiles.openfreemap.org/styles/liberty") {
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(20.0, 0.0))
                    .zoom(1.2)
                    .build()
            }
        }

        // WTI PANEL
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(panelColor, dp(16))
            setPadding(dp(16), dp(15), dp(16), dp(15))
        }

        root.addView(
            panel,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(15)
            }
        )

        panel.addView(text("ИНДИКАТОР WTM", 11, accent, true))

        score = text("—", 38, Color.WHITE, true)
        panel.addView(score)

        scoreNote = text("Ожидает загрузки публикаций", 12, muted, false)
        panel.addView(scoreNote)

        panel.addView(
            text(
                "Экспериментальный показатель новостного фона. Не является прогнозом войны.",
                10, muted, false
            ).apply {
                setPadding(0, dp(10), 0, 0)
            }
        )

        // REFRESH
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        root.addView(
            controls,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(17)
            }
        )

        refreshButton = Button(this).apply {
            text = "Обновить"
            isAllCaps = false
            setOnClickListener { refresh() }
        }

        controls.addView(refreshButton)

        status = text("Подключение…", 11, muted, false)

        controls.addView(
            status,
            LinearLayout.LayoutParams(-2, -2).apply {
                leftMargin = dp(10)
            }
        )

        // REGIONS
        root.addView(
            text("Регионы", 18, Color.WHITE, true).apply {
                setPadding(0, dp(22), 0, dp(10))
            }
        )

        val regions = listOf(
            "Весь мир",
            "Европа",
            "Ближний Восток",
            "Азия",
            "Америка",
            "Африка"
        )

        val regionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        root.addView(regionRow)

        regions.forEach { region ->
            val button = Button(this).apply {
                text = region
                textSize = 10f
                isAllCaps = false
                setPadding(dp(6), 0, dp(6), 0)

                setOnClickListener {
                    selectedRegion = region
                    renderEvents()
                }
            }

            regionRow.addView(
                button,
                LinearLayout.LayoutParams(-2, dp(42)).apply {
                    rightMargin = dp(4)
                }
            )
        }

        // EVENTS
        root.addView(
            text("Последние события", 18, Color.WHITE, true).apply {
                setPadding(0, dp(22), 0, dp(12))
            }
        )

        feed = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        root.addView(feed)

        root.addView(
            text(
                "Источник: GDELT. Заголовки и ссылки принадлежат издателям. Данные могут быть неполными.",
                10, muted, false
            ).apply {
                setPadding(0, dp(20), 0, dp(15))
            }
        )

        // BOTTOM NAVIGATION
        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(panelColor, dp(15))
            setPadding(dp(5), dp(5), dp(5), dp(5))
        }

        root.addView(
            navigation,
            LinearLayout.LayoutParams(-1, dp(55)).apply {
                topMargin = dp(15)
            }
        )

        listOf("Обзор", "Аналитика", "События", "Настройки")
            .forEach { name ->
                val item = TextView(this).apply {
                    text = name
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(
                        if (name == "Обзор") accent else muted
                    )
                }

                navigation.addView(
                    item,
                    LinearLayout.LayoutParams(0, -1, 1f)
                )
            }
    }

    private fun updateScore() {
        val tensionWords = allEvents.count { it.tone > 0 }
        val ratio = if (allEvents.isEmpty()) 0
            else tensionWords * 100 / allEvents.size

        score.text = "$ratio / 100"
        scoreNote.text =
            "Доля публикаций с ключевыми словами о кризисах и безопасности"
    }

    private fun saveEvents(items: List<Event>) {
        val arr = JSONArray()

        items.forEach { event ->
            arr.put(JSONObject().apply {
                put("title", event.title)
                put("url", event.url)
                put("source", event.source)
                put("date", event.date)
                put("region", event.region)
                put("tone", event.tone)
                put("translatedTitle", event.translatedTitle ?: "")
            })
        }

        cachePrefs.edit().putString("events", arr.toString()).apply()
    }

    private fun loadSavedState() {
        nextGdeltAttemptAt =
            cachePrefs.getLong("next_attempt", 0L)
        gdeltBackoffMs =
            cachePrefs.getLong("backoff", 5 * 60 * 1000L)

        try {
            val arr = JSONArray(
                cachePrefs.getString("events", "[]")
            )

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue

                allEvents.add(
                    Event(
                        obj.optString("title"),
                        obj.optString("url"),
                        obj.optString("source"),
                        obj.optString("date"),
                        obj.optString("region"),
                        obj.optInt("tone"),
                        obj.optString("translatedTitle").takeIf { it.isNotBlank() }
                    )
                )
            }
        } catch (_: Exception) {
            allEvents.clear()
        }
    }

    // On-device English -> Russian translation. If the model is unavailable,
    // original headlines remain visible and the app continues normally.
    private fun translateEvents(items: List<Event>): List<Event> {
        if (items.isEmpty()) return items

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.RUSSIAN)
            .build()
        val translator = Translation.getClient(options)

        return try {
            val conditions = DownloadConditions.Builder()
                .requireWifi()
                .build()

            Tasks.await(
                translator.downloadModelIfNeeded(conditions),
                90,
                TimeUnit.SECONDS
            )

            items.mapIndexed { index, event ->
                if (index >= 35 || !event.translatedTitle.isNullOrBlank()) {
                    event
                } else {
                    try {
                        val translated = Tasks.await(
                            translator.translate(event.title),
                            30,
                            TimeUnit.SECONDS
                        ).trim()
                        if (translated.isNotBlank() && translated != event.title) {
                            event.copy(translatedTitle = translated)
                        } else {
                            event
                        }
                    } catch (_: Exception) {
                        event
                    }
                }
            }
        } catch (_: Exception) {
            items
        } finally {
            translator.close()
        }
    }

    private fun refresh() {
        refreshButton.isEnabled = false
        status.text = "Загружаю новости…"

        worker.execute {
            val combined = mutableListOf<Event>()
            val errors = mutableListOf<String>()
            var gdeltUpdated = false
            var unUpdated = false

            // GDELT: respect its own persisted cooldown; RSS remains independent.
            val waitMs = nextGdeltAttemptAt - System.currentTimeMillis()
            if (waitMs <= 0L) {
                try {
                    combined.addAll(fetchGdeltEvents())
                    gdeltUpdated = true
                    nextGdeltAttemptAt = 0L
                    gdeltBackoffMs = 5 * 60 * 1000L
                    cachePrefs.edit()
                        .putLong("next_attempt", 0L)
                        .putLong("backoff", gdeltBackoffMs)
                        .apply()
                } catch (e: Exception) {
                    errors.add("GDELT: ${e.message ?: "ошибка"}")
                }
            } else {
                val minutes = (waitMs + 59999L) / 60000L
                errors.add("GDELT: пауза ещё примерно $minutes мин.")
            }

            // UN News RSS is a separate source and is attempted even when GDELT is limited.
            try {
                combined.addAll(fetchUnNewsRss())
                unUpdated = true
            } catch (e: Exception) {
                errors.add("UN News: ${e.message ?: "ошибка"}")
            }

            val merged = if (combined.isNotEmpty()) {
                val seen = HashSet<String>()
                combined.filter { event ->
                    val key = if (event.url.isNotBlank()) {
                        event.url.trim().lowercase(Locale.ROOT)
                    } else {
                        event.title.trim().lowercase(Locale.ROOT)
                    }
                    key.isNotBlank() && seen.add(key)
                }
            } else {
                allEvents
            }

            // Translate new and cached headlines once; retain the originals.
            val translatedEvents = translateEvents(merged)
            if (translatedEvents.isNotEmpty()) {
                saveEvents(translatedEvents)
            }

            runOnUiThread {
                if (translatedEvents.isNotEmpty()) {
                    allEvents = translatedEvents.toMutableList()
                    updateScore()
                    val translatedCount = allEvents.count {
                        !it.translatedTitle.isNullOrBlank()
                    }
                    val sourceStatus = buildList {
                        if (gdeltUpdated) add("GDELT")
                        if (unUpdated) add("UN News")
                    }.joinToString(" + ").ifBlank { "Кэш" }
                    status.text = "$sourceStatus • ${allEvents.size} публикаций • перевод: $translatedCount"
                    renderEvents()
                } else {
                    status.text = if (errors.isEmpty()) "Новых публикаций нет" else errors.joinToString("; ")
                    if (allEvents.isEmpty()) {
                        feed.removeAllViews()
                        feed.addView(text("Пока нет данных.\\n${errors.joinToString("; ")}", 13, muted, false))
                    }
                }
                refreshButton.isEnabled = true
            }
        }
    }

    private fun fetchGdeltEvents(): List<Event> {
        val query = URLEncoder.encode(
            "(geopolitical OR diplomacy OR sanctions OR conflict OR security OR election)",
            "UTF-8"
        )
        val endpoint = "https://api.gdeltproject.org/api/v2/doc/doc?" +
            "query=$query&mode=ArtList&maxrecords=50&format=json&sort=HybridRel"
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "WTM-Android/0.1")

        val responseCode = conn.responseCode
        val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
        val retryAfter = conn.getHeaderField("Retry-After")
        conn.disconnect()

        if (responseCode == 429) {
            val retrySeconds = retryAfter?.trim()?.toLongOrNull()
            val delay = if (retrySeconds != null) retrySeconds * 1000L else gdeltBackoffMs
            nextGdeltAttemptAt = System.currentTimeMillis() + delay.coerceAtLeast(60000L)
            gdeltBackoffMs = (gdeltBackoffMs * 2).coerceAtMost(60 * 60 * 1000L)
            cachePrefs.edit()
                .putLong("next_attempt", nextGdeltAttemptAt)
                .putLong("backoff", gdeltBackoffMs)
                .apply()
            throw Exception("HTTP 429")
        }
        if (responseCode !in 200..299) throw Exception("HTTP $responseCode")

        val arr = JSONObject(body).optJSONArray("articles")
            ?: throw Exception("нет списка публикаций")
        val items = mutableListOf<Event>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title").trim()
            if (title.isBlank()) continue
            val dateRaw = obj.optString("seendate", "")
            items.add(
                Event(
                    title,
                    obj.optString("url"),
                    obj.optString("domain", "GDELT"),
                    if (dateRaw.length >= 8) dateRaw.take(8) else "Недавно",
                    classifyRegion(title + " " + obj.optString("sourcecountry")),
                    classifyTone(title)
                )
            )
        }
        return items
    }

    private fun fetchUnNewsRss(): List<Event> {
        val url = URL("https://news.un.org/feed/subscribe/en/news/all/rss.xml")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "WTM-Android/0.1")

        if (conn.responseCode !in 200..299) {
            val code = conn.responseCode
            conn.disconnect()
            throw Exception("HTTP $code")
        }

        val parser = Xml.newPullParser()
        parser.setInput(conn.inputStream, "UTF-8")
        val items = mutableListOf<Event>()
        var inItem = false
        var title = ""
        var link = ""
        var pubDate = ""
        var event = parser.eventType

        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            when (event) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase(Locale.ROOT)) {
                        "item" -> {
                            inItem = true
                            title = ""
                            link = ""
                            pubDate = ""
                        }
                        "title" -> if (inItem) title = parser.nextText().trim()
                        "link" -> if (inItem) link = parser.nextText().trim()
                        "pubdate" -> if (inItem) pubDate = parser.nextText().trim()
                    }
                }
                org.xmlpull.v1.XmlPullParser.END_TAG -> {
                    if (parser.name.equals("item", ignoreCase = true) && inItem) {
                        if (title.isNotBlank()) {
                            val date = pubDate.take(16).ifBlank { "Недавно" }
                            items.add(
                                Event(
                                    title,
                                    link,
                                    "UN News",
                                    date,
                                    classifyRegion(title),
                                    classifyTone(title)
                                )
                            )
                        }
                        inItem = false
                    }
                }
            }
            event = parser.next()
        }
        conn.disconnect()
        return items
    }

    private fun renderEvents() {
        feed.removeAllViews()

        val shown =
            if (selectedRegion == "Весь мир") allEvents
            else allEvents.filter { it.region == selectedRegion }

        if (shown.isEmpty()) {
            feed.addView(
                text("Для этого региона публикаций пока нет.", 13, muted, false)
            )
            return
        }

        shown.take(35).forEach { event ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(13), dp(14), dp(13))
                background = rounded(panelColor, dp(13))

                setOnClickListener {
                    if (event.url.startsWith("https://")) {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(event.url))
                        )
                    }
                }
            }

            feed.addView(
                card,
                LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(9)
                }
            )

            card.addView(
                text(
                    "${event.region.uppercase(Locale.getDefault())} • ${event.date} • ${event.source}",
                    10, accent, true
                )
            )

            card.addView(
                text(event.translatedTitle ?: event.title, 14, Color.WHITE, true).apply {
                    setPadding(0, dp(7), 0, 0)
                }
            )

            if (!event.translatedTitle.isNullOrBlank()) {
                card.addView(
                    text("Оригинал: ${event.title}", 11, muted, false).apply {
                        setPadding(0, dp(6), 0, 0)
                    }
                )
            }

            card.addView(
                text("Открыть публикацию ↗", 11, accent, false).apply {
                    setPadding(0, dp(8), 0, 0)
                }
            )
        }
    }

    private fun classifyRegion(s: String): String {
        val t = s.lowercase(Locale.ROOT)

        return when {
            listOf(
                "europe", "ukraine", "russia", "germany",
                "france", "poland", "nato", "eu "
            ).any { it in t } -> "Европа"

            listOf(
                "iran", "israel", "gaza", "syria",
                "iraq", "yemen", "lebanon", "middle east"
            ).any { it in t } -> "Ближний Восток"

            listOf(
                "china", "taiwan", "japan", "korea",
                "india", "pakistan", "asia"
            ).any { it in t } -> "Азия"

            listOf(
                "united states", "america", "canada",
                "mexico", "brazil", "venezuela"
            ).any { it in t } -> "Америка"

            listOf(
                "africa", "sudan", "somalia",
                "ethiopia", "nigeria", "congo"
            ).any { it in t } -> "Африка"

            else -> "Весь мир"
        }
    }

    private fun classifyTone(s: String): Int {
        val t = s.lowercase(Locale.ROOT)

        return if (
            listOf(
                "war", "attack", "strike", "missile",
                "clash", "sanction", "crisis", "threat",
                "military", "conflict", "violence"
            ).any { it in t }
        ) 1 else 0
    }

    private fun text(
        value: String,
        size: Int,
        color: Int,
        bold: Boolean
    ): TextView {
        return TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)

            if (bold) {
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
            }
        }
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onStart() {
        super.onStart()
        if (::mapView.isInitialized) mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        if (::mapView.isInitialized) mapView.onResume()
    }

    override fun onPause() {
        if (::mapView.isInitialized) mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        if (::mapView.isInitialized) mapView.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (::mapView.isInitialized) mapView.onLowMemory()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::mapView.isInitialized) {
            mapView.onSaveInstanceState(outState)
        }
    }

    override fun onDestroy() {
        if (::mapView.isInitialized) mapView.onDestroy()
        worker.shutdownNow()
        super.onDestroy()
    }
}
