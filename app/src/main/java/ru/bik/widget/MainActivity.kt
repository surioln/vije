package ru.bik.widget

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 48, 48, 48) }
        root.addView(TextView(this).apply {
            text = "Расписание берётся из таблицы на сайте bincol.ru. Виджет добавляется с рабочего стола: долгое нажатие → Виджеты → «Пары БИК»."
            textSize = 15f
        })
        root.addView(TextView(this).apply { text = "Группа"; setPadding(0, 32, 0, 0) })
        val group = EditText(this).apply { setText(Repo.group(this@MainActivity)); setSingleLine() }
        root.addView(group)
        status = TextView(this).apply { setPadding(0, 24, 0, 24); text = Repo.status(this@MainActivity) }
        root.addView(Button(this).apply {
            text = "Сохранить и обновить расписание"
            setOnClickListener { Repo.setGroup(this@MainActivity, group.text.toString()); refresh() }
        })
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root, ViewGroup.LayoutParams(-1, -2)) })
        refresh()
    }

    private fun refresh() {
        status.text = "Обновляю…"
        val app = applicationContext
        Thread {
            Repo.sync(app, true)
            ScheduleWidget.render(app)
            runOnUiThread { status.text = Repo.status(app) }
        }.start()
    }
}
