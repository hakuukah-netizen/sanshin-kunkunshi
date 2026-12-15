# ECC（Everything Claude Code）について

このフォルダのエージェント・スキル・コマンドは [affaan-m/ECC](https://github.com/affaan-m/ECC) v2.2.3
（コミット a708b41、2026-12-14）から、このアプリに必要なものだけを取り込んだものです。MIT ライセンス（ECC-LICENSE）。

| 種類 | 取り込んだもの | このプロジェクトでの使いどころ |
| --- | --- | --- |
| agents | planner, architect | 詳細設計（docs/DESIGN.md） |
| agents | tdd-guide | テストを先に書いてから実装する |
| agents | kotlin-reviewer, code-reviewer, security-reviewer | 実装後のレビュー（マイク・権限・保存まわりは security-reviewer） |
| agents | kotlin-build-resolver | Gradle / Kotlin のビルドエラー対応 |
| skills | tdd-workflow, kotlin-testing, verification-loop | テストと検証の手順 |
| skills | android-clean-architecture, kotlin-coroutines-flows | Android の構成と非同期処理 |
| commands | plan, kotlin-review, kotlin-test, kotlin-build, code-review | 上の流れの入口 |

PC の Claude Code でこのリポジトリを開くと、これらがそのまま使えます。
どの作業でどれを使ったかは docs/DEVLOG.md に記録しています。
