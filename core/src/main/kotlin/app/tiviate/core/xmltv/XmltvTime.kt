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
        // A real calendar date: "20260231" used to roll over into March, shifting a whole guide.
        val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
        val monthDays = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (leap) 29 else 28
            else -> return null
        }
        if (day !in 1..monthDays || hour > 23 || minute > 59 || second > 60) return null

        // ±hhmm and ±hh:mm both read below ("+01:00" as some guide makers write it).
        while (i < last && value[i].isWhitespace()) i++
        val offsetMinutes = when {
            i >= last -> 0
            value.regionMatches(i, "UTC", 0, 3, ignoreCase = true) && i + 3 == last -> 0
            value.regionMatches(i, "GMT", 0, 3, ignoreCase = true) && i + 3 == last -> 0
            value[i] == 'Z' && i + 1 == last -> 0
            // ±hhmm, and the ±hh:mm some guides write. Anything after it is not a time:
            // "+0800junk" used to parse as +0800, and "+9999" as a 4-day shift.
            (value[i] == '+' || value[i] == '-') -> {
                val rest = value.substring(i + 1, last)
                val digits = when {
                    rest.length == 4 && rest.all(Char::isDigit) -> rest
                    rest.length == 5 && rest[2] == ':' && rest.removeRange(2, 3).all(Char::isDigit) -> rest.removeRange(2, 3)
                    else -> return null
                }
                val oh = digits.substring(0, 2).toInt()
                val om = digits.substring(2, 4).toInt()
                if (oh > 14 || om > 59 || (oh == 14 && om > 0)) return null
                (if (value[i] == '-') -1 else 1) * (oh * 60 + om)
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
