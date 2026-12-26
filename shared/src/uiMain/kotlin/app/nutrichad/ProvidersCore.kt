package app.nutrichad

import kotlinx.serialization.json.*

interface FoodLookup {
    fun connected(name: String): Boolean
    fun search(query: String,page:Int=0): List<FoodHit>
    fun detail(query:String,id:Long):FoodHit

}
interface WorkoutSource {
    fun connected(name: String): Boolean
    fun download(day: LocalDate,start: LocalDate = day): List<Workout>
}
class Providers(context: UiContext,namespace:String="connections",
    private val intervalRequest:(String,String,JsonObject?,String)->String = { url,auth,body,method ->
        providerRequest(url,auth,body,method)
    }) : FoodLookup, WorkoutSource {
    private val vault = ProviderVault(context,namespace)
    private val lock=ProviderLock()
    private val status=ProviderStatus(context,"$namespace.status")
    val statusChanges=kotlinx.coroutines.flow.MutableStateFlow(0)
    fun synced(day:String,revision:String) = status.get(day)==revision
    private fun clearStatus() {
        check(status.clear())
        statusChanges.value++
    }
    private val mobile=ProviderDirectFood()
    fun connectMobile(user: String,password: String,deviceId: String) = lock.locked {
        vault.save("food",mobile.login(user,password,deviceId))
    }
    private val root = "https://intervals.icu/api/v1/athlete/0"
    override fun connected(name: String) = vault.has(name)
    fun disconnect(name: String) = lock.locked { vault.remove(name); if(name=="icu") clearStatus() }
    private fun auth(key: String) = "Basic "+providerBase64("API_KEY:$key".encodeToByteArray())
    fun connect(key: String) = lock.locked {
        require(key.isNotBlank())
        val account = Json.parseToJsonElement(intervalRequest(root,auth(key),null,"GET")).jsonObject
        check(!account["id"]?.jsonPrimitive?.contentOrNull.isNullOrBlank())
        clearStatus()
        vault.save("icu",key)
    }
    override fun download(day: LocalDate,start: LocalDate): List<Workout> = lock.locked {
        val url = "$root/activities?oldest=$start&newest=${day.plusDays(1)}&fields=id,start_date_local,type,elapsed_time,moving_time,calories"
        activities(intervalRequest(url,auth(checkNotNull(vault.get("icu"))),null,"GET"),day,start)
    }
    private fun readDay(day: LocalDate,key: String): JsonObject {
        val current = Json.parseToJsonElement(intervalRequest("$root/wellness/$day",auth(key),null,"GET")).jsonObject
        check(current["id"]?.jsonPrimitive?.content == day.toString())
        return current
    }
    fun sync(store:Store,active:()->Boolean = { true }):Update = lock.locked {
        check(active() && connected("icu"))
        val today=store.diary.today()
        val day=today.toString()
        val revision=store.revision(day)
        check(status.remove(day))
        statusChanges.value++
        val totals=store.totals(today)
        fun current(date:LocalDate):JsonObject {
            check(date==today && store.revision(day)==revision) { "day_changed" }
            return totals.values
        }
        val result=syncToday(store.diary::today, ::current, ::review) { plan,verify ->
            upload(plan) { check(active()); verify() }
        }.copy(totals=totals)
        check(active() && store.diary.today()==today && store.revision(day)==revision) { "day_changed" }
        if(result.conflicts.isEmpty()) {
            check(status.put(day,revision))
            statusChanges.value++
        }
        result
    }
    private fun review(day: LocalDate,desired: JsonObject): Review {
        val key = checkNotNull(vault.get("icu"))
        val receipt = "icu/${key.encodeToByteArray().digest()}/$day"
        val previous = Json.parseToJsonElement(vault.get(receipt) ?: "{}").jsonObject
        if (desired.isEmpty() && previous.isEmpty()) return Review(day,Update(buildJsonObject {},emptySet()),buildJsonObject {})
        val current = readDay(day,key)
        val plan = planNutrition(desired,current,previous)
        val retained=previous.filter { (k,v) -> sameNumber(current[k],v) }
        if(retained.size!=previous.size) vault.save(receipt,JsonObject(retained).toString())
        return Review(day,plan,JsonObject(current.filterKeys { it in nutritionFields }))
    }
    private fun upload(review: Review,verify:()->Unit): Update {
        val day = review.day
        val key = checkNotNull(vault.get("icu"))
        val url = "$root/wellness/$day"
        val receipt = "icu/${key.encodeToByteArray().digest()}/$day"
        val previous = Json.parseToJsonElement(vault.get(receipt) ?: "{}").jsonObject
        val current = readDay(day,key)
        val plan = review.recheck(current)
        val retained = previous.filter { (k,v) -> sameNumber(current[k],v) }
        val accepted = if (plan.patch.isEmpty()) emptyMap() else {
            verify()
            val result = Json.parseToJsonElement(intervalRequest(url,auth(key),plan.patch,"PUT")).jsonObject
            val confirmed=if(plan.patch.all { (k,v) -> k in result && sameField(result[k],v) }) result
                else readDay(day,key)
            plan.patch.filter { (k,v) -> sameField(confirmed[k],v) }
        }
        vault.save(receipt,JsonObject((retained+accepted).filterValues { it!=JsonNull }).toString())
        check(accepted.size == plan.patch.size)
        return plan
    }
    fun connectFood(origin: String,token: String) = lock.locked {
        require(providerValidOrigin(origin) && token.isNotBlank())
        check(Json.parseToJsonElement(providerRequest("$origin/health","Bearer $token")).jsonObject["ok"] == JsonPrimitive(true))
        vault.save("food","$origin\n$token")
    }

    override fun detail(query:String,id:Long):FoodHit {
        val session=checkNotNull(vault.get("food"))
        return mobile.detail(session,query,id)
    }
    override fun search(query: String,page:Int): List<FoodHit> {
        if(query.isBlank()) return emptyList()
        val saved = checkNotNull(vault.get("food"))
        if (saved.startsWith("{")) return mobile.search(saved,query,page)
        require(query.trim().length<=120 && page==0)
        val (origin,token) = saved.split('\n')
        val body = proxyQuery(query.trim(),providerCountry(),providerLanguage())
        val rows=Json.parseToJsonElement(providerRequest("$origin/search","Bearer $token",body,"POST")).jsonArray
        if("barcode" in body) return foodRows(rows).take(1).withCode(query.trim()).map { it.copy(detailed=true) }
        return rows.take(15).map { FoodHit(it.jsonPrimitive.content.take(500)) }
    }
}
