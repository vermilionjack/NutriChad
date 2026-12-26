@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package app.nutrichad

import kotlinx.cinterop.*
import kotlinx.serialization.json.Json
import platform.posix.*
import platform.zlib.*

private const val ZIP_LOCAL = 0x04034b50
private const val ZIP_CENTRAL = 0x02014b50
private const val ZIP_END = 0x06054b50
private const val MAX_ENTRY = 67_108_864
private const val MAX_TOTAL = 536_870_912L
private const val MAX_ENTRIES = 20_001
private const val MAX_ARCHIVE = MAX_TOTAL + 67_108_864L
private val mediaPath = Regex("photos/[0-9a-f]{64}\\.jpg")

private class ZipFile(private val fp: CPointer<FILE>) {
    fun position(): Long = ftell(fp).also { check(it >= 0) }
    fun seek(offset: Long) { require(offset >= 0 && fseek(fp,offset,SEEK_SET) == 0) }
    fun size(): Long {
        val old = position()
        check(fseek(fp,0,SEEK_END) == 0)
        return position().also { seek(old) }
    }
    fun read(count: Int): ByteArray = ByteArray(count).also { data ->
        if (count != 0) data.usePinned {
            require(fread(it.addressOf(0),1uL,count.toULong(),fp) == count.toULong()) { "Truncated ZIP" }
        }
    }
    fun write(data: ByteArray) {
        if (data.isNotEmpty()) data.usePinned {
            check(fwrite(it.addressOf(0),1uL,data.size.toULong(),fp) == data.size.toULong()) { "Unable to write ZIP" }
        }
    }
    fun bytes(offset: Long, count: Int): ByteArray { seek(offset); return read(count) }
}
private inline fun <T> zip(file: File, mode: String, block: (ZipFile) -> T): T {
    val fp = requireNotNull(fopen(file.path,mode)) { "Unable to open ZIP" }
    return try { block(ZipFile(fp)) } finally { check(fclose(fp)==0) }
}

private fun ByteArray.u16(i: Int) = (this[i].toInt() and 255) or ((this[i+1].toInt() and 255) shl 8)
private fun ByteArray.u32(i: Int) = u16(i).toLong() or (u16(i+2).toLong() shl 16)
private fun ByteArray.w16(i: Int, n: Int) { this[i] = n.toByte(); this[i+1] = (n ushr 8).toByte() }
private fun ByteArray.w32(i: Int, n: Long) { w16(i,n.toInt()); w16(i+2,(n ushr 16).toInt()) }
private fun checksum(bytes: ByteArray): Long = if (bytes.isEmpty()) 0 else
    bytes.usePinned { crc32(0uL,it.addressOf(0).reinterpret(),bytes.size.toUInt()).toLong() }

private fun deflated(input: ByteArray, outputSize: Int, inflate: Boolean): ByteArray = memScoped {
    val stream = alloc<z_stream>()
    memset(stream.ptr,0,sizeOf<z_stream>().toULong())
    val status = if (inflate) inflateInit2_(stream.ptr,-15,zlibVersion(),sizeOf<z_stream>().toInt())
        else deflateInit2_(stream.ptr,Z_DEFAULT_COMPRESSION,Z_DEFLATED,-15,8,
            Z_DEFAULT_STRATEGY,zlibVersion(),sizeOf<z_stream>().toInt())
    require(status == Z_OK) { "Unable to initialize ZIP compression" }
    try {
        val output = ByteArray(outputSize.coerceAtLeast(1))
        val source = if (input.isEmpty()) ByteArray(1) else input
        source.usePinned { src -> output.usePinned { dst ->
            stream.next_in = src.addressOf(0).reinterpret()
            stream.avail_in = input.size.toUInt()
            stream.next_out = dst.addressOf(0).reinterpret()
            stream.avail_out = output.size.toUInt()
            val end = if (inflate) platform.zlib.inflate(stream.ptr,Z_FINISH) else deflate(stream.ptr,Z_FINISH)
            require(end == Z_STREAM_END && stream.total_in.toLong() == input.size.toLong()) { "Invalid ZIP deflate stream" }
            val written = stream.total_out.toInt()
            if (inflate) require(written == outputSize) { "Unexpected ZIP entry size" }
            output.copyOf(written)
        } }
    } finally { if (inflate) inflateEnd(stream.ptr) else deflateEnd(stream.ptr) }
}

private data class ZipRecord(val name: String, val size: Int, val compressed: Int, val crc: Long,
                             val method: Int, val flags: Int, val offset: Long)
