# Xivimate

**Xivimate 是 [Tiviate](https://github.com/Amitk2108/tiviate)（作者 Amit Kumar，GPL-3.0）的自訂 fork**，為電視盒（斐訊 N1／Android 7、E900V22C 等低端盒）與中文使用者客製：電視版界面重做、簡繁中文、硬解優先與 AVS／DRA／AV3A／FLV／DASH 解碼補強。版本號跟隨上游（目前同步至 **0.9.28**），上游新版會同步進來並保留自訂功能。

> **只是播放器。** 本專案不提供、不販售、不儲存任何頻道、播放清單或訂閱；頻道與節目表都來自你自己添加的播放清單（M3U／Xtream Codes／Stalker／Tvheadend／本地檔案）。

## 下載與安裝（三種 × 32／64 位，共 6 種 APK）

每次建置產出手機／電視／機頂盒 × 32／64 位共 6 個 APK（GitHub Actions artifact `xivimate-apks`）。三種 app 名稱與包名分開、可互相共存：

| 檔案 | app 名稱／包名 | 用途 |
|---|---|---|
| `xivimate-phone-armeabi-v7a.apk` | Xivimate手機／`app.xivimate.custom.phone` | 手機 32 位；**不需要 AVS2**（不宣告、不走系統播放器兜底） |
| `xivimate-phone-arm64-v8a.apk` | Xivimate手機／`app.xivimate.custom.phone` | 手機 64 位；不需要 AVS2 |
| `xivimate-tv-armeabi-v7a.apk` | Xivimate電視／`app.xivimate.custom.tv` | 電視 32 位；AVS2 **先調固件私有庫**（系統播放器原生解碼），不行再靜默換 Media3 公共庫 |
| `xivimate-tv-arm64-v8a.apk` | Xivimate電視／`app.xivimate.custom.tv` | 電視 64 位（TCL 用這個）；AVS2 先私有庫原生解碼 |
| `xivimate-box-armeabi-v7a.apk` | Xivimate機頂盒／`app.xivimate.custom.box` | 機頂盒 32 位（**斐訊 N1／E900V22C 用這個**）；AVS2 **先調 Media3 公共庫＋晶片原生硬解**，不行再靜默換系統播放器 |
| `xivimate-box-arm64-v8a.apk` | Xivimate機頂盒／`app.xivimate.custom.box` | 機頂盒 64 位；AVS2 先公共庫原生硬解 |

- 三種包名互不相同，可與原版 Tiviate 及彼此共存；新包名是全新 app，播放清單與設定不會自動帶過（可用備份還原或重新添加）。機頂盒版界面與電視版相同，差別只在 AVS2 路線與預設（「換台優先系統播放器」機頂盒版預設關、電視版預設開，可在設定→播放→解碼改）。
- 固定簽名：之後可直接覆蓋安裝保留設定；第一次裝固定簽名版若舊版是隨機簽名，需先備份並解除安裝舊版一次。只安裝自己建置的 APK。
- 最低 Android 7.0（minSdk 24）。電視版以標準 Android TV 320dpi（1080p ≈ 960×540dp）為尺寸基準，48–100 寸按比例顯示。

## 自訂功能（與上游的差異）

**只改電視版**；手機版維持上游原樣（例外：簡繁中文、解碼入口）。

### 電視版界面
- 深藍底＋金色焦點配色、深藍電視圖標；啟動頁中央圖標＋「添加播放清單／設定」左右膠囊按鈕，添加子菜單含 M3U／Xtream／Stalker／Tvheadend／本地文件。
- 設定一級十項（General／Playlists／EPG／Appearance／Playback／Recording／Remote control／Parental controls／Other／About），焦點逐級隱藏：左鍵＝返回並回到上次操作位置，右鍵進下一級落最頂，所有菜單上下可移動、遙控到哪加亮；設置總寬約畫面 50%，按同級最長標籤定寬，字體整體 1.5 倍（預設「大」），一級＞二級＞三級。
- 語言在 **設定 → 外觀**（外觀與頻道之間）；時鐘在 **設定 → 外觀 → 時間設置**（顯示／大小／12-24h／背景／日期／影片上顯示）。
- **簡體＋繁體中文**全菜單（語言選「繁體中文」），含說明文字。
- 全屏遙控：↑↓ 換台、←→ 音量；短按 OK 出信息框＋底部單行菜單（可縮放、放不下整排等比縮小、標籤不截斷），長按 OK／菜單鍵出全部功能；底部按鈕可見／隱藏／排序（設定 → 外觀 → 信息欄「按鈕隱藏開關」），預設可見頻道列表／視頻軌道／聲道（顯示選中音軌如 `AAA · AAC`）／字幕／設置／清空頻道／節目指南；開啟的項目自動加到底部。
- 頻道面板三列 **20／30／50**（分組或頻道／節目表或頻道／大預覽窗），焦點停台約 0.6 秒自動預覽；指南多列 EPG 網格，選台按確定進此頻道界面（預覽約畫面寬 44%，短按確定一律全屏直播，未來節目提醒／錄影在長按 OK）；分組「顯示全部頻道／收藏／最近觀看」電視版預設關閉。
- 低端盒優化：關動畫、背景工作低優先級、圖片降採樣、遙控重複加速；設定頁閃爍與捲軸條問題已修。

### 播放清單與 EPG
- M3U 添加時 EPG 地址緊跟節目源地址；節目源與 EPG 啟動自動加載是兩個獨立開關（電視版預設開、啟動立即背景加載，不等播放）；EPG 6 線程下載、串行低優先級解析、增量加載，節目批次寫入 16000 一批。頻道列表／指南一打開就整類預載 EPG（900 頻道一批查詢），遙控移到哪個都直接顯示、不再逐台加載。
- EPG 來源全部列出可任意刪除，同 URL 只下載一次；每清單「本播放清單的 EPG」可選自動（標籤「自動 · 來源名」）／無 EPG／手動選任意來源（行顯示「手動 · 來源名」及地址，選已關閉來源自動啟用並刷新）。
- 「立即更新節目指南」更新全部播放清單列出的全部啟用來源並常駐顯示結果，更新後依自動／手動選擇重新配對；M3U「立即更新」只更新節目源、不更新 EPG。
- 新增節目指南連結可用手機掃碼（設定 → EPG → 新增節目指南連結 → 用手機新增，全屏單一 QR，傳送成功自動關閉）。
- EPG 更新間隔電視版 1／2 小時可選；自動畫質優先最高。

### 解碼（所有設備硬解優先）
- 先原生系統硬解（掃描已註冊解碼器、不寫死廠商名），再 Media3 ExoPlayer（1.11.2）調硬件；設定 → 播放解碼 6 種單選，預設原生硬解；解碼器按名選（硬解排前）。
- **AVS+／AVS2／AVS3**：TS 識別 stream_type（0x42／0xD2／0xD4）＋ PMT registration 描述符（AVSV／CAVS／AVS2／AVS3）與 AVS2 video 描述符（tag 0x40，私有 stream_type 時）輸出正確 MIME，CBR 填充 extension 不餵解碼器，硬解優先；TCL／MStar 等電視韌體未註冊 AVS MIME 時，改以解碼器組件名或電視廠商通用視頻解碼器的已註冊類型路由到同一晶片解碼器（HTTP 轉換的 TS 與原生 RTP 同走硬解；3840×2160 AVS2／AVS3 在電視上走 tunneling 顯示平面路徑，與電視原生播放器一致，1080 AVS 不 tunneling）；AVS+ 另有 FFmpeg 社區補丁軟解兜底；AVS2／AVS3 無軟解，Media3 硬解黑屏／失敗／韌體未向第三方註冊解碼器時，最後改走系統原生播放器（Android MediaPlayer，與電視原生播放器的「原生」同一條系統路徑）兜底，成功後該頻道本輪直達原生路徑（DASH／DRM／回看不走此路，音軌／字幕選擇在原生路徑不可用）。硬解 open 失敗或黑屏自動切軟解（花屏／綠屏有幀不觸發）。
- **DRA 音軌**（DRA1 描述符、`audio/vnd.dra`，硬解優先、libdra 軟解兜底）、**AV3A**（TS 0xD5 識別＋硬解優先，無軟解本體、無硬解不出聲）、**HDR Vivid** 透傳、Dolby Vision profile 策略／HDR10+ SEI／Atmos 等標籤（透傳，不做 DV→HDR10+ 轉換與 P7 FEL）。
- **FLV**：鳳凰秀 FLV 已實測可播（UA 去 ExoPlayerLib 標記重試、首幀時間歸零、`.php` 誤判 HLS 改 FLV 重試、https→http 跟隨）。
- **DASH／MPD**：清單容錯修復（裸 `&` 等）、恢復以前的建構方式；DASH 永不 tunneling；多音軌守衛（選中 4 聲道／AC-4／未知聲道時切支援的立體聲軌，Android 7 多音軌直接軟解音訊）——Now 新聞 4 音軌已實測正常；DRM 錯誤三級重試（全新 player → 單一 session → Widevine 強制 L3），N1 播 MPD 不再直接彈 DRM 卡。
- **香港地面波（1080i50）**：欄位亂序／掉幀時換其他硬解器，或該頻道自動開 tunneling 交晶片去隔行排序並記住；1080 線 48–62fps 直播主動 tunneling，低幀率偵測恢復；事件日誌寫明路線。
- Tvheadend 支援（HTTP API、分組標籤、XMLTV、串流；錄影 UI 未接）。

### 其他
- 上游 open issues 修復（HLS 無音訊、畫質版本合併、OpenAPI／MCP、60fps 幀率選擇、凍結等）與全面缺陷審計修復（焦點死路、EPG 配對、SQL 變量上限、菜單確保真執行等）。
- 「清空頻道」刪全部最近觀看歷史，不刪清單／收藏。
- 錄影存 `Download/Xivimate/`。

## 已知限制（誠實標明）
- AVS2／AVS3、AV3A 無軟解兜底；AVS2／AVS3 另有系統原生播放器兜底，但韌體若連原生路徑也未開放 AVS2，仍沒圖像。晶片支援 ≠ 能播，還要系統註冊解碼器或開放原生路徑，且播放器正確識別送入。
- 無 AI 畫質增強（超解析／降噪／銳化），只有硬解、HDR 透傳與去隔行。
- DV→HDR10+ 轉換、P7 FEL 因公開 Media3 無私有 API 不做；ASS 字幕為純文字渲染。
- 部分 MPD 在斐訊 N1（Android 7）上仍可能受盒子 DRM／解碼缺陷限制（安卓 12 設備正常）。

## 更新說明
Xivimate 自訂版的逐次更新記錄在 [CHANGELOG.md](CHANGELOG.md) 頂部的「Xivimate 自訂版更新說明」區段，與下方 Tiviate 官方版本更新分開。**以後每次推送都要在同一批檔案裡同步更新該區段**：最新在最上面，寫明日期、改了什麼、影響哪台裝置／哪個 APK、驗證狀態（已推送／已建置／已實機驗證），並逐檔列出哪個文件更新什麼內容（含新增文件與測試文件；只改說明的文件也要列）；回退或取消也要記錄並逐檔列明，不把已取消的功能寫成生效。簡短提交訊息不能代替更新說明。

## 建置
GitHub Actions workflow `build-tiviatev4.yml`（`assemblePhoneRelease assembleTvRelease assembleBoxRelease`，SDK 36，NDK 固定版，FFmpeg AVS+/DRA 在 Actions 編譯，Kotlin 快速閘門先編三種 flavor）產出上述 6 個 APK。本地建置需 JDK 17＋Android SDK；workflow 改版時需重新上傳覆蓋 `.github/workflows/build-tiviatev4.yml` 後再 Run。**不要按 Sync fork**（會沖掉自訂版），上游同步由維護者保留自訂合併。

## 授權與致謝
GPL-3.0，見 [LICENSE](LICENSE)；第三方元件見 [NOTICE](NOTICE)。上游 [Tiviate](https://github.com/Amitk2108/tiviate) 由 Amit Kumar 開發；本 fork 的界面為照截圖自寫對齊，未反編譯、未複製任何專有播放器的程式碼或素材，與 TiviMate 無關。FFmpeg AVS+ 為社區補丁（nilaoda），官方合併進正式版後將移除。
