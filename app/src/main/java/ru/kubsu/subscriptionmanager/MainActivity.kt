package ru.kubsu.subscriptionmanager

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.max

internal val dateFormat = DateTimeFormatter.ofPattern("d MMMM uuuu", russian)
private val shortDate = DateTimeFormatter.ofPattern("d MMM", russian)

class MainActivity : Activity() {
    internal val app get() = application as SubscriptionsApp
    internal lateinit var ui: Ui
    internal var data = Snapshot(emptyList(), emptyList(), emptyList(), emptyList())
        private set
    private var tab = 0
    private var filter = 0L
    private var pendingDetail = 0L
    private var loaded = false
    private var refreshing = false
    private var scroll: ScrollView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        tab = savedInstanceState?.getInt("tab") ?: 0
        filter = savedInstanceState?.getLong("filter") ?: 0
        pendingDetail = intent.getLongExtra(subscriptionId, 0)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 30) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                (if (ui.night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
            window.statusBarColor = 0
            window.navigationBarColor = 0
        } else {
            window.setDecorFitsSystemWindows(false)
            val appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.decorView.post {
                window.insetsController?.setSystemBarsAppearance(if (ui.night) 0 else appearance, appearance)
            }
        }
        render()
        app.rates.scheduleRefresh()
        refreshRates(false)
    }

    override fun onResume() {
        super.onResume()
        load(schedule = true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingDetail = intent.getLongExtra(subscriptionId, 0)
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
        outState.putLong("filter", filter)
    }

    internal fun load(schedule: Boolean = false) {
        app.io.execute {
            val result = runCatching {
                app.store.snapshot().also { if (schedule) it.entries.forEach { entry -> app.reminders.schedule(entry) } }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess {
                    data = it
                    loaded = true
                    if (data.categories.none { category -> category.id == filter }) filter = 0
                    render()
                    if (pendingDetail != 0L) {
                        val id = pendingDetail
                        pendingDetail = 0
                        data.entries.find { entry -> entry.id == id }?.let { Dialogs(this).details(it) }
                    }
                }.onFailure { toast("Не удалось открыть хранилище") }
            }
        }
    }

    internal fun change(message: String, onSaved: () -> Unit = {}, onFailure: () -> Unit = {},
                        operation: () -> Unit) {
        app.io.execute {
            val result = runCatching(operation)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { onSaved(); toast(message); load() }
                    .onFailure {
                        onFailure()
                        toast((it as? IllegalArgumentException)?.message ?: "Операция не выполнена")
                    }
            }
        }
    }

    private fun refreshRates(force: Boolean) {
        if (refreshing) return
        refreshing = true
        if (force) render()
        app.network.execute {
            val ok = app.rates.refresh(force)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshing = false
                if (force) toast(if (ok) "Курсы обновлены" else "Не удалось обновить курсы")
                load()
            }
        }
    }

    private fun select(index: Int) {
        tab = index
        scroll?.scrollTo(0, 0)
        render()
    }

    private fun render() {
        val previousScroll = scroll?.scrollY ?: 0
        val root = ui.column().apply { setBackgroundColor(ui.background) }
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        val header = ui.row().apply { ui.pad(this, 20, 12) }
        val emblem = ui.label("◔", 23, ui.white, true).apply {
            gravity = Gravity.CENTER
            background = ui.fill(android.graphics.Color.parseColor("#5748CA"), 14)
        }
        header.addView(emblem, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply {
            marginEnd = ui.dp(12)
        })
        ui.weight(header, ui.label("Менеджер подписок", 19, weight = true))
        ui.add(root, centered(header))

        val page = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
        }
        val content = ui.column().apply { setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(22)) }
        page.addView(centered(content))
        root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        scroll = page
        if (!loaded) ui.add(content, ui.label("Открываем подписки…", 16, ui.muted), 14)
        else when (tab) {
            0 -> dashboard(content)
            1 -> subscriptions(content)
            2 -> settings(content)
        }
        ui.add(root, ui.divider(), height = 1)
        val navFrame = FrameLayout(this).apply { setBackgroundColor(ui.surface) }
        val nav = ui.row().apply { ui.pad(this, 8, 4) }
        listOf("Обзор" to "◉", "Подписки" to "▤", "Настройки" to "⚙").forEachIndexed { index, item ->
            val selected = index == tab
            val v = ui.column().apply {
                gravity = Gravity.CENTER
                minimumHeight = ui.dp(54)
                contentDescription = item.first
                isSelected = selected
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                setOnClickListener { select(index) }
            }
            val icon = ui.label(item.second, 19, if (selected) ui.accent else ui.muted, true)
                .apply { gravity = Gravity.CENTER; if (selected) background = ui.fill(ui.tint, 12) }
            v.addView(icon, LinearLayout.LayoutParams(ui.dp(58), ui.dp(27)))
            v.addView(ui.label(item.first, 12, if (selected) ui.accent else ui.muted, selected)
                .apply { gravity = Gravity.CENTER })
            ui.weight(nav, v)
        }
        navFrame.addView(centered(nav))
        ui.add(root, navFrame)
        setContentView(root)
        root.requestApplyInsets()
        if (previousScroll > 0) page.post { page.scrollTo(0, previousScroll) }
    }

    private fun centered(child: View) = FrameLayout(this).apply {
        val width = resources.displayMetrics.widthPixels.coerceAtMost(ui.dp(680))
        addView(child, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    }

    private fun dashboard(parent: LinearLayout) {
        val totals = Domain.totals(data.entries, data.rateMap)
        val hero = FrameLayout(this).apply { background = ui.gradient(); clipToOutline = true }
        hero.addView(ui.orbit(), FrameLayout.LayoutParams(-1, ui.dp(148), Gravity.CENTER_VERTICAL))
        val inside = ui.column().apply { ui.pad(this, 22, 21) }
        ui.add(inside, ui.label("РАСХОДЫ ЗА МЕСЯЦ", 12, 0xFFE2DCFF.toInt(), true)
            .apply { letterSpacing = .11f })
        ui.add(inside, ui.label(Domain.money(totals.month), 38, ui.white, true), 7)
        ui.add(inside, ui.label("За год  " + Domain.money(totals.year), 15, 0xFFE2DCFF.toInt()), 12)
        hero.addView(inside, FrameLayout.LayoutParams(-1, -2))
        ui.add(parent, hero)
        val hint = rateSummary(totals.excluded)
        if (hint.isNotEmpty()) ui.add(parent, ui.label(hint, 13, ui.muted), 11)

        val analytics = ui.card()
        ui.add(analytics, ui.label("Расходы по категориям", 19, weight = true))
        val active = data.categories.filter { it.id in totals.categories }
        val shares = active.map { category ->
            colorFor(category.id) to totals.categories.getValue(category.id)
                .divide(totals.year, 8, java.math.RoundingMode.HALF_UP).toFloat()
        }
        val plot = ui.row()
        val circle = FrameLayout(this).apply {
            addView(ui.chart(shares), FrameLayout.LayoutParams(-1, -1))
            val center = ui.label("₽", 25, ui.accent, true)
                .apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            addView(center, FrameLayout.LayoutParams(-1, -1))
        }
        plot.addView(circle, LinearLayout.LayoutParams(ui.dp(104), ui.dp(104)).apply { marginEnd = ui.dp(12) })
        val legend = ui.column()
        if (active.isEmpty()) {
            ui.add(legend, ui.label("Нет расходов", 15, weight = true))
            ui.add(legend, ui.label("Диаграмма заполнится после добавления подписок", 13, ui.muted), 5)
        } else active.forEach { category ->
            val item = ui.row()
            val dot = View(this).apply { background = ui.fill(colorFor(category.id), 5) }
            item.addView(dot, LinearLayout.LayoutParams(ui.dp(9), ui.dp(9)).apply { marginEnd = ui.dp(8) })
            ui.weight(item, ui.label(category.name, 14, weight = true))
            ui.add(legend, item, 5)
            ui.add(legend, ui.label(Domain.money(totals.monthFor(category.id)) + "  ·  " +
                Domain.number(totals.share(category.id)) + "%", 13, ui.muted), 3)
        }
        ui.weight(plot, legend)
        ui.add(analytics, plot, 10)
        ui.add(parent, analytics, 13)
        val heading = ui.row()
        ui.weight(heading, ui.label("Ближайшие списания", 19, weight = true))
        heading.addView(ui.button("Все") { select(1) })
        ui.add(parent, heading, 13)
        if (data.entries.isEmpty()) {
            val empty = ui.card()
            ui.add(empty, ui.label("У вас пока нет подписок", 16, weight = true))
            ui.add(empty, ui.label("Добавьте сервис, чтобы увидеть расходы и дату списания.", 14, ui.muted), 6)
            ui.add(empty, ui.button("+ Добавить подписку", true) { Dialogs(this).editor() }, 12)
            ui.add(parent, empty, 4)
        } else {
            data.entries.take(3).forEach { ui.add(parent, entryCard(it), 7) }
            ui.add(parent, ui.button("+ Добавить подписку", true) { Dialogs(this).editor() }, 12)
        }
    }

    private fun subscriptions(parent: LinearLayout) {
        val heading = ui.row()
        ui.weight(heading, ui.label("Подписки", 26, weight = true))
        heading.addView(ui.button("+ Добавить", true) { Dialogs(this).editor() })
        ui.add(parent, heading)
        val chipRow = ui.row()
        val options = listOf(0L to "Все") + data.categories.map { it.id to it.name }
        options.forEach { (id, name) ->
            chipRow.addView(ui.button(name, filter == id) { filter = id; render() },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(7) })
        }
        val strip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        ui.add(parent, strip, 14)
        val entries = data.entries.filter { filter == 0L || it.categoryId == filter }
        if (entries.isEmpty()) {
            val empty = ui.card()
            ui.add(empty, ui.label("В этой категории пока пусто", 16, weight = true))
            ui.add(parent, empty, 12)
        } else {
            ui.add(parent, ui.label("По дате ближайшего списания", 13, ui.muted), 14)
            entries.forEach { ui.add(parent, entryCard(it), 7) }
        }
    }

    private fun entryCard(entry: AppDatabase.Subscription): View {
        val category = data.categories.find { it.id == entry.categoryId }
        val date = LocalDate.parse(entry.billingDate)
        val days = ChronoUnit.DAYS.between(LocalDate.now(), date).coerceAtLeast(0)
        val status = when {
            days <= 1 -> ui.danger
            days <= 7 -> ui.amber
            else -> ui.green
        }
        val card = ui.card(18).apply {
            ui.pad(this, 13, 11)
            setOnClickListener { Dialogs(this@MainActivity).details(entry) }
        }
        val row = ui.row()
        val mark = ui.label(entry.name.take(1).uppercase(russian), 19, ui.accent, true)
            .apply { gravity = Gravity.CENTER; background = ui.fill(ui.tint, 13) }
        row.addView(mark, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply { marginEnd = ui.dp(10) })
        val left = ui.column()
        ui.add(left, ui.label(entry.name, 16, weight = true).apply { maxLines = 2 })
        ui.add(left, ui.label(category?.name.orEmpty() + " · " + date.format(shortDate), 12, ui.muted), 5)
        ui.weight(row, left)
        val right = ui.column().apply { gravity = Gravity.END }
        ui.add(right, ui.label(Domain.money(Domain.amount(entry.minorUnits), entry.currency), 15, weight = true)
            .apply { gravity = Gravity.END; maxWidth = ui.dp(138) })
        ui.add(right, ui.label(if (days == 1L) "Завтра · 1 день" else "$days " + daysWord(days),
            12, status, true).apply { gravity = Gravity.END }, 5)
        row.addView(right, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(6) })
        ui.add(card, row)
        return card
    }

    private fun daysWord(count: Long): String = when {
        count % 100 in 11..14 -> "дней"
        count % 10 == 1L -> "день"
        count % 10 in 2..4 -> "дня"
        else -> "дней"
    }

    private fun settings(parent: LinearLayout) {
        ui.add(parent, ui.label("Настройки", 26, weight = true))
        block(parent, "Напоминания",
            if (app.reminders.enabled()) "Одно уведомление накануне списания. Плановое время — 10:00."
            else "Уведомления отключены. Разрешите их, чтобы получать напоминания.",
            if (app.reminders.enabled()) "Настройки уведомлений" else "Разрешить уведомления") {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !getPreferences(MODE_PRIVATE).getBoolean("asked", false)) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 80)
            } else {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }
        block(parent, "Категории", data.categories.joinToString(" · ") { it.name },
            "Управлять категориями") { Dialogs(this).categories() }
        val rateText = rateSummary(Domain.totals(data.entries, data.rateMap).excluded)
        block(parent, "Курсы Банка России", rateText.ifEmpty { "Используются для пересчёта USD и EUR." },
            if (refreshing) "Обновление…" else "Обновить курсы") { refreshRates(true) }
        val files = ui.card()
        ui.add(files, ui.label("Данные", 19, weight = true))
        ui.add(files, ui.button("Выгрузить CSV") { document("text/csv", "subscriptions.csv", 91) }, 10)
        ui.add(files, ui.button("Создать резервную копию") {
            document("application/octet-stream", "subscriptions.db", 92)
        }, 8)
        ui.add(files, ui.button("Восстановить из копии") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE), 93)
        }, 8)
        ui.add(parent, files, 12)
    }

    private fun block(parent: LinearLayout, title: String, detail: String, action: String, click: () -> Unit) {
        val card = ui.card()
        ui.add(card, ui.label(title, 19, weight = true))
        ui.add(card, ui.label(detail, 14, ui.muted), 7)
        ui.add(card, ui.button(action, action = click), 11)
        ui.add(parent, card, 12)
    }

    private fun rateSummary(excluded: Int): String {
        val day = data.rates.minOfOrNull { it.effectiveDate }?.let(LocalDate::parse)
        val parts = mutableListOf<String>()
        if (day != null) {
            parts += "Курсы на " + day.format(dateFormat)
            if (app.rates.lastAttemptFailed || day.plusDays(3) < LocalDate.now()) parts += "курс не обновлён"
        } else {
            parts += "Курсы пока недоступны"
        }
        if (excluded > 0) parts += "В итогах пропущено подписок: $excluded"
        return parts.joinToString(" · ")
    }

    private fun colorFor(id: Long) = ui.graph[max(0, data.categories.indexOfFirst { it.id == id }) % ui.graph.size]

    private fun document(mime: String, filename: String, code: Int) {
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime)
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, filename), code)
    }

    @Deprecated("Uses Android document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, result: Intent?) {
        super.onActivityResult(requestCode, resultCode, result)
        if (resultCode != RESULT_OK) return
        val uri = result?.data ?: return
        when (requestCode) {
            91 -> change("CSV сохранён") { app.store.export(uri, app.store.snapshot()) }
            92 -> change("Резервная копия сохранена") { app.store.backup(uri) }
            93 -> AlertDialog.Builder(this).setTitle("Восстановить данные?")
                .setMessage("Текущие подписки, категории и курсы будут заменены данными из файла.")
                .setNegativeButton("Отмена", null).setPositiveButton("Восстановить") { _, _ ->
                    change("Данные восстановлены") {
                        app.store.restore(uri).forEach(app.reminders::cancel)
                        app.store.snapshot().entries.forEach { app.reminders.schedule(it) }
                    }
                }.show()
        }
    }

    @Deprecated("Uses platform permission request")
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 80) load(schedule = true)
    }

    internal fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

