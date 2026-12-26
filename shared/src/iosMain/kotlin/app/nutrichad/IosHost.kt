@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package app.nutrichad

import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import platform.BackgroundTasks.*
import platform.Foundation.*
import platform.UIKit.*

internal object IosRuntime {
    lateinit var controller:UIViewController
    val context:UiContext get()=UiContext(if(::controller.isInitialized)controller else UIViewController())
    val store:Store by lazy { openIosStore { scheduleIosToday() } }
    val providers:Providers by lazy { Providers(context) }
}
private fun asset(name:String):String {
    val path=checkNotNull(NSBundle.mainBundle.pathForResource(name,"json")) { "Missing bundled theme $name" }
    return checkNotNull(NSData.dataWithContentsOfFile(path)).asByteArray().decodeToString(throwOnInvalidSequence=true)
}
fun iosMainViewController():UIViewController {
    val themes=Themes(asset("AMOLED"),asset("Gruvbox"));val store=IosRuntime.store;val api=IosRuntime.providers;val files=Files(store)
    val controller=ComposeUIViewController { App(store,files,themes,api) }
    IosRuntime.controller=controller
    scheduleIosToday()
    return controller
}

private const val autoKey="nutrichad.wellness.auto"
private const val bgId="app.nutrichad.today"
internal val uiTodayResult=MutableStateFlow("")
internal fun uiTodayProvider(ctx:UiContext)=IosRuntime.providers
internal fun uiTodayStore(ctx:UiContext)=IosRuntime.store
internal fun uiTodayAutomatic(ctx:UiContext):Boolean=NSUserDefaults.standardUserDefaults.let { if(it.objectForKey(autoKey)==null) true else it.boolForKey(autoKey) }
internal fun uiSetTodayAutomatic(ctx:UiContext,enabled:Boolean) { NSUserDefaults.standardUserDefaults.setBool(enabled,forKey=autoKey);scheduleIosToday() }
internal fun uiScheduleToday(ctx:UiContext)=scheduleIosToday()
private val syncScope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
private var pending:Job?=null
private fun allowed()=uiTodayAutomatic(IosRuntime.context)&&IosRuntime.providers.connected("icu")
private fun queueBackground() {
    runCatching { BGTaskScheduler.sharedScheduler.cancelTaskRequestWithIdentifier(bgId)
        if(allowed()) BGTaskScheduler.sharedScheduler.submitTaskRequest(BGAppRefreshTaskRequest(identifier=bgId).apply { earliestBeginDate=NSDate.dateWithTimeIntervalSinceNow(2.5) },null)
    }
}
private suspend fun syncNow():Boolean {
    return try { if(!allowed()) return true
        val task=currentCoroutineContext();val update=withContext(Dispatchers.IO){ IosRuntime.providers.sync(IosRuntime.store){task.isActive&&allowed()} }
        if(task.isActive&&allowed()) uiTodayResult.value=uiTodayDescribe(IosRuntime.context,update);true
    }catch(e:CancellationException){throw e}catch(e:Exception){uiTodayResult.value=IosRuntime.context.getString(R.string.provider_error);false}
}
private fun scheduleIosToday() = onMain {
    pending?.cancel()
    if(!allowed()) { uiTodayResult.value="";queueBackground();return@onMain }
    queueBackground()
    pending=syncScope.launch { delay(2500);syncNow() }
}
// Register during native application startup. iOS delivers background refresh when it permits.
fun iosRegisterBackgroundTasks() {
    BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(bgId,usingQueue=null) { supplied ->
        val task=supplied ?: return@registerForTaskWithIdentifier
        val job=syncScope.launch { var success=false;try { success=syncNow() } finally { task.setTaskCompletedWithSuccess(success) } }
        task.expirationHandler={job.cancel()}
    }
}
