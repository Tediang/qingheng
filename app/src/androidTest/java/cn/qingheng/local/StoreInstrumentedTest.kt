package cn.qingheng.local

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.json.JSONObject
import java.util.UUID

class StoreInstrumentedTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: Store
    private lateinit var name: String
    @Before fun setup() { name="test-${UUID.randomUUID()}.db";db=Store(context,name) }
    @After fun cleanup() {db.close();context.deleteDatabase(name)}
    @Test fun memberEditPreservesAssignmentsAndDeleteRetainsMeasurements() {
        val m=Member(name="测试家人",height=170.0);db.saveMember(m)
        val r=Reading(time=1700000000000,kg=71.25,owner=m.id);db.add(r)
        db.saveMember(m.copy(name="修改称呼"));assertEquals(m.id,db.readings().single().owner)
        db.deleteMember(m.id);assertNull(db.readings().single().owner);assertEquals(71.25,db.readings().single().kg,0.0)
    }
    @Test fun duplicateNotificationDoesNotCreateSecondMeasurement() {
        val r=Reading(time=1700000000000,kg=71.25,key="scale:timestamp:packet")
        assertTrue(db.add(r));assertFalse(db.add(r.copy(id=UUID.randomUUID().toString())))
        assertEquals(1,db.readings().size)
        assertTrue(db.add(r.copy(id=UUID.randomUUID().toString(),time=r.time+60000,key="different-measurement")))
    }
    @Test fun editingSavedScaleReadingKeepsItsOriginAndDeduplication() {
        val member = Member(name = "测试家人")
        db.saveMember(member)
        val original = Reading(time = 1700000000000, kg = 71.25, source = "蓝牙 · 测试秤",
            key = "scale:edit-test", deviceTime = 1700000000000)
        assertTrue(db.add(original))
        val edited = original.copy(time = original.time + 60_000, kg = 70.5, owner = member.id, note = "校正")
        db.update(edited)
        assertFalse(db.add(original.copy(id = UUID.randomUUID().toString())))
        assertEquals(edited, db.readings().single())
        db.delete(edited.id)
        assertTrue(db.readings().isEmpty())
    }
    @Test fun backupRoundTripAndMergeKeepWeightAndAssignments() {
        val m=Member(name="家人",height=165.0);db.saveMember(m)
        val r=Reading(time=1700000000000,kg=64.3,owner=m.id,note="晚饭前")
        db.add(r);val backup=db.backup();db.delete(r.id);db.deleteMember(m.id)
        assertEquals(1,db.restore(backup));assertEquals(r,db.readings().single());assertEquals(0,db.restore(backup))
    }
    @Test fun invalidBackupIsRejectedBeforeAnyWrite() {
        val m=Member(name="家人");db.saveMember(m);db.add(Reading(time=1,kg=65.0,owner=m.id))
        val b=JSONObject(db.backup());b.getJSONArray("readings").getJSONObject(0).put("kg",-4)
        try {db.restore(b.toString());fail("Should reject invalid data")} catch(expected: IllegalArgumentException) { }
        assertEquals(65.0,db.readings().single().kg,0.0);assertEquals(1,db.members().size)
    }
    @Test fun measurementTimestampUsesTheSameBoundaryOnAddAndUpdate() {
        val atBoundary = Reading(time = MIN_READING_TIME, kg = 70.0)
        val beforeBoundary = atBoundary.copy(time = MIN_READING_TIME - 1)
        assertTrue(validReadingTime(atBoundary.time))
        assertFalse(validReadingTime(beforeBoundary.time))
        assertThrows(IllegalArgumentException::class.java) { db.add(beforeBoundary) }
        assertTrue(db.add(atBoundary))
        assertThrows(IllegalArgumentException::class.java) { db.update(beforeBoundary) }
        assertEquals(atBoundary, db.readings().single())
    }
    @Test fun csvKeepsMemberNamesAndUnassignedReadings() {
        val member = Member(name = "家人,甲")
        db.saveMember(member)
        db.add(Reading(time = 1, kg = 70.0, owner = member.id, note = "带\"引号\""))
        db.add(Reading(time = 2, kg = 69.5))
        val csv = db.csv().split("\r\n")
        assertEquals(3, csv.size)
        assertTrue(csv[1].contains("\"待分配\",\"69.5\""))
        assertTrue(csv[2].contains("\"家人,甲\",\"70.0\""))
        assertTrue(csv[2].endsWith("\"带\"\"引号\"\"\""))
    }
    @Test fun noInternetPermissionInInstalledManifest() {
        val p=context.packageManager.getPackageInfo(context.packageName,android.content.pm.PackageManager.GET_PERMISSIONS)
        assertFalse(p.requestedPermissions.orEmpty().contains("android.permission.INTERNET"))
        assertEquals(0,p.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
