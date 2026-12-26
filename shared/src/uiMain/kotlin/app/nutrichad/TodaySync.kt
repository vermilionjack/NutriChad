package app.nutrichad

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.jsonPrimitive

internal fun uiTodayDescribe(ctx:UiContext,update:Update):String {
    val summary=update.totals ?: return ctx.getString(R.string.no_updates)
    val labels=listOf(R.string.kcal,R.string.protein_g,R.string.fat_g,R.string.carbs_g)
    return buildString {
        append(if(update.patch.isEmpty() && update.conflicts.isEmpty()) ctx.getString(R.string.no_updates)
            else ctx.getString(R.string.sent,update.patch.size,update.conflicts.size))
        nutritionFields.forEachIndexed { i,name ->
            val value=summary.values[name]?.jsonPrimitive?.content
            append("\n"+ctx.getString(labels[i])+"  ")
            append(value?.let { ctx.localized(it.toBigDecimal().stripTrailingZeros().toPlainString()) } ?: "—")
            if(name in summary.partial) append("*")
            if(name in update.conflicts) append(" · "+ctx.getString(R.string.sync_conflict))
        }
        if(summary.partial.isNotEmpty()) append("\n"+ctx.getString(R.string.sync_partial))
    }
}
@Composable fun TodaySync(settings:Boolean=false,day:String="",revision:String="") {
    val ctx=uiContext()
    val providers=uiTodayProvider(ctx)
    val store=uiTodayStore(ctx)
    if (!providers.connected("icu")) return
    var auto by remember { mutableStateOf(uiTodayAutomatic(ctx)) }
    var sending by remember { mutableStateOf(false) }
    val result by uiTodayResult.collectAsState()
    val scope=rememberCoroutineScope()
    if(settings) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Label(stringResource(R.string.auto_today),Role.text,14,false,Modifier.weight(1f))
            Switch(auto,{ enabled ->
                auto=enabled
                uiSetTodayAutomatic(ctx,enabled)
                uiScheduleToday(ctx)
            })
        }
        Label(stringResource(R.string.sync_hint),Role.hint,12)
    }
    fun send() {
        sending=true
        uiTodayResult.value=""
        scope.launch {
            uiTodayResult.value=try {
                val sent=withContext(Dispatchers.IO) { providers.sync(store) }
                uiTodayDescribe(ctx,sent)
            } catch(e:Exception) { ctx.getString(R.string.provider_error) }
            finally { sending=false }
        }
    }
    if(!settings) {
        val change by providers.statusChanges.collectAsState()
        val ok=remember(change,day,revision) { providers.synced(day,revision) }
        val enabled=day==store.diary.today().toString() && !sending
        val current=ok && !sending
        val description=stringResource(when {
            sending -> R.string.sync_pending
            current -> R.string.synced
            else -> R.string.sync_idle
        })
        val action=stringResource(R.string.sync_today)
        Box(Modifier.size(42.dp).semantics { contentDescription=description }
            .then(if(enabled) Modifier.clickable(role=androidx.compose.ui.semantics.Role.Button,onClickLabel=action) { send() } else Modifier),
            contentAlignment=Alignment.Center) {
            val logo=if(current) R.drawable.intervals_connected else R.drawable.intervals_gray
            Image(painterResource(logo),contentDescription=null,modifier=Modifier.size(24.dp))
        }
        return
    }
    if(sending) LinearProgressIndicator(Modifier.fillMaxWidth())
    else Action(stringResource(R.string.sync_today),Modifier.fillMaxWidth(),click=::send)
    if(result.isNotEmpty()) {
        var expanded by remember(result) { mutableStateOf(settings) }
        val lines=result.lines()
        if(lines.size==1) Label(result,Role.warning,12)
        else Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Action(lines.first()+if(expanded) "  ▴" else "  ▾",Modifier.fillMaxWidth()) { expanded=!expanded }
            if(expanded) lines.drop(1).forEachIndexed { index,line ->
                Label(line,macroRoles.getOrElse(index) { Role.hint },13)
            }
        }
    }
}
