# Ebook Auto Reader — Ebook Auto Turn

AndroidのTalkBackにDMMブックスの自動ページ送りを付加する、軽量な個人向けアプリです。本文の読み上げはTalkBackと端末のTTSエンジンに任せます。OCR、独自の読み上げ、読書位置管理、動作通知はありません。

## 利用方法

1. [GitHub Actions](https://github.com/miyatayuuma/ebook-auto-reader/actions) の Ebook Auto Turn ビルドからAPKを取得し、Android端末にインストールします。
2. Androidのユーザー補助設定から Ebook Auto Turn を有効にします（初回のみ）。同じ初回設定画面からサイレントモードへのアクセスを許可します。
3. DMMブックスの本文を開き、TalkBackをONにすると自動ページ送りが始まります。OFFで終了します。TalkBackのON/OFFに連動して読書用サイレントも切り替わります（Android 15以降、権限許可済みの場合）。

音声や速度はTalkBackとシステムTTS側で設定してください。主対象はPixel 9・Android 17・DMMブックス Google Play版です。

## ビルド

JDK 17、Android SDK 35、Gradle 8.11.1:

```sh
gradle -p android :app:testDebugUnitTest :app:assembleDebug
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

CIはデバッグ署名を使用するため、署名の異なるAPKを更新する場合には再インストールが必要です。

## 仕様

[製品仕様](docs/product-spec.md)。現行製品のソースは `android/` のみです。以前の研究・開発資産はGit履歴に保存されています。購入済み書籍の内容は取得・保存・送信しません。OSとサービスが許す範囲で本人の正規利用を対象とします。
