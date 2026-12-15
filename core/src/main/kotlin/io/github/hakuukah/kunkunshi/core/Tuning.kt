package io.github.hakuukah.kunkunshi.core

/** 三線の3本の弦。 */
enum class SanshinString(val label: String) {
    OJIN("男弦"),
    NAKAJIN("中弦"),
    MEEJIN("女弦"),
}

/**
 * 工工四の文字。文字は「どの弦の、開放弦から何半音上を押さえるか」という位置を表す。
 * そのため、同じ文字でも調弦が変わると鳴る高さが変わる。
 *
 * 位置は一般的な本調子の工工四に合わせた値。流派で違う場合は [Tuning] 側ではなくここを直す。
 */
enum class Symbol(val char: String, val string: SanshinString, val fret: Int) {
    AI("合", SanshinString.OJIN, 0),
    OTSU("乙", SanshinString.OJIN, 2),
    ROU("老", SanshinString.OJIN, 4),
    SHI("四", SanshinString.NAKAJIN, 0),
    JOU("上", SanshinString.NAKAJIN, 2),
    CHUU("中", SanshinString.NAKAJIN, 4),
    // 尺は女弦の開放（工）の半音下（本調子・合 = C なら B♭）。半音高いシは下尺
    SHAKU("尺", SanshinString.NAKAJIN, 5),
    GESHAKU("下尺", SanshinString.NAKAJIN, 6),
    KOU("工", SanshinString.MEEJIN, 0),
    GO("五", SanshinString.MEEJIN, 2),
    ROKU("六", SanshinString.MEEJIN, 4),
    SHICHI("七", SanshinString.MEEJIN, 5),
    HACHI("八", SanshinString.MEEJIN, 7),
    KU("九", SanshinString.MEEJIN, 9),
    ;

    companion object {
        fun fromChar(c: String): Symbol? = entries.firstOrNull { it.char == c }
    }
}

/**
 * 調弦。男弦の開放弦（合）を 0 として、各弦の開放弦が何半音上かを持つ。
 */
enum class Tuning(val label: String, val ojin: Int, val nakajin: Int, val meejin: Int) {
    HONCHOSHI("本調子", 0, 5, 12),
    NIAGE("二揚げ", 0, 7, 12),
    SANSAGE("三下げ", 0, 5, 10),
    ;

    fun openOffset(string: SanshinString): Int = when (string) {
        SanshinString.OJIN -> ojin
        SanshinString.NAKAJIN -> nakajin
        SanshinString.MEEJIN -> meejin
    }

    /** 文字が鳴る高さ（合からの半音数）。 */
    fun semitoneOf(symbol: Symbol): Int = openOffset(symbol.string) + symbol.fret

    /** 半音数ごとに、その高さを出せる文字の候補（低い弦から順）。 */
    val candidatesBySemitone: Map<Int, List<Symbol>> by lazy {
        Symbol.entries.groupBy { semitoneOf(it) }
            .mapValues { (_, v) -> v.sortedBy { it.string.ordinal } }
    }

    val minSemitone: Int get() = candidatesBySemitone.keys.min()
    val maxSemitone: Int get() = candidatesBySemitone.keys.max()
}
