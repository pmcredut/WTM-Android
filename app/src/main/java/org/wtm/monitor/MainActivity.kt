package org.wtm.monitor

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var score: TextView
    private lateinit var scoreNote: TextView
    private lateinit var feed: LinearLayout
    private lateinit var refreshButton: Button
    private var allEvents = mutableListOf<Event>()
    private var selectedRegion = "Весь мир"

    data class Event(val title: String, val url: String, val source: String, val date: String, val region: String, val tone: Int)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(10, 15, 25)
        window.navigationBarColor = Color.rgb(10, 15, 25)
        buildUi()
        refresh()
    }

    private fun buildUi() {
        val page = ScrollView(this).apply { setBackgroundColor(Color.rgb(10, 15, 25)) }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(20), dp(18), dp(28)) }
        page.addView(root)
        setContentView(page)

        val brand = text("WTM  /  WORLD TENSION MONITOR", 12, Color.rgb(121, 160, 207), true)
        root.addView(brand)
        root.addView(text("Мировая обстановка", 27, Color.WHITE, true).apply { setPadding(0, dp(9), 0, dp(5)) })
        root.addView(text("Открытые новости и международные события", 14, Color.rgb(164, 176, 195), false))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(15), dp(16), dp(15));
            background = rounded(Color.rgb(20, 29, 44), dp(16))
        }
        val panelParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) }
        root.addView(panel, panelParams)
        panel.addView(text("ИНДИКАТОР WTM", 11, Color.rgb(121, 160, 207), true))
        score = text("—", 38, Color.WHITE, true).apply { setPadding(0, dp(6), 0, 0) }
        panel.addView(score)
        scoreNote = text("Ожидает загрузки открытых новостей", 13, Color.rgb(164, 176, 195), false)
        panel.addView(scoreNote)
        panel.addView(text("Экспериментальная сводка новостного фона, не прогноз и не оценка вероятности войны.", 11, Color.rgb(137, 149, 168), false).apply { setPadding(0, dp(12), 0, 0) })

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        root.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        refreshButton = Button(this).apply { text = "Обновить"; setOnClickListener { refresh() } }
        controls.addView(refreshButton, LinearLayout.LayoutParams(-2, dp(48)))
        status = text("Подключение…", 12, Color.rgb(164, 176, 195), false).apply { setPadding(dp(12), 0, 0, 0) }
        controls.addView(status)

        root.addView(text("Регионы", 18, Color.WHITE, true).apply { setPadding(0, dp(22), 0, dp(10)) })
        val regions = listOf("Весь мир", "Европа", "Ближний Восток", "Азия", "Америка", "Африка")
        val regionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(4)) }
        root.addView(regionRow)
        regions.forEach { region ->
            val b = Button(this).apply {
                text = region; textSize = 10f; isAllCaps = false
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener { selectedRegion = region; renderEvents() }
            }
            regionRow.addView(b, LinearLayout.LayoutParams(-2, dp(42)).apply { rightMargin = dp(5) })
        }

        root.addView(text("Последние события", 18, Color.WHITE, true).apply { setPadding(0, dp(18), 0, dp(10)) })
        feed = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(feed)
        root.addView(text("Источники: GDELT — агрегатор открытых публикаций. Заголовки и ссылки принадлежат издателям. Материалы могут быть неполными или ошибочными.", 11, Color.rgb(125, 139, 158), false).apply { setPadding(0, dp(22), 0, 0) })
    }

    private fun refresh() {
        refreshButton.isEnabled = false
        status.text = "Загружаю новости…"
        worker.execute {
            try {
                val query = URLEncoder.encode("(geopolitical OR diplomacy OR sanctions OR conflict OR security OR election)", "UTF-8")
                val endpoint = "https://api.gdeltproject.org/api/v2/doc/doc?query=$query&mode=ArtList&maxrecords=50&format=json&sort=HybridRel"
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000; readTimeout = 20000; requestMethod = "GET"
                    setRequestProperty("User-Agent", "WTM-Android/0.1")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val arr = JSONObject(body).optJSONArray("articles") ?: throw Exception("Источник не вернул список публикаций")
                val items = mutableListOf<Event>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim()
                    if (title.isBlank()) continue
                    val domain = obj.optString("domain", "Источник")
                    val dateRaw = obj.optString("seendate", "")
                    val date = if (dateRaw.length >= 8) dateRaw.take(8) else "Недавно"
                    val region = classifyRegion(title + " " + obj.optString("sourcecountry"))
                    val tone = classifyTone(title)
                    items.add(Event(title, obj.optString("url"), domain, date, region, tone))
                }
                runOnUiThread {
                    allEvents = items
                    val tensionWords = items.count { it.tone > 0 }
                    val ratio = if (items.isEmpty()) 0 else (tensionWords * 100 / items.size)
                    score.text = "$ratio / 100"
                    scoreNote.text = "Доля публикаций с ключевыми словами о кризисах и безопасности в текущей выборке"
                    status.text = "Обновлено: ${items.size} публикаций"
                    renderEvents()
                    refreshButton.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Не удалось загрузить. Проверь интернет и повтори."
                    if (allEvents.isEmpty()) feed.addView(text("Пока нет данных. Нажми «Обновить», когда появится подключение.\n\n${e.message ?: "Ошибка сети"}", 14, Color.rgb(190, 199, 212), false))
                    refreshButton.isEnabled = true
                }
            }
        }
    }

    private fun renderEvents() {
        feed.removeAllViews()
        val shown = if (selectedRegion == "Весь мир") allEvents else allEvents.filter { it.region == selectedRegion }
        if (shown.isEmpty()) {
            feed.addView(text("Для этого региона пока нет публикаций в текущей выборке.", 14, Color.rgb(164, 176, 195), false))
            return
        }
        shown.take(35).forEach { event ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(13), dp(14), dp(13))
                background = rounded(Color.rgb(20, 29, 44), dp(13))
                setOnClickListener { if (event.url.startsWith("https://")) startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(event.url))) }
            }
            feed.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
            card.addView(text("${event.region.uppercase(Locale.getDefault())}  •  ${event.date}  •  ${event.source}", 10, Color.rgb(121, 160, 207), true))
            card.addView(text(event.title, 15, Color.WHITE, true).apply { setPadding(0, dp(7), 0, 0) })
            card.addView(text("Открыть публикацию ↗", 11, Color.rgb(143, 169, 201), false).apply { setPadding(0, dp(8), 0, 0) })
        }
    }

    private fun classifyRegion(s: String): String {
        val t = s.lowercase(Locale.ROOT)
        return when {
            listOf("europe", "ukraine", "russia", "germany", "france", "poland", "nato", "eu ").any { it in t } -> "Европа"
            listOf("iran", "israel", "gaza", "syria", "iraq", "yemen", "lebanon", "middle east").any { it in t } -> "Ближний Восток"
            listOf("china", "taiwan", "japan", "korea", "india", "pakistan", "asia").any { it in t } -> "Азия"
            listOf("united states", "america", "canada", "mexico", "brazil", "venezuela").any { it in t } -> "Америка"
            listOf("africa", "sudan", "somalia", "ethiopia", "nigeria", "congo").any { it in t } -> "Африка"
            else -> "Весь мир"
        }
    }

    private fun classifyTone(s: String): Int {
        val t = s.lowercase(Locale.ROOT)
        return if (listOf("war", "attack", "strike", "missile", "clash", "sanction", "crisis", "threat", "military", "conflict", "violence").any { it in t }) 1 else 0
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean): TextView = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
}
