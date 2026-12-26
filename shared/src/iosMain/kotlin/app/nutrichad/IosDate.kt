package app.nutrichad

import kotlin.time.Clock as KClock
import kotlin.time.Instant as KInstant
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate as KDate
import kotlinx.datetime.LocalDateTime as KDateTime
import kotlinx.datetime.LocalTime as KTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import platform.Foundation.*

typealias Locale = NSLocale

class LocalDate internal constructor(internal val value: KDate) : Comparable<LocalDate> {
    val year get() = value.year
    val monthValue get() = value.month.ordinal + 1
    val month get() = value.month
    val dayOfMonth get() = value.day
    val dayOfWeek get() = CoreDayOfWeek(value.dayOfWeek.ordinal + 1)
    fun plusDays(days: Long) = LocalDate(value.plus(days, DateTimeUnit.DAY))
    fun minusDays(days: Long) = plusDays(-days)
    fun plusWeeks(weeks: Long) = plusDays(weeks * 7)
    fun minusWeeks(weeks: Long) = plusWeeks(-weeks)
    fun plusMonths(months: Long) = LocalDate(value.plus(months, DateTimeUnit.MONTH))
    fun minusMonths(months: Long) = plusMonths(-months)
    fun withDayOfMonth(day: Int) = of(year, monthValue, day)
    fun lengthOfMonth() = withDayOfMonth(1).plusMonths(1).minusDays(1).dayOfMonth
    fun atTime(time: LocalTime) = CoreLocalDateTime(KDateTime(value, time.value))
    fun format(formatter: DateTimeFormatter): String {
        val utc = atTime(LocalTime.ofSecondOfDay(0)).atZone(ZoneId.of("UTC"))
        return formatter.format(utc.toInstant(), ZoneId.of("UTC"))
    }
    override fun compareTo(other: LocalDate) = value.compareTo(other.value)
    override fun equals(other: Any?) = other is LocalDate && value == other.value
    override fun hashCode() = value.hashCode()
    override fun toString() = value.toString()
    companion object {
        fun parse(text: String) = LocalDate(KDate.parse(text))
        fun of(year: Int, month: Int, day: Int) = LocalDate(KDate(year, month, day))
        fun now(clock: Clock = Clock.systemUTC().withZone(ZoneId.systemDefault())) =
            LocalDate(KInstant.fromEpochMilliseconds(clock.millis()).toLocalDateTime(clock.zone.value).date)
    }
}
data class CoreDayOfWeek(val value: Int)

class LocalTime internal constructor(internal val value: KTime) : Comparable<LocalTime> {
    val hour get() = value.hour
    val minute get() = value.minute
    val second get() = value.second
    val nano get() = value.nanosecond
    fun toSecondOfDay() = hour * 3600 + minute * 60 + second
    override fun compareTo(other: LocalTime) = value.compareTo(other.value)
    override fun equals(other: Any?) = other is LocalTime && value == other.value
    override fun hashCode() = value.hashCode()
    override fun toString(): String {
        fun Int.two() = toString().padStart(2, '0')
        val hm = hour.two() + ":" + minute.two()
        if (second == 0 && nano == 0) return hm
        val hms = hm + ":" + second.two()
        if (nano == 0) return hms
        val places = when { nano % 1_000_000 == 0 -> 3; nano % 1_000 == 0 -> 6; else -> 9 }
        return hms + "." + nano.toString().padStart(9, '0').take(places)
    }
    companion object {
        fun parse(text: String) = LocalTime(KTime.parse(text))
        fun ofSecondOfDay(seconds: Long): LocalTime {
            require(seconds in 0 until 86400)
            return LocalTime(KTime((seconds / 3600).toInt(), (seconds / 60 % 60).toInt(), (seconds % 60).toInt()))
        }
    }
}

