package io.github.hakuukah.kunkunshi.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.hakuukah.kunkunshi.AppViewModel
import io.github.hakuukah.kunkunshi.UiState
import io.github.hakuukah.kunkunshi.core.PitchNames
import io.github.hakuukah.kunkunshi.core.SanshinString
import io.github.hakuukah.kunkunshi.core.Score
import io.github.hakuukah.kunkunshi.core.Simplifier
import io.github.hakuukah.kunkunshi.core.Symbol
import io.github.hakuukah.kunkunshi.core.Tuning
import io.github.hakuukah.kunkunshi.export.KunkunshiRenderer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(state: UiState, vm: AppViewModel) {
    val stored = state.current
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        vm.pdfReady.collect { file ->
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND).setType("application/pdf")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, "PDF を共有"))
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { TextButton(onClick = vm::back) { Text("戻る") } },
                actions = {
                    TextButton(onClick = vm::playScore) { Text("再生") }
                    TextButton(onClick = vm::stopPlayback) { Text("停止") }
                    TextButton(onClick = { showSettings = true }) { Text("設定") }
                    TextButton(onClick = vm::exportPdf) { Text("PDF") }
                },
            )
        },
    ) { pad ->
        if (stored == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text("見つかりませんでした") }
            return@Scaffold
        }
        val score = stored.score
        Column(Modifier.padding(pad).fillMaxSize()) {
            val simple = score.title.endsWith(Simplifier.SUFFIX)
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "右の列から、上から下へ読みます（列の上の番号の順）。要確認 ${score.needsCheckCount} 音（赤いマス）",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = vm::openPair) { Text(if (simple) "詳しい版へ" else "かんたん版へ", maxLines = 1) }
            }
            // 譜面は下の案内やパレットに重ならないよう、この枠の中だけに描く
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                KunkunshiGrid(score, state.selected, vm::select)
            }
            Palette(state, vm)
        }
        Overlays(state, vm)
    }
    if (showSettings && stored != null) {
        SettingsDialog(
            stored.score,
            onDismiss = { showSettings = false },
            onRename = vm::rename,
            onRemakeSimple = { showSettings = false; vm.remakeSimple() },
        ) { t, r, b, c ->
            vm.rearrange(t, r, b, c)
            showSettings = false
        }
    }
}

@Composable
private fun KunkunshiGrid(score: Score, selected: Pair<Int, Int>?, onSelect: (Pair<Int, Int>?) -> Unit) {
    val density = LocalDensity.current
    val cellPx = with(density) { 46.dp.toPx() }
    val renderer = remember(cellPx) { KunkunshiRenderer(cellPx) }
    val columns = maxOf(1, renderer.columnCount(score.cells.size))
    val widthPx = columns * renderer.columnWidth + renderer.headerWidth
    val current by rememberUpdatedState(score)
    val select by rememberUpdatedState(onSelect)
    // 工工四は右から左へ読むので、最初は右端を表示する
    Box(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState(), reverseScrolling = true)
            .padding(8.dp),
    ) {
        Canvas(
            Modifier
                .size(with(density) { widthPx.toDp() }, with(density) { renderer.totalHeight().toDp() + 2.dp })
                .pointerInput(renderer) {
                    // 列の数が変わっても右端がずれないよう、その時点の幅を使う
                    detectTapGestures { o ->
                        select(renderer.hitTest(current, size.width - renderer.headerWidth, renderer.numberHeight, o.x, o.y))
                    }
                },
        ) {
            drawIntoCanvas { renderer.drawPage(it.nativeCanvas, score, size.width, 0f, selected = selected) }
        }
    }
}

@Composable
private fun Palette(state: UiState, vm: AppViewModel) {
    val selected = state.selected
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (selected == null) {
                Text("マスをタップすると、文字を選び直せます。", modifier = Modifier.padding(8.dp))
                return@Column
            }
            for (string in SanshinString.entries.reversed()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(string.label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(40.dp))
                    for (sym in Symbol.entries.filter { it.string == string }) {
                        OutlinedButton(onClick = { vm.setSymbol(sym) }, modifier = Modifier.width(56.dp)) {
                            Text(sym.char, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = vm::setRest) { Text("○ 休み") }
                TextButton(onClick = { vm.setSymbol(null) }) { Text("のばし（空白）") }
                TextButton(onClick = vm::toggleSplit) { Text("2つ割り") }
                TextButton(onClick = vm::insertCell) { Text("マスを挿入") }
                TextButton(onClick = vm::deleteCell) { Text("マスを削除") }
            }
        }
    }
}

@Composable
private fun SettingsDialog(
    score: Score,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onRemakeSimple: () -> Unit,
    onRearrange: (Tuning, Int, Double, Boolean) -> Unit,
) {
    var title by remember { mutableStateOf(score.title) }
    var tuning by remember { mutableStateOf(score.tuning) }
    var root by remember { mutableIntStateOf(score.rootMidi) }
    var bpm by remember { mutableDoubleStateOf(score.bpm) }
    var compact by remember { mutableStateOf(score.compact) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("設定") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("曲名") }, singleLine = true)
                TextButton(onClick = { onRename(title.ifBlank { "無題" }) }) { Text("曲名だけ保存") }
                if (!score.title.endsWith(Simplifier.SUFFIX)) {
                    TextButton(onClick = onRemakeSimple) { Text("この譜面からかんたん版を作り直す") }
                }
                Text("ここから下を変えて「並べ直す」と、手で直した内容は消えます。", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (t in Tuning.entries) FilterChip(selected = tuning == t, onClick = { tuning = t }, label = { Text(t.label) })
                }
                Stepper("調子の高さ", PitchNames.tuningLabel(root, tuning), { root = (root - 1).coerceAtLeast(36) }, { root = (root + 1).coerceAtMost(64) })
                Text("曲と合わないときは、ここを1つずつ変えて「並べ直す」と、すべての文字が正しくずれます。", style = MaterialTheme.typography.bodySmall)
                Stepper("テンポ", "${bpm.toInt()}", { bpm = (bpm - 1).coerceAtLeast(30.0) }, { bpm = (bpm + 1).coerceAtMost(240.0) })
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = compact, onClick = { compact = true }, label = { Text("空白を詰める") })
                    FilterChip(selected = !compact, onClick = { compact = false }, label = { Text("リズムどおり") })
                }
            }
        },
        confirmButton = { TextButton(onClick = { onRename(title.ifBlank { "無題" }); onRearrange(tuning, root, bpm, compact) }) { Text("並べ直す") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(88.dp))
        TextButton(onClick = onMinus) { Text("－") }
        Text(value, style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onPlus) { Text("＋") }
    }
}
