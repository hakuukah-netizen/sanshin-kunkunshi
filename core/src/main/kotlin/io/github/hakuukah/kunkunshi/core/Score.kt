package io.github.hakuukah.kunkunshi.core

/**
 * マスの中の1音分の枠。symbol が null のときは「前の音をのばす／休む」を表す空欄。
 *
 * @param needsCheck 自信が低い、または調弦表にない高さだったので人の確認が必要な音
 * @param sourceSec 元の音のどこから取った音か（修正画面で聞き直すため）
 */
data class Slot(
    val symbol: Symbol?,
    val confidence: Double = 1.0,
    val needsCheck: Boolean = false,
    val sourceSec: Double? = null,
)

/** 工工四の1マス（1拍）。1つなら4分音符、2つなら8分音符2つ。 */
data class Cell(val slots: List<Slot>) {
    init {
        require(slots.size in 1..2) { "1マスに入る音は1つか2つ" }
    }

    val isEmpty: Boolean get() = slots.all { it.symbol == null }

    companion object {
        val EMPTY = Cell(listOf(Slot(null)))
    }
}

/** 1曲分の工工四。 */
data class Score(
    val title: String,
    val tuning: Tuning,
    /** 合（男弦の開放）の MIDI 番号。 */
    val rootMidi: Int,
    val bpm: Double,
    /** 最初の拍の位置（元の音の秒数）。 */
    val firstBeatSec: Double,
    val cells: List<Cell>,
    /** 解析した元の音の長さ（秒）。 */
    val durationSec: Double = 0.0,
) {
    val symbolCount: Int get() = cells.sumOf { c -> c.slots.count { it.symbol != null } }
    val needsCheckCount: Int get() = cells.sumOf { c -> c.slots.count { it.needsCheck } }

    fun slotOrNull(cellIndex: Int, slotIndex: Int): Slot? = cells.getOrNull(cellIndex)?.slots?.getOrNull(slotIndex)

    fun replaceSlot(cellIndex: Int, slotIndex: Int, slot: Slot): Score {
        val cell = cells[cellIndex]
        val newSlots = cell.slots.toMutableList().also { it[slotIndex] = slot }
        return copy(cells = cells.toMutableList().also { it[cellIndex] = Cell(newSlots) })
    }

    /** マスを2つ割り（8分音符2つ）と1つ（4分音符）で切り替える。 */
    fun toggleSplit(cellIndex: Int): Score {
        val cell = cells[cellIndex]
        val newCell = if (cell.slots.size == 1) Cell(listOf(cell.slots[0], Slot(null)))
        else Cell(listOf(cell.slots.firstOrNull { it.symbol != null } ?: cell.slots[0]))
        return copy(cells = cells.toMutableList().also { it[cellIndex] = newCell })
    }

    fun insertCell(index: Int): Score =
        copy(cells = cells.toMutableList().also { it.add(index.coerceIn(0, cells.size), Cell.EMPTY) })

    fun deleteCell(index: Int): Score =
        if (cells.size <= 1) this else copy(cells = cells.toMutableList().also { it.removeAt(index) })
}
