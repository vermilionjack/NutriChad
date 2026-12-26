package app.nutrichad

import java.text.Normalizer

typealias BigDecimal = java.math.BigDecimal
val UiHalfUp: java.math.RoundingMode get() = java.math.RoundingMode.HALF_UP
typealias File = java.io.File
typealias LocalDate = java.time.LocalDate
typealias LocalTime = java.time.LocalTime
typealias OffsetDateTime = java.time.OffsetDateTime
typealias Clock = java.time.Clock
typealias Instant = java.time.Instant
typealias ZoneId = java.time.ZoneId
typealias YearMonth = java.time.YearMonth
typealias DateTimeFormatter = java.time.format.DateTimeFormatter
typealias Locale = java.util.Locale
internal typealias CoreLock = java.util.concurrent.locks.ReentrantLock
internal inline fun <T> withCoreLock(lock: CoreLock, operation: () -> T): T {
    lock.lock()
    return try { operation() } finally { lock.unlock() }
}
internal fun normalizeCoreText(value: String) = Normalizer.normalize(value, Normalizer.Form.NFD)
internal fun coreUuid() = java.util.UUID.randomUUID().toString()
internal fun coreNanoTime() = System.nanoTime()
internal fun archiveFingerprint(file: File): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val bytes = ByteArray(65536)
        while (true) {
            val n = input.read(bytes)
            if (n < 0) break
            digest.update(bytes, 0, n)
        }
    }
    return java.util.Base64.getEncoder().encodeToString(digest.digest())
}
