package app.nutrichad

// Keep the same separation between the portrait and food text in the diary and PNG.
internal fun Palette.foodSurface(watermark:Boolean):androidx.compose.ui.graphics.Color {
    val surface=this[Role.foodBg]
    return if(watermark) surface.copy(alpha=surface.alpha*0.88f) else surface
}

// Reflect each axis independently, preserving the distance travelled past a wall.
internal fun reflectedPosition(distance:Float,limit:Float):Float {
    if(limit<=0f) return 0f
    val phase=distance%(2f*limit)
    return if(phase<=limit) phase else 2f*limit-phase
}
