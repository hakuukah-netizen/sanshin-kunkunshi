package io.github.hakuukah.kunkunshi.eval

import io.github.hakuukah.kunkunshi.core.Symbol
import io.github.hakuukah.kunkunshi.core.TranscribeOptions
import io.github.hakuukah.kunkunshi.core.Tuning
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 評価に使う音源の集まり。
 *
 * - synth  : リポジトリの正解（eval/songs/\*.kks）と乱数で作った旋律を、合成した三線で弾いた音。条件を変えて作る。ダウンロード不要
 * - mutech : 音楽研究所（mu-tech）の沖縄民謡の MIDI と音源。eval/fetch_mutech.sh で eval/cache/ に取ってくる（再配布不可のためリポジトリには入れない）
 * - local  : 自分で用意した録音と正解（eval/local/）。リポジトリには入れない
 */
object Datasets {
    const val LEAD_SEC = 0.5

    /** 合成音の条件。 */
    val CONDITIONS = listOf("clean", "rubato", "detune", "noisy", "voice", "band")

    fun load(set: String, root: File, maxSec: Double, conditions: List<String>): List<EvalItem> = when (set) {
        "synth" -> synth(File(root, "eval/songs"), conditions)
        "mutech" -> mutech(File(root, "eval/cache/mutech"), maxSec)
        "local" -> local(File(root, "eval/local"))
        else -> error("集まり '$set' はない（synth / mutech / local）")
    }

    // ---------------- synth ----------------

    fun synth(songsDir: File, conditions: List<String>): List<EvalItem> {
        val songs = songsDir.listFiles { f -> f.extension == "kks" }.orEmpty().sortedBy { it.name }
            .map { it.nameWithoutExtension to KksFile.read(it) } + randomSongs()
        return songs.flatMap { (id, kks) -> conditions.map { c -> synthItem(id, kks, c) } }
    }

    /** 乱数で作る旋律（三線でよく使う文字を中心に、近い音へ動きやすく、半拍・休みを混ぜる）。 */
    fun randomSongs(): List<Pair<String, KksFile>> = listOf(
        Triple("rand1", 101, 48), Triple("rand2", 202, 50), Triple("rand3", 303, 46),
    ).map { (id, seed, root) ->
        val rnd = Random(seed)
        val syms = listOf("合", "乙", "老", "四", "上", "中", "尺", "工", "五", "六", "七", "八")
        var pos = 4 + rnd.nextInt(4)
        fun step(): String {
            val d = listOf(-2, -1, -1, 0, 1, 1, 2, 3, -3)[rnd.nextInt(9)]
            pos = (pos + d).coerceIn(0, syms.size - 1)
            return syms[pos]
        }
        val cells = (0 until 48).map {
            val r = rnd.nextDouble()
            when {
                r < 0.18 -> listOf("○")
                r < 0.33 -> listOf(step(), step())
                else -> listOf(step())
            }
        }
        val bpm = listOf(96.0, 120.0, 144.0)[seed % 3]
        id to KksFile("乱数の旋律 $id", Tuning.HONCHOSHI, root, bpm, cells, mapOf("source" to "乱数（seed $seed）"))
    }

    fun synthItem(song: String, kks: KksFile, condition: String): EvalItem {
        val seed = song.hashCode() * 31 + condition.hashCode()
        val rubato = condition == "rubato"
        val map = TimeMap(kks.bpm, LEAD_SEC, rubato = if (rubato) 0.07 else 0.0)
        val rnd = Random(seed)
        val beats = kks.notesInBeats()
        var prev: Int? = null
        val notes = beats.map { (b, len, midi) ->
            val jitter = if (rubato) (rnd.nextDouble() * 2 - 1) * 0.025 else 0.0
            val on = map.sec(b) + jitter
            val dur = (map.sec(b + len.coerceAtMost(3.0)) - map.sec(b)).coerceAtLeast(0.08)
            val legato = condition == "detune" && prev != null && abs(midi - prev!!) in 1..2 && rnd.nextDouble() < 0.35
            prev = midi
            val vel = if (rubato) 0.6 + 0.4 * rnd.nextDouble() else 0.85 + 0.15 * rnd.nextDouble()
            PNote(on, dur, midi.toDouble(), vel, legato)
        }
        val ref = Reference(
            notes = notes.map { RefNote(it.onsetSec, it.onsetSec + it.durSec, it.midi) },
            cells = kks.cells,
            tuning = kks.tuning,
            rootMidi = kks.rootMidi,
            bpm = kks.bpm,
            firstBeatSec = LEAD_SEC,
        )
        val totalBeats = kks.cells.size
        val options = TranscribeOptions(tuning = kks.tuning, title = kks.title)
        return EvalItem("synth", song, condition, options, lazyOf(ref)) {
            val len = ((map.sec(totalBeats + 2.0) + 0.5) * Synth.SR).toInt()
            renderCondition(notes, len, seed, condition, kks.rootMidi, totalBeats, map::sec)
        }
    }

