package app.nutrichad

import kotlinx.serialization.Serializable

// Keep v1's six-decimal wire representation; exact integer parsing works on all targets.
const val SCALE = 1_000_000L
fun number(s: String): Long {
    require(s.matches(Regex("""\d{1,8}([.,]\d{1,6})?""")))
    val parts = s.replace(',', '.').split('.')
    return parts[0].toLong() * SCALE + (parts.getOrNull(1) ?: "").padEnd(6, '0').toLong()
}
fun Long.raw(): String {
    val digits = toString().removePrefix("-").padStart(7, '0')
    val integer = digits.dropLast(6)
    val fraction = digits.takeLast(6).trimEnd('0')
    return (if (this < 0) "-" else "") + integer + if (fraction.isEmpty()) "" else "." + fraction
}

@Serializable data class Nutrients(val kcal: Long?, val protein: Long?, val fat: Long?, val carbs: Long?, val extras: Map<Int,Long> = emptyMap()) {
    fun values() = listOf(kcal, protein, fat, carbs)
    fun warning(): String? {
        val delta = (kcal ?: return null) - 4*(protein ?: return null) -
            9*(fat ?: return null) - 4*(carbs ?: return null)
        return kotlin.math.abs(delta).takeIf { it >= SCALE }?.raw()
    }
    fun calculate(): Nutrients? {
        val fields = values().toMutableList()
        if (fields.count { it == null } != 1) return null
        val i = fields.indexOf(null)
        val weights = listOf(-1,4,9,4)
        val result = -fields.indices.sumOf { (fields[it] ?: 0L)*weights[it] } / weights[i]
        if (result !in 0 until SCALE*100000000) return null
        fields[i] = result
        return Nutrients(fields[0], fields[1], fields[2], fields[3], extras)
    }
}
val units = listOf("г","мл","шт","порц.","уп.","ст. л. (15 мл)","kg","mg","oz","lb","l","cl","dl",
    "tsp","cup","glass","usCup","flOz","slice","scoop","bottle","can","bar","bowl","handful","drop",
    "impFlOz","usTsp","usTbsp","auTbsp","impCup")
@Serializable data class Portion(val amount: Long, val unit: String, val factor: Long = SCALE,
    // Optional fields keep older v1 portions readable. Links are base units per one selected unit.
    val links: Map<String,String> = emptyMap(), val inBase: String? = null)
@Serializable data class Product(val id: String, val name: String, val base: Portion,
    val nutrients: Nutrients, val photoId: String? = null, val revision: Long = 1,
    val last: Portion = base, val codes: List<String> = emptyList(),
    val pinned: Boolean = false, val compressed: Boolean = false,
    val exact: Map<Int,String> = emptyMap(), val partial: Set<Int> = emptySet(),
    val saved:Boolean=true, val providerKey:String?=null)

@Serializable data class Item(val snapshot: Product, val portion: Portion = snapshot.last, val meal: Int? = null,
    val caffeineMg:Long?=null) {
    fun validate() {
        require(caffeineMg==null || caffeineMg in 0 until SCALE*100000000)
        val p = snapshot
        require(p.providerKey==null || p.providerKey.length in 1..100)
        require(p.id.isNotBlank() && p.id.length <= 100 && p.name.length <= 180 && p.revision > 0)
        require(p.nutrients.values().any { it != null } || p.nutrients.extras.isNotEmpty() ||
            p.compressed && p.exact.isNotEmpty())
        require(meal == null || meal in 0..3)
        require(p.codes.size <= 32 && p.codes.all { it.matches(Regex("[0-9]{1,32}")) })
        require(p.nutrients.extras.all { (i,v) -> i in 4..18 && v in 0 until SCALE*100000000 })
        require(p.partial.all { it in 0..18 } && (p.compressed || p.exact.isEmpty() && p.partial.isEmpty()))
        require(p.exact.all { (i,v) -> i in 0..18 && v.matches(Regex("""[0-9]{1,50}([.][0-9]{1,36})?""")) })
        require(p.nutrients.values().filterNotNull().all { it in 0 until SCALE*100000000 })
        require(p.base.factor == SCALE)
        listOf(p.base, p.last, portion).forEach {
            it.checkLinks()
            require(it.amount in 1 until SCALE*100000000 && it.factor in 1 until SCALE*100000000)
        }
    }
}

@Serializable data class Draft(val id: String, val day: String, val items: List<Item> = emptyList(),
    val changes: List<Product> = emptyList(), val meal: Int? = null)
@Serializable data class Batch(val id: String, val diaryDay: String, val eatenAtMs: Long,
    val zone: String, val offsetSeconds: Int, val iso: String,
    val createdAtMs: Long = eatenAtMs, val updatedAtMs: Long = eatenAtMs)
@Serializable data class Entry(val id: String, val batchId: String, val position: Int, val item: Item, val editedIso: String? = null, val modifiedMs: Long? = null,
    val originalBatch:String?=null,val originalPosition:Int?=null)

// Platform decimal arithmetic, not a second nutrition algorithm.
// JVM retains BigDecimal; native supplies an equivalent arithmetic adapter
// for the bounded manual portion path.
interface DecimalMath<T> {
    fun decimal(text: String): T
    fun multiply(left: T, right: T): T
    fun divide(left: T, right: T, scale: Int): T
    fun add(left: T, right: T): T
    fun round(value: T, scale: Int): String
}

fun <T> Item.value(index: Int, math: DecimalMath<T>): T? = with(math) {
    if (index == 18 && caffeineMg != null) return decimal(caffeineMg.raw())
    val n = snapshot.nutrients
    // Keep the original fixed millionths, base amount and exact ratio semantics.
    val base = snapshot.exact[index]?.let { multiply(decimal(it), decimal(SCALE.toString())) }
        ?: (if (index < 4) n.values()[index] else n.extras[index])?.let { decimal(it.toString()) }
        ?: return null
    val quantity = portion.inBase?.let { decimal(it) }
        ?: multiply(decimal(portion.amount.raw()), decimal(portion.factor.raw()))
    return divide(multiply(base, quantity), decimal(snapshot.base.amount.toString()), 24)
}

data class Total<T>(val amount: T?, val partial: Boolean)

fun <T> List<Item>.totalValue(index: Int, math: DecimalMath<T>): Total<T> {
    val known = mapNotNull { it.value(index, math) }
    return Total(known.reduceOrNull(math::add),
        known.isNotEmpty() && (known.size < size || any { index in it.snapshot.partial }))
}

fun confirmDiary(d: Draft, ms: Long, zone: String, offsetSeconds: Int, iso: String,
                 id: () -> String): Pair<Batch,List<Entry>> {
    require(d.items.isNotEmpty())
    val batch = Batch(d.id,d.day,ms,zone,offsetSeconds,iso)
    return batch to d.items.mapIndexed { i,item ->
        item.validate()
        Entry(id(),d.id,i,item)
    }
}

internal val positiveDecimal=Regex("""[0-9]{1,18}(?:\.[0-9]{1,42})?""")
internal fun Portion.checkLinks() {
    fun valid(s:String)=positiveDecimal.matches(s) && s.any { it in '1'..'9' }
    require(links.size<=256 && links.all { (id,value) ->
        (id in units || id.startsWith("named:") && id.length in 7..106 && id.none { it in '\u0000'..'\u001f' || it in '\u007f'..'\u009f' }) && valid(value)
    })
    require(unit in units || unit in links)
    require(inBase==null || valid(inBase))
}
