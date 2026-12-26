package app.nutrichad

import kotlinx.serialization.Serializable

@Serializable data class Photo(val id: String, val size: Int, val format: String = "jpg")
@Serializable data class Settings(val themes: List<String> = emptyList(), val active: String? = null,
    val goal: Int? = null, val workouts: List<Workout> = emptyList(), val workoutPercent: Int = 0,
    val proteinGoal: Long? = null, val fatGoal: Long? = null, val carbsGoal: Long? = null,
    val showPercent: Boolean = false, val pounds:Boolean=false, val goalPercent:Boolean=false,
    val grouping: Int = 0, val mealNames: List<String> = List(4) { "" },
    val starts: List<Int> = listOf(0,720,1080,1320),val retention: Int = 5,
    val removed: Set<String> = emptySet(), val hideChad:Boolean=false, val caffeineHours:Double=5.0,val caffeineTarget:Double=30.0) {
    fun macros() = listOf(proteinGoal,fatGoal,carbsGoal)
    init {
        require(caffeineHours.isFinite() && caffeineHours>0 && caffeineTarget.isFinite() && caffeineTarget>0)
        require(grouping in 0..2 && starts.size == 4 && mealNames.size == 4 && retention in 1..365)
        require(starts.all { it in 0..1439 } && starts.zipWithNext().all { it.first < it.second })
        require(mealNames.all { it.length <= 60 })
        require(macros().all { it == null || it in 1 until SCALE*100000000 })
        require(workoutPercent in 0..100)
        require(goal == null || goal in 1..99999)
        require(workouts.distinctBy { it.id }.size == workouts.size)
        workouts.forEach {
            LocalDate.parse(it.date)
            require(it.id.isNotBlank() && it.seconds > 0 && it.extra in 0..99999)
        }
    }
    fun target(day: String) = goal?.toLong()?.plus(workouts.filter { it.date == day }.sumOf { it.extra.toLong() })
}
@Serializable data class Archive(
    val version: Int, val scale: Long, val products: List<Product>, val batches: List<Batch>,
    val entries: List<Entry>, val photos: List<Photo>, val settings: Settings
) {
    fun checkData() {
        require(version == 1 && scale == SCALE)
        fun unique(ids: List<String>) = ids.toSet().also { keys ->
            require(keys.size == ids.size && keys.all { it.isNotBlank() && it.length <= 100 })
        }
        val media = unique(photos.map { it.id })
        photos.forEach { require(hashPattern.matches(it.id) && it.format == "jpg" && it.size in 1..524288) }
        val catalog = unique(products.map { it.id })
        val groups = unique(batches.map { it.id })
        unique(entries.map { it.id })
        batches.forEach {
            LocalDate.parse(it.diaryDay)
            ZoneId.of(it.zone)
            val date = OffsetDateTime.parse(it.iso)
            require(date.toInstant().toEpochMilli() == it.eatenAtMs && date.offset.totalSeconds == it.offsetSeconds)
        }
        products.forEach { Item(it).validate(); require(it.photoId == null || it.photoId in media) }
        entries.forEach {
            val p = it.item.snapshot
            it.item.validate()
            it.editedIso?.let { time -> OffsetDateTime.parse(time) }
            require(it.batchId in groups && p.id in catalog && (p.photoId == null || p.photoId in media))
        }
        val byBatch = entries.groupBy { it.batchId }
        require(byBatch.keys == groups)
        byBatch.values.forEach { rows -> require(rows.map { it.position }.sorted() == rows.indices.toList()) }
        require(settings.active == null || settings.active in settings.themes)
    }
}
private val hashPattern = Regex("[0-9a-f]{64}")
data class Restore(val data: Archive, val missing: Int)
