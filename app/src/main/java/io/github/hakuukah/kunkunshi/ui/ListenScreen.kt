package io.github.hakuukah.kunkunshi.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hakuukah.kunkunshi.AppViewModel
import io.github.hakuukah.kunkunshi.InputSource
import io.github.hakuukah.kunkunshi.UiState
import io.github.hakuukah.kunkunshi.core.LevelMeter
import io.github.hakuukah.kunkunshi.core.PitchNames
import io.github.hakuukah.kunkunshi.core.Tuning

/**
 * 聞き取り画面。
 *
 * @param onEnterPip 小窓（ピクチャ・イン・ピクチャ）にする。端末が対応していなければ null。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenScreen(state: UiState, vm: AppViewModel, onEnterPip: (() -> Unit)?) {
    val context = LocalContext.current
    val level by vm.mic.level.collectAsStateWithLifecycle()
    var denied by remember { mutableStateOf(false) }
    var notificationAsked by rememberSaveable { mutableStateOf(false) }

    // スマホの中の音: 画面キャプチャの許可（画面は記録せず、音だけを使う）
    val mediaConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) vm.startMediaListening(r.resultCode, data)
    }
    fun requestMedia() {
        val mpm = context.getSystemService(MediaProjectionManager::class.java)
        mediaConsent.launch(mpm.createScreenCaptureIntent())
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        // 通知は断られても聞き取りはできる。必要なのは録音の許可だけなので、結果ではなく今の状態を見る
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            if (state.source == InputSource.MEDIA) requestMedia() else vm.startListening()
        } else {
            denied = true
        }
    }
    fun start() {
        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val needed = buildList {
            if (!micGranted) add(Manifest.permission.RECORD_AUDIO)
            // 通知の許可は、まだ一度も聞いていないときだけ一緒に聞く（断られたら次からは聞かない）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationAsked &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
                notificationAsked = true
            }
        }
        when {
            needed.isNotEmpty() -> permissions.launch(needed.toTypedArray())
            state.source == InputSource.MEDIA -> requestMedia()
            else -> vm.startListening()
        }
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
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("聞き取る音", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in InputSource.entries) {
                        if (s == InputSource.MEDIA && !InputSource.mediaSupported) continue
                        FilterChip(
                            selected = state.source == s,
                            onClick = { vm.setSource(s) },
                            label = { Text(s.label) },
                            enabled = !state.listening,
                        )
                    }
                }
                Text(
                    if (state.source == InputSource.MEDIA) {
                        "このスマホで流している曲の音だけを、まわりの雑音なしで取り込みます。\n" +
                            "1. 「聞き取り開始」を押し、出てくる確認で「開始」を選びます（画面は記録しません）。\n" +
                            "2. 動画アプリなどに切り替えて曲を再生します。このアプリは小窓で聞き取りを続けます。\n" +
                            "3. 曲が終わったら、小窓か通知の「止める」を押します。"
                    } else {
                        "パソコンやテレビなど、別の機器で流している曲をマイクで聞き取ります。\n" +
                            "1. 「聞き取り開始」を押します。\n" +
                            "2. 曲を再生し、スマホをスピーカーに近づけます。\n" +
                            "3. 曲が終わったら「止めて工工四にする」を押します。"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text("曲の種類", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !state.melodyForNext,
                        onClick = { vm.setMelodyForNext(false) },
                        label = { Text("三線の曲") },
                        enabled = !state.listening,
                    )
                    FilterChip(
                        selected = state.melodyForNext,
                        onClick = { vm.setMelodyForNext(true) },
                        label = { Text("ほかの曲（歌のメロディー）") },
                        enabled = !state.listening,
                    )
                }
                if (state.melodyForNext) {
                    Text(
                        "先に歌だけを取り出し（スマホの中で処理）、そのメロディーを三線で弾ける高さに移して工工四にします。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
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
                Text("調子の高さ（教本の「四本」など）", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val root = state.rootForNext
                    TextButton(
                        onClick = { vm.setRootForNext(if (root == null) 55 else if (root <= 45) null else root - 1) },
                        enabled = !state.listening,
                    ) { Text("－") }
                    Text(
                        if (root == null) "自動で決める" else PitchNames.tuningLabel(root, state.tuningForNext),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TextButton(
                        onClick = { vm.setRootForNext(if (root == null) 45 else if (root >= 56) null else root + 1) },
                        enabled = !state.listening,
                    ) { Text("＋") }
                }
                Text(
                    "分かっているときは選ぶと、文字が正しくなりやすくなります。",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.listening) {
                    LinearProgressIndicator(
                        progress = { LevelMeter.progress(level.rms) },
                        modifier = Modifier.fillMaxWidth().height(12.dp),
                    )
                    Text("聞き取り中 ${LevelMeter.formatElapsed(level.elapsedSec)}", style = MaterialTheme.typography.headlineSmall)
                    if (LevelMeter.isTooQuiet(level.rms, level.elapsedSec)) {
                        Text(
                            if (state.source == InputSource.MEDIA) {
                                "音が届いていません。曲を再生しているか確かめてください。再生しても音が来ない場合、そのアプリは音の取り込みを許可していません。その場合は「マイク」で聞き取ってください。"
                            } else {
                                "音が小さいようです。音量を上げるか、スピーカーに近づけてください。"
                            },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Button(onClick = vm::stopListening, modifier = Modifier.fillMaxWidth()) { Text("止めて工工四にする") }
                    if (onEnterPip != null) {
                        OutlinedButton(onClick = onEnterPip, modifier = Modifier.fillMaxWidth()) {
                            Text("小窓にしてほかのアプリを使う")
                        }
                    }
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
            title = { Text("録音が許可されていません") },
            text = { Text("聞き取りには録音の許可が必要です。音は端末の中で解析するだけで、保存も送信もしません。設定画面の「権限」からマイクを許可してください。") },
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
