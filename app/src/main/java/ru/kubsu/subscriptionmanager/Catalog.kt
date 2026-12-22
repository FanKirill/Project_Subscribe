package ru.kubsu.subscriptionmanager

internal object Catalog {
    val categories = listOf("Работа", "Развлечения", "Семья")

    fun templates(): List<AppDatabase.Template> = listOf(
        entry("Яндекс Плюс", 399, "Яндекс ID → Подписки → Управлять → Отменить подписку."),
        entry("VK Музыка", 199, "Откройте настройки подписки в VK или в магазине, где она оформлена."),
        entry("Иви", 399, "Профиль → Подписка Иви → Управление подпиской → Отключить продление."),
        entry("Okko", 299, "Настройки → Подписки → Выберите подписку → Отключить автопродление."),
        entry("Wink", 299, "Профиль → Подписки → Управление → Отключить автопродление."),
        entry("KION", 249, "Профиль или Мой МТС → Подписки → Управление подпиской."),
        entry("START", 499, "Профиль → Управление подпиской → Отменить автопродление."),
        entry("Premier", 299, "Профиль → Подписки → Управление подпиской → Отключить."),
        entry("Литрес", 399, "Профиль → Подписки → Настройки подписки → Отключить продление."),
        entry("Яндекс 360", 249, "Яндекс ID → Подписки → Управление тарифом → Отключить продление."),
        entry("iCloud+", 1, "Настройки → Apple Account → iCloud → Управление планом.", "USD"),
        entry("Microsoft 365", 100, "https://account.microsoft.com/services", "USD", "YEAR")
    ).mapIndexed { index, template -> template.apply { id = index + 1L } }

    private fun entry(title: String, price: Int, instructions: String, code: String = "RUB",
                      billingPeriod: String = "MONTH") = AppDatabase.Template().apply {
        name = title
        minorUnits = price * 100L
        currency = code
        period = billingPeriod
        cancelInfo = instructions
    }
}
