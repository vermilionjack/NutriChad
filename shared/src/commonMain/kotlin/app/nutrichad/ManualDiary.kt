package app.nutrichad

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Minimal platform-neutral local diary state. Not the Android ZIP transfer format.
@Serializable internal data class ManualState(val batches: List<Batch> = emptyList(),
    val entries: List<Entry> = emptyList(), val goals: List<Long?> = List(4) { null })

data class ManualRow(val id: String, val name: String, val amount: String, val unit: String,
    val kcal: String, val protein: String, val fat: String, val carbs: String)

class ManualDiary(saved: String?) {
    private val format = Json { encodeDefaults = true }
    private var state = saved?.let { format.decodeFromString<ManualState>(it) } ?: ManualState()
    fun save(): String = format.encodeToString(state)
    private fun items(day: String) = state.entries.filter { e -> state.batches.any { it.id == e.batchId && it.diaryDay == day } }
    fun rows(day: String): List<ManualRow> = items(day).map { e ->
        val p = e.item.snapshot
        val n = p.nutrients.values().map { it?.raw().orEmpty() }
        ManualRow(e.id,p.name,e.item.portion.amount.raw(),e.item.portion.unit,n[0],n[1],n[2],n[3])
    }
    fun goal(index: Int): String = state.goals[index]?.raw().orEmpty()
    fun setGoals(kcal: String, protein: String, fat: String, carbs: String): String? = attempt {
        val values = listOf(kcal,protein,fat,carbs).map { if (it.isBlank()) null else number(it).also { n -> require(n>0) } }
        require(values[0]?.let { it % SCALE == 0L && it <= 99999*SCALE } != false)
        state = state.copy(goals=values)
    }
    fun put(id: String?, batchId: String, entryId: String, productId: String, day: String,
            ms: Long, zone: String, offsetSeconds: Int, iso: String, name: String,
            amount: String, unit: String, kcal: String, protein: String, fat: String, carbs: String): String? = attempt {
        require(name.isNotBlank() && unit in listOf("г","мл","порц."))
        val n = listOf(kcal,protein,fat,carbs).map { if (it.isBlank()) null else number(it) }
        val base = Portion(if (unit=="порц.") SCALE else SCALE*100,unit)
        val portion = Portion(number(amount),unit)
        val existing = id?.let { key -> state.entries.single { it.id==key } }
        val product = Product(existing?.item?.snapshot?.id ?: productId,name,base,
            Nutrients(n[0],n[1],n[2],n[3]),last=portion)
        val item = Item(product,portion)
        item.validate()
        if(existing==null) {
            val (batch,entries) = confirmDiary(Draft(batchId,day,listOf(item)),ms,zone,offsetSeconds,iso) { entryId }
            state = state.copy(batches=state.batches+batch,entries=state.entries+entries)
        } else {
            state = state.copy(entries=state.entries.map { if(it.id==id) it.copy(item=item,editedIso=iso,modifiedMs=ms) else it },
                batches=state.batches.map { if(it.id==existing.batchId) it.copy(updatedAtMs=ms) else it })
        }
    }
    fun remove(id: String): String? = attempt {
        val entry = state.entries.single { it.id==id }
        state=state.copy(entries=state.entries.filterNot { it.id==id },batches=state.batches.filterNot { it.id==entry.batchId })
    }
    fun <T> display(day: String, index: Int, math: DecimalMath<T>): String {
        val list = items(day).map { it.item }
        val result = list.totalValue(index,math)
        val amount = if(list.isEmpty()) math.decimal("0") else result.amount
        return (amount?.let { math.round(it,1) }?.replace('.',',') ?: "—") + if(result.partial) "*" else ""
    }
    private inline fun attempt(action: ()->Unit): String? = try { action(); null } catch(e: IllegalArgumentException) {
        "Проверьте название, количество и значения пищевой ценности."
    } catch(e: NoSuchElementException) { "Запись не найдена." }
}
