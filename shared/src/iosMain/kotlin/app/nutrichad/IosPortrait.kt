package app.nutrichad

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled

/** Same original silhouette, bounds, opacity and bounce velocity as the Android portrait. */
@Composable internal fun DiaryPortrait(active:Boolean,empty:Boolean) {
    val pathData=tr(R.string.chad_path)
    val face=remember(pathData) { PathParser().parsePathString(pathData).toPath().apply { fillType=PathFillType.EvenOdd } }
    val color=colors[Role.chad].let { it.copy(alpha=it.alpha*(if(empty) 0.13f else 0.075f)) }
    val density=LocalDensity.current.density
    val focused=LocalWindowInfo.current.isWindowFocused
    BoxWithConstraints(Modifier.fillMaxSize().padding(4.dp)) {
        val width=constraints.maxWidth.toFloat()
        val height=constraints.maxHeight.toFloat()
        val side=minOf(minOf(width,height)*0.68f,260f*density).toInt().toFloat()
        if(side<2) return@BoxWithConstraints
        val insetX=side*0.13f
        val insetY=side*0.01f
        val dx=width-side+2*insetX
        val dy=height-side+2*insetY
        var x by remember(dx,side,density) { mutableFloatStateOf(dx*0.5f) }
        var y by remember(dy,side,density) { mutableFloatStateOf(dy*0.5f) }
        LaunchedEffect(active,focused,dx,dy,density) {
            if(!active || !focused || UIAccessibilityIsReduceMotionEnabled()) return@LaunchedEffect
            var previous=0L
            while(isActive) {
                withFrameNanos { frame ->
                    if(previous!=0L) {
                        val dt=(frame-previous).coerceIn(0L,64000000L)/1e9f
                        if(dx>0) x=(x+dt*40f*density)%(2f*dx)
                        if(dy>0) y=(y+dt*31f*density)%(2f*dy)
                    }
                    previous=frame
                }
                delay(18)
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val px=reflectedPosition(x,dx)-insetX+side/2f
            val py=reflectedPosition(y,dy)-insetY+side/2f
            withTransform({
                translate(px,py)
                scale(side/1340f,side/1340f,Offset.Zero)
                translate(-505f,-646f)
            }) { drawPath(face,color) }
        }
    }
}
