package cn.qingheng.local

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reimplemented from this APK's ICBleScaleGeneralProtocolV2 and ICBleScale27Protocol.
 * No account, cloud binding, Wi-Fi configuration, firmware or history-delete commands. */
data class ScaleSample(val kg: Double, val stable: Boolean, val seconds: Long? = null,
    val impedance: List<Double> = emptyList(), val history: Boolean = false)
data class Decoded(val sample: ScaleSample? = null, val ack: Int? = null, val info: String? = null)
fun ByteArray.hex() = joinToString("") { "%02X".format(it.toInt() and 255) }
private fun ByteArray.u(i: Int) = this[i].toInt() and 255
// ICStreamBuffer.SetLittleEndian(true) actually reads/writes network byte order in this APK.
// Follow the bytecode operations, not the misleading method name.
private fun ByteArray.le(i: Int) = ByteBuffer.wrap(this,i,4).order(ByteOrder.BIG_ENDIAN).int
private fun ByteArray.short(i: Int) = (u(i) shl 8) or u(i+1)
private fun packedKg(word: Int, fallback: Int = 0): Double {
    val g = word and 0x3ffff
    val div = ((word ushr 18) and 7).let { if(it==0) fallback else it }
    // Same quantization as ICCommon.gunit_general; raw lower 18 bits are grams.
    return when(div) {
        0 -> ((g+5)/10)/100.0
        1 -> { val x=if(g%10==9) g+10 else g; val c=x/10; (c+c%2)/100.0 }
        2 -> { val c=(g+20)/10; ((c/10)*10 + if(c%10>=5) 5 else 0)/100.0 }
        3 -> ((g+50)/100)/10.0
        4 -> { val x=g/10;val c=(if(x%10==9) x+10 else x)/10;(c+c%2)/10.0 }
        else -> g/1000.0
    }
}

class ScaleProtocol {
    var kind: String = "自动"
        private set
    var kgDivision = 0
        private set
    private var impTenths = false
    private var parts = ArrayList<ByteArray>()
    private var incomingId = -1
    private var total = 0
    private var lastPart = 0L
    private var unit = 0
    private var seq = 0
    private var oldType = 0x20
    private var lastKg: Double? = null
    fun force(value: String) { reset();kind=value }
    fun reset() { kind="自动";parts.clear();incomingId=-1;kgDivision=0;impTenths=false;lastKg=null;seq=0 }

