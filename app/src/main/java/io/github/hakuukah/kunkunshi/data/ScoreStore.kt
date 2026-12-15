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
)

class ScoreStore(context: Context) {
    private val dir = File(context.filesDir, "scores").apply { mkdirs() }

    fun list(): List<StoredScore> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { runCatching { decode(JSONObject(it.readText())) }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    fun get(id: String): StoredScore? = File(dir, "$id.json").takeIf { it.exists() }
        ?.let { runCatching { decode(JSONObject(it.readText())) }.getOrNull() }

    fun save(s: StoredScore): StoredScore {
        val saved = s.copy(updatedAt = System.currentTimeMillis())
        val tmp = File(dir, "${s.id}.json.tmp")
        tmp.writeText(encode(saved).toString())
        tmp.renameTo(File(dir, "${s.id}.json"))
        return saved
    }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
    }

    companion object {
        const val FORMAT_VERSION = 1

        fun encode(s: StoredScore): JSONObject = JSONObject().apply {
            put("format", FORMAT_VERSION)
            put("id", s.id)
            put("updatedAt", s.updatedAt)
            val sc = s.score
            put("title", sc.title)
            put("tuning", sc.tuning.name)
            put("rootMidi", sc.rootMidi)
            put("bpm", sc.bpm)
            put("firstBeatSec", sc.firstBeatSec)
            put("durationSec", sc.durationSec)
            put("cells", JSONArray().apply {
                for (c in sc.cells) put(JSONArray().apply {
                    for (sl in c.slots) put(JSONObject().apply {
                        put("s", sl.symbol?.char ?: "")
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
                    )
                })
            }.ifEmpty { listOf(Cell.EMPTY) }
            val notesJson = o.optJSONArray("notes") ?: JSONArray()
            val notes = (0 until notesJson.length()).map { i ->
                val a = notesJson.getJSONArray(i)
                DetectedNote(a.getDouble(0), a.getDouble(1), a.getDouble(2), a.getDouble(3))
            }
            val score = Score(
                title = o.optString("title", "無題"),
                tuning = runCatching { Tuning.valueOf(o.getString("tuning")) }.getOrDefault(Tuning.HONCHOSHI),
                rootMidi = o.getInt("rootMidi"),
                bpm = o.getDouble("bpm"),
                firstBeatSec = o.optDouble("firstBeatSec", 0.0),
                cells = cells,
                durationSec = o.optDouble("durationSec", 0.0),
            )
            return StoredScore(o.getString("id"), o.optLong("updatedAt"), score, notes)
        }
    }
}
