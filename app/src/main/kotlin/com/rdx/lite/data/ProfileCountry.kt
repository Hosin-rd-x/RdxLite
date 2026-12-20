// Ported from RDX VPN (shared/.../domain/config/ProfileCountry.kt). Foxy/Fastly host
// guessing is removed (Lite has no Foxy); name, country-name and emoji-flag rules are kept.
package com.rdx.lite.data

object ProfileCountry {
    private const val FIRST_INDICATOR = 0x1F1E6
    private const val LAST_INDICATOR = 0x1F1FF

    /** The country written in our own config names wins over anything else. */
    fun of(profile: VpnProfile): String? =
        fromName(profile.name)
            ?: profile.countryCode?.trim()?.uppercase()?.takeIf { it.length == 2 }
            ?: fromFlag(profile.name)

    /** A plain country name, English or Persian: "Germany", "آلمان". Whole-text match only. */
    fun fromCountryName(text: String?): String? {
        val key = normalize(text ?: return null)
        if (key.isEmpty()) return null
        return COUNTRY_NAMES[key] ?: NAME_TO_CODE[key]
    }

    private fun normalize(text: String): String = text
        .replace('\u064A', '\u06CC').replace('\u0643', '\u06A9').replace('\u200C', ' ')
        .replace(Regex("""[\p{So}\p{Sk}]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim().lowercase()

    private val COUNTRY_NAMES: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        val fa = java.util.Locale("fa")
        for (code in java.util.Locale.getISOCountries()) {
            val loc = java.util.Locale("", code)
            runCatching { loc.getDisplayCountry(java.util.Locale.ENGLISH) }.getOrNull()
                ?.let { n -> normalize(n).takeIf { it.isNotEmpty() && it != code.lowercase() }?.let { out[it] = code } }
            runCatching { loc.getDisplayCountry(fa) }.getOrNull()
                ?.let { n -> normalize(n).takeIf { it.isNotEmpty() && it != code.lowercase() }?.let { out[it] = code } }
        }
        out.putAll(EXTRA_NAMES)
        out
    }

    private val EXTRA_NAMES: Map<String, String> = mapOf(
        "united states of america" to "US", "u.s." to "US", "u.s.a." to "US",
        "czech republic" to "CZ", "south korea" to "KR", "türkiye" to "TR", "turkey" to "TR", "russia" to "RU",
        "uae" to "AE", "great britain" to "GB",
        "آمریکا" to "US", "امریکا" to "US", "ایالات متحده" to "US", "ایالات متحده آمریکا" to "US",
        "آلمان" to "DE", "ترکیه" to "TR", "هلند" to "NL", "سوئد" to "SE", "فنلاند" to "FI",
        "نروژ" to "NO", "انگلیس" to "GB", "انگلستان" to "GB", "بریتانیا" to "GB", "فرانسه" to "FR",
        "ژاپن" to "JP", "کانادا" to "CA", "ایرلند" to "IE", "سوئیس" to "CH", "اتریش" to "AT",
        "دانمارک" to "DK", "لهستان" to "PL", "اسپانیا" to "ES", "ایتالیا" to "IT", "سنگاپور" to "SG",
        "امارات" to "AE", "روسیه" to "RU", "هنگ کنگ" to "HK",
    )

    /** Country of an RDX-named config: `❖ RDX ❖ <Country> ⟫ <Protocol>`. A trailing number is ignored. */
    fun fromName(name: String): String? {
        val m = RDX_NAME.find(name) ?: return null
        val word = m.groupValues[1].trim()
            .replace(TRAILING_NUMBER, "")
            .trim()
            .lowercase()
        if (word.isEmpty()) return null
        NAME_TO_CODE[word]?.let { return it }
        val upper = word.uppercase()
        return upper.takeIf { it.length == 2 && it in KNOWN_CODES }
    }

    private val TRAILING_NUMBER = Regex("""\s*\d+$""")
    private val RDX_NAME = Regex("""❖\s*RDX\s*❖\s*([^⟫»|]+?)\s*(?:⟫|»|\||$)""", RegexOption.IGNORE_CASE)

    private val NAME_TO_CODE: Map<String, String> = mapOf(
        // CF configs (vpn.hosinrdx.ir) exit from our Stockholm server.
        "cf" to "SE", "cloudflare" to "SE",
        "sweden" to "SE", "stockholm" to "SE",
        "usa" to "US", "us" to "US", "america" to "US", "united states" to "US", "new york" to "US",
        "germany" to "DE", "frankfurt" to "DE",
        "turkey" to "TR", "türkiye" to "TR", "turkiye" to "TR", "istanbul" to "TR",
        "netherlands" to "NL", "holland" to "NL", "amsterdam" to "NL",
        "uk" to "GB", "united kingdom" to "GB", "england" to "GB", "london" to "GB",
        "france" to "FR", "paris" to "FR",
        "finland" to "FI", "helsinki" to "FI",
        "ireland" to "IE", "spain" to "ES", "italy" to "IT", "poland" to "PL",
        "austria" to "AT", "switzerland" to "CH", "norway" to "NO", "denmark" to "DK",
        "canada" to "CA", "japan" to "JP", "singapore" to "SG", "thailand" to "TH",
        "uae" to "AE", "dubai" to "AE", "russia" to "RU", "armenia" to "AM",
        "iran" to "IR", "india" to "IN", "hong kong" to "HK", "albania" to "AL",
        "romania" to "RO", "bulgaria" to "BG", "latvia" to "LV", "lithuania" to "LT",
        "estonia" to "EE", "czechia" to "CZ", "hungary" to "HU", "greece" to "GR",
        "australia" to "AU", "brazil" to "BR", "korea" to "KR", "south korea" to "KR",
    )

    private val KNOWN_CODES: Set<String> = NAME_TO_CODE.values.toSet()

    fun fromFlag(text: String): String? {
        var i = 0
        var previous = -1
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val letter = if (cp in FIRST_INDICATOR..LAST_INDICATOR) cp - FIRST_INDICATOR else -1
            if (letter >= 0 && previous >= 0) return "${'A' + previous}${'A' + letter}"
            previous = letter
            i += Character.charCount(cp)
        }
        return null
    }
}
