package io.github.hakuukah.kunkunshi.core

import kotlin.math.abs

/**
 * かんたん版を作る。聞き取った工工四から、弾くのに必要な音だけを残す。
 *
 * きまり（この順に当てはめる）:
 * 1. 1拍に1音。半拍（2つ割り）のマスは表の音を残し、表が休みなら裏の音を使う
 * 2. 自信の低い音（要確認で確かさ [UNSURE] 未満）は消す
 * 3. 同じ音のあいだに1拍だけはさまった近い音（4度以内）は装飾とみなして消す
 * 4. 同じ音が続いたら、2つ目からは ○（のばす）
 *
 * マスの数（拍）は変えないので、詳しい版と並べて見比べられる。
 */
object Simplifier {
    const val SUFFIX = "（かんたん）"
    const val UNSURE = 0.4
    private const val ORNAMENT_MAX_SEMITONES = 5

    fun simplify(score: Score): Score {
        val t = score.tuning
        // 1. 1拍に1音
        val notes: MutableList<Slot> = score.cells.map { c ->
            c.slots.firstOrNull { it.symbol != null && c.slots.indexOf(it) == 0 }
                ?: c.slots.firstOrNull { it.symbol != null }
                ?: Slot.REST
        }.toMutableList()
        // 2. 自信の低い音を消す
        for (i in notes.indices) {
            val s = notes[i]
            if (s.symbol != null && s.needsCheck && s.confidence < UNSURE) notes[i] = Slot.REST.copy(sourceSec = s.sourceSec)
        }
        // 3. 装飾音を消す（A x A → A ○ A）
        for (i in 1 until notes.size - 1) {
            val a = notes[i - 1].symbol ?: continue
            val x = notes[i].symbol ?: continue
            val b = notes[i + 1].symbol ?: continue
            if (a == b && x != a && abs(t.semitoneOf(x) - t.semitoneOf(a)) <= ORNAMENT_MAX_SEMITONES) {
                notes[i] = Slot.REST.copy(sourceSec = notes[i].sourceSec)
            }
        }
        // 4. 続く同じ音は ○
        var sounding: Symbol? = null
        for (i in notes.indices) {
            val sym = notes[i].symbol
            if (sym == null) continue
            if (sym == sounding) notes[i] = Slot.REST.copy(sourceSec = notes[i].sourceSec) else sounding = sym
        }
        val title = if (score.title.endsWith(SUFFIX)) score.title else score.title + SUFFIX
        return score.copy(title = title, cells = notes.map { Cell(listOf(it)) })
    }
}
