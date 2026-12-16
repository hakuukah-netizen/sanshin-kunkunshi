package io.github.hakuukah.kunkunshi.eval

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** 演奏する1音（秒）。[legato] は弾き直さずに指で高さを変える音（かけ・打ち）。 */
data class PNote(val onsetSec: Double, val durSec: Double, val midi: Double, val velocity: Double = 1.0, val legato: Boolean = false)

/**
 * 評価用の合成音。core のテスト（TestSynth の倍音加算）とは別の作り方にして、
 * テストの合成音にだけ合わせた調整で評価が良く見えないようにする。
 *
 * - 三線: Karplus-Strong（弦の振動のまねをする遅延線）。撥で弾いた雑音、胴の響き、弾いた直後に少し高い音、かけ（弾き直さない音の変化）
 * - 歌: 母音の響き（フォルマント）をつけた倍音、しゃくり、ビブラート、息の雑音
 * - 伴奏: ベース・和音・太鼓
 */
object Synth {
    const val SR = 16000

    fun midiToHz(m: Double) = 440.0 * 2.0.pow((m - 69) / 12)

    /** 三線（1本の弦で旋律を弾く）。 */
    fun sanshin(notes: List<PNote>, lengthSamples: Int, seed: Int, t60: Double = 1.4, centsOffset: Double = 0.0): FloatArray {
        val rnd = Random(seed)
        val out = FloatArray(lengthSamples)
        val size = 1024
        val buf = DoubleArray(size)
        var w = 0
        var hz = 0.0
        var gain = 0.0
        var pluckAt = -1
        var endAt = -1
        var ni = 0
        val sorted = notes.sortedBy { it.onsetSec }
        for (n in 0 until lengthSamples) {
            // 次の音
            while (ni < sorted.size && (sorted[ni].onsetSec * SR).toInt() <= n) {
                val note = sorted[ni]
                hz = midiToHz(note.midi + centsOffset / 100)
                val period = (SR / hz).toInt().coerceIn(2, size - 2)
                if (note.legato && pluckAt >= 0) {
                    // かけ: 弦はそのまま、高さだけ変わる。少しだけ音が足される
                    for (j in 0 until period) buf[(w - 1 - j + size) % size] *= 1.15
                } else {
                    // 撥で弾く: 弦に雑音を入れる（弾く位置で一部の倍音が弱まる）。前の音は 1 割だけ残る
                    val exc = DoubleArray(period) { rnd.nextDouble() * 2 - 1 }
                    // 柔らかめにする（撥の当たり方）
                    for (j in 1 until period) exc[j] = 0.55 * exc[j] + 0.45 * exc[j - 1]
                    val shift = (period * 0.13).toInt().coerceAtLeast(1)
                    for (j in 0 until period) {
                        val e = exc[j] - if (j >= shift) exc[j - shift] else 0.0
                        val p = (w - period + j + size) % size
                        buf[p] = 0.1 * buf[p] + 0.5 * note.velocity * e
                    }
                    pluckAt = n
                }
                endAt = n + (note.durSec * SR).toInt()
                gain = 10.0.pow(-3.0 / (hz * t60))
                ni++
            }
            if (pluckAt < 0) continue
            // 弾いた直後は弦が張って少し高い（0.05 秒で戻る）
            val since = (n - pluckAt).toDouble() / SR
            val bend = 1 + 0.006 * exp(-since / 0.05)
            val delay = SR / (hz * bend) - 0.5
            val y = read(buf, w, delay, size)
            val y1 = read(buf, w, delay + 1, size)
            // 音の終わり（次の音まで間があるとき）は指で止める
            val g = if (n > endAt) 10.0.pow(-3.0 / (hz * 0.08)) else gain
            val v = g * 0.5 * (y + y1)
            buf[w] = v
            w = (w + 1) % size
            out[n] = v.toFloat()
        }
        return addSkinAndBody(out, sorted, rnd)
    }

    private fun read(buf: DoubleArray, w: Int, delay: Double, size: Int): Double {
        val pos = w - delay
        val i = floor(pos).toInt()
        val f = pos - i
        val a = buf[((i % size) + size) % size]
        val b = buf[(((i + 1) % size) + size) % size]
        return a + (b - a) * f
    }

