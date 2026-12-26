package app.nutrichad

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.*

private const val JOB=4140
private val lastSync=kotlinx.coroutines.flow.MutableStateFlow<String>("")

private val NutriApp.prefs get()=getSharedPreferences("wellness",Context.MODE_PRIVATE)
private val NutriApp.automatic get()=prefs.getBoolean("auto",true)

fun NutriApp.scheduleToday() {
    // A scheduler error must never make a committed diary edit appear to have failed.
    runCatching {
        val scheduler=getSystemService(JobScheduler::class.java)
        if (!automatic || !providers.connected("icu")) {
            scheduler.cancel(JOB)
            lastSync.value=""
        }
        else scheduler.schedule(JobInfo.Builder(JOB,ComponentName(this,TodayJob::class.java))
            .setMinimumLatency(2500)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
    }
}

class TodayJob: JobService() {
    private var running:Job?=null
    override fun onStartJob(params:JobParameters):Boolean {
        val app=application as NutriApp
        running=CoroutineScope(Dispatchers.Main).launch {
            val retry=withContext(Dispatchers.IO) {
                try {
                    if (app.automatic && app.providers.connected("icu")) {
                        val task=currentCoroutineContext()
                        val sent=app.providers.sync(app.store) { task.isActive && app.automatic }
                        if(task.isActive && app.automatic) lastSync.value=uiTodayDescribe(app,sent)
                    }
                    false
                } catch(e:Exception) {
                    if(isActive) lastSync.value=app.getString(R.string.provider_error)
                    e is java.io.IOException || e.message=="day_changed" ||
                        e.message?.matches(Regex("HTTP (429|5[0-9]{2})"))==true
                }
            }
            jobFinished(params,retry)
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        running?.cancel()
        return true
    }
}

internal fun uiTodayProvider(ctx:UiContext)=(ctx.applicationContext as NutriApp).providers
internal fun uiTodayStore(ctx:UiContext)=(ctx.applicationContext as NutriApp).store
internal fun uiTodayAutomatic(ctx:UiContext)=(ctx.applicationContext as NutriApp).automatic
internal fun uiSetTodayAutomatic(ctx:UiContext,enabled:Boolean) {
    (ctx.applicationContext as NutriApp).prefs.edit().putBoolean("auto",enabled).apply()
}
internal val uiTodayResult get() = lastSync