private class ZipReader(private val file: ZipFile) {
    private val centralStart: Long
    val entries: Map<String,ZipRecord>
    init {
        val fileSize = file.size()
        require(fileSize in 22..MAX_ARCHIVE)
        val tailStart = (fileSize - 65557).coerceAtLeast(0)
        val tail = file.bytes(tailStart,(fileSize-tailStart).toInt())
        val at = (tail.size - 22 downTo 0).firstOrNull {
            tail.u32(it) == ZIP_END.toLong() && it + 22 + tail.u16(it+20) == tail.size
        } ?: throw IllegalArgumentException("ZIP end record not found")
        require(tail.u16(at+4) == 0 && tail.u16(at+6) == 0)
        val count = tail.u16(at+10)
        require(count in 1..MAX_ENTRIES && count == tail.u16(at+8))
        centralStart = tail.u32(at+16)
        val centralEnd = centralStart + tail.u32(at+12)
        require(centralEnd == tailStart + at && centralStart < centralEnd)
        file.seek(centralStart)
        var total = 0L
        entries = buildMap {
            repeat(count) {
                val header = file.read(46)
                require(header.u32(0) == ZIP_CENTRAL.toLong() && header.u16(34) == 0)
                val flags = header.u16(8)
                val method = header.u16(10)
                require(flags and 1 == 0 && method in setOf(0,8)) { "Unsupported ZIP encoding" }
                val uncompressed = header.u32(24)
                val compressed = header.u32(20)
                require(uncompressed <= MAX_ENTRY && compressed <= MAX_ENTRY + 262144L)
                total += uncompressed
                require(total <= MAX_TOTAL)
                val nameBytes = header.u16(28)
                require(nameBytes in 1..128)
                val name = file.read(nameBytes).decodeToString(throwOnInvalidSequence = true)
                require(name == "nutrichad.json" || mediaPath.matches(name))
                val next = file.position() + header.u16(30) + header.u16(32)
                require(next <= centralEnd)
                file.seek(next)
                val offset = header.u32(42)
                require(offset+30 <= centralStart)
                require(put(name, ZipRecord(name,uncompressed.toInt(),compressed.toInt(),
                    header.u32(16),method,flags,offset)) == null) { "Duplicate ZIP entry" }
            }
        }
        require(file.position() == centralEnd)
    }

    fun read(record: ZipRecord, limit: Int): ByteArray {
        require(record.size <= limit && record.compressed <= limit + 262144)
        val header = file.bytes(record.offset,30)
        require(header.u32(0) == ZIP_LOCAL.toLong() && header.u16(6) == record.flags && header.u16(8) == record.method)
        val name = file.read(header.u16(26)).decodeToString(throwOnInvalidSequence = true)
        require(name == record.name)
        val payload = file.position() + header.u16(28)
        require(payload+record.compressed <= centralStart)
        val input = file.bytes(payload,record.compressed)
        val data = if (record.method == 0) input else deflated(input,record.size,true)
        require(data.size == record.size && checksum(data) == record.crc) { "ZIP member checksum mismatch" }
        return data
    }
}

private class ZipWriter(private val file: ZipFile) {
    private val central = mutableListOf<ZipRecord>()
    private var total = 0L
    fun add(name: String, bytes: ByteArray) {
        require(bytes.size <= MAX_ENTRY && central.size < MAX_ENTRIES)
        total += bytes.size
        require(total <= MAX_TOTAL)
        val compressed = deflated(bytes,compressBound(bytes.size.toULong()).toInt(),false)
        val body = if (compressed.size < bytes.size) compressed else bytes
        val method = if (body === bytes) 0 else 8
        val flags = 0x0800
        val nameBytes = name.encodeToByteArray()
        val record = ZipRecord(name,bytes.size,body.size,checksum(bytes),method,flags,file.position())
        file.write(ByteArray(30).apply {
            w32(0,ZIP_LOCAL.toLong()); w16(4,20); w16(6,flags); w16(8,method); w16(12,33)
            w32(14,record.crc); w32(18,record.compressed.toLong()); w32(22,record.size.toLong()); w16(26,nameBytes.size)
        })
        file.write(nameBytes); file.write(body)
        central += record
    }
    fun finish() {
        val start = file.position()
        central.forEach { r ->
            val name = r.name.encodeToByteArray()
            file.write(ByteArray(46).apply {
                w32(0,ZIP_CENTRAL.toLong()); w16(4,20); w16(6,20); w16(8,r.flags); w16(10,r.method); w16(14,33)
                w32(16,r.crc); w32(20,r.compressed.toLong()); w32(24,r.size.toLong())
                w16(28,name.size); w32(42,r.offset)
            })
            file.write(name)
        }
        val end = file.position()
        file.write(ByteArray(22).apply {
            w32(0,ZIP_END.toLong()); w16(8,central.size); w16(10,central.size)
            w32(12,end-start); w32(16,start)
        })
    }
}

/** Android-compatible ZIP v1. The schema and model validation are shared. */
object Transfer {
    private val format = Json { encodeDefaults = true }
    fun write(file: File, data: Archive, photo: (String) -> ByteArray) {
        data.checkData()
        zip(file,"wb") { output ->
            val writer = ZipWriter(output)
            writer.add("nutrichad.json",format.encodeToString(data).encodeToByteArray())
            data.photos.forEach { p ->
                val bytes = photo(p.id)
                require(bytes.size == p.size && bytes.digest() == p.id)
                writer.add("photos/${p.id}.jpg",bytes)
            }
            writer.finish()
        }
        require(read(file).missing == 0)
    }
    fun read(file: File, local: List<Photo> = emptyList(), save: (String,ByteArray) -> Unit = { _,_ -> }): Restore =
        zip(file,"rb") { input ->
            val reader = ZipReader(input)
            val manifest = requireNotNull(reader.entries["nutrichad.json"])
            val a = Json.decodeFromString<Archive>(reader.read(manifest,MAX_ENTRY).decodeToString(throwOnInvalidSequence = true))
            a.checkData()
            val valid = a.photos.filter { p ->
                val bytes = runCatching { reader.entries["photos/${p.id}.jpg"]?.let { reader.read(it,524288) } }.getOrNull()
                if (bytes != null && bytes.size == p.size && bytes.digest() == p.id) {
                    save(p.id,bytes)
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
