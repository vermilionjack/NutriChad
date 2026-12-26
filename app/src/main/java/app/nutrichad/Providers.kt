package app.nutrichad

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.serialization.json.*

internal class ProviderVault(context: Context,namespace:String) {
    private val prefs = context.getSharedPreferences(namespace,Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val alias = "nutrichad.connections"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun has(name: String) = prefs.contains(name)
    fun remove(name: String) {
        val edit = prefs.edit().remove(name)
        prefs.all.keys.filter { it.startsWith("$name/") }.forEach { edit.remove(it) }
        check(edit.commit())
    }
    fun save(name: String,value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(name.toByteArray())
        val bytes = cipher.iv + cipher.doFinal(value.toByteArray())
        check(prefs.edit().putString(name,Base64.encodeToString(bytes,Base64.NO_WRAP)).commit())
    }
    fun get(name: String): String? {
        val bytes = Base64.decode(prefs.getString(name,null) ?: return null,Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(name.toByteArray())
        return cipher.doFinal(bytes,12,bytes.size-12).decodeToString()
    }
}

internal fun providerRequest(url: String,auth: String,body: JsonObject? = null,method: String = "GET", headers: Map<String,String> = emptyMap()): String {
    val c = URI(url).toURL().openConnection() as HttpsURLConnection
    try {
        c.instanceFollowRedirects = false
        c.useCaches = false
        c.connectTimeout = 8000
        c.readTimeout = 12000
        c.requestMethod = method
        if (auth.isNotEmpty()) c.setRequestProperty("Authorization",auth)
        headers.forEach { (key,value) -> c.setRequestProperty(key,value) }
        c.setRequestProperty("Accept","application/json")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type","application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
        return c.inputStream.use { it.limited(4194304).decodeToString() }
    } finally { c.disconnect() }
}


internal class ProviderStatus(context:Context,namespace:String) {
    private val prefs=context.getSharedPreferences(namespace,Context.MODE_PRIVATE)
    fun get(day:String)=prefs.getString(day,null)
    fun clear()=prefs.edit().clear().commit()
    fun remove(day:String)=prefs.edit().remove(day).commit()
    fun put(day:String,value:String)=prefs.edit().putString(day,value).commit()
}
internal class ProviderLock { private val lock=Any(); fun <T> locked(action:()->T):T=synchronized(lock,action) }
internal fun providerBase64(bytes:ByteArray)=Base64.encodeToString(bytes,Base64.NO_WRAP)
internal fun providerValidOrigin(origin:String):Boolean=runCatching {
    val uri=URI(origin);uri.scheme=="https" && uri.host!=null && uri.userInfo==null && uri.path.isNullOrEmpty() && uri.query==null && uri.fragment==null
}.getOrDefault(false)
internal fun providerCountry()=java.util.Locale.getDefault().country
internal fun providerLanguage()=java.util.Locale.getDefault().language
internal class ProviderDirectFood {
    private val mobile=FatSecret(details={ id,headers -> providerRequest("https://android.fatsecret.com/android/RecipeAndroidPage.aspx?rid=$id&images=true","",headers=headers) }) { path,headers,body ->
        Json.parseToJsonElement(providerRequest("https://app.ftscrt.com/api/$path","",body,"POST",headers))
    }
    fun login(user:String,password:String,deviceId:String)=mobile.login(user,password,deviceId).toString()
    fun detail(saved:String,query:String,id:Long)=mobile.detail(Json.parseToJsonElement(saved).jsonObject,id,query,java.util.Locale.getDefault())
    fun search(saved:String,query:String,page:Int)=mobile.search(Json.parseToJsonElement(saved).jsonObject,query,java.util.Locale.getDefault(),page)
}
