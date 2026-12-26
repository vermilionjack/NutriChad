package app.nutrichad

import com.ionspin.kotlin.bignum.integer.BigInteger

enum class DecimalRounding { HalfUp }
val UiHalfUp: DecimalRounding get() = DecimalRounding.HalfUp

/** The subset of JVM BigDecimal used by NutriChad. No binary floats in nutrition arithmetic. */
class BigDecimal private constructor(private val unscaled: BigInteger, private val scale: Int) :
    Comparable<BigDecimal> {
    constructor(text: String) : this(parse(text))
    private constructor(value: BigDecimal) : this(value.unscaled, value.scale)
    fun signum(): Int = unscaled.compareTo(BigInteger.ZERO)
    fun abs(): BigDecimal = if (signum() < 0) BigDecimal(-unscaled, scale) else this
    fun add(other: BigDecimal) = this + other
    fun multiply(other: BigDecimal) = this * other
    operator fun plus(other: BigDecimal): BigDecimal {
        val n = maxOf(scale, other.scale)
        return BigDecimal(atScale(n) + other.atScale(n), n)
    }
    operator fun minus(other: BigDecimal): BigDecimal {
        val n = maxOf(scale, other.scale)
        return BigDecimal(atScale(n) - other.atScale(n), n)
    }
    operator fun times(other: BigDecimal) = BigDecimal(unscaled * other.unscaled, scale + other.scale)
    fun setScale(target: Int, rounding: DecimalRounding): BigDecimal =
        if (target >= scale) BigDecimal(atScale(target), target) else divide(ONE, target, rounding)
    fun divide(other: BigDecimal, target: Int, rounding: DecimalRounding): BigDecimal {
        require(rounding == UiHalfUp)
        if (other.signum() == 0) throw ArithmeticException("Division by zero")
        val shift = target + other.scale - scale
        val n = unscaled.abs() * pow10(shift.coerceAtLeast(0))
        val d = other.unscaled.abs() * pow10((-shift).coerceAtLeast(0))
        var whole = n / d
        if ((n - whole * d) * TWO >= d) whole += BigInteger.ONE
        return BigDecimal(if (signum() * other.signum() < 0) -whole else whole, target)
    }
    fun movePointRight(places: Int): BigDecimal {
        val n = scale - places
        return if (n >= 0) BigDecimal(unscaled, n) else BigDecimal(unscaled * pow10(-n), 0)
    }
    fun movePointLeft(places: Int) = movePointRight(-places)
    fun stripTrailingZeros(): BigDecimal {
        if (signum() == 0) return ZERO
        val n = unscaled.toString()
        val trailing = n.length - n.trimEnd('0').length
        return if (trailing == 0) this else BigDecimal(BigInteger.parseString(n.dropLast(trailing)), scale - trailing)
    }
    fun toPlainString(): String {
        if (signum() == 0 && scale <= 0) return "0"
        val digits = unscaled.abs().toString()
        val sign = if (signum() < 0) "-" else ""
        if (scale <= 0) return sign + digits + "0".repeat(-scale)
        val padded = digits.padStart(scale + 1, '0')
        return sign + padded.dropLast(scale) + "." + padded.takeLast(scale)
    }
    private fun integral() = if (scale >= 0) unscaled / pow10(scale) else unscaled * pow10(-scale)
    fun longValueExact(): Long {
        val n = integral()
        if (BigDecimal(n, 0).compareTo(this) != 0) throw ArithmeticException("Rounding necessary")
        return n.toString().toLongOrNull() ?: throw ArithmeticException("Long overflow")
    }
    fun toInt() = integral().toString().toInt()
    fun toLong() = integral().toString().toLong()
    fun toDouble() = toPlainString().toDouble()
    fun toFloat() = toPlainString().toFloat()
    private fun atScale(target: Int) = unscaled * pow10(target - scale)
    override fun compareTo(other: BigDecimal): Int {
        val n = maxOf(scale, other.scale)
        return atScale(n).compareTo(other.atScale(n))
    }
    override fun equals(other: Any?) = other is BigDecimal && scale == other.scale && unscaled == other.unscaled
    override fun hashCode() = 31 * unscaled.hashCode() + scale
    override fun toString() = toPlainString()

    companion object {
        val ZERO = valueOf(0)
        val ONE = valueOf(1)
        private val TWO = BigInteger.fromLong(2)
        private val TEN = BigInteger.fromLong(10)
        private val pattern = Regex("""^([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$""")
        private fun pow10(exp: Int): BigInteger {
            require(exp in 0..8192) { "Decimal exponent outside supported input range" }
            return TEN.pow(exp)
        }
        fun valueOf(value: Long, scale: Int = 0) = BigDecimal(BigInteger.fromLong(value), scale)
        fun parse(value: String): BigDecimal {
            val m = pattern.matchEntire(value) ?: throw NumberFormatException(value)
            val (sign, whole, fraction, exponent) = m.destructured
            if (whole.isEmpty() && fraction.isEmpty()) throw NumberFormatException(value)
            val e = if (exponent.isEmpty()) 0 else exponent.toIntOrNull() ?: throw NumberFormatException(value)
            val scaleLong = fraction.length.toLong() - e
            if (scaleLong !in -4096..4096 || whole.length + fraction.length > 4096)
                throw NumberFormatException("Decimal input exceeds supported range")
            val digits = (whole + fraction).trimStart('0').ifEmpty { "0" }
            return BigDecimal(BigInteger.parseString((if (sign == "-" && digits != "0") "-" else "") + digits),
                scaleLong.toInt())
        }
    }
}

fun String.toBigDecimal(): BigDecimal = BigDecimal.parse(this)
fun String.toBigDecimalOrNull(): BigDecimal? = try { toBigDecimal() } catch (_: NumberFormatException) { null }
fun Long.toBigDecimal() = BigDecimal.valueOf(this)
fun Int.toBigDecimal() = toLong().toBigDecimal()
fun Double.toBigDecimal() = toString().toBigDecimal()

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
fun kotlinx.serialization.json.JsonObjectBuilder.put(key: String, value: BigDecimal) =
    put(key, kotlinx.serialization.json.JsonUnquotedLiteral(value.toPlainString()))
