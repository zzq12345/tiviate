# Xivimate

基於 [Amitk2108/tiviate](https://github.com/Amitk2108/tiviate) 二次開發的 IPTV 播放器（M3U / Xtream / Stalker / Tvheadend），電視遙控優先，簡體＋繁體中文全菜單。開發者：無名。

## 三個分支用途

| 分支 | 用途 | 適合裝置 |
|---|---|---|
| `main` | 完整版：即時翻譯（本地語音辨識＋ML Kit 本地離線翻譯，模型約 30MB 首次下載，之後離線；失敗切自定義大模型）、全局原生解碼（DIYP 模式）、AVS2/AVS3 三路線自檢與全芯片自動適應 | 能連 Google 模型服務的手機、電視、盒子 |
| `xivimate-cn-box` | 國內盒子版：即時翻譯改 OPUS-MT 開源模型（約 238MB），不靠 Google，下載或手動放 `Download/Xivimate/models/opus-mt-en-zh/`；其餘功能同 main | 沒谷歌服務、下不了 ML Kit 模型的國內盒子（如斐訊 N1） |
| `xivimate-no-live-translation` | 無翻譯版：沒有即時翻譯菜單與語音辨識，其餘播放、EPG、全局原生解碼、AVS2/AVS3 原生路線同完整版；含手機／電視／機頂盒三種產出 | 不需要翻譯、想要最輕量的裝置 |

三個分支的電視版包名同為 `app.xivimate.custom.tv`、同一固定簽名，互相覆蓋安裝保留播放清單與設定；只裝自己 GitHub Actions 編譯的 APK。

## 建置

- `main`：Run workflow `build-tiviatev4.yml`，產出手機／電視 32/64 位 APK。
- `xivimate-cn-box`：Run workflow `build-tiviate-cn-box.yml`（在該分支 `.github/workflows/`），產出 `xivimate-cn-box-{abi}.apk`＋手機版。
- `xivimate-no-live-translation`：Run 無翻譯 workflow，產出手機／電視／機頂盒 32/64 位 APK。

N1 / E900V22C 裝 armeabi-v7a，TCL / 雷鳥等電視裝 arm64-v8a。

## 說明

- 解碼硬解優先；AVS2/AVS3 走盒子硬解或系統播放器原生路線，無軟解。
- 每次推送的逐檔更新說明見 `CHANGELOG.md` 自訂區段。
- 上游同步保留自訂，不使用 Sync fork。
