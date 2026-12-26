package app.nutrichad

import android.content.Context
import androidx.room.*

@Entity data class Media(@PrimaryKey val id: String, val bytes: ByteArray)
@Entity(foreignKeys = [ForeignKey(Media::class,["id"],["photo"])],
    indices = [Index("photo"), Index("search")])
data class Card(@PrimaryKey val id: String, val search: String, val photo: String?, val body: String)
@Entity(indices = [Index("day","ms","id")])
data class GroupRow(@PrimaryKey val id: String, val day: String, val ms: Long, val body: String)
@Entity(foreignKeys = [
    ForeignKey(GroupRow::class,["id"],["batch"],onDelete = ForeignKey.CASCADE),
    ForeignKey(Card::class,["id"],["product"]),
    ForeignKey(Media::class,["id"],["photo"])],
    indices = [Index("batch","position",unique = true), Index("product"), Index("photo")])
data class Line(@PrimaryKey val id: String, val batch: String, val position: Int, val product: String,
                val photo: String?, val body: String)
@Entity data class Preference(@PrimaryKey val id: Int, val body: String)
@Dao interface Queries : StoreQueries {
    @Insert override fun media(row: Media)
    @Upsert override fun card(row: Card)
    @Insert override fun group(row: GroupRow)
    @Insert override fun line(row: Line)
    @Upsert override fun pref(row: Preference)
    @Query("DELETE FROM GroupRow") override fun clearGroups()
    @Query("DELETE FROM Card") override fun clearCards()
    @Query("DELETE FROM Media WHERE NOT EXISTS (SELECT 1 FROM Line WHERE photo=Media.id) AND NOT EXISTS (SELECT 1 FROM Card WHERE photo=Media.id)") override fun trimPhotos()
    @Query("SELECT g.body AS time,l.body AS body FROM Line l JOIN GroupRow g ON l.batch=g.id WHERE l.product=:id")
    override fun latest(id:String):List<Row>
    @Query("SELECT body FROM Line WHERE id=:id") override fun lineById(id: String): String?
    @Query("SELECT body FROM GroupRow WHERE id=:id") override fun batchById(id: String): String?
    @Query("UPDATE Line SET body=:body WHERE id=:id") override fun updateLine(id: String,body: String): Int
    @Query("SELECT body FROM Preference WHERE id=3") override fun revisions(): String?
    @Query("SELECT body FROM Preference WHERE id=2") override fun logs(): String?
    @Query("SELECT body FROM Preference WHERE id=1") override fun settings(): String?
    @Query("SELECT bytes FROM Media WHERE id=:id") override fun image(id: String): ByteArray?
    @Query("SELECT id, length(bytes) AS size FROM Media") override fun photos(): List<PhotoInfo>
    @Query("SELECT c.body FROM Card c LEFT JOIN Line l ON c.id=l.product LEFT JOIN GroupRow g ON g.id=l.batch GROUP BY c.id ORDER BY MAX(g.ms) DESC,c.search,c.id") override fun cards(): List<String>
    @Query("SELECT c.id FROM Card c LEFT JOIN Line l ON c.id=l.product LEFT JOIN GroupRow g ON g.id=l.batch GROUP BY c.id ORDER BY MAX(g.ms) DESC,c.search,c.id") override fun cardOrder(): List<String>
    @Query("SELECT body FROM GroupRow ORDER BY ms,id") override fun batches(): List<String>
    @Query("SELECT l.body FROM Line l JOIN GroupRow g ON l.batch=g.id ORDER BY g.ms,g.id,l.position") override fun entries(): List<String>
    @Query("SELECT DISTINCT day FROM GroupRow") override fun days(): List<String>
    @Query("""SELECT g.body AS time,l.body AS body FROM GroupRow g JOIN Line l ON l.batch=g.id
        WHERE g.day=:day ORDER BY g.ms DESC,g.id,l.position""") override fun day(day: String): List<Row>
    @Query("""SELECT g.day AS time,l.body AS body FROM GroupRow g JOIN Line l ON l.batch=g.id
        WHERE g.day BETWEEN :start AND :end ORDER BY g.day DESC""") override fun range(start:String,end:String):List<Row>
    @Query("SELECT id FROM Line WHERE batch=:id") override fun members(id: String): List<String>
    @Query("DELETE FROM GroupRow WHERE id=:id") override fun undo(id: String): Int
    @Query("SELECT EXISTS(SELECT 1 FROM Card) OR EXISTS(SELECT 1 FROM Media) OR EXISTS(SELECT 1 FROM GroupRow)")
    override fun occupied(): Boolean
}
@Database(entities = [Media::class,Card::class,GroupRow::class,Line::class,Preference::class],
    version = 1, exportSchema = true)
abstract class Local : RoomDatabase(), StoreDb {
    abstract override fun queries(): Queries
    override fun inStoreTransaction(): Boolean = inTransaction()
    override fun transaction(block: () -> Unit) = runInTransaction(Runnable(block))
}
class NutriApp : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        // Only discard abandoned previews after the Saved State recovery window.
        Thread {
            val cutoff = System.currentTimeMillis() - 86400000
            cacheDir.listFiles()?.filter { file ->
                file.name.matches(Regex("preview-[0-9a-f]{64}|(restore|out)[0-9]+[.]zip")) &&
                    file.lastModified() < cutoff
            }?.forEach { it.delete() }
        }.start()
    }
    val providers by lazy { Providers(this) }
    val store by lazy { Store(Room.databaseBuilder(this,Local::class.java,"diary.db").build(),cacheDir) { scheduleToday() } }
}
