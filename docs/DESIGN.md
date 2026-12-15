# Implementation Plan: 工工四メーカー（sanshin-kunkunshi）

> この設計書は ECC（Everything Claude Code）v2.2.3 の planner / architect エージェントの書式で作りました。

## Overview

流れている三線の曲をスマホのマイクで聞き取り、工工四（くんくんしー）の下書きを作る Android アプリです。
下書きは画面で1マスずつ直せて、PDF にして印刷・共有できます。
目標は Google Play での公開です。規約上むずかしい場合は、自分用（個人利用）にとどめます。

いまは Phase 1（解析）と Phase 2（画面）がほぼでき、残りは精度の確認・Google Play の準備・（任意）Basic Pitch です。

## Requirements

### やること（機能）

- **聞き取りモード**：スマホ・PC・テレビなど、どこで鳴らした曲でも、マイクで聞いて工工四の下書きを作る。
- **ファイル読み込み**：端末にある音声ファイルを、システムのファイル選択画面から選んで解析する。
- **調弦の選択と自動推定**：本調子・二揚げ・三下げ。合（男弦の開放弦）の高さ、全体の音程のずれ、テンポを推定する。
- **編集**：マスを選んで文字を変える、1マスを2つに分ける／戻す、マスの挿入・削除、題名の変更。
- **並べ直し**：調弦・合の高さ・テンポを変えたら、聞き取り直さずに並べ直す。
- **確認用の再生**：選んだ文字や曲全体を、単純な音で鳴らす。
- **書き出しと保存**：PDF にして共有する。曲の一覧・開く・消す。

### 守ること（制約）

- 動画サイトからのダウンロードはしない。動画サイトの API も使わない（ADR-001）。
- 音声はメモリの中だけで扱う。端末の中で解析し、保存も送信もしない（ADR-002）。
- 保存するのは工工四と「検出した音の一覧」（開始・終了・MIDI・確からしさ）だけ。JSON でアプリ専用の場所に置く。
- 権限は RECORD_AUDIO だけ。ネット権限（INTERNET）は付けない。
- targetSdk 36、minSdk 26。
- ストアの説明文に YouTube などのブランド名を書かない（ADR-006）。

### 前提

- 三線は基本的に1音ずつ（単音）とみなす。結果は「下書き」で、人が直す前提。自信のないマスに印を付ける。

## Architecture Changes

構成は2つのモジュールです（ADR-003）。

```
:app （Android）                         :core （純 Kotlin / JVM）
 MainActivity ─ AppViewModel ─ ui/*       Resampler → PitchDetector → NoteSegmenter
      │            │                                     ↓
      │            ├ audio/MicListener ──音(メモリ)──→ Transcriber
      │            ├ audio/AudioFileDecoder ─────────→   ├ RootEstimator / TempoEstimator
      │            ├ audio/TonePlayer                    ├ SymbolMapper / Quantizer
      │            ├ data/ScoreStore（JSON）              └→ Score（Cell / Slot / Symbol / Tuning）
      │            └ export/KunkunshiRenderer, PdfExporter
```

### :core（core/src/main/kotlin/io/github/hakuukah/kunkunshi/core/）

| ファイル | 中身 |
| --- | --- |
| Tuning.kt | `SanshinString`（男弦・中弦・女弦）、`Symbol`（工工四の文字12個。弦とツボ＝開放弦から何半音か）、`Tuning`（本調子・二揚げ・三下げ。`semitoneOf`、`candidatesBySemitone`） |
| Resampler.kt | `Resampler.resample`（窓付き sinc で 16kHz に変換）、`toMono`。`ANALYSIS_RATE = 16000` |
| PitchDetector.kt | YIN による音の高さ検出。窓 1024、ホップ 160（10ms）。1コマごとに `Frame(timeSec, midi, rms, clarity)` |
| NoteSegmenter.kt | `Frame` の並びを音の単位 `DetectedNote(startSec, endSec, midi, confidence)` に区切る。音量の立ち上がりか、高さの変化で区切る |
| Estimators.kt | `RootEstimator`（円周平均でずれを出し、MIDI 40〜63 の合を総当たり）、`TempoEstimator`（50〜200 BPM、100 BPM 付近を少し優先） |
| Transcriber.kt | `SymbolMapper`（高さ→文字）、`Quantizer`（1マス＝1拍、1マス最大2音）、`Transcriber.transcribe` / `arrange`。三線の範囲 MIDI 38〜88 の外は捨てる |
| Score.kt | `Slot`（文字・確からしさ・要確認・元の時刻）、`Cell`、`Score`（編集用の `replaceSlot` / `toggleSplit` / `insertCell` / `deleteCell`） |
| PitchNames.kt | MIDI 番号を「C4」のような音名にする（画面表示用） |

