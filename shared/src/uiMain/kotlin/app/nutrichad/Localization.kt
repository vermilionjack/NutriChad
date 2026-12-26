package app.nutrichad


// Unit identifiers are part of the v1 backup contract.
fun UiContext.unitName(id: String) = if (id.startsWith("named:")) id.removePrefix("named:") else (uiStrings(this,R.array.units) + uiStrings(this,R.array.more_units))[units.indexOf(id)]

fun UiContext.problem(error: Exception, fallback: Int): String {
    val code = error.message.orEmpty()
    return when (code.substringBefore(':')) {
        "cancelled" -> getString(R.string.cancelled)
        "occupied" -> getString(R.string.occupied)
        "too_large" -> getString(R.string.too_large)
        "bad_theme" -> getString(R.string.bad_theme)
        "copy_space" -> getString(R.string.copy_space,code.substringAfter(':'))
        "restore_space" -> getString(R.string.restore_space,code.substringAfter(':'))
        else -> getString(fallback)
    }
}

fun UiContext.localized(value: String) =
    if (uiLanguage(this) == "ru") value.replace('.', ',')
    else value.replace(',', '.')
