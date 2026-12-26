package app.nutrichad

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class Row(val time: String, val body: String)
data class PhotoInfo(val id: String, val size: Int)

interface StoreDb {
    fun queries(): StoreQueries
    fun inStoreTransaction(): Boolean
    fun transaction(block: () -> Unit)
}

interface StoreQueries {
    fun media(row: Media)
    fun card(row: Card)
    fun group(row: GroupRow)
    fun line(row: Line)
    fun pref(row: Preference)
    fun clearGroups()
    fun clearCards()
    fun trimPhotos()
    fun latest(id:String):List<Row>
    fun lineById(id: String): String?
    fun batchById(id: String): String?
    fun updateLine(id: String,body: String): Int
    fun revisions(): String?
    fun logs(): String?
    fun settings(): String?
    fun image(id: String): ByteArray?
    fun photos(): List<PhotoInfo>
    fun cards(): List<String>
    fun cardOrder(): List<String>
    fun batches(): List<String>
    fun entries(): List<String>
    fun days(): List<String>
    fun day(day: String): List<Row>
    fun range(start:String,end:String):List<Row>
    fun members(id: String): List<String>
    fun undo(id: String): Int
    fun occupied(): Boolean
}

data class ViewData(val products: List<Product> = emptyList(), val rows: List<Pair<Batch,Entry>> = emptyList(),
    val days: List<String> = emptyList(), val settings: Settings = Settings(), val revision:String = "initial")
@Serializable data class Event(val ms: Long,val action: String,val duration: Long=0,val error: String?=null,val id: String="")
data class Plan(val file: File,val fingerprint:String,val before: Archive,val added: Int,val overlaps: Int,val products: Int,
    val missing: Int,val blocked: Int,val deleted: Int)
class Store(private val db: StoreDb, val cache: File, val diary: Diary = Diary(), private val changed:()->Unit = {}) {
    private val q = db.queries()
    private val lock = CoreLock()
    // Local only. Update in the same transaction as the affected lines.
    private fun revisions() = q.revisions()?.let { Json.decodeFromString<Map<String,String>>(it) }.orEmpty()
    fun revision(day:String) = withCoreLock(lock) { revisions()[day] ?: "initial" }
    private fun touch(days:Set<String>) {
        if (days.isEmpty()) return
        val next = revisions() + days.associateWith { coreUuid() }
        q.pref(Preference(3,Json.encodeToString(next)))
    }
    private fun settings() = q.settings()?.let { Json.decodeFromString<Settings>(it) } ?: Settings()
    private var catalogCache: List<Product>? = null
    private fun products():List<Product> = catalogCache ?: q.cards().map { Json.decodeFromString<Product>(it) }
        .also { if (!db.inStoreTransaction()) catalogCache=it }
    private val lookupLock=CoreLock()
    private var lookup:SearchCatalog?=null
    fun searchCatalog(catalog:List<Product>,changes:List<Product>):SearchCatalog = withCoreLock(lookupLock) {
        lookup?.takeIf { it.catalog === catalog && it.changes == changes }
            ?: SearchCatalog(catalog,changes).also { lookup=it }
    }
    fun latest(id:String):Portion? = withCoreLock(lock) {
        q.latest(id).map { Json.decodeFromString<Batch>(it.time) to Json.decodeFromString<Entry>(it.body) }
            .maxWithOrNull(addedOrder)?.second?.item?.portion }

    fun doses():List<Dose> = diaryDoses().map { it.dose }

    internal fun diaryDoses():List<DiaryDose> {
        return withCoreLock(lock) {
            val batches=q.batches().map { Json.decodeFromString<Batch>(it) }.associateBy { it.id }
            return@withCoreLock q.entries().mapNotNull { body ->
                val entry=Json.decodeFromString<Entry>(body)
                val batch = batches.getValue(entry.batchId)
                (batch to entry).caffeineDose()?.let { DiaryDose(batch.diaryDay, it) }
            }
        }
    }

