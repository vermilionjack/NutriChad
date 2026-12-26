package app.nutrichad

import kotlinx.serialization.json.*

internal fun isGtin(text: String) = text.length in listOf(8,12,13,14) && text.all { it in '0'..'9' }

// Region hint for the Russian product range when Android uses an English UI.
internal fun russianBarcode(text:String) = text.length==13 && isGtin(text) && text.startsWith("46")

internal fun proxyQuery(text:String,country:String,language:String):JsonObject = buildJsonObject {
    if(isGtin(text)) {
        put("barcode",text)
        put("region",if(russianBarcode(text)) "RU" else country.ifEmpty { if(language=="ru") "RU" else "US" })
    } else put("query",text)
}

data class ServingOption(val title:String,val grams:Long)
data class FoodHit(val label: String, val product: Product? = null,val remoteId:Long?=null,
    val options:List<ServingOption> = emptyList(),val image:String?=null,val detailed:Boolean=false)

fun Product.comparison():String? {
    val unit=when {
        factor("г",base.unit)!=null -> "г"
        factor("мл",base.unit)!=null -> "мл"
        else -> return null
    }
    val sample=Item(this,Portion(100*SCALE,unit,requireNotNull(factor(unit,base.unit))))
    return (0..3).joinToString(" / ") { listOf(sample).total(it) }
}

// Free-form labels remain product-specific. Only qualified measures carry a standard size.
private val measureAliases=mapOf(
    "г" to "г","гр" to "г","g" to "г","gram" to "г","grams" to "г",
    "kg" to "kg","кг" to "kg","mg" to "mg","мг" to "mg",
    "oz" to "oz","ounce" to "oz","ounces" to "oz","lb" to "lb","lbs" to "lb",
    "ml" to "мл","мл" to "мл","l" to "l","л" to "l","cl" to "cl","dl" to "dl",
    "сл" to "cl","дл" to "dl","us fl oz" to "flOz","fl oz us" to "flOz",
    "uk fl oz" to "impFlOz","imperial fl oz" to "impFlOz","us cup" to "usCup",
    "uk cup" to "impCup","metric cup" to "cup","us tsp" to "usTsp","us tbsp" to "usTbsp",
    "metric tsp" to "tsp","metric tbsp" to units[5],"au tbsp" to "auTbsp")
private fun measure(text:String?):Portion? {
    val match=Regex("""(\d{1,8}(?:[.,]\d{1,6})?)\s*(.+)""").matchEntire(text?.trim() ?: return null) ?: return null
    val id=measureAliases[match.groupValues[2].lowercase().removeSuffix(".")] ?: return null
    return Portion(number(match.groupValues[1]).takeIf { it>0 } ?: return null,id)
}

private fun String.servingKey() = trim().lowercase()

internal fun List<ServingOption>.consistentOptions() = groupBy { it.title.servingKey() }.values
    .mapNotNull { group ->
        val option=group.first()
        option.takeIf {
            it.title.isNotBlank() && it.title.length<=100 && it.title.none(Char::isISOControl) &&
                it.grams>0 && group.all { other -> other.grams==it.grams }
        }
    }

// An explicit gram weight for the *same* named or measured serving can anchor a
// non-mass nutrition basis. An unrelated option is insufficient evidence.
internal fun Product.withOptions(options:List<ServingOption>):Product {
    val reliable=options.consistentOptions()
    val links=last.links.toMutableMap()
    val gramRatio=unitRatio("г",base.unit) ?: run {
        val ratios=reliable.mapNotNull { option ->
            val amount=measure(option.title)
            val equivalent=if(amount!=null) {
                unitRatio(amount.unit,base.unit)?.times(amount.amount.raw().toBigDecimal())
            } else {
                links.entries.singleOrNull { it.key.servingKey()=="named:"+option.title.servingKey() }?.value?.toBigDecimal()
            } ?: return@mapNotNull null
            equivalent.divide(option.grams.raw().toBigDecimal(),30,UiHalfUp)
        }.distinct()
        val ratio=ratios.singleOrNull() ?: return this
        links["г"]=ratio.stripTrailingZeros().toPlainString()
        ratio
    }
    val volumes=mutableMapOf<String,MutableSet<String>>()
    for(option in reliable) {
        val title=option.title.trim()
        val weight=option.grams.raw().toBigDecimal()*gramRatio
        val size=measure(title)
        if(size==null) {
            val key=links.keys.firstOrNull { it.equals("named:$title",true) } ?: "named:$title"
            val old=links[key]?.toBigDecimal()
            if(old==null) links[key]=weight.stripTrailingZeros().toPlainString()
            else if((old-weight).abs()>old.movePointLeft(18)) links.remove(key)
        } else if(unitRatio(size.unit,"мл")!=null && unitRatio(size.unit,base.unit)==null) {
            val perUnit=weight.divide(size.amount.raw().toBigDecimal(),30,UiHalfUp)
            volumes.getOrPut(size.unit) { mutableSetOf() }.add(perUnit.stripTrailingZeros().toPlainString())
        }
    }
    for((unit,values) in volumes) {
        links[unit]?.let { values.add(it) }
        if(values.size==1) links[unit]=values.single() else links.remove(unit)
    }
    return copy(last=last.copy(links=links.entries.take(220).associate { it.toPair() }))
}

