package app.nutrichad

import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP
import kotlin.test.*

class ManualDiaryTest {
    private val math = object : DecimalMath<BigDecimal> {
        override fun decimal(text: String) = text.toBigDecimal()
        override fun multiply(left: BigDecimal,right: BigDecimal)=left*right
        override fun divide(left: BigDecimal,right: BigDecimal,scale: Int)=left.divide(right,scale,HALF_UP)
        override fun add(left: BigDecimal,right: BigDecimal)=left+right
        override fun round(value: BigDecimal,scale: Int)=value.setScale(scale,HALF_UP).toPlainString()
    }
    @Test fun addEditRestoreGoalsAndUnknowns() {
        val d=ManualDiary(null)
        fun put(q:String,id:String?=null,entry:String="e1",kcal:String="130") = d.put(id,"b$entry",entry,"product$entry",
            "2026-01-03",1767484800000L,"UTC",0,"2026-01-04T00:00:00Z","Rice",q,"г",kcal,"", "5", "20")
        assertNull(put("150"))
        assertEquals("195,0",d.display("2026-01-03",0,math))
        assertEquals("—",d.display("2026-01-03",1,math))
        assertEquals("0,0",d.display("2026-01-04",0,math))
        assertNull(put("50","e1"))
        assertNull(put("100",entry="e2",kcal=""))
        assertEquals("65,0*",d.display("2026-01-03",0,math))
        assertNull(d.setGoals("2000","120","","200"))
        assertNotNull(d.setGoals("0","","",""))
        val restored=ManualDiary(d.save())
        assertEquals("2000",restored.goal(0))
        assertEquals("",restored.goal(2))
        assertEquals(2,restored.rows("2026-01-03").size)
        assertNull(restored.remove("e2"))
        assertEquals("65,0",restored.display("2026-01-03",0,math))
    }
}
