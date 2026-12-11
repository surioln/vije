package ru.bik.widget

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalTime

data class Lesson(val date: LocalDate, val num: Int, val start: LocalTime, val end: LocalTime, val raw: String) {
    /** Полное название пары с преподавателем, но без аудитории. */
    val subject: String get() {
        return raw.replace(ROOM, "").replace(Regex("\\s+"), " ").trim()
    }
    /** Аудитория (если подгруппы в разных кабинетах – через « / »). */
    val room: String get() = ROOM.findAll(raw).joinToString(" / ") { it.groupValues[1] }

    companion object {
        private val ROOM = Regex("\\((\\d{1,4}[A-Za-zА-Яа-я]?|УСК)\\)?")
    }
}

object Sheets {
    fun parseCsv(s: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val sb = StringBuilder()
        var q = false
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (q) {
                if (ch == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') { sb.append('"'); i++ } else q = false
                } else sb.append(ch)
            } else when (ch) {
                '"' -> q = true
                ',' -> { row.add(sb.toString()); sb.setLength(0) }
                '\n' -> { row.add(sb.toString()); sb.setLength(0); rows.add(row); row = ArrayList() }
                '\r' -> {}
                else -> sb.append(ch)
            }
            i++
        }
        if (sb.isNotEmpty() || row.isNotEmpty()) { row.add(sb.toString()); rows.add(row) }
        return rows
    }

    private fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim().uppercase()

    private fun parseDate(s: String): LocalDate? = runCatching {
        Regex("(\\d{1,2})\\.(\\d{1,2})\\.(\\d{2,4})").find(s)?.let {
            val (d, m, y) = it.destructured
            return LocalDate.of(if (y.length == 2) 2000 + y.toInt() else y.toInt(), m.toInt(), d.toInt())
        }
        Regex("(\\d{4})-(\\d{2})-(\\d{2})").find(s)?.let {
            val (y, m, d) = it.destructured
            return LocalDate.of(y.toInt(), m.toInt(), d.toInt())
        }
        Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").find(s)?.let {
            val (m, d, y) = it.destructured
            return LocalDate.of(y.toInt(), m.toInt(), d.toInt())
        }
        null
    }.getOrNull()

    /** Пары одной группы из таблицы; null – если такой группы на листе нет. */
    fun extract(rows: List<List<String>>, group: String): List<Lesson>? {
        val g = norm(group)
        var col = -1
        for (r in rows.take(4)) {
            val i = r.indexOfFirst { norm(it) == g }
            if (i >= 0) { col = i; break }
        }
        if (col < 0) return null
        val time = Regex("(\\d{1,2}):(\\d{2})\\D+(\\d{1,2}):(\\d{2})")
        val out = ArrayList<Lesson>()
        var date: LocalDate? = null
        for (r in rows) {
            parseDate(r.getOrNull(0) ?: "")?.let { date = it }
            val d = date ?: continue
            val num = r.getOrNull(1)?.trim()?.toDoubleOrNull()?.toInt() ?: continue
            val m = time.find(r.getOrNull(2) ?: "") ?: continue
            val text = (r.getOrNull(col) ?: "").replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) continue
            out.add(Lesson(d, num,
                LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()),
                LocalTime.of(m.groupValues[3].toInt(), m.groupValues[4].toInt()), text))
        }
        return out
    }
}

object Repo {
    private const val SHEET_ID = "1P8A0N0ScaxJ0021YD0uFLIAeoRQJTUuaEF_Fb3Qr7Sg"   // таблица с сайта bincol.ru/raspisanie-zanyatij
    private val TABS = listOf("1 курс", "2 курс", "3 курс", "4 и 5 курс")
    const val DEFAULT_GROUP = "12 СДУ"

    private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)
    fun group(c: Context) = prefs(c).getString("group", DEFAULT_GROUP) ?: DEFAULT_GROUP
    fun status(c: Context) = prefs(c).getString("status", "Ещё не обновлялось (показана встроенная копия расписания)") ?: ""

    fun setGroup(c: Context, g: String) {
        prefs(c).edit().putString("group", g.trim()).remove("lessons").putLong("fetched", 0).apply()
    }

    private fun encode(l: List<Lesson>) =
        l.joinToString("\n") { "${it.date}|${it.num}|${it.start}|${it.end}|${it.raw.replace('|', ' ')}" }

    private fun decode(t: String): List<Lesson> = t.lines().mapNotNull {
        val p = it.split("|", limit = 5)
        if (p.size < 5) null else runCatching {
            Lesson(LocalDate.parse(p[0]), p[1].toInt(), LocalTime.parse(p[2]), LocalTime.parse(p[3]), p[4])
        }.getOrNull()
    }

    private fun load(c: Context): List<Lesson> {
        val cached = prefs(c).getString("lessons", null)
        val text = cached
            ?: if (group(c) == DEFAULT_GROUP) c.assets.open("snapshot.txt").bufferedReader().use { it.readText() } else ""
        return decode(text)
    }

    fun lessonsFor(c: Context, d: LocalDate): List<Lesson> = load(c).filter { it.date == d }.sortedBy { it.start }

    /** Загрузка из Google Таблицы. Вызывать только из фонового потока. */
    fun sync(c: Context, force: Boolean): Boolean {
        val p = prefs(c)
        if (!force && System.currentTimeMillis() - p.getLong("fetched", 0) < 30 * 60_000L) return false
        val g = group(c)
        var found: List<Lesson>? = null
        var err: Exception? = null
        for (tab in TABS) {
            try {
                val url = "https://docs.google.com/spreadsheets/d/$SHEET_ID/gviz/tq?tqx=out:csv&headers=0&sheet=" +
                    URLEncoder.encode(tab, "UTF-8")
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 7000
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                found = Sheets.extract(Sheets.parseCsv(text), g)
                if (found != null) break
            } catch (e: Exception) { err = e }
        }
        val e = p.edit()
        val ok = found != null && found.isNotEmpty()
        if (ok) {
            e.putString("lessons", encode(found!!)).putLong("fetched", System.currentTimeMillis())
            e.putString("status", "Обновлено ${java.time.LocalDateTime.now().toString().take(16).replace('T', ' ')}: " +
                "${found.size} пар, ${found.map { it.date }.distinct().size} дней")
        } else if (found != null) e.putString("status", "Группа «$g» найдена, но пар в таблице нет")
        else if (err != null) e.putString("status", "Нет доступа к таблице (${err.javaClass.simpleName}); показано последнее сохранённое")
        else e.putString("status", "Группа «$g» не найдена в таблице")
        e.apply()
        return ok
    }
}