internal fun List<FoodHit>.withCode(text: String) = if (!isGtin(text)) this else map {
    it.copy(product = it.product?.copy(codes = listOf(text)))
}

internal fun foodRows(node: JsonElement,depth: Int = 0): List<FoodHit> {
    check(depth < 8)
    if (node is JsonArray) return node.take(20).flatMap { foodRows(it,depth+1) }
    val fields = node.jsonObject.mapKeys { it.key.lowercase().replace("_","") }
    check("error" !in fields)
    fun field(vararg keys: String) = keys.firstNotNullOfOrNull {
        (fields[it] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
    }
    val name = field("foodname","recipename","name","title")
    if (name != null) {
        val metadata = field("shortdescription")?.split("S#E{P<A*R*A>T}O!R")
            ?.chunked(2)?.filter { it.size == 2 }?.associate { it.first() to it.last() }.orEmpty()
        fun value(vararg keys: String) = field(*keys)?.toBigDecimalOrNull()
            ?.takeIf { it.signum() >= 0 && it < BigDecimal("100000000") }
            ?.movePointRight(6)?.setScale(0,UiHalfUp)?.longValueExact()
            ?.takeIf { it < 100000000L*SCALE }
        fun display(vararg keys: String) = value(*keys)?.let {
            BigDecimal.valueOf(it,6).setScale(1,UiHalfUp).stripTrailingZeros().toPlainString()
        }
        val grams = display("gramsperportion")?.takeUnless { it == "0" }
        val declared=field("defaultportiondescription","servingdescription","portion") ?: metadata["ssize"]
        val portion = declared ?: grams?.let { "$it g" }
        val details = listOfNotNull(name,field("brandname","brand") ?: metadata["mname"],
            field("fooddescription","description"),portion,
            display("energyperportion","calories","kcal")?.let { "$it kcal" },
            display("energykj","kilojoules")?.let { "$it kJ" },
            display("proteinperportion","protein")?.let { "P $it" },
            display("fatperportion","fat")?.let { "F $it" },
            display("carbohydrateperportion","carbohydrate","carbs")?.let { "C $it" })
        val extras=mapOf(4 to "alcohol",5 to "fiber",6 to "sugar",7 to "salt",8 to "sodium",
            9 to "saturatedfat",11 to "potassium",12 to "calcium",13 to "magnesium",14 to "iron",
            15 to "vitamind",16 to "vitaminc",17 to "vitaminb12",18 to "caffeine")
            .mapNotNull { (index,key) -> value(key+"perportion")?.let { index to it } }.toMap()
        val nutrients = Nutrients(value("energyperportion","calories","kcal"),value("proteinperportion","protein"),
            value("fatperportion","fat"),value("carbohydrateperportion","carbohydrate","carbs"),extras)
        val weight=value("gramsperportion")?.takeIf { it>0 }
        val basis=measure(declared)
        val base=weight?.let { Portion(it,"г") } ?: basis ?: Portion(SCALE,"порц.")
        val links=mutableMapOf<String,String>()
        if(weight!=null && basis!=null && unitRatio(basis.unit,"мл")!=null) {
            links[basis.unit]=weight.toBigDecimal().divide(basis.amount.toBigDecimal(),30,
                UiHalfUp).stripTrailingZeros().toPlainString()
        }
        if(declared!=null && basis==null && declared.length<=100 && declared.none(Char::isISOControl)) {
            links["named:$declared"]=base.amount.raw()
        }
        val title = listOfNotNull(name,field("brandname","brand") ?: metadata["mname"],
            portion.takeIf { base.unit == "порц." }).joinToString(" · ").take(180)
        val product = if (nutrients.values().all { it == null }) null else Product("",title,base,nutrients,last=base.copy(links=links))
        return listOf(FoodHit(details.joinToString(" · ").take(500),product,field("id","foodid","recipeid")?.toLongOrNull()))
    }
    for (key in listOf("foods","food","results","items","recipes","recipe","data","result","searchresults")) {
        val child = fields[key] ?: continue
        return if (child == JsonNull) emptyList() else foodRows(child,depth+1)
    }
    check(fields["totalresults"]?.jsonPrimitive?.content == "0" || fields["found"] == JsonPrimitive(false))
    return emptyList()
}
