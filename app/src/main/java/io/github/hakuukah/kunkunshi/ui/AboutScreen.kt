package io.github.hakuukah.kunkunshi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.hakuukah.kunkunshi.AppViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(vm: AppViewModel) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("使い方と注意") },
                navigationIcon = { TextButton(onClick = vm::back) { Text("戻る") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("できること", "流れている三線の曲を聞き取って、工工四の下書きを作ります。三線以外の曲は「ほかの曲（歌のメロディー）」を選ぶと、歌のメロディーを三線で弾ける高さに移して書きます。下書きは画面で1マスずつ直せて、PDF にして印刷や共有ができます。")
            Section("うまく聞き取るコツ", "三線だけの演奏がいちばん正確です。歌が重なる曲は、歌の音を拾って間違えることがあります。赤いマスは自信の低い音なので、「再生」で鳴らして確かめながら直してください。")
            Section("調弦とテンポ", "合（男弦の開放）の高さとテンポは自動で推定します。ずれていたら「設定」で直して「並べ直す」を押してください。")
            Section("音の扱い", "聞き取った音は端末の中だけで解析し、保存も送信もしません。音の高さを取る処理や歌を取り出す処理もスマホの中で行います。残るのは作った工工四と、音の高さ・長さの一覧だけです。")
            Section("著作権について", "作った工工四は個人の練習用にお使いください。著作権のある曲の譜面を公開・配布するには、権利者の許可が必要な場合があります。")
            Section(
                "使っているソフトウェア",
                "歌を取り出すのに、Deezer の Spleeter（MIT ライセンス、Copyright (c) 2019-present Deezer）のモデルを、" +
                    "sherpa-onnx（Apache License 2.0）が ONNX 形式にしたものを使っています。" +
                    "音の高さを取るのに、SwiftF0（MIT ライセンス、Copyright (c) 2025-2026 Lars Nieradzik）のモデルを使っています。" +
                    "計算には ONNX Runtime（MIT ライセンス、Copyright (c) Microsoft Corporation）を使っています。",
            )
            Section("文字と押さえる場所", "文字と音の対応は一般的な本調子の工工四に合わせています。流派によって違う場合があります。")
        }
    }
}

@Composable
private fun Section(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(body, style = MaterialTheme.typography.bodyMedium)
}
