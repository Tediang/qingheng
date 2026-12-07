package cn.qingheng.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

data class Member(val id: String = UUID.randomUUID().toString(), val name: String, val height: Double? = null)
const val DEFAULT_MEMBER_ID = "qingheng-me"
fun Member.bmi(kg: Double): Double? = height?.let { cm ->
    val meters = cm / 100
    kg / (meters * meters)
}

data class Reading(
    val id: String = UUID.randomUUID().toString(), val time: Long, val kg: Double,
    val owner: String? = null, val source: String = "手动", val key: String = id,
    val note: String = "", val deviceTime: Long? = null,
)
const val MIN_READING_TIME = 1L
fun validReadingTime(time: Long) = time >= MIN_READING_TIME
fun validReadingWeight(kg: Double) = kg.isFinite() && kg in 0.5..300.0
fun validReading(r: Reading) = validReadingWeight(r.kg) && validReadingTime(r.time) &&
    r.id.isNotBlank() && r.key.isNotBlank()

private val legacyTimedKey = Regex("(?:[0-9a-fA-F]{2}:){6}\\d+:[0-9.]+:\\[[^]]*]")
// Keep old backups and repeated scale history deduplicated without storing the packet values.
fun privateReadingKey(key: String): String = if (legacyTimedKey.matches(key)) {
    "ble-sha256:" + MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).hex()
} else key

fun Reading.json() = JSONObject().put("id", id).put("time", time).put("kg", kg)
    .put("owner", owner ?: JSONObject.NULL)
    .put("source", source).put("key", key).put("note", note)
    .put("deviceTime", deviceTime ?: JSONObject.NULL)
private fun JSONObject.nullDouble(k: String) = if (isNull(k)) null else getDouble(k)
private fun JSONObject.reading(): Reading = Reading(
    id = getString("id"), time = getLong("time"), kg = getDouble("kg"),
    owner = if (isNull("owner")) null else getString("owner"), source = getString("source"),
    key = privateReadingKey(getString("key")), note = optString("note"),
    deviceTime = if (isNull("deviceTime")) null else getLong("deviceTime"),
)

