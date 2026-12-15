package io.github.hakuukah.kunkunshi.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hakuukah.kunkunshi.AppViewModel
import io.github.hakuukah.kunkunshi.UiState
import io.github.hakuukah.kunkunshi.core.Tuning
import kotlin.math.log10

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenScreen(state: UiState, vm: AppViewModel) {
    val context = LocalContext.current
    val level by vm.mic.level.collectAsStateWithLifecycle()
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.startListening() else denied = true
    }
    fun start() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) vm.startListening() else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("再生中の音を聞き取る") },
                navigationIcon = { TextButton(onClick = vm::back) { Text("戻る") } },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    "1. 動画サイトや音楽アプリで、三線の曲を用意します（別の端末やパソコンで再生しても大丈夫です）。\n" +
                        "2. 調弦を選んで「聞き取り開始」を押します。\n" +
                        "3. 曲を再生し、スマホのマイクをスピーカーに近づけます。\n" +
                        "4. 曲が終わったら「止めて工工四にする」を押します。",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text("調弦", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (t in Tuning.entries) {
                        FilterChip(
                            selected = state.tuningForNext == t,
                            onClick = { vm.setTuningForNext(t) },
                            label = { Text(t.label) },
                            enabled = !state.listening,
                        )
                    }
                }
                if (state.listening) {
                    val db = if (level.rms <= 0f) -60.0 else 20 * log10(level.rms.toDouble())
                    LinearProgressIndicator(
                        progress = { ((db + 60) / 60).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(12.dp),
                    )
                    val sec = level.elapsedSec.toInt()
                    Text("聞き取り中 ${sec / 60}:${"%02d".format(sec % 60)}", style = MaterialTheme.typography.headlineSmall)
                    if (db < -45 && level.elapsedSec > 3) {
                        Text("音が小さいようです。音量を上げるか、スピーカーに近づけてください。", color = MaterialTheme.colorScheme.error)
                    }
                    Button(onClick = vm::stopListening, modifier = Modifier.fillMaxWidth()) { Text("止めて工工四にする") }
                } else {
                    Button(onClick = { start() }, modifier = Modifier.fillMaxWidth()) { Text("聞き取り開始") }
                }
                Text(
                    "聞き取った音は端末の中で解析し、保存も送信もしません。残るのは作った工工四だけです。" +
                        "作った工工四は個人の練習用にお使いください。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Overlays(state, vm)
        }
    }
    if (denied) {
        AlertDialog(
            onDismissRequest = { denied = false },
            title = { Text("マイクが許可されていません") },
            text = { Text("聞き取りにはマイクが必要です。音は端末の中で解析するだけで、保存も送信もしません。設定画面の「権限」からマイクを許可してください。") },
            confirmButton = {
                TextButton(onClick = {
                    denied = false
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                }) { Text("設定を開く") }
            },
            dismissButton = { TextButton(onClick = { denied = false }) { Text("閉じる") } },
        )
    }
}
