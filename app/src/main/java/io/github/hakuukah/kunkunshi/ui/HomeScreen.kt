package io.github.hakuukah.kunkunshi.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.hakuukah.kunkunshi.AppViewModel
import io.github.hakuukah.kunkunshi.Screen
import io.github.hakuukah.kunkunshi.UiState
import io.github.hakuukah.kunkunshi.core.PitchNames
import io.github.hakuukah.kunkunshi.data.StoredScore
import java.text.SimpleDateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(state: UiState, vm: AppViewModel) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            vm.importFile(uri, name)
        }
    }
    var deleting by remember { mutableStateOf<StoredScore?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("工工四メーカー") },
                actions = { TextButton(onClick = { vm.navigate(Screen.About) }) { Text("使い方") } },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { vm.navigate(Screen.Listen) }, modifier = Modifier.fillMaxWidth()) {
                    Text("再生中の音を聞き取る")
                }
                OutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("手元の音声ファイルから")
                }
                Text("保存した工工四", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                if (state.scores.isEmpty()) {
                    Text("まだありません。上のボタンから始めてください。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.scores, key = { it.id }) { s ->
                        Card(Modifier.fillMaxWidth().clickable { vm.navigate(Screen.Editor(s.id)) }) {
                            Row(Modifier.padding(12.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.score.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${s.score.tuning.label}・合 ${PitchNames.name(s.score.rootMidi)}・${s.score.cells.size} 拍・" +
                                            SimpleDateFormat("M/d HH:mm", java.util.Locale.JAPAN).format(Date(s.updatedAt)),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                TextButton(onClick = { deleting = s }) { Text("削除") }
                            }
                        }
                    }
                }
            }
            Overlays(state, vm)
        }
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            confirmButton = { TextButton(onClick = { vm.deleteScore(s.id); deleting = null }) { Text("削除する") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("やめる") } },
            title = { Text("「${s.score.title}」を削除しますか") },
            text = { Text("削除した工工四は元に戻せません。") },
        )
    }
}