    fun accept(frame: ByteArray, now: Long = System.currentTimeMillis()): Decoded {
        require(frame.size in 5..512) { "数据包长度无效" }
        val old = frame.size==20 && frame.u(18) in listOf(0xd5,0xd6,0xd8,0xdf) &&
            ((2..18).sumOf { frame.u(it) } and 31)==(frame.u(19) and 31)
        if(kind=="27" || (kind=="自动" && old)) {
            require(old) { "27 协议校验失败" }; kind="27";return decode27(frame)
        }
        val id=frame.u(0);val size=frame.short(1);val index=frame.u(3)
        require(size in 1..4096) { "分包长度越界" }
        val payload=frame.copyOfRange(4,frame.size-1)
        require((payload.sumOf { it.toInt() and 255 } and 31)==(frame.last().toInt() and 31)) { "数据校验失败" }
        if(index==0) { parts.clear();incomingId=id;total=size;unit=(frame.last().toInt() ushr 5) and 7 }
        require(incomingId==id && total==size && index==parts.size && (index==0 || now-lastPart<=3000)) { "分包缺失或顺序错误" }
        parts.add(frame.copyOf());lastPart=now
        val count=parts.sumOf { it.size-5 }
        require(count<=total) { "分包超长" }
        if(count<total) return Decoded()
        val data=ByteArrayOutputStream().apply { parts.forEach { write(it,4,it.size-5) } }.toByteArray()
        parts.clear();kind="V2"
        return decodeV2(data,id)
    }
    private fun decodeV2(d: ByteArray, id: Int): Decoded {
        val cmd=d.u(0);val p=d.copyOfRange(1,d.size)
        when(cmd) {
            0xa1,0xaa -> {
                require(p.size>=9)
                val flags=p.le(0); kgDivision=flags and 7;impTenths=flags ushr 28 and 1 == 1
                return Decoded(ack=id,info="V2 · 已识别体重协议")
            }
            0xa2 -> {
                require(p.size>=7)
                return Decoded(sample=ScaleSample(packedKg(p.le(1),kgDivision),false))
            }
            0xa5,0xa7 -> {
                require(p.size>=15)
                val n=p.u(9);require(n<=64 && p.size>=15+2*n) { "阻抗数据不完整" }
                val imp=List(n) { p.short(10+it*2)/(if(impTenths) 10.0 else 1.0) }
                return Decoded(ScaleSample(packedKg(p.le(4),kgDivision),true,p.le(0).toLong() and 0xffffffffL,
                    imp,history=cmd==0xa5),id)
            }
            0xa0 -> return Decoded(info="命令已响应")
        }
        // Unsupported commands are never interpreted as a measurement or acknowledged as saved.
        return Decoded(info="收到 V2 命令 %02X（未解析）".format(cmd))
    }
    private fun decode27(f: ByteArray): Decoded {
        oldType=f.u(1) and 0x7f
        val p=f.copyOfRange(2,18)
        when(f.u(18)) {
            0xd5 -> {
                val w=p.le(0);val kg=packedKg(w);val stable=(w ushr 31)==1
                lastKg=kg
                return Decoded(ScaleSample(kg,stable),info="27 · ${if(stable) "体重稳定" else "测量中"}")
            }
            0xd6 -> {
                val n=p.u(0);require(n<=6 && p.size>=3+2*n)
                val mode=p.u(2+2*n)
                val kg=if(mode==1) { require(p.size>=7+2*n);packedKg(p.le(3+2*n)) } else lastKg
                return Decoded(kg?.let { ScaleSample(it,true) })
            }
            0xd8 -> {
                // Retain only the standard one-frame history layout; variant 42 is intentionally unknown.
                require(oldType!=42) { "27 历史变体 42 尚未验证，已保留诊断包" }
                val mode=p.u(0);val time=p.le(1).toLong() and 0xffffffffL;val word=p.le(5)
                val imp=when(mode) {
                    0 -> {val n=p.u(12);require(n<=1);List(n) { p.short(13+it*2).toDouble() }}
                    2 -> {val n=p.u(10);require(n<=2);List(n) { p.short(11+it*2).toDouble() }}
                    else -> listOf(p.short(9).toDouble(),p.short(11).toDouble())
                }
                return Decoded(ScaleSample(packedKg(word),true,time,imp,history=true))
            }
        }
        return Decoded(info="27 · 设置响应")
    }
    fun encodeV2(payload: ByteArray, size: Int = 20): List<ByteArray> {
        require(size in 6..512 && payload.isNotEmpty())
        val id=seq++ and 255;val len=payload.size;val chunk=size-5
        return payload.toList().chunked(chunk).mapIndexed { i, bytes ->
            byteArrayOf(id.toByte(),len.toByte(),(len ushr 8).toByte(),i.toByte()) + bytes.toByteArray() +
                byteArrayOf(((bytes.sumOf { it.toInt() and 255 } and 31) or ((unit and 7) shl 5)).toByte())
        }
    }
    fun ack(id: Int) = encodeV2(byteArrayOf(0xb0.toByte(),id.toByte(),0))
    fun timeCommand(seconds: Long, offsetSeconds: Int): List<ByteArray> {
        if(kind=="27") {
            val b=ByteBuffer.allocate(19).order(ByteOrder.BIG_ENDIAN)
            b.put(0xac.toByte()).put(oldType.toByte()).put(8).putInt(seconds.toInt()).put((offsetSeconds/900).toByte())
            b.position(18);b.put(0xdf.toByte());val raw=b.array()
            return listOf(raw+byteArrayOf(((2..18).sumOf { raw.u(it) } and 255).toByte()))
        }
        val tz=(kotlin.math.abs(offsetSeconds)/60) or if(offsetSeconds<0) 0x8000 else 0
        val payload=ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).put(0xbd.toByte()).put(0xa4.toByte()).putInt(seconds.toInt()).putShort(tz.toShort()).array()
        return encodeV2(payload)
    }
}
