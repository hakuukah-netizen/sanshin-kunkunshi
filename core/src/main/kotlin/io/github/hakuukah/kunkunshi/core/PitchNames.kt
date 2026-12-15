package io.github.hakuukah.kunkunshi.core

/** MIDI 番号を「C3」のような音名にする（中央のド = C4）。 */
object PitchNames {
    private val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun name(midi: Int): String = NAMES[((midi % 12) + 12) % 12] + (midi / 12 - 1)

    /** オクターブなしの音名（C, F など）。 */
    fun letter(midi: Int): String = NAMES[((midi % 12) + 12) % 12]

    /** 調子の本数（合の高さ）。三味線と同じ呼び方で、A が一本、C が四本。 */
    fun honsu(rootMidi: Int): Int = ((rootMidi % 12) - 9 + 24) % 12 + 1

    /** 「四本（C F C）」のような、調子の高さの書き方。 */
    fun tuningLabel(rootMidi: Int, tuning: Tuning): String {
        val kanji = listOf("一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二")
        val strings = SanshinString.entries.joinToString(" ") { letter(rootMidi + tuning.openOffset(it)) }
        return "${kanji[honsu(rootMidi) - 1]}本（$strings）"
    }
}
