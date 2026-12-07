package cn.qingheng.local

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

fun dateLabel(time: Long, full: Boolean = false): String = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern(if(full) "yyyy/MM/dd HH:mm" else "MM/dd"))
fun number(v: Double) = "%.2f".format(java.util.Locale.CHINA,v)

@Composable
fun TrendChart(points: List<PlotPoint>, window: Window, onWindow: (Window)->Unit,
    selected: PlotPoint?, onSelect: (PlotPoint?)->Unit, color: Color, smooth: Boolean,
    dots: Boolean, thickness: Float, zero: Boolean, fixedY: Pair<Double,Double>?, metric: String, inspect: Boolean,
    chartBounds: Window, zone: ZoneId, modifier: Modifier, fullscreen: Boolean = false) {
    val density=LocalDensity.current
    val textSize=with(density){11.sp.toPx()}
    val gutter=with(density){8.dp.toPx()}
    val right=with(density){16.dp.toPx()}
    val foreground=MaterialTheme.colorScheme.onSurfaceVariant
    val selectedColor=chartSelectionColor()
    val grid=MaterialTheme.colorScheme.outlineVariant
    val surface=if (fullscreen) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surface
    val visible=points.filter { it.x in window.start..window.end }
    val extent=visible.ifEmpty { points }
    val lo=extent.minOfOrNull { it.value } ?: 0.0
    val hi=extent.maxOfOrNull { it.value } ?: 1.0
    val padding=max((hi-lo)*.15,if(metric=="BMI") .3 else .5)
    val minY=fixedY?.first ?: if(zero) 0.0 else max(0.0,lo-padding)
    val maxY=fixedY?.second ?: max(minY+1.0,hi+padding)
    val paint=remember(textSize,foreground) {Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.textSize=textSize
        this.color=foreground.toArgb()
    }}
    val labelHeight=paint.descent()-paint.ascent()
    val top=max(gutter,labelHeight/2)
    val bottom=labelHeight*1.5f+gutter*2
    val minLeft=max(paint.measureText("%.1f".format(minY)),paint.measureText("%.1f".format(maxY)))+gutter*2
    fun leftFor(width: Float, measured: Float) = min(measured, width*.45f)
    val currentLeft by rememberUpdatedState(minLeft)
    val currentWindow by rememberUpdatedState(window)
    val currentSelect by rememberUpdatedState(onSelect)
    val currentTransform by rememberUpdatedState(onWindow)
    val currentVisible by rememberUpdatedState(visible)
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().weight(1f)
            .semantics {
                val navigation = if (fullscreen) "使用上一条和下一条查看读数，或在图表选项中跳到首条和末条。"
                    else "可使用首条、上一条、下一条和末条按钮查看记录。"
                contentDescription="${metric}时间曲线，${visible.size}个可见读数。$navigation"
            }
            .pointerInput(points,inspect,chartBounds,right) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed=false)
                    var claimed=false
                    var accumulated=Offset.Zero
                    var accumulatedZoom=1f
                    do {
                        val event=awaitPointerEvent()
                        if (event.changes.any { it.isConsumed }) break
                        val multi=event.changes.count { it.pressed && it.previousPressed } >= 2
                        val pan=event.calculatePan()
                        val zoom=event.calculateZoom()
                        val slop=viewConfiguration.touchSlop
                        if (!claimed) {
                            accumulated+=pan
                            accumulatedZoom*=zoom
                            val zoomTravel=abs(1-accumulatedZoom)*event.calculateCentroidSize(useCurrent=false)
                            if (multi) {
                                claimed=zoomTravel>slop || accumulated.getDistance()>slop
                            } else if (max(abs(accumulated.x),abs(accumulated.y))>slop) {
                                // Let the parent scroll when the first drag is vertical.
                                if (abs(accumulated.y)>=abs(accumulated.x)) break
                                claimed=true
                            }
                        }
                        if (claimed && (pan!=Offset.Zero || zoom!=1f)) {
                            val left=leftFor(size.width.toFloat(),currentLeft)
                            val width=(size.width-left-right).coerceAtLeast(1f)
                            val anchor=((event.calculateCentroid(useCurrent=false).x-left)/width).toDouble().coerceIn(0.0,1.0)
                            if(inspect && !multi) currentSelect(pointAt(currentVisible,currentWindow.timeAt(anchor)))
                            else currentTransform(currentWindow.transform(anchor,(pan.x/width).toDouble(),zoom,chartBounds.start,chartBounds.end))
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(points,right) {
                fun select(p: Offset) {
                    val left=leftFor(size.width.toFloat(),currentLeft)
                    val width=(size.width-left-right).coerceAtLeast(1f)
                    val t=currentWindow.timeAt(((p.x-left)/width).coerceIn(0f,1f).toDouble())
                    currentSelect(pointAt(currentVisible,t))
                }
                detectTapGestures(onTap=::select,onLongPress=::select)
            }) {
            val left=leftFor(size.width,minLeft)
            val w=size.width-left-right;val h=size.height-top-bottom
            if (w<=0f || h<=0f) return@Canvas
            fun x(t: Double)=left+window.fractionAt(t).toFloat()*w
            fun y(v: Double)=(top+(maxY-v)/(maxY-minY)*h).toFloat()
            paint.textAlign=Paint.Align.RIGHT
            val intervals=(h/(labelHeight+gutter)).toInt().coerceIn(1,4)
            val centeredBaseline=(paint.ascent()+paint.descent())/2
            for (i in 0..intervals) {
                val v=(1-i.toDouble()/intervals)*minY+(i.toDouble()/intervals)*maxY
                val yy=y(v)
                drawLine(grid,Offset(left,yy),Offset(left+w,yy),1.dp.toPx())
                val label="%.1f".format(v)
                if (paint.measureText(label)<=left-gutter) {
                    drawContext.canvas.nativeCanvas.drawText(label,left-gutter,yy-centeredBaseline,paint)
                }
            }
            paint.textAlign=Paint.Align.CENTER
            val ticks = timeTicks(window, zone, left, w, size.width, gutter, if (fullscreen) 7 else 4, paint::measureText)
            ticks.forEach { tick ->
                val xx = x(tick.time)
                drawLine(grid, Offset(xx, top), Offset(xx, top+h), 1.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(tick.label,tick.center,size.height-gutter-paint.descent(),paint)
            }
            // Include one outside neighbour per edge, for segments that cross into the plot.
            val first=points.indexOfFirst {it.x>=window.start}.let {if(it<0) points.size else it}
            val last=points.indexOfLast {it.x<=window.end}
            val offset = max(0,first-1)
            val rendered=points.subList(offset,min(points.size,last+2))
            drawContext.canvas.save()
            drawContext.canvas.clipRect(left,top,left+w,top+h)
            if(rendered.size>1) {
                val path=Path().apply {
                    moveTo(x(rendered[0].x),y(rendered[0].value))
                    rendered.zipWithNext().forEach { (a,b) ->
                        if (!connectReadings(a,b)) moveTo(x(b.x),y(b.value))
                        else if(smooth) {val mid=(x(a.x)+x(b.x))/2;cubicTo(mid,y(a.value),mid,y(b.value),x(b.x),y(b.value))}
                        else lineTo(x(b.x),y(b.value))
                    }
                }
                drawPath(path,color,style=Stroke(thickness.dp.toPx()))
            }
            if (last >= first) for (i in first..last) {
                val point = points[i]
                val connectedBefore = i > 0 && connectReadings(points[i-1],point)
                val connectedAfter = i < points.lastIndex && connectReadings(point,points[i+1])
                if (dots || (!connectedBefore && !connectedAfter)) {
                    drawCircle(color,3.5.dp.toPx(),Offset(x(point.x),y(point.value)))
                }
            }
            selected?.takeIf {it.x in window.start..window.end}?.let {
                drawLine(selectedColor,Offset(x(it.x),top),Offset(x(it.x),top+h),1.dp.toPx())
                drawCircle(selectedColor,6.dp.toPx(),Offset(x(it.x),y(it.value)))
                drawCircle(surface,2.5.dp.toPx(),Offset(x(it.x),y(it.value)))
            }
            drawContext.canvas.restore()
        }
        if(fixedY!=null && visible.any {it.value<minY||it.value>maxY}) Text("部分读数超出当前纵轴范围",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
    }
}
