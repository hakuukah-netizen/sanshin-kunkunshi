package io.github.hakuukah.kunkunshi

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.hakuukah.kunkunshi.audio.AudioFileDecoder
import io.github.hakuukah.kunkunshi.audio.ListeningControl
import io.github.hakuukah.kunkunshi.audio.ListeningService
import io.github.hakuukah.kunkunshi.audio.MicListener
import io.github.hakuukah.kunkunshi.audio.TonePlayer
import io.github.hakuukah.kunkunshi.core.Resampler
import io.github.hakuukah.kunkunshi.core.Score
import io.github.hakuukah.kunkunshi.core.Slot
import io.github.hakuukah.kunkunshi.core.Symbol
import io.github.hakuukah.kunkunshi.core.TranscribeOptions
import io.github.hakuukah.kunkunshi.core.Simplifier
import io.github.hakuukah.kunkunshi.core.VocalSeparator
import io.github.hakuukah.kunkunshi.audio.OnnxPitchModel
import io.github.hakuukah.kunkunshi.audio.OnnxVocalModel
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "Kunkunshi"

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
    /** 次の聞き取りの合の高さ（MIDI）。null は自動。教本に「八本」などとあればそれを選ぶ。 */
    val rootForNext: Int? = null,
    /** 三線以外の曲のメロディーを工工四にする（メロディーモード）。 */
    val melodyForNext: Boolean = false,
    val source: InputSource = InputSource.default(),
)

/** 聞き取る音の取り込み方。 */
enum class InputSource(val label: String) {
    /** スマホの中で鳴っている音だけ（画面キャプチャの「メディア」と同じ仕組み）。Android 10 以降。 */
    MEDIA("スマホの中の音"),
    /** マイク。別の機器で鳴らした音も拾える。 */
    MIC("マイク"),
    ;

    companion object {
        val mediaSupported: Boolean get() = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
        fun default(): InputSource = if (mediaSupported) MEDIA else MIC
    }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ScoreStore(app)
    val mic = MicListener(app)
    private val player = TonePlayer(viewModelScope)
    private var workJob: Job? = null

    /** いまの聞き取りの id（通知や小窓の「止める」と結びつける）。 */
    @Volatile
    private var session: String? = null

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
        // 通知や小窓の「止める」ボタン
        viewModelScope.launch {
            ListeningControl.stopRequested.collect { id -> if (id != null && id == session) mic.stop() }
        }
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

    fun setRootForNext(root: Int?) = update { it.copy(rootForNext = root) }

    fun setMelodyForNext(melody: Boolean) = update { it.copy(melodyForNext = melody) }

    fun clearError() = update { it.copy(error = null) }

    // ---- 聞き取り ----

    fun setSource(s: InputSource) = update { it.copy(source = s) }

    /** マイクで聞き取る。 */
    fun startListening() = begin(null)

    /** スマホの中の音を聞き取る。画面キャプチャの許可を得たあとに呼ぶ。 */
    fun startMediaListening(resultCode: Int, data: android.content.Intent) = begin(resultCode to data)

