package ru.kubsu.subscriptionmanager

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime
import java.math.BigDecimal

class MoreTest {
    private val today = LocalDate.of(2026,12,15)
    private fun row(name: String, day: Int, category: Long = 1) = AppDatabase.Subscription().apply {
        this.name = name
        minorUnits = 39900
        billingDate = today.withDayOfMonth(day).toString()
        anchorDay = day
        categoryId = category
    }
    private fun checkStore(test: (Store) -> Unit) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build().useDatabase {
            val store = Store(ctx, it)
            store.snapshot(today)
            test(store)
        }
    }

    // Меняем название своей категории и переносим подписку в другую категорию.
    @Test fun renameAndMove() = checkStore { store ->
        store.saveCategory(0, "Спорт")
        val id = store.snapshot(today).categories.last().id
        store.save(row("Зал", 21, id))
        store.saveCategory(id, "Тренировки")
        val data = store.snapshot(today)
        assertEquals("Тренировки", data.categories.single { it.id == data.entries.single().categoryId }.name)
        store.save(data.entries.single().apply { categoryId = 2 })
        store.deleteCategory(id)
        assertEquals(2L, store.snapshot(today).entries.single().categoryId)
    }

    // После переноса сегодняшней даты на январь первым должен быть декабрьский платёж.
    @Test fun orderAfterRollover() = checkStore { store ->
        store.save(row("Сегодня", 15))
        store.save(row("Завтра", 16))
        assertEquals(listOf("Завтра", "Сегодня"), store.snapshot(today).entries.map { it.name })
    }

    // Ближайшая дата идёт первой. При одинаковой дате смотрим на название.
    @Test fun sortPayments() = checkStore { store ->
        listOf(row("C",25),row("B",18),row("A",18)).forEach { store.save(it) }
        assertEquals(listOf("A","B","C"),store.snapshot(today).entries.map { it.name })
    }

    // Проверяем две категории, цены за разные периоды и доли диаграммы.
    @Test fun twoCategories() = checkStore { store ->
        store.save(row("Музыка", 20))
        store.save(row("Диск", 21, 3).apply { period = "YEAR"; minorUnits = 240000 })
        val result = Domain.totals(store.snapshot(today).entries, emptyMap())
        assertEquals(BigDecimal("599.00"),result.month)
        assertEquals(BigDecimal("7188.00"),result.year)
        assertEquals(BigDecimal("66.6"),result.share(1))
        assertEquals(BigDecimal("33.4"),result.share(3))
    }

    // Нельзя сохранить подписку с несуществующей категорией.
    @Test fun missingCategory() = checkStore { store ->
        assertTrue(runCatching { store.save(row("Ошибка", 21, 999)) }.isFailure)
        assertTrue(store.snapshot(today).entries.isEmpty())
    }

    // Для новой подписки после 10 утра сигнал переносится на ближайшее время.
    @Test fun lateEntry() {
        val now = ZonedDateTime.parse("2026-12-15T13:00:00+03:00[Europe/Moscow]")
        val plan = Domain.reminderFor(today.plusDays(1),16,"MONTH","",now)
        assertEquals(today.plusDays(1),plan.first)
        assertEquals(now.toInstant().toEpochMilli()+1000, plan.second)
    }
}
