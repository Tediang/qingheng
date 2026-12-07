package cn.qingheng.local

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Protocol fixtures are constructed from APK field layouts, not real FG2508WB captures. */
class ScaleProtocolTest {
    private fun bytes(hex: String)=hex.replace(" ","").chunked(2).map {it.toInt(16).toByte()}.toByteArray()
    private fun incoming(payload: ByteArray,id: Int=7,chunk: Int=15): List<ByteArray> = payload.toList().chunked(chunk).mapIndexed {i,p ->
        byteArrayOf(id.toByte(),(payload.size ushr 8).toByte(),payload.size.toByte(),i.toByte())+p.toByteArray()+byteArrayOf((p.sumOf {it.toInt() and 255} and 31).toByte())
    }
    private fun measurement(cmd: Int=0xa7,seconds: Int=1700000000): ByteArray = ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN)
        .put(cmd.toByte()).putInt(seconds).putInt(72350).put(72).put(2).putShort(500).putShort(550).putInt(123).put(0).array()
    private fun decode(p: ScaleProtocol,payload: ByteArray): Decoded {
        var r=Decoded();incoming(payload).forEach {r=p.accept(it)};return r
    }
    @Test fun stableMeasurementReassemblesBigEndianFields() {
        val r=decode(ScaleProtocol(),measurement());val s=r.sample!!
        assertEquals(72.35,s.kg,.0001);assertEquals(1700000000L,s.seconds)
        assertEquals(listOf(500.0,550.0),s.impedance)
        assertTrue(s.stable);assertFalse(s.history);assertEquals(7,r.ack)
    }
    @Test fun historyIsDistinguishedFromRealtime() {assertTrue(decode(ScaleProtocol(),measurement(0xa5)).sample!!.history)}
    @Test fun optionalCompositionDoesNotAffectWeightOrHistoryDeduplicationInput() {
        val p=ScaleProtocol()
        val info=ByteArray(24);info[0]=0xaa.toByte();info[1]=0x10 // bit 28: impedance / 10
        info[5]=90; info[23]=0x20 // feature mask bit 5 at payload offset 19
        decode(p,info)
        val raw=measurement().dropLast(1).toByteArray()+byteArrayOf(1,0,237.toByte())
        val r=decode(p,raw).sample!!
        assertEquals(72.35,r.kg,.001);assertEquals(listOf(50.0,55.0),r.impedance)
    }
    @Test fun corruptChecksumIsRejected() {
        val frame=incoming(measurement()).first();frame[6]=(frame[6].toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java) {ScaleProtocol().accept(frame)}
    }
    @Test fun missingFirstFragmentIsRejected() {assertThrows(IllegalArgumentException::class.java){ScaleProtocol().accept(incoming(measurement())[1])}}
    @Test fun fragmentTimeoutIsRejected() {
        val p=ScaleProtocol();val f=incoming(measurement());p.accept(f[0],0)
        assertThrows(IllegalArgumentException::class.java){p.accept(f[1],3001)}
    }
    @Test fun impossibleImpedanceCountIsRejected() {
        val b=measurement();b[10]=65
        assertThrows(IllegalArgumentException::class.java){decode(ScaleProtocol(),b)}
    }
    @Test fun liveWeightIsNotACompletedMeasurement() {
        val p=bytes("A2 00 00011A9E 48 00") // 72350 g
        assertFalse(decode(ScaleProtocol(),p).sample!!.stable)
    }
    @Test fun transmitHeaderAndClockPayloadUseDifferentByteOrders() {
        val f=ScaleProtocol().timeCommand(0x01020304,28800).single()
        assertArrayEquals(bytes("00 08 00 00 BD A4 01 02 03 04 01 E0 0C"),f)
    }
    private fun old(command: Int,payload: ByteArray): ByteArray {
        val b=ByteArray(20);b[0]=0xac.toByte();b[1]=0x20;payload.copyInto(b,2);b[18]=command.toByte()
        b[19]=((2..18).sumOf {b[it].toInt() and 255} and 31).toByte();return b
    }
    @Test fun old27FollowUpKeepsWeight() {
        val p=ScaleProtocol();val r=p.accept(old(0xd5,bytes("80011A9E00")))
        assertEquals("27",p.kind);assertEquals(72.35,r.sample!!.kg,.001);assertTrue(r.sample!!.stable)
        val adc=p.accept(old(0xd6,bytes("020001F4022600"))).sample!!
        assertEquals(72.35,adc.kg,.001)
    }
    @Test fun unsupportedPacketDoesNotCreateReading() {assertNull(decode(ScaleProtocol(),bytes("EE010203")).sample)}
    @Test fun chartZoomPreservesAnchorAndBounds() {
        val w=Window(0.0,86400000.0).transform(.5,0.0,2f,0.0,86400000.0)
        assertEquals(21600000.0,w.start,.01);assertEquals(64800000.0,w.end,.01)
        val bounded=w.transform(.5,99.0,1f,0.0,86400000.0);assertEquals(0.0,bounded.start,.01)
    }
    @Test fun chartNearestUsesTimeNotListPosition() {
        val p=listOf(PlotPoint(1000,70.0,"a"),PlotPoint(8000,71.0,"b"),PlotPoint(9000,69.0,"c"))
        assertEquals("b",pointAt(p,7000.0)!!.id)
    }
    @Test fun invalidWeightsAreRejected() {
        assertFalse(validReading(Reading(time=1,kg=Double.NaN)))
        assertTrue(validReading(Reading(time=1,kg=70.0)))
    }
}
