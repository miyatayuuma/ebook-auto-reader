# Ebook Auto Turn 製品仕様

## 製品の役割

DMMブックス Google Play版（PublusReaderActivity）で、TalkBackの読み上げ終了に合わせて自動ページ送りを行うAndroidアプリ。本文の読み上げはTalkBackとシステムTTSに委ねる。主対象はPixel 9 / Android 17、縦書き日本語書籍。

初回のみユーザー補助サービスと必要な送り方向を設定する。以降はTalkBack ONで開始、OFFで終了する。画面点灯を維持し、DMM本文以外、ロック、通知欄、検出した操作メニューではページ操作を停止する。本文画面に戻れば自動再開する。手動操作で恒久的に解除しない。

## 実装

| 項目 | 方式 |
|---|---|
| 合成・再生監視 | システム既定TTSの isSpeaking() とアクセシビリティ音声再生状態 |
| 状態確認間隔 | 50 ms、読書中のみ、バックグラウンドスレッド |
| 読了判定 | TTS busy とアクセシビリティ再生の重複を観測後、両方がidleになった時点で速やかに送る |
| 読了後固定待機 | 0 ms |
| 無発話送り | 両状態がidleのまま2500 msで送る。連続する無発話ページも通過 |
| ページ送り | 同時2本指、250 ms、幅56%、縦位置43%・57%、既定は右向き |
| 点灯 | セッション内の画面WakeLock、離脱時に解放 |

状態取得不能を検出した場合は判定をリセットする。ジェスチャー終了後、手動タッチ終了後、本文画面復帰後に新しい計測を開始する。送信拒否・キャンセル・タイムアウト時は再計測し、少なくとも1秒の再試行間隔を設ける。対象ウィンドウを送り直前に再確認する。

## 制約

TTS状態はエンジン全体の合成・再生処理を示す代理指標で、発話単位の終了や要求元・正常終了・中断は識別できない。連続する発話にidle境界がなければ後続発話も待つ。外部発話割り込みや2500 msを超える発話開始遅延による誤判定、TTS接続先の不一致、音声属性による検出漏れは起こり得る。getLanguageによる接続確認も完全な生存確認ではない。ジェスチャーの完了は実際のページ移動を保証せず、巻末・手動操作の完全検知は行わない。巻末での送りはTalkBack OFFで止める。初回にサービスを本文表示中に有効化した場合、本文の再表示が必要なことがある。

OCR、画像取得・解析、本文保存・独自TTS、通知、クイック設定、独立操作UI、読書位置管理、ネットワーク通信は実装しない。公式APIとOS・サービスが許す本人の利用に限る。

## 確認

p2.7-lite-5のPixel 9での通常利用はユーザーから正常動作の報告あり。1.0.0はこの仕様と設定値を保持した整理版。実機受入では初回発話、連続本文、無発話ページ、手動前後送り、メニュー・通知欄、TalkBack OFFを確認する。個別ケースの実機結果をCI成功から推定しない。

公開API根拠: [TextToSpeech](https://developer.android.com/reference/android/speech/tts/TextToSpeech)、[AOSP TextToSpeechService](https://android.googlesource.com/platform/frameworks/base/+/HEAD/core/java/android/speech/tts/TextToSpeechService.java)、[AOSP TextToSpeech](https://android.googlesource.com/platform/frameworks/base/+/HEAD/core/java/android/speech/tts/TextToSpeech.java)。
