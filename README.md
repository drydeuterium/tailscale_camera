# Tailscale Camera

Androidスマホのカメラ映像を、Tailscaleの端末IP経由で見られる簡易MJPEG配信アプリです。

## 使い方

1. スマホにTailscaleを入れてログインします。
2. このプロジェクトをAndroid Studioで開きます。
3. スマホを接続してアプリを実行します。
4. アプリでカメラ権限を許可します。
5. 同じTailnet内のPCや別端末から、アプリ画面に表示される `http://100.x.y.z:8080/` を開きます。

## 仕様

- 配信形式: MJPEG over HTTP
- 待受ポート: `8080`
- 視聴ページ: `/`
- 映像ストリーム: `/stream.mjpg`
- 配信解像度の希望値: `640x480`
- 配信フレームレート: 約8fps
- 背面レンズ: アプリ内の「背面レンズ」ボタンで背面カメラIDを切替。通常リストに出ない隠しIDもCamera2で直接試します。
- 配信の向き: アプリ内の「向き」ボタンで `縦` / `右横` / `逆さ` / `左横` を手動切替

## 注意

- このアプリは画面を開いている間の簡易配信用です。バックグラウンドで長時間配信したい場合は、Foreground Service化が必要です。
- TailscaleのMagicDNSを使っている場合でも、アプリ画面の `100.x.y.z` のURLが一番確実です。
- Tailnet外へ公開する設計ではありません。Tailscale ACLで接続できる端末を絞る運用を推奨します。

## 参考にした公式情報

- Android Gradle Plugin: https://developer.android.com/build/releases/gradle-plugin
