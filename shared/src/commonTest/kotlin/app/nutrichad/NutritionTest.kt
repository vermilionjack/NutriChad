package app.nutrichad

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class NutritionTest {
    @Test fun exactFixedPointAndRoundingInputs() {
        assertEquals(98_000L, number("0,098"))
        assertEquals(100L * SCALE, number("100"))
        assertEquals(1L, number("0.000001"))
        assertEquals("0.000001", 1L.raw())
        assertEquals("-0.000001", (-1L).raw())
        assertEquals("-9223372036854.775808", Long.MIN_VALUE.raw())
        assertFailsWith<IllegalArgumentException> { number("999999999999999") }
        assertFailsWith<IllegalArgumentException> { number("-1") }
    }

    // Same expectations as the arithmetic part of original DiaryTest.
    @Test fun nutrientCompletenessAndV1Model() {
        val n = Nutrients(number("130"), number("17"), number("5"), number("2"))
        assertEquals("9", n.warning())
        assertNull(n.copy(kcal = number("121.99")).warning())
        assertEquals("1", n.copy(kcal = number("122")).warning())
        assertEquals(number("121"), n.copy(kcal = null).calculate()?.kcal)
        val p = Product("fixture", "Food", Portion(number("100"), "г"), n)
        assertEquals(p, Json.decodeFromString<Product>(Json.encodeToString(p)))
    }
}
