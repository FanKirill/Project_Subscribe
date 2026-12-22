package ru.kubsu.subscriptionmanager

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.net.Uri
import android.text.InputFilter
import android.text.InputType
import android.util.Patterns
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate

internal class Dialogs(private val screen: MainActivity) {
    private val ui = screen.ui
    private val app = screen.app

    fun editor(existing: AppDatabase.Subscription? = null) {
        val categories = screen.data.categories
        if (categories.isEmpty()) return
        val form = panel()
        val name = field(existing?.name.orEmpty(), "Например, Яндекс Плюс", 80)
        val amount = field(existing?.let { Domain.amount(it.minorUnits).toPlainString() }.orEmpty(),
            "0,00", 19, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val cancel = field(existing?.cancelInfo.orEmpty(), "Инструкция или ссылка", 2048,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply { minLines = 2 }
        var currency = existing?.currency ?: "RUB"
        var period = existing?.period ?: "MONTH"
        var category = categories.find { it.id == existing?.categoryId } ?: categories.first()
        var payment = existing?.billingDate?.let(LocalDate::parse)
        val error = ui.label("", 13, ui.danger).apply { visibility = View.GONE }
        val currencyButton = ui.button("Валюта · $currency") {
            choose("Валюта", currencies) {
                currency = currencies[it]
                currencyButtonText(form, "currency", "Валюта · $currency")
            }
        }.apply { tag = "currency" }
        val periodButton = ui.button("Период · " + periodLabel(period)) {
            choose("Период оплаты", listOf("Месяц", "Год")) {
                period = periods[it]
                currencyButtonText(form, "period", "Период · " + periodLabel(period))
            }
        }.apply { tag = "period" }
        val categoryButton = ui.button("Категория · " + category.name) {
            choose("Категория", categories.map { it.name }) {
                category = categories[it]
                currencyButtonText(form, "category", "Категория · " + category.name)
            }
        }.apply { tag = "category" }
        val dateButton = ui.button(payment?.format(dateFormat) ?: "Выбрать дату списания") {
            val today = payment ?: LocalDate.now().plusDays(1)
            DatePickerDialog(screen, { _, year, month, day ->
                payment = LocalDate.of(year, month + 1, day)
                currencyButtonText(form, "date", requireNotNull(payment).format(dateFormat))
            }, today.year, today.monthValue - 1, today.dayOfMonth).show()
        }.apply { tag = "date" }

        if (existing == null) ui.add(form, ui.button("Выбрать из 12 шаблонов") {
            val templates = screen.data.templates
            choose("Шаблоны · цены ориентировочные", templates.map { it.name }) { index ->
                val sample = templates[index]
                name.setText(sample.name)
                amount.setText(Domain.amount(sample.minorUnits).toPlainString())
                cancel.setText(sample.cancelInfo)
                currency = sample.currency
                period = sample.period
                currencyButton.text = "Валюта · $currency"
                periodButton.text = "Период · " + periodLabel(period)
            }
        })
        attachField(form, "Название", name)
        attachField(form, "Стоимость", amount)
        ui.add(form, currencyButton, 8)
        ui.add(form, periodButton, 8)
        ui.add(form, dateButton, 8)
        ui.add(form, categoryButton, 8)
        attachField(form, "Как отменить подписку", cancel)
        ui.add(form, error, 7)
        val dialog = AlertDialog.Builder(screen)
            .setTitle(if (existing == null) "Новая подписка" else "Изменить подписку")
            .setView(scrolling(form)).setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить", null).create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = name.text.toString().trim()
                val minor = Domain.minorUnits(amount.text.toString())
                val date = payment
                when {
                    !Domain.validName(title) -> { name.error = "Введите название"; name.requestFocus() }
                    minor == null -> {
                        amount.error = "Введите сумму больше нуля с точностью до 2 знаков"
                        amount.requestFocus()
                    }
                    date == null -> { error.text = "Выберите дату списания"; error.visibility = View.VISIBLE }
                    else -> {
                        val entry = AppDatabase.Subscription().apply {
                            id = existing?.id ?: 0L
                            this.name = title
                            minorUnits = minor
                            this.currency = currency
                            billingDate = date.toString()
                            this.period = period
                            categoryId = category.id
                            cancelInfo = cancel.text.toString().trim()
                            anchorDay = existing?.takeIf { it.billingDate == billingDate }?.anchorDay ?: date.dayOfMonth
                        }
                        val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        button.isEnabled = false
                        screen.change("Подписка сохранена", { dialog.dismiss() }, { button.isEnabled = true }) {
                            val id = app.store.save(entry)
                            app.reminders.dismiss(id)
                            app.store.snapshot().entries.find { it.id == id }?.let { app.reminders.schedule(it) }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    fun details(entry: AppDatabase.Subscription) {
        val content = panel()
        ui.add(content, ui.label(Domain.money(Domain.amount(entry.minorUnits), entry.currency),
            29, ui.accent, true))
        val rubles = if (entry.currency == "RUB") null else Domain.rubles(entry, screen.data.rateMap)
        if (rubles != null) ui.add(content, ui.label("≈ " + Domain.money(rubles), 14, ui.muted), 5)
        val date = LocalDate.parse(entry.billingDate)
        addDetail(content, "Следующее списание", date.format(dateFormat))
        addDetail(content, "Период оплаты", periodLabel(entry.period))
        addDetail(content, "Категория", screen.data.categories.find { it.id == entry.categoryId }?.name.orEmpty())
        addDetail(content, "Как отменить подписку", entry.cancelInfo.ifBlank { "Инструкция не добавлена" })
        val matcher = Patterns.WEB_URL.matcher(entry.cancelInfo)
        if (matcher.find()) {
            val link = matcher.group().trimEnd('.', ',', ')')
            val uri = Uri.parse(if (link.startsWith("www.", true)) "https://$link" else link)
            if (uri.scheme?.lowercase() in listOf("http", "https")) {
                ui.add(content, ui.button("Открыть в браузере") {
                    runCatching { screen.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        .onFailure { screen.toast("Браузер недоступен") }
                }, 12)
            }
        }

        val dialog = AlertDialog.Builder(screen).setTitle(entry.name).setView(scrolling(content))
            .setNegativeButton("Закрыть", null)
            .setPositiveButton("Изменить") { _, _ -> editor(entry) }
            .setNeutralButton("Удалить", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                AlertDialog.Builder(screen).setTitle("Удалить подписку?")
                    .setMessage(entry.name).setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ ->
                        screen.change("Подписка удалена", { dialog.dismiss() }) {
                            app.store.remove(entry.id)
                            app.reminders.cancel(entry.id)
                        }
                    }.show()
            }
        }
        dialog.show()
    }

    fun categories() {
        val items = listOf("+ Новая категория") + screen.data.categories.map {
            it.name + if (it.builtIn) " · встроенная" else ""
        }
        choose("Категории", items) { index ->
            if (index == 0) categoryEditor()
            else {
                val entry = screen.data.categories[index - 1]
                if (entry.builtIn) {
                    AlertDialog.Builder(screen).setTitle(entry.name)
                        .setMessage("Предустановленную категорию нельзя изменить или удалить.")
                        .setPositiveButton("Закрыть", null).show()
                } else {
                    choose(entry.name, listOf("Переименовать", "Удалить")) {
                        if (it == 0) categoryEditor(entry) else deleteCategory(entry)
                    }
                }
            }
        }
    }

    private fun categoryEditor(entry: AppDatabase.Category? = null) {
        val body = panel()
        val input = field(entry?.name.orEmpty(), "Название категории", 80)
        attachField(body, "Название", input)
        val dialog = AlertDialog.Builder(screen).setTitle(if (entry == null) "Новая категория" else "Переименовать")
            .setView(body).setNegativeButton("Отмена", null).setPositiveButton("Сохранить", null).create()
        dialog.setOnShowListener {
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                val title = input.text.toString().trim()
                if (title.isBlank()) {
                    input.error = "Введите название"
                    return@setOnClickListener
                }
                button.isEnabled = false
                screen.change("Категория сохранена", { dialog.dismiss() }, { button.isEnabled = true }) {
                    app.store.saveCategory(entry?.id ?: 0L, title)
                }
            }
        }
        dialog.show()
    }

    private fun deleteCategory(entry: AppDatabase.Category) {
        AlertDialog.Builder(screen).setTitle("Удалить категорию?")
            .setMessage(entry.name).setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ ->
                screen.change("Категория удалена") { app.store.deleteCategory(entry.id) }
            }.show()
    }

    private fun panel() = ui.column().apply { ui.pad(this, 21, 12) }
    private fun scrolling(view: View) = ScrollView(screen).apply { addView(view) }

    private fun attachField(parent: LinearLayout, title: String, edit: EditText) {
        ui.add(parent, ui.label(title, 13, ui.muted, true), 10)
        ui.add(parent, edit, 4)
    }

    private fun addDetail(parent: LinearLayout, title: String, value: String) {
        ui.add(parent, ui.label(title, 13, ui.muted, true), 15)
        ui.add(parent, ui.label(value, 16), 5)
    }

    private fun field(value: String, placeholder: String, max: Int, type: Int = InputType.TYPE_CLASS_TEXT) =
        EditText(screen).apply {
            inputType = type
            filters = arrayOf(InputFilter.LengthFilter(max))
            hint = placeholder
            setText(value)
            setTextColor(ui.text)
            setHintTextColor(ui.muted)
            minHeight = ui.dp(48)
            setTextSize(16f)
            ui.pad(this, 12, 9)
            background = ui.fill(ui.background, 13, ui.line)
        }

    private fun choose(title: String, items: List<String>, action: (Int) -> Unit) {
        AlertDialog.Builder(screen).setTitle(title).setItems(items.toTypedArray()) { _, index ->
            action(index)
        }.setNegativeButton("Отмена", null).show()
    }

    private fun currencyButtonText(form: LinearLayout, key: String, title: String) {
        form.findViewWithTag<android.widget.TextView>(key).text = title
    }

    private fun periodLabel(period: String) = if (period == "YEAR") "Год" else "Месяц"
}
