package app.nutrichad

import java.security.SecureRandom
import java.util.Locale
import kotlinx.serialization.json.*

internal fun proxyQuery(text:String,locale:Locale)=proxyQuery(text,locale.country,locale.language)

internal class FatSecret(
    private val details: (Long,Map<String,String>) -> String = { _,_ -> error("Missing detail transport") },
    private val post: (String,Map<String,String>,JsonObject) -> JsonElement) {
    private val base = mapOf("fs_device" to "android", "fs_device_type" to "android",
        "app_version" to "11.11.1.2", "fs_app_version" to "11.11.1.2", "device" to "6", "unit" to "kj")

    fun login(user: String,password: String,deviceId: String = ""): JsonObject {
        require(user.isNotBlank() && password.isNotEmpty())
        val random = SecureRandom()
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        require(deviceId.isEmpty() || deviceId.matches(Regex("[A-Za-z0-9_-]{22}")))
        val id = deviceId.ifEmpty { buildString {
            append('f')
            repeat(21) { append(alphabet[random.nextInt(alphabet.length)]) }
        } }
        val reply = post("authenticate/v1/fatsecret",base + mapOf("c_d" to id,"c_desc" to id),buildJsonObject {
            put("deviceIdentifier","android")
            put("userName",user)
            put("password",password)
        }).jsonObject
        check("error" !in reply && reply["isLinked"] != JsonPrimitive(false))
        return buildJsonObject {
            put("c_desc",id)
            for ((header,key) in mapOf("c_id" to "serverId","c_s" to "secretKey","c_d" to "deviceKey")) {
                val value = checkNotNull(reply[key]?.jsonPrimitive?.contentOrNull)
                check(value.isNotEmpty() && value.all { it.code in 33..126 })
                if (header == "c_id") check(value.toLong() > 0)
                put(header,value)
            }
        }
    }

    private fun headers(session:JsonObject,text:String,locale:Locale):Map<String,String> {
        val market = if (russianBarcode(text) || text.any { it in 'А'..'я' || it == 'ё' || it == 'Ё' }) Locale.forLanguageTag("ru-RU") else locale
        return base + session.mapValues { it.value.jsonPrimitive.content } + mapOf(
            "Authorization" to "FatSecret",
            "fs_language_locale" to market.language.ifEmpty { "en" },
            "fs_market_locale" to market.country.ifEmpty { if (market.language == "ru") "RU" else "US" })
    }
    fun detail(session:JsonObject,id:Long,query:String,locale:Locale): FoodHit {
        require(id>0)
        val xml=recipeXml(details(id,headers(session,query,locale)))
        val options=xml["options"]!!.jsonArray.mapNotNull {
            val row=it.jsonObject
            val weight=runCatching { number(row.getValue("gramWeight").jsonPrimitive.content) }.getOrNull() ?: return@mapNotNull null
            val name=row["description"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if(weight>0 && name.isNotBlank() && name.length<=100) ServingOption(name.trim(),weight) else null
        }.consistentOptions()
        val food=foodRows(xml).withCode(query).first()
        check(food.remoteId==null || food.remoteId==id)
        return food.copy(product=food.product?.withOptions(options),options=options,detailed=true,image=xml["photoUrl"]?.jsonPrimitive?.content)
    }
    fun search(session: JsonObject,query: String,locale: Locale,page:Int=0): List<FoodHit> {
        val text=query.trim()
        require(text.length in 1..256 && page>=0)
        val headers=headers(session,text,locale)
        val result = if (isGtin(text)) {
            post("barcode-verification/v1/scan",headers,buildJsonObject {
                put("barcode",text)
                put("deviceCanPrompt",false)
            })
        } else post("food/v1/search",headers,buildJsonObject {
            put("SearchExpression",text)
            put("PageNumber",page)
            put("PageSize",20)
        })
        if (isGtin(text) && result is JsonObject) {
            val idField=result.keys.firstOrNull { it.replace("_","").equals("foodId",ignoreCase=true) }
                ?: return foodRows(result).take(1).withCode(text)
            check("error" !in result)
            val id = result.getValue(idField).jsonPrimitive
            if (id == JsonNull || id.long == 0L) return emptyList()
            require(id.long > 0)
            return listOf(detail(session,id.long,text,locale))
        }
        return foodRows(result).take(20).withCode(text)
    }
}

// Parse only direct children. Nested allergen names are not product names.
private fun recipeXml(xml: String): JsonObject {
    require(!xml.contains("<!DOCTYPE",ignoreCase=true))
    val parser = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
    parser.setEntityResolver { _,_ -> error("External references are disabled") }
    val root = parser.parse(org.xml.sax.InputSource(xml.reader())).documentElement
    require(root.tagName == "recipe")
    return buildJsonObject {
        val options=mutableListOf<JsonObject>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeName=="recipeportion") {
                val parts=child.childNodes
                options+=buildJsonObject {
                    for (j in 0 until parts.length) {
                        val part=parts.item(j)
                        if (part.nodeName in listOf("description","gramWeight")) put(part.nodeName,part.textContent.trim())
                    }
                }
            }
            if (child.nodeType == org.w3c.dom.Node.ELEMENT_NODE && child.childNodes.length == 1)
                put(child.nodeName,child.textContent)
        }
        put("options",JsonArray(options))
        val all=root.getElementsByTagName("*")
        for(i in 0 until all.length) {
            val el=all.item(i)
            if(el.nodeName.lowercase() in listOf("imageurl","thumbnailurl","image","photo","url") &&
                el.textContent.trim().startsWith("https://")) {
                put("photoUrl",el.textContent.trim())
                break
            }
        }
    }
}