    /** 三線の旋律に、条件ごとの音を重ねる。 */
    fun renderCondition(
        notes: List<PNote>, len: Int, seed: Int, condition: String, keyRoot: Int, beats: Int, beatSec: (Double) -> Double,
        extra: FloatArray? = null,
    ): FloatArray {
        val cents = if (condition == "detune") -35.0 else 0.0
        var x = Synth.sanshin(notes, len, seed, centsOffset = cents)
        x = Synth.mix(x, Synth.noise(len, seed + 1), if (condition == "noisy") 0.32 else 0.01)
        if (condition == "voice" || condition == "band") {
            x = Synth.mix(x, Synth.voice(notes.map { it.copy(onsetSec = it.onsetSec + 0.03) }, len, seed + 2, octave = 1), if (condition == "voice") 1.2 else 0.9)
        }
        if (condition == "band") x = Synth.mix(x, Synth.band(notes, keyRoot, beats, beatSec, len, seed + 3), 1.0)
        if (extra != null) x = Synth.mix(x, extra, 1.0)
        return normalizePeak(x)
    }

    // ---------------- mutech ----------------

    fun mutech(dir: File, maxSec: Double): List<EvalItem> {
        val songs = dir.listFiles { f -> f.isDirectory && File(f, "okinawa.mid").exists() }.orEmpty().sortedBy { it.name }
        if (songs.isEmpty()) System.err.println("eval/cache/mutech が空です。先に eval/fetch_mutech.sh を実行してください。")
        return songs.flatMap { mutechSong(it, maxSec) }
    }

