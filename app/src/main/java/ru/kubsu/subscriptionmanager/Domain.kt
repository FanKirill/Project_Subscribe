package ru.kubsu.subscriptionmanager

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

internal val russian = Locale.forLanguageTag("ru-RU")
internal val currencies = listOf("RUB", "USD", "EUR")
internal val periods = listOf("MONTH", "YEAR")

internal object Domain {
    private val pricePattern = Regex("""[0-9]{1,14}([,.][0-9]{1,2})?""")
    private val twelve = BigDecimal(12)
    private val hundred = BigDecimal(100)

    fun minorUnits(input: String): Long? {
        val normalized = input.trim().replace(" ", "").replace("\u00a0", "").replace("\u202f", "")
        if (!pricePattern.matches(normalized)) return null
        return normalized.replace(',', '.').toBigDecimal().movePointRight(2).longValueExact()
            .takeIf { it > 0 }
    }

    fun number(value: BigDecimal): String =
        DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(russian))
            .format(value.setScale(2, RoundingMode.HALF_UP))

    fun money(value: BigDecimal, currency: String = "RUB"): String =
        number(value) + "\u00a0" + when (currency) {
            "RUB" -> "₽"
            "USD" -> "$"
            "EUR" -> "€"
            else -> currency
        }

    fun amount(minorUnits: Long) = BigDecimal.valueOf(minorUnits, 2)

    fun validName(name: String) = name.isNotBlank() && name.length <= 80

    fun nextBilling(
        date: LocalDate,
        anchorDay: Int,
        period: String,
        firstAllowed: LocalDate
    ): LocalDate {
        if (date >= firstAllowed) return date
        val step = if (period == "YEAR") 12L else 1L
        val initialMonth = YearMonth.from(date)
        val months = ChronoUnit.MONTHS.between(initialMonth, YearMonth.from(firstAllowed))
        var month = initialMonth.plusMonths((months / step).coerceAtLeast(1L) * step)
        var candidate = month.atDay(anchorDay.coerceAtMost(month.lengthOfMonth()))
        if (candidate < firstAllowed) {
            month = month.plusMonths(step)
            candidate = month.atDay(anchorDay.coerceAtMost(month.lengthOfMonth()))
        }
        return candidate
    }

    fun reminderFor(
        date: LocalDate,
        anchorDay: Int,
        period: String,
        lastNotified: String,
        now: ZonedDateTime
    ): Pair<LocalDate, Long> {
        var payment = nextBilling(date, anchorDay, period, now.toLocalDate().plusDays(1))
        if (payment.toString() == lastNotified) {
            payment = nextBilling(payment, anchorDay, period, payment.plusDays(1))
        }
        val reminder = payment.minusDays(1).atTime(LocalTime.of(10, 0)).atZone(now.zone)
        return payment to maxOf(reminder.toInstant().toEpochMilli(), now.toInstant().toEpochMilli() + 1000)
    }

    fun canNotify(payment: LocalDate, lastNotified: String, now: ZonedDateTime): Boolean =
        payment.minusDays(1) == now.toLocalDate() && payment.toString() != lastNotified &&
            now.toLocalTime() >= LocalTime.of(10, 0)

    fun rubles(entry: AppDatabase.Subscription, rates: Map<String, BigDecimal>): BigDecimal? =
        if (entry.currency == "RUB") amount(entry.minorUnits)
        else rates[entry.currency]?.multiply(amount(entry.minorUnits))

    data class Totals(val year: BigDecimal, val excluded: Int, val categories: Map<Long, BigDecimal>) {
        val month get() = year.divide(twelve, 2, RoundingMode.HALF_UP)
        fun monthFor(id: Long) = categories.getValue(id).divide(twelve, 2, RoundingMode.HALF_UP)
        fun share(id: Long): BigDecimal = categories.getValue(id).multiply(hundred)
            .divide(year, 1, RoundingMode.HALF_UP)
    }

    fun totals(entries: List<AppDatabase.Subscription>, rates: Map<String, BigDecimal>): Totals {
        val annual = linkedMapOf<Long, BigDecimal>()
        var excluded = 0
        for (entry in entries) {
            val value = rubles(entry, rates)
            if (value == null) {
                excluded++
            } else {
                val year = if (entry.period == "YEAR") value else value.multiply(twelve)
                annual[entry.categoryId] = (annual[entry.categoryId] ?: BigDecimal.ZERO).add(year)
            }
        }
        return Totals(annual.values.fold(BigDecimal.ZERO, BigDecimal::add), excluded, annual)
    }

    fun csvCell(value: String, text: Boolean = false): String {
        val safe = if (text && value.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) {
            "'" + value
        } else value
        return if (safe.any { it in ";\r\n\"" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}