テストは core/src/test/.../core/ の `TestSynth.kt`（三線に似た音を合成）と `CoreTest.kt` です。

### :app（app/src/main/java/io/github/hakuukah/kunkunshi/）

| ファイル | 中身 |
| --- | --- |
| MainActivity.kt | 1つだけの Activity。Compose で画面を出す |
| AppViewModel.kt | `Screen`（Home / Listen / Editor / About）と `UiState` を持つ。画面の切り替えも、ここで状態を変えるだけ（ADR-004） |
| audio/MicListener.kt | `AudioRecord` で 16kHz モノラルを聞く。最大 10 分。使えれば UNPROCESSED、だめなら VOICE_RECOGNITION。音はメモリだけ |
| audio/AudioFileDecoder.kt | `MediaExtractor` / `MediaCodec` でファイルをデコードし、モノラル・16kHz にする |
| audio/TonePlayer.kt | 確認用に、文字や曲を単純な音で鳴らす |
| data/ScoreStore.kt | `StoredScore`（id、更新日時、Score、notes）を `filesDir/scores/*.json` に保存。`FORMAT_VERSION = 1`。一時ファイルに書いてから名前を変える |
| export/KunkunshiRenderer.kt | 工工四を縦書きで描く（1列12マス、右の列から左へ）。4拍ごとに太線。要確認のマスは赤、選択中は青 |
| export/PdfExporter.kt | `PdfDocument` で PDF を作り、`cacheDir/exports/` に置いて FileProvider で共有 |
| ui/*.kt | HomeScreen（一覧・調弦・ファイル選択）、ListenScreen（聞き取り・音量表示）、EditorScreen（編集）、AboutScreen（説明・プライバシー）、Common（読み込み中・エラー表示）、Theme |

### 保存する JSON（format 1）

- 曲の情報：id、updatedAt、title、tuning、rootMidi、bpm、firstBeatSec、durationSec
- cells：マスごとの slots（文字、confidence、needsCheck、sourceSec）
- notes：検出した音（startSec、endSec、midi、confidence）

音声は入りません。notes があるので、調弦やテンポを変えても並べ直せます。

## Implementation Steps

印の意味：［済］できている、［一部］途中、［未］これから。

### Phase 1: 解析の中身（:core）［ほぼ済］

1. **調弦と文字の表** ［済］（File: core/.../Tuning.kt）
   - Action: 12文字を「弦＋開放弦から何半音」で定義する。男弦 合0 乙2 老4、中弦 四0 上2 中4 尺6、女弦 工0 五2 六4 七5 八7。調弦は男/中/女の開放弦の高さ（合から）で、本調子 0/5/12、二揚げ 0/7/12、三下げ 0/5/10。
   - Why: 工工四の文字は「高さ」ではなく「押さえる場所」を表すため。調弦が変わると同じ文字でも高さが変わる。
   - Dependencies: None
   - Risk: Medium — 流派や教本で違う可能性がある。持ち主の教本で確かめる（Step 13）。

2. **16kHz への変換** ［済］（File: core/.../Resampler.kt）
   - Action: どの入力も 16kHz モノラルにそろえる。
   - Why: 解析の設定（窓・ホップ）を1つに固定できる。計算も軽くなる。
   - Dependencies: None
   - Risk: Low

3. **音の高さ検出（YIN）** ［済］（File: core/.../PitchDetector.kt）
   - Action: 窓 1024、ホップ 160 で YIN を回し、コマごとに高さ・音量・はっきり度を出す。
   - Why: 単音の検出に強く、軽くて、外部ライブラリがいらない。
   - Dependencies: Step 2
   - Risk: Medium — 歌や伴奏が重なると誤検出する。オクターブ違いの誤りも出やすい。

4. **音の区切り** ［済］（File: core/.../NoteSegmenter.kt）
   - Action: 音量の立ち上がり、または高さの変化で音を区切る。高さは出だし 0.3 秒の中央値を使う。
   - Why: 三線は撥（ばち）で弾くので、出だしの音量の上がり方がはっきりしている。
   - Dependencies: Step 3
   - Risk: Medium — 同じ高さを続けて弾いたとき、区切りを見落とすことがある。

5. **合とずれ・テンポの推定** ［済］（File: core/.../Estimators.kt）
   - Action: 合は、円周平均で全体のずれ（セント）を出し、MIDI 40〜63 で調弦の表に一番よく合う合を選ぶ。テンポは、音の出だしが 8分音符の格子にどれだけ乗るかで選ぶ。100 BPM 付近を少し優先する。
   - Why: 三線は曲ごとに合の高さが違い、ピアノの音程からずれていることも多い。
   - Dependencies: Step 4
   - Risk: Medium — テンポが倍・半分に間違うことがある。画面で直せるようにする（Step 10）。

6. **文字への変換と拍への並べ** ［済］（File: core/.../Transcriber.kt, Score.kt）
   - Action: 高さを文字に変える。同じ高さが2つの弦で出せるときは、前の文字に近い弦を選ぶ。1マス＝1拍、1マス最大2音（8分音符）。4拍ごとに太線。表にない高さ・確からしさが低い・ずれが大きい音には「要確認」を付ける。
   - Why: 一般的な工工四の書き方に合わせ、直すべき場所を目で見て分かるようにする。
   - Dependencies: Step 1, 5
   - Risk: Low

7. **合成音でのテスト** ［済］（File: core/src/test/.../CoreTest.kt, TestSynth.kt）
   - Action: 調弦表、正弦波の高さ、ずれありの変換、4分音符の音階、ずれた合での8分音符、無音、リサンプルを確かめる。
   - Why: 解析の中身は Android なしで速く確かめられる。
   - Dependencies: Step 1〜6
   - Risk: Low — ただし合成音は本物より素直。本物の録音での確認が別に必要（Phase 3）。

### Phase 2: アプリの画面と入出力（:app）［ほぼ済］

8. **マイクでの聞き取り** ［済］（File: app/.../audio/MicListener.kt, ui/ListenScreen.kt）
   - Action: 許可を求めてから `AudioRecord` で聞く。音量と経過時間を画面に出す。止めたら解析に渡し、配列は捨てる。
   - Why: 聞き取りモードの中心。どこで鳴らした曲にも使える（ADR-001）。
   - Dependencies: Phase 1
   - Risk: Medium — 端末ごとにマイクの加工（雑音除去・自動音量）が違う。

9. **ファイルの読み込み** ［済］（File: app/.../audio/AudioFileDecoder.kt, ui/HomeScreen.kt）
   - Action: システムのファイル選択画面（SAF）で選ばせ、デコードして解析する。ストレージ権限はいらない。
   - Why: 自分で録った練習の音などを、きれいな音のまま解析できる。
   - Dependencies: Phase 1
   - Risk: Low — 形式によってはデコードできない。そのときはエラーを出す。

10. **編集画面** ［済］（File: app/.../ui/EditorScreen.kt, AppViewModel.kt）
    - Action: マスを押して選び、文字を選び直す。分ける・挿入・削除・題名・並べ直し（調弦・合・テンポ）。変えるたびに保存する。
    - Why: 自動の結果は下書きなので、直しやすさが一番大事。
    - Dependencies: Step 6, 11
    - Risk: Low

11. **保存** ［済］（File: app/.../data/ScoreStore.kt）
    - Action: 1曲1ファイルの JSON。一時ファイル→名前変更で、書き込み途中で壊れにくくする。
    - Why: 音声を残さずに、あとから並べ直せる（ADR-002）。
    - Dependencies: Step 6
    - Risk: Low

12. **描画・PDF・確認再生** ［済］（File: app/.../export/KunkunshiRenderer.kt, PdfExporter.kt, audio/TonePlayer.kt）
    - Action: 画面と PDF で同じ描画処理を使う。PDF は共有シートで渡す。
    - Why: 印刷して練習に使えるようにする。
    - Dependencies: Step 6
    - Risk: Low — 長い曲で複数ページになるときの改ページを実機で確かめる。

### Phase 3: 本物の録音で精度を確かめる［未］

13. **文字の表を教本で確かめる** ［未］（File: core/.../Tuning.kt）
    - Action: 持ち主の教本と、12文字の弦・ツボ、3つの調弦の高さを1つずつ照らし合わせる。違えば `Symbol` の fret を直す。
    - Why: ここが違うと、すべての結果が違ってしまう。
    - Dependencies: None
    - Risk: High — 一番の土台。

14. **正解つきの曲を3曲集める** ［未］（File: core/src/test/resources/real/（新規、Git に入れない））
    - Action: 持ち主が、正しい工工四が分かっている3曲を用意する。音声は自分で弾いた録音など、権利に問題のないものにする。正解は文字の並びのテキストで書く。
    - Why: 合成音ではなく本物の音で、どれくらい当たるかを数字で知るため。
    - Dependencies: Step 13
    - Risk: Medium — 録音は持ち主の手元だけに置き、リポジトリには入れない。

15. **精度を測るテストを作る** ［未］（File: core/src/test/.../RealRecordingTest.kt（新規））
    - Action: 録音ファイルがあるときだけ動くテストにする（無ければ飛ばす）。文字の一致率、テンポ、合の高さを出す。いまの `accuracy()` の考え方を使う。
    - Why: 解析を変えたとき、良くなったか悪くなったかを比べられる。
    - Dependencies: Step 14
    - Risk: Low

16. **聞き取りモードで同じ3曲を試す** ［未］（実機）
    - Action: PC やテレビで3曲を流し、スマホで聞き取る。距離・音量・部屋の響きを変えて試す。
    - Why: ファイル入力より条件が悪い。実際の使い方での精度を知る。
    - Dependencies: Step 15
    - Risk: Medium

17. **数値の調整** ［未］（File: core/.../NoteSegmenter.kt, Estimators.kt, Transcriber.kt）
    - Action: 結果を見て、区切りの感度、要確認の基準、テンポの優先の強さなどを直す。直すたびに Step 15 のテストと既存のテストを回す。
    - Why: 合成音で決めた値は、本物では合わないことがある。
    - Dependencies: Step 15, 16
    - Risk: Medium — 1曲に合わせすぎないよう、3曲の平均で判断する。

### Phase 4: Google Play に出す準備［未］

18. **公開前の設定の見直し** ［一部］（File: app/build.gradle.kts, app/src/main/AndroidManifest.xml）
    - Action: 権限が RECORD_AUDIO だけで、INTERNET が無いことを確かめる（依存ライブラリが足していないかも、マージ後のマニフェストで見る）。バックアップ規則（scores/ だけを引き継ぐ）が入っていることを確かめる。versionCode / versionName を上げる。
    - Why: Data safety の申告と実際の動きを一致させるため。
    - Dependencies: None
    - Risk: Medium

19. **署名鍵と AAB** ［一部］（File: keystore.properties（Git に入れない）, app/build.gradle.kts）
    - Action: アップロード鍵を作り、`keystore.properties` で読む（仕組みはできている）。Play App Signing を使う。`bundleRelease` で AAB を作る。鍵とパスワードは別の場所にも控える。
    - Why: Google Play は AAB が必要。鍵をなくすと更新できなくなる。
    - Dependencies: Step 18
    - Risk: High — 鍵の紛失・流出。

20. **プライバシーポリシーのページ** ［未］（File: docs/privacy-policy.md（新規、公開用））
    - Action: 「マイクの音は端末の中で解析するだけで、保存も送信もしない」「保存するのは工工四と音の一覧だけ」「ネットにつながない」を書く。GitHub Pages などで公開し、URL をストアに登録する。アプリの AboutScreen にも同じ内容を書く。
    - Why: マイク権限を使うアプリは、プライバシーポリシーが必須。
    - Dependencies: None
    - Risk: Low

21. **Data safety フォーム** ［未］（Play Console）
    - Action: 「音声（マイク）」は「端末上でだけ処理し、収集しない」と申告する。共有もなし。暗号化の項目は、送信しないので「該当なし」になる見込み。
    - Why: 申告と実際が違うと、公開停止の原因になる。
    - Dependencies: Step 18
    - Risk: Medium

22. **コンテンツのレーティング** ［未］（Play Console）
    - Action: アンケートに答える。暴力・課金・ユーザー間のやりとりなどは無し。
    - Why: 公開に必須。
    - Dependencies: None
    - Risk: Low

23. **ストアの説明文と画像** ［未］（File: docs/store-listing.md（新規））
    - Action: 「スマホ・PC・テレビで流した三線の曲を聞き取り、工工四の下書きを作る」と書く。YouTube など他社のブランド名・ロゴは使わない。スクリーンショットは、自分で弾いた曲など権利に問題のない画面で撮る。「下書きなので直す必要がある」ことも書く。
    - Why: 知的財産のポリシーと、誤解を生む説明の禁止に合わせる。
    - Dependencies: Step 16（実際の精度に合った書き方にする）
    - Risk: Medium

24. **クローズドテスト（12人・14日）** ［未］（Play Console）
    - Action: 新しい個人の開発者アカウントは、本番公開の前に「12人以上が14日以上続けて参加するクローズドテスト」が必要。三線仲間などに声をかけ、テスターを集める。期間中に出た問題を直す。
    - Why: これを満たさないと本番に申請できない。
    - Dependencies: Step 19〜23
    - Risk: High — 人が集まらないと止まる。集まらなければ個人利用（ADR-007）に切り替える。

25. **本番公開の申請** ［未］（Play Console）
    - Action: クローズドテストの結果を書いて、本番アクセスを申請する。
    - Dependencies: Step 24
    - Risk: Medium — 審査で止められたら、理由を読んで直すか、個人利用にとどめる。

### Phase 5: （任意）Basic Pitch［未・保留］

26. **Basic Pitch を試す** ［未］（File: app/.../audio/（新規）, app/src/main/assets/（モデル））
    - Action: Spotify の Basic Pitch（Apache-2.0）を TFLite で動かし、YIN の代わりに `DetectedNote` の一覧を作る。`:core` の `Transcriber.arrange` はそのまま使える。
    - Why: 歌や伴奏が重なった曲でも、三線の音を拾いやすくなる見込み。
    - Dependencies: Phase 3（比べるための正解データが要る）
    - Risk: Medium — アプリが大きく・重くなる。Phase 3 の3曲で YIN より明らかに良いときだけ入れる（ADR-008）。

## Testing Strategy

- **Unit tests（:core、JVM）**：いまある `TuningTest`、`PitchDetectorTest`、`SymbolMapperTest`、`TranscriberTest`、`ResamplerTest`。足すもの：
  - `Score` の編集（`toggleSplit`、`insertCell`、`deleteCell` の端の位置）
  - `TempoEstimator` の倍・半分の間違い
  - 3つの調弦それぞれでの変換
- **精度テスト（:core）**：本物の録音3曲（Step 15）。ファイルが無いときは飛ばす。
- **Integration tests（:app）**：`ScoreStore.encode` / `decode` の往復（JSON の形を変えたときに壊れないか）。
- **実機の確認（E2E）**：
  1. 初回起動 → マイク許可 → 聞き取り → 止める → 編集画面が出る
  2. 許可を断ったとき → 説明が出て、ファイル読み込みは使える
  3. ファイル読み込み → 解析 → 編集 → PDF 共有
  4. 機内モードで全部の機能が動く（ネットを使っていない確認）
  5. 聞き取り中に画面を回す・他のアプリに移る
- **ECC の使い方**：テストは tdd-guide と kotlin-testing の手順で先に書く。実装後は kotlin-reviewer、マイク・権限・保存まわりは security-reviewer で見る。

## Risks & Mitigations

- **Risk**: 文字の表が教本と違う。
  - Mitigation: Step 13 で最初に確かめる。違いは `Symbol` の fret だけを直せば済む作り。
- **Risk**: 歌や伴奏があると精度が大きく落ちる。
  - Mitigation: 結果は「下書き」と明記し、要確認のマスに印を付ける。Phase 5 の Basic Pitch を比べる。
- **Risk**: テンポが倍・半分になる、1拍目がずれる。
  - Mitigation: 編集画面でテンポを直して並べ直せる（notes を保存しているので聞き取り直し不要）。
- **Risk**: 長い曲で メモリが足りない。
  - Mitigation: 最大 10 分。16kHz の Float で約 38MB。低い端末でも動くか実機で確かめる。
- **Risk**: `allowBackup="true"` のため、保存した工工四が端末のバックアップ（Google ドライブ）に入る。
  - Mitigation: [済] バックアップ規則（`res/xml/data_extraction_rules.xml`・`backup_rules.xml`）で、引き継ぐのを scores/ の工工四と音の一覧だけに限定した。音声は入らない。Google のバックアップは Play の「データ収集」には数えない。
- **Risk**: ストアの審査で「他人の曲を写すアプリ」と見られる。
  - Mitigation: ダウンロード機能は無く、聞き取りだけ（Chord ai など前例あり）。説明文にブランド名を出さない。手元の練習用の道具として説明する。
- **Risk**: クローズドテストの 12 人が集まらない。
  - Mitigation: 三線教室や仲間に早めに声をかける。だめなら個人利用（ADR-007）。
- **Risk**: 署名鍵をなくす。
  - Mitigation: Play App Signing を使い、アップロード鍵は2か所に控える。Git には入れない（.gitignore で確認）。

## Success Criteria

- [x] マイクで聞き取って、工工四の下書きができる
- [x] 音声ファイルから下書きができる
- [x] 編集・保存・PDF 共有ができる
- [x] 音声を保存も送信もしない（INTERNET 権限なし）
- [x] :core の単体テストが通る
- [ ] 文字の表と調弦が、持ち主の教本と一致している
- [ ] 正解つきの3曲で、ファイル入力の文字の一致率が平均 70% 以上（目安。Phase 3 で見直す）
- [ ] 同じ3曲を聞き取りモードで試し、一致率が分かっている
- [ ] 機内モードで全機能が動く
- [ ] プライバシーポリシーを公開し、Data safety を申告した
- [ ] クローズドテスト（12人・14日）を終えた
- [ ] Google Play で公開した（または、個人利用にとどめると決めた）

## ADR

### ADR-001: 動画サイトは使わず、マイクの「聞き取りモード」にする

**Context**: 曲は動画サイトで聞くことが多い。しかし YouTube の利用規約はダウンロードを禁じている。YouTube API の開発者ポリシーも、音声を分ける・取り出すこと（III.I.7）と、コピーを保存すること（III.E.1）を禁じている。

**Decision**: 動画サイトからのダウンロードも、動画サイトの API も使わない。曲はユーザーがどこかで再生し、アプリはスマホのマイクで聞き取る。端末にある音声ファイルは、システムのファイル選択画面から読み込める。

**Consequences — Positive**
- 規約違反の心配がない。Google Play にも前例がある（Chord ai はマイクでどんな曲でも聞き取る）。
- どの再生機器・どのサービスの曲にも使える。

**Negative**
- 部屋の雑音や響きで、ファイル入力より精度が落ちる。
- 曲の長さだけ実際に流す時間がかかる。

**Alternatives Considered**
- **動画サイトからダウンロード**：規約違反。不採用。
- **YouTube API**：音声の取り出しと保存がポリシーで禁止。不採用。
- **画面の音を内部で録音（AudioPlaybackCapture）**：他アプリが許可しないと録れず、MediaProjection の確認も要る。不採用。

**Status**: Accepted

### ADR-002: 音声はメモリだけ。保存するのは工工四と音の一覧

**Context**: マイクの音は個人情報になりうる。保存・送信するとプライバシーポリシーと Data safety の負担が大きい。
一方、調弦やテンポを変えたときに、聞き取り直しはしたくない。

**Decision**: 音声はメモリの中だけで扱い、端末の中で解析したら捨てる。保存するのは工工四と、検出した音の一覧（開始・終了・MIDI・確からしさ）だけ。アプリ専用の場所（`filesDir/scores/`）に JSON で置く。

**Consequences — Positive**
- Data safety で「収集なし」と言える。
- 音の一覧から並べ直しができる。

**Negative**
- 元の音を聞き返して確かめることはできない（確認は TonePlayer の単純な音で行う）。
- 解析方法を大きく変えても、昔の曲は聞き取り直しが要る。

**Alternatives Considered**
- **音声も保存**：聞き返せるが、プライバシーと容量の負担が大きい。不採用。

**Status**: Accepted

### ADR-003: Kotlin + Compose、解析は純 Kotlin の :core に分ける

**Context**: 解析の中身は何度も直す。Android の端末やエミュレータなしで、速くテストしたい。

**Decision**: Kotlin と Jetpack Compose を使う。音楽の処理はすべて `:core`（Android に依存しない JVM モジュール）に置き、単体テストする。`:app` はマイク・ファイル・画面・保存・PDF だけを受け持つ。

**Consequences — Positive**
- 解析のテストが PC で数秒で回る。
- Basic Pitch など別の検出方法に替えても、`DetectedNote` から先はそのまま使える。

**Negative**
- モジュールが2つになり、ビルド設定が少し増える。

**Alternatives Considered**
- **1モジュール**：簡単だが、テストに Android が絡む。不採用。
- **C++（NDK）で解析**：速いが、趣味の開発には重い。不採用。

**Status**: Accepted

### ADR-004: Activity は1つ、画面の切り替えは ViewModel の状態だけ

**Context**: 画面は4つ（ホーム・聞き取り・編集・説明）だけ。

**Decision**: Navigation ライブラリは使わない。`AppViewModel` の `UiState.screen`（`Screen` の sealed interface）を変えて画面を切り替える。戻るボタンも ViewModel の `back()` で扱う。

**Consequences — Positive**
- 依存が少なく、流れが追いやすい。

**Negative**
- 画面が増えたら、ViewModel が大きくなる。そのときは見直す。

**Alternatives Considered**
- **Navigation Compose**：画面が少ないので今は不要。

**Status**: Accepted

### ADR-005: 解析方法は YIN（単音）＋規則による推定

**Context**: スマホの中で、ネットなしで、軽く動かしたい。三線は基本的に1音ずつ鳴る。

**Decision**: - 高さ：YIN、16kHz、窓 1024、ホップ 160。
- 区切り：音量の立ち上がりか、高さの変化。
- 合とずれ：円周平均＋調弦の表との当てはまりを MIDI 40〜63 で総当たり。
- テンポ：格子への当てはまり。100 BPM 付近を少し優先。
- 並べ方：1マス＝1拍、1マス最大2音（8分音符）。4拍ごとに太線。

**Consequences — Positive**
- 外部ライブラリもモデルもいらない。アプリが小さい。
- 動きが読めて、直しやすい。

**Negative**
- 和音や、歌・伴奏が重なると弱い。16分音符や3連符は表せない。

**Alternatives Considered**
- **Basic Pitch（TFLite）**：重なった音に強いが重い。ADR-008 で保留。
- **音源分離（Demucs）**：スマホには重すぎる。対象外。

**Status**: Accepted

### ADR-006: 権限は RECORD_AUDIO だけ。ストアにブランド名を出さない

**Context**: 権限が多いほど審査と説明の負担が増える。他社のブランド名を説明文に使うと、知的財産のポリシーに触れるおそれがある。

**Decision**: 権限は RECORD_AUDIO だけ。INTERNET は付けない。ファイルはシステムのファイル選択画面で読むので、ストレージ権限も要らない。targetSdk 36、minSdk 26。ストアの説明文や画像に YouTube などのブランド名を出さない。

**Consequences — Positive**
- 「ネットにつながない」と言える。審査とプライバシーの説明が簡単。

**Negative**
- クラッシュ報告や解析ツール（ネットを使うもの）は入れられない。不具合はテスターからの報告に頼る。

**Alternatives Considered**
- **クラッシュ報告サービスを入れる**：INTERNET が要り、Data safety も変わる。不採用。

**Status**: Accepted

### ADR-007: Google Play が無理なら個人利用にとどめる

**Context**: 新しい個人開発者アカウントは、クローズドテスト（12人・14日）が必要。審査で止められる可能性もある。

**Decision**: Google Play での公開を目指す。テスターが集まらない、または審査が通らないときは、自分の端末に直接入れて個人利用にとどめる。

**Consequences — Positive**
- 公開できなくても、アプリ自体は役に立つ。

**Negative**
- 個人利用だと、ほかの三線仲間に配りにくい。

**Alternatives Considered**
- **他のストアで配る**：今は考えない。

**Status**: Accepted

### ADR-008: Basic Pitch は「将来の候補」として保留

**Context**: Spotify の Basic Pitch（Apache-2.0）は、重なった音にも強い音符検出モデル。TFLite で動かせる。

**Decision**: 今は入れない。Phase 3 の正解つき3曲で YIN と比べ、はっきり良いときだけ Phase 5 で入れる。入れるときも、`DetectedNote` の一覧を作る部分だけを差し替える。音源分離（Demucs など）は、スマホには重すぎるので対象外。

**Consequences — Positive**
- 今のアプリを小さく、単純に保てる。
- 入れる判断を、数字で決められる。

**Negative**
- 歌や伴奏の多い曲での精度は、当面は低いまま。

**Alternatives Considered**
- **最初から Basic Pitch**：比べる正解データがまだ無く、効果が分からない。不採用。

**Status**: Proposed

日付：2026-12-15
