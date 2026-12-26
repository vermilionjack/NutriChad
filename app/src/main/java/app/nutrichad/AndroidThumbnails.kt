package app.nutrichad

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal fun uiThumbnail(url:String):androidx.compose.ui.graphics.ImageBitmap? {
    val uri=URI(url)
    require(uri.scheme=="https" && uri.userInfo==null && uri.port in listOf(-1,443) &&
        uri.host in setOf("m.ftscrt.com","a.ftscrt.com","static.fatsecret.com","www.fatsecret.com"))
    val c=uri.toURL().openConnection() as HttpsURLConnection
    try {
        c.instanceFollowRedirects=false
        c.useCaches=false
        c.connectTimeout=4000
        c.readTimeout=5000
        check(c.responseCode==200)
        val data=c.inputStream.use { it.limited(2097152) }
        val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(data,0,data.size,opts)
        require(opts.outWidth in 1..8192 && opts.outHeight in 1..8192)
        opts.inJustDecodeBounds=false
        while(maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize.coerceAtLeast(1)>512)
            opts.inSampleSize=opts.inSampleSize.coerceAtLeast(1)*2
        return BitmapFactory.decodeByteArray(data,0,data.size,opts)?.asImageBitmap()
    } finally { c.disconnect() }
}
