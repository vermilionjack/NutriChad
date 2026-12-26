package app.nutrichad

import kotlin.test.*

class AppleDecimalTest {
    @Test fun exactManualTotals() {
        val diary=ManualDiary(null)
        assertNull(diary.put(null,"b","e","p","2026-01-03",1767484800000L,"UTC",0,
            "2026-01-04T00:00:00Z","Rice","150","г","130","","5","20"))
        assertEquals("195,0",manualTotal(diary,"2026-01-03",0))
        assertEquals("—",manualTotal(diary,"2026-01-03",1))
        assertEquals("7,5",manualTotal(diary,"2026-01-03",2))
    }
}
