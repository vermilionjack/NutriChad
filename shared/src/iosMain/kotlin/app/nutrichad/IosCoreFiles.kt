@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package app.nutrichad

import kotlinx.cinterop.*
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.Foundation.*
import kotlin.time.TimeSource

internal typealias CoreLock = NSRecursiveLock
internal inline fun <T> withCoreLock(lock: CoreLock, operation: () -> T): T {
    lock.lock()
    return try { operation() } finally { lock.unlock() }
}
internal fun coreUuid() = NSUUID().UUIDString
private val coreTimeOrigin = TimeSource.Monotonic.markNow()
internal fun coreNanoTime() = coreTimeOrigin.elapsedNow().inWholeNanoseconds
internal fun normalizeCoreText(value: String): String =
    NSString.create(string = value).decomposedStringWithCanonicalMapping

/** Platform-private paths, exposed under the original Android File contract. */
class File(val path: String) {
    constructor(parent: File, child: String) : this(parent.path.trimEnd('/') + "/" + child)
    val name get() = path.trimEnd('/').substringAfterLast('/')
    val parentFile get() = path.trimEnd('/').substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let(::File)
    val isFile get() = attributes()?.get(NSFileType) == NSFileTypeRegular
    val isDirectory get() = attributes()?.get(NSFileType) == NSFileTypeDirectory
    fun exists() = manager.fileExistsAtPath(path)
    fun delete() = manager.removeItemAtPath(path, error = null)
    fun mkdirs() = isDirectory || manager.createDirectoryAtPath(path, true, null, null)
    fun length() = when (val size = attributes()?.get(NSFileSize)) {
        is NSNumber -> size.longLongValue
        is Number -> size.toLong()
        else -> 0L
    }
    fun listFiles() = manager.contentsOfDirectoryAtPath(path, error = null)?.mapNotNull { item ->
        (item as? String)?.let { File(this, it) }
    }?.toTypedArray()
    fun readBytes() = requireNotNull(NSData.dataWithContentsOfFile(path)) { "Unable to read file" }.coreBytes()
    fun writeBytes(bytes: ByteArray) {
        check(bytes.coreData().writeToFile(path, atomically = true)) { "Unable to write file" }
    }
    fun readText() = readBytes().decodeToString(throwOnInvalidSequence = true)
    fun writeText(text: String) = writeBytes(text.encodeToByteArray())
    private fun attributes() = manager.attributesOfItemAtPath(path, error = null)
    override fun toString() = path
    override fun equals(other: Any?) = other is File && path == other.path
    override fun hashCode() = path.hashCode()
    companion object {
        private val manager get() = NSFileManager.defaultManager
        fun createTempFile(prefix: String, suffix: String?, directory: File? = null): File {
            val parent = directory ?: File(NSTemporaryDirectory())
            check(parent.mkdirs())
            val f = File(parent, prefix + coreUuid() + (suffix ?: ".tmp"))
            f.writeBytes(ByteArray(0))
            return f
        }
    }
}
internal fun NSData.coreBytes(): ByteArray {
    require(length <= Int.MAX_VALUE.toULong())
    return bytes?.readBytes(length.toInt()) ?: ByteArray(0)
}
internal fun ByteArray.coreData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
fun ByteArray.digest(): String {
    val result = ByteArray(CC_SHA256_DIGEST_LENGTH)
    result.usePinned { out ->
        if (isEmpty()) CC_SHA256(null, 0u, out.addressOf(0).reinterpret())
        else usePinned { input -> CC_SHA256(input.addressOf(0), size.toUInt(), out.addressOf(0).reinterpret()) }
    }
    return result.hex()
}

internal fun archiveFingerprint(file: File): String = memScoped {
    val handle = requireNotNull(NSFileHandle.fileHandleForReadingAtPath(file.path))
    val context = alloc<CC_SHA256_CTX>()
    check(CC_SHA256_Init(context.ptr) == 1)
    try {
        while (true) {
            val part = handle.readDataOfLength(65536uL)
            if (part.length == 0uL) break
            check(CC_SHA256_Update(context.ptr, part.bytes, part.length.toUInt()) == 1)
        }
    } finally { handle.closeFile() }
    val result = ByteArray(CC_SHA256_DIGEST_LENGTH)
    result.usePinned { check(CC_SHA256_Final(it.addressOf(0).reinterpret(), context.ptr) == 1) }
    result.hex()
}