    /** 皮の胴の響き（低い2つの共鳴）と、撥が皮に当たる音。 */
    private fun addSkinAndBody(x: FloatArray, notes: List<PNote>, rnd: Random): FloatArray {
        val b1 = Biquad.bandpass(190.0, 3.0)
        val b2 = Biquad.bandpass(430.0, 4.0)
        val out = FloatArray(x.size)
        for (i in x.indices) {
            val d = x[i].toDouble()
            out[i] = (d + 0.6 * b1.step(d) + 0.35 * b2.step(d)).toFloat()
        }
        val hp = Biquad.highpass(2500.0, 0.7)
        for (n in notes) {
            if (n.legato) continue
            val s = (n.onsetSec * SR).toInt()
            val len = (0.012 * SR).toInt()
            for (j in 0 until len) {
                val p = s + j
                if (p !in out.indices) break
                out[p] += (0.12 * n.velocity * hp.step(rnd.nextDouble() * 2 - 1) * (1 - j.toDouble() / len)).toFloat()
            }
        }
        return out
    }

    private val VOWELS = listOf(800.0 to 1200.0, 300.0 to 2300.0, 350.0 to 1300.0, 500.0 to 1900.0, 500.0 to 900.0)

    /** 歌声。間が短い音どうしはなめらかにつなぐ。 */
    fun voice(notes: List<PNote>, lengthSamples: Int, seed: Int, octave: Int = 0): FloatArray {
        val rnd = Random(seed)
        val out = FloatArray(lengthSamples)
        val sorted = notes.sortedBy { it.onsetSec }
        var phase = 0.0
        var prevMidi = sorted.firstOrNull()?.midi ?: 60.0
        for ((k, note) in sorted.withIndex()) {
            val next = sorted.getOrNull(k + 1)
            // 歌は次の音までのばす（短い間は息つぎなし）
            val end = if (next != null && next.onsetSec - (note.onsetSec + note.durSec) < 0.25) next.onsetSec else note.onsetSec + note.durSec
            val s = (note.onsetSec * SR).toInt().coerceAtLeast(0)
            val e = (end * SR).toInt().coerceAtMost(lengthSamples)
            val (f1, f2) = VOWELS[rnd.nextInt(VOWELS.size)]
            val connected = k > 0 && note.onsetSec - (sorted[k - 1].onsetSec + sorted[k - 1].durSec) < 0.25
            val vibRate = 5.0 + rnd.nextDouble()
            for (n in s until e) {
                val t = (n - s).toDouble() / SR
                // しゃくり（前の音か、少し下から上がる）
                val from = if (connected) prevMidi else note.midi - 0.8
                val glide = (t / 0.09).coerceAtMost(1.0)
                val vib = if (t > 0.22) 0.35 * sin(2 * PI * vibRate * t) * ((t - 0.22) / 0.2).coerceAtMost(1.0) else 0.0
                val midi = from + (note.midi - from) * glide + vib + 12 * octave
                val hz = midiToHz(midi)
                phase += 2 * PI * hz / SR
                var v = 0.0
                var h = 1
                while (h * hz < 6000 && h <= 24) {
                    val f = h * hz
                    val amp = (1 + 6 * exp(-((f - f1) / 90).pow(2)) + 3 * exp(-((f - f2) / 130).pow(2))) / h.toDouble().pow(0.8)
                    v += amp * sin(h * phase)
                    h++
                }
                val env = minOf(1.0, t / 0.04, (e - n).toDouble() / SR / 0.06) * (if (connected) 1.0 else minOf(1.0, t / 0.06))
                out[n] += (0.08 * note.velocity * env * (v + 0.3 * (rnd.nextDouble() * 2 - 1))).toFloat()
            }
            prevMidi = note.midi
        }
        return out
    }

