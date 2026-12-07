package cn.qingheng.local

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import java.time.*
import kotlin.math.sin

/** Explicitly invoked QA fixture only. This class is never packaged in the user APK. */
class PreviewSeedTest {
    @Test fun seedWhenExplicitlyRequested() {
        if(InstrumentationRegistry.getArguments().getString("preview")!="true") return
        Store(InstrumentationRegistry.getInstrumentation().targetContext).use {db ->
            val m=Member("preview-alice","小林",170.0);val b=Member("preview-bob","阿宁",165.0)
            db.saveMember(m);db.saveMember(b)
            val today=LocalDate.now()
            repeat(90) {i ->
                val t=today.minusDays((89-i).toLong()).atTime(7,30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                db.add(Reading("preview-$i",t,74.0-i*.035+sin(i*.8)*.3,owner=m.id,source="手动",key="preview-$i"))
                if(i%3==0)db.add(Reading("preview-b-$i",t+3600000,60.0+sin(i*.3)*.5,owner=b.id,source="手动",key="preview-b-$i"))
            }
            db.add(Reading("preview-unassigned",System.currentTimeMillis(),72.35,source="测试测量（合成数据）",key="preview-unassigned"))
        }
    }
}