    private fun begin(media: Pair<Int, android.content.Intent>?) {
        if (_state.value.listening || workJob?.isActive == true) return
        update { it.copy(listening = true, error = null) }
        // 動画アプリに切り替えても聞き取りを続けられるよう、前面にいるうちにサービスを始める
        val id = runCatching { ListeningService.start(getApplication(), media?.first, media?.second) }.getOrNull()
        session = id
        workJob = viewModelScope.launch {
            try {
                val audio = try {
                    val projection = if (media == null) null else awaitProjection(id)
                    mic.listen(projection = projection)
                } finally {
                    id?.let { ListeningService.stop(getApplication(), it) }
                    session = null
                }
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

    private suspend fun awaitProjection(id: String?): android.media.projection.MediaProjection {
        val state = if (id == null) null else kotlinx.coroutines.withTimeoutOrNull(5_000) {
            ListeningControl.projection.first { it?.session == id }
        }
        return (state as? ListeningService.ProjectionState.Ready)?.projection
            ?: error("スマホの中の音を取り込めませんでした。「マイク」に切り替えて試してください")
    }

    fun showError(message: String) = update { it.copy(error = message) }

    private fun cancelWork() {
        workJob?.cancel()
        mic.stop()
        session?.let { ListeningService.stop(getApplication(), it) }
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
        val job = workJob
        val melody = _state.value.melodyForNext
        // メロディーモードでは、先に歌だけを取り出す（伴奏の音を拾わないため）。失敗したら元の音のまま進める
        val separated = if (melody) separateVocals(audio, job) else null
        val input = separated ?: audio
        update { it.copy(busyMessage = "工工四に起こしています") }
        val result = withContext(Dispatchers.Default) {
            // 音の高さは学習済みモデル（SwiftF0）で取る。読み込めない端末では倍音和の方式で続ける
            val pitchModel = try {
                OnnxPitchModel.load(getApplication())
            } catch (e: Throwable) {
                Log.w(TAG, "音高モデルを読み込めないので倍音和の方式で続けます", e)
                null
            }
            try {
                val transcriber = Transcriber(Resampler.ANALYSIS_RATE, pitchModel)
                transcriber.transcribe(
                    input,
                    TranscribeOptions(tuning = _state.value.tuningForNext, rootMidi = _state.value.rootForNext, title = title,
                        melody = _state.value.melodyForNext),
                    isCancelled = { job?.isCancelled == true },
                ).also {
                    transcriber.pitchModelError?.let { e -> Log.w(TAG, "音高モデルが失敗したので倍音和の方式で続けました", e) }
                }
            } finally {
                pitchModel?.close()
            }
        }
        if (result.notes.isEmpty()) {
            update { it.copy(error = "三線の音を見つけられませんでした。音量を上げるか、スピーカーに近づけてもう一度試してください") }
            return
        }
        // 詳しい版と、必要な音だけにそぎ落としたかんたん版の両方を保存する（互いに行き来できるよう id を結ぶ）
        val saved = withContext(saveDispatcher) {
            val detailed = StoredScore(score = result.score, notes = result.notes)
            val simple = StoredScore(score = Simplifier.simplify(result.score), notes = result.notes, pairId = detailed.id)
            store.save(simple)
            store.save(detailed.copy(pairId = simple.id))
        }
        player.stop()
        update { it.copy(screen = Screen.Editor(saved.id), current = saved, selected = null) }
        if (melody && separated == null) {
            update { it.copy(error = "この端末では歌を取り出せなかったので、伴奏も含めた音から作りました。伴奏の音が混ざっていることがあります") }
        }
    }

    /** 歌だけを取り出す。モデルが使えない・メモリが足りないときは null（分離せずに進める）。 */
    private suspend fun separateVocals(audio: FloatArray, job: Job?): FloatArray? {
        update { it.copy(busyMessage = "歌を取り出しています") }
        return withContext(Dispatchers.Default) {
            try {
                OnnxVocalModel(getApplication()).use { model ->
                    // 10 秒ずつ区切る（モデルの1回分に収まり、メモリを抑えられる）
                    VocalSeparator(segmentSec = 10.0, overlapSec = 1.0, model = model).separate(audio, isCancelled = { job?.isCancelled == true }) { p ->
                        update { it.copy(busyMessage = "歌を取り出しています（${(p * 100).toInt()}%）") }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // モデルの読み込み失敗（対応していない端末など）やメモリ不足でも、元の音で続ける
                null
            }
        }
    }

    /** 詳しい版とかんたん版を切り替える。かんたん版がなければ作る。 */
    fun openPair() {
        val cur = _state.value.current ?: return
        viewModelScope.launch {
            val pair = withContext(saveDispatcher) { cur.pairId?.let { store.get(it) } }
            if (pair != null) {
                update { it.copy(screen = Screen.Editor(pair.id), current = pair, selected = null) }
            } else if (!cur.score.title.endsWith(Simplifier.SUFFIX)) {
                remakeSimple()
            }
        }
    }

    /** 今の詳しい版（手で直した内容も含む）から、かんたん版を作り直して開く。 */
    fun remakeSimple() {
        val cur = _state.value.current ?: return
        if (cur.score.title.endsWith(Simplifier.SUFFIX)) return
        viewModelScope.launch {
            val simple = withContext(saveDispatcher) {
                val existing = cur.pairId?.let { store.get(it) }
                val s = store.save(
                    StoredScore(
                        id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                        score = Simplifier.simplify(cur.score),
                        notes = cur.notes,
                        pairId = cur.id,
                    ),
                )
                if (cur.pairId != s.id) store.save(cur.copy(pairId = s.id))
                s
            }
            update { it.copy(screen = Screen.Editor(simple.id), current = simple, selected = null) }
        }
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

    /** 選んだ枠を休み（○）にする。 */
    fun setRest() {
        val (c, s) = _state.value.selected ?: return
        val old = _state.value.current?.score?.slotOrNull(c, s) ?: return
        edit { it.replaceSlot(c, s, Slot.REST.copy(sourceSec = old.sourceSec)) }
        val cells = _state.value.current?.score?.cells ?: return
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
    fun rearrange(tuning: Tuning, rootMidi: Int, bpm: Double, compact: Boolean) {
        val cur = _state.value.current ?: return
        val opts = TranscribeOptions(tuning, rootMidi, bpm, cur.score.firstBeatSec, cur.score.title, compact, cur.score.melody)
        viewModelScope.launch {
            val t = withContext(Dispatchers.Default) { Transcriber.arrange(cur.notes, opts, cur.score.durationSec) }
            // かんたん版を並べ直したときは、並べ直した結果をもう一度そぎ落とす
            val simple = cur.score.title.endsWith(Simplifier.SUFFIX)
            edit { if (simple) Simplifier.simplify(t.score) else t.score }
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
