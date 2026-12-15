package io.github.hakuukah.kunkunshi.core

/** MIDI 番号を「C3」のような音名にする（中央のド = C4）。 */
object PitchNames {
    private val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun name(midi: Int): String = NAMES[((midi % 12) + 12) % 12] + (midi / 12 - 1)
}
