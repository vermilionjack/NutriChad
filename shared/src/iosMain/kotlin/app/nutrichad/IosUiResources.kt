@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class, org.jetbrains.compose.resources.ExperimentalResourceApi::class)

package app.nutrichad

import androidx.compose.runtime.*
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.decodeToImageVector
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSBundle
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.UIKit.*

private fun preferredUiLanguage():String = (NSBundle.mainBundle.preferredLocalizations.firstOrNull() as? String) ?: "en"

class UiContext internal constructor(val controller:UIViewController,language:String = preferredUiLanguage()) {
    val locale = NSLocale(localeIdentifier=language)
    internal val russian = language.substringBefore('-').substringBefore('_') == "ru"
    fun getString(id:Int,vararg args:Any):String {
        val raw=(if(russian) iosRussianStrings[id] else null) ?: iosDefaultStrings.getValue(id)
        if(args.isEmpty()) return raw
        var sequential=0
        return formats.replace(raw) { match ->
            val kind=match.groupValues[3]
            if(kind=="%") return@replace "%"
            val index=match.groupValues[1].toIntOrNull()?.minus(1) ?: sequential++
            val value=args[index]
            when(kind) {
                "d" -> (value as Number).toLong().toString()
                "f" -> (value as Number).toDouble().toBigDecimal()
                    .setScale(match.groupValues[2].toIntOrNull() ?: 6,UiHalfUp).toPlainString()
                    .let { if(russian) it.replace('.',',') else it }
                else -> value.toString()
            }
        }
    }
}
private val formats=Regex("""%(?:([1-9][0-9]*)\${'$'})?(?:\.([0-9]+))?([sdf%])""")

@Composable internal fun uiContext():UiContext {
    val controller=LocalUIViewController.current
    val language=preferredUiLanguage()
    return remember(controller,language) { UiContext(controller,language) }
}
@Composable internal fun uiScreenHeightDp():Int {
    val height=LocalWindowInfo.current.containerSize.height
    return with(LocalDensity.current) { height.toDp().value.toInt() }
}
@Composable internal fun tr(id:Int,vararg args:Any):String = uiContext().getString(id,*args)
@Composable internal fun stringResource(id:Int,vararg args:Any):String = tr(id,*args)
@Composable internal fun painterResource(id:Int):androidx.compose.ui.graphics.painter.Painter {
    val density=LocalDensity.current
    val image=remember(id,density) { iosVectorXml.getValue(id).encodeToByteArray().decodeToImageVector(density) }
    return rememberVectorPainter(image)
}
internal fun uiStrings(ctx:UiContext,id:Int):List<String> =
    (if(ctx.russian) iosRussianArrays[id] else null) ?: iosDefaultArrays.getValue(id)
internal fun uiLocale(ctx:UiContext):NSLocale = ctx.locale
internal fun uiLanguage(ctx:UiContext):String = if(ctx.russian) "ru" else "en"
internal fun uiFormatDay(day:LocalDate,pattern:String,ctx:UiContext):String = day.format(DateTimeFormatter.ofPattern(pattern,ctx.locale))
internal fun uiFormatTimestamp(ms:Long,pattern:String):String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern))
private const val lookupAutoKey="nutrichad.lookup.auto"
internal fun uiLookupAuto(@Suppress("UNUSED_PARAMETER") ctx:UiContext):Boolean {
    val prefs=NSUserDefaults.standardUserDefaults
    return if(prefs.objectForKey(lookupAutoKey)==null) true else prefs.boolForKey(lookupAutoKey)
}
internal fun uiSetLookupAuto(@Suppress("UNUSED_PARAMETER") ctx:UiContext,enabled:Boolean) {
    NSUserDefaults.standardUserDefaults.setBool(enabled,forKey=lookupAutoKey)
}

@Composable internal fun UiBackHandler(enabled:Boolean,action:()->Unit) = BackHandler(enabled,onBack=action)
@Composable internal fun UiSystemBars(palette:Palette) {
    val controller=LocalUIViewController.current
    LaunchedEffect(controller,palette) {
        val background=palette[Role.bg]
        controller.view?.backgroundColor=UIColor(red=background.red.toDouble(),green=background.green.toDouble(),blue=background.blue.toDouble(),alpha=background.alpha.toDouble())
        controller.overrideUserInterfaceStyle=if(background.luminance()>0.18f)
            UIUserInterfaceStyle.UIUserInterfaceStyleLight else UIUserInterfaceStyle.UIUserInterfaceStyleDark
        controller.setNeedsStatusBarAppearanceUpdate()
    }
}
internal fun uiToast(ctx:UiContext,text:String,long:Boolean) {
    // Same transient feedback as Android's Toast, without blocking the active screen.
    val host=ctx.controller.view ?: return
    val width=host.bounds.useContents { size.width }
    val height=host.bounds.useContents { size.height }
    val bottom=host.safeAreaInsets.useContents { bottom }
    val usable=(width-32.0).coerceAtLeast(1.0)
    val label=UILabel(frame=CGRectMake(16.0,(height-bottom-76.0).coerceAtLeast(0.0),usable,56.0)).apply {
        this.text="  $text  "
        numberOfLines=0
        font=UIFont.systemFontOfSize(13.0)
        textColor=UIColor.whiteColor
        backgroundColor=UIColor.colorWithWhite(0.14,0.94)
        layer.cornerRadius=9.0
        clipsToBounds=true
        userInteractionEnabled=false
        isAccessibilityElement=true
        accessibilityLabel=text
    }
    host.addSubview(label)
    CoroutineScope(Dispatchers.Main).launch { delay(if(long) 3500 else 2000); label.removeFromSuperview() }
}

internal fun uiFoodDirectHint(ctx:UiContext):String =
    if(ctx.russian) "Введите Client ID и Client Secret из FatSecret Platform. Это ключи разработчика, а не логин и пароль аккаунта. Для прямого доступа действуют ограничения платформы по IP и правам."
    else "Enter your FatSecret Platform Client ID and Client Secret. These are developer credentials, not your account login. Platform IP and scope restrictions apply."
internal fun uiFoodDirectLoginLabel(@Suppress("UNUSED_PARAMETER") ctx:UiContext):String = "Client ID"
internal fun uiFoodDirectSecretLabel(@Suppress("UNUSED_PARAMETER") ctx:UiContext):String = "Client Secret"
internal fun uiFoodDirectDeviceInput():Boolean = false
