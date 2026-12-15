package io.github.hakuukah.kunkunshi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hakuukah.kunkunshi.AppViewModel
import io.github.hakuukah.kunkunshi.Screen
import io.github.hakuukah.kunkunshi.UiState
import io.github.hakuukah.kunkunshi.core.LevelMeter

/**
 * 小窓（ピクチャ・イン・ピクチャ）のときの表示。小さいので、状態と経過時間と音量だけを出す。
 * 止めるときは小窓の「止める」ボタンか通知を使う。
 */
@Composable
fun PipContent(state: UiState, vm: AppViewModel) {
    val level by vm.mic.level.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(8.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when {
            state.listening -> {
                Text("聞き取り中", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                Text(LevelMeter.formatElapsed(level.elapsedSec), fontSize = 22.sp)
                if (LevelMeter.isTooQuiet(level.rms, level.elapsedSec)) {
                    Text("音が届いていません", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
                LinearProgressIndicator(
                    progress = { LevelMeter.progress(level.rms) },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                )
            }
            state.busyMessage != null -> Text(state.busyMessage, fontSize = 13.sp)
            state.screen is Screen.Editor -> Text("工工四ができました。\nタップして開いてください", fontSize = 13.sp)
            else -> Text("工工四メーカー", fontSize = 13.sp)
        }
    }
}
