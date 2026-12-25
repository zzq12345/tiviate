package app.tiviate.core.xmltv

/**
 * Parses XMLTV timestamps (`YYYYMMDDhhmm[ss] [±hhmm]`) to epoch milliseconds.
 * Implemented without java.time so it runs on API 23 without desugaring.
 */
object XmltvTime {

    fun parse(value: String): Long? {
        var first = 0
        var last = value.length
        while (first < last && value[first].isWhitespace()) first++
        while (last > first && value[last - 1].isWhitespace()) last--
        var i = first
        while (i < last && value[i].isDigit()) i++
        val digits = i - first
        if (digits != 12 && digits != 14) return null
        fun num(offset: Int, length: Int): Int {
            var n = 0
            for (j in offset until offset + length) n = n * 10 + (value[first + j] - '0')
            return n
        }
        val year = num(0, 4)
        val month = num(4, 2)
        val day = num(6, 2)
        val hour = num(8, 2)
        val minute = num(10, 2)
        val second = if (digits == 14) num(12, 2) else 0
        if (month !in 1..12 || day !in 1..31 || hour > 23 || minute > 59 || second > 60) return null

        while (i < last && value[i].isWhitespace()) i++
        val offsetMinutes = when {
            i >= last -> 0
            value.regionMatches(i, "UTC", 0, 3, ignoreCase = true) && i + 3 == last -> 0
            value.regionMatches(i, "GMT", 0, 3, ignoreCase = true) && i + 3 == last -> 0
            value[i] == 'Z' && i + 1 == last -> 0
            (value[i] == '+' || value[i] == '-') && last - i >= 5 &&
                value[i + 1].isDigit() && value[i + 2].isDigit() && value[i + 3].isDigit() && value[i + 4].isDigit() -> {
                val sign = if (value[i] == '-') -1 else 1
                sign * (((value[i + 1] - '0') * 10 + (value[i + 2] - '0')) * 60 +
                    (value[i + 3] - '0') * 10 + (value[i + 4] - '0'))
            }
            else -> return null
        }
        val days = daysFromCivil(year, month, day)
        val localSeconds = days * 86_400L + hour * 3_600L + minute * 60L + second
        return (localSeconds - offsetMinutes * 60L) * 1_000L
    }

    /** Days since 1970-01-01 for a proleptic Gregorian date (H. Hinnant's algorithm). */
    private fun daysFromCivil(y: Int, m: Int, d: Int): Long {
        val yy = if (m <= 2) y - 1 else y
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val mp = (m + 9) % 12
        val doy = (153 * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }
}
