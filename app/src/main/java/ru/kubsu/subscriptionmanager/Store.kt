package ru.kubsu.subscriptionmanager

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File
import java.time.LocalDate
import java.util.UUID

internal const val databaseName = "subscriptions.db"

internal data class Snapshot(
    val entries: List<AppDatabase.Subscription>,
    val categories: List<AppDatabase.Category>,
    val rates: List<AppDatabase.Rate>,
    val templates: List<AppDatabase.Template>
) {
    val rateMap = rates.associate { it.currency to it.rubles.toBigDecimal() }
}

internal class Store(private val context: Context, private val db: AppDatabase) {
    private val records = db.records()

    @Synchronized fun snapshot(today: LocalDate = LocalDate.now()): Snapshot {
        val entries = db.runInTransaction(java.util.concurrent.Callable {
            if (records.categories().isEmpty()) {
                Catalog.categories.forEach { name ->
                    records.insert(AppDatabase.Category().apply { this.name = name; builtIn = true })
                }
                records.insertTemplates(Catalog.templates())
            }
            val current = records.subscriptions()
            var moved = false
            current.forEach { entry ->
                val date = LocalDate.parse(entry.billingDate)
                val next = Domain.nextBilling(date, entry.anchorDay, entry.period, today.plusDays(1))
                if (date != next) {
                    entry.billingDate = next.toString()
                    records.update(entry)
                    moved = true
                }
            }
            // Если дата изменилась, база должна заново упорядочить записи.
            if (moved) records.subscriptions() else current
        })
        return Snapshot(entries, records.categories(), records.rates(), records.templates())
    }

    @Synchronized fun save(entry: AppDatabase.Subscription): Long {
        require(Domain.validName(entry.name) && entry.minorUnits > 0 &&
            entry.currency in currencies && entry.period in periods &&
            entry.anchorDay in 1..31 && entry.cancelInfo.length <= 2048)
        return db.runInTransaction(java.util.concurrent.Callable {
            val previous = records.subscription(entry.id)
            require(entry.id == 0L || previous != null) { "Подписка уже удалена" }
            entry.lastNotified = previous?.lastNotified.orEmpty()
            if (entry.id == 0L) records.insert(entry)
            else entry.id.also { check(records.update(entry) == 1) }
        })
    }

    @Synchronized fun remove(id: Long) = records.deleteSubscription(id)

    @Synchronized fun saveCategory(id: Long, name: String) {
        require(Domain.validName(name)) { "Введите название до 80 символов" }
        db.runInTransaction {
            val categories = records.categories()
            require(categories.none { it.id != id && it.name.equals(name, ignoreCase = true) }) {
                "Такая категория уже есть"
            }
            val category = categories.find { it.id == id }
            require(id == 0L || category?.builtIn == false) { "Эту категорию нельзя изменить" }
            if (category == null) records.insert(AppDatabase.Category().apply { this.name = name })
            else records.update(category.apply { this.name = name })
        }
    }

    @Synchronized fun deleteCategory(id: Long) {
        db.runInTransaction {
            require(records.categories().any { it.id == id && !it.builtIn }) {
                "Предустановленную категорию нельзя удалить"
            }
            require(records.categoryUses(id) == 0) { "В категории есть подписки. Сначала перенесите их." }
            records.deleteCategory(id)
        }
    }

    @Synchronized fun rates(): List<AppDatabase.Rate> = records.rates()

    @Synchronized fun saveRates(rates: List<AppDatabase.Rate>) = records.putRates(rates)

    @Synchronized fun markNotified(id: Long, payment: LocalDate) {
        val entry = records.subscription(id) ?: return
        entry.lastNotified = payment.toString()
        records.update(entry)
    }

    fun export(uri: Uri, data: Snapshot) {
        val names = data.categories.associate { it.id to it.name }
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8)
            .use { writer ->
                writer.append("Название;Стоимость;Валюта;Стоимость в рублях;Период оплаты;Дата списания;Категория\r\n")
                for (entry in data.entries) {
                    val rubles = Domain.rubles(entry, data.rateMap)
                        ?.setScale(2, java.math.RoundingMode.HALF_UP)?.toPlainString().orEmpty()
                    writer.append(listOf(
                        Domain.csvCell(entry.name, text = true),
                        Domain.amount(entry.minorUnits).toPlainString(),
                        entry.currency,
                        rubles,
                        if (entry.period == "YEAR") "Год" else "Месяц",
                        entry.billingDate,
                        Domain.csvCell(names.getValue(entry.categoryId), text = true)
                    ).joinToString(";")).append("\r\n")
                }
            }
    }

    @Synchronized fun backup(uri: Uri) {
        snapshot()
        val databaseFile = context.getDatabasePath(requireNotNull(db.openHelper.databaseName))
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { out ->
            databaseFile.inputStream().use { it.copyTo(out) }
        }
    }

    @Synchronized fun restore(uri: Uri): List<Long> {
        val importedName = "import-" + UUID.randomUUID() + ".db"
        val file = context.getDatabasePath(importedName)
        try {
            file.parentFile?.mkdirs()
            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var size = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= 16L * 1024 * 1024) { "Файл копии слишком большой" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { check ->
                require(check.version == 1) { "Версия резервной копии не поддерживается" }
                check.rawQuery("PRAGMA quick_check", null).use { cursor ->
                    require(cursor.moveToFirst() && cursor.getString(0) == "ok") { "Файл копии повреждён" }
                }
            }
            return openDatabase(context, importedName).useDatabase { source ->
                val oldIds = records.subscriptions().map { it.id }
                val imported = source.records()
                val categories = imported.categories()
                val entries = imported.subscriptions()
                val rates = imported.rates()
                val categoryIds = categories.map { it.id }.toSet()
                require(categories.filter { it.builtIn }.map { it.name }.toSet() ==
                    Catalog.categories.toSet() && categories.all { it.id > 0 && Domain.validName(it.name) })
                require(entries.all {
                    it.id > 0 && Domain.validName(it.name) && it.minorUnits > 0 &&
                        it.currency in currencies && it.period in periods && it.anchorDay in 1..31 &&
                        it.categoryId in categoryIds && it.cancelInfo.length <= 2048 &&
                        localDate(it.billingDate) &&
                        (it.lastNotified.isEmpty() || localDate(it.lastNotified))
                })
                require(rates.all {
                    it.currency in listOf("USD", "EUR") && localDate(it.effectiveDate) &&
                        it.rubles.toBigDecimalOrNull()?.let { value -> value > java.math.BigDecimal.ZERO &&
                            value.precision() <= 24 && value.scale() in 0..16 } == true
                })
                db.runInTransaction {
                    records.deleteSubscriptions()
                    records.deleteCategories()
                    records.deleteRates()
                    categories.forEach { records.insert(it) }
                    entries.forEach { records.insert(it) }
                    records.putRates(rates)
                    records.insertTemplates(Catalog.templates())
                }
                oldIds
            }
        } finally {
            context.deleteDatabase(importedName)
        }
    }

    private fun localDate(text: String): Boolean =
        runCatching { LocalDate.parse(text).year in 1900..9999 }.getOrDefault(false)
}

internal fun openDatabase(context: Context, name: String = databaseName): AppDatabase =
    Room.databaseBuilder(context, AppDatabase::class.java, name)
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .build()

internal inline fun <T> AppDatabase.useDatabase(block: (AppDatabase) -> T): T =
    try { block(this) } finally { close() }