    private fun mutechSong(dir: File, maxSec: Double): List<EvalItem> {
        val song = dir.name
        val midi = Midi.read(File(dir, "okinawa.mid"))
        val melodyCh = melodyChannel(midi) ?: return emptyList<EvalItem>().also { System.err.println("旋律のチャンネルがない: $song") }
        val melody = midi.channel(melodyCh).filter { it.onsetSec < maxSec + 2.0 }
        if (melody.size < 8) return emptyList()
        val allNotes = midi.notes.filter { it.onsetSec < maxSec }
        val items = ArrayList<EvalItem>()
        fun trim(x: FloatArray) = x.copyOf(minOf(x.size, (maxSec * Synth.SR).toInt()))
        // 同じ曲の項目は別々のスレッドで動くので、読み込みと時間合わせは1回だけ（lazy は同期する）
        val audioCache = listOf("okinawa.wav", "vocal.wav").associateWith { name -> lazy { trim(Wav.read(File(dir, name))) } }
        fun wav(name: String) = audioCache.getValue(name).value
        val offsets = audioCache.keys.associateWith { name -> lazy { Aligner.offsetSec(wav(name), allNotes) } }
        fun offset(name: String) = offsets.getValue(name).value
        // 音源の長さに入る音だけを正解にする（ずらした後で切る）
        fun inAudio(notes: List<RefNote>, name: String?) = notes.filter { it.onsetSec >= 0 && it.onsetSec < (name?.let { n -> wav(n).size.toDouble() / Synth.SR } ?: maxSec) - 0.3 }
        fun refNotes(off: Double, name: String) = inAudio(melody.map { RefNote(it.onsetSec + off, it.offsetSec + off, it.midi.toDouble()) }, name)

        val fit = fitRoot(melody.map { it.midi })
        // 1拍は MIDI の4分音符（8分音符は1マスに2つ）。テンポが倍・半分になる取り方は「倍半」の欄で分かる
        val bpm = midi.firstBpm
        val beat = 60.0 / bpm
        // 1. 伴奏つきの音源（旋律は尺八の音色、伴奏に三味線・ベース）。メロディーモードで評価
        for ((cond, file) in listOf("mix" to "okinawa.wav", "vocal" to "vocal.wav")) {
            if (!File(dir, file).exists()) continue
            val refLazy = lazy { offset(file).let { off -> Reference(refNotes(off, file), bpm = bpm, firstBeatSec = off) } }
            items += EvalItem("mutech", song, cond, TranscribeOptions(melody = true, title = song), refLazy) { wav(file) }
        }

        // 2. 合成した三線で旋律を弾いた音（工工四の正解つき）と、それに歌入り音源を重ねた音
        val shifted = melody.filter { it.onsetSec < maxSec - 1.0 }.map { it.copy(midi = fit.fold(it.midi)) }
        val cells = cellsFromGrid(shifted.map { it.onsetSec to it.midi }, beat, fit.root)
        // 工工四の正解の最初のマスの拍（cellsFromGrid は最初の音の拍から書く）
        val firstBeat = shifted.minOf { (it.onsetSec / (beat / 2)).roundToInt() } / 2
        for (cond in listOf("sanshin", "sanshin+vocal")) {
            val withVocal = cond == "sanshin+vocal"
            if (withVocal && !File(dir, "vocal.wav").exists()) continue
            val refLazy = lazy {
                val off = if (withVocal) offset("vocal.wav") else LEAD_SEC
                Reference(
                    notes = inAudio(shifted.map { RefNote(it.onsetSec + off, it.offsetSec + off, it.midi.toDouble()) }, if (withVocal) "vocal.wav" else null),
                    cells = cells, tuning = Tuning.HONCHOSHI, rootMidi = fit.root, bpm = bpm, firstBeatSec = off + firstBeat * beat,
                    altRootClasses = fit.altRootClasses,
                    // 別の合で書き直すときは、その合の音域に入るようにオクターブも直す（鳴る高さは同じ）
                    cellsForRoot = { r -> cellsFromGrid(shifted.map { it.onsetSec to RootFit(r, 0).fold(it.midi) }, beat, r) },
                )
            }
            items += EvalItem("mutech", song, cond, TranscribeOptions(title = song), refLazy) {
                val ref = refLazy.value
                val notes = ref.notes.map { PNote(it.onsetSec, (it.offsetSec - it.onsetSec).coerceAtLeast(0.1), it.midi) }
                val len = if (withVocal) wav("vocal.wav").size else ((notes.maxOf { it.onsetSec + it.durSec } + 1.0) * Synth.SR).toInt()
                val beats = (len.toDouble() / Synth.SR / beat).toInt()
                renderCondition(notes, len, song.hashCode(), "clean", fit.root, beats, { b -> ref.firstBeatSec!! - firstBeat * beat + b * beat },
                    extra = if (withVocal) wav("vocal.wav") else null)
            }
        }
        return items
    }

    /** 旋律のチャンネル: チャンネル 0 が単音ならそれ（mu-tech の曲は 0 が旋律）、なければ高めの単音のチャンネル。 */
    fun melodyChannel(song: MidiSong): Int? {
        val chans = song.notes.map { it.channel }.distinct().filter { it != 9 }
        fun mono(c: Int): Boolean {
            val n = song.channel(c)
            return n.zipWithNext().count { (a, b) -> b.onsetSec < a.offsetSec - 0.05 } < n.size / 10 + 1
        }
        if (0 in chans && mono(0)) return 0
        return chans.filter(::mono).maxByOrNull { c -> song.channel(c).map { it.midi }.average() }
    }

    data class RootFit(val root: Int, val octave: Int, val altRootClasses: Set<Int> = emptySet()) {
        private val table = Tuning.HONCHOSHI.candidatesBySemitone.keys
        /** 三線の音域（合〜九）に入るようにオクターブを直す。 */
        fun fold(m: Int): Int {
            var x = m + octave
            while (x - root > table.max()) x -= 12
            while (x - root < table.min()) x += 12
            return x
        }
    }

