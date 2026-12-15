# 工工四メーカー（sanshin-kunkunshi）

流れている三線の曲をスマホで聞き取り、工工四（くんくんしー）の下書きを作る Android アプリです。
下書きは画面で1マスずつ直せて、PDF にして印刷・共有できます。

- 聞き取った音は端末の中だけで解析し、保存も送信もしません。
- 動画サイトからのダウンロードや、動画サイトの API は使いません。

詳しくは [docs/DESIGN.md](docs/DESIGN.md)（設計）と [docs/DEVLOG.md](docs/DEVLOG.md)（作った記録）を見てください。

## 開発のしかた

- テスト: `./gradlew :core:test`
- ビルド: `./gradlew :app:assembleDebug`（APK は `app/build/outputs/apk/debug/`）
- このリポジトリには ECC（Everything Claude Code）のエージェントとスキルを取り込んでいます（[.claude/ECC.md](.claude/ECC.md)）。
- プライバシーポリシー: [docs/PRIVACY.md](docs/PRIVACY.md)
