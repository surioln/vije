package ru.bik.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class ScheduleWidget : AppWidgetProvider() {
    override fun onReceive(c: Context, i: Intent) {
        super.onReceive(c, i)
        if (i.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) return
        refresh(c)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        refresh(context)
    }

    private fun refresh(c: Context) {
        val app = c.applicationContext
        val pr = goAsync()
        Thread {
            try {
                render(app)
                if (Repo.sync(app, false)) render(app)
            } catch (e: Exception) {
                Log.e("ScheduleWidget", "Widget refresh failed", e)
            } finally { pr.finish() }
        }.start()
    }

    companion object {
        private val SUBJ = intArrayOf(R.id.s1, R.id.s2, R.id.s3, R.id.s4, R.id.s5, R.id.s6)
        private val NUM = intArrayOf(R.id.n1, R.id.n2, R.id.n3, R.id.n4, R.id.n5, R.id.n6)
        private val ROOM = intArrayOf(R.id.r1, R.id.r2, R.id.r3, R.id.r4, R.id.r5, R.id.r6)
        private val ROWS = intArrayOf(R.id.rw1, R.id.rw2, R.id.rw3, R.id.rw4, R.id.rw5, R.id.rw6)

        private fun fmt(t: LocalTime) = "%02d:%02d".format(t.hour, t.minute)
        private fun plural(n: Int) = when {
            n % 100 in 11..14 -> "пар"
            n % 10 == 1 -> "пара"
            n % 10 in 2..4 -> "пары"
            else -> "пар"
        }

        fun render(c: Context) {
            val now = LocalDateTime.now()
            val t = now.toLocalTime()
            val today: LocalDate = now.toLocalDate()
            val lessons = Repo.lessonsFor(c, today)
            val rv = RemoteViews(c.packageName, R.layout.widget)
            rv.setOnClickPendingIntent(R.id.root,
                PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

            if (lessons.isEmpty()) {
                rv.setViewVisibility(R.id.content, View.VISIBLE)
                rv.setTextViewText(R.id.count, "Сегодня пар нет")
                rv.setTextViewText(R.id.range, "")
                rv.setTextViewText(R.id.label, "Расписание обновится автоматически")
                rv.setViewVisibility(R.id.timer, View.GONE)
                ROWS.forEach { rv.setViewVisibility(it, View.GONE) }
            } else {
                rv.setViewVisibility(R.id.content, View.VISIBLE)
                rv.setTextViewText(R.id.count, "${lessons.size} ${plural(lessons.size)}")
                rv.setTextViewText(R.id.range, "${fmt(lessons.first().start)} – ${fmt(lessons.last().end)}")

                val current = lessons.firstOrNull { t >= it.start && t < it.end }
                val upcoming = lessons.firstOrNull { t < it.start }
                val label: String
                val target: LocalTime?
                when {
                    upcoming != null -> { label = if (current != null) "До следующей пары" else "До начала пары"; target = upcoming.start }
                    current != null -> { label = "До конца занятий"; target = current.end }
                    else -> { label = "Занятия закончились"; target = null }
                }
                rv.setTextViewText(R.id.label, label)
                if (target != null) {
                    val ms = Duration.between(now, today.atTime(target)).toMillis()
                    rv.setViewVisibility(R.id.timer, View.VISIBLE)
                    rv.setChronometerCountDown(R.id.timer, true)
                    rv.setChronometer(R.id.timer, SystemClock.elapsedRealtime() + ms, null, true)
                } else rv.setViewVisibility(R.id.timer, View.GONE)

                for (i in 0 until 6) {
                    val l = lessons.getOrNull(i)
                    if (l == null) { rv.setViewVisibility(ROWS[i], View.GONE); continue }
                    rv.setViewVisibility(ROWS[i], View.VISIBLE)
                    val room = l.room.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                    rv.setTextViewText(NUM[i], l.num.toString())
                    rv.setTextViewText(SUBJ[i], l.subject)
                    rv.setTextViewText(ROOM[i], room)
                    rv.setViewVisibility(ROOM[i], if (room.isEmpty()) View.GONE else View.VISIBLE)
                }
            }
            val m = AppWidgetManager.getInstance(c)
            m.updateAppWidget(m.getAppWidgetIds(ComponentName(c, ScheduleWidget::class.java)), rv)

            // Обновляем расписание каждые 30 минут и сразу на границе пары.
            val nextLessonChange = lessons.flatMap { listOf(it.start, it.end) }.filter { it > t }.minOrNull()
                ?.let { today.atTime(it) }
                ?: today.plusDays(1).atStartOfDay().plusMinutes(1)
            val next = minOf(nextLessonChange, now.plusMinutes(30))
            val pi = PendingIntent.getBroadcast(c, 1,
                Intent(c, ScheduleWidget::class.java).setAction("ru.bik.widget.TICK"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(
                AlarmManager.RTC, next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi)
        }
    }
}
