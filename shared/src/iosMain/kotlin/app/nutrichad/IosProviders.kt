@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package app.nutrichad

import kotlinx.cinterop.*
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import platform.CoreFoundation.*
import platform.Foundation.*
import platform.Security.*
import platform.darwin.*

internal class ProviderLock { private val lock=NSRecursiveLock();fun <T> locked(action:()->T):T { lock.lock();try{return action()}finally{lock.unlock()} } }
// One app-local generic-password item per namespace. All credential/receipt values remain in iOS Keychain.
internal class ProviderVault(context:UiContext,private val namespace:String) {
    private val lock=ProviderLock()
    private fun <T> query(attributes:Map<CFStringRef?,Any?>,block:(CFMutableDictionaryRef?)->T):T {
        val d=CFDictionaryCreateMutable(kCFAllocatorDefault,0,null,null)
        val held=mutableListOf<CFTypeRef?>()
        fun item(key:CFStringRef?,value:Any?) { val pointer=CFBridgingRetain(value);held+=pointer;CFDictionarySetValue(d,key,pointer) }
        try {
            CFDictionarySetValue(d,kSecClass,kSecClassGenericPassword)
            item(kSecAttrService,"nutrichad.connections");item(kSecAttrAccount,namespace)
            attributes.forEach { (key,value) -> item(key,value) }
            return block(d)
        } finally { held.forEach { if(it!=null) CFRelease(it) };CFRelease(d) }
    }
    private fun all():Map<String,String> = query(emptyMap()){ d ->
        CFDictionarySetValue(d,kSecReturnData,kCFBooleanTrue);CFDictionarySetValue(d,kSecMatchLimit,kSecMatchLimitOne)
        memScoped {
            val result=alloc<CFTypeRefVar>();val code=SecItemCopyMatching(d,result.ptr)
            if(code==errSecItemNotFound) emptyMap() else { check(code==errSecSuccess) { "keychain:$code" };val data=CFBridgingRelease(result.value) as NSData
                Json.decodeFromString<Map<String,String>>(data.asByteArray().decodeToString()) }
        }
    }
    private fun write(values:Map<String,String>) = query(emptyMap()){ d ->
        if(values.isEmpty()) { val code=SecItemDelete(d);check(code==errSecSuccess||code==errSecItemNotFound);return@query }
        val data=Json.encodeToString(values).encodeToByteArray().asNSData()
        val attrs=CFDictionaryCreateMutable(kCFAllocatorDefault,0,null,null);val ref=CFBridgingRetain(data)
        try {
            CFDictionarySetValue(attrs,kSecValueData,ref)
            val outcome=SecItemUpdate(d,attrs)
            if(outcome==errSecItemNotFound) {
                CFDictionarySetValue(d,kSecValueData,ref);CFDictionarySetValue(d,kSecAttrAccessible,kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                check(SecItemAdd(d,null)==errSecSuccess) { "keychain_write" }
            } else check(outcome==errSecSuccess) { "keychain_write:$outcome" }
        } finally { CFRelease(attrs);if(ref!=null)CFRelease(ref) }
    }
    fun has(name:String)=lock.locked{ name in all() }
    fun get(name:String)=lock.locked{ all()[name] }
    fun save(name:String,value:String)=lock.locked{ write(all()+mapOf(name to value)) }
    fun remove(name:String)=lock.locked{ write(all().filterKeys { it!=name&&!it.startsWith("$name/") }) }
}
internal class ProviderStatus(context:UiContext,private val namespace:String) {
    private val prefs=NSUserDefaults.standardUserDefaults
    private fun key(day:String)="$namespace/$day"
    fun get(day:String)=prefs.stringForKey(key(day))
    fun clear():Boolean { prefs.dictionaryRepresentation().keys.filterIsInstance<String>().filter { it.startsWith("$namespace/") }.forEach(prefs::removeObjectForKey);return true }
    fun remove(day:String):Boolean { prefs.removeObjectForKey(key(day));return true }
    fun put(day:String,value:String):Boolean {prefs.setObject(value,forKey=key(day));return true}
}
@OptIn(ExperimentalEncodingApi::class)
internal fun providerBase64(bytes:ByteArray)=Base64.encode(bytes)
internal fun providerCountry()=NSLocale.currentLocale.countryCode.orEmpty()
internal fun providerLanguage()=NSLocale.currentLocale.languageCode.orEmpty()
internal fun providerValidOrigin(origin:String):Boolean=NSURLComponents.componentsWithString(origin)?.let {
    it.scheme=="https" && !it.host.isNullOrBlank() && it.user==null && it.password==null && it.path.isNullOrEmpty() && it.query==null && it.fragment==null
} ?: false

private class RejectRedirects:NSObject(),NSURLSessionTaskDelegateProtocol {
    override fun URLSession(session:NSURLSession,task:NSURLSessionTask,willPerformHTTPRedirection:NSHTTPURLResponse,newRequest:NSURLRequest,completionHandler:(NSURLRequest?)->Unit) { completionHandler(null) }
}
private fun requestBytes(url:String,auth:String,body:ByteArray?=null,contentType:String="application/json",method:String="GET",headers:Map<String,String> = emptyMap(),limit:Int=4194304):ByteArray {
    require(!NSThread.isMainThread) { "network_on_main" }
    val address=checkNotNull(NSURL.URLWithString(url));require(address.scheme=="https" && address.user==null && address.password==null)
    val request=NSMutableURLRequest.requestWithURL(address) as NSMutableURLRequest
    request.HTTPMethod=method; request.setTimeoutInterval(15.0)
    if(auth.isNotEmpty()) request.setValue(auth,forHTTPHeaderField="Authorization")
    request.setValue("application/json",forHTTPHeaderField="Accept")
    headers.forEach { (k,v)->request.setValue(v,forHTTPHeaderField=k) }
    if(body!=null) {request.setValue(contentType,forHTTPHeaderField="Content-Type");request.HTTPBody=body.asNSData()}
    val config=NSURLSessionConfiguration.ephemeralSessionConfiguration;config.timeoutIntervalForRequest=12.0;config.timeoutIntervalForResource=15.0
    val session=NSURLSession.sessionWithConfiguration(config,delegate=RejectRedirects(),delegateQueue=null)
    val semaphore=dispatch_semaphore_create(0);var result:Result<ByteArray>?=null
    val task=session.dataTaskWithRequest(request){data,response,error ->
        result=runCatching { if(error!=null) error("network:${error.code}");val r=response as? NSHTTPURLResponse ?: error("response");check(r.statusCode==200L){"HTTP ${r.statusCode}"}; val payload=checkNotNull(data);require(payload.length<=limit.toULong());payload.asByteArray() }
        dispatch_semaphore_signal(semaphore)
    }
    task.resume()
    try { if(dispatch_semaphore_wait(semaphore,dispatch_time(DISPATCH_TIME_NOW,17_000_000_000))!=0L) {task.cancel();error("network_timeout")};return checkNotNull(result).getOrThrow() }
    finally {session.finishTasksAndInvalidate()}
}
internal fun providerRequest(url:String,auth:String,body:JsonObject?=null,method:String="GET",headers:Map<String,String> = emptyMap()):String =
    requestBytes(url,auth,body?.toString()?.encodeToByteArray(),method=method,headers=headers).decodeToString(throwOnInvalidSequence=true)
fun uiThumbnail(url:String):androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val uri=checkNotNull(NSURLComponents.componentsWithString(url));require(uri.scheme=="https"&&uri.user==null&&uri.password==null&&uri.port?.intValue in listOf(null,443)&&uri.host in setOf("m.ftscrt.com","a.ftscrt.com","static.fatsecret.com","www.fatsecret.com"))
    uiDecodePhoto(requestBytes(url,"",limit=2097152),512)
}.getOrNull()

