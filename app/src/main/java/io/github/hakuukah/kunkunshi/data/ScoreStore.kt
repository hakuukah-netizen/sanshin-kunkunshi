package io.github.hakuukah.kunkunshi.data

import android.content.Context
import io.github.hakuukah.kunkunshi.core.Cell
import io.github.hakuukah.kunkunshi.core.DetectedNote
import io.github.hakuukah.kunkunshi.core.Score
import io.github.hakuukah.kunkunshi.core.Slot
import io.github.hakuukah.kunkunshi.core.Symbol
import io.github.hakuukah.kunkunshi.core.Tuning
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 保存する1曲分。音声そのものは保存せず、検出した音の並び（notes）と工工四だけを持つ。
 * notes があれば、調弦やテンポを変えたときに聞き取りをやり直さずに並べ直せる。
 */
data class StoredScore(
    val id: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val score: Score,
    val notes: List<DetectedNote>,
    /** 対になる版（詳しい版 ↔ かんたん版）の id。 */
    val pairId: String? = null,
)

class ScoreStore(context: Context) {
    private val dir = File(context.filesDir, "scores").apply { mkdirs() }

    fun list(): List<StoredScore> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { read(it) }
        .sortedByDescending { it.updatedAt }

    fun get(id: String): StoredScore? = fileFor(id)?.takeIf { it.exists() }?.let { read(it) }

    /** 書き込みは1つずつ。一時ファイルに書いてから置き換えるので、途中で落ちても元のファイルは壊れない。 */
    @Synchronized
    fun save(s: StoredScore): StoredScore {
        val target = fileFor(s.id) ?: error("不正な id")
        val saved = s.copy(updatedAt = System.currentTimeMillis())
        val tmp = File(dir, "${s.id}.${System.nanoTime()}.tmp")
        tmp.writeText(encode(saved).toString())
        if (!tmp.renameTo(target)) {
            tmp.delete()
            error("保存できませんでした")
        }
        return saved
    }

    @Synchronized
    fun delete(id: String) {
        fileFor(id)?.delete()
    }

    /** id は UUID だけを受け付ける（保存先フォルダの外を指せないようにする）。 */
    private fun fileFor(id: String): File? =
        if (runCatching { UUID.fromString(id) }.isSuccess) File(dir, "$id.json") else null

    private fun read(f: File): StoredScore? {
        if (f.length() > MAX_FILE_BYTES) return null
        return runCatching { decode(JSONObject(f.readText())) }.getOrNull()
            ?.takeIf { fileFor(it.id)?.name == f.name }
    }

    companion object {
        const val FORMAT_VERSION = 1
        private const val MAX_FILE_BYTES = 5L * 1024 * 1024

        fun encode(s: StoredScore): JSONObject = JSONObject().apply {
            put("format", FORMAT_VERSION)
            put("id", s.id)
            put("updatedAt", s.updatedAt)
            s.pairId?.let { put("pairId", it) }
            val sc = s.score
            put("title", sc.title)
            put("tuning", sc.tuning.name)
            put("rootMidi", sc.rootMidi)
            put("bpm", sc.bpm)
            put("firstBeatSec", sc.firstBeatSec)
            put("durationSec", sc.durationSec)
            put("compact", sc.compact)
            put("melody", sc.melody)
            sc.beatTimes?.let { b -> put("beats", JSONArray().apply { for (t in b) put(t) }) }
            put("cells", JSONArray().apply {
                for (c in sc.cells) put(JSONArray().apply {
                    for (sl in c.slots) put(JSONObject().apply {
                        put("s", sl.label)
                        put("c", sl.confidence)
                        put("k", sl.needsCheck)
                        sl.sourceSec?.let { put("t", it) }
                    })
                })
            })
            put("notes", JSONArray().apply {
                for (n in s.notes) put(JSONArray().apply {
                    put(n.startSec); put(n.endSec); put(n.midi); put(n.confidence)
                })
            })
        }

        fun decode(o: JSONObject): StoredScore {
            val cellsJson = o.getJSONArray("cells")
            val cells = (0 until cellsJson.length()).map { i ->
                val arr = cellsJson.getJSONArray(i)
                Cell((0 until arr.length()).map { j ->
                    val sl = arr.getJSONObject(j)
                    Slot(
                        symbol = Symbol.fromChar(sl.optString("s")),
                        confidence = sl.optDouble("c", 1.0),
                        needsCheck = sl.optBoolean("k", false),
                        sourceSec = if (sl.has("t")) sl.getDouble("t") else null,
                        rest = sl.optString("s") == Slot.REST_MARK,
                    )
                })
            }.ifEmpty { listOf(Cell.EMPTY) }
            val notesJson = o.optJSONArray("notes") ?: JSONArray()
            val notes = (0 until notesJson.length()).map { i ->
                val a = notesJson.getJSONArray(i)
                DetectedNote(a.getDouble(0), a.getDouble(1), a.getDouble(2), a.getDouble(3))
            }
            val beats = o.optJSONArray("beats")?.let { a -> (0 until a.length()).map { a.getDouble(it) } }
                ?.takeIf { it.size >= 2 && it.zipWithNext().all { (x, y) -> y > x } }
            val score = Score(
                title = o.optString("title", "無題"),
                tuning = runCatching { Tuning.valueOf(o.getString("tuning")) }.getOrDefault(Tuning.HONCHOSHI),
                rootMidi = o.getInt("rootMidi"),
                bpm = o.getDouble("bpm"),
                firstBeatSec = o.optDouble("firstBeatSec", 0.0),
                cells = cells,
                durationSec = o.optDouble("durationSec", 0.0),
                compact = o.optBoolean("compact", false),
                melody = o.optBoolean("melody", false),
                beatTimes = beats,
            )
            val pair = o.optString("pairId").takeIf { it.isNotEmpty() && runCatching { UUID.fromString(it) }.isSuccess }
            return StoredScore(o.getString("id"), o.optLong("updatedAt"), score, notes, pair)
        }
    }
}
