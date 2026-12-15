package io.github.hakuukah.kunkunshi

import android.app.Application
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
import android.net.Uri as AndroidUri
import io.github.hakuukah.kunkunshi.export.PdfExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    private val player = TonePlayer(viewModelScope)
    private var workJob: Job? = null

    /** 保存は1つずつ、頼まれた順に行う（古い内容で新しい内容を上書きしないため）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val saveDispatcher = Dispatchers.IO.limitedParallelism(1)

    /** 共有する PDF ができたら画面に知らせる。 */
    private val _pdfReady = MutableSharedFlow<File>(extraBufferCapacity = 1)
    val pdfReady: SharedFlow<File> = _pdfReady

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    init {
        refresh()
    }

    private fun update(f: (UiState) -> UiState) = _state.update(f)

    fun refresh() = viewModelScope.launch {
        val list = withContext(Dispatchers.IO) { store.list() }
        update { it.copy(scores = list) }
    }

    fun navigate(screen: Screen) {
        player.stop()
        if (screen is Screen.Editor) {
            viewModelScope.launch {
                val s = withContext(Dispatchers.IO) { store.get(screen.id) }
                update { it.copy(screen = screen, current = s, selected = null) }
            }
        } else {
            update { it.copy(screen = screen, current = null, selected = null) }
            if (screen == Screen.Home) refresh()
        }
    }

    fun back() {
        when (_state.value.screen) {
            Screen.Home -> Unit
            Screen.Listen -> {
                cancelWork()
                navigate(Screen.Home)
            }
            else -> navigate(Screen.Home)
        }
    }

    fun setTuningForNext(t: Tuning) = update { it.copy(tuningForNext = t) }

    fun clearError() = update { it.copy(error = null) }

    // ---- 聞き取り ----

    fun startListening() {
        if (_state.value.listening || workJob?.isActive == true) return
        update { it.copy(listening = true, error = null) }
        workJob = viewModelScope.launch {
            try {
                val audio = mic.listen()
                update { it.copy(listening = false) }
                analyze(audio, "聞き取り ${java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.JAPAN).format(java.util.Date())}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update { it.copy(error = e.message ?: "マイクを使えませんでした") }
            } finally {
                update { it.copy(listening = false, busyMessage = null) }
            }
        }
    }

    fun stopListening() = mic.stop()

    fun showError(message: String) = update { it.copy(error = message) }

    private fun cancelWork() {
        workJob?.cancel()
        mic.stop()
        update { it.copy(listening = false, busyMessage = null) }
    }

    fun importFile(uri: AndroidUri, name: String?) {
        if (workJob?.isActive == true) return
        workJob = viewModelScope.launch {
            update { it.copy(busyMessage = "音声ファイルを読み込んでいます", error = null) }
            try {
                val audio = AudioFileDecoder.decode(getApplication(), uri)
                analyze(audio, name?.substringBeforeLast('.')?.take(60) ?: "音声ファイル")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update { it.copy(error = "読み込めませんでした: ${e.message}") }
            } catch (e: OutOfMemoryError) {
                update { it.copy(error = "ファイルが大きすぎて読み込めませんでした") }
            } finally {
                update { it.copy(busyMessage = null) }
            }
        }
    }

    /** 音を解析して工工四の下書きを作り、保存して修正画面を開く。音は解析後に捨てる。 */
    private suspend fun analyze(audio: FloatArray, title: String) {
        if (audio.size < Resampler.ANALYSIS_RATE) {
            update { it.copy(error = "音が短すぎます（1秒以上必要です）") }
            return
        }
        update { it.copy(busyMessage = "工工四に起こしています") }
        val job = workJob
        val result = withContext(Dispatchers.Default) {
            Transcriber(Resampler.ANALYSIS_RATE).transcribe(
                audio,
                TranscribeOptions(tuning = _state.value.tuningForNext, title = title),
                isCancelled = { job?.isCancelled == true },
            )
        }
        if (result.notes.isEmpty()) {
            update { it.copy(error = "三線の音を見つけられませんでした。音量を上げるか、スピーカーに近づけてもう一度試してください") }
            return
        }
        val saved = withContext(saveDispatcher) { store.save(StoredScore(score = result.score, notes = result.notes)) }
        player.stop()
        update { it.copy(screen = Screen.Editor(saved.id), current = saved, selected = null) }
    }

    // ---- 修正 ----

    private fun edit(f: (Score) -> Score) {
        val cur = _state.value.current ?: return
        val next = cur.copy(score = f(cur.score))
        update { it.copy(current = next) }
        viewModelScope.launch(saveDispatcher) {
            runCatching { store.save(next) }.onFailure { e -> update { it.copy(error = e.message) } }
        }
    }

    fun select(sel: Pair<Int, Int>?) {
        update { it.copy(selected = sel) }
        val cur = _state.value.current ?: return
        val sym = sel?.let { (c, s) -> cur.score.slotOrNull(c, s)?.symbol } ?: return
        player.playNote(cur.score.rootMidi + cur.score.tuning.semitoneOf(sym))
    }

    fun setSymbol(symbol: Symbol?) {
        val (c, s) = _state.value.selected ?: return
        val old = _state.value.current?.score?.slotOrNull(c, s) ?: return
        edit { it.replaceSlot(c, s, Slot(symbol, 1.0, false, old.sourceSec)) }
        val cur = _state.value.current ?: return
        if (symbol != null) player.playNote(cur.score.rootMidi + cur.score.tuning.semitoneOf(symbol))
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
        update { it.copy(selected = c to 0) }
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
        viewModelScope.launch {
            val t = withContext(Dispatchers.Default) { Transcriber.arrange(cur.notes, opts, cur.score.durationSec) }
            edit { t.score }
            update { it.copy(selected = null) }
        }
    }

    fun playScore() {
        val cur = _state.value.current ?: return
        player.playScore(cur.score)
    }

    fun exportPdf() {
        val cur = _state.value.current ?: return
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { PdfExporter.export(getApplication(), cur.score, cur.id) }
                _pdfReady.emit(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update { it.copy(error = "PDF を作れませんでした: ${e.message}") }
            }
        }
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
