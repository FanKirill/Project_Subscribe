package ru.kubsu.subscriptionmanager

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZonedDateTime
import java.io.File

@RunWith(AndroidJUnit4::class)
class StorageTest {
    private lateinit var db: AppDatabase
    private lateinit var store: Store
    private val today = LocalDate.of(2026, 12, 15)

    @Before fun init() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        store = Store(context, db)
    }
    @After fun close() { db.close() }

    // Открываем главный экран на Android и убеждаемся, что окно создалось и не закрывается сразу.
    @Test fun activityStartsWithSystemInsets() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        try {
            assertFalse(activity.isFinishing)
            assertNotNull(activity.window.decorView)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    // Дважды читаем пустую базу. Должны появиться три категории, 12 шаблонов и ни одной платной подписки.
    @Test fun firstLaunchSeedsCategoriesAndTemplatesOnce() {
        repeat(2) {
            val state = store.snapshot(today)
            assertEquals(Catalog.categories, state.categories.map { it.name })
            assertEquals(12, state.templates.size)
            assertTrue(state.entries.isEmpty())
        }
    }

    // Меняем имя подписки. Проверяем защиту занятых и встроенных категорий, затем удаляем тестовые записи.
    @Test fun editDeleteAndCategoryRules() {
        store.snapshot(today)
        store.saveCategory(0, "Учёба")
        val category = store.snapshot(today).categories.last()
        val entry = AppDatabase.Subscription().apply {
            name = "Тест"; minorUnits = 39900; billingDate = "2026-12-16"
            categoryId = category.id; anchorDay = 16
        }
        entry.id = store.save(entry)
        store.markNotified(entry.id, LocalDate.parse(entry.billingDate))
        entry.name = "Исправлено"
        store.save(entry)
        val loaded = store.snapshot(today).entries.single()
        assertEquals("Исправлено", loaded.name)
        assertEquals("2026-12-16", loaded.lastNotified)
        assertTrue(runCatching { store.deleteCategory(category.id) }.isFailure)
        assertTrue(runCatching { store.deleteCategory(1) }.isFailure)
        assertTrue(runCatching { store.saveCategory(0, "работа") }.isFailure)
        store.remove(entry.id)
        store.deleteCategory(category.id)
        assertEquals(3, store.snapshot(today).categories.size)
    }

    // Читаем базу в день платежа 15 декабря. Следующая дата для месячной подписки должна стать 15 января.
    @Test fun subscriptionRollsOverWithinRoomTransaction() {
        val category = store.snapshot(today).categories.first()
        store.save(AppDatabase.Subscription().apply {
            name = "Сервис"; minorUnits = 19900; billingDate = "2026-12-15"
            categoryId = category.id; anchorDay = 15
        })
        assertEquals("2027-01-15", store.snapshot(today).entries.single().billingDate)
    }

    // Читаем заранее подготовленный пример ответа банка. Проверяем курс за одну единицу и дату курса.
    @Test fun parsesCentralBankXmlAndKeepsItsEffectiveDate() {
        val xml = """<?xml version="1.0" encoding="windows-1251"?>
            <ValCurs Date="14.12.2026">
              <Valute><CharCode>USD</CharCode><Nominal>100</Nominal><Name>Доллар</Name><Value>9000,10</Value></Valute>
              <Valute><CharCode>EUR</CharCode><Nominal>1</Nominal><Value>105,1234</Value><VunitRate>105,1234</VunitRate></Valute>
            </ValCurs>""".trimIndent()
        val rates = Rates.parse(xml.toByteArray(charset("windows-1251")).inputStream(), 1234)
        assertEquals(listOf("90.001", "105.1234"), rates.map { it.rubles })
        assertTrue(rates.all { it.effectiveDate == "2026-12-14" && it.fetchedAt == 1234L })
    }

    // Сохраняем CSV и копию, переносим запись в другую базу. После ошибки чтения плохой копии запись должна остаться.
    @Test fun sqliteBackupRestoresOtherDatabaseAndRejectsBadFile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backup = File.createTempFile("subscriptions-", ".db", context.cacheDir)
        val invalid = File.createTempFile("broken-", ".db", context.cacheDir)
        val csv = File.createTempFile("subscriptions-", ".csv", context.cacheDir)
        val sourceName = "test-backup-source.db"
        val targetName = "test-backup-target.db"
        context.deleteDatabase(sourceName)
        context.deleteDatabase(targetName)
        try {
            openDatabase(context, sourceName).useDatabase { sourceDb ->
                val source = Store(context, sourceDb)
                val category = source.snapshot(today).categories.first()
                source.save(AppDatabase.Subscription().apply {
                    name = "Архив; проверка"; minorUnits = 25990; categoryId = category.id
                    billingDate = "2099-12-01"; anchorDay = 1
                })
                source.backup(Uri.fromFile(backup))
                source.export(Uri.fromFile(csv), source.snapshot(today))
            }
            assertTrue(csv.readText().contains("\"Архив; проверка\";259.90;RUB;259.90;Месяц"))
            openDatabase(context, targetName).useDatabase { targetDb ->
                val target = Store(context, targetDb)
                target.snapshot(today)
                target.restore(Uri.fromFile(backup))
                assertEquals("Архив; проверка", target.snapshot(today).entries.single().name)
                invalid.writeText("not sqlite")
                assertTrue(runCatching { target.restore(Uri.fromFile(invalid)) }.isFailure)
                assertEquals("Архив; проверка", target.snapshot(today).entries.single().name)
            }
        } finally {
            context.deleteDatabase(sourceName)
            context.deleteDatabase(targetName)
            backup.delete()
            invalid.delete()
            csv.delete()
        }
    }

    // Дважды вызываем обработчик в условные 10:01. Проверяем одно активное уведомление и отметку о показе в базе.
    @Test fun localNotificationIsPostedOnceAndCanBeCancelled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName,
                Manifest.permission.POST_NOTIFICATIONS)
        }
        val reminders = Reminders(context, store)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val now = ZonedDateTime.now().withHour(10).withMinute(1)
        val payment = now.toLocalDate().plusDays(1).toString()
        val category = store.snapshot(now.toLocalDate()).categories.first()
        val id = store.save(AppDatabase.Subscription().apply {
            name = "Тест уведомления"; minorUnits = 12900; categoryId = category.id
            billingDate = payment; anchorDay = LocalDate.parse(payment).dayOfMonth
        })
        try {
            reminders.fire(id, payment, now)
            reminders.fire(id, payment, now)
            val posted = notifications.activeNotifications.filter { it.tag == id.toString() }
            assertEquals(1, posted.size)
            assertEquals(payment, store.snapshot(now.toLocalDate()).entries.single().lastNotified)
        } finally {
            reminders.cancel(id)
        }
    }
}