    /** 旋律が本調子の文字の表にいちばんよく当てはまる合の高さ（48 = C3 に近いほうを選ぶ）。 */
    fun fitRoot(midis: List<Int>): RootFit {
        val table = Tuning.HONCHOSHI.candidatesBySemitone.keys
        var best = RootFit(48, 0)
        var bestScore = Double.NEGATIVE_INFINITY
        val exactByClass = HashMap<Int, Int>()
        for (r in 43..55) for (oct in listOf(-24, -12, 0)) {
            val fit = RootFit(r, oct)
            val exact = midis.count { (fit.fold(it) - r) in table }
            exactByClass.merge(r % 12, exact, ::maxOf)
            val inRange = midis.count { (it + oct - r) in table.min()..table.max() }
            val s = exact * 10.0 + inRange - abs(r - 48) * 0.5
            if (s > bestScore) { bestScore = s; best = fit }
        }
        val top = exactByClass.values.max()
        return best.copy(altRootClasses = exactByClass.filterValues { it == top }.keys)
    }

    /** 拍の格子に並べて工工四の正解にする（半拍まで。弾かない拍は ○）。 */
    fun cellsFromGrid(notes: List<Pair<Double, Int>>, beat: Double, root: Int): List<List<String>> {
        val table = Tuning.HONCHOSHI.candidatesBySemitone
        val byHalf = sortedMapOf<Int, Int>()
        for ((t, m) in notes) byHalf.putIfAbsent((t / (beat / 2)).roundToInt(), m)
        if (byHalf.isEmpty()) return emptyList()
        val first = byHalf.firstKey() / 2
        val last = byHalf.lastKey() / 2
        var prev: Symbol? = null
        fun sym(m: Int): String {
            val s = m - root
            val key = table.keys.minBy { abs(it - s) }
            val cands = table.getValue(key)
            val chosen = if (prev == null) cands.first() else cands.minBy { abs(it.string.ordinal - prev!!.string.ordinal) }
            prev = chosen
            return chosen.char
        }
        return (first..last).map { b ->
            val on = byHalf[2 * b]
            val off = byHalf[2 * b + 1]
            when {
                on == null && off == null -> listOf("○")
                off == null -> listOf(sym(on!!))
                on == null -> listOf("○", sym(off))
                else -> listOf(sym(on), sym(off))
            }
        }
    }

    // ---------------- local ----------------

    /**
     * eval/local/名前.wav と、同じ名前の .kks（工工四の正解）か .notes.tsv（音の正解）。
     * .kks に `# offset: 秒`（最初のマスの時刻）があれば、拍の速さとあわせて音の正解も作る。
     * `# melody: true` ならメロディーモードで聞き取る。
     */
    fun local(dir: File): List<EvalItem> {
        val wavs = dir.listFiles { f -> f.extension.lowercase() == "wav" }.orEmpty().sortedBy { it.name }
        return wavs.mapNotNull { wav ->
            val name = wav.nameWithoutExtension
            val kksFile = File(dir, "$name.kks").takeIf { it.exists() }
            val tsv = File(dir, "$name.notes.tsv").takeIf { it.exists() }
            if (kksFile == null && tsv == null) return@mapNotNull null
            val kks = kksFile?.let { KksFile.read(it) }
            val offset = kks?.meta?.get("offset")?.toDoubleOrNull()
            val notes = tsv?.let { NotesTsv.read(it) }
                ?: if (kks != null && offset != null) {
                    val b = 60.0 / kks.bpm
                    kks.notesInBeats().map { (beat, len, m) -> RefNote(offset + beat * b, offset + (beat + len) * b, m.toDouble()) }
                } else emptyList()
            val melody = kks?.meta?.get("melody") == "true"
            val ref = Reference(
                notes = notes, cells = kks?.cells, tuning = kks?.tuning ?: Tuning.HONCHOSHI,
                rootMidi = if (melody) null else kks?.meta?.get("root")?.toInt(),
                bpm = kks?.meta?.get("bpm")?.toDouble(), firstBeatSec = offset,
            )
            EvalItem("local", name, "rec", TranscribeOptions(tuning = ref.tuning, melody = melody, title = name), lazyOf(ref)) { Wav.read(wav) }
        }
    }
}

