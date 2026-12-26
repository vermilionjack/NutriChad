package app.nutrichad

import platform.Foundation.NSDecimalNumber
import platform.Foundation.NSDecimalNumberHandler
import platform.Foundation.NSRoundingMode

private object AppleDecimal : DecimalMath<NSDecimalNumber> {
    private fun handler(scale: Int) = NSDecimalNumberHandler(roundingMode=NSRoundingMode.NSRoundPlain,scale=scale.toShort(),
        raiseOnExactness=false,raiseOnOverflow=true,raiseOnUnderflow=false,raiseOnDivideByZero=true)
    override fun decimal(text: String) = NSDecimalNumber(string=text)
    override fun multiply(left: NSDecimalNumber, right: NSDecimalNumber) = left.decimalNumberByMultiplyingBy(right)
    override fun divide(left: NSDecimalNumber, right: NSDecimalNumber, scale: Int) = left.decimalNumberByDividingBy(right,withBehavior=handler(scale))
    override fun add(left: NSDecimalNumber, right: NSDecimalNumber) = left.decimalNumberByAdding(right)
    override fun round(value: NSDecimalNumber, scale: Int): String {
        val rounded = value.decimalNumberByRoundingAccordingToBehavior(handler(scale)).stringValue
        return if (scale == 0) rounded else rounded.substringBefore('.') + "." +
            rounded.substringAfter('.', "").padEnd(scale, '0')
    }
}
fun manualTotal(diary: ManualDiary, day: String, index: Int): String = diary.display(day,index,AppleDecimal)
