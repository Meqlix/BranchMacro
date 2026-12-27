# SuperHyperUltraUltimateParfectMacro

スマートフォンの画面操作を手順として登録し、まとめて再生するマクロツールです。タップやスワイプに加えて、画面上の画像が一致するかどうかに応じて実行する操作を切り替えられます。

## 対応環境

| 配布ファイル | 利用方法 |
| --- | --- |
| Android（APK） | Android端末に直接インストールして使用。PC不要。 |
| Windows（EXE） | [iPhoneMirror](https://github.com/RayrenSX/iPhoneMirror)で接続したiPhone、またはADBで接続したAndroid端末をPCから操作。 |

Windows版はiPhoneにインストールするアプリではありません。PC側で動作し、接続された端末の画面・入力を扱います。

## 主な機能

- タップ、連打、長押し、スワイプの登録と再生
- 画像条件の一致・不一致による任意の操作への分岐
- 一致した画像の中心座標をタップ
- 座標取得、条件画像の切り抜き、操作ごとの名前付け
- スクリプトの保存・読み込み、ログ表示、更新確認
- Android版のフローティング操作バー、Windows版の端末画面プレビュー

## ダウンロード

[Releases](https://github.com/Meqlix/SuperHyperUltraUltimateParfectMacro/releases) から利用環境に合ったファイルを選択してください。

- Android単体：`SuperHyperUltraUltimateParfectMacro.apk`
- PCから接続端末を操作：`SuperHyperUltraUltimateParfectMacro.exe`（Windows x64）

## 基本の使い方

### Android端末単体

1. APKをインストールし、アプリのユーザー補助設定から操作サービスを有効にします。
2. 画像条件を使う場合、端末のOSに応じて画面取得の許可を設定します。
3. オーバーレイ表示から座標や条件画像を取得し、操作を追加します。
4. 操作の順序や分岐を設定して再生します。

### PCからiPhoneを操作

1. Windowsで[iPhoneMirror](https://github.com/RayrenSX/iPhoneMirror)を起動し、iPhoneを接続します。
2. [iPhoneMirror](https://github.com/RayrenSX/iPhoneMirror)でミラーリングと逆制御を開始します。
3. 本アプリの「APIキー」から[iPhoneMirror](https://github.com/RayrenSX/iPhoneMirror)の開発者ツールで取得したキーを設定します（保存済みキーを使用することもできます）。
4. 端末を更新してiPhoneを選択し、画面プレビューから座標・画像を指定してマクロを作成します。

### PCからAndroidを操作

Android SDK Platform-Tools（ADB）を用意し、Android端末のUSBデバッグを有効にして接続します。本アプリで端末を更新し、接続したAndroidを選択してください。

操作方法の詳細はアプリ内の「使い方」から確認できます。
