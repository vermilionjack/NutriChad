package app.nutrichad

import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.serialization.json.buildJsonObject
import platform.Foundation.NSTemporaryDirectory

class IosParityCoreTest {
    @Test fun decimalArithmeticRemainsFixedPointAndUsesHalfUp() {
        assertEquals("9007199254740993.000001", ("9007199254740993".toBigDecimal() + "1e-6".toBigDecimal()).toPlainString())
        assertEquals("-1.3", "-1.25".toBigDecimal().setScale(1, UiHalfUp).toPlainString())
        assertEquals("0.33", BigDecimal.ONE.divide(3.toBigDecimal(), 2, UiHalfUp).toPlainString())
        assertEquals("1000", "1000.000".toBigDecimal().stripTrailingZeros().toPlainString())
        assertFailsWith<ArithmeticException> { "0.1".toBigDecimal().longValueExact() }
        assertEquals("{\"value\":9007199254740993.000001}",
            buildJsonObject { put("value", "9007199254740993.000001".toBigDecimal()) }.toString())
    }

    @Test fun calendarUsesOriginalOffsetAndCivilTimeRules() {
        assertEquals(LocalDate.of(2028,2,29), LocalDate.of(2028,1,31).plusMonths(1))
        assertEquals(29, LocalDate.of(2028,2,1).lengthOfMonth())
        val zone = ZoneId.of("Europe/Stockholm")
        val missing = LocalDate.of(2026,3,29).atTime(LocalTime.parse("02:30")).atZone(zone).toOffsetDateTime()
        assertEquals("2026-03-29T03:30+02:00", missing.toString())
        val repeated = LocalDate.of(2026,10,25).atTime(LocalTime.parse("02:30")).atZone(zone).toOffsetDateTime()
        assertEquals("2026-10-25T02:30+02:00", repeated.toString())
        assertEquals(missing.toInstant(), OffsetDateTime.parse("2026-03-29T01:30Z").toInstant())
        assertTrue(LocalTime.parse("12:01") > LocalTime.parse("12:00"))
        assertEquals("cafe", "Café".key())
    }

    @Test fun readsAndroidZipAndRoundTripsNativeArchiveWithPhoto() = inTemp { dir ->
        // java.util.zip.ZipOutputStream, the Android writer: DEFLATE with local data descriptor.
        val jvm = File(dir, "android.zip")
        val bytes = Base64.decode(ANDROID_ZIP)
        jvm.writeBytes(bytes)
        assertEquals(bytes.size.toLong(), jvm.length())
        assertTrue(jvm.isFile)
        assertEquals(bytes.digest(), archiveFingerprint(jvm))
        assertEquals(1900, Transfer.read(jvm).data.settings.goal)

        val native = File(dir, "native.zip")
        val photo = byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte(),0xd9.toByte())
        val picture = Photo(photo.digest(), photo.size)
        val data = Archive(1,SCALE,emptyList(),emptyList(),emptyList(),listOf(picture),Settings(goal = 2200))
        Transfer.write(native, data) { photo }
        val restored = Transfer.read(native) { id, raw ->
            assertEquals(picture.id,id)
            assertContentEquals(photo,raw)
        }
        assertEquals(Restore(data,0),restored)

        val damaged = native.readBytes()
        // Flip the first local member payload, not the CRC/central directory.
        damaged[30+"nutrichad.json".length] = (damaged[30+"nutrichad.json".length].toInt() xor 1).toByte()
        native.writeBytes(damaged)
        assertFails { Transfer.read(native) }
    }

    @Test fun sqliteKeepsPreviousIosDiaryAndSettingsOnceAcrossReopen() = inTemp { dir ->
        val day = "2026-12-26"
        val iso = "${day}T08:30:00Z"
        val ms = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        val previous = ManualDiary(null)
        assertNull(previous.setGoals("2000","150","",""))
        assertNull(previous.put(null,"batch","entry","product",day,ms,"UTC",0,iso,
            "Café","125","г","123.45","10","",""))
        val file = File(dir,"diary.db")
        IosStoreDb(file).let { db ->
            try {
                db.migrateManual(previous.save())
                val store = Store(db,dir)
                val view = store.load(day)
                assertEquals(2000,view.settings.goal)
                assertEquals(150L*SCALE,view.settings.proteinGoal)
                assertEquals("entry",view.rows.single().second.id)
                assertEquals(125L*SCALE,view.rows.single().second.item.portion.amount)
                store.apply(view.settings.copy(goal=2100))
            } finally { db.close() }
        }
        IosStoreDb(file).let { db ->
            try {
                db.migrateManual(previous.save())
                val store = Store(db,dir)
                assertEquals(2100,store.load(day).settings.goal)
                assertEquals(1,store.snapshot().entries.size)
                store.undo("batch")
                assertTrue(store.load(day).rows.isEmpty())
            } finally { db.close() }
        }
    }

    private fun inTemp(test: (File) -> Unit) {
        val dir = File(File(NSTemporaryDirectory()),"nutrichad-core-"+coreUuid())
        assertTrue(dir.mkdirs())
        try { test(dir) } finally { dir.delete() }
    }

    private companion object {
        const val ANDROID_ZIP = "UEsDBBQACAgIAAAAIQAAAAAAAAAAAAAAAAAOAAkAbnV0cmljaGFkLmpzb25VVAUAAQAAAACrVipLLSrOzM9TsjLUUSpOTsxJBbIMwEBHqaAoP6U0uaRYySo6VkcpKbEkOSMVyknNKynKhHEKMvJL8qHs4tSSksy8dCCvWik9PzEHaJylgUFtLQBQSwcI5xx04VQAAABqAAAAUEsBAhQAFAAICAgAAAAhAOccdOFUAAAAagAAAA4ACQAAAAAAAAAAAAAAAAAAAG51dHJpY2hhZC5qc29uVVQFAAEAAAAAUEsFBgAAAAABAAEARQAAAJkAAAAAAA=="
    }
}