// The Apple target uses the documented FatSecret Platform OAuth2 client credential flow.
// Consumer Android-device credentials are not reused. The existing HTTPS Proxy mode is unchanged.
internal class ProviderDirectFood {
    private var renewed:JsonObject?=null
    private fun encoded(s:String)=s.encodeToByteArray().joinToString(""){ byte -> val i=byte.toInt() and 255; if(i in 65..90||i in 97..122||i in 48..57||i in listOf(45,46,95,126)) i.toChar().toString() else "%"+i.toString(16).uppercase().padStart(2,'0') }
    private fun token(id:String,secret:String):JsonObject {
        val bytes=requestBytes("https://oauth.fatsecret.com/connect/token","Basic "+providerBase64("$id:$secret".encodeToByteArray()),
            "grant_type=client_credentials&scope=premier%20barcode%20localization".encodeToByteArray(),"application/x-www-form-urlencoded","POST")
        val response=Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        val access=checkNotNull(response["access_token"]?.jsonPrimitive?.contentOrNull);val expires=response["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
        return buildJsonObject { put("clientId",id);put("clientSecret",secret);put("accessToken",access);put("expiresAt",NSDate().timeIntervalSince1970.toLong()+expires-60) }
    }
    fun login(user:String,password:String,deviceId:String):String { require(user.isNotBlank()&&password.isNotBlank());return token(user,password).toString() }
    private fun call(saved:String,path:String,params:Map<String,String>):JsonObject {
        val original=Json.parseToJsonElement(saved).jsonObject
        val id=checkNotNull(original["clientId"]?.jsonPrimitive?.contentOrNull);val secret=checkNotNull(original["clientSecret"]?.jsonPrimitive?.contentOrNull)
        val current=renewed?.takeIf{it["clientId"]?.jsonPrimitive?.content==id&&it["clientSecret"]?.jsonPrimitive?.content==secret} ?: original
        val valid=if((current["expiresAt"]?.jsonPrimitive?.longOrNull?:0)>NSDate().timeIntervalSince1970.toLong()) current else token(id,secret).also{renewed=it}
        val query=(params+mapOf("format" to "json")).entries.joinToString("&"){encoded(it.key)+"="+encoded(it.value)}
        val response=Json.parseToJsonElement(providerRequest("https://platform.fatsecret.com/rest/$path?$query","Bearer "+checkNotNull(valid["accessToken"]?.jsonPrimitive?.contentOrNull))).jsonObject
        check("error" !in response) { "provider_error" };return response
    }
    private fun objects(value:JsonElement?):List<JsonObject> = when(value){is JsonArray->value.mapNotNull{it as? JsonObject};is JsonObject->listOf(value);else->emptyList()}
    private fun platformHit(food:JsonObject):FoodHit? {
        val servings=objects((food["servings"] as? JsonObject)?.get("serving")); val serving=servings.firstOrNull() ?: return null
        fun field(obj:JsonObject,key:String)=obj[key]?.jsonPrimitive?.contentOrNull
        val amount=field(serving,"metric_serving_amount");val unit=field(serving,"metric_serving_unit")
        val adapted=buildJsonObject {
            put("foodname",field(food,"food_name")?:return null);field(food,"brand_name")?.let{put("brandname",it)}
            field(food,"food_id")?.let{put("foodid",it)}
            if(unit=="g"&&amount!=null) put("gramsperportion",amount)
            (if(amount!=null&&unit in listOf("g","ml")) "$amount $unit" else field(serving,"serving_description"))?.let{put("servingdescription",it)}
            mapOf("calories" to "energyperportion","protein" to "proteinperportion","fat" to "fatperportion","carbohydrate" to "carbohydrateperportion","fiber" to "fiberperportion","sugar" to "sugarperportion","sodium" to "sodiumperportion","saturated_fat" to "saturatedfatperportion","potassium" to "potassiumperportion","calcium" to "calciumperportion","iron" to "ironperportion").forEach{(from,to)->field(serving,from)?.let{put(to,it)}}
        }
        val hit=foodRows(adapted).firstOrNull() ?:return null
        val options=servings.mapNotNull{ s -> if(field(s,"metric_serving_unit")!="g") return@mapNotNull null
            val grams=field(s,"metric_serving_amount")?.let{runCatching{number(it)}.getOrNull()}?.takeIf{it>0}?:return@mapNotNull null
            ServingOption(field(s,"serving_description")?:"${grams.raw()} g",grams) }
        return hit.copy(product=hit.product?.withOptions(options),options=options,detailed=true)
    }
    fun detail(saved:String,query:String,id:Long):FoodHit = checkNotNull(platformHit(call(saved,"food/v4",mapOf("food_id" to id.toString()))["food"]!!.jsonObject))
    fun search(saved:String,query:String,page:Int):List<FoodHit> {
        if(isGtin(query)) {
            if(page!=0)return emptyList()
            val id=call(saved,"food/barcode/find-by-id/v1",mapOf("barcode" to query.padStart(13,'0')))["food_id"]?.let{ if(it is JsonObject) it["value"]?.jsonPrimitive?.longOrNull else it.jsonPrimitive.longOrNull } ?:return emptyList()
            return listOf(detail(saved,query,id)).withCode(query)
        }
        val root=call(saved,"foods/search/v3",mapOf("search_expression" to query,"page_number" to page.toString(),"max_results" to "20"))
        val result=(root["foods_search"] as? JsonObject)?.get("results") as? JsonObject ?:return emptyList()
        return objects(result["food"]).mapNotNull(::platformHit)
    }
}
