package app.nutrichad

import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP
import java.text.Normalizer
import java.time.*
import java.util.UUID
import kotlinx.serialization.Serializable

fun BigDecimal.display() = setScale(1, HALF_UP).toPlainString().replace('.', ',')
fun String.key() = Normalizer.normalize(lowercase(), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").trim()

private object JvmDecimalMath : DecimalMath<BigDecimal> {
    override fun decimal(text: String) = text.toBigDecimal()
    override fun multiply(left: BigDecimal, right: BigDecimal) = left.multiply(right)
    override fun divide(left: BigDecimal, right: BigDecimal, scale: Int) = left.divide(right, scale, HALF_UP)
    override fun add(left: BigDecimal, right: BigDecimal) = left.add(right)
    override fun round(value: BigDecimal, scale: Int) = value.setScale(scale, HALF_UP).toPlainString()
}
fun Item.value(index: Int): BigDecimal? = value(index, JvmDecimalMath)

fun List<Item>.total(index: Int): String {
    val result = totalValue(index, JvmDecimalMath)
    return (result.amount?.display() ?: "—") + if (index != 18 && result.partial) "*" else ""
}
class Diary(val clock: Clock = Clock.systemUTC(), val zone: () -> ZoneId = { ZoneId.systemDefault() },
            val id: () -> String = { UUID.randomUUID().toString() }) {
    fun today() = LocalDate.now(clock.withZone(zone()))
    fun open(day: LocalDate) = Draft(id(), day.toString())
    fun confirm(d: Draft): Pair<Batch,List<Entry>> {
        require(d.items.isNotEmpty())
        val ms = clock.millis()
        val at = Instant.ofEpochMilli(ms).atZone(zone())
        return confirmDiary(d, ms, at.zone.id, at.offset.totalSeconds, at.toOffsetDateTime().toString(), id)
    }
}

data class GoalProgress(val amount: BigDecimal?, val target: BigDecimal?, val partial: Boolean) {
    val percent: BigDecimal? = if (amount == null || target == null) null
        else amount.movePointRight(2).divide(target,1,HALF_UP)

    fun value(asPercent: Boolean): String {
        val n = (if (asPercent) percent else amount) ?: return "—"
        return n.display() + (if (asPercent) "%" else "") + (if (partial) "*" else "")
    }
}

fun List<Item>.progress(settings: Settings,day: String): List<GoalProgress> {
    val targets = listOf(settings.target(day)?.toBigDecimal()) +
        settings.macros().map { it?.let { n -> BigDecimal.valueOf(n,6) } }
    return targets.mapIndexed { i,target ->
        val result = totalValue(i, JvmDecimalMath)
        val sum = if (isEmpty()) BigDecimal.ZERO else result.amount
        GoalProgress(sum,target,result.partial)
    }
}

private val kcalPerGram=listOf(4L,9L,4L)
private val gramsPerPound="453.59237".toBigDecimal()

fun macroCalories(grams:List<Long?>):Long =
    (grams.indices.sumOf { requireNotNull(grams[it])*kcalPerGram[it] } + SCALE/2)/SCALE

fun macroDisplay(grams:Long,index:Int,mode:Int,goal:Int?):String {
    val g=BigDecimal.valueOf(grams,6)
    return when(mode) {
        1 -> g.divide(gramsPerPound,8,HALF_UP)
        2 -> g.multiply((100*kcalPerGram[index]).toBigDecimal()).divide(
            requireNotNull(goal).toBigDecimal(),6,HALF_UP)
        else -> g
    }.stripTrailingZeros().toPlainString()
}

fun macroGrams(input:String,index:Int,mode:Int,goal:Int?):Long? = runCatching {
    val v=if(mode==1) {
        require(input.matches(Regex("""\d{1,8}([.,]\d{1,8})?""")))
        input.replace(',','.').toBigDecimal()
    } else BigDecimal.valueOf(number(input),6)
    val grams=when(mode) {
        1 -> v.multiply(gramsPerPound)
        2 -> {
            require(goal in 1..99999 && v<=100.toBigDecimal())
            v.multiply(requireNotNull(goal).toBigDecimal()).divide((100*kcalPerGram[index]).toBigDecimal(),6,HALF_UP)
        }
        else -> v
    }
    grams.movePointRight(6).setScale(0,HALF_UP).longValueExact().also { require(it in 1 until SCALE*100000000) }
}.getOrNull()