    /**
     * 伴奏（ベース・和音・太鼓）。2拍ごとに、旋律の音を多く含む和音（I・IV・V）を選ぶ。
     * @param beatSec 拍の時刻を返す（揺れのある演奏にも合わせる）
     */
    fun band(melody: List<PNote>, keyRoot: Int, beats: Int, beatSec: (Double) -> Double, lengthSamples: Int, seed: Int): FloatArray {
        val rnd = Random(seed)
        val out = FloatArray(lengthSamples)
        val chords = listOf(0, 5, 7)
        for (b in 0 until beats step 2) {
            val t0 = beatSec(b.toDouble())
            val t1 = beatSec(b + 2.0)
            val pcs = melody.filter { it.onsetSec >= t0 - 0.05 && it.onsetSec < t1 }.map { ((it.midi.toInt() - keyRoot) % 12 + 12) % 12 }
            val chord = chords.maxBy { c -> pcs.count { pc -> ((pc - c) % 12 + 12) % 12 in listOf(0, 4, 7) } }
            val bassMidi = keyRoot - 12 + chord
            for (beat in 0 until 2) {
                val bs = beatSec(b + beat.toDouble())
                val be = beatSec(b + beat + 1.0)
                val s = (bs * SR).toInt()
                val e = (be * SR).toInt().coerceAtMost(lengthSamples)
                val bassHz = midiToHz((bassMidi + if (beat == 1) 7 else 0).toDouble())
                for (n in s.coerceAtLeast(0) until e) {
                    val t = (n - s).toDouble() / SR
                    val bass = exp(-t * 3) * (sin(2 * PI * bassHz * t) + 0.4 * sin(4 * PI * bassHz * t))
                    var pad = 0.0
                    for (k in listOf(12, 16, 19)) pad += sin(2 * PI * midiToHz((bassMidi + k).toDouble()) * (n.toDouble() / SR)) / 3
                    val drum = if (t < 0.05) (rnd.nextDouble() * 2 - 1) * (1 - t / 0.05) else 0.0
                    out[n] += (0.35 * bass + 0.12 * pad + 0.3 * drum).toFloat()
                }
            }
        }
        return out
    }

    /** 低めの雑音（部屋の音）とハム。 */
    fun noise(lengthSamples: Int, seed: Int): FloatArray {
        val rnd = Random(seed)
        val lp = Biquad.lowpass(1500.0, 0.7)
        return FloatArray(lengthSamples) { n ->
            (lp.step(rnd.nextDouble() * 2 - 1) + 0.2 * sin(2 * PI * 60 * n / SR)).toFloat()
        }
    }

    fun rms(x: FloatArray): Double = sqrt(x.sumOf { it.toDouble() * it } / x.size.coerceAtLeast(1))

    /** a に b を「a の音量の ratio 倍」の大きさで重ねる。 */
    fun mix(a: FloatArray, b: FloatArray, ratio: Double): FloatArray {
        val ra = rms(a)
        val rb = rms(b)
        val g = if (rb < 1e-9) 0.0 else ratio * ra / rb
        return FloatArray(a.size) { a[it] + (g * (b.getOrElse(it) { 0f })).toFloat() }
    }
}

/** 2次の IIR フィルタ（RBJ のクックブック）。 */
class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun step(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }

    companion object {
        private fun make(f: Double, q: Double, kind: Int): Biquad {
            val w = 2 * PI * f / Synth.SR
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            val a0 = 1 + alpha
            return when (kind) {
                0 -> Biquad(alpha / a0, 0.0, -alpha / a0, -2 * c / a0, (1 - alpha) / a0)
                1 -> Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
                else -> Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
            }
        }

        fun bandpass(f: Double, q: Double) = make(f, q, 0)
        fun lowpass(f: Double, q: Double) = make(f, q, 1)
        fun highpass(f: Double, q: Double) = make(f, q, 2)
    }
}

/** 拍から秒への変換。[rubato] のときは速さがゆっくり揺れる（±7%、12拍周期）。 */
class TimeMap(val bpm: Double, val leadSec: Double, private val rubato: Double = 0.0, private val period: Double = 12.0) {
    fun sec(beat: Double): Double {
        val b = 60.0 / bpm
        return leadSec + b * (beat + rubato * period / (2 * PI) * sin(2 * PI * beat / period))
    }
}

/** 正規化（大きい音が 0.5 前後）と、はみ出しの抑え。 */
internal fun normalizePeak(x: FloatArray, peak: Double = 0.5): FloatArray {
    val m = x.maxOfOrNull { abs(it) } ?: 0f
    if (m < 1e-9) return x
    val g = (peak / m).toFloat()
    return FloatArray(x.size) { x[it] * g }
}
