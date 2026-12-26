package app.nutrichad

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.*

internal interface UiDayPoster {
    val count:Int
    fun heightAt(i:Int):Int
    fun render(i:Int):androidx.compose.ui.graphics.ImageBitmap
}

@Composable fun DayShare(day:LocalDate,data:ViewData,format:String,close:()->Unit) {
    val ctx=uiContext()
    val palette=colors
    val scope=rememberCoroutineScope()
    var text by remember { mutableStateOf<AnnotatedString?>(null) }
    var image by remember { mutableStateOf<UiDayPoster?>(null) }
    var copied by remember { mutableStateOf(false) }
    var cached by remember(day,data,format,palette) { mutableStateOf<UiFile?>(null) }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(day,format,data,palette) {
        try {
            if(format=="png") image=withContext(Dispatchers.Default) { uiDayPoster(ctx,day,data,palette) }
            else text=withContext(Dispatchers.Default) { tintedNutrients(dayContent(ctx,day,data,format=="json"),palette) }
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { failed=true }
    }
    Dialog(close,DialogProperties(usePlatformDefaultWidth=false)) {
        Column(Modifier.fillMaxSize().background(colors[Role.bg]).safeDrawingPadding().padding(horizontal=if(format=="png") 3.dp else 12.dp,vertical=12.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            val controls=Modifier.fillMaxWidth().padding(horizontal=if(format=="png") 9.dp else 0.dp)
            Action("‹  $day  ·  "+format.uppercase(),controls,click=close)
            val poster=image
            LaunchedEffect(copied) {
                if(copied) {
                    delay(4500)
                    copied=false
                }
            }
            fun deliver(copy:Boolean) {
                if(sending) return
                sending=true
                failed=false
                scope.launch {
                    try {
                        cached=uiDeliverDayShare(ctx,day,format,text?.text,poster,cached,copy)
                        if(copy) copied=true
                    } catch(e:CancellationException) { throw e }
                    catch(_:Exception) { failed=true }
                    finally { sending=false }
                }
            }
            if(text!=null || poster!=null || failed) {
                Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max=420.dp).padding(horizontal=10.dp),
                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    if(failed) Label(tr(R.string.failed),Role.warning)
                    if(sending) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(text!=null || poster!=null) Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        ShareButton(tr(if(copied) R.string.day_copied else R.string.copy_day),Glyph.copy,
                            Modifier.weight(1f),false) { deliver(true) }
                        ShareButton(tr(R.string.share_action),Glyph.share,Modifier.weight(1f),true) { deliver(false) }
                    }
                }
            }
            // Keep actions in the safe top area, independent of the scrollable preview height.
            if(poster!=null) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(bottom=32.dp)) {
                    items(poster.count) { i ->
                        val part by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null,poster,i) {
                            value=withContext(Dispatchers.Default) { poster.render(i) }
                        }
                        val size=Modifier.fillMaxWidth().aspectRatio(1080f/poster.heightAt(i))
                        part?.let { Image(it,tr(R.string.day_image),size,filterQuality=androidx.compose.ui.graphics.FilterQuality.Medium) } ?: Spacer(size)
                    }
                }
            } else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=32.dp)) {
                if(!failed && text==null) LinearProgressIndicator()
                text?.let { SelectionContainer { Text(it,Modifier.fillMaxWidth()
                    .background(colors[Role.field],rounded).padding(12.dp),color=colors[Role.fieldText]) } }
            }
        }
    }
}

@Composable private fun ShareButton(title:String,icon:Glyph,modifier:Modifier,primary:Boolean,click:()->Unit) {
    val ink=if(primary) Role.buttonText else Role.text
    Surface(onClick=click,modifier=modifier,shape=rounded,shadowElevation=8.dp,
        border=BorderStroke(1.dp,colors[if(primary) Role.button else Role.dim]),
        color=colors[if(primary) Role.button else Role.card],contentColor=colors[ink]) {
        Row(Modifier.heightIn(min=56.dp).padding(horizontal=6.dp,vertical=8.dp),
            horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
            icon.draw(ink,19)
            Spacer(Modifier.width(6.dp))
            Label(title,ink,14,true)
        }
    }
}
