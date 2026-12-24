package com.bitchat.android.ui.globe

/**
 * 100% offline place index (Russian + English): Russian republics, regions, major cities,
 * CIS & world capitals + merges with bundled Natural Earth [LandData.City].
 * Zero network requests -> zero IP/query/location leaks.
 */
data class OfflinePlace(
    val name: String,
    val region: String,
    val lat: Double,
    val lon: Double,
    val precision: Int, // 3 = republic/region, 4-5 = city
    val aliases: String = "",
)

object OfflinePlaceIndex {
    private val curated: List<OfflinePlace> = listOf(
        // Крупнейшие города и столицы РФ
        OfflinePlace("Москва", "Россия", 55.7558, 37.6173, 4, "moscow msk мск"),
        OfflinePlace("Санкт-Петербург", "Россия", 59.9343, 30.3351, 4, "spb piter питер спб saint petersburg ленинград"),
        OfflinePlace("Новосибирск", "Новосибирская область", 55.0084, 82.9357, 4, "novosibirsk нск"),
        OfflinePlace("Екатеринбург", "Свердловская область", 56.8389, 60.6057, 4, "ekaterinburg екб урал"),
        OfflinePlace("Казань", "Республика Татарстан", 55.7961, 49.1064, 4, "kazan татарстан"),
        OfflinePlace("Нижний Новгород", "Нижегородская область", 56.2965, 43.9361, 4, "nizhny novgorod нн"),
        OfflinePlace("Челябинск", "Челябинская область", 55.1644, 61.4368, 4, "chelyabinsk"),
        OfflinePlace("Красноярск", "Красноярский край", 56.0153, 92.8932, 4, "krasnoyarsk"),
        OfflinePlace("Самара", "Самарская область", 53.1959, 50.1002, 4, "samara"),
        OfflinePlace("Уфа", "Республика Башкортостан", 54.7388, 55.9721, 4, "ufa башкирия башкортостан"),
        OfflinePlace("Ростов-на-Дону", "Ростовская область", 47.2357, 39.7015, 4, "rostov ростов"),
        OfflinePlace("Омск", "Омская область", 54.9885, 73.3242, 4, "omsk"),
        OfflinePlace("Краснодар", "Краснодарский край", 45.0355, 38.9753, 4, "krasnodar кубань"),
        OfflinePlace("Воронеж", "Воронежская область", 51.6608, 39.2003, 4, "voronezh"),
        OfflinePlace("Пермь", "Пермский край", 58.0105, 56.2502, 4, "perm"),
        OfflinePlace("Волгоград", "Волгоградская область", 48.7080, 44.5133, 4, "volgograd"),
        OfflinePlace("Саратов", "Саратовская область", 51.5336, 46.0343, 4, "saratov"),
        OfflinePlace("Тюмень", "Тюменская область", 57.1522, 65.5272, 4, "tyumen"),
        OfflinePlace("Тольятти", "Самарская область", 53.5078, 49.4204, 5, "tolyatti"),
        OfflinePlace("Барнаул", "Алтайский край", 53.3548, 83.7698, 4, "barnaul алтай"),
        OfflinePlace("Ижевск", "Удмуртская Республика", 56.8519, 53.2045, 4, "izhevsk удмуртия"),
        OfflinePlace("Махачкала", "Республика Дагестан", 42.9849, 47.5047, 4, "makhachkala дагестан"),
        OfflinePlace("Хабаровск", "Хабаровский край", 48.4827, 135.0838, 4, "khabarovsk"),
        OfflinePlace("Ульяновск", "Ульяновская область", 54.3142, 48.4031, 4, "ulyanovsk"),
        OfflinePlace("Иркутск", "Иркутская область", 52.2870, 104.3050, 4, "irkutsk байкал"),
        OfflinePlace("Владивосток", "Приморский край", 43.1155, 131.8855, 4, "vladivostok приморье"),
        OfflinePlace("Ярославль", "Ярославская область", 57.6261, 39.8845, 4, "yaroslavl"),
        OfflinePlace("Кемерово", "Кемеровская область", 55.3547, 86.0873, 4, "kemerovo кузбасс"),
        OfflinePlace("Томск", "Томская область", 56.4977, 84.9744, 4, "tomsk"),
        OfflinePlace("Набережные Челны", "Республика Татарстан", 55.7436, 52.3958, 5, "chelny челны"),
        OfflinePlace("Ставрополь", "Ставропольский край", 45.0445, 41.9690, 4, "stavropol"),
        OfflinePlace("Оренбург", "Оренбургская область", 51.7682, 55.0970, 4, "orenburg"),
        OfflinePlace("Новокузнецк", "Кемеровская область", 53.7596, 87.1216, 4, "novokuznetsk"),
        OfflinePlace("Рязань", "Рязанская область", 54.6292, 39.7364, 4, "ryazan"),
        OfflinePlace("Балашиха", "Московская область", 55.7963, 37.9382, 5, "balashikha"),
        OfflinePlace("Пенза", "Пензенская область", 53.1951, 45.0183, 4, "penza"),
        OfflinePlace("Чебоксары", "Чувашская Республика", 56.1439, 47.2489, 4, "cheboksary чувашия"),
        OfflinePlace("Липецк", "Липецкая область", 52.6088, 39.5992, 4, "lipetsk"),
        OfflinePlace("Калининград", "Калининградская область", 54.7104, 20.4522, 4, "kaliningrad кёнигсберг"),
        OfflinePlace("Астрахань", "Астраханская область", 46.3479, 48.0336, 4, "astrakhan"),
        OfflinePlace("Тула", "Тульская область", 54.1931, 37.6173, 4, "tula"),
        OfflinePlace("Киров", "Кировская область", 58.6036, 49.6680, 4, "kirov вятка"),
        OfflinePlace("Сочи", "Краснодарский край", 43.5855, 39.7231, 4, "sochi"),
        OfflinePlace("Курск", "Курская область", 51.7304, 36.1926, 4, "kursk"),
        OfflinePlace("Улан-Удэ", "Республика Бурятия", 51.8348, 107.5845, 4, "ulan-ude бурятия"),
        OfflinePlace("Тверь", "Тверская область", 56.8587, 35.9176, 4, "tver"),
        OfflinePlace("Магнитогорск", "Челябинская область", 53.4072, 58.9791, 5, "magnitogorsk"),
        OfflinePlace("Сургут", "ХМАО — Югра", 61.2540, 73.3962, 4, "surgut югра хмао"),
        OfflinePlace("Брянск", "Брянская область", 53.2436, 34.3634, 4, "bryansk"),
        OfflinePlace("Иваново", "Ивановская область", 57.0004, 40.9739, 4, "ivanovo"),
        OfflinePlace("Якутск", "Республика Саха (Якутия)", 62.0355, 129.6755, 4, "yakutsk якутия саха"),
        OfflinePlace("Владимир", "Владимирская область", 56.1291, 40.4066, 4, "vladimir"),
        OfflinePlace("Симферополь", "Республика Крым", 44.9521, 34.1024, 4, "simferopol крым"),
        OfflinePlace("Севастополь", "Россия", 44.6167, 33.5254, 4, "sevastopol крым"),
        OfflinePlace("Белгород", "Белгородская область", 50.5954, 36.5873, 4, "belgorod"),
        OfflinePlace("Нижний Тагил", "Свердловская область", 57.9101, 59.9813, 5, "tagil"),
        OfflinePlace("Калуга", "Калужская область", 54.5138, 36.2612, 4, "kaluga"),
        OfflinePlace("Чита", "Забайкальский край", 52.0336, 113.5011, 4, "chita забайкалье"),
        OfflinePlace("Грозный", "Чеченская Республика", 43.3184, 45.6981, 4, "grozny чечня"),
        OfflinePlace("Волжский", "Волгоградская область", 48.7854, 44.7759, 5, "volzhsky"),
        OfflinePlace("Смоленск", "Смоленская область", 54.7826, 32.0453, 4, "smolensk"),
        OfflinePlace("Саранск", "Республика Мордовия", 54.1874, 45.1839, 4, "saransk мордовия"),
        OfflinePlace("Вологда", "Вологодская область", 59.2205, 39.8915, 4, "vologda"),
        OfflinePlace("Курган", "Курганская область", 55.4410, 65.3411, 4, "kurgan"),
        OfflinePlace("Орёл", "Орловская область", 52.9651, 36.0785, 4, "orel орел"),
        OfflinePlace("Архангельск", "Архангельская область", 64.5399, 40.5158, 4, "arkhangelsk поморье"),
        OfflinePlace("Владикавказ", "Северная Осетия", 43.0246, 44.6818, 4, "vladikavkaz осетия алания"),
        OfflinePlace("Йошкар-Ола", "Республика Марий Эл", 56.6316, 47.8862, 4, "yoshkar-ola марий эл"),
        OfflinePlace("Мурманск", "Мурманская область", 68.9585, 33.0827, 4, "murmansk"),
        OfflinePlace("Тамбов", "Тамбовская область", 52.7212, 41.4523, 4, "tambov"),
        OfflinePlace("Петрозаводск", "Республика Карелия", 61.7850, 34.3469, 4, "petrozavodsk карелия"),
        OfflinePlace("Кострома", "Костромская область", 57.7679, 40.9269, 4, "kostroma"),
        OfflinePlace("Нальчик", "Кабардино-Балкария", 43.4853, 43.6071, 4, "nalchik кбр"),
        OfflinePlace("Сыктывкар", "Республика Коми", 61.6688, 50.8364, 4, "syktyvkar коми"),
        OfflinePlace("Благовещенск", "Амурская область", 50.2907, 127.5272, 4, "blagoveshchensk"),
        OfflinePlace("Великий Новгород", "Новгородская область", 58.5229, 31.2698, 4, "novgorod"),
        OfflinePlace("Псков", "Псковская область", 57.8194, 28.3318, 4, "pskov"),
        OfflinePlace("Абакан", "Республика Хакасия", 53.7212, 91.4424, 4, "abakan хакасия"),
        OfflinePlace("Петропавловск-Камчатский", "Камчатский край", 53.0243, 158.6435, 4, "kamchatka камчатка"),
        OfflinePlace("Южно-Сахалинск", "Сахалинская область", 46.9591, 142.7380, 4, "sakhalin сахалин"),
        OfflinePlace("Майкоп", "Республика Адыгея", 44.6098, 40.1006, 4, "maykop адыгея"),
        OfflinePlace("Элиста", "Республика Калмыкия", 46.3078, 44.2558, 4, "elista калмыкия"),
        OfflinePlace("Черкесск", "Карачаево-Черкесия", 44.2233, 42.0578, 4, "cherkessk кчр"),
        OfflinePlace("Магас", "Республика Ингушетия", 43.1667, 44.8000, 4, "magas назрань ингушетия"),
        OfflinePlace("Кызыл", "Республика Тыва", 51.7191, 94.4378, 4, "kyzyl тыва тува"),
        OfflinePlace("Горно-Алтайск", "Республика Алтай", 51.9581, 85.9603, 4, "altai алтай"),
        OfflinePlace("Магадан", "Магаданская область", 59.5612, 150.8301, 4, "magadan"),
        OfflinePlace("Салехард", "ЯНАО", 66.5299, 66.6145, 4, "salekhard ямал янао"),
        OfflinePlace("Ханты-Мансийск", "ХМАО — Югра", 61.0032, 69.0189, 4, "khanty югра"),

        // Республики и регионы РФ (поиск по названию республики/края)
        OfflinePlace("Республика Татарстан", "Приволжье, РФ", 55.55, 50.80, 3, "татарстан татария tatarstan"),
        OfflinePlace("Республика Башкортостан", "Приволжье, РФ", 54.40, 56.50, 3, "башкортостан башкирия bashkortostan"),
        OfflinePlace("Республика Дагестан", "Северный Кавказ, РФ", 42.98, 47.00, 3, "дагестан dagestan"),
        OfflinePlace("Чеченская Республика", "Северный Кавказ, РФ", 43.32, 45.70, 3, "чечня chechnya"),
        OfflinePlace("Республика Крым", "Юг, РФ", 45.25, 34.40, 3, "крым crimea"),
        OfflinePlace("Республика Саха (Якутия)", "Дальний Восток, РФ", 63.00, 129.00, 2, "якутия саха yakutia"),
        OfflinePlace("Республика Бурятия", "Дальний Восток, РФ", 53.50, 109.50, 3, "бурятия buryatia"),
        OfflinePlace("Республика Карелия", "Северо-Запад, РФ", 63.10, 33.00, 3, "карелия karelia"),
        OfflinePlace("Республика Коми", "Северо-Запад, РФ", 64.00, 54.00, 3, "коми komi"),
        OfflinePlace("Удмуртская Республика", "Приволжье, РФ", 57.10, 53.00, 3, "удмуртия udmurtia"),
        OfflinePlace("Чувашская Республика", "Приволжье, РФ", 55.55, 47.20, 3, "чувашия chuvashia"),
        OfflinePlace("Республика Мордовия", "Приволжье, РФ", 54.40, 44.40, 3, "мордовия mordovia"),
        OfflinePlace("Республика Марий Эл", "Приволжье, РФ", 56.70, 47.90, 3, "марий эл mari el"),
        OfflinePlace("Северная Осетия — Алания", "Северный Кавказ, РФ", 43.05, 44.30, 3, "осетия алания ossetia"),
        OfflinePlace("Кабардино-Балкария", "Северный Кавказ, РФ", 43.50, 43.60, 3, "кабардино балкария кбр"),
        OfflinePlace("Карачаево-Черкесия", "Северный Кавказ, РФ", 43.90, 41.80, 3, "карачаево черкесия кчр"),
        OfflinePlace("Республика Ингушетия", "Северный Кавказ, РФ", 43.20, 44.85, 3, "ингушетия ingushetia"),
        OfflinePlace("Республика Адыгея", "Юг, РФ", 44.60, 40.10, 3, "адыгея adygea"),
        OfflinePlace("Республика Калмыкия", "Юг, РФ", 46.50, 45.20, 3, "калмыкия kalmykia"),
        OfflinePlace("Республика Алтай", "Сибирь, РФ", 50.80, 86.90, 3, "алтай altai"),
        OfflinePlace("Республика Тыва", "Сибирь, РФ", 51.70, 94.50, 3, "тыва тува tuva"),
        OfflinePlace("Республика Хакасия", "Сибирь, РФ", 53.50, 90.50, 3, "хакасия khakassia"),
        OfflinePlace("Краснодарский край", "Юг, РФ", 45.05, 39.00, 3, "кубань краснодарский"),
        OfflinePlace("Московская область", "Центр, РФ", 55.65, 37.90, 3, "подмосковье мо"),
        OfflinePlace("Ленинградская область", "Северо-Запад, РФ", 60.00, 31.20, 3, "ленобласть ло"),

        // СНГ и ближнее зарубежье
        OfflinePlace("Минск", "Беларусь", 53.9006, 27.5590, 4, "minsk белоруссия беларусь"),
        OfflinePlace("Гомель", "Беларусь", 52.4345, 30.9754, 4, "gomel"),
        OfflinePlace("Брест", "Беларусь", 52.0976, 23.7341, 4, "brest"),
        OfflinePlace("Астана", "Казахстан", 51.1694, 71.4491, 4, "astana казахстан"),
        OfflinePlace("Алматы", "Казахстан", 43.2220, 76.8512, 4, "almaty алмата казахстан"),
        OfflinePlace("Шымкент", "Казахстан", 42.3417, 69.5901, 4, "shymkent"),
        OfflinePlace("Караганда", "Казахстан", 49.8047, 73.1094, 4, "karaganda"),
        OfflinePlace("Киев", "Украина", 50.4501, 30.5234, 4, "kyiv kiev украина"),
        OfflinePlace("Харьков", "Украина", 49.9935, 36.2304, 4, "kharkiv"),
        OfflinePlace("Одесса", "Украина", 46.4825, 30.7233, 4, "odessa"),
        OfflinePlace("Ташкент", "Узбекистан", 41.2995, 69.2401, 4, "tashkent узбекистан"),
        OfflinePlace("Самарканд", "Узбекистан", 39.6542, 66.9597, 4, "samarkand"),
        OfflinePlace("Бишкек", "Кыргызстан", 42.8746, 74.5698, 4, "bishkek киргизия кыргызстан"),
        OfflinePlace("Душанбе", "Таджикистан", 38.5598, 68.7870, 4, "dushanbe таджикистан"),
        OfflinePlace("Ереван", "Армения", 40.1792, 44.4991, 4, "yerevan армения"),
        OfflinePlace("Тбилиси", "Грузия", 41.7151, 44.8271, 4, "tbilisi грузия"),
        OfflinePlace("Батуми", "Грузия", 41.6168, 41.6367, 4, "batumi"),
        OfflinePlace("Баку", "Азербайджан", 40.4093, 49.8671, 4, "baku азербайджан"),
        OfflinePlace("Кишинёв", "Молдова", 47.0105, 28.8638, 4, "chisinau кишинев молдова"),

        // Крупнейшие города мира
        OfflinePlace("Дубай", "ОАЭ", 25.2048, 55.2708, 4, "dubai uae оаэ"),
        OfflinePlace("Абу-Даби", "ОАЭ", 24.4539, 54.3773, 4, "abu dhabi"),
        OfflinePlace("Стамбул", "Турция", 41.0082, 28.9784, 4, "istanbul турция"),
        OfflinePlace("Анталья", "Турция", 36.8969, 30.7133, 4, "antalya анталия"),
        OfflinePlace("Анкара", "Турция", 39.9334, 32.8597, 4, "ankara"),
        OfflinePlace("Лондон", "Великобритания", 51.5074, -0.1278, 4, "london uk англия"),
        OfflinePlace("Берлин", "Германия", 52.5200, 13.4050, 4, "berlin германия"),
        OfflinePlace("Мюнхен", "Германия", 48.1351, 11.5820, 4, "munich"),
        OfflinePlace("Париж", "Франция", 48.8566, 2.3522, 4, "paris франция"),
        OfflinePlace("Мадрид", "Испания", 40.4168, -3.7038, 4, "madrid испания"),
        OfflinePlace("Барселона", "Испания", 41.3874, 2.1686, 4, "barcelona"),
        OfflinePlace("Рим", "Италия", 41.9028, 12.4964, 4, "rome италия"),
        OfflinePlace("Милан", "Италия", 45.4642, 9.1900, 4, "milan"),
        OfflinePlace("Амстердам", "Нидерланды", 52.3676, 4.9041, 4, "amsterdam голландия"),
        OfflinePlace("Прага", "Чехия", 50.0755, 14.4378, 4, "prague чехия"),
        OfflinePlace("Варшава", "Польша", 52.2297, 21.0122, 4, "warsaw польша"),
        OfflinePlace("Белград", "Сербия", 44.7866, 20.4489, 4, "belgrade сербия"),
        OfflinePlace("Вена", "Австрия", 48.2082, 16.3738, 4, "vienna австрия"),
        OfflinePlace("Токио", "Япония", 35.6762, 139.6503, 4, "tokyo япония"),
        OfflinePlace("Сеул", "Южная Корея", 37.5665, 126.9780, 4, "seoul корея"),
        OfflinePlace("Пекин", "Китай", 39.9042, 116.4074, 4, "beijing китай"),
        OfflinePlace("Шанхай", "Китай", 31.2304, 121.4737, 4, "shanghai"),
        OfflinePlace("Гонконг", "Китай", 22.3193, 114.1694, 4, "hong kong"),
        OfflinePlace("Сингапур", "Сингапур", 1.3521, 103.8198, 4, "singapore"),
        OfflinePlace("Бангкок", "Таиланд", 13.7563, 100.5018, 4, "bangkok таиланд"),
        OfflinePlace("Пхукет", "Таиланд", 7.8804, 98.3923, 4, "phuket"),
        OfflinePlace("Бали", "Индонезия", -8.4095, 115.1889, 3, "bali денпасар индонезия"),
        OfflinePlace("Нью-Йорк", "США", 40.7128, -74.0060, 4, "new york nyc сша usa"),
        OfflinePlace("Лос-Анджелес", "США", 34.0522, -118.2437, 4, "los angeles la"),
        OfflinePlace("Сан-Франциско", "США", 37.7749, -122.4194, 4, "san francisco sf"),
        OfflinePlace("Майами", "США", 25.7617, -80.1918, 4, "miami"),
        OfflinePlace("Торонто", "Канада", 43.6532, -79.3832, 4, "toronto канада"),
        OfflinePlace("Сидней", "Австралия", -33.8688, 151.2093, 4, "sydney австралия"),
        OfflinePlace("Буэнос-Айрес", "Аргентина", -34.6037, -58.3816, 4, "buenos aires аргентина"),
        OfflinePlace("Рио-де-Жанейро", "Бразилия", -22.9068, -43.1729, 4, "rio бразилия"),
    )

