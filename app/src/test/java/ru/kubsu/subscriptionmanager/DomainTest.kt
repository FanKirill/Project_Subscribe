package ru.kubsu.subscriptionmanager

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class DomainTest {
    // Цену можно ввести через точку или запятую. В базе 1 234,56 рубля займут 123 456 копеек.
    @Test fun priceAcceptsDecimalSeparatorsWithoutFloatingPoint() {
        assertEquals(123456L, Domain.minorUnits("1 234,56"))
        assertEquals(99L, Domain.minorUnits("0.99"))
        assertEquals(9999999999999999L, Domain.minorUnits("99999999999999,99"))
    }
    // Проверяем, что пустое название, ноль, минус и лишние знаки после запятой отклоняются.
    @Test fun invalidInputIsRejected() {
        listOf("", "0", "-1", "1.001", "1e2", "999999999999999", "руб").forEach {
            assertNull(it, Domain.minorUnits(it))
        }
        assertFalse(Domain.validName("  "))
    }
    // Берём заданные курсы доллара и евро и сверяем итоги за месяц, год и долю категории.
    @Test fun monthlyAndAnnualRatesUseOneRoundingAtTheEnd() {
        val entries = listOf(entry(999, "USD", "MONTH", 1), entry(1499, "EUR", "YEAR", 2),
            entry(1, "RUB", "YEAR", 1))
        val data = Domain.totals(entries, mapOf("USD" to BigDecimal("90.1234"), "EUR" to BigDecimal("100.5432")))
        assertEquals(BigDecimal("1025.93"), data.month)
        assertEquals(BigDecimal("12311.15"), data.year.setScale(2, java.math.RoundingMode.HALF_UP))
        assertEquals(BigDecimal("87.8"), data.share(1))
    }
    // 12 подписок по копейке в год вместе дают одну копейку в месяц. Сначала складываем, потом округляем.
    @Test fun tinyAnnualAmountsAreSummedBeforeRounding() {
        val data = Domain.totals(List(12) { entry(1, "RUB", "YEAR", 1) }, emptyMap())
        assertEquals(BigDecimal("0.01"), data.month)
    }
    // Без курса доллара учитываем 499 рублей и сообщаем, что одну подписку пропустили.
    @Test fun missingRateExcludesOnlyAffectedCurrency() {
        val data = Domain.totals(listOf(entry(49900, "RUB", "MONTH", 1),
            entry(299, "USD", "MONTH", 2)), emptyMap())
        assertEquals(1, data.excluded)
        assertEquals(BigDecimal("499.00"), data.month)
        assertEquals(setOf(1L), data.categories.keys)
    }
    // После 31 января ждём 28 февраля, затем возвращаемся на 31 марта.
    @Test fun monthEndKeepsPreferredDay() {
        val feb = Domain.nextBilling(date("2027-01-31"), 31, "MONTH", date("2027-02-01"))
        assertEquals(date("2027-02-28"), feb)
        assertEquals(date("2027-03-31"), Domain.nextBilling(feb, 31, "MONTH", date("2027-03-01")))
    }
    // Проверяем 29 февраля и подписку, которую пользователь давно не открывал.
    @Test fun annualLeapDayAndOverdueDatesAdvance() {
        val feb = Domain.nextBilling(date("2024-02-29"), 29, "YEAR", date("2025-01-01"))
        assertEquals(date("2025-02-28"), feb)
        assertEquals(date("2028-02-29"), Domain.nextBilling(feb, 29, "YEAR", date("2027-03-01")))
        assertEquals(date("2027-06-05"),
            Domain.nextBilling(date("2024-01-05"), 5, "MONTH", date("2027-06-01")))
    }
    // Даже в день перевода часов напоминание должно быть назначено на 10 утра по местному времени.
    @Test fun reminderOneCalendarDayBeforeAtTenLocal() {
        val now = ZonedDateTime.parse("2026-03-28T08:30:00+01:00[Europe/Berlin]")
        val (payment, timestamp) = Domain.reminderFor(date("2026-03-30"), 30, "MONTH", "", now)
        val local = Instant.ofEpochMilli(timestamp).atZone(ZoneId.of("Europe/Berlin"))
        assertEquals(date("2026-03-29"), local.toLocalDate())
        assertEquals(10, local.hour)
        assertEquals(date("2026-03-30"), payment)
    }
    // После первого напоминания повтор за тот же платёж запрещён. Следующая дата уже в январе.
    @Test fun alreadyNotifiedPaymentSchedulesTheFollowingCycle() {
        val now = ZonedDateTime.parse("2026-12-15T10:01:00+03:00[Europe/Moscow]")
        val payment = date("2026-12-16")
        assertTrue(Domain.canNotify(payment, "", now))
        assertFalse(Domain.canNotify(payment, payment.toString(), now))
        assertFalse(Domain.canNotify(payment, "", now.plusDays(1)))
        assertFalse(Domain.canNotify(payment, "", now.minusHours(1)))
        assertEquals(date("2027-01-16"),
            Domain.reminderFor(payment, 16, "MONTH", payment.toString(), now).first)
    }
    // Проверяем запись названий с кавычками, точкой с запятой и знаком равенства в файл для таблиц.
    @Test fun csvEscapesSeparatorsQuotesAndSpreadsheetFormula() {
        assertEquals("\"Музыка; \"\"плюс\"\"\"", Domain.csvCell("Музыка; \"плюс\"", true))
        assertEquals("'=1+1", Domain.csvCell("=1+1", true))
        assertEquals("12.34", Domain.csvCell("12.34"))
    }
    private fun date(value: String) = LocalDate.parse(value)
    private fun entry(amount: Long, code: String, term: String, category: Long) =
        AppDatabase.Subscription().apply { minorUnits = amount; currency = code; period = term; categoryId = category }
}
