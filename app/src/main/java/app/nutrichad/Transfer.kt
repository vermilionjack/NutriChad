package app.nutrichad

import java.io.*
import java.security.MessageDigest
import java.time.*
import java.util.zip.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

fun ByteArray.digest() = MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
fun InputStream.limited(max: Int): ByteArray {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        require(result.size()+n <= max) { "too_large" }
        result.write(buffer,0,n)
    }
    return result.toByteArray()
}
object Transfer {
    private val format = Json { encodeDefaults = true }
    fun write(file: File, data: Archive, photo: (String) -> ByteArray) {
        data.checkData()
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            z.putNextEntry(ZipEntry("nutrichad.json"))
            z.write(format.encodeToString(data).encodeToByteArray())
            for (p in data.photos) {
                z.putNextEntry(ZipEntry("photos/${p.id}.jpg"))
                z.write(photo(p.id))
            }
        }
        require(read(file).missing == 0)
    }

    fun read(file: File, local: List<Photo> = emptyList(), save: (String,ByteArray) -> Unit = { _,_ -> }): Restore = ZipFile(file).use { z ->
        val paths = mutableSetOf<String>()
        val allowed = Regex("photos/[0-9a-f]{64}\\.jpg")
        var size = 0L
        z.entries().asSequence().forEach {
            require(paths.add(it.name) && (it.name == "nutrichad.json" || allowed.matches(it.name)))
            require(it.size in 0..67108864L)
            size += it.size
            require(size <= 536870912 && paths.size <= 20001)
        }
        val manifest = requireNotNull(z.getEntry("nutrichad.json"))
        fun bytes(entry: ZipEntry, limit: Int) = z.getInputStream(entry).use { it.limited(limit) }.also {
            require(CRC32().apply { update(it) }.value == entry.crc)
        }
        val a = Json.decodeFromString<Archive>(bytes(manifest,67108864).decodeToString(throwOnInvalidSequence = true))
        a.checkData()
        val valid = a.photos.filter { p ->
            val b = try { z.getEntry("photos/${p.id}.jpg")?.let { bytes(it,524288) } }
                catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
            if (b != null && b.size == p.size && b.digest() == p.id) {
                save(p.id,b)
                true
            } else false
        }
        val ids = (valid+local).map { it.id }.toSet()
        fun Product.clean() = copy(photoId = photoId?.takeIf { it in ids })
        Restore(a.copy(products = a.products.map { it.clean() }, photos = valid,
            entries = a.entries.map { it.copy(item = it.item.copy(snapshot = it.item.snapshot.clean())) }),
            a.photos.size-valid.size)
    }
}
