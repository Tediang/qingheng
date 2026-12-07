package cn.qingheng.local

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import java.time.*
import java.time.format.DateTimeFormatter

private val spokenDate = DateTimeFormatter.ofPattern("uuuu年M月d日 H点m分", java.util.Locale.CHINA)

@OptIn(ExperimentalLayoutApi::class)
@Composable fun Trends(members: List<Member>,readings: List<Reading>,memberId: String?,selectMember: (String)->Unit,
    manual: ()->Unit,device: ()->Unit,fullscreen: Boolean,setFullscreen: (Boolean)->Unit) {
    val context=LocalContext.current
    val prefs=remember {context.getSharedPreferences("chart",Context.MODE_PRIVATE)}
    var metric by remember {mutableStateOf("体重")}
    var period by remember {mutableStateOf("全部")}
    var smooth by remember {mutableStateOf(prefs.getBoolean("smooth",true))}
    var dots by remember {mutableStateOf(prefs.getBoolean("dots",true))}
    var zero by remember {mutableStateOf(prefs.getBoolean("zero",false))}
    var thickness by remember {mutableFloatStateOf(prefs.getFloat("width",2.5f))}
    var colorIndex by remember {mutableIntStateOf(prefs.getInt("color",0).coerceIn(0,2))}
    var settings by remember {mutableStateOf(false)}
    var rangeMenu by remember {mutableStateOf(false)}
    var chartMenu by remember {mutableStateOf(false)}
    var custom by remember {mutableStateOf(false)}
    var inspect by remember {mutableStateOf(false)}
    var fixedY by remember {mutableStateOf<Pair<Double,Double>?>(null)}
    var startDate by remember {mutableStateOf(LocalDate.now().minusDays(29))}
    var endDate by remember {mutableStateOf(LocalDate.now())}
    val member=members.find {it.id==memberId}
    val owned=remember(readings,memberId) {readings.filter {it.owner==memberId && memberId!=null}.sortedWith(compareBy<Reading> { it.time }.thenBy { it.id })}
    val zone=ZoneId.systemDefault()
    val today=LocalDate.now(zone)
    val dateRange = remember(period,startDate,endDate,today,zone) {
        when (period) {
            "全部" -> null
            "自定义" -> calendarWindow(startDate,endDate,zone)
            else -> calendarWindow(today.minusDays(period.removeSuffix("天").toLong()-1),today,zone)
        }
    }
    val points=remember(owned,metric,member?.height,dateRange) {
        owned.mapNotNull { r ->
            if (dateRange != null && (r.time < dateRange.start || r.time >= dateRange.end)) return@mapNotNull null
            val value=if(metric=="BMI") member?.bmi(r.kg) else r.kg
            value?.let { PlotPoint(r.time,it,r.id) }
        }
    }
    val base=remember(points,dateRange,today,zone) {
        fun dayOf(p: PlotPoint?) = p?.let { Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate() } ?: today
        dateRange ?: calendarWindow(dayOf(points.firstOrNull()),dayOf(points.lastOrNull()),zone)
    }
    var window by remember(points,base) {mutableStateOf(base)}
    var selectedId by remember(memberId,metric) {mutableStateOf<String?>(null)}
    val visible=points.filter {it.x in window.start..window.end}
    val selected=visible.find {it.id==selectedId} ?: visible.lastOrNull()
    val selectedIndex=selected?.let { point -> points.indexOfFirst {it.id==point.id} } ?: -1
    val unit=if(metric=="BMI") "" else "kg"
    val latest=owned.lastOrNull()
    val colors = chartColors()
    val colorNames = listOf("森林", "暖土", "暖灰")
    val listState=rememberLazyListState()
    val configuration=LocalConfiguration.current
    val chartHeight=(configuration.screenHeightDp * .32f).coerceIn(176f,256f).dp
    val compact=configuration.screenWidthDp < 360
    val bmi=latest?.let { member?.bmi(it.kg) }
    val zoomed=window.span < base.span - .001
    fun pan(fraction: Double) { window=window.transform(.5,fraction,1f,base.start,base.end) }
    fun choose(p: PlotPoint) {
        selectedId=p.id
        if (p.x !in window.start..window.end) {
            val start=(p.x-window.span/2).coerceIn(base.start,maxOf(base.start,base.end-window.span))
            window=Window(start,start+window.span)
        }
    }
    val chart: @Composable (Modifier) -> Unit = { modifier ->
        TrendChart(points,window,{window=it},selected,{selectedId=it?.id},colors[colorIndex],smooth,dots,thickness,zero,fixedY,metric,inspect,base,zone,modifier,fullscreen)
    }
    val chartHint: @Composable () -> Unit = {
        Text(when {
            visible.isEmpty() -> "当前视图没有测量，可移动图表或重置视图"
            inspect -> "单指滑动读数 · 双指缩放"
            else -> "双指缩放 · 横向拖动 · 点选读数"
        }, style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val readout: @Composable (Modifier, Boolean) -> Unit = { modifier, inline ->
        val value=selected?.value?.let(::number)
        val spoken=selected?.let { p ->
            val time=spokenDate.format(Instant.ofEpochMilli(p.time).atZone(zone))
            val total="第${selectedIndex+1}条，共${points.size}条"
            if(metric=="BMI") "BMI $value，$time，$total" else "体重 $value 公斤，$time，$total"
        } ?: "当前视图没有记录"
        val valueText = when {
            value == null -> "当前视图没有记录"
            metric == "BMI" && inline -> "BMI $value"
            else -> "$value $unit".trim()
        }
        val timestamp = selected?.let { dateLabel(it.time,true) }
        FlowRow(
            modifier.clearAndSetSemantics {
                contentDescription=spoken
                liveRegion=LiveRegionMode.Polite
            },
            horizontalArrangement=Arrangement.spacedBy(10.dp),
        ) {
            Text(valueText,modifier=if (inline) Modifier.align(Alignment.CenterVertically) else Modifier.fillMaxWidth(),
                style=if (inline) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
            timestamp?.let {
                Text(if (inline) it else "$it · 第${selectedIndex+1}条 / 共${points.size}条",
                    modifier=Modifier.align(Alignment.CenterVertically),style=MaterialTheme.typography.bodySmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val recordNavigation: @Composable () -> Unit = {
        FlowRow(Modifier.fillMaxWidth()) {
            TextButton(enabled=points.isNotEmpty() && selectedIndex!=0,onClick={choose(points.first())}) {Text("首条")}
            TextButton(enabled=selectedIndex>0,onClick={choose(points[selectedIndex-1])}) {Text("上一条")}
            TextButton(enabled=selectedIndex in 0 until points.lastIndex,onClick={choose(points[selectedIndex+1])}) {Text("下一条")}
            TextButton(enabled=points.isNotEmpty() && selectedIndex!=points.lastIndex,onClick={choose(points.last())}) {Text("末条")}
        }
    }
    if(fullscreen) {
        Column(Modifier.fillMaxSize().padding(horizontal=12.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={setFullscreen(false)}) {Icon(Icons.Default.Close,contentDescription="退出全屏")}
                readout(Modifier.weight(1f).padding(horizontal=4.dp,vertical=2.dp),true)
                IconButton(enabled=selectedIndex>0,onClick={choose(points[selectedIndex-1])}) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft,contentDescription="上一条")
                }
                IconButton(enabled=selectedIndex in 0 until points.lastIndex,onClick={choose(points[selectedIndex+1])}) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,contentDescription="下一条")
                }
                Box {
                    IconButton(onClick={chartMenu=true}) {Icon(Icons.Default.MoreVert,contentDescription="图表选项")}
                    DropdownMenu(expanded=chartMenu,onDismissRequest={chartMenu=false}) {
                        DropdownMenuItem(text={Text("首条记录")},enabled=points.isNotEmpty() && selectedIndex!=0,onClick={chartMenu=false;choose(points.first())})
                        DropdownMenuItem(text={Text("末条记录")},enabled=points.isNotEmpty() && selectedIndex!=points.lastIndex,onClick={chartMenu=false;choose(points.last())})
                        HorizontalDivider()
                        DropdownMenuItem(text={Text(if(inspect) "切换为移动图表" else "切换为滑动读数")},onClick={chartMenu=false;inspect=!inspect})
                        DropdownMenuItem(text={Text("重置视图")},onClick={chartMenu=false;window=base;selectedId=null})
                    }
                }
            }
            chart(Modifier.fillMaxWidth().weight(1f))
        }
        return
    }
    fun persist() {prefs.edit().putBoolean("smooth",smooth).putBoolean("dots",dots).putBoolean("zero",zero).putFloat("width",thickness).putInt("color",colorIndex).apply()}
    LazyColumn(Modifier.fillMaxSize(),state=listState,contentPadding=PaddingValues(start=16.dp,end=16.dp,bottom=24.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(latest!=null) item {
            Row(Modifier.fillMaxWidth().padding(horizontal=4.dp), horizontalArrangement=Arrangement.spacedBy(12.dp), verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val unitStyle = MaterialTheme.typography.titleMedium
                    val secondaryInk = MaterialTheme.colorScheme.onSurfaceVariant
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(fontFeatureSettings = "tnum")) { append(number(latest.kg)) }
                        withStyle(SpanStyle(fontSize = unitStyle.fontSize, fontWeight = FontWeight.Medium, color = secondaryInk)) { append(" kg") }
                    }, style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.SemiBold)
                    Text("最近一次 · ${dateLabel(latest.time,true)}",style=MaterialTheme.typography.bodySmall,color=secondaryInk)
                }
                if(bmi!=null) Column {
                    Text("BMI",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(number(bmi),style=MaterialTheme.typography.titleMedium)
                }
            }
        }
        item {Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            members.forEach {m -> QingFilter(memberId==m.id,{selectMember(m.id)},label={Text(m.name)},modifier=Modifier.widthIn(max=200.dp))}
        }}
        item {Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(horizontal=12.dp,vertical=8.dp)) {
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("体重","BMI").forEach { label ->
                    QingFilter(metric==label,{metric=label},label={Text(label)})
                }
                Box {
                    TextButton(onClick={rangeMenu=true},modifier=Modifier.heightIn(min=48.dp).then(
                        if(compact) Modifier.semantics { contentDescription="范围 · $period" } else Modifier
                    )) {Text(if(compact) period else "范围 · $period")}
                    DropdownMenu(expanded=rangeMenu,onDismissRequest={rangeMenu=false}) {
                        listOf("全部","7天","30天","90天","365天","自定义").forEach { option ->
                            DropdownMenuItem(text={Text(if(option=="自定义") "自定义日期" else option)},onClick={
                                rangeMenu=false
                                if(option=="自定义") custom=true else period=option
                            })
                        }
                    }
                }
                if(points.isNotEmpty()) Box {
                    IconButton(onClick={chartMenu=true}) {Icon(Icons.Default.MoreVert,contentDescription="图表选项")}
                    DropdownMenu(expanded=chartMenu,onDismissRequest={chartMenu=false}) {
                        DropdownMenuItem(text={Text("横屏全屏")},onClick={chartMenu=false;setFullscreen(true)})
                        DropdownMenuItem(text={Text("图表样式")},onClick={chartMenu=false;settings=true})
                        DropdownMenuItem(text={Text(if(inspect) "切换为移动图表" else "切换为滑动读数")},onClick={chartMenu=false;inspect=!inspect})
                        DropdownMenuItem(text={Text("重置视图")},onClick={chartMenu=false;window=base;selectedId=null})
                    }
                }
            }
            if(period=="自定义") TextButton(onClick={custom=true}) {Text("$startDate 至 $endDate")}
            if(points.isEmpty()) {
                Box(Modifier.fillMaxWidth().heightIn(min=100.dp).padding(horizontal=8.dp,vertical=12.dp),contentAlignment=Alignment.Center) {Text(when {
                    metric=="BMI" && member?.height==null ->"在家人资料中填写身高，即可查看 BMI。"
                    owned.isNotEmpty() -> "这个日期范围没有测量记录。"
                    else ->"完成一次测量或分配已有记录后，即可查看曲线。"
                },style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            } else {
                chart(Modifier.fillMaxWidth().height(chartHeight))
                chartHint()
                readout(Modifier.fillMaxWidth(),false)
                recordNavigation()
                if(zoomed) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(enabled=window.start>base.start,onClick={pan(.7)}) {Text("向前")}
                    TextButton(onClick={window=base;selectedId=null}) {Text("重置视图")}
                    TextButton(enabled=window.end<base.end,onClick={pan(-.7)}) {Text("向后")}
                }
                if(visible.isNotEmpty()) {
                    HorizontalDivider()
                    Column(Modifier.padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text("区间 ${visible.size} 次 · 平均 ${number(visible.map {it.value}.average())} $unit".trim(),style=MaterialTheme.typography.bodyMedium)
                        Text("最低 ${number(visible.minOf {it.value})} · 最高 ${number(visible.maxOf {it.value})} · 首末变化 ${number(visible.last().value-visible.first().value)} $unit".trim(),style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        } } }
        item {
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if (owned.isEmpty()) QingAction(onClick=device) {Text("连接体脂秤")}
                else OutlinedButton(onClick=device) {Text("连接体脂秤")}
                TextButton(onClick=manual) {Text("手动记录")}
            }
        }
        if (metric=="BMI" && points.isNotEmpty()) item {Text("BMI 根据成员当前填写的身高计算。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
    if(custom) {
        var s by remember {mutableStateOf(startDate)};var e by remember {mutableStateOf(endDate)}
        fun pick(d: LocalDate,done: (LocalDate)->Unit) {DatePickerDialog(context,{_,y,m,day->done(LocalDate.of(y,m+1,day))},d.year,d.monthValue-1,d.dayOfMonth).show()}
        AlertDialog(onDismissRequest={custom=false},title={Text("自定义日期区间")},text={Column {
            OutlinedButton(onClick={pick(s){s=it}}) {Text("开始 $s")}
            OutlinedButton(onClick={pick(e){e=it}}) {Text("结束 $e")}
            if(e<s)Text("结束日期不能早于开始日期",color=MaterialTheme.colorScheme.error)
        }},confirmButton={TextButton(enabled=e>=s,onClick={startDate=s;endDate=e;period="自定义";custom=false}){Text("应用")}},dismissButton={TextButton(onClick={custom=false}){Text("取消")}})
    }
    if(settings) {
        var minText by remember {mutableStateOf(fixedY?.first?.let(::number).orEmpty())}
        var maxText by remember {mutableStateOf(fixedY?.second?.let(::number).orEmpty())}
        val y1=minText.toDoubleOrNull();val y2=maxText.toDoubleOrNull()
        val valid=(minText.isBlank()&&maxText.isBlank())||(y1!=null&&y2!=null&&y1.isFinite()&&y2.isFinite()&&y1>=0&&y2>y1)
        AlertDialog(onDismissRequest={persist();settings=false},title={Text("让曲线合你心意")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Toggle("平滑曲线",smooth){smooth=it}
            Toggle("显示测量点",dots){dots=it}
            Text("线条粗细 ${"%.1f".format(thickness)}",style=MaterialTheme.typography.labelLarge)
            Slider(thickness,{thickness=it},valueRange=1f..5f)
            ChoiceRow(colorNames, colorNames[colorIndex]) { colorIndex = colorNames.indexOf(it) }
            Toggle("纵轴从零开始",zero){zero=it}
            Text("固定纵轴（留空为自动）",style=MaterialTheme.typography.labelLarge)
            OutlinedTextField(minText,{minText=it},label={Text("最小值")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
            OutlinedTextField(maxText,{maxText=it},label={Text("最大值")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
            if(!valid)Text("请填写有效范围，或将两项都清空。",color=MaterialTheme.colorScheme.error)
        }},confirmButton={TextButton(enabled=valid,onClick={fixedY=if(y1!=null&&y2!=null)y1 to y2 else null;persist();settings=false}){Text("完成")}})
    }
}
@Composable private fun Toggle(label: String,value: Boolean,change: (Boolean)->Unit) {Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {Text(label,Modifier.weight(1f));Switch(value,change)}}
