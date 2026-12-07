@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package cn.qingheng.local

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.UUID

private val recordDay = DateTimeFormatter.ofPattern("uuuu年M月d日", java.util.Locale.CHINA)
private val recordTime = DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.CHINA)

private enum class ExportFormat(val extension: String) { JSON("json"), CSV("csv") }

class MainActivity : ComponentActivity() {
    private lateinit var store: Store
    private lateinit var ble: ScaleBle
    private var revision by mutableIntStateOf(0)
    private var pendingExport: ExportFormat? = null
    private var backupBusy by mutableStateOf(false)
    private val exporter=registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val format = pendingExport
        pendingExport = null
        if (uri != null) backupOperation("导出", { db ->
            checkNotNull(format) { "导出请求已失效，请重试" }
            val text = when (format) {
                ExportFormat.JSON -> db.backup()
                ExportFormat.CSV -> "\uFEFF" + db.csv()
            }
            check(text.isNotBlank()) { "未生成导出内容" }
            contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { out ->
                out.write(text)
            } ?: error("无法写入文件")
            "文件已导出"
        })
    }
    private val importer=registerForActivityResult(ActivityResultContracts.OpenDocument()) {uri ->
        if (uri != null) backupOperation("导入", { db ->
            val text=contentResolver.openInputStream(uri)?.use {input ->
                val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);var total=0
                while(true) {val n=input.read(buffer);if(n<0)break;total+=n;require(total<=20_000_000){"备份超过 20 MB"};out.write(buffer,0,n)}
                out.toByteArray().toString(Charsets.UTF_8)
            } ?: error("无法读取文件")
            "导入完成，新增 ${db.restore(text)} 条记录"
        }, refresh = true)
    }
    private fun backupOperation(label: String, operation: (Store) -> String, refresh: Boolean = false) {
        backupBusy = true
        lifecycleScope.launch {
            try {
                val message = withContext(Dispatchers.IO) { Store(applicationContext).use(operation) }
                if (refresh) revision++
                toast(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("${label}失败：${e.message ?: "请重试"}")
            } finally {
                backupBusy = false
            }
        }
    }
    private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if(ble.hasPermissions()) ble.scan() else toast("未获得蓝牙权限，可继续查看和手动记录")
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingExport = ExportFormat.entries.firstOrNull { it.name == savedInstanceState?.getString("pendingExport") }
        store=Store(applicationContext);ble=ScaleBle(this,store){revision++}
        setContent {QingTheme {App()} }
    }
    override fun onDestroy() {ble.close();store.close();super.onDestroy()}
    private fun toast(s: String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingExport?.let { outState.putString("pendingExport", it.name) }
    }
    private fun export(format: ExportFormat) {
        pendingExport = format
        try {
            exporter.launch("轻衡-${LocalDate.now()}.${format.extension}")
        } catch (_: android.content.ActivityNotFoundException) {
            pendingExport = null
            toast("找不到可保存文件的应用")
        }
    }
    private fun scan() {if(ble.hasPermissions()) ble.scan() else permissions.launch(ble.permissions())}

    @Composable private fun App() {
        var page by rememberSaveable {mutableIntStateOf(0)}
        var fullscreen by remember { mutableStateOf(false) }
        BackHandler(fullscreen) { fullscreen = false }
        if (fullscreen) DisposableEffect(Unit) {
            val originalOrientation = requestedOrientation
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            val originalBehavior = controller.systemBarsBehavior
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            onDispose {
                requestedOrientation = originalOrientation
                controller.systemBarsBehavior = originalBehavior
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        var snapshot by remember { mutableStateOf<Pair<List<Member>, List<Reading>>?>(null) }
        var loadFailed by remember { mutableStateOf(false) }
        LaunchedEffect(revision) {
            loadFailed = false
            try {
                val needsInitialization = snapshot == null
                snapshot = withContext(Dispatchers.IO) {
                    Store(applicationContext).use { db ->
                        if (needsInitialization) db.ensureDefaultMember()
                        db.snapshot()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                loadFailed = true
                if (snapshot != null) toast("无法刷新本地记录，请重试")
            }
        }
        val data = snapshot
        if (data == null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(), contentAlignment = Alignment.Center) {
                if (loadFailed) QingAction(onClick = { revision++ }) { Text("读取失败，重试") }
                else CircularProgressIndicator(Modifier.semantics { contentDescription = "正在读取本地记录" })
            }
            return
        }
        val (members, readings) = data
        var selectedMember by rememberSaveable {mutableStateOf<String?>(null)}
        LaunchedEffect(members) {if(members.none {it.id==selectedMember}) selectedMember=members.firstOrNull()?.id}
        var memberDialog by remember {mutableStateOf<Member?>(null)}
        var addMember by remember {mutableStateOf(false)}
        var editing by remember {mutableStateOf<Reading?>(null)}
        var manual by remember {mutableStateOf(false)}
        var deleteMember by remember {mutableStateOf<Member?>(null)}
        var deleteReading by remember {mutableStateOf<Reading?>(null)}
        var detail by remember {mutableStateOf<Reading?>(null)}
        val unassigned = remember(readings) { readings.count { it.owner == null } }
        QingScaffold(page, { page = it }, fullscreen, unassigned) {
                if (!fullscreen && page == 0) Text("趋势", Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                when(page) {
                    0 -> Trends(members,readings,selectedMember,{selectedMember=it},{manual=true},{page=2},fullscreen,{fullscreen=it})
                    1 -> Records(members,readings,{manual=true},{editing=it},{detail=it},{deleteReading=it})
                    2 -> {
                        val saved = readings.firstOrNull { it.id == ble.lastSavedReadingId }
                            ?: readings.firstOrNull { it.source.startsWith("蓝牙 · ") && !it.source.endsWith(" · 历史") }
                        Devices(saved,members.firstOrNull { it.id == saved?.owner },{ editing=it },{ id ->
                            selectedMember=id
                            page=0
                        })
                    }
                    3 -> LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                        item {Title("家人", if (members.singleOrNull()?.id == DEFAULT_MEMBER_ID) "只有一个人时，测量会自动归到这里。" else "添加身高后可查看每个人的 BMI 曲线。")}
                        items(members,key={it.id}) {m ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                Text(m.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                                Text("${m.height?.let {"身高 ${number(it)} cm · "}.orEmpty()}${readings.count {it.owner==m.id}} 条记录",
                                    style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                FlowRow {
                                    TextButton(onClick={memberDialog=m}) {Text("编辑资料")}
                                    if (m.id != DEFAULT_MEMBER_ID) TextButton(onClick={deleteMember=m}) {Text("移除成员",color=MaterialTheme.colorScheme.error)}
                                }
                                HorizontalDivider()
                            }
                        }
                        item {QingAction(onClick={addMember=true}) {Text("添加家庭成员")}}
                        item {BackupPanel()}
                    }
                }
        }
        if(addMember || memberDialog!=null) MemberDialog(memberDialog,dismiss={addMember=false;memberDialog=null}) {m ->
            store.saveMember(m);revision++;addMember=false;memberDialog=null
        }
        if(manual || editing!=null) ReadingDialog(editing,members,selectedMember,{manual=false;editing=null}) {r ->
            if(editing==null) store.add(r) else {
                store.update(r)
                toast("记录已更新")
            }
            revision++;manual=false;editing=null
        }
        deleteMember?.let {m -> Confirm("移除 ${m.name}？","测量记录会保留并转为待分配。",{deleteMember=null}) {
            store.deleteMember(m.id);store.ensureDefaultMember(assignExisting=false);revision++;deleteMember=null
        } }
        deleteReading?.let { r ->
            val owner = members.find { it.id == r.owner }?.name ?: "待分配"
            AlertDialog(
                onDismissRequest={deleteReading=null}, title={Text("删除这条记录？")},
                icon={Icon(Icons.Default.Warning, contentDescription=null, tint=DeletionWarning)},
                text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("${number(r.kg)} kg · $owner",style=MaterialTheme.typography.titleMedium)
                    Text(dateLabel(r.time,true))
                    Text("只删除手机上的这条记录，不能直接撤销。")
                }},
                confirmButton={TextButton(onClick={store.delete(r.id);revision++;deleteReading=null;toast("记录已删除")}) {
                    Text("确认删除",color=MaterialTheme.colorScheme.error)
                }},
                dismissButton={TextButton(onClick={deleteReading=null}) {Text("取消")}},
            )
        }
        detail?.let {r -> AlertDialog(onDismissRequest={detail=null},title={Text("测量详情")},text={Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("${dateLabel(r.time,true)}\n体重 ${number(r.kg)} kg")
            members.find { it.id == r.owner }?.bmi(r.kg)?.let { Text("BMI ${number(it)}") }
            Text("来源 ${r.source}")
            if (r.note.isNotBlank()) Text(r.note)
            if(r.deviceTime!=null && r.deviceTime!=r.time && r.deviceTime in 946684800000L..253402300799999L) {
                Text("秤端原始时间 ${dateLabel(r.deviceTime,true)}")
            }
        }},confirmButton={TextButton(onClick={detail=null;editing=r}){Text("编辑记录")}},
            dismissButton={TextButton(onClick={detail=null}){Text("关闭")}}) }
    }

    @Composable private fun Devices(saved: Reading?, owner: Member?, assign: (Reading) -> Unit, viewTrend: (String) -> Unit) {
        val bound = ble.bound
        val found = ble.devices.filter { it.isTargetScale(bound) && it.connectable && it.mac != bound }
            .sortedByDescending { it.rssi }
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            item {Title("沃莱 FG2508WB", "打开蓝牙，轻踩唤醒秤，关闭阿福后连接。")}
            item {Panel {
                Text(ble.status,style=MaterialTheme.typography.titleMedium)
                ble.live?.takeIf { it != saved?.kg }?.let {Text("${number(it)} kg",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.SemiBold)}
                when {
                    ble.connected -> OutlinedButton(onClick={ble.disconnect()}) {Text("断开连接")}
                    ble.connecting -> OutlinedButton(onClick={ble.disconnect()}) {Text("取消连接")}
                    ble.scanning -> OutlinedButton(onClick={ble.stopScan()}) {Text("停止搜索")}
                    bound != null -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            QingAction(onClick={ble.connect(bound)}) {Text("连接已记住的秤")}
                            TextButton(onClick={scan()}) {Text("重新搜索")}
                        }
                    }
                    else -> QingAction(onClick={scan()}) {Text("搜索沃莱秤")}
                }
            }}
            if (!ble.connected && !ble.connecting) items(found,key={it.mac}) {d -> Panel {
                Text(if (found.size == 1) "找到沃莱秤" else "沃莱秤 · ${d.mac.takeLast(5)}",style=MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick={ble.connect(d.mac)}) {Text("连接此秤")}
            }}
            if (saved != null) item { Panel {
                val outcome = if (owner == null) "待分配" else "已存到「${owner.name}」"
                Text("最近保存 ${number(saved.kg)} kg",style=MaterialTheme.typography.titleMedium,
                    modifier=Modifier.semantics {liveRegion=LiveRegionMode.Polite})
                Text("${dateLabel(saved.time,true)} · $outcome",style=MaterialTheme.typography.bodySmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                if (owner != null) TextButton(onClick={viewTrend(owner.id)}) {Text("查看趋势")}
                else OutlinedButton(onClick={assign(saved)}) {Text("分配这条记录")}
            } }
        }
    }

    @Composable private fun BackupPanel() {Panel {
        Text("数据只属于你",style=MaterialTheme.typography.titleLarge)
        Text("无需账号，无联网权限，系统云备份已关闭。卸载应用会删除本地数据，请定期导出备份。",style=MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick={export(ExportFormat.JSON)}, enabled = !backupBusy) {Text("导出完整备份")}
            TextButton(onClick={importer.launch(arrayOf("application/json","application/octet-stream","text/plain"))}, enabled = !backupBusy) {Text("导入备份（合并去重）")}
            TextButton(onClick={export(ExportFormat.CSV)}, enabled = !backupBusy) {Text("导出 CSV 表格")}
        }
        if (backupBusy) Text("正在处理文件…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }}
}

@Composable private fun QingScaffold(page: Int, navigate: (Int) -> Unit, fullscreen: Boolean, unassigned: Int, content: @Composable ColumnScope.() -> Unit) {
    val tabs=listOf("趋势",if (unassigned > 0) "记录 · $unassigned" else "记录","设备","家人")
    val icons=listOf(Icons.Default.Home,Icons.AutoMirrored.Filled.List,Icons.Default.Settings,Icons.Default.Person)
    val expanded = LocalConfiguration.current.screenWidthDp >= 840
    Scaffold(
        bottomBar = {
            if (!fullscreen && !expanded) NavigationBar {
                tabs.indices.forEach { i ->
                    NavigationBarItem(selected=page==i,onClick={navigate(i)},icon={Icon(icons[i],null)},label={Text(tabs[i])})
                }
            }
        },
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) { insets ->
        Row(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
            if (expanded && !fullscreen) NavigationRail {
                tabs.indices.forEach { i ->
                    NavigationRailItem(selected=page==i,onClick={navigate(i)},icon={Icon(icons[i],null)},label={Text(tabs[i])})
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.then(if (fullscreen) Modifier else Modifier.widthIn(max = 720.dp)).fillMaxSize(), content = content)
            }
        }
    }
}

@Composable private fun QingTheme(content: @Composable ()->Unit) {
    val dark=isSystemInDarkTheme()
    val activity=androidx.compose.ui.platform.LocalContext.current as ComponentActivity
    SideEffect {
        WindowCompat.getInsetsController(activity.window,activity.window.decorView).apply {
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
    }
    MaterialTheme(colorScheme = if (dark) QingDark else QingLight, content = content)
}
@Composable fun Panel(content: @Composable ColumnScope.()->Unit) {
    Surface(shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surface,modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
    }
}
@Composable fun Title(title: String,subtitle: String) {Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {Text(title,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold);Text(subtitle,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
@Composable fun ChoiceRow(options: List<String>,selected: String,onSelect: (String)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        options.forEach {s -> QingFilter(selected==s,{onSelect(s)},label={Text(s)})}
    }
}
@Composable private fun Confirm(title: String,text: String,dismiss: ()->Unit,confirm: ()->Unit) {
    AlertDialog(onDismissRequest=dismiss,title={Text(title)},text={Text(text)},confirmButton={TextButton(onClick=confirm){Text("确认",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick=dismiss){Text("取消")}})
}
@Composable private fun MemberDialog(member: Member?,dismiss: ()->Unit,save: (Member)->Unit) {
    var name by remember {mutableStateOf(member?.name.orEmpty())}
    var height by remember {mutableStateOf(member?.height?.let(::number).orEmpty())}
    val h=height.toDoubleOrNull()
    val valid=name.trim().isNotEmpty() && name.length<=40 && (height.isBlank() || (h!=null && h in 40.0..250.0))
    AlertDialog(onDismissRequest=dismiss,title={Text(if(member==null) "添加家人" else "编辑资料")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(name,{name=it},label={Text("称呼")},singleLine=true)
        OutlinedTextField(height,{height=it},label={Text("身高 cm（可选，用于 BMI）")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,isError=height.isNotBlank()&&(h==null||h !in 40.0..250.0))
        Text("成员资料仅保存在手机。此版本不向秤改写用户档案。",style=MaterialTheme.typography.bodySmall)
    }},confirmButton={TextButton(onClick={save(Member(member?.id ?: UUID.randomUUID().toString(),name.trim(),h))},enabled=valid){Text("保存")}},dismissButton={TextButton(onClick=dismiss){Text("取消")}})
}

@Composable private fun ReadingDialog(reading: Reading?,members: List<Member>,initial: String?,dismiss: ()->Unit,save: (Reading)->Unit) {
    var kg by remember {mutableStateOf(reading?.kg?.toString().orEmpty())}
    var note by remember {mutableStateOf(reading?.note.orEmpty())}
    var owner by remember {mutableStateOf(if(reading!=null)reading.owner else initial)}
    var time by remember {mutableLongStateOf(reading?.time ?: System.currentTimeMillis())}
    val context=androidx.compose.ui.platform.LocalContext.current
    val weight=kg.toDoubleOrNull()
    val weightValid=weight != null && validReadingWeight(weight)
    val timeValid=validReadingTime(time)
    val valid=weightValid && timeValid
    AlertDialog(onDismissRequest=dismiss,title={Text(if(reading==null) "手动记录" else "编辑记录")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("归属成员",style=MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            QingFilter(owner==null,{owner=null},label={Text("待分配")})
            members.forEach {m ->QingFilter(owner==m.id,{owner=m.id},label={Text(m.name)})}
        }
        val weightError=kg.isNotBlank() && !weightValid
        OutlinedTextField(kg,{kg=it},label={Text("体重 kg")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),isError=weightError,
            supportingText=if (weightError) ({ Text("请输入 0.5 至 300 公斤") }) else null)
        TextButton(onClick={
            val c=Calendar.getInstance().apply {timeInMillis=time}
            DatePickerDialog(context,{_,y,m,d -> c.set(y,m,d);time=c.timeInMillis},c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH)).apply {
                datePicker.minDate = MIN_READING_TIME
            }.show()
        }) {Text(dateLabel(time,true))}
        TextButton(onClick={val c=Calendar.getInstance().apply {timeInMillis=time};TimePickerDialog(context,{_,h,m ->c.set(Calendar.HOUR_OF_DAY,h);c.set(Calendar.MINUTE,m);time=c.timeInMillis},c.get(Calendar.HOUR_OF_DAY),c.get(Calendar.MINUTE),true).show()}) {Text("调整时间")}
        if (!timeValid) Text("测量时间太早，请选择较晚的日期或时间。", color=MaterialTheme.colorScheme.error, modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
        OutlinedTextField(note,{note=it.take(500)},label={Text("备注（可选）")},maxLines=3)
        if (reading?.source?.startsWith("蓝牙 · ") == true) {
            Text("修改只保存在手机，不会改写秤上的数据。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }},confirmButton={TextButton(enabled=valid,onClick={
        val base=reading ?: Reading(time=time,kg=weight!!)
        save(base.copy(kg=weight!!,owner=owner,time=time,note=note))
    }){Text("保存")}},dismissButton={TextButton(onClick=dismiss){Text("取消")}})
}

@Composable private fun Records(members: List<Member>,readings: List<Reading>,add: ()->Unit,edit: (Reading)->Unit,detail: (Reading)->Unit,delete: (Reading)->Unit) {
    val personal=members.singleOrNull()?.id == DEFAULT_MEMBER_ID
    var filter by remember(personal) {mutableStateOf(if(personal || readings.none { it.owner==null }) "全部记录" else "待分配")}
    var owner by remember {mutableStateOf<String?>(null)}
    val zone = ZoneId.systemDefault()
    val byDay = remember(readings, filter, owner, zone) {
        readings.filter { if (filter=="待分配") it.owner==null else owner==null||it.owner==owner }
            .groupBy { Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate() }
    }
    val memberNames = remember(members) { members.associate { it.id to it.name } }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(24.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        item {Title("体重记录",if(personal) "测量会自动归到 ${members.single().name}，也可在这里编辑或删除。" else "在这里编辑、分配或删除测量记录。")}
        item {ChoiceRow(listOf("待分配","全部记录"),filter,{filter=it})}
        if(filter=="全部记录")item {Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            QingFilter(owner==null,{owner=null},label={Text("所有成员")})
            members.forEach {m -> QingFilter(owner==m.id,{owner=m.id},label={Text(m.name)})}
        }}
        item {QingAction(onClick=add){Text("补记一次测量")}}
        if(byDay.isEmpty())item {Panel {Text(if(filter=="待分配") "没有待分配的测量" else "还没有记录",style=MaterialTheme.typography.titleMedium);Text("连接体脂秤同步，或手动补记。",style=MaterialTheme.typography.bodyMedium)}}
        byDay.forEach { (day, entries) ->
            item(key="day:$day") {
                Text(recordDay.format(day), modifier=Modifier.padding(top=4.dp).semantics { heading() },
                    style=MaterialTheme.typography.titleSmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(entries,key={"reading:${it.id}"}) { r ->
                Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text("${number(r.kg)} kg",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
                    val time = recordTime.format(Instant.ofEpochMilli(r.time).atZone(zone))
                    Text("$time · ${memberNames[r.owner] ?: "待分配"}",style=MaterialTheme.typography.bodyMedium,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(r.note.isNotBlank()) Text(r.note,style=MaterialTheme.typography.bodyMedium)
                    FlowRow {
                        TextButton(onClick={edit(r)}) {Text(if(r.owner==null) "编辑或分配" else "编辑")}
                        TextButton(onClick={detail(r)}) {Text("详情")}
                        TextButton(onClick={delete(r)}) {Text("删除",color=MaterialTheme.colorScheme.error)}
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