class ZoneId internal constructor(internal val value: TimeZone, val id: String = value.id) {
    companion object {
        fun of(id: String) = ZoneId(TimeZone.of(id), id)
        fun systemDefault() = ZoneId(TimeZone.currentSystemDefault())
    }
}
class Clock internal constructor(private val now: () -> Long, internal val zone: ZoneId) {
    fun millis() = now()
    fun withZone(zone: ZoneId) = Clock(now, zone)
    companion object {
        fun systemUTC() = Clock({ KClock.System.now().toEpochMilliseconds() }, ZoneId.of("UTC"))
    }
}
class Instant internal constructor(internal val value: KInstant) : Comparable<Instant> {
    fun atZone(zone: ZoneId) = CoreZonedDateTime(this, zone)
    fun toEpochMilli() = value.toEpochMilliseconds()
    override fun compareTo(other: Instant) = value.compareTo(other.value)
    override fun equals(other: Any?) = other is Instant && value == other.value
    override fun hashCode() = value.hashCode()
    companion object {
        fun ofEpochMilli(ms: Long) = Instant(KInstant.fromEpochMilliseconds(ms))
        fun now() = Instant(KClock.System.now())
    }
}

class CoreLocalDateTime internal constructor(private val value: KDateTime) {
    fun atZone(zone: ZoneId) = CoreZonedDateTime(Instant(value.toInstant(zone.value)), zone)
}
class OffsetDateTime internal constructor(private val value: KDateTime, val offset: UtcOffset) {
    fun toLocalDate() = LocalDate(value.date)
    fun toLocalTime() = LocalTime(value.time)
    fun toInstant() = Instant(value.toInstant(offset))
    private fun withTime(hour: Int = value.hour, minute: Int = value.minute, second: Int = value.second,
                         nano: Int = value.nanosecond) = OffsetDateTime(KDateTime(value.date, KTime(hour,minute,second,nano)),offset)
    fun withHour(hour: Int) = withTime(hour = hour)
    fun withMinute(minute: Int) = withTime(minute = minute)
    fun withSecond(second: Int) = withTime(second = second)
    fun withNano(nano: Int) = withTime(nano = nano)
    override fun toString() = "${toLocalDate()}T${toLocalTime()}$offset"
    companion object {
        private val pattern = Regex("""^(.*T\d{2}:\d{2}(?::\d{2}(?:\.\d{1,9})?)?)(Z|[+-]\d{2}(?::?\d{2}(?::?\d{2})?)?)$""")
        fun parse(text: String): OffsetDateTime {
            val match = pattern.matchEntire(text) ?: throw IllegalArgumentException("Invalid offset date-time")
            return OffsetDateTime(KDateTime.parse(match.groupValues[1]), UtcOffset.parse(match.groupValues[2]))
        }
    }
}
class CoreZonedDateTime internal constructor(private val instant: Instant, val zone: ZoneId) {
    private val t get() = instant.value.toLocalDateTime(zone.value)
    val offset get() = zone.value.offsetAt(instant.value)
    val second get() = t.second
    val nano get() = t.nanosecond
    fun toInstant() = instant
    fun toOffsetDateTime() = OffsetDateTime(t, offset)
    fun plusMinutes(minutes: Long) = CoreZonedDateTime(Instant(instant.value + minutes.minutes), zone)
    private fun time(second: Int, nano: Int): CoreZonedDateTime {
        val local = KDateTime(t.date, KTime(t.hour, t.minute, second, nano))
        val fixed = local.toInstant(offset)
        return CoreZonedDateTime(Instant(if (zone.value.offsetAt(fixed) == offset) fixed else local.toInstant(zone.value)), zone)
    }
    fun withSecond(second: Int) = time(second, nano)
    fun withNano(nano: Int) = time(second, nano)
    fun format(formatter: DateTimeFormatter) = formatter.format(instant, zone)
}

class DateTimeFormatter private constructor(private val pattern: String, private val locale: Locale) {
    fun format(instant: Instant, zone: ZoneId): String = NSDateFormatter().apply {
        this.locale = this@DateTimeFormatter.locale
        timeZone = NSTimeZone.timeZoneWithName(zone.id) ?: NSTimeZone.timeZoneForSecondsFromGMT(zone.value.offsetAt(instant.value).totalSeconds.toLong())
        dateFormat = pattern
    }.stringFromDate(NSDate(timeIntervalSinceReferenceDate = instant.toEpochMilli() / 1000.0 - 978307200.0))
    companion object {
        fun ofPattern(pattern: String, locale: Locale = NSLocale.currentLocale) =
            DateTimeFormatter(pattern, locale)
    }
}
