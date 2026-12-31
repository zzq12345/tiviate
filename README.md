# Xivimate

基於 [Amitk2108/tiviate](https://github.com/Amitk2108/tiviate) 二次開發的 IPTV 播放器（M3U / Xtream / Stalker / Tvheadend），電視遙控優先，簡體＋繁體中文全菜單。開發者：無名。

## 四個分支用途（2026-12-30）

| 分支 | 用途 | 產出 | 適合裝置 |
|---|---|---|---|
| `main` | 完整版：即時翻譯（本地語音辨識＋ML Kit 本地離線翻譯，模型約 30MB 首次下載，之後離線；失敗切自定義大模型）、全局原生解碼（DIYP 模式，電視預設開）、AVS2/AVS3 三路線自檢與全芯片自動適應、鄰台解析預熱 | 手機／電視 | 能連 Google 模型服務的手機、電視 |
| `xivimate-cn-box` | 國內盒子版：即時翻譯改 OPUS-MT 開源模型（約 238MB），不靠 Google，下載或手動放 `Download/Xivimate/models/opus-mt-en-zh/`；其餘功能同 main | 手機／電視 | 沒谷歌服務、下不了 ML Kit 模型的國內盒子（如斐訊 N1） |
| `xivimate-export-box` | 外貿盒子版：同 main 的谷歌語音（sherpa 辨識＋ML Kit 翻譯），多機頂盒產出；電視全局原生預設開、盒子公共庫優先 | 手機／電視／機頂盒 | 外貿盒子、能連 Google 的裝置 |
| `xivimate-no-live-translation` | 無翻譯版：沒有即時翻譯菜單與語音辨識，其餘播放、EPG、AVS2/AVS3 原生路線同完整版；電視全局原生預設開、盒子公共庫優先 | 手機／電視／機頂盒 | 不需要翻譯、想要最輕量的裝置 |

舊拆分分支 `xivimate-cn-tv` 已廢棄待刪，不要再用。

電視版包名同為 `app.xivimate.custom.tv`、同一固定簽名，main／cn-box／export 電視版互相覆蓋安裝保留播放清單與設定；機頂盒版包名 `app.xivimate.custom.box`，首次安裝需重新加播放清單。只裝自己 GitHub Actions 編譯的 APK。

## 建置與安裝

| 分支 | workflow | 產出檔名 |
|---|---|---|
| `main` | `build-tiviatev4.yml` | 手機／電視 32/64 位 APK |
| `xivimate-cn-box` | `build-tiviate-cn-box.yml`（該分支 `.github/workflows/`） | `xivimate-cn-box-{abi}.apk`＋手機版 |
| `xivimate-export-box` | `build-tiviate-export-box.yml`（該分支 `.github/workflows/`） | `xivimate-export-{phone,tv,box}-{abi}.apk` |
| `xivimate-no-live-translation` | `build-tiviate-no-translation.yml`（該分支 `.github/workflows/`） | `xivimate-{phone,tv,box}-{abi}.apk` |

N1 / E900V22C 裝 armeabi-v7a，TCL / 雷鳥等電視裝 arm64-v8a；手機裝 phone 對應位數。

## 近期功能

- **鄰台解析預熱**（四分支）：播放穩定後預熱上下各 2 台的 PHP／解析型地址（跟隨跳轉、不下載內容），換台直接用已解析地址；設定→播放→直播與回看「鄰台解析預熱」可關，預設開。直連 m3u8/mpd 不預熱，MPD/DRM 不碰。
- **語言包下載**：sherpa 語音辨識語言包下載加 20 秒無數據看門狗，GitHub 直連失敗自動切鏡像源，進度顯示真實百分比/MB，失敗顯示原因；也可手動把語言包放 `Download/Xivimate/models/<modelId>.tar.bz2` 離線導入。OPUS 模型同樣有鏡像 fallback 與手動路徑。
- **即時翻譯**：本地離線翻譯為預設後端（main/export ML Kit、cn-box OPUS-MT），免費雲端後端已移除，失敗切自定義大模型；底部菜單與設定「即時翻譯」同一主開關同步，關閉立即清字幕；字幕三模式（僅原文／僅譯文只出真譯文否則空白／雙語原文上譯文下）；碎片合併成句、重複句快取。
- **全局原生解碼（DIYP 模式）**：設定→播放→解碼，電視版預設開、機頂盒版預設關、手機隱藏；開時合格直播直交系統播放器走固件私有庫，失敗靜默換 Media3 公共庫。MPD/DRM/回看/點播不走原生。
- **EPG**：頻道列表一出來整類預載當前/下一節目與未來 24 小時節目表，啟動自動加載 M3U 與 EPG（可分開關），每清單可選自動／無／手動 EPG 來源，掃碼添加節目指南連結。
- **頻道面板**：三欄比例 610/680/650，右欄大預覽＋台名與 EPG；焦點停台自動預覽。
- **遙控導航**：→ 進子級、←/返回退一級落回上次行、↑↓ 同級移動，菜單逐級隱藏，焦點到哪加亮。

## MPD（DASH）如何解碼

四個分支對 MPD 的處理一致，不因翻譯或全局原生開關而不同：

- MPD 永遠走 Media3（ExoPlayer）公共庫解碼，**不走系統播放器原生路線**；全局原生解碼（DIYP 模式）與 AVS2 強制系統播放器兩個開關對 MPD 都不生效，MPD 閘門不動。
- 視頻硬解優先（晶片解碼器排最前、軟解兜底）；MPD 不開 tunneling，避免多音軌與 DRM 路徑出問題。
- 帶 DRM 的 MPD（Widevine）每次開播與按 Try again 都從 stage 0 開始，失敗才逐級重試（全新 player → 單 session → Widevine L3），不記住上次階段、不直接跳 L3（N1 實測直接 L3 會看不了）。
- MPD 內若是 AVS 編碼，靠 Media3 公共庫＋晶片硬解識別；系統播放器私有庫路線不參與 MPD。

## AVS2 / AVS3 如何解碼

四個分支的 AVS2/AVS3 路線一致（差別只在翻譯與產出），全部硬解優先、無軟解：

- 識別：TS stream_type（AVS+ 0x42、AVS2 0xD2、AVS3 0xD4）＋ PMT registration 描述符（AVSV/CAVS/AVS2/AVS3）判定編碼，序列頭按 AVS2/AVS3 各自位布局解析寬高幀率。
- 電視版：AVS2/AVS3 優先交系統播放器（MediaPlayer）走固件私有庫原生解碼——TCL/MStar、MT9653 等固件常不向第三方註冊 AVS2 解碼器、或註冊了進 HAL 會崩，這條路才出畫；識別後學習該頻道，下次直達原生。全局原生（DIYP 模式）開時所有合格直播直交系統播放器、不先識別。
- 機頂盒版（export／無翻譯的 box）：先走 Media3 公共庫＋晶片硬解（掃描註冊的廠商解碼器，不寫死型號），不行才切系統播放器原生兜底。
- MStar/MTK 元件（OMX.MS.*、c2.mtk.* 等）永不開 MediaCodec，避免 HAL 崩 mediaserver；命名 AVS2 解碼器第二級兜底開關預設關，系統播放器失敗後才試、SERVER_DIED 絕不進。
- 局域網組播：原始 rtp/udp 組播優先直投固件，rtp2http 單播可還原原始組播；失敗靜默換路徑不彈錯誤卡。
- AVS2/AVS3 無軟解（已取消 davs2/uavs3d 編譯），裝置固件不開放硬解就出不了畫；AVS+ 有社區補丁 FFmpeg 軟解兜底，DRA 音軌有 libdra 軟解。
- MPD 內的 AVS 不走原生路線，見上一節。

## 說明

- 解碼硬解優先；AVS2/AVS3 走盒子硬解或系統播放器原生路線，無軟解。
- 每次推送的逐檔更新說明見 `CHANGELOG.md` 自訂區段。
- 上游同步保留自訂，不使用 Sync fork。
- 待實測：鄰台預熱換台速度、語言包鏡像下載、cn-box OPUS 一鍵檢測與 N1 運行、export-box 首次建置裝機、字幕僅譯文模式；未實測前不保證可用。
