package io.github.hakuukah.kunkunshi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.hakuukah.kunkunshi.AppViewModel
import io.github.hakuukah.kunkunshi.UiState

/** 処理中の表示とエラーのダイアログ。どの画面でも重ねて出す。 */
@Composable
fun Overlays(state: UiState, vm: AppViewModel) {
    state.busyMessage?.let { msg ->
        Box(
            Modifier.fillMaxSize().background(Color(0x99000000)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(color = Color.White)
                Text(msg, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(24.dp))
            }
        }
    }
    state.error?.let { err ->
        AlertDialog(
            onDismissRequest = vm::clearError,
            confirmButton = { TextButton(onClick = vm::clearError) { Text("閉じる") } },
            title = { Text("うまくいきませんでした") },
            text = { Text(err) },
        )
    }
}
