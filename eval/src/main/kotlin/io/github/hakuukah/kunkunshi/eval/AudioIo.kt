package io.github.hakuukah.kunkunshi.eval

import io.github.hakuukah.kunkunshi.core.Fft
import io.github.hakuukah.kunkunshi.core.Resampler
import java.io.File
import javax.sound.midi.MidiSystem
import javax.sound.midi.ShortMessage
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** WAV を 16kHz・モノラルで読む（mp3 などは fetch スクリプトや ffmpeg で先に WAV にする）。 */
object Wav {
    fun read(file: File): FloatArray {
        AudioSystem.getAudioInputStream(file).use { src ->
            val target = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, src.format.sampleRate, 16, src.format.channels, src.format.channels * 2, src.format.sampleRate, false)
            val pcm = if (src.format.encoding == AudioFormat.Encoding.PCM_SIGNED && src.format.sampleSizeInBits == 16 && !src.format.isBigEndian) src
            else AudioSystem.getAudioInputStream(target, src)
            val bytes = pcm.readAllBytes()
            val ch = src.format.channels
            val n = bytes.size / 2
            val inter = FloatArray(n) { i ->
                val lo = bytes[2 * i].toInt() and 0xff
                val hi = bytes[2 * i + 1].toInt()
                ((hi shl 8) or lo).toShort() / 32768f
            }
            val mono = if (ch == 1) inter else Resampler.toMono(inter, ch)
            return Resampler.resample(mono, src.format.sampleRate.toInt(), Synth.SR)
        }
    }

    fun write(file: File, x: FloatArray, sampleRate: Int = Synth.SR) {
        val bytes = ByteArray(x.size * 2)
        for (i in x.indices) {
            val v = (x[i].coerceIn(-1f, 1f) * 32767).toInt()
            bytes[2 * i] = v.toByte()
            bytes[2 * i + 1] = (v shr 8).toByte()
        }
        val fmt = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
        file.parentFile?.mkdirs()
        AudioSystem.write(
            javax.sound.sampled.AudioInputStream(bytes.inputStream(), fmt, x.size.toLong()),
            javax.sound.sampled.AudioFileFormat.Type.WAVE, file,
        )
    }
}

/** MIDI の音（チャンネルごと、秒）。 */
data class MidiNote(val channel: Int, val program: Int, val onsetSec: Double, val offsetSec: Double, val midi: Int, val velocity: Int)

/** [firstBpm] は最初のテンポ（mu-tech の曲は途中で変わらない。変わる曲では工工四の正解の拍がずれる）。 */
data class MidiSong(val notes: List<MidiNote>, val firstBpm: Double) {
    fun channel(c: Int) = notes.filter { it.channel == c }.sortedBy { it.onsetSec }
}