    fun history(): List<Pair<String,Item>> {
        return withCoreLock(lock) {
            val dates=q.batches().map { Json.decodeFromString<Batch>(it) }.associate { it.id to it.diaryDay }
            return@withCoreLock q.entries().asReversed().map {
                val entry=Json.decodeFromString<Entry>(it)
                dates.getValue(entry.batchId) to entry.item
            }.sortedByDescending { it.first }
        }
    }
    fun range(start:String,end:String) = withCoreLock(lock) { q.range(start,end).groupBy({it.time},{Json.decodeFromString<Entry>(it.body).item}) }
    fun totals(date:LocalDate) = withCoreLock(lock) { dailyNutrition(q.day(date.toString()).map {
        Json.decodeFromString<Entry>(it.body).item
    }) }
    fun load(day: String): ViewData {
        return withCoreLock(lock) {
            val batches=mutableMapOf<String,Batch>()
            val rows=q.day(day).map { row ->
                batches.getOrPut(row.time) { Json.decodeFromString<Batch>(row.time) } to Json.decodeFromString<Entry>(row.body)
            }
            val sorted=rows.sortedWith(addedOrder)
            return@withCoreLock ViewData(products(),sorted,q.days(),settings(),revision(day))
        }
    }
    fun temp(id: String): File {
        require(id.matches(Regex("[0-9a-f]{64}")))
        return File(cache,"preview-$id")
    }
    fun image(id: String) = withCoreLock(lock) { q.image(id) ?: temp(id).takeIf { it.exists() }?.readBytes() }
    private fun put(p: Product) = q.card(Card(p.id,p.name.key(),p.photoId,Json.encodeToString(p)))
    private fun put(b: Batch) = q.group(GroupRow(b.id,b.diaryDay,b.eatenAtMs,Json.encodeToString(b)))
    private fun put(e: Entry) = q.line(Line(e.id,e.batchId,e.position,e.item.snapshot.id,
        e.item.snapshot.photoId,Json.encodeToString(e)))
    fun confirm(d: Draft) {
        withCoreLock(lock) {
            val started = coreNanoTime()
            val (batch,lines) = diary.confirm(d)
            val catalog = products().associateBy { it.id }.toMutableMap()
            var updated:List<Product>?=null
            db.transaction {
                val last = d.items.associateBy { it.snapshot.id }
                d.changes.filter { it.id in last }.forEach { catalog[it.id] = it }
                val cards = last.keys.map { catalog.getValue(it) }
                (cards + d.items.map { it.snapshot }).mapNotNull { it.photoId }.distinct().forEach { id ->
                    if (q.image(id) == null) {
                        val bytes = temp(id).readBytes()
                        require(bytes.digest() == id)
                        q.media(Media(id,bytes))
                    }
                }
                cards.forEach { put(it) }
                put(batch)
                touch(setOf(batch.diaryDay))
                lines.forEach { put(it) }
                cards.forEach { catalog[it.id]=it }
                updated=q.cardOrder().map { catalog.getValue(it) }
                log("add",started)
            }
            catalogCache=updated
            changed()
        }
    }
    fun undo(id: String) {
        withCoreLock(lock) {
            val started = coreNanoTime()
            db.transaction {
                val removed = q.members(id)
                touch(setOf(Json.decodeFromString<Batch>(requireNotNull(q.batchById(id))).diaryDay))
                catalogCache=null
                check(q.undo(id) == 1)
                apply(settings().let { it.copy(removed = it.removed + removed.map { key -> "entry/$key" }) })
                log("undo",started)
            }
            changed()
        }
    }
    fun apply(s: Settings) = withCoreLock(lock) { q.pref(Preference(1,Json.encodeToString(s))) }
    fun displayMode(percent: Boolean) = withCoreLock(lock) { settings().copy(showPercent = percent).also { apply(it) } }
    fun mergeActivities(rows: List<Workout>) = withCoreLock(lock) { apply(settings().merge(rows)) }
    fun allowance(id: String,extra: Int) {
        withCoreLock(lock) {
            val s = settings()
            apply(s.copy(workouts = s.workouts.map { if (it.id == id) it.copy(extra = extra,confirmed = true) else it }))
        }
    }
    fun saveProduct(p: Product) {
        withCoreLock(lock) {
            val started = coreNanoTime()
            Item(p).validate()
            if(p.providerKey!=null && products().any { it.saved && it.id!=p.id && it.providerKey==p.providerKey }) return
            catalogCache=null
            db.transaction {
                p.photoId?.let { id ->
                    if (q.image(id) == null) {
                        val bytes = temp(id).readBytes()
                        require(bytes.digest() == id)
                        q.media(Media(id,bytes))
                    }
                }
                put(p)
                q.trimPhotos()
                log("product",started)
            }
        }
    }
    fun snapshot() = withCoreLock(lock) { Archive(1,SCALE,products(),q.batches().map { Json.decodeFromString<Batch>(it) },
        q.entries().map { Json.decodeFromString<Entry>(it) }, q.photos().map { Photo(it.id,it.size) },settings()) }
    private fun replace(previous:Archive,a: Archive) {
        catalogCache=null
        withCoreLock(lookupLock) { lookup=null }
        a.checkData()
        fun Archive.byDay():Map<String,List<DiaryRow>> {
            val groups=batches.associateBy { it.id }
            return entries.map { groups.getValue(it.batchId) to it }.groupBy { it.first.diaryDay }
        }
        val old=previous.byDay()
        val new=a.byDay()
        touch((old.keys+new.keys).filterTo(mutableSetOf()) { old[it]!=new[it] })
        q.clearGroups()
        q.clearCards()
        a.products.forEach { put(it) }
        a.batches.forEach { put(it) }
        a.entries.forEach { put(it) }
        apply(a.settings)
        q.trimPhotos()
    }
    fun update(action: String,transform: (Archive) -> Archive) {
        withCoreLock(lock) {
            val started = coreNanoTime()
            db.transaction {
                val current = snapshot()
                val next = transform(current)
                if (next != current) replace(current,next)
                log(action,started)
            }
            changed()
        }
    }
    fun changeSettings(transform: (Settings) -> Settings) {
        withCoreLock(lock) {
            db.transaction { apply(transform(settings())) }
        }
    }
    fun edit(entry: Entry,portion: Portion,minute: Int,meal: Int?,day:String?=null,caffeine:Long?=entry.item.caffeineMg) {
        withCoreLock(lock) {
            val started = coreNanoTime()
            val today = diary.clock.millis()
            db.transaction {
                val old = q.lineById(entry.id)?.let { Json.decodeFromString<Entry>(it) }
                check(old == entry)
                val batch = Json.decodeFromString<Batch>(requireNotNull(q.batchById(entry.batchId)))
                val time = (batch to entry).time()
                val updated = if (time.toLocalTime().toSecondOfDay()/60 == minute) entry.editedIso
                    else time.withHour(minute/60).withMinute(minute%60).withSecond(0).withNano(0).toString()
                val next = entry.copy(item=entry.item.copy(portion=portion,meal=meal,caffeineMg=caffeine),editedIso=updated,modifiedMs=today)
                next.item.validate()
                if(day!=null && day!=batch.diaryDay) {
                    val (target,moved)=moveEntry(batch,next,day,diary.id(),today)
                    // Reindex only the source batch. The archive requires contiguous positions.
                    val siblings=q.members(batch.id).filterNot { it==entry.id }
                        .map { Json.decodeFromString<Entry>(requireNotNull(q.lineById(it))) }
                        .sortedBy { it.position }
                    check(q.undo(batch.id)==1)
                    if(siblings.isNotEmpty()) {
                        put(batch)
                        siblings.forEachIndexed { index,row ->
                            put(row.copy(position=index,originalPosition=row.originalPosition ?: row.position))
                        }
                    }
                    put(target)
                    put(moved)
                    catalogCache=null
                    touch(setOf(batch.diaryDay,day))
                } else {
                    check(q.updateLine(entry.id,Json.encodeToString(next)) == 1)
                    touch(setOf(batch.diaryDay))
                }
                log("edit",started)
            }
            changed()
        }
    }
    fun events(): List<Event> {
        return withCoreLock(lock) {
            val cutoff = diary.clock.millis()-settings().retention*86400000L
            val old = q.logs()?.let { Json.decodeFromString<List<Event>>(it) }.orEmpty()
            val recent = old.filter { it.ms >= cutoff }
            if (old.size != recent.size) q.pref(Preference(2,Json.encodeToString(recent)))
            return@withCoreLock recent
        }
    }
    fun clearLog() = withCoreLock(lock) { q.pref(Preference(2,"[]")) }
    fun log(action: String,started: Long,error: String?=null) {
        withCoreLock(lock) {
            val rows = listOf(Event(diary.clock.millis(),action,(coreNanoTime()-started)/1000000,error,diary.id()))+events().take(499)
            q.pref(Preference(2,Json.encodeToString(rows)))
        }
    }
    fun export(file: File) {
        withCoreLock(lock) {
            val started = coreNanoTime()
            Transfer.write(file,snapshot()) { requireNotNull(q.image(it)) }
            log("export",started)
        }
    }
    fun inspect(file: File,validate: (String) -> Unit): Plan {
        return withCoreLock(lock) {
            val before = snapshot()
            val hash=archiveFingerprint(file)
            val result = Transfer.read(file,before.photos)
            val a = result.data
            a.settings.themes.forEach(validate)
            val ids = before.entries.map { it.id }.toSet()
            val cards = before.products.map { it.id }.toSet()
            val merged = before.combine(a)
            merged.checkData()
            val kept = merged.entries.map { it.id }.toSet()
            return@withCoreLock Plan(file,hash,before,a.entries.count { it.id !in ids && it.id in kept },
                a.entries.count { it.id in ids && it.id in kept },a.products.count { it.id in cards },
                result.missing,a.entries.count { it.id !in kept },ids.count { it !in kept })
        }
    }
    fun restore(file: File,validate: (String) -> Unit,commit: () -> Unit): Int {
        return withCoreLock(lock) {
            require(!q.occupied() && settings().workouts.isEmpty()) { "occupied" }
            return@withCoreLock publish(inspect(file,validate),commit)
        }
    }
    fun publish(plan: Plan,commit: () -> Unit): Int {
        return withCoreLock(lock) {
            val started = coreNanoTime()
            check(archiveFingerprint(plan.file)==plan.fingerprint)
            var missing = 0
            db.transaction {
                val before = snapshot()
                check(before == plan.before)
                val result = Transfer.read(plan.file,before.photos) { id,bytes ->
                    if (q.image(id) == null) q.media(Media(id,bytes))
                }
                replace(before,before.combine(result.data))
                missing = result.missing
                log(if (missing == 0) "import" else "import_missing",started)
                commit()
            }
            changed()
            return@withCoreLock missing
        }
    }
}
