package cn.qingheng.local

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.*
import java.util.UUID
import java.util.TimeZone
import kotlin.math.abs

data class Nearby(val device: BluetoothDevice, val name: String, val rssi: Int, val hint: ScaleHint, val connectable: Boolean) {
    val mac: String get() = device.address
}

enum class ScaleHint(val label: String) {
    WELLAND("沃莱秤候选 · AFU-WL-TZ"),
    ICOMON("体脂秤候选 · FFB0 服务"),
    AFU("阿福硬件候选 · FC50 服务"),
    NAME("名称看起来像秤"),
    UNKNOWN("未识别设备")
}
@SuppressLint("MissingPermission")
class ScaleBle(private val context: Context, private val store: Store, private val changed: () -> Unit) {
    var status by mutableStateOf("尚未连接")
        private set
    var scanning by mutableStateOf(false)
        private set
    var connected by mutableStateOf(false)
        private set
    var connecting by mutableStateOf(false)
        private set
    var live by mutableStateOf<Double?>(null)
        private set
    var lastSavedReadingId by mutableStateOf<String?>(null)
        private set
    var devices = mutableStateListOf<Nearby>()
        private set
    var protocolName by mutableStateOf("自动")
        private set
    private val handler=Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val protocol=ScaleProtocol()
    private val prefs=context.getSharedPreferences("device",Context.MODE_PRIVATE)
    var bound by mutableStateOf(prefs.getString("mac",null))
        private set
    private var gatt: BluetoothGatt?=null
    private var writeChar: BluetoothGattCharacteristic?=null
    private val pending=ArrayDeque<() -> Boolean>()
    private var busy=false
    private var generation=0
    private var activeMac=""
    private var oldCycle=UUID.randomUUID().toString()
    private var oldSaved=false
    private var oldStable=false
    private var oldStableAt=0L
    private var pendingOld: ScaleSample?=null
    private var syncedTime=false
    private val logs=ArrayDeque<String>()
    fun diagnostics() = "轻衡 · Android ${Build.VERSION.SDK_INT}\n设备 $activeMac · 协议 $protocolName\n"+logs.joinToString("\n")
    private fun log(s: String) { if(logs.size>=300) logs.removeFirst();logs.addLast("${System.currentTimeMillis()} $s") }
    private fun connectionEvent(message: String) {
        log(message)
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) Log.d("QingHengBle", message)
    }
    private var activeScan: ScanCallback? = null
    private var pendingSubscriptions = 0
    fun permissions(): Array<String> = if(Build.VERSION.SDK_INT>=31) arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasPermissions() = permissions().all { context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }
    fun scan() {
        if(!hasPermissions()) {status="请先允许蓝牙权限";return}
        if(adapter?.isEnabled!=true) {status="请打开系统蓝牙后重试";return}
        if(Build.VERSION.SDK_INT in 28..30 && !context.getSystemService(LocationManager::class.java).isLocationEnabled) {status="此 Android 版本扫描蓝牙需要开启系统定位";return}
        stopScan();devices.clear()
        try {
            val scanner = adapter?.bluetoothLeScanner ?: run { status = "系统蓝牙扫描器不可用"; return }
            val callback = newScanCallback()
            activeScan = callback
            scanner.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback)
            scanning=true;status="正在搜索，请轻踩秤唤醒"
            handler.postDelayed({ if(activeScan === callback) stopScan() },30000)
        } catch(e: Exception) { stopScan(); status="扫描失败：${e.message}" }
    }
    fun stopScan() {
        val callback = activeScan ?: return
        activeScan = null
        if(hasPermissions()) runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        scanning = false
        if (gatt == null) {
            val available = devices.filter { it.isTargetScale(bound) && it.connectable }
            status = when {
                available.any { it.mac != bound } -> "找到沃莱秤，请选择连接"
                available.isNotEmpty() -> "找到已记住的秤，可以直接连接"
                else -> "没找到沃莱秤，请靠近并轻踩后重试"
            }
        }
    }
    private fun newScanCallback() = object: ScanCallback() {
        override fun onScanResult(type: Int,r: ScanResult) {
            handler.post {
                if (activeScan !== this) return@post
                val index = devices.indexOfFirst { it.mac == r.device.address }
                val previous = devices.getOrNull(index)
                val name = r.scanRecord?.deviceName?.takeIf { it.isNotBlank() } ?: previous?.name
                    ?: runCatching { r.device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "未命名设备"
                val services = r.scanRecord?.serviceUuids.orEmpty().map { it.uuid } + r.scanRecord?.serviceData.orEmpty().keys.map { it.uuid }
                val hint = when {
                    name.startsWith("AFU-WL-TZ", true) || name.contains("FG2508", true) -> ScaleHint.WELLAND
                    uuid("FFB0") in services -> ScaleHint.ICOMON
                    uuid("FC50") in services -> ScaleHint.AFU
                    listOf("FG2508", "WELLAND", "ICOMON", "SCALE", "沃莱").any { name.contains(it, true) } -> ScaleHint.NAME
                    else -> ScaleHint.UNKNOWN
                }
                val bestHint = minOf(hint, previous?.hint ?: ScaleHint.UNKNOWN)
                val d = Nearby(r.device, name, r.rssi, bestHint, r.isConnectable || previous?.connectable == true)
                if (bestHint != ScaleHint.UNKNOWN && previous?.hint != bestHint) {
                    connectionEvent("候选 ${d.hint.label} · ${d.name} · 尾号 ${d.mac.takeLast(5)} · 可连接 ${d.connectable} · 广播服务 $services")
                }
                if (index >= 0) devices[index] = d else devices.add(d)
            }
        }
        override fun onScanFailed(code: Int) { handler.post {
            if (activeScan !== this) return@post
            stopScan()
            status="蓝牙扫描失败（$code），请稍后重试"
        } }
    }
    fun connect(mac: String, mode: String="自动") {
        if(!hasPermissions()) {status="请先允许蓝牙权限";return}
        stopScan();disconnect();protocol.force(mode);protocolName=mode;activeMac=mac;syncedTime=false
        oldCycle=UUID.randomUUID().toString();oldSaved=false;oldStable=false;pendingOld=null
        status="正在连接沃莱秤";log("连接 $mac，模式 $mode")
        connecting=true
        try {gatt=(devices.firstOrNull { it.mac == mac }?.device ?: adapter?.getRemoteDevice(mac))?.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE)
            val token=generation;handler.postDelayed({ if(token==generation && !connected) {disconnect();status="连接超时，请唤醒秤并关闭阿福后重试"} },20000)
        } catch(e: Exception) {fail("连接失败：${e.message}")}
    }
    fun disconnect() {
        generation++;pending.clear();pendingSubscriptions=0;busy=false;connected=false;connecting=false;live=null
        runCatching {gatt?.disconnect();gatt?.close()};gatt=null;writeChar=null
        status="尚未连接"
    }
    fun close() {stopScan();disconnect()}
    private fun enqueue(op: () -> Boolean) {pending.addLast(op);pump()}
    private fun pump() {
        if(busy||pending.isEmpty())return
        busy=true;val op=pending.removeFirst();val token=generation
        if(!runCatching(op).getOrDefault(false)) {fail("蓝牙操作未被接受，请重新连接");return}
        handler.postDelayed({ if(token==generation && busy) fail("蓝牙响应超时，请重新连接") },5000)
    }
    private fun complete() {busy=false;generation++;pump()}
    private fun fail(reason: String) {log(reason);disconnect();status=reason}
    private fun send(frames: List<ByteArray>) {
        val c=writeChar ?: return
        frames.forEach { bytes -> enqueue {
            log("TX ${c.uuid} ${bytes.hex()}")
            c.writeType=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            val hasResponse=c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE !=0
            if(!hasResponse)c.writeType=BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            c.value=bytes
            val ok=gatt?.writeCharacteristic(c)==true
            // Many Android stacks emit no callback for WRITE_NO_RESPONSE.
            val token=generation
            if(ok && !hasResponse)handler.postDelayed({if(busy && token==generation) complete()},80)
            ok
        } }
    }
    private fun receive(bytes: ByteArray) {
        log("RX ${bytes.size} 字节")
        try {
            val result=protocol.accept(bytes);protocolName=protocol.kind
            result.info?.let {status=it}
            result.sample?.let(::saveSample)
            // Save synchronously before ACK; failure leaves the scale's measurement unacknowledged.
            result.ack?.let { send(protocol.ack(it)) }
            if(!syncedTime && protocol.kind!="自动") {
                syncedTime=true
                send(protocol.timeCommand(System.currentTimeMillis()/1000,TimeZone.getDefault().getOffset(System.currentTimeMillis())/1000))
            }
        } catch(e: Exception) {log("解析／保存失败 ${e.message}");status="未能读取这次测量，请重新上秤"}
    }
    private fun saveSample(s: ScaleSample) {
        require(s.kg.isFinite() && s.kg in 0.0..300.0)
        if (!s.history) live=s.kg
        if(!s.stable) {
            if(oldStable && s.kg<1.0) {oldStable=false;oldSaved=false;pendingOld=null;oldCycle=UUID.randomUUID().toString()}
            return
        }
        if(s.kg<0.5)return
        if(protocol.kind=="27" && !s.history) {
            if(oldStable && (abs((pendingOld?.kg ?: s.kg)-s.kg)>.1 || System.currentTimeMillis()-oldStableAt>15000)) {
                oldCycle=UUID.randomUUID().toString();oldSaved=false;pendingOld=null;oldStable=false
            }
            if(!oldStable) oldStableAt=System.currentTimeMillis()
            oldStable=true
            if(oldSaved) return
            pendingOld=s
            // A follow-up packet can carry the final weight for the same weighing.
            val cycle=oldCycle
            handler.postDelayed({if(oldCycle==cycle && !oldSaved) {
                pendingOld?.let { p -> persist(p,"$activeMac:27:$cycle"); oldSaved=true }
            }},1500)
            return
        }
        val key=privateReadingKey("$activeMac:${s.seconds}:${s.kg}:${s.impedance}")
        persist(s,key)
    }
    private fun persist(s: ScaleSample,key: String) {
        val now=System.currentTimeMillis();val reported=s.seconds?.times(1000)
        val time=reported?.takeIf { it in 946684800000L..(now+86400000) } ?: now
        val r=Reading(time=time,kg=s.kg,owner=store.defaultRecordOwner(),
            source="蓝牙 · $activeMac · $protocolName${if(s.history) " · 历史" else ""}",key=key,deviceTime=reported)
        if (store.add(r)) {
            if (!s.history) lastSavedReadingId=r.id
            changed()
        }
    }
    private val callback=object: BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt,statusCode: Int,state: Int) {handler.post {
            if(g!==gatt)return@post
            if(statusCode!=BluetoothGatt.GATT_SUCCESS || state==BluetoothProfile.STATE_DISCONNECTED) {fail("连接断开（$statusCode），点击已绑定设备重连");return@post}
            if(state==BluetoothProfile.STATE_CONNECTED) {status="正在识别蓝牙服务";enqueue {g.discoverServices()} }
        }}
        override fun onServicesDiscovered(g: BluetoothGatt,code: Int) {handler.post {
            if(g!==gatt)return@post
            if(code!=BluetoothGatt.GATT_SUCCESS) {fail("服务发现失败：$code");return@post}
            connectionEvent("已发现服务 ${g.services.map { it.uuid }} · 尾号 ${activeMac.takeLast(5)}")
            if (g.getService(uuid("FFB0")) == null && g.getService(uuid("FC50")) != null) {
                fail("已找到阿福设备（FC50），当前版本还不能读取这种协议的测量")
                return@post
            }
            val service=g.getService(uuid("FFB0"))
            writeChar=service?.getCharacteristic(uuid("FFB1"))
            if(writeChar==null) {fail("该设备没有已分析的 FFB0/FFB1 服务；尚不支持此固件");return@post}
            val notify=listOfNotNull(service?.getCharacteristic(uuid("FFB2")),service?.getCharacteristic(uuid("FFB3")))
            if(notify.isEmpty()) {fail("未找到测量通知特征");return@post}
            pendingSubscriptions=notify.size
            notify.forEach {c -> enqueue {
                val descriptor=c.getDescriptor(uuid("2902")) ?: return@enqueue false
                if(!g.setCharacteristicNotification(c,true)) return@enqueue false
                descriptor.value=if(c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                g.writeDescriptor(descriptor)
            } }
            complete()
        }}
        override fun onDescriptorWrite(g: BluetoothGatt,d: BluetoothGattDescriptor,code: Int) {handler.post {
            if(g!==gatt || pendingSubscriptions==0)return@post
            if(code!=0) {fail("启用测量通知失败：$code");return@post}
            pendingSubscriptions--
            complete()
            if(g!==gatt || pendingSubscriptions!=0)return@post
            connected=true
            connecting=false
            bound=g.device.address
            prefs.edit().putString("mac",bound).apply()
            status="已连接 · 请上秤测量"
            if(!syncedTime && protocol.kind!="自动") {
                syncedTime=true
                send(protocol.timeCommand(System.currentTimeMillis()/1000,TimeZone.getDefault().getOffset(System.currentTimeMillis())/1000))
            }
        }}
        override fun onCharacteristicWrite(g: BluetoothGatt,c: BluetoothGattCharacteristic,code: Int) {handler.post {
            if(g!==gatt)return@post
            if(code!=0)fail("写入失败：$code") else if(c.writeType==BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) complete()
        }}
        override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic) {val bytes=c.value?.copyOf() ?: return;handler.post {if(g===gatt)receive(bytes)}}
        override fun onCharacteristicChanged(g: BluetoothGatt,c: BluetoothGattCharacteristic,value: ByteArray) {val bytes=value.copyOf();handler.post {if(g===gatt)receive(bytes)}}
    }
    private fun uuid(short: String) = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")
}

fun Nearby.isTargetScale(bound: String?) = hint == ScaleHint.WELLAND || mac == bound
