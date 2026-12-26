package app.nutrichad

import android.app.DatePickerDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource as androidPainter
import androidx.compose.ui.res.stringResource as androidString
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.File
import java.time.format.DateTimeFormatter as JavaFormatter

// Keep Android's existing resources, edge-to-edge UI and activity-result behavior.
typealias UiContext = Context
typealias UiFile = Uri
@Composable internal fun uiContext(): UiContext = LocalContext.current
@Composable internal fun uiScreenHeightDp(): Int = LocalConfiguration.current.screenHeightDp
@Composable internal fun tr(id:Int,vararg args:Any):String = if(args.isEmpty()) androidString(id) else androidString(id,*args)
@Composable internal fun stringResource(id:Int,vararg args:Any):String = if(args.isEmpty()) androidString(id) else androidString(id,*args)
@Composable internal fun painterResource(id:Int) = androidPainter(id)
internal fun uiStrings(ctx:UiContext,id:Int):List<String> = ctx.resources.getStringArray(id).toList()
internal fun uiLocale(ctx:UiContext):java.util.Locale = ctx.resources.configuration.locales[0]
internal fun uiLanguage(ctx:UiContext) = uiLocale(ctx).language
internal fun uiFormatDay(day:LocalDate,pattern:String,ctx:UiContext) = day.format(JavaFormatter.ofPattern(pattern,uiLocale(ctx)))
internal fun uiFormatTimestamp(ms:Long,pattern:String) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).format(JavaFormatter.ofPattern(pattern))
internal fun uiLookupAuto(ctx:UiContext) = ctx.getSharedPreferences("lookup",Context.MODE_PRIVATE).getBoolean("auto",true)
internal fun uiSetLookupAuto(ctx:UiContext,enabled:Boolean) { ctx.getSharedPreferences("lookup",Context.MODE_PRIVATE).edit().putBoolean("auto",enabled).apply() }
internal fun uiScheduleToday(ctx:UiContext) = (ctx.applicationContext as NutriApp).scheduleToday()
internal fun uiToast(ctx:UiContext,text:String,long:Boolean) = Toast.makeText(ctx,text,if(long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
internal fun uiDecodePhoto(bytes:ByteArray,pixels:Int):androidx.compose.ui.graphics.ImageBitmap? {
    val options=BitmapFactory.Options().apply { inJustDecodeBounds=true; inSampleSize=1 }
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
    options.inJustDecodeBounds=false
    while(minOf(options.outWidth,options.outHeight)/options.inSampleSize >= pixels.coerceAtLeast(1)*2) options.inSampleSize*=2
    return BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)?.asImageBitmap()
}

@Composable internal fun UiBackHandler(enabled:Boolean,action:()->Unit) = BackHandler(enabled, action)
@Composable internal fun UiSystemBars(palette:Palette) {
    val view=LocalView.current
    LaunchedEffect(view,palette) {
        val window=(view.context as? ComponentActivity)?.window ?: return@LaunchedEffect
        val darkIcons=palette[Role.bg].luminance()>0.18f
        WindowCompat.getInsetsController(window,view).apply {
            isAppearanceLightStatusBars=darkIcons
            isAppearanceLightNavigationBars=darkIcons
        }
    }
}

@Composable internal fun rememberUiOpenDocument(mimeTypes:Array<String>,onResult:(UiFile?)->Unit):()->Unit {
    val launcher=rememberLauncherForActivityResult(OpenDocument(),onResult=onResult)
    return { launcher.launch(mimeTypes) }
}
@Composable internal fun rememberUiPickPhoto(onResult:(UiFile?)->Unit):()->Unit = rememberUiOpenDocument(arrayOf("image/*"),onResult)
@Composable internal fun rememberUiExportZip(onResult:(UiFile?)->Unit):(String)->Unit {
    val launcher=rememberLauncherForActivityResult(CreateDocument("application/zip"),onResult=onResult)
    return { launcher.launch(it) }
}
@Composable internal fun rememberUiCapturePhoto(onResult:(UiFile?,()->Unit)->Unit,onUnavailable:()->Unit):()->Unit {
    val ctx=uiContext()
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    val camera=rememberLauncherForActivityResult(TakePicture()) { success ->
        val path=capture
        capture=null
        if(path!=null) {
            val file=File(ctx.cacheDir,"camera/$path")
            if(success) onResult(Uri.fromFile(file)) { file.delete() } else file.delete()
        }
    }
    val permission=rememberLauncherForActivityResult(RequestPermission()) { allowed ->
        if(allowed) {
            val name=java.util.UUID.randomUUID().toString()+".jpg"
            val file=File(ctx.cacheDir,"camera/$name")
            try {
                file.parentFile?.mkdirs()
                capture=name
                camera.launch(FileProvider.getUriForFile(ctx,ctx.packageName+".days",file))
            } catch(_:Exception) {
                capture=null
                file.delete()
                onUnavailable()
            }
        } else onUnavailable()
    }
    return { permission.launch(android.Manifest.permission.CAMERA) }
}
@Composable internal fun rememberUiBarcode(read:(String)->Unit):()->Unit {
    val prompt=tr(R.string.scan)
    val ctx=uiContext()
    val scanner=rememberLauncherForActivityResult(ScanContract()) { result ->
        val code=result.contents?.takeIf(::isGtin)
        if(code==null) uiToast(ctx,ctx.getString(R.string.scan_failed),false)
        else read(if(result.formatName=="UPC_E") com.google.zxing.oned.UPCEReader.convertUPCEtoUPCA(code) else code)
    }
    return { scanner.launch(ScanOptions().setDesiredBarcodeFormats("EAN_8","EAN_13","UPC_A","UPC_E")
        .setPrompt(prompt).setBeepEnabled(false).setOrientationLocked(false)) }
}
@Composable internal fun rememberUiDatePicker(initial:LocalDate,pick:(LocalDate)->Unit):()->Unit {
    val ctx=uiContext()
    return { DatePickerDialog(ctx,{ _,y,m,d -> pick(LocalDate.of(y,m+1,d)) },
        initial.year,initial.monthValue-1,initial.dayOfMonth).show() }
}

internal fun uiFoodDirectHint(ctx:UiContext):String = ctx.getString(R.string.fs_hint)
internal fun uiFoodDirectLoginLabel(ctx:UiContext):String = ctx.getString(R.string.fs_login)
internal fun uiFoodDirectSecretLabel(ctx:UiContext):String = ctx.getString(R.string.fs_password)
internal fun uiFoodDirectDeviceInput():Boolean = true