object Midi {
    /** 標準 MIDI ファイルを読む。テンポの変化も秒に直す。 */
    fun read(file: File): MidiSong {
        val seq = MidiSystem.getSequence(file)
        require(seq.divisionType == javax.sound.midi.Sequence.PPQ) { "SMPTE の MIDI には対応していない: $file" }
        val ppq = seq.resolution.toDouble()
        val tempos = sortedMapOf(0L to 500000.0)
        data class Ev(val tick: Long, val msg: ShortMessage)
        val evs = ArrayList<Ev>()
        for (track in seq.tracks) for (i in 0 until track.size()) {
            val e = track.get(i)
            val m = e.message
            if (m is javax.sound.midi.MetaMessage && m.type == 0x51 && m.data.size >= 3) {
                val d = m.data
                tempos[e.tick] = (((d[0].toInt() and 0xff) shl 16) or ((d[1].toInt() and 0xff) shl 8) or (d[2].toInt() and 0xff)).toDouble()
            } else if (m is ShortMessage) evs += Ev(e.tick, m)
        }
        val tempoList = tempos.entries.toList()
        fun tickToSec(tick: Long): Double {
            var sec = 0.0
            for ((k, e) in tempoList.withIndex()) {
                val next = tempoList.getOrNull(k + 1)?.key ?: Long.MAX_VALUE
                if (tick <= e.key) break
                val end = minOf(tick, next)
                sec += (end - e.key) / ppq * e.value / 1e6
            }
            return sec
        }
        evs.sortWith(compareBy({ it.tick }, { if (it.msg.command == ShortMessage.NOTE_ON && it.msg.data2 > 0) 1 else 0 }))
        val program = IntArray(16)
        val open = HashMap<Pair<Int, Int>, Pair<Long, Int>>()
        val notes = ArrayList<MidiNote>()
        for (e in evs) {
            val m = e.msg
            when (m.command) {
                ShortMessage.PROGRAM_CHANGE -> program[m.channel] = m.data1
                ShortMessage.NOTE_ON, ShortMessage.NOTE_OFF -> {
                    val key = m.channel to m.data1
                    val on = m.command == ShortMessage.NOTE_ON && m.data2 > 0
                    open.remove(key)?.let { (t0, vel) ->
                        notes += MidiNote(m.channel, program[m.channel], tickToSec(t0), tickToSec(e.tick), m.data1, vel)
                    }
                    if (on) open[key] = e.tick to m.data2
                }
            }
        }
        val bpm0 = 60e6 / tempos.getValue(0L)
        return MidiSong(notes.sortedBy { it.onsetSec }, bpm0)
    }
}

/**
 * 音源と MIDI の時間のずれを見つける（mp3 の頭の無音が削られている、など）。
 *
 * 拍の格子は周期的なので、音の始まりだけで重ねると1拍ずれた所でも合ってしまう。
 * そこで「どの高さ（12音のどれ）の音が始まったか」（クロマの増え方）を MIDI の音の始まりと重ねて、
 * いちばん合うずらし方を選ぶ。どの方式の聞き取り結果も使わない。
 */
object Aligner {
    private const val HOP = 160
    private const val WIN = 1024

    fun offsetSec(audio: FloatArray, notes: List<MidiNote>, minSec: Double = -1.5, maxSec: Double = 2.0): Double {
        val frames = (audio.size - WIN) / HOP
        if (frames <= 0 || notes.isEmpty()) return 0.0
        val rate = Synth.SR.toDouble() / HOP
        // 音のクロマの増え方
        val flux = Array(frames) { DoubleArray(12) }
        var prev = DoubleArray(12)
        val binHz = Synth.SR.toDouble() / WIN
        val pcOfBin = IntArray(WIN / 2) { k ->
            val hz = k * binHz
            if (hz < 90 || hz > 2500) -1 else (((69 + 12 * ln(hz / 440.0) / ln(2.0)).let { Math.round(it).toInt() } % 12) + 12) % 12
        }
        val win = DoubleArray(WIN) { 0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * it / WIN) }
        for (f in 0 until frames) {
            val re = DoubleArray(WIN) { audio[f * HOP + it] * win[it] }
            val im = DoubleArray(WIN)
            Fft.transform(re, im)
            val c = DoubleArray(12)
            for (k in pcOfBin.indices) {
                val pc = pcOfBin[k]
                if (pc >= 0) c[pc] += ln(1 + 10 * sqrt(re[k] * re[k] + im[k] * im[k]))
            }
            for (pc in 0 until 12) flux[f][pc] = max(0.0, c[pc] - prev[pc])
            prev = c
        }
        // MIDI の音の始まり（高さごと）
        val onsets = notes.filter { it.channel != 9 }.map { (it.onsetSec * rate).toInt() to it.midi % 12 }
        var best = 0.0
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in (minSec * rate).toInt()..(maxSec * rate).toInt()) {
            var s = 0.0
            for ((fr, pc) in onsets) {
                val i = fr + lag
                for (d in 0..2) if (i + d in flux.indices) s += flux[i + d][pc]
            }
            if (s > bestScore) { bestScore = s; best = lag / rate }
        }
        if (bestScore <= 0) return 0.0
        // フレームの時刻は窓の始まりなので、窓の中央に直す
        return best + WIN / 2.0 / Synth.SR
    }
}
