package ru.kubsu.subscriptionmanager

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.GET
import java.io.InputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

internal interface CentralBank {
    @GET("scripts/XML_daily.asp")
    fun daily(): Call<ResponseBody>
}

internal class Rates(private val context: Context, private val store: Store) {
    private val preferences = context.getSharedPreferences("rate_status", Context.MODE_PRIVATE)

    private val bank by lazy {
        val client = OkHttpClient.Builder()
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        Retrofit.Builder().baseUrl("https://www.cbr.ru/").client(client)
            .build().create(CentralBank::class.java)
    }

    val lastAttemptFailed get() = preferences.getBoolean("failed", false)

    @Synchronized fun refresh(force: Boolean = false): Boolean {
        val lastFetch = store.rates().minOfOrNull { it.fetchedAt } ?: 0L
        if (!force && lastFetch > System.currentTimeMillis() - TimeUnit.HOURS.toMillis(24) &&
            !lastAttemptFailed) return true
        val success = runCatching {
            val response = bank.daily().execute()
            if (!response.isSuccessful) {
                response.errorBody()?.close()
                error("Ответ ЦБ: " + response.code())
            }
            val entries = requireNotNull(response.body()).use { body ->
                parse(body.byteStream(), System.currentTimeMillis())
            }
            store.saveRates(entries)
        }.isSuccess
        preferences.edit().putBoolean("failed", !success).apply()
        return success
    }

    fun scheduleRefresh() {
        val request = PeriodicWorkRequestBuilder<RateWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "daily-cbr-rates", ExistingPeriodicWorkPolicy.KEEP, request
        )
    }

    companion object {
        internal fun parse(input: InputStream, fetchedAt: Long): List<AppDatabase.Rate> {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            parser.setInput(input, null)
            var day: LocalDate? = null
            var currency = ""
            var nominal = ""
            var value = ""
            var perUnit = ""
            val entries = linkedMapOf<String, AppDatabase.Rate>()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "ValCurs" -> day = LocalDate.parse(parser.getAttributeValue(null, "Date"),
                            DateTimeFormatter.ofPattern("dd.MM.uuuu"))
                        "Valute" -> { currency = ""; nominal = ""; value = ""; perUnit = "" }
                        "CharCode" -> currency = parser.nextText().trim()
                        "Nominal" -> nominal = parser.nextText().trim()
                        "Value" -> value = parser.nextText().trim()
                        "VunitRate" -> perUnit = parser.nextText().trim()
                    }
                } else if (event == XmlPullParser.END_TAG && parser.name == "Valute" &&
                    currency in listOf("USD", "EUR")) {
                    val decimals = perUnit.replace(',', '.').toBigDecimalOrNull() ?:
                        value.replace(',', '.').toBigDecimal()
                            .divide(nominal.toBigDecimal(), 12, RoundingMode.HALF_UP)
                    require(decimals > BigDecimal.ZERO)
                    entries[currency] = AppDatabase.Rate().apply {
                        this.currency = currency
                        rubles = decimals.stripTrailingZeros().toPlainString()
                        effectiveDate = requireNotNull(day).toString()
                        this.fetchedAt = fetchedAt
                    }
                }
                event = parser.next()
            }
            require(entries.size == 2) { "В ответе ЦБ отсутствует курс USD или EUR" }
            return entries.values.toList()
        }
    }
}

class RateWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result =
        if ((applicationContext as SubscriptionsApp).rates.refresh()) Result.success()
        else Result.retry()
}
