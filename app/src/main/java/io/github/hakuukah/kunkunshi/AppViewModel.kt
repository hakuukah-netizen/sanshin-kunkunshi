package io.github.hakuukah.kunkunshi

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.hakuukah.kunkunshi.audio.AudioFileDecoder
import io.github.hakuukah.kunkunshi.audio.MicListener
import io.github.hakuukah.kunkunshi.audio.TonePlayer
import io.github.hakuukah.kunkunshi.core.Resampler
import io.github.hakuukah.kunkunshi.core.Score
import io.github.hakuukah.kunkunshi.core.Slot
import io.github.hakuukah.kunkunshi.core.Symbol
import io.github.hakuukah.kunkunshi.core.TranscribeOptions
import io.github.hakuukah.kunkunshi.core.Transcriber
import io.github.hakuukah.kunkunshi.core.Tuning
import io.github.hakuukah.kunkunshi.data.ScoreStore
import io.github.hakuukah.kunkunshi.data.StoredScore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data object Listen : Screen
    data object About : Screen
    data class Editor(val id: String) : Screen
}

data class UiState(
    val screen: Screen = Screen.Home,
    val scores: List<StoredScore> = emptyList(),
    val current: StoredScore? = null,
    val selected: Pair<Int, Int>? = null,
    val listening: Boolean = false,
    val busyMessage: String? = null,
    val error: String? = null,
    val tuningForNext: Tuning = Tuning.HONCHOSHI,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ScoreStore(app)
    val mic = MicListener(app)
    private val player = TonePlayer()
    private var listenJob: Job? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    init {
        refresh()
    }

    private fun update(f: (UiState) -> UiState) {
        _state.value = f(_state.value)
    }

    fun refresh() = viewModelScope.launch {
        val list = withContext(Dispatchers.IO) { store.list() }
        update { it.copy(scores = list) }
    }

    fun navigate(screen: Screen) {
        player.stop()
        if (screen is Screen.Editor) {
            val s = store.get(screen.id)
            update { it.copy(screen = screen, current = s, selected = null) }
        } else {
            update { it.copy(screen = screen, current = null, selected = null) }
            if (screen == Screen.Home) refresh()
        }
    }

    fun back() {
        when (_state.value.screen) {
            Screen.Home -> Unit
            Screen.Listen -> {
                cancelListening()
                navigate(Screen.Home)
            }
            else -> navigate(Screen.Home)
        }
    }

    fun setTuningForNext(t: Tuning) = update { it.copy(tuningForNext = t) }

    fun clearError() = update { it.copy(error = null) }

    // ---- 聞き取り ----

    fun startListening() {
        if (_state.value.listening) return
        update { it.copy(listening = true, error = null) }
        listenJob = viewModelScope.launch {
            val audio = runCatching { mic.listen() }.getOrElse { e ->
                update { it.copy(listening = false, error = e.message ?: "マイクを使えませんでした") }
                return@launch
            }
            update { it.copy(listening = false) }
            analyze(audio, "聞き取り ${java.text.SimpleDateFormat("M/d HH:mm").format(java.util.Date())}")
        }
    }

    fun stopListening() = mic.stop()

    private fun cancelListening() {
        listenJob?.cancel()
        mic.stop()
        update { it.copy(listening = false) }
    }

    fun importFile(uri: Uri, name: String?) = viewModelScope.launch {
        update { it.copy(busyMessage = "音声ファイルを読み込んでいます", error = null) }
        val audio = runCatching { AudioFileDecoder.decode(getApplication(), uri) }.getOrElse { e ->
            update { it.copy(busyMessage = null, error = "読み込めませんでした: ${e.message}") }
            return@launch
        }
        analyze(audio, name?.substringBeforeLast('.') ?: "音声ファイル")
    }

    /** 音を解析して工工四の下書きを作り、保存して修正画面を開く。音は解析後に捨てる。 */
    private suspend fun analyze(audio: FloatArray, title: String) {
        if (audio.size < Resampler.ANALYSIS_RATE) {
            update { it.copy(busyMessage = null, error = "音が短すぎます（1秒以上必要です）") }
            return
        }
        update { it.copy(busyMessage = "工工四に起こしています") }
        val result = withContext(Dispatchers.Default) {
            Transcriber(Resampler.ANALYSIS_RATE)
                .transcribe(audio, TranscribeOptions(tuning = _state.value.tuningForNext, title = title))
        }
        if (result.notes.isEmpty()) {
            update { it.copy(busyMessage = null, error = "三線の音を見つけられませんでした。音量を上げるか、スピーカーに近づけてもう一度試してください") }
            return
        }
        val saved = withContext(Dispatchers.IO) { store.save(StoredScore(score = result.score, notes = result.notes)) }
        update { it.copy(busyMessage = null) }
        navigate(Screen.Editor(saved.id))
    }

    // ---- 修正 ----

    private fun edit(f: (Score) -> Score) {
        val cur = _state.value.current ?: return
        val next = cur.copy(score = f(cur.score))
        update { it.copy(current = next) }
        viewModelScope.launch(Dispatchers.IO) { store.save(next) }
    }

    fun select(sel: Pair<Int, Int>?) {
        update { it.copy(selected = sel) }
        val cur = _state.value.current ?: return
        val sym = sel?.let { (c, s) -> cur.score.cells.getOrNull(c)?.slots?.getOrNull(s)?.symbol } ?: return
        viewModelScope.launch { player.playNote(cur.score.rootMidi + cur.score.tuning.semitoneOf(sym)) }
    }

    fun setSymbol(symbol: Symbol?) {
        val (c, s) = _state.value.selected ?: return
        edit { it.replaceSlot(c, s, Slot(symbol, 1.0, false, it.cells[c].slots[s].sourceSec)) }
        val cur = _state.value.current ?: return
        if (symbol != null) {
            viewModelScope.launch { player.playNote(cur.score.rootMidi + cur.score.tuning.semitoneOf(symbol)) }
        }
        // 次の枠へ進む
        val cells = cur.score.cells
        val next = if (s + 1 < cells[c].slots.size) c to s + 1 else if (c + 1 < cells.size) c + 1 to 0 else c to s
        update { it.copy(selected = next) }
    }

    fun toggleSplit() {
        val (c, _) = _state.value.selected ?: return
        edit { it.toggleSplit(c) }
        update { it.copy(selected = c to 0) }
    }

    fun insertCell() {
        val (c, _) = _state.value.selected ?: return
        edit { it.insertCell(c) }
    }

    fun deleteCell() {
        val (c, _) = _state.value.selected ?: return
        edit { it.deleteCell(c) }
        val size = _state.value.current?.score?.cells?.size ?: 0
        update { it.copy(selected = (c.coerceAtMost(size - 1)) to 0) }
    }

    fun rename(title: String) = edit { it.copy(title = title) }

    /** 調弦・合の高さ・テンポを変えて並べ直す。手で直した内容は消える。 */
    fun rearrange(tuning: Tuning, rootMidi: Int, bpm: Double) {
        val cur = _state.value.current ?: return
        val opts = TranscribeOptions(tuning, rootMidi, bpm, cur.score.firstBeatSec, cur.score.title)
        val t = Transcriber.arrange(cur.notes, opts, cur.score.durationSec)
        edit { t.score }
        update { it.copy(selected = null) }
    }

    fun playScore() {
        val cur = _state.value.current ?: return
        viewModelScope.launch { player.playScore(cur.score) }
    }

    fun stopPlayback() = player.stop()

    fun deleteScore(id: String) = viewModelScope.launch {
        withContext(Dispatchers.IO) { store.delete(id) }
        refresh()
    }

    override fun onCleared() {
        player.stop()
        mic.stop()
    }
}