    /**
     * Instant offline autocomplete search over curated RU/CIS/world places + Natural Earth cities.
     * Zero network requests.
     */
    fun search(query: String, worldCities: List<LandData.City>, limit: Int = 8): List<OfflinePlace> {
        val q = query.trim().lowercase().replace('ё', 'е')
        if (q.length < 2) return emptyList()

        val results = mutableListOf<Pair<Int, OfflinePlace>>()
        val seenCoords = ArrayList<Pair<Double, Double>>()

        fun isDuplicateCoord(lat: Double, lon: Double): Boolean =
            seenCoords.any { (eLat, eLon) ->
                kotlin.math.abs(eLat - lat) < 0.35 && kotlin.math.abs(eLon - lon) < 0.35
            }

        for (place in curated) {
            val nameNorm = place.name.lowercase().replace('ё', 'е')
            val regionNorm = place.region.lowercase().replace('ё', 'е')
            val aliasNorm = place.aliases.lowercase().replace('ё', 'е')
            val score = when {
                nameNorm == q -> 0
                nameNorm.startsWith(q) -> 1
                aliasNorm.split(' ').any { it.startsWith(q) } -> 2
                nameNorm.contains(q) -> 3
                regionNorm.startsWith(q) -> 4
                regionNorm.contains(q) || aliasNorm.contains(q) -> 5
                else -> -1
            }
            if (score >= 0) {
                results.add(score to place)
                seenCoords.add(place.lat to place.lon)
            }
        }

        for (city in worldCities) {
            val cNorm = city.name.lowercase().replace('ё', 'е')
            val score = when {
                cNorm == q -> 1
                cNorm.startsWith(q) -> 3
                cNorm.contains(q) -> 6
                else -> -1
            }
            if (score >= 0 && !isDuplicateCoord(city.lat.toDouble(), city.lon.toDouble())) {
                results.add(
                    score to OfflinePlace(
                        name = city.name,
                        region = if (city.capital) "Столица" else "Город",
                        lat = city.lat.toDouble(),
                        lon = city.lon.toDouble(),
                        precision = 4,
                    )
                )
                seenCoords.add(city.lat.toDouble() to city.lon.toDouble())
            }
        }

        return results
            .sortedWith(compareBy<Pair<Int, OfflinePlace>> { it.first }.thenBy { it.second.name.length })
            .take(limit)
            .map { it.second }
    }
}