class Store(context: Context, name: String = "qingheng.db") : SQLiteOpenHelper(context, name, null, 2) {
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE members(id TEXT PRIMARY KEY,name TEXT NOT NULL,height REAL)")
        db.execSQL("CREATE TABLE readings(id TEXT PRIMARY KEY,time INTEGER NOT NULL,owner TEXT REFERENCES members(id) ON DELETE SET NULL,dedup TEXT UNIQUE NOT NULL,payload TEXT NOT NULL)")
        db.execSQL("CREATE INDEX reading_owner_time ON readings(owner,time)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old >= 2) return
        val migrated = db.rawQuery("SELECT id,owner,dedup,payload FROM readings", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val reading = JSONObject(rows.getString(3)).reading()
                        .copy(id = rows.getString(0), owner = rows.getString(1), key = privateReadingKey(rows.getString(2)))
                    add(reading)
                }
            }
        }
        migrated.forEach { reading ->
            val values = ContentValues().apply {
                put("dedup", reading.key)
                put("payload", reading.json().toString())
            }
            db.update("readings", values, "id=?", arrayOf(reading.id))
        }
    }
    fun members(): List<Member> = readableDatabase.rawQuery("SELECT id,name,height FROM members ORDER BY rowid", null).use { c ->
        buildList { while(c.moveToNext()) add(Member(c.getString(0), c.getString(1), if(c.isNull(2)) null else c.getDouble(2))) }
    }
    fun ensureDefaultMember(assignExisting: Boolean = true) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (members().isEmpty()) {
                saveMember(Member(id = DEFAULT_MEMBER_ID, name = "我"))
                if (assignExisting) {
                    val owner = ContentValues().apply { put("owner", DEFAULT_MEMBER_ID) }
                    db.update("readings", owner, "owner IS NULL", null)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
    fun defaultRecordOwner(): String? = readableDatabase.rawQuery("SELECT id FROM members LIMIT 2", null).use { rows ->
        if (rows.count == 1 && rows.moveToFirst() && rows.getString(0) == DEFAULT_MEMBER_ID) DEFAULT_MEMBER_ID else null
    }
    fun readings(): List<Reading> = readableDatabase.rawQuery("SELECT payload,owner FROM readings ORDER BY time DESC", null).use { c ->
        buildList { while(c.moveToNext()) add(JSONObject(c.getString(0)).reading().copy(owner = if(c.isNull(1)) null else c.getString(1))) }
    }
    fun saveMember(m: Member) {
        require(m.name.trim().isNotEmpty() && m.name.length <= 40 && (m.height == null || m.height in 40.0..250.0))
        val v = ContentValues().apply { put("id", m.id); put("name", m.name.trim()); if(m.height == null) putNull("height") else put("height", m.height) }
        // UPDATE preserves the foreign key relationships, unlike INSERT OR REPLACE.
        if(writableDatabase.update("members", v, "id=?", arrayOf(m.id)) == 0) writableDatabase.insertOrThrow("members", null, v)
    }
    fun deleteMember(id: String) { writableDatabase.delete("members", "id=?", arrayOf(id)) }
    fun add(r: Reading): Boolean {
        require(validReading(r))
        val v = ContentValues().apply { put("id",r.id); put("time",r.time); put("owner",r.owner); put("dedup",r.key); put("payload",r.json().toString()) }
        return writableDatabase.insertWithOnConflict("readings", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }
    fun update(r: Reading) {
        require(validReading(r))
        val v=ContentValues().apply { put("owner",r.owner);put("time",r.time);put("payload",r.json().toString()) }
        writableDatabase.update("readings",v,"id=?",arrayOf(r.id))
    }
    fun delete(id: String) { writableDatabase.delete("readings","id=?", arrayOf(id)) }
    fun snapshot(): Pair<List<Member>, List<Reading>> {
        val db = readableDatabase
        db.beginTransactionNonExclusive()
        try {
            val data = members() to readings()
            db.setTransactionSuccessful()
            return data
        } finally {
            db.endTransaction()
        }
    }
    fun backup(): String {
        val (members, readings) = snapshot()
        return JSONObject().put("format","qingheng").put("version",1)
            .put("members",JSONArray().apply { members.forEach { put(JSONObject().put("id",it.id).put("name",it.name).put("height",it.height ?: JSONObject.NULL)) } })
            .put("readings",JSONArray().apply { readings.forEach { put(it.json()) } }).toString(2)
    }
    /** Merge by immutable IDs and dedup keys; reject a malformed backup before any mutation. */
    fun restore(text: String): Int {
        val o=JSONObject(text);require(o.getString("format")=="qingheng" && o.getInt("version")==1) { "备份格式不支持" }
        val ma=o.getJSONArray("members"); val ra=o.getJSONArray("readings")
        require(ma.length()<=1000 && ra.length()<=100000) { "备份条目过多" }
        val ms=List(ma.length()) { ma.getJSONObject(it).let { j -> Member(j.getString("id"),j.getString("name"),j.nullDouble("height")) } }
        val rs=List(ra.length()) { ra.getJSONObject(it).reading() }
        require(ms.map { it.id }.distinct().size == ms.size && rs.map { it.id }.distinct().size == rs.size)
        require(ms.all { it.id.isNotBlank() && it.name.isNotBlank() && it.name.length<=40 && (it.height==null || it.height in 40.0..250.0) })
        require(rs.all(::validReading)) { "备份包含无效测量" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = members().map { it.id }.toSet()
            val ids = existing + ms.map { it.id }
            require(rs.all { it.owner == null || it.owner in ids }) { "备份包含无效成员" }
            ms.filter { it.id !in existing }.forEach(::saveMember)
            val added = rs.count { add(it) }
            db.setTransactionSuccessful()
            return added
        } finally {
            db.endTransaction()
        }
    }
    fun csv(): String {
        val (members, readings) = snapshot()
        val names = members.associate { it.id to it.name }
        val zone = java.time.ZoneId.systemDefault()
        return "时间,成员,体重(kg),来源,备注\r\n" + readings.joinToString("\r\n") { r ->
            val name = names[r.owner] ?: "待分配"
            listOf(java.time.Instant.ofEpochMilli(r.time).atZone(zone).toString(), name,r.kg.toString(),r.source,r.note)
                .joinToString(",") { v -> "\"" + (if(v.startsWith("=")||v.startsWith("+")||v.startsWith("-")||v.startsWith("@")) "'" else "") + v.replace("\"","\"\"") + "\"" }
        }
    }
}
