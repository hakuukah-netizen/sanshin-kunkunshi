package io.github.hakuukah.kunkunshi.core

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 曲の音階。三線の工工四で使う音の組み合わせを、合（男弦の開放）からの半音数で持つ。
 *
 * 本調子の文字（合 乙 老 四 上 中 尺 工 …）は「四を主音とする長音階」にそのまま重なる。
 * 一方、琉球音階（ド ミ ファ ソ シ）を合から弾く曲では、尺は合の11半音上（シ）になる。
 * どちらの音階かで「尺」の位置が変わるので、音階を推定して文字を選ぶ。
 */
enum class Scale(val label: String, val steps: Set<Int>, val shakuSemitone: Int) {
    /** 四が主音の長音階（涙そうそうなど、ポップスや新しい民謡）。尺 = 中弦 +5。 */
    MAJOR_ON_SHI("長音階", setOf(0, 2, 4, 5, 7, 9, 10), 10),
    /** 四が主音のヨナ抜き長音階（ファ ソ ラ ド レ）。 */
    YONANUKI_ON_SHI("ヨナ抜き", setOf(0, 2, 5, 7, 9), 10),
    /** 合が主音のヨナ抜き長音階（ド レ ミ ソ ラ）。 */
    YONANUKI_ON_AI("ヨナ抜き", setOf(0, 2, 4, 7, 9), 10),
    /** 合が主音の琉球音階（ド ミ ファ ソ シ）。尺 = 中弦 +6（シ）。 */
    RYUKYU_ON_AI("琉球音階", setOf(0, 4, 5, 7, 11), 11),
    /** 四が主音の琉球音階（ファ ラ シ♭ ド ミ）。 */
    RYUKYU_ON_SHI("琉球音階", setOf(0, 4, 5, 9, 10), 10),
    ;

    /** 合からの半音数（オクターブ違いは同じ）がこの音階の音か。 */
    fun contains(semitone: Int): Boolean = ((semitone % 12) + 12) % 12 in steps
}

/** 音階の推定結果。rootPitchClass は合の音名（0 = C）。score は当てはまりの良さ（相関、-1〜1）。 */
data class ScaleEstimate(val scale: Scale, val rootPitchClass: Int, val score: Double)

/**
 * 聞き取った音の「音名ごとの長さ」から、曲の音階と合の音名を推定する。
 *
 * 音名ごとの分布（12個）と、各音階のひな形（音階の音 = 1、それ以外 = 0）の相関を取る。
 * 音の数の違う音階（5音と7音）も公平に比べられる。
 * 伴奏やベースの音も混ざるが、同じ曲の伴奏は同じ調の音を使うので、音階の推定にはむしろ役に立つ。
 */
object ScaleEstimator {
    fun profile(notes: List<DetectedNote>, centsOffset: Double = 0.0): DoubleArray {
        val p = DoubleArray(12)
        for (n in notes) {
            val pc = Math.floorMod((n.midi - centsOffset).roundToInt(), 12)
            // 長くはっきりした音ほど調を表す。短すぎる音（装飾や誤検出）の影響を抑えるため長さは 1 秒で頭打ち
            p[pc] += n.confidence * (n.endSec - n.startSec).coerceIn(0.05, 1.0)
        }
        return p
    }

    /** すべての（音階, 合の音名）の当てはまりを、良い順に返す。 */
    fun rank(notes: List<DetectedNote>, centsOffset: Double = 0.0): List<ScaleEstimate> {
        val p = profile(notes, centsOffset)
        if (p.sum() <= 0) return emptyList()
        val out = ArrayList<ScaleEstimate>()
        for (scale in Scale.entries) for (root in 0 until 12) {
            val t = DoubleArray(12) { if (scale.contains(it - root)) 1.0 else 0.0 }
            out += ScaleEstimate(scale, root, correlation(p, t))
        }
        return out.sortedByDescending { it.score }
    }

    fun estimate(notes: List<DetectedNote>, centsOffset: Double = 0.0): ScaleEstimate? = rank(notes, centsOffset).firstOrNull()

    /**
     * 合の音名ごとの「音階の当てはまり」（その音名を合にしたときの、いちばん合う音階の相関）。
     * [RootEstimator] が合の高さを選ぶときに使う。
     */
    fun rootScores(notes: List<DetectedNote>, centsOffset: Double = 0.0): DoubleArray {
        val s = DoubleArray(12) { -1.0 }
        for (e in rank(notes, centsOffset)) if (e.score > s[e.rootPitchClass]) s[e.rootPitchClass] = e.score
        return s
    }

    private fun correlation(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average()
        val mb = b.average()
        var num = 0.0
        var da = 0.0
        var db = 0.0
        for (i in a.indices) {
            num += (a[i] - ma) * (b[i] - mb)
            da += (a[i] - ma) * (a[i] - ma)
            db += (b[i] - mb) * (b[i] - mb)
        }
        return if (da <= 0 || db <= 0) 0.0 else num / sqrt(da * db)
    }

    /** 小数の MIDI 番号の音名（0〜11）。 */
    fun pitchClass(midi: Double): Int = Math.floorMod(floor(midi + 0.5).toInt(), 12)
}
