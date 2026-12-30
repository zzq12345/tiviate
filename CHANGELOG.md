# Changelog

### 2026-12-30 回退 14:03 狀態（中國盒子 OPUS、手機＋電視 4 APK、1.6.0／83，未推送）

撤銷 14:03 後的 box flavor 與上游 1.6.1 同步，回到中國盒子 OPUS（不靠 Google、無 ML Kit、手動導入保留）、手機＋電視、versionName 1.6.0／versionCode 83。下方「同步上游 1.6.1」「中國版電視＋盒子（box flavor…）」兩條與上游 1.6.1 說明段為歷史記錄，已被本條取代、不在本版建置內。未編譯（本機無 Java）、未實機驗證、未推送；workflow 需重新上傳覆蓋 `xivimate-cn-box` 分支 `.github/workflows/` 後 Run，產出 `xivimate-cn-box-{phone,tv}-{armeabi-v7a,arm64-v8a}.apk` 共 4 個。逐檔：

- `app/build.gradle.kts`：versionCode 84→83、versionName 1.6.1→1.6.0；刪 box flavor（包名 `.box`、`Xivimate機頂盒`、AVS2_ROUTE public）與 KSP 串行清單的 Box 任務。phone AVS2_ROUTE `none`／tv `private` 保留（Logs 崩潰文本引用此欄位；電視全局原生預設開、手機關，與 14:03 行為相同），ONNX Runtime 依賴保留、無 ML Kit。
- `app/src/box/AndroidManifest.xml`：刪除（box flavor 專屬清單）。
- `app/src/main/java/app/tiviate/player/WholePictures.kt`、`data/db/DamageGuard.kt`：刪除（1.6.1 新增）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：撤 1.6.1 整幅畫面／fieldsTogether、凍結先換新硬解（newDecoderChannels）、JerkWatch 卡頓記錄、playedNote／pictureCounts、HLS 無 IDR 持久化與 noPictureInput 提前重試、EventLog.problem 改回 note；還原 1.6.1 合併遺失的 FLV `tv = true` 與 TS AVS 註解。保留 main 同步修復 `mpvListener` lazy（首屏不載 MpvPlayer 類）；另保留 export 對照版的 buildPlayer runCatching 兜底（調校版建置失敗落普通播放器，屬啟動修復，14:03 cn 版無此段，特此註明）。
- `app/src/main/java/app/tiviate/player/MpvPlayer.kt`：撤 1.6.1 非阻塞啟動＋字體快取（starting／START_WAIT_MS／fontConfigDir），回 1.6.0 同步 start；保留 main 同步修復 `supported()` 委派 SecondPlayerSupport。
- `app/src/main/java/app/tiviate/player/SecondPlayerChannels.kt`：保留 main 同步新增的 SecondPlayerSupport（只查 API 與 libmpv.so 檔案、不載 MpvPlayer 類），補 nativeLibraryDir 為 null 時的 runCatching 守衛（export 版 supported() 原有）。
- `app/src/main/java/app/tiviate/player/SubtitleClock.kt`、`player/Recovery.kt`：撤 wholePictures／joinFields 參數與 JerkWatch，回 1.6.0。
- `app/src/main/java/app/tiviate/data/Settings.kt`：刪 TsReading 巢狀類與 whole_pictures 鍵，syncDvbSubtitles 回扁平 Boolean 欄位（主建構子／次建構子／read／save 同步）；刪 defaults v12 盒子一次性關全局原生步，defaults_version 回 11；OPUS／三翻譯後端／SyncPrefs 巢狀／AppSettings 無參次建構子保留。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`、`ui/settings/SettingsScreen.kt`：刪「Whole pictures for the video decoder」行（setting_whole_pictures），Sync DVB 行回扁平欄位；保留 main 同步補的 7 條目錄、第二播放器檢查走 SecondPlayerSupport、OPUS 手動導入／下載 UI。
- `app/src/main/java/app/tiviate/TiviateApp.kt`：刪 DamageGuard 損壞資料庫還原啟動塊；保留 main 同步修復（onCreate 第一行裝崩潰處理器、I18n runCatching、newImageLoader lateinit 守衛）與 cn 三階段啟動麵包屑。
- `app/src/main/java/app/tiviate/data/db/TiviateDatabase.kt`：刪 DamageGuard openHelperFactory；Room fallback 啟動防護保留。
- `app/src/main/java/app/tiviate/data/backup/Backup.kt`：TABLES 回私有清單、刪 DamageGuard 無 settings 匯入守衛。
- `app/src/main/java/app/tiviate/data/Reports.kt`：刪 1.6.1 自動報告提示（noticeDue／noticed）。
- `app/src/main/java/app/tiviate/data/backup/DeviceSyncManager.kt`：join 裝置 id 回記憶體保存（撤 1.6.1 持久化與記錄）；SyncPrefs 巢狀 copy 保留。
- `app/src/main/java/app/tiviate/data/db/Daos.kt`：頻道搜尋回 1.6.0 JOIN 寫法（撤 1.6.1 子查詢）。
- `app/src/main/java/app/tiviate/data/sync/EpgSyncer.kt`：WAL checkpoint 回 1.6.0 寫法（撤 1.6.1 讀取首行）。
- `app/src/main/java/app/tiviate/ui/guide/GuideSideNav.kt`、`ui/player/ChannelPanel.kt`：分組迴圈撤 1.6.1 的 wrapLists／長按條件與 top／bottom focusRequester，回本地迴圈實作。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：撤 1.6.1 #184（收藏按鍵與 tiviate://live 在選單開啟時生效兩塊）；保留第二播放器檢查走 SecondPlayerSupport。
- `app/src/main/java/app/tiviate/data/Logs.kt`：刪 1.6.1 resources 的 screen() 螢幕模式段；保留 main 同步修復（MediaStore 寫 Download/Xivimate/last-crash.txt、崩潰文本含包名／FORM_FACTOR／AVS2_ROUTE／機型、keepCrashes 冪等）與 cn 麵包屑完整文本。
- `app/src/main/AndroidManifest.xml`：ORT telemetry provider 精準移除保留（authorities `.onnxruntime_telemetry_initializer`），註解改手機＋電視。
- `app/proguard-rules.pro`：保留 main 同步啟動反射 keep（androidx.startup／profileinstaller／WorkManager Worker／Room *_Impl）、manifest 元件 keep、libmpv dontwarn、FfmpegVideoRenderer／growOutputBuffer keep 與 cn 的 ONNX Runtime keep，註解改手機／電視。
- i18n（`app/src/main/assets/i18n/*.json` 42 檔、`whats_new.json`）：刪 1.6.1 新增 10 鍵與 whats_new 1.6.1 段；zh／zh-Hant 只刪該 10 鍵，OPUS／手動導入自訂鍵保留。
- 測試檔：刪 `Release161Test.kt`、`DamageGuardTest.kt`、`WholePicturesTest.kt`；`DaoTest`／`RecoveryTest` 刪 1.6.1 新增用例；`data/SettingsTest.kt` ts 欄位回扁平、刪盒子 v12 用例；androidTest（FeatureSprintTest／FixtureServer／GuideTest／PhoneFlowTest／Release0915Test／Release0918Test／Release0922Test／Release0924Test／TestSupport／TiviateTestRunner）回 1.6.0 版。
- workflow staging `build-tiviate-cn-box.yml`（未推送，需上傳覆蓋）：compile／assemble 刪 Box，產出回手機＋電視 4 APK，刪 box 包名驗證，sherpa＋ONNX Runtime 必含、ML Kit 必無與 libmpv 驗證保留。
- `CHANGELOG.md`：本條目。

保留不回退（main 同步啟動／編譯修復，逐檔核對仍在）：`MainActivity.kt`（onStart／onStop 全 runCatching）、`TiviateApp.kt`、`AppGraph.kt`（hookLiveCaptions 守衛＋OPUS init）、`AppIcons.kt`（applyPending 停用 `.icon.Tiviate` 別名）、`data/Logs.kt`、`player/Media3Engine.kt`（mpvListener lazy）、`player/MpvPlayer.kt`＋`player/SecondPlayerChannels.kt`（SecondPlayerSupport）、`ui/AppRoot.kt`（啟動 LaunchedEffect try/catch）、`ui/organise/ContextSheet.kt`（重複 import 已刪）、`ui/player/PlayerScreen.kt`、`ui/settings/SettingsScreen.kt`、`data/ai/SettingsCatalogue.kt`（補 7 條）、`app/proguard-rules.pro`；另 `ui/guide/ChannelProgrammes.kt` 的 first lambda 修復保留（與 export 一致、未動）。靜態核對：全樹無 WholePictures／DamageGuard／JerkWatch／TsReading／box flavor 殘留引用，i18n JSON 與 manifest XML 可解析，workflow YAML 可解析；未編譯、未實機。

### 2026-12-30 同步上游 1.6.1（xivimate-cn-box）

上游 Amitk2108/tiviate 1.6.1／versionCode 84（commit 35d0ff68，含 0f803a10）三方合併，保留全部 Xivimate 自訂（界面/導航/面板、AVS2 原生與公共庫路線、全局原生、翻譯、固定簽名、包名與名稱不跟 TVphile）。未編譯（本機無 Java）、未實機驗證，需 Run workflow 裝機確認。逐檔重點：

- `app/build.gradle.kts`：versionCode 83→84、versionName 1.6.0→1.6.1，app_name 維持 Xivimate。
- `app/src/main/java/app/tiviate/player/WholePictures.kt`（新增）、`SubtitleClock.kt`、`Media3Engine.kt`：.ts 頻道整幅畫面送解碼器（設定→播放→進階「Whole pictures for the video decoder」預設開）；畫面亂序先兩場一起送（fieldsTogether）再走原 tunneling/c2 路線；AVS/DRA/AV3A 讀取器不變。凍結畫面先換新硬解（隔行/AVS 仍先晶片路線），再走原恢復鏈；新增卡頓偵測記錄（JerkWatch）。
- `app/src/main/java/app/tiviate/data/Settings.kt`、`data/ai/SettingsCatalogue.kt`、`ui/settings/SettingsScreen.kt`：syncDvbSubtitles 併入巢狀 TsReading（wholePictures 預設開），AppSettings 欄位數不變、主建構子無預設值不變。
- `app/src/main/java/app/tiviate/data/db/DamageGuard.kt`（新增）、`TiviateApp.kt`、`data/db/Daos.kt`、`TiviateDatabase.kt`：資料庫損壞時保住/救回播放清單，啟動時還原。
- `app/src/main/java/app/tiviate/player/MpvPlayer.kt`、`Recovery.kt`：mpv 非阻塞啟動＋字體快取、凍結/卡頓恢復調整。
- `app/src/main/java/app/tiviate/ui/guide/GuideSideNav.kt`、`ui/player/ChannelPanel.kt`：分組迴圈保留本地實作，補 wrapLists 開關與單按（長按停端點）條件。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：選單開啟時收藏頻道按鍵可播（#184），與本地 MENU/字幕/音軌鍵並存。
- `app/src/main/java/app/tiviate/data/backup/DeviceSyncManager.kt`、`data/backup/Backup.kt`、`data/sync/EpgSyncer.kt`、`data/Logs.kt`、`data/Reports.kt`：同步加入保留裝置 id、WAL checkpoint 真正讀取（維持 PASSIVE）、記錄補強。
- i18n（`app/src/main/assets/i18n/*.json`、`whats_new.json`）：上游新字串併入，zh-Hant 補繁體譯文，本地自訂鍵保留。
- 測試檔（androidTest Release161Test 新增、GuideTest/PhoneFlowTest 等，unit DamageGuardTest/WholePicturesTest 新增、RecoveryTest/SettingsTest/DaoTest）：隨上游同步，本地自訂測試保留。
- 不跟：上游「問題報告自動送出」提示與預設開啟（AppRoot 提示未合併，自動報告維持預設關、設定→關於可開）、README/PRIVACY/docs/fastlane 的 TVphile/Google Play 推廣。
- `CHANGELOG.md`：本條目＋上游 1.6.1 說明。

### 2026-12-30 中國版電視＋盒子（box flavor＋同步 main 已驗證修復，未推送）

用戶定案：中國版同時出電視與盒子，OPUS 本地翻譯不靠 Google（保留，手動導入保留），盒子優先 MediaCodec 公共庫解碼 AVS（全局原生預設關、系統播放器兜底），電視優先 DIYP 全局原生（預設開）。逐檔 diff main（tiviate-custom，唯一編譯成功＋實機正常）約 38 檔，把 main 啟動／編譯修復移植，保留 cn 的 OPUS／無 ML Kit／手動導入差異。未編譯（本機無 Java）、未實機驗證、未推送。逐檔：

- `app/build.gradle.kts`：加 box flavor——`AVS2_ROUTE` phone=`none`／tv=`private`／box=`public`；box 包名後綴 `.box`（`app.xivimate.custom.box`）、`versionNameSuffix=-box`、顯示名 `Xivimate機頂盒`、`FORM_FACTOR` 仍 `tv`（同電視界面）；ksp 串行清單加 Box 六個任務。依賴仍 ONNX Runtime、無 ML Kit。
- `app/src/box/AndroidManifest.xml`（新檔）：同 tv／export，只鎖橫屏；ORT telemetry provider 移除在 main manifest（authorities `${applicationId}.onnxruntime_telemetry_initializer`，隨 flavor 包名走，註解無雙連字號、XML 合法），三種產出共同生效。
- `app/src/main/java/app/tiviate/data/Settings.kt`：`globalNativeDecoding` 預設與 read() 無存值時改看 `AVS2_ROUTE=="private"`（電視開、手機／盒子關，不再看 FORM_FACTOR）；defaults 遷移 v5 步 guard 改 private 路線，新增 v12 步：盒子（public）一次性關全局原生（舊 FORM_FACTOR 判斷或備份還原寫開的糾正，之後手動開保持），`defaults_version` 升 12、早退 guard 同步。OPUS 相關欄位與 SyncPrefs 巢狀分組保留不動（AppSettings 236 欄位）。
- `app/src/main/java/app/tiviate/MainActivity.kt`：同步 main——onStart deviceSync.auto、回前景 turnOnNewDefaults＋syncNow、onStop deviceSync／AppIcons.applyPending 全加 runCatching 記 log，啟動／回前景失敗不閃退。
- `app/src/main/java/app/tiviate/TiviateApp.kt`：同步 main——onCreate 第一行裝崩潰處理器（冪等，attachBaseContext 已裝）、I18n 初始化 runCatching、newImageLoader 對 lateinit graph 加守衛；保留 cn 的三階段啟動麵包屑。
- `app/src/main/java/app/tiviate/AppGraph.kt`：hookLiveCaptions 初始化加 runCatching 守衛（sherpa／OPUS init 失敗不擋 graph 與首屏）；保留 cn 的 LocalTranslation.init（OPUS 模型目錄）。
- `app/src/main/java/app/tiviate/AppIcons.kt`：同步 main——applyPending 一併停用 `.icon.Tiviate` 別名，保持只有一個 launcher 別名啟用（檔案改 LF）。
- `app/src/main/java/app/tiviate/data/Logs.kt`：同步 main——MediaStore 寫 `Download/Xivimate/last-crash.txt`（免權限、同名覆寫）、崩潰文本含包名／FORM_FACTOR／AVS2_ROUTE／機型／執行緒／事件日誌尾段、keepCrashes 冪等；保留 cn 麵包屑完整文本（階段＋包名＋路線）與 app 專屬 Download 兜底副本。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：同步 main——`mpvListener` 改 lazy，引擎建構（啟動路徑）不載 MpvPlayer／libmpv 類。main 無 buildPlayer runCatching（只有 export 有），未移植。
- `app/src/main/java/app/tiviate/player/SecondPlayerChannels.kt`：同步 main——新增 `SecondPlayerSupport`（只查 API 與 libmpv.so 檔案，不載 MpvPlayer 類）。
- `app/src/main/java/app/tiviate/player/MpvPlayer.kt`：`supported()` 改委派 `SecondPlayerSupport`。
- `app/src/main/java/app/tiviate/ui/AppRoot.kt`：同步 main——啟動 LaunchedEffect 整段 try/catch（Cancellation 照拋），DB／設定／WorkManager 失敗記 log 落 Welcome，不逃出 effect 殺進程。
- `app/src/main/java/app/tiviate/ui/organise/ContextSheet.kt`：刪重複的 `import kotlinx.coroutines.launch`（main 全面審計修復）。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`、`app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：第二播放器支援檢查改走 `SecondPlayerSupport`，首屏 compose 不載 MpvPlayer 類；SettingsScreen 的 OPUS 手動導入／下載 UI 保留不動。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：補 main 有、cn 缺的 7 條目錄（setting_show_bottom_menu／add_tvheadend／setting_route_self_check／setting_button_menu_hide／setting_player_clear_history／setting_player_panel_timeout／update_play，tag 在 cn 設定頁都存在）；OPUS／手動導入條目保留。
- `app/proguard-rules.pro`：補 main 啟動反射 keep（androidx.startup／profileinstaller／WorkManager Worker 子類／Room *_Impl）與 export 的 manifest 元件 keep、libmpv dontwarn、FfmpegVideoRenderer keep；cn 的 ONNX Runtime keep（`ai.onnxruntime.**`）與 FFmpeg JNI keep 保留，ML Kit／Firebase keep 不帶（cn 無此依賴）。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：全局原生預設／遷移測試改 AVS2_ROUTE 版（含盒子 v12 一次性關閉用例）；cn 翻譯後端遷移測試保留。
- workflow staging `build-tiviate-cn-box.yml`（未推送，需上傳覆蓋 `xivimate-cn-box` 分支 `.github/workflows/`）：compile／assemble 加 Box，產出 `xivimate-cn-box-{phone,tv,box}-{armeabi-v7a,arm64-v8a}.apk` 共 6 個，artifact `xivimate-cn-box-apks`；驗證加三包名精確核對與 ARM 包必含 libmpv.so／libplayer.so，字體下載加大小與 TTF 魔數校驗；sherpa＋ONNX Runtime 必含、ML Kit 必無的驗證保留。
- `CHANGELOG.md`：本條目。

複核未改（已與 main 一致或屬翻譯差異）：HomeCards provider 守衛、Guide 上鍵迴圈、SearchScreen onClick 在 cn 已與 main 相同；Media3Engine／VideoSurface／AppRoot 其餘差異為翻譯文案；LocalTranslation（OPUS）／SentencePiece／GoogleFreeTranslation／SubtitleTranslator／LiveCaptions／SherpaModels／TranslationBackend／zh・zh-Hant 字串保留 cn 版（無 ML Kit、OPUS 手動導入），main 的 ML Kit 文案不帶入。靜態審計（無 Java、未編譯）：改動檔括號／雙逗號／重複 import 與 main 同法對照無新增異常，manifest XML 全解析通過，BuildConfig 引用欄位三 flavor 齊全，when 窮盡（TranslationBackend 三後端）與 smart cast 候選逐一核對無真缺陷。


### 2026-12-30 cn-box 全面靜態審計修正（未推送）
- `app/src/androidTest/java/app/tiviate/SettingsTest.kt`：備份檔名前綴由上游 `tvphile-backup-` 改 `xivimate-backup-`（cn-box 非 Play 版 `APP_NAME="Xivimate"`，`BackupFiles` 前綴隨之），註解同步；原寫法儀器測試等不到檔案必紅。
- `app/src/androidTest/java/app/tiviate/Release087Test.kt`：同步檔 `app` 欄位斷言由 `"Tiviate"` 改 `"Xivimate"`（`Backup.kt` 寫入 `APP_NAME`），與 BackupTest 一致。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：`Signal %s dBm` 譯文格式符由 `%.1f` 改 `%s`（呼叫端傳已格式化的字串，`%.1f` 會拋 IllegalFormatConversionException 被 tf 兜底成英文，中文介面看不到中文訊號標籤）。
- `CHANGELOG.md`：本條目。
- 審計無缺陷未改：539 個 Kotlin 檔括號平衡、無合併衝突/`;;`/雙逗號（字串外）；內部 import 未解析僅生成碼 R/BuildConfig；重複宣告僅合法 overload；AppSettings 主建構子 236 參數與無參次建構子同序齊全、read() copy 236 欄齊全、巢狀 copy 全正確；when 窮盡與 smart-cast 候選逐一核對皆合法；OPUS/翻譯（SubtitleTranslator overload、LocalTranslation OrtSession 非空、SentencePiece、Sherpa）與上游 1.6.0 新檔（MpvPlayer、SecondPlayerChannels、CableGuide、GuideLinks、BatchDelete、StalkerPastDays、ShareLinks）引用簽名吻合；無 ML Kit import/依賴；SettingsCatalogue 253 條涵蓋 SettingsScreen 195 個 row tag；zh/zh-Hant 各 1821 key 對齊。已知待核對（未改）：`R.font.montserrat_*` 四字體不在 repo，靠 workflow 建置時下載，workflow 缺下載步驟會編譯失敗，推送前須核對 cn-box workflow 含字體下載；`docs/openapi.yaml` title 為 TVphile 與 runtime Xivimate 不一致（文件層面）。未編譯、未實機驗證；只改本地、未推送，workflow 無需重傳（字體下載步驟除外，見上）。

### 2026-12-30 AppSettings copy$default VerifyError 預防（SyncPrefs 巢狀分組）
- `app/src/main/java/app/tiviate/data/Settings.kt`：同步設定 15 欄位（syncMode/syncAuto/syncWebdav*/syncDrive*/syncFolder/syncCloud*/cloudSyncLogins/syncBases/syncLast*）巢狀成 `SyncPrefs`，AppSettings 欄位數降至 238 以下，data class 合成 `copy$default`（欄位＋mask＋this/handler）由約 262 參數降至 248 以下，不再溢出 dex 8-bit invoke 參數計數。類內加唯讀捷徑屬性，`settings.syncMode` 等既有讀取不變；read()/次建構子改建 SyncPrefs，DataStore key 不變。withPhoneKeys 改巢狀 copy。
- `app/src/main/java/app/tiviate/data/backup/DeviceSyncManager.kt`、`app/src/main/java/app/tiviate/ui/settings/SyncSection.kt`：`copy(sync欄位=…)` 改 `copy(sync = it.sync.copy(…))`。
- 測試檔（Release087Test/Release0925Test/Release0926Test/Release0928Test/SettingsTest/BackupTest）：同步欄位 copy 改巢狀；Media3EngineTest/RemotePressTest 漏改的 `AppSettings(欄位=…)` 子集建構改 `AppSettings().copy(…)`。
- `CHANGELOG.md`：本條目。

### 2026-12-30 VerifyError 真根因（AppSettings 合成建構子溢出）
- `app/src/main/java/app/tiviate/data/Settings.kt`：AppSettings 主建構子移除全部預設值，預設改放無參次建構子。250+ 參數的合成預設建構子（參數＋mask）超過 dex invoke 8-bit 參數計數（264 截斷為 8），Android 17 以 VerifyError 拒絕；備份與現行 Kotlin 同為 2.3.21，降版無效。關 R8 後未混淆 crash log 證實此點。
- 測試檔（ParentalTest/RemindersTest/SportsAlertTextTest/SettingsTest/UpmixSettingsTest/Media3EngineTest/SubtitleOffsetTest/NativeAvs2RouteTest/UiLogicTest/McpToolsTest/NetworkFolderTest）：`AppSettings(欄位=…)` 改 `AppSettings().copy(欄位=…)`。
- `CHANGELOG.md`：本條目。

### 2026-12-30 VerifyError 啟動閃退（R8 優化壞 dex）
- `app/proguard-rules.pro`：加 `-dontoptimize`。實機 crash log（Android 17/API 37）`VerifyError: l9.k4` 多個 `(Object,Object)` 方法 invocation 參數寄存器錯誤，崩在 `TiviateApp.onCreate` 初始化鏈；R8 優化生成壞 dex，關優化保留縮減/混淆。
- `app/build.gradle.kts`：預設規則由 `proguard-android-optimize.txt` 改 `proguard-android.txt`，與 `-dontoptimize` 一致。AGP 8.13.2／Kotlin 2.3.21／compileSdk 36 四樹一致，待升版後實機複驗再考慮開優化。


### 2026-12-30 啟動閃退審計修正（provider 精準移除）
- `app/src/main/AndroidManifest.xml`：InitializationProvider 不再整刪，只摘 WorkManagerInitializer meta-data，保留 ProcessLifecycle/ProfileInstaller；cn 無 ML Kit；另修 ORT 註解內雙連字號致 XML 不合法。
- `app/src/main/java/app/tiviate/data/Logs.kt`：keepCrashes 冪等，attachBaseContext 與 onCreate 重複呼叫只裝一次，不再鏈式寫兩份。
- `app/src/main/java/app/tiviate/HomeCards.kt`：openFile 對 lateinit graph 加守衛，provider 搶先被 launcher 呼叫時回 FileNotFound 不閃退。
- libmpv 複核：首屏不載 MpvPlayer 類（SecondPlayerSupport 只查檔案）、第二播放器預設關；libc++_shared pickFirst 保留（僅 libmpv 帶入，sherpa/ML Kit 靜態連結無衝突證據），不隔離依賴以免弄壞第二播放器。

### 2026-12-30 啟動閃退（provider 前崩潰無 log）
- `app/src/main/AndroidManifest.xml`：移除 androidx.startup InitializationProvider（WorkManager 改 onCreate 手動 initialize），provider 不再於 Application 前載入。
- `app/src/main/java/app/tiviate/TiviateApp.kt`：attachBaseContext 最先裝崩潰處理器＋同步啟動麵包屑；WorkManager 手動初始化 runCatching。
- `app/src/main/java/app/tiviate/data/Logs.kt`：breadcrumb 寫 Download/Xivimate/xivimate-startup.txt；writeToDownload 另寫外部 files 目錄兜底（Android/data/<包名>/files/）。
- `app/src/main/java/app/tiviate/data/Settings.kt`：第二播放器（mpv）預設關，首屏不載 mpv 類/native（已存值不變）。

All notable changes to Tiviate. Versions follow `versionName` in `app/build.gradle.kts`.

## Xivimate 自訂版更新說明
- `app/build.gradle.kts`: release 關 minify/shrinkResources，R8 生成壞 dex 致 Android 17 VerifyError 閃退，待 AGP/R8 升版實機驗證後再開。

## 1.6.1 — 2026-12-30

### Fixed
- **`.ts` channels hand the video decoder whole pictures** (for the jerking picture in Reddit, GitHub #170, discussions
  #208 and #224, and reports 414, 416, 438, 490, 491): the decoder was handed each picture in pieces. TVphile reads these links so that streams without access
  unit delimiters play, and that cut every picture into two or three inputs, the first ones holding no picture at all.
  In the reports, channels at 24 to 30 fps played in full that way, while the ones that jerked had far more pieces a
  second and lost half of their pictures or more. A picture now reaches the decoder as one input, as Media3 gives it by
  default. Not confirmed yet on a TV that jerked. On interlaced channels a second field whose packet carries no time was
  dropped (androidx/media#3515), so half of every picture never arrived: it is kept now. And when a decoder gives a
  channel's pictures back out of order (#170), both fields of a picture go to it together before another decoder is
  tried. Settings → Playback → Advanced → "Whole pictures for the video decoder" turns all of this off.
- **A frozen picture gets a new hardware decoder first**: when the picture stopped while the sound played, the channel
  went straight to the software decoder, which is too slow for Full HD on many boxes. In the reports nearly all of these
  freezes came on a decoder kept from the channel before, so the channel now gets a new one, and the software one only
  if it freezes again (reports 467, 479, 488, 489).
- **One channel no longer takes the device's video decoder from all the others**: a decoder that gave one channel's
  pictures out of order was left out for every channel until the app was started again (discussion #224). It is now
  left out for that channel only.
- **Search on big playlists** (reports 485, 486): without statistics the database walked the whole playlist and asked
  the search index again for every channel. One search ran for 200 seconds, and the films and series lists stayed
  empty until it ended. The index is asked once.
- **A damaged database no longer takes every playlist with it** (reports 337, 483): when SQLite reported damage, the
  whole database was deleted and the app closed on "connection is closed". A database that is whole apart from its
  search index is now kept and the index is built again; one that is damaged has its playlists, favourites, groups and
  watch progress saved first, and they come back at the next start.
- **Second player (mpv)**: its first start on a device read every font, took longer than a second and a half and was
  given up as "stopped answering" (reports 482, 488). mpv now starts without the screen waiting for it and keeps a font
  cache, so the next starts are quick.
- **HLS channels without IDR frames** (GitHub #221, report 481): a channel whose sound decodes while no picture reaches
  the decoder is read the other way after a few seconds, not after the "stuck loading" time, and is remembered between
  runs.
- **Groups loop** in the guide's side menu and the channel panel: Down on the last group goes to the first and Up on
  the first to the last, with "Loop lists" on (Reddit).
- **A remote button set to a Favorites channel, and `tiviate://live`**, also work while the channel list or the options
  are open (discussion #184).
- **Sync**: a device joining with a code keeps its place if the app closes before the join ends, instead of joining as
  a second device (GitHub #222).
- The database's write-ahead log is cut back after a guide refresh, as intended since discussion #50 (the request was
  made but never run).

### New
- **Problem reports go by themselves** (Xivimate does not follow this: automatic reports stay off until turned on in Settings → About): when a picture jerks or freezes, a decoder gets stuck or the app closes, the log
  goes to the developer (logins taken out, at most one problem report a day). A notice says so once at the first start,
  and nothing is sent before it. Settings → About → "Send crash and problem reports automatically" turns it off.
- Reports name the screen's mode and the refresh rates it offers.
- The log notes what a watched channel was given and showed ("Watched 84 s: pictures 2100 in, 2096 shown, 2 late…;
  25.00 fps, screen 60.00 Hz"), so a report of a jerking picture shows where the pictures went.

## 1.6.0 — 2026-12-29

### 2026-12-30 cn-box 三端啟動閃退根因修復＋崩潰日誌到 Download（未推送）

用戶手機／電視／盒子三端都啟動閃退。對照 main（無 ORT、ML Kit）差異審計共同啟動路徑，找到必崩點：`AndroidManifest.xml` 移除 ORT telemetry provider 的 authorities 寫錯——寫的是 `${applicationId}.onnxruntime-telemetry`，AAR 實際是 `${applicationId}.onnxruntime_telemetry_initializer`；provider 的 manifest 合併鍵是 authorities，對不上就靜默沒移除，`ai.onnxruntime.TelemetryInitializer` 每次啟動在 `Application.onCreate` 之前（ContentProvider 階段）就 `System.loadLibrary("onnxruntime")` 並建 HttpClient，三種產出共同、崩潰處理器（原在 onCreate 才裝）也來不及記。1.6.0 同步加 libmpv 後 `libc++_shared.so` pickFirst 衝突面更放大 native 載入崩潰。逐檔：

- `app/src/main/AndroidManifest.xml`：telemetry provider 移除節點 authorities 改正確值 `.onnxruntime_telemetry_initializer`，註解寫明合併鍵與舊值後果；ORT 只在翻譯按需建立 session 時才載 native，不再進啟動路徑。
- `app/src/main/java/app/tiviate/TiviateApp.kt`：新增 `attachBaseContext`——ContentProvider 與 onCreate 之前就裝崩潰處理器並寫啟動麵包屑；onCreate 建 graph 前後各寫一階段麵包屑（最後停在哪階段＝崩在哪一段）。
- `app/src/main/java/app/tiviate/data/Logs.kt`：`keepCrashes` 改冪等（attach 與 onCreate 重複呼叫只裝一次）；崩潰除 filesDir 外同步寫 `Download/Xivimate/xivimate-crash.txt`（有全部檔案存取／舊 Android 時）與 app 專屬 `Android/data/<包名>/files/Download/xivimate-crash.txt`（免權限必寫）；新增 `breadcrumb()` 把啟動階段寫 `Download/Xivimate/xivimate-startup.txt`＋app 專屬 Download 同名檔。
- `CHANGELOG.md`：補本條逐檔說明。

複查無必崩、未改：manifest activity-alias（`.MainActivity` enabled、target `.TiviateActivity` 存在、圖標/banner 資源齊）；mpv 懶載入＋`catch Throwable`、不在啟動路徑；sherpa 反射＋ORT／FFmpeg 回調／mpv R8 keep 齊全；`LocalTranslation.init`／`SherpaModelManager.init` 只存欄位不載 native；字體 Montserrat 四檔 cn 樹 `res/font/` 不在 repo、靠 workflow 建置時下載（main 樹有實檔），下載步驟缺失會建置缺資源失敗而非啟動閃退、且字體只在經典指南樣式載入——建議 workflow 核對下載步驟或比照 main 把字體入 repo（本輪未動二進位檔）。未編譯、未實機驗證；只改本地、未推送，workflow 無需重傳。若仍閃退：看 Download 裡 `xivimate-crash.txt`＋`xivimate-startup.txt` 最後階段。

### 2026-12-30 指南遙控上下循環（未推送）

用戶 PHILIPS 電視實機：焦點在同組最頂電視台按遙控↑沒有回到這組最後一個。下鍵本來就有「列表迴圈」（wrapLists，預設開）最末↓回最頂，上鍵 TV 頂行卻停住不動（手機頂行↑是進上方分頁，保留）。未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/guide/GuideScreen.kt`：TV 指南網格最頂行單按↑（wrapLists 開、組內多於一台）焦點跳同組最後一行，靠既有 keepRowVisible 捲到畫面底部顯示；與最末↓回最頂對稱。長按↑仍停在頂行不連環繞圈；左右時間軸導航不動；手機頂行↑進分頁不變。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：「列表迴圈」說明改雙向（第一行↑到最後、最後一行↓回第一）。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：同上，目錄說明同步。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：新說明簡繁各 1 條（其他語言暫落英文原文）。
- `CHANGELOG.md`：補本條。

### 2026-12-30 啟動閃退防護（cn-box，未推送）

由 main 傳播啟動閃退防護，保留 cn 差異（OPUS 本地翻譯、無 ML Kit、手動導入、defaults_version 以 cn 現況 11 為準未改）。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：DataStore 加 `ReplaceFileCorruptionHandler`（設定檔損壞自動重置為空偏好）；`settings` flow 加 `catch`（讀取失敗落空偏好）＋`read()` 以 `runCatching` 包住（解析失敗落 `AppSettings()` 預設值），兩者都記 EventLog，不再因設定檔損壞啟動閃退。
- `app/src/main/java/app/tiviate/TiviateApp.kt`：啟動麵包屑（`app create, version …`／`graph ready` 記 EventLog）；`RouteSelfCheck.init`、`turnOnNewDefaults()`、`deviceSync.watchChanges()` 改 `runCatching`，初始化失敗記 EventLog 不崩。
- `app/src/main/java/app/tiviate/data/db/TiviateDatabase.kt`：加 `fallbackToDestructiveMigration(dropAllTables = true)`（identity hash 不符時重建資料庫而非啟動閃退；原 downgrade fallback 保留）。
- `app/src/main/java/app/tiviate/MainActivity.kt`（cn 複查真缺口）：啟動時三處 `lifecycleScope` 背景排程（`SyncScheduler.schedulePeriodic`／`Follows.schedule`、`SportsAlertWorker.schedule`、`TrackerWorker.schedule`）與 MCP `graph.mcp.sync` 加 `runCatching`——`lifecycleScope` 無 exception handler，WorkManager 在個別固件初始化失敗原會直接閃退，現只記 EventLog／靜默略過，提醒排程失效但 app 照常啟動。
- `CHANGELOG.md`：補本條逐檔說明。

複查無缺陷、未改：`AppGraph` 初始化只存欄位（`SherpaModelManager.init`／`LocalTranslation.init` 不載 native），ORT `System.loadLibrary("onnxruntime")` 只在翻譯引擎按需建立時執行且已 `catch Throwable` 轉 IOException，sherpa／AVS 軟解 native 同為按需載入＋runCatching，不在啟動路徑；`app/proguard-rules.pro` keep 齊全（`ai.onnxruntime.**`、`com.k2fsa.sherpa.onnx.**`、FFmpeg `growOutputBuffer`、`dev.jdtech.mpv.**`、AVS/DRA bridge）；Room 遷移 1→15 齊全、schema 1–15.json 齊全；`TiviateApp` 其餘背景協程走 `appScope`（已有 CoroutineExceptionHandler）不會拖崩程序；manifest Application／activity-alias target 正常。未編譯、未實機驗證；只改本地、未推送，workflow 無需重傳。

### 2026-12-30 cn-box 全面檢查修真缺陷（未推送）

同步上游 1.6.0 傳播後逐項檢查（編譯必死點／workflow 對照／i18n／目錄行數／AppSettings 參數／OPUS keep），修掉真缺陷、保留 cn 差異（OPUS 本地翻譯無 ML Kit、手動導入、phone/tv、同 tv 包名）。逐檔：

- `app/src/main/java/app/tiviate/data/ai/LiveCaptions.kt`：播放中關閉即時字幕時恢復 `stopLocal()`（傳播時遺失）；原只丟棄 buffer，sherpa 辨識 session 會懸在佇列上直到 clear()。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：補 25 行畫面有、目錄缺的設定（UDP proxy、時鐘四行、底部菜單大小、最近觀看三行、Dolby Vision、信息欄三行、頻道列表五行、切台黑屏、顯示頻道號碼／來源、串流標籤、Prefer AAC、首選音視頻解碼器；開關 14 行帶 Change.Switch、值行 open-only、Channels to keep 帶 Change.Choice），228→253 rows、136→151 可改；`SettingsCatalogueTest.everySettingsRowIsInTheList` 原會紅（main 同缺、未動 main）。產生腳本 `tools/ai/settings_catalogue.py` 與現行目錄漂移（缺 LiveTranslation 等 section、重生會丟手寫行），未重生。
- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：`deleteModels()`／下載完成後的 `closeEngine()` 改在 `translateMutex` 內執行，避免推理進行中關 ORT session 的 native 崩潰面；decoder KV clone 中途失敗時關閉已 clone 的 tensor，不洩漏 native 記憶體。
- `app/src/main/java/app/tiviate/data/ai/GoogleFreeTranslation.kt`：`targetCode` 補 `zh-MO`→`zh-TW`（原原樣送 gtx）；空白文字直接回傳不發請求（對齊 main）。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：sherpa 語言包手動下載說明對齊 main——檔名＋全址＋手機掃碼 QR（原只有全址、無 QR）；OPUS 手動導入說明不變。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：各加 1 條上述手動下載文案（取 main 譯文），各 1821 條、key 一致。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：補 `translationBackendsLeaveTheAiAssistantOnce` 遷移測試（main 有、cn 傳播遺失；cn 版不 assert 已刪的 aiLiveSubtitleSource 欄位，改驗舊後端落本地、llm 種子不覆蓋、不重複遷移）。
- `app/src/test/java/app/tiviate/data/ai/GoogleFreeTranslationTest.kt`：加 `zh-MO`→`zh-TW` 斷言。
- `CHANGELOG.md`：補本條逐檔說明。

檢查無缺陷、未改：編譯必死點（translate 重載簽名一致、OrtSession 可空已守衛、TranslationBackend/ModelState when 窮盡、無 ML Kit 殘留引用、OPUS/ORT R8 keep 在、FFmpeg growOutputBuffer keep 在）；資源（Montserrat 四字體與 tiviate 圖標 alias 由 workflow 建置時下載、深藍圖標 icons/*.b64 解碼，其餘引用資源齊全）；i18n zh/zh-Hant key 對等；AppSettings 250 參數（main 252，cn 少已刪兩欄）；workflow（checkout `xivimate-cn-box`、phone/tv flavor 與 compile/assemble task 對應、產出 `xivimate-cn-box-{phone,tv}-{armeabi-v7a,arm64-v8a}.apk`、verify sherpa+libonnxruntime 且無 mlkit、固定簽名 secrets＞repo keystore＞隨機、actions 版本與 main 一致）。未編譯（本地無 Gradle 快取）、未實機驗證；只改本地、未推送，workflow 無需重傳。

### 2026-12-30 上游 open issues 解決（#221/#210/#205/#170/#142，除 #226，未推送）

- #221 HLS 無 IDR：官方學習重試複核在；`player/Media3Engine.kt` FrozenPicture 路徑加 queuedInput==0 守衛（HLS 未學 non-IDR 先學習重建，其餘 0-in 不黏軟解/不 tunneling），AVS-stuck 同加守衛。
- #170 1080i50 PAFF PTS 亂序：`player/Media3Engine.kt`+`player/Recovery.kt` 專路——1080 隔行形狀先 tunneling 學習，不可用/未 engage 改同廠 c2 硬解（OMX.qcom↔c2.qti），DASH/DRM/AVS 不動，不做 PTS 重排；`RecoveryTest.kt` 加 2 測試。
- #205 EuroLeague 免 key 複核可用，ACB 無 key 殘留不做，無改檔。
- #210 手機 sheet：`ui/search/SearchScreen.kt` Search 視頻頂部無黑條；`ui/player/Pickers.kt` SubtitleSync dim 同色到視頻下邊界；`ui/phone/PhoneParts.kt` Playlists sheet Dialog 化 dim 貼視頻下邊；`ui/phone/PhoneHome.kt` 移除特例分支。
- #142 Stalker archive：`data/record/Recordings.kt` downloadArchive 下載 168h 回看；`ui/guide/GuideScreen.kt`+`ui/search/SearchScreen.kt` 長按 ArchiveChoices（觀看/下載/頻道選項）；`data/ChannelRepository.kt` 搜尋過去窗按 archive 天數 7-14；i18n zh/zh-Hant 加 2 條。


### 2026-12-30 同步上游官方 1.6.0（code 83，Amitk2108/tiviate 0.9.28→1.6.0，cn-box，未推送）

由 main 同步結果傳播：以 main 同步前備份與同步後現樹的 diff 為官方改動集，三方套用到 cn-box。官方改名 TVphile 不跟：名稱 Xivimate、包名 app.xivimate.custom.phone／.tv（同 tv 包名覆蓋 main）、深藍圖標、固定簽名全保留；Move to Google Play 推廣不加（MOVE 區段碼保留但無入口，與 main 一致）。cn-box 差異全保留：OPUS-MT 本地翻譯（onnxruntime、LocalTranslation OPUS 版、SentencePiece）、無 ML Kit、手動導入 UI（語言包＋OPUS）、翻譯三後端（本地／谷歌免費／自定義大模型）。共同自訂保留（AVS2／全局原生／面板 610／導航／EPG／鄰台預熱）。版本號跟官方 1.6.0/code83。逐檔分組（共 161 檔）：

- 建置：`app/build.gradle.kts` 版本 1.6.0/83＋libmpv 第二播放器依賴/壓縮打包/x86 排除（onnxruntime 依賴保留、無 mlkit）；`gradle/libs.versions.toml` 加 libmpv 1.0.0（onnxruntime 1.32.0 保留）；`app/proguard-rules.pro` 衝突手解——保留 ai.onnxruntime keep 與 ffmpeg growOutputBuffer keep、加 dev.jdtech.mpv keep、不加 ML Kit 註解；`app/src/main/AndroidManifest.xml` 官方合併（libmpv overrideLibrary、tiviate://live、舊圖標 alias）＋保留 ONNX telemetry provider 移除。
- 第二播放器 mpv：新增 `player/MpvPlayer.kt`、`player/SecondPlayerChannels.kt`；`player/Media3Engine.kt` 三路路由（learned native＞mpv＞全局原生＞Media3，AVS2/AVS3 已學頻道跳過 mpv，MStar/MTK 不經 MediaCodec 不變）；`player/PlaybackEngine.kt` stats 加 engine/decoder/hdr；`player/Recovery.kt` timeout→UNKNOWN、played classify；`player/SubtitleClock.kt` allowNonIdrKeyframes 並存。
- 指南：新增 `ui/guide/CableGuide.kt` 經典有線指南（Montserrat 四字體不入 repo，cn-box workflow 建置時從上游 raw 下載到 `res/font/`，workflow 需重傳）；`GuideScreen/GuideGrid/GuideSideNav/ChannelProgrammes/GuideViewModel` cable 樣式套官方、導航保留自訂級聯；新增 `data/sync/GuideLinks.kt` 相對 guide 連結；`EpgSyncer` GuideLinks.resolve 並存自訂守衛。
- 資料：`ChannelQuery/ChannelRepository` limit/offset＋搜尋改進與自訂 substring/畫質摺疊並存；`PlaylistRepository` 分批刪除＋共用 guide 保護；新增 `data/db/BatchDelete.kt`、`data/stalker/StalkerPastDays.kt`、`core/.../ShareLinks.kt`；`Daos/PlaylistSyncer` 官方合併；`core XmltvTime` 保留自訂超集；`AppGraph.kt` 加 stalkerPastDays（OPUS LocalTranslation.init 保留）。
- 設定：`data/Settings.kt` secondPlayer/guideStyle/sportsWithChannelOnly 新欄＋defaults 遷移保留（guard 修 >=11，cn-box 原 >=10 漏跑 v11 的問題一併修）；`SettingsScreen.kt` Guide style/第二播放器/Only games 新行、即時翻譯菜單與手動導入保留、Move 推廣不加；`SettingsCatalogue.kt` 衝突手解——官方新行＋cn-box OPUS/llm 四行並存，228 rows/136 可改。
- UI：`BottomSheet/Focus/UpdateDialog/Managers/PhoneHome/ChannelPanel/OptionsPanel/Pickers/PlayerScreen/ZapBanner/SearchScreen` 官方修復與自訂聯集；`AppName.kt` Xivimate 分流＋branded 改進；`MainActivity/TiviateApp/AppRoot/WelcomeScreen/SyncSection/SettingIcons/SportsBoard/SeekBar/VideoHost/PlayerViewModel/ContextSheet` 官方合併無衝突。
- 乾淨套用官方：`BootReceiver/Reminders/Sports/AppMove/Backup/DeviceSyncManager/Recordings/StreamRecorder/StalkerPortal/UpdateChecker/RemoteButtons` 及 core QualityFamily/Stalker。
- i18n：全語言官方新鍵合併、自訂鍵保留；`zh.json`／`zh-Hant.json` 語意合併（cn-box OPUS/手動導入鍵保留＋官方新鍵 56 條，各 1818 條、key 一致）；`whats_new.json` 刪改名/遷移條目保留功能條目。
- 圖標資源：官方 tiviate 圖標/banner 資源新增保留（深藍圖標不變）；`NOTICE` 加 Montserrat/libmpv 授權（ONNX/OPUS 授權保留）。
- 測試：新增 CableGuide/CableGuideEdge/PhoneGuideStyle/SecondPlayer/VideoHole/SportsFinder/GuideLinks/ClockOnly/ShareLinks 測試及 androidTest/test manifest，官方測試更新合併。

未編譯、未實機驗證；只改本地、未推送。靜態驗證見推送清單說明。

### 2026-12-30 翻譯後端三選一（本地離線／谷歌免費／自定義大模型）＋雲端字幕來源移除＋手動模型明示（cn-box）

用戶拍板：翻譯後端只留本地離線（預設，OPUS-MT）、谷歌免費、自定義大模型，去掉「AI 服務」選項；即時字幕來源只留本機 sherpa 辨識，雲端與紅字警告刪除；AI 助手本身保留、只斷翻譯／字幕來源對它的依賴；免費後端只加回谷歌一個。語言包與 OPUS 模型手動下載／導入在設定頁明示地址與路徑。逐檔：

- `app/src/main/java/app/tiviate/data/ai/TranslationBackend.kt`：enum 改 `LOCAL_OFFLINE`／`GOOGLE_FREE`（"Google free translation"）／`CUSTOM_LLM`（"Custom large model"）；舊存值 "AI" 不匹配，`read()` enumOr 落本地離線。
- `app/src/main/java/app/tiviate/data/ai/GoogleFreeTranslation.kt`（新增）：照影視 `PublicSubtitleTranslationApi`／`FreeTextTranslation` 移植——GET `translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=<code>&dt=t&q=`、回應 [0] 分段陣列每段 [0] 拼接（null 跳過）、429 或重定向 `www.google.com/sorry/` 視為限流／挑戰失敗（BUSY）、Chrome UA 原樣；語言碼 zh-Hant→zh-TW、zh→zh-CN、其他 tag 原樣；不跟隨重定向、連接 3 秒／讀取 4 秒／總 5 秒短超時，國內盒子連不上谷歌快速拋 `AiException` 落下一級。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：播放 fallback 本地→谷歌免費→自定義大模型（地址＋模型已填時），選谷歌免費失敗可落自定義、選自定義直用，逐級 EventLog；一鍵檢測只測所選後端無 fallback；自定義大模型用 `OpenAiChat` 直連新欄位，未填地址拋 KEY、未填模型拋 MODEL，不再經 AI 助手 `newChat`。
- `app/src/main/java/app/tiviate/data/Settings.kt`：新增 `llmAddress`／`llmKey`／`llmModel`（持久化 key `llm_address`／`llm_key`／`llm_model`，`llm_key` 同 `ai_key` 不進備份／同步）；刪 `aiSpeechModel`／`aiLiveSubtitleSource` 欄位（舊 key 只留清理用，遷移與存檔時移除，AppSettings 248 欄）；defaults_version 10→11 一次性把舊 `aiAddress`／`aiKey`／`aiModel` 種子複製到 `llm*`（不覆蓋已填）、後端舊 "AI" 值寫回本地離線。
- `app/src/main/java/app/tiviate/data/ai/LiveCaptions.kt`：刪雲端 whisper 路徑（send／transcribe／wav／分塊累積），只留本機 sherpa；`handleBuffer` 未開即時字幕直接丟棄，`publishFinal` 只看字幕翻譯開關。
- `app/src/main/java/app/tiviate/data/ai/SherpaModels.kt`：刪 `LiveSubtitleSource` enum。
- `app/src/main/java/app/tiviate/data/ai/AiService.kt`：刪 `speechModelFor`（雲端專用）；AI 助手服務清單不動。
- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：註解 fallback 改谷歌免費→自定義大模型（OPUS 文案／模型差異保留）。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：即時翻譯刪來源行、雲端紅字、Claude 提示、語音模型欄與「AI 服務」caption；選自定義大模型時在菜單內顯示服務地址／密鑰／模型三個 TvTextField 直接填（tag `setting_llm_address`／`setting_llm_key`／`setting_llm_model`），選谷歌免費顯示需連得上谷歌說明；語言包未就緒時明示手動下載全址（`github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/<modelId>.tar.bz2`）＋導入路徑 `Download/Xivimate/models/`，進設定檢測、按行離線導入（既有 ManualFound）；OPUS 未就緒時明示手動下載地址 `huggingface.co/onnx-community/opus-mt-en-zh`＋六檔名（onnx/encoder_model_quantized.onnx、onnx/decoder_model_merged_quantized.onnx、source.spm、target.spm、vocab.json、config.json）＋導入路徑 `Download/Xivimate/models/opus-mt-en-zh/` 平放，進設定檢測校驗（size＋SHA256）就地使用，按下載行先重檢手動檔再決定下載。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：刪雲端警告 toast，提示改「設定 → 即時翻譯」下載本地語音模型。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：`aiService` 門控簡化，即時字幕／翻譯不再看 AI 助手是否設定。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：手改（產生腳本與現行目錄漂移大、不重生）——刪來源行、更新即時字幕／翻譯後端說明（含手動地址路徑）、新增本地翻譯模型與 llm 三欄條目（open-only）。
- `app/src/main/java/app/tiviate/AppGraph.kt`：字幕翻譯註解改三後端。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：各加 12 條新文案（各 1762 條、key 一致、格式符一致）。
- `app/src/test/java/app/tiviate/data/ai/GoogleFreeTranslationTest.kt`（新增）：離線 fixture 解析拼接／null 跳過／無效與空回應拋錯、語言碼映射、gtx 請求形狀與 UA、/sorry/ 挑戰判定，不真請求。
- `app/src/test/java/app/tiviate/data/ai/SubtitleTranslatorTest.kt`：cache key 後端改 GOOGLE_FREE／CUSTOM_LLM。
- `app/src/test/java/app/tiviate/data/ai/SherpaModelsTest.kt`：預設改本機辨識＋本地離線＋llm 未填（原斷言雲端預設已過時）。
- `app/src/test/java/app/tiviate/data/ai/AiSubtitlesTest.kt`：刪 wav 與 speechModelFor 用例及專用 import。
- `CHANGELOG.md`：補本條逐檔說明。

未編譯、未實機驗證；只改本地、未推送。靜態驗證：grep 無 `TranslationBackend.AI`／`LiveSubtitleSource`（含 CLOUD）／`aiSpeechModel`／`speechModelFor` 殘留，zh／zh-Hant JSON 可解析且 key 一致，改動 Kotlin 檔括號平衡。

### 2026-12-30 即時翻譯預設本機＋本地離線（一次性遷移 v10）
- `app/src/main/java/app/tiviate/data/Settings.kt`：defaults_version 9→10，舊存值字幕來源雲端→本機（sherpa）、翻譯後端 AI 服務→本地離線，一次性；之後手動改回保留。新裝預設本來就是本機＋本地。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`、`app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：紅字/提示路徑改準確「設定 → 關於 → 更多 → AI 助手」（AI 助手在關於→更多下，一級菜單沒有）；紅字只在真選雲端且無 AI 服務時顯示（原條件不變）。
- `app/src/main/assets/i18n/zh.json`、`zh-Hant.json`：上述路徑文案簡繁同步，key 一致。
- 其餘含該路徑字串的註解/說明檔同步路徑文字，`SherpaModels.kt`/`LiveCaptions.kt` 過時「雲端預設」註解更正。


### 2026-12-29 R8/JNI keep 全樹複核（cn-box）

ORT 一鍵檢測閃退後複核全樹其他庫同類缺口：onnxruntime keep 已在；sherpa-onnx（反射＋JNI 按名）與自有 AVS+/DRA/AVS3 JNI 橋已有 keep；Media3/Jellyfin FFmpeg 渲染器已有 keep、native 入口靠預設 optimize 規則的 native membernames；Room 2.8.5／WorkManager／DataStore 1.3.0／OkHttp・Okio／Coil／Coroutines／Compose・Lifecycle 等 AAR/jar consumer 規則足夠（ViewModel 為顯式 initializer 直構、Coil 組件顯式註冊）；Moshi 只用手寫 JsonReader、kotlinx-serialization 無 @Serializable 且未掛插件、無 Parcelize、enum 持久化靠 name() 字串字面量、smbj 的 BouncyCastle 為輕量 API 直調（非 JCA provider 按名查找）、commons-compress/XZ/ZXing 皆直調類別，均不加 blanket keep。唯一真缺口：FFmpeg JNI 回調。逐檔：

- `app/proguard-rules.pro`：新增 FfmpegAudioDecoder.growOutputBuffer 的窄 keep（ffmpeg_jni.cc 在 JNI_OnLoad 以 FindClass＋GetMethodID 按名查找此 private 回調、Java 側無呼叫，R8 改名/移除只在 release 弄壞 AC3/E-AC3/DTS 軟解；Jellyfin AAR consumer 檔可能已有同條，本地重複無害、不單靠它），註解寫明證據。
- `CHANGELOG.md`：補本條逐檔說明。

未編譯、未實機驗證；只改本地、未推送。

### 2026-12-29 一鍵檢測閃退修復（R8 改名 ORT 類別）

用戶實機（手機）OPUS 模型已就緒、語言包下載中，按一鍵檢測閃退；此前 encoder KV 修復與 Throwable 捕捉都在，仍閃退屬 native abort。審計證據：onnxruntime-android 1.32.0 AAR 的 consumer ProGuard 規則只 keep telemetry 類別，`libonnxruntime4j_jni.so` 以 `ai/onnxruntime/*` 原名 FindClass 綁定 JNI；release R8 改名後綁定失敗在 native 層 abort，捕捉不到，debug／桌面驗證不改名所以測不出。逐檔：

- `app/proguard-rules.pro`：新增 `-keep class ai.onnxruntime.** { *; }` 與 `-dontwarn ai.onnxruntime.**`，更正原「AAR 自帶規則足夠」的錯誤註解。
- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：模型完整性——內部下載與手動檔案都必須大小＋SHA256 全過才標 Ready／建 session（每進程每目錄校驗一次，size+mtime 快取），同大小損壞檔不再進 ORT；推理加 Mutex 串行（一鍵檢測與播放字幕共用 session 不並行）；ORT 保守化（intra 2／inter 1／SEQUENTIAL／BASIC_OPT，棄 ALL_OPT layout transform）；vocab/SPM 純 Kotlin 先解析校驗再建 native session，兩 session 各用獨立 SessionOptions 並關閉；engine 載入／建 encoder／建 decoder／首次推理寫 EventLog 麵包屑，native abort 時可定位最後一步；logits／present tensor 形狀守衛改拋可捕捉 IOException。
- `CHANGELOG.md`：補本條逐檔說明。

未編譯、未實機驗證。重 Run cn-box workflow 裝新版後一鍵檢測；若仍閃退，事件日誌最後一條 OPUS 麵包屑即崩點，並需 logcat FATAL 行。

### 2026-12-29 語言包下載卡 0% 修復（多源＋手動導入）

用戶實機（電視）即時翻譯英文語言包 57MB「正在下載.. 0%」不動。審計下載實作：舊版邊下載邊 bzip2 解壓、readTimeout 60 秒、單一 GitHub 源、無停滯切源，連接卡住就一直 0% 無提示（用戶在台灣 GitHub 直連應通，屬實作無看門狗問題，不只是網絡）。逐檔：

- `app/src/main/java/app/tiviate/data/ai/SherpaModels.kt`：改兩階段——先下載壓縮檔到暫存檔（真實字節進度、20 秒無數據 socket 超時即切下一源）再解壓（顯示解壓中）；多源順序 GitHub 直連→gh-proxy.com→ghfast.top 鏡像前綴，鏡像只作傳輸，校驗靠大小粗帶（已知大小 0.5–2 倍）＋bzip2/tar 完整解壓＋必需模型檔齊全才寫 .complete；手動導入 Download/Xivimate/models/<modelId>.tar.bz2，偵測到優先離線導入解壓；總長未知時狀態 totalBytes=0 供 UI 顯示已下載 MB，不再假 0%；失敗顯示最後錯誤原因並記 EventLog 每源失敗。
- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：OPUS 模型每檔加 hf-mirror.com 鏡像 fallback（huggingface.co 失敗/停滯自動試鏡像，仍逐檔大小＋SHA256 校驗），readTimeout 60→20 秒。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：語言包行顯示解壓中／百分比／已下載 MB、手動檔找到時「從 Download 導入語言包」、未下載說明手動路徑與檔名。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：各加 5 條簡繁（各 1750 條、key 一致）。
- `app/src/test/java/app/tiviate/data/ai/SherpaModelsTest.kt`：加下載源順序與手動檔名用例。
- `CHANGELOG.md`：補本條逐檔說明。

未編譯、未實機驗證。鏡像為公開第三方代理、可用性不保證（gh-proxy.com 本地 HEAD 驗證回 200 且 Content-Length 正確，其餘未驗證）；手動路徑 Android 11+ 無儲存權限時偵測不到、顯示未下載。

### 2026-12-29 鄰台 PHP 解析預熱

用戶 m3u 裡上千個頻道地址是 PHP 解析器（KSWEB/路由器腳本，302 跳轉到真實串流），換台等解析慢。新增鄰台解析預熱：播放穩定後提前解析當前頻道前後各兩台，換台直接用最終地址起播。本條由 main 分支同步到 cn-box（國內盒子 OPUS 分支），逐檔對照移植、不整檔覆蓋，OPUS 本地翻譯與 LocalTranslation 分支差異不動。逐檔：

- `app/src/main/java/app/tiviate/player/ResolvePrewarm.kt`（新增）：解析器地址判定（http(s)、.php 路徑或帶查詢參數；直連 .m3u8/.mpd/.ts/.flv 等不預熱）、手動跟隨重定向（最多 5 跳、body 不下載、落到直連串流地址即存不打開、不開串流會話）、記憶體快取（key 原地址、TTL 3 分鐘、LRU 上限 64 條）、同時最多 2 個預熱請求、取消協程即取消在途請求。
- `app/src/main/java/app/tiviate/ui/player/PlayerViewModel.kt`：複用既有 warmNeighbours 觸發點（起播後 1.5 秒、仍在本台且播放中才跑，換台取消整個 job）；鄰台由前後各 1 台擴到各 2 台；DNS/TCP/now-next 維持電視版，解析預熱電視手機都跑（手機 KSWEB 場景）；MPD/DRM 頻道不預熱，帶頻道 headers/UA。
- `app/src/main/java/app/tiviate/player/PlayerController.kt`：起播先查快取，命中用最終地址起播（headers/UA 不變）；快取地址播放失敗時清除該條、靜默回退原解析地址重試一次，之後才走既有 failover 鏈，不彈錯誤卡。
- `app/src/main/java/app/tiviate/data/Settings.kt`：AvsPrefs 新增 neighborResolvePrewarm（預設開，key neighbor_resolve_prewarm；放巢狀類避免 AppSettings 參數上限）。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：設定→播放→直播與回看新增「鄰台解析預熱」開關（setting_neighbor_resolve_prewarm）。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：登記對應 SettingInfo。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：各加開關標題與說明簡繁譯文（各 1745 條、key 一致）。
- `app/src/test/java/app/tiviate/player/ResolvePrewarmTest.kt`（新增）：解析器判定、TTL、淘汰與 LRU 上限用例。
- `CHANGELOG.md`：補本條逐檔說明。

未編譯、未實機驗證。已知風險：解析出的地址可能短時效或單次有效，預熱後換台太慢會過期（TTL 3 分鐘兜底，失敗自動回退原地址）；解析器若回 200 播放清單本體而非跳轉，不快取、照原路徑播放。

### 2026-12-29 即時翻譯關閉同步與殘字修復

用戶實機回報：播放底部菜單關閉語音翻譯後翻譯字幕卡住不消失，右側即時翻譯菜單沒有跟著關閉。根因是底部按鈕與設定「啟用播放音訊辨識」只切 aiLiveSubtitles，設定「翻譯字幕」是另一個開關 aiSubtitles，覆蓋層在 aiSubtitles 開著時繼續顯示舊譯文且無人清除。逐檔：

- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：底部「即時翻譯」改主開關，aiLiveSubtitles 與 aiSubtitles 同步寫入；關閉立即 LiveCaptions.clear()＋subtitleTranslator.clear()。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：設定辨識開關同為主開關同步兩 key、關閉清覆蓋層與進行中任務；「翻譯字幕」單獨關閉也清譯文覆蓋層。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：live 由開轉關的邊緣清除辨識/譯文覆蓋層，不留殘字（碎片緩衝與待翻譯任務由 clear 一併取消）。
- `CHANGELOG.md`：補本條逐檔說明。

未編譯、未實機驗證。

### 2026-12-29 國內盒子分支一鍵檢測閃退修復

用戶實機回報：cn-box 編譯成功、手機安裝、OPUS 模型已下載完畢，按即時翻譯「一鍵檢測」app 閃退。根因（用真模型在桌面 ORT 1.32 實跑驗證）：merged decoder 在 step≥1 回傳的 present.*.encoder 形狀是垃圾值 (0,8,1,64)，原代碼每步把 encoder KV 一併替換，step 2 餵回去 ORT native 層出錯崩潰；encoder KV 只在 step 0 有效，之後必須保留 step 0 的。逐檔：

- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：解碼迴圈只替換 decoder KV，encoder KV 保留 step 0 的（被替換的張量照常 close）；translate() 把 Throwable（含 UnsatisfiedLinkError/OutOfMemoryError 等 Error）轉成帶原因的 IOException 並清 engine 可重試、EventLog 記錄；engine() 建立前先 System.loadLibrary("onnxruntime") 探測、建立失敗關閉已開的 session 不留半成品快取。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：一鍵檢測、播放 flush、本地→大模型 fallback 鏈的 catch 從 Exception 擴到 Throwable（CancellationException 照常拋），檢測失敗顯示錯誤類別＋訊息並記 EventLog，播放失敗走 60 秒暫停/fallback 不閃退。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：一鍵檢測 launch 加最後防線 try/catch Throwable＋finally 復位 testing，失敗在原位顯示原因。
- `CHANGELOG.md`：補本條逐檔說明。

未編譯未實機驗證；桌面以真模型驗證修後貪心解碼可完整產出譯文。

### 2026-12-28 國內盒子分支編譯錯誤修復

用戶 Run cn-box workflow #1 回報 LocalTranslation.kt:390 Unresolved reference 'clone'（ORT 1.32 OnnxTensor 無 clone 方法）。逐檔：

- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：present.* KV 張量改用自寫 cloneTensor（複製 floatBuffer＋shape 建新張量）脫離 Result，解碼邏輯不變。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 國內盒子分支：OPUS-MT 本地翻譯，不靠 Google（未推送）

用戶原話：「增加一个分支，用于国内盒子不能下谷歌的语音翻译」。本分支（xivimate-cn-box）完全去掉 ML Kit/Google 依賴，本地離線翻譯換 OPUS-MT 英→中 ONNX 模型（Helsinki-NLP，CC-BY-4.0，onnx-community 匯出）在盒子本機以 ONNX Runtime 1.32.0 推論；後端仍叫「本地離線翻譯」預設，fallback 本地→自定義大模型，碎片合併/快取/三模式不變。第一版僅英→中（簡體輸出，繁體目標 ICU 轉繁）；其他方向明示不支援走大模型。模型六檔合計 249,525,652 bytes（約 238 MiB，decoder int8 仍 184 MiB 因詞嵌入未量化），大小/SHA256 以 HF API LFS oid 查證寫入 manifest 校驗。取得兩路：設定頁從 HuggingFace 下載到 filesDir/opus-mt-en-zh/（進度百分比、失敗清半成品），或手動放 Download/Xivimate/models/opus-mt-en-zh/ 同名檔案（U 盤/手機傳入，大小+SHA256 校驗後直接用，刪除模型不刪手動檔）。貪心解碼 merged decoder KV cache、禁 pad、單句 4 秒逾時走 fallback。未編譯、未實機驗證（N1 32 位效能/記憶體、HF 國內可達性、手動路徑權限待測）。逐檔：

- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：整檔重寫。刪 ML Kit 實作，換 OPUS 模型 manifest（六檔大小/SHA256）、HF 下載/手動路徑偵測與校驗、ONNX encoder+merged decoder 貪心解碼（KV cache、use_cache_branch、4 秒 deadline）、英→中方向閘門與源語言判定、ICU 轉繁、模型狀態流（下載百分比/手動就緒/失敗原因）。
- `app/src/main/java/app/tiviate/data/ai/SentencePiece.kt`：新增。自寫 SentencePiece ModelProto protobuf 解析與 unigram Viterbi 分詞/detokenize（byte fallback、未知字元合併），不引入第三方 tokenizer 庫；precompiled_charsmap 未實作（全形/相容字元分詞可能不同）。
- `app/src/main/java/app/tiviate/AppGraph.kt`：啟動時 LocalTranslation.init(filesDir, http)。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：即時翻譯 Caption 改 OPUS/不靠 Google 說明；模型行改下載百分比、約 238 MB 與手動路徑 caption、手動就緒狀態（不可刪手動檔），刪粵語/語言對舊邏輯。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：翻譯後端說明改 OPUS 英→中、約 238 MB、手動路徑、無 Google 服務。
- `gradle/libs.versions.toml`／`app/build.gradle.kts`：刪 com.google.mlkit:translate，換 com.microsoft.onnxruntime:onnxruntime-android 1.32.0（armeabi-v7a/minSdk 24 實檔確認；sherpa 靜態連結不衝突）。
- `app/src/main/AndroidManifest.xml`：移除 ONNX Runtime telemetry provider。
- `app/proguard-rules.pro`：ML Kit 註解換 ONNX Runtime。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：刪 ML Kit 時代 Caption/粵語/30 MB 文案，加 OPUS Caption、下載百分比、手動就緒、238 MB 手動路徑簡繁譯文；兩表各 1743 條、key 一致。
- `app/src/test/java/app/tiviate/data/ai/SentencePieceTest.kt`：新增解析/分詞/detokenize/未知字元/byte fallback 測試（手工 protobuf bytes）。
- `app/src/test/java/app/tiviate/data/ai/LocalTranslationTest.kt`：改英→中方向判定與模型 manifest 完整性測試。
- `NOTICE`：加 ONNX Runtime（MIT）與 OPUS-MT 模型（CC-BY-4.0）標示。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 去掉免費翻譯後端，只留本地＋自定義大模型（未推送）

用戶原話：「去掉免费的语音翻译，都不好用」。照做：翻譯後端只保留「本地離線翻譯」（預設）與「AI 服務」（自定義大模型），Google／有道／Bing／DeepL／騰訊／MyMemory 六個免費網頁後端全部移除，設定頁後端列表只剩兩項。播放 fallback 鏈改為本地（4 秒逾時）→自定義大模型（AI 服務已設定時）→全部失敗走既有 60 秒暫停；本地模型未下載且沒設大模型時字幕譯文空白暫停重試，不再偷偷走免費。舊安裝存的免費後端名稱讀不到對應枚舉，自動落回本地離線。碎片合併、重複句快取、一鍵檢測只測所選後端、三模式不變。未編譯、未實機驗證（手機已實測本地模型可用；盒子/電視未測）。逐檔：

- `app/src/main/java/app/tiviate/data/ai/TranslationBackend.kt`：新增，枚舉只剩 LOCAL_OFFLINE 與 AI（原在 FreeTranslation.kt，隨該檔刪除搬出）。
- `app/src/main/java/app/tiviate/data/ai/FreeTranslation.kt`：整檔刪除（六個免費端點實作與 targetCode 無呼叫者）。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：fallback 鏈刪 Google 免費一級，改本地→自定義大模型，EventLog 文案同步；when 只剩本地/AI 兩分支 exhaustive；檔頭與 test() 註解更新。
- `app/src/main/java/app/tiviate/data/Settings.kt`：後端欄位與 defaults 遷移註解更新（舊存值落本地的行為本來就有：enumOr 找不到回 LOCAL_OFFLINE）。
- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：檔頭註解刪免費後端與 Google 免費 fallback 說法，改本地失敗切自定義大模型。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：翻譯後端說明改只留本地＋自定義大模型、無免費後端。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：即時翻譯 Caption 改新文案（本地優先、失敗切自定義大模型、無免費網頁後端、碎片合併/快取保留）。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：刪六個免費後端名稱與舊混合 Caption 譯文，加新 Caption 簡繁譯文；兩表各 1743 條、key 一致。
- `app/src/test/java/app/tiviate/data/ai/FreeTranslationTest.kt`：隨 FreeTranslation 刪除一併刪。
- `app/src/test/java/app/tiviate/data/ai/SubtitleTranslatorTest.kt`：cache key 後端區分斷言改用 AI 後端。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 混合模式編譯錯誤修復（二）

用戶重新 Run v4 回報 FreeTranslation.kt:173 Syntax error: Expecting a top level declaration。根因 targetCode 函數多一個 `}`（第 72 行），object 提前關閉、檔尾 `}` 成孤兒。逐檔：

- `app/src/main/java/app/tiviate/data/ai/FreeTranslation.kt`：刪 targetCode 多餘的 `}`，邏輯不變。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 混合模式編譯錯誤修復

用戶 Run v4 回報 compilePhoneReleaseKotlin 失敗：SubtitleTranslator.kt:238 Unsupported escape sequence（正規化 Regex 字串裡 `\]` 在 Kotlin 字串是非法跳脫）。逐檔：

- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：`normalize` 的標點 Regex 中 `\]` 改為 `\\]`，其餘邏輯不變；已掃描本輪新檔無其他非法跳脫。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 即時翻譯混合模式：預設本地＋fallback 鏈＋碎片合併＋重複句快取（未推送）

用戶拍板混合模式：「預設本地翻譯，失敗才切免費或自定義大模型；同時把碎片字幕合併成完整句子再翻譯，並快取重複句」。照做：翻譯後端預設改本地離線（defaults_version 8→9 一次性遷移把既有安裝後端設為本地一次、手機電視都套用，之後用戶改回免費/AI 不再被覆蓋）；播放中本地失敗（模型未下載、弱盒子逾時、不支援語種）依序切 Google 免費→自定義大模型（AI 服務，含 OTHER OpenAI 相容與 Ollama，僅已設定時嘗試），每級失敗寫 EventLog 原因與下一級，全部失敗才走既有 60 秒暫停；一鍵檢測仍只測所選後端本身（本地只測本地、AI 只測 AI、免費只測該免費，不 fallback）。本地單句逾時由 10 秒收緊到 4 秒，弱盒子本地卡住即切 fallback，不拖字幕。碎片合併在 SubtitleTranslator 層（頻道字幕與 live final 都受益，不動辨識邏輯）：正規化（多行/多餘空白合併、標點間距修正）、滾動字幕重疊去重（新行含舊行或以舊行尾部重疊開頭只接新部分）；上一句未以句末標點結束時先等 700ms 等下一碎片合併成完整句再翻，合併上限 220 字元／總等待上限 2.5 秒先到先翻，完整句或長句立即翻，逾時翻現有內容不讓僅譯文長時間空白；原文顯示合併後完整句與譯文配對，三模式（僅譯文不閃原文、雙語原文上譯文下、僅原文不發請求）不變。重複句快取 key＝正規化文本＋後端＋目標語言＋辨識包，容量 400→1000，命中直接顯示不呼叫後端。誠實邊界：本地模型仍需在設定頁手動下載一次（約 30MB/語言），未下載時播放自動走 fallback 鏈；未編譯、未實機驗證，不宣稱盒子跑得動或效果已提升。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：aiTranslationBackend 預設與 read() fallback 改 LOCAL_OFFLINE；turnOnNewDefaults defaults_version 8→9，version<9 一次性把後端設為本地（手機電視都套用，之後改回不覆蓋）。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：混合 fallback 鏈（本地→Google 免費→AI 服務，逐級 EventLog，AI 翻譯抽共用函數供 AI 後端與 fallback 共用，test() 只測所選後端）；碎片合併（正規化、完整句判定、重疊合併純函數，700ms 窗口／220 字元／2.5 秒上限，原文顯示合併句配對，clear/applySettings 清緩衝）；快取 key 加後端＋目標語言＋辨識包、容量 1000。
- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：單句翻譯逾時 10 秒→4 秒（逾時走 fallback 鏈）；檔頭註解更正預設本地與混合 fallback 說明。
- `app/src/main/java/app/tiviate/data/ai/FreeTranslation.kt`：註解更正 LOCAL_OFFLINE 為預設後端（混合模式），刪「預設仍 GOOGLE」舊說法。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：翻譯後端設定說明改混合模式（預設本地、失敗切免費/自定義大模型、碎片合併、重複句快取）。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：即時翻譯 Caption 改混合模式說明（預設本地、失敗切 Google 免費與自定義大模型、碎片合併、重複句快取）。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：新 Caption 簡繁譯文，刪被取代的舊 Caption key，兩表 key 一致。
- `app/src/test/java/app/tiviate/data/ai/SubtitleTranslatorTest.kt`：新增正規化、完整句判定、重疊合併（滾動字幕/含舊行/重複尾/CJK/標點/連字號）、cache key 區分後端/語言/辨識包斷言；defaults 遷移在 DataStore 內、無單元測試基礎設施，未測。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 輕量本地離線翻譯（ML Kit，未推送）

用戶回報免費語音翻譯不好用，拍板先給 Xivimate 加輕量本地翻譯。辨識本來就是 sherpa-onnx 本地運行，弱的是翻譯後端；新增「本地離線翻譯」後端（列表首位，既有存值與預設仍 Google 不變）：ML Kit on-device Translation，模型首次在設定頁手動下載（每種語言約 30 MB、英文內建、電視有線網路不要求 Wi-Fi），之後離線翻譯不用網路不用 key。播放中本地失敗或模型未下載時靜默 fallback Google 免費並寫 EventLog，字幕不中斷；一鍵檢測只測本地、失敗如實顯示不 fallback。源語言依辨識包＋文字系統判定（假名→日、諺文→韓、漢字→中、拉丁依包或英文），已是目標語言直接回原文；繁體目標用 ML Kit zh 模型譯後以平台 ICU 轉繁體；粵語辨識無 ML Kit 模型，設定頁明示不支援。誠實邊界：模型首次下載需聯網且 Google 模型服務可達，Google 服務被擋或缺失的盒子/電視下載會失敗；未編譯、未實機驗證，不宣稱 N1/電視可用。逐檔：

- `app/src/main/java/app/tiviate/data/ai/LocalTranslation.kt`：新增。ML Kit 模型下載/刪除/查詢（RemoteModelManager，英文內建不下載、不要求 Wi-Fi）、語言對 Translator 快取與換對關閉、Task 以 suspendCancellableCoroutine 包裝（不新增 coroutines-play-services 依賴）、翻譯 10 秒逾時、模型未下載拋明確 IOException 不偷偷下載、語言映射/源語言判定/已是目標語言/設定頁源語言純函數、zh-Hant 映射 zh＋ICU Simplified-Traditional 轉換（失敗回原文）、StateFlow 模型狀態（未下載/下載中/已就緒/失敗）。
- `app/src/main/java/app/tiviate/data/ai/FreeTranslation.kt`：TranslationBackend 新增 LOCAL_OFFLINE（"Local offline translation"）放首位、預設仍 GOOGLE；FreeTranslation.translate 對 LOCAL_OFFLINE 明確拋錯；targetCode 補 LOCAL_OFFLINE 分支保持 exhaustive。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：LOCAL_OFFLINE 分派 LocalTranslation（源語言依 aiLiveSubtitlePack）；播放中失敗靜默 fallback Google 免費＋EventLog 記錄；test() 一鍵檢測 allowLocalFallback=false 只測本地；字幕三模式邏輯未動。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：即時翻譯段後端選本地離線時顯示下載/刪除本地翻譯模型 NavRow（appScope 真執行、離開設定不中斷、caption 顯示未下載約 30 MB/下載中/已就緒離線可用/失敗原因，源語言依辨識包＋目標語言，粵語明示不支援）；免費後端 Caption 文案提及本地離線。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：新增本地離線翻譯、下載/刪除/下載中、模型狀態、粵語不支援與新 Caption 簡繁譯文；刪除被取代的舊免費後端 Caption key。
- `gradle/libs.versions.toml`：新增 mlkitTranslate 17.0.3 版本與 mlkit-translate 函式庫（com.google.mlkit:translate）。
- `app/build.gradle.kts`：新增 implementation(libs.mlkit.translate)；minSdk 24 相容（ML Kit translate 要求 API 21+）。
- `app/proguard-rules.pro`：註明 ML Kit AAR 自帶 consumer R8 rules，不需 app 側 keep。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：翻譯後端設定說明補本地離線翻譯（模型一次下載約 30 MB/語言、之後免網路）。
- `app/src/test/java/app/tiviate/data/ai/LocalTranslationTest.kt`：新增語言映射（含 zh-Hant→zh、yue 不支援）、繁體判定、源語言判定、已是目標語言直回、設定頁源語言、英文模型內建斷言。
- `app/src/test/java/app/tiviate/data/ai/FreeTranslationTest.kt`：補 LOCAL_OFFLINE targetCode 斷言。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 字幕三模式嚴格分流（未推送）

用戶實機回報：選「僅保留譯文」時畫面先英文一句、再中文一句，不是僅譯文；要求雙語原文在上譯文在下、僅原文只顯示原文。根因兩處：顯示層 live+翻譯時 `translated ?: heard` 把辨識原文當譯文未到時的填充；翻譯器 onCues 在翻譯中／失敗暫停時把原文塞進譯文流（頻道字幕路徑同樣先閃原文），AI 後端空回覆／工具回覆還把原文當譯文發佈並快取。修法：譯文流只放真譯文（翻譯中、失敗、僅原文模式一律 null），顯示層抽純函數 subtitleDisplayLines 按模式嚴格分流——僅譯文只出真譯文、未到就空白永不先閃原文；雙語原文上譯文下，譯文與產生它的 final 段配對（不配下一段 partial），等待時 partial 先在上行顯示、譯文到後落在下行，同文只顯示一次；僅原文只出原文且不再發翻譯請求（省後端呼叫）。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：text 改真譯文專用流（翻譯中／失敗暫停／僅原文模式為 null，不再塞原文）；onCues 僅原文模式跳過翻譯請求；AI 後端空回覆／工具回覆改拋錯，不再把原文當譯文發佈與快取。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：刪 `translated ?: heard` 原文填充；新增純函數 subtitleDisplayLines 三模式嚴格分流（僅譯文空白等待、雙語原文上譯文下且 final 配對、僅原文單行），覆蓋層改用其結果。
- `app/src/test/java/app/tiviate/ui/player/SubtitleDisplayModeTest.kt`：新增三模式斷言（僅譯文未到空白不閃原文、雙語配對與等待、同文去重、僅原文單行、無翻譯時辨識字照常）。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 裝置解碼快照持久保留 30 天（未推送）

用戶定案：第一個頻道檢測，其他頻道用快照，快照能保留幾天就保留幾天。照做並修正貼來骨架兩處：有註冊元件不等於可開（MStar/MTK 元件永不開 MediaCodec、無元件 Media3 無 AVS2 畫面，兩者都走系統播放器；真正可開元件如晶晨才走 Media3 硬解）；tunneling 不按 SDK 版本猜，只認選中元件自己宣告 tunneled playback。快照 DeviceCodecProfile 持久化到 filesDir（原子寫入、損壞/版本不符自動重探）：首次需要路線的頻道探測註冊表＋韌體 XML＋SoC 身份＋EventLog 運行結果一次並存檔；其他頻道與之後每次啟動直接套用快照，不再探測註冊表/XML。保留 30 天；韌體指紋（Build.FINGERPRINT/廠商/型號/硬體/裝置/主板/產品/SDK＋SoC 屬性）改變即提前失效重探，OTA 後不吃舊答案；時鐘倒退超過一天也不信任。運行結果每進程合併一次（出圖/失敗次數取大、最快毫秒取小，日誌清除不抹除已證明證據），決策改變寫回快照但不延長探測日期。自檢頁改顯示快照年齡/保留期/路線/tunneling 宣告，開頁不再重探。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/DeviceCodecProfile.kt`：新增。DeviceCodecProfile 快照（元件/SoC/XML 宣告與檔案/tunneling 宣告/原生可用/四項路線決策/理由/運行統計/指紋/探測時間）、CodecProfiler（30 天保留、新鮮度判定、routeForAvs2 快照決策、URL 編碼行格式 encode/decode 損壞回 null）。
- `app/src/main/java/app/tiviate/player/RouteSelfCheck.kt`：init(filesDir)；deviceProfile 改快照優先（新鮮直接套用＋合併日誌證據，過期/指紋變/無快照才 refreshProfile 全探測並存檔）；mergeRuntime 純函數；snapshot()；lines 加 snapshot 行；deviceLines 開頁不重探、顯示快照年齡與路線。
- `app/src/main/java/app/tiviate/TiviateApp.kt`：啟動時 RouteSelfCheck.init(filesDir)。
- `app/src/test/java/app/tiviate/player/RouteSelfCheckTest.kt`：新增快照編解碼往返與損壞回 null、30 天保留/到期/指紋失效/時鐘倒退、MStar/MTK 元件不開 MediaCodec 與可開元件走 Media3、運行證據合併不抹除斷言。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 補韌體 XML 宣告探測（media_codecs*.xml，未推送）

三路線自檢的路線2 原本只看註冊表（MediaCodecList 對第三方 App 可見的元件），缺中間一層：韌體宣告表。兩層可以不一致——XML 宣告了 AVS2 元件但註冊表看不到，是被過濾／私有，第三方仍開不了；XML 與註冊表都沒有，AVS2 完全在韌體私有路徑。補上：讀 /vendor/etc、/odm/etc、/system/etc、/product/etc 下 media_codecs*.xml（performance 表只引用元件不算宣告、跳過；單檔上限 2MB、讀不到計數不崩、每進程快取一次），解析 AVS2 解碼器宣告（舊寫法 type="video/avs2" 與新寫法子元素 Type、廠商 MIME 拼法、元件名自帶 avs2 都算；通用 video/avst 單獨不算、編碼器與註解掉的宣告不算）。自檢頁路線2 新增掃描檔數、宣告元件與所在檔案、XML 對註冊表結論四種（宣告但未註冊＝filtered/private 只走系統播放器／宣告且已註冊／兩層都無＝韌體私有／XML 無宣告但已註冊以註冊表為準／無表可讀＝unknown 以註冊表為準）。自動套用的 AutoProfile 理由同步 sharpen：宣告但未註冊時明示該證據；宣告本身永遠不讓命名解碼器兜底變可用、不讓 AVS2 改走 Media3——能不能開只由註冊表決定。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/RouteSelfCheck.kt`：新增 XmlEvidence 與純函數 xmlEvidence（解析宣告表文字，兩種寫法／廠商拼法／別名、排除編碼器與註解、去重）；deviceXmlEvidence 讀四個 etc 目錄的 media_codecs*.xml（跳 performance、限大小、快取）；autoProfile 加 xml 參數（宣告未註冊時理由明示，判定不變）；lines 路線2 加 XML 掃描／宣告／對照結論行；refreshProfile 與 deviceLines 接入。
- `app/src/test/java/app/tiviate/player/RouteSelfCheckTest.kt`：新增兩種寫法與排除項（編碼器／註解／hevc／avst）、宣告但未註冊仍 native-only 且命名兜底不可用、無宣告與無表可讀兩種結論行斷言。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 自檢結果自動提取並套用到播放器（未推送）

用戶問：自動提取運行結果數據？自動添加到播放器裡面？照做：三路線自檢的證據不再只給截圖看，播放器自己提取、自己套用，不用人工回報。提取三路證據——SoC 身份（Build＋ro.board.platform 等屬性）、AVS2 元件註冊（無元件／MStar-MTK 元件／可開元件）、EventLog 運行結果（原始組播出圖/失敗次數、原生出圖次數與最快毫秒）——合成 AutoProfile，每進程提取一次並寫一行 EventLog「auto route profile applied: ...（證據）」，自檢頁打開時重新提取。套用四處：①局域網組播優先閘門改用 profile（外貿固件身份全隱藏但無 AVS2 元件也命中，不再只靠 SoC/解碼器名；組播實播出圖可證明、連續失敗 2 次且從未出圖則撤銷，連已知 AVS2/AVS3 也改 http 優先）；②識別 AVS2 且無元件或 MStar/MTK 元件時系統播放器專走（全局原生關也一樣，Media3 本來就無 AVS2 畫面）；③該類頻道不可用時靜默重試原生、不閃錯誤卡；④原生失敗後不再交 Media3 兜底（無元件交過去也出不了圖）。自檢頁新增「Auto-applied by the player」段顯示套用結論與運行統計。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/RouteSelfCheck.kt`：新增 RuntimeEvidence／AutoProfile、純函數 autoProfile（證據優先序：組播實播證明＞連續失敗撤銷＞SoC/MStar 元件/無元件判私有固件）與 runtimeEvidence（挖 EventLog 組播嘗試→出圖/失敗配對、原生出圖毫秒）、deviceProfile 快取提取＋EventLog 記錄、refreshProfile；lines 加 Auto-applied 段、路線1 組播結論改依 profile；deviceLines 開頁重新提取。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：新增 autoAvs2NativeOnly(kind)；avs2NativeFirst、不可用靜默重試、兩處 Media3 兜底判定改用 profile；startNative 組播優先閘門改 profile.multicastFirstFirmware 且 multicastProvenBad 時整體不組播優先。
- `app/src/test/java/app/tiviate/player/RouteSelfCheckTest.kt`：新增無元件隱藏 SoC、可開元件維持 Media3、運行證據證明/撤銷、EventLog 挖掘配對、Auto-applied 行斷言。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-28 無 ADB 三路線自檢（未推送）

TCL C3Q 外貿機沒辦法 ADB，EventLog 在電視上又無入口（Send logs 整組只在手機版），SoC 是否命中、AVS2 元件是否註冊、走哪條路線全看不到。新增設定→播放→Decoder「AVS2 三路線自檢（無需 ADB）」唯讀頁，一頁截圖全包括：路線1 系統播放器原生（全局原生開關、mtk-mstar-soc yes/no、Build 四欄位與 ro.board.platform/ro.hardware/ro.product.board 原始值、組播優先結論）；路線2 Media3 公共庫＋晶片硬解（AVS+/AVS2/AVS3 已註冊元件名或 none registered、MStar/MTK 守衛結論、命名解碼器開關及無元件時明示無效）；路線3 連結形態（udpxy 已設定覆蓋本地代理／未設定用內建本地代理、rtp2http 還原組播、加擾剝除）；加最近 12 行路線相關事件（已清理、無串流網址）。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/RouteSelfCheck.kt`：新增。三路線純函數格式化＋裝置快照（探測 AVS 元件名、SoC 判定、最近事件過濾），唯讀不開解碼器、不改設定。
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：新增 socIdentityLines()，回傳 Build 欄位與三個系統屬性原始值供自檢頁顯示。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：Decoder 組命名解碼器開關下加自檢 NavRow 與全屏捲動對話框（電視版，焦點落頂部、Close 關閉）。
- `app/src/main/assets/i18n/zh.json`／`zh-Hant.json`：自檢標題、說明、Close 簡繁譯文。
- `app/src/test/java/app/tiviate/player/RouteSelfCheckTest.kt`：新增 C3Q 無元件、MStar 守衛＋udpxy、事件過濾上限斷言。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 TCL C3Q 外貿版 SoC 屬性保險（未推送）

C3Q 與雷鳥鵬7 2025 同為 MT9653，上一輪 MT9653 規則本來適用；但外貿固件 Build.BOARD 常是通用值，真實平台只寫在 ro.board.platform=mt5879，只看 Build 四欄位可能漏判、首調又先試慢 http 單播等判定（3 秒以上出圖）。修正：isMtkMStarSoc 除 Build.HARDWARE/DEVICE/BOARD/PRODUCT 外，反射讀 ro.board.platform／ro.hardware／ro.product.board 一併判定；純函數支援追加屬性參數。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs.kt`：isMtkMStarSoc 純函數加 properties 參數（預設空，舊呼叫相容）；裝置版反射讀三個系統屬性（失敗該項略過），連同 Build 四欄位判定。
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：新增 C3Q 場景斷言（Build 通用值＋ro.board.platform=mt5879 命中）與非 MTK 屬性否定例。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 MT9653（雷鳥鵬7 2025）AVS2 組播直達修正（未推送）

鵬7 2025（75S386C Pro-J）用 MT9653＝聯發科 Pentonic 700，屬 MStar 被聯發科收購後的同一條 TV 晶片線，但固件元件命名是 c2.mtk.*／OMX.MTK.*，且往往不給第三方 App 註冊獨立 AVS2 MediaCodec 元件，selectedDecoderName(AVS2) 為 null。舊 isMStarDecoder 只認 omx.ms.*／c2.ms.*／mstar，startNative 的 mStarAvs2Firmware 判定恒為 false，首調 kind==null 時原始組播優先閘門不打開，仍先試慢 http 單播／本地代理、等判定才切組播（3 秒以上出圖）。修正：isMStarDecoder 擴展覆蓋 MTK 命名，新增 isMtkMStarSoc 按 Build.HARDWARE/DEVICE/BOARD/PRODUCT 識別 MT9653/9652/9679/5895 等 SoC，multicastFirst 閘門改「解碼器名命中或 SoC 命中」，全局原生（電視預設開）下首調未知編碼的局域網台也直接把原始 rtp/udp 組播交系統 MediaPlayer。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs.kt`：isMStarDecoder 擴展 omx.mtk.*／c2.mtk.*／mediatek／mtk；新增 isMtkMStarSoc（四欄位純函數＋Build 讀取版，token 含 mt9653/mt9652/mt9679/mt5895/mt5879 等）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：multicastFirst 閘門改解碼器名命中或 TvAvs.isMtkMStarSoc()；診斷日誌傳入 SoC 結果。
- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：nativeAvs2Diagnosis 新增 mtk-mstar-soc=yes/no。
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：新增 MTK 元件與 MT9653 SoC 斷言（含非 MTK／全 null 否定例）。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：診斷斷言加 mtk-mstar-soc=yes。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 頻道面板改左610／中680／右650（效果圖核准，未推送）

用戶核准效果圖比例：左側頻道列 610、中間 EPG 時間表 680、右側視頻預覽 650（合計 1940，效果圖寬基準）。換算 960dp 電視設計畫布為左約 302dp／中約 336dp／右約 322dp（上一版 440/750/730 即 220/375/365）：左列大幅加寬（台名含台標可容約 10 個漢字）、中間收窄、右側預覽收窄，預覽高度維持右欄 60%（324dp）、ZOOM 填滿不變，PlayerScreen 預覽窗沿用同一組數字自動跟隨。分組顯示時同比例（分組／頻道／預覽），預覽欄寬兩級一致不跳動；無時間表時中間份額併入頻道列。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：TvChannelPanelLayout 比例改 610/680/650（LEFT=610/1940、MIDDLE=680/1940，右欄取餘數），分組顯示／隱藏兩級與無時間表分支同步，檔頭註解更新；previewHeight 維持右欄高 60% 不變。
- `app/src/test/java/app/tiviate/ui/player/ChannelPanelLayoutTest.kt`：斷言改約 301.86/336.49/321.65dp 與新比例說明，預覽高度斷言不變。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 AVS2 換台三處瓶頸修正（未推送）

對照 70e314b 核查：①記憶形態架空原始組播優先（nativePictureUrls 把慢 http 排回組播前）②1.5 秒無畫判定短於 AVS2 GOP（1-2 秒）誤殺 ③MStar 兜底閘門誤放行已知非 AVS2/AVS3 編碼。修正：multicastFirst 時原始組播恒定優先；有兜底形態時 prepare/render 判定改 1.5s/2.5s；MStar 兜底限定 kind==null；onVideoSizeChanged 僅未 rendering 時重綁 surface；面板停留預覽 350ms→220ms。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 nativeAttemptOrder 純函數；nativeLanMulticastFirst 兜底加 kind==null；nativeAttemptTimeouts 有兜底改 1.5s/2.5s；onVideoSizeChanged 重綁加 !rendering 守衛。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：startNative attempts 改用 nativeAttemptOrder。
- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：電視版停留自動預覽 350ms 改 220ms。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：判定斷言改 1.5s/2.5s，新增 nativeAttemptOrder 斷言。
- `app/src/test/java/app/tiviate/player/Avs2CodecFallbackTest.kt`：修 Long/Int 位運算編譯錯誤（toInt 後再 and/shl）。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 Xivimate AVS2 局域網出圖優化（未推送）

用戶回報局域網 AVS2 至少 3 秒才出圖。定位：全局原生換台時編碼未辨識（kind=null），舊閘門只在已識別 MStar AVS2 時才原始組播優先，rtp2http 單播／本地代理 http 形態先試，黑屏有聲要等滿 3 秒無畫判定才切原始組播；原始 rtp/udp 連結也先被本地代理改寫成 http。改為：已知 AVS2/AVS3 一律原始組播優先；全局原生開啟且固件有 MStar AVS2 解碼器時，未知編碼的局域網組播台也原始組播直達系統播放器（DIYP 形態），http 單播／代理保留為唯一靜默兜底；有兜底形態等候時 prepare／無畫判定縮短為 2.5 秒／1.5 秒（無兜底維持 8 秒／3 秒）；頻道面板電視版停留自動預覽 600ms 縮為 350ms。加擾剝除台不走原始組播（避免加擾流回來）；DASH/DRM/回看/點播/外掛字幕/軟解/外部播放器閘門與 MStar AVS2 不開 MediaCodec 守衛不變；普通台在非 MStar 固件仍 http 優先。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 nativeLanMulticastFirst（已知 AVS2/AVS3 或全局原生+MStar AVS2 固件時原始組播優先）與 nativeAttemptTimeouts（有兜底形態 2.5s/1.5s、無兜底 8s/3s）純函數；NativeAvsPlayer.start 新增 prepareTimeoutMs/renderTimeoutMs 參數（預設原值），判定訊息改秒小數。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：startNative 的 derived 同時涵蓋 rtp2http 還原組播與原始 rtp/udp 連結（加擾台除外），multicastFirst 改用新閘門（補上 kind=null 首調），attempts 去重，依兜底形態是否等候傳短判定，出圖日誌加換台起算毫秒。
- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：電視版頻道面板停留自動播放 debounce 600ms 改 350ms。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：新增 lanMulticastFirstAndFastVerdict 斷言新閘門與短判定。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 頻道面板改左440／中750／右730（取代360/800/760，未推送）

用戶改定比例：左側頻道列 440、中間 EPG 時間表 750、右側視頻預覽 730（1920 寬基準，合計 1920）。換算 960dp 電視設計畫布為左 220dp／中 375dp／右 365dp（上一版 360/800/760 即 180/400/380，左列放不下 8 個漢字）：左列加寬 40dp，扣 logo（38dp）與間距／內距後台名約容 8 個漢字；中間收窄 25dp、右側預覽收窄 15dp，預覽高度維持右欄 60%（324dp）、ZOOM 填滿不變，PlayerScreen 預覽窗沿用同一組數字自動跟隨。分組顯示時同比例（分組／頻道／預覽），預覽欄寬兩級一致不跳動；無時間表時中間份額併入頻道列。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：TvChannelPanelLayout 比例改 440/750/730（LEFT=440/1920、MIDDLE=750/1920，右欄取餘數），分組顯示／隱藏兩級與無時間表分支同步，檔頭註解更新；previewHeight 維持右欄高 60% 不變。
- `app/src/test/java/app/tiviate/ui/player/ChannelPanelLayoutTest.kt`：斷言改 220/375/365dp 與新比例說明，預覽高度斷言不變。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 頻道面板左360／中800／右760（效果圖核准，未推送）

用戶核准效果圖比例：左側頻道列 360、中間 EPG 時間表加寬到 800、右側視頻預覽 760（1920 寬基準）。換算 960dp 電視設計畫布為左 180dp／中 400dp／右 380dp（原 30/30/40 即 288/288/384）：中間時間表明顯加寬、左列收窄、右側預覽寬度基本不變（384→380dp）、預覽高度維持右欄 60%（324dp）大預覽。分組顯示時同比例（分組／頻道／預覽），預覽欄寬兩級一致不跳動；無時間表時中間份額併入頻道列。注意：左列 180dp 扣 logo 與內距後實際約容 4–5 個漢字（原 288dp 約 8 字），長台名會省略，待實機確認是否接受。只改 tiviate-custom 一棵樹；無翻譯分支未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：TvChannelPanelLayout 比例改 360/800/760（LEFT=360/1920、MIDDLE=800/1920，右欄取餘數），分組顯示／隱藏兩級與無時間表分支同步，檔頭註解更新；previewHeight 維持右欄高 60% 不變。
- `app/src/test/java/app/tiviate/ui/player/ChannelPanelLayoutTest.kt`：斷言改 180/400/380dp 與新比例說明，預覽高度斷言不變。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 全局原生解碼（DIYP 模式）開關（回退版上，未推送）

用戶要求學 DIYP：全局固定走系統原生鏈，一次 setDataSource 交給系統 NuPlayer／固件私有解碼鏈，換台不辨識編碼、不學習試錯。把既有「換台優先強制使用系統播放器」（forceNativeAvs2）升級改名為「全局原生解碼（DIYP 模式）」（設定→播放→解碼，僅電視版顯示；電視預設開、手機預設關，與回退版既有預設一致，不改變既有行為）：開啟時所有直播頻道不論編碼，換台直達系統播放器、不先經 Media3 demux 辨識，失敗靜默交 Media3、不彈錯誤卡；關閉時 Media3 優先，僅已學頻道與 MStar AVS2 走原生。既有閘門全保留：DASH/MPD、DRM、回看、點播、外掛字幕、軟解、外部播放器模式不走原生，MStar AVS2 守衛不變，手機版不啟用。舊存值 force_native_avs2 遷移沿用（新 key global_native_decoding 優先、舊 key 唯讀遷移、下次存檔移除），用戶已存的開關值不丟。只改 tiviate-custom 一棵樹；無翻譯分支未回退、這次不動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：AvsPrefs.forceNativeAvs2 改名 globalNativeDecoding（預設電視開／手機關不變）；新 key global_native_decoding，read() 無新值時讀舊 key force_native_avs2 遷移、edit() 寫新 key 並移除舊 key；turnOnNewDefaults 版號 5 步驟改寫新 key；SYNC_LOCAL 新舊兩 key 都留本機（備份仍保留）。
- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：判定函數 forceNativeAvs2 改名 avs2ViaGlobalNative、參數 forceSwitchOn 改名 globalNativeOn；檔頭與 nativeLiveFirst 註解改寫為全局原生（DIYP 模式）語意與行為邊界；診斷日誌 force-system-player= 改 global-native-decoding=。判定邏輯不變。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：呼叫點改新欄位／函數名，註解同步新語意；已學頻道表不再被開關閘住（啟動與存檔設定到達時一律恢復、切換開關不清、persistNativeAvs2 一律保存），使關閉時僅已學／MStar AVS2 直達原生、其餘 Media3 優先。換台原生優先、失敗靜默交 Media3、DASH/DRM/回看/點播/外掛字幕/軟解/外部播放器閘門不變。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：開關行改名「Global native decoding (DIYP mode)」、tag 改 setting_global_native_decoding、說明文案改寫開／關行為與閘門；仍在電視版解碼組內，手機版不顯示。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：登記 id 改 setting_global_native_decoding，標題與說明同步新文案，Change.Switch 改綁 globalNativeDecoding。
- `app/src/main/assets/i18n/zh.json`：標題「全局原生解码（DIYP 模式）」與新說明簡體譯文（舊文案條目移除）。
- `app/src/main/assets/i18n/zh-Hant.json`：標題「全局原生解碼（DIYP 模式）」與新說明繁體譯文（舊文案條目移除）。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：測試改新欄位／新 key（舊 key 不再寫入、兩 key 都 sync-local）；新增 globalNativeReadsTheOldStoredValue（舊 key 開／關遷移沿用、新 key 優先、存檔移除舊 key）；既有預設遷移測試改名並沿用舊 key 存值情境。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：改新函數／欄位名與診斷字串 global-native-decoding=，everyLiveZapNativeFirst 改名 globalNativeEveryLiveZap；閘門斷言不變。
- `CHANGELOG.md`：補本條逐檔說明。

### 2026-12-27 回退到 db542b4（v4 #10，用戶實測版）

用戶要求 Xivimate 代碼回退到截圖 v4 #10（`db542b4`，phone/tv 32/64-bit）。回退其後 29 個提交：三產出 phone/tv/box、自定義大模型、codec-first/全格式秒開、DIYP 原生、安全 X-02..X-05、隔行/逐行識別、啟動閃退防護等一併退掉，回到 phone/tv。`.github/workflows/` 未動（推送工具不能改 workflow），回退後 Run v4。逐檔：

- `CHANGELOG.md`：還原 db542b4 版並補本條回退逐檔說明。
- `app/build.gradle.kts`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/AssistantTest.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/PhoneFeaturesTest.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/PhoneRelease0918Test.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/PlayerExtrasTest.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/Release087Test.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/Release090Test.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/Release091Test.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/Release0925Test.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/Release0926Test.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/Release0928Test.kt`：還原 db542b4 版。
- `app/src/androidTest/java/app/tiviate/SubtitlesTest.kt`：還原 db542b4 版。
- `app/src/main/assets/i18n/zh-Hant.json`：還原 db542b4 版。
- `app/src/main/assets/i18n/zh.json`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/TiviateApp.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/ChannelRepository.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/EventLog.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/Logs.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/PhoneLink.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/PlaylistRepository.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/Settings.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/ai/Assistant.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/ai/FreeTranslation.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/ai/McpTools.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/ai/SettingsExtras.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/backup/DeviceSyncManager.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/db/Migrations.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/db/TiviateDatabase.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/record/StreamRecorder.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/stalker/StalkerPortal.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/sync/EpgSyncer.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/sync/HttpClients.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/sync/PlaylistSyncer.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/data/update/UpdateChecker.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/HlsAsTsDataSource.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/LiveBuffer.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/MulticastProxy.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/NeighborWarm.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/PlayerController.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/Recovery.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/SmbDataSource.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/TsScrambleFilter.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/TsSegmenter.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/TvHdr.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/AppRoot.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/components/ChannelLogo.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/images/Images.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/organise/ContextSheet.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/player/PlayerViewModel.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/player/VideoHost.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：還原 db542b4 版。
- `app/src/main/java/app/tiviate/ui/settings/SyncSection.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/EventLogTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/PhoneLinkTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/ai/AiSubtitlesTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/ai/McpServerTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/ai/McpToolsTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/ai/RetiredModelTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/backup/BackupTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/record/StreamRecorderTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/stalker/StalkerOwnLinkTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/sync/UrlDigestLoginTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/sync/UrlLoginTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/data/update/UpdateCheckerTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/player/LiveBufferTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/player/Media3EngineTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/player/NeighborWarmTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/ui/ImageClientTest.kt`：還原 db542b4 版。
- `app/src/test/java/app/tiviate/ui/UiLogicTest.kt`：還原 db542b4 版。
- `tools/ai/settings_catalogue.py`：還原 db542b4 版。
- `README.md`：db542b4 之後新增，回退刪除。
- `app/src/box/AndroidManifest.xml`：db542b4 之後新增，回退刪除。
- `app/src/main/java/app/tiviate/data/PlaybackGate.kt`：db542b4 之後新增，回退刪除。
- `app/src/main/java/app/tiviate/player/StartupMetrics.kt`：db542b4 之後新增，回退刪除。
- `app/src/test/java/app/tiviate/data/PlaybackGateTest.kt`：db542b4 之後新增，回退刪除。
- `app/src/test/java/app/tiviate/data/sync/BoundedGuideTest.kt`：db542b4 之後新增，回退刪除。
- `app/src/test/java/app/tiviate/player/ProxySessionTest.kt`：db542b4 之後新增，回退刪除。
- `app/src/test/java/app/tiviate/player/SmbIdleCacheTest.kt`：db542b4 之後新增，回退刪除。
- `app/src/test/java/app/tiviate/player/StartupMetricsTest.kt`：db542b4 之後新增，回退刪除。

### 2026-12-27 上游新 issues #213/#214 修復

上游 Amitk2108/tiviate 新 open issues：#213 節目列表當前節目應居中、節目結束自動跳下一節目應自動居中、節目詳情彈窗顯示異常；#214 背景一段時間回前台直播卡頓跳幀。#215（webOS IPK）為平台功能請求、非 Android 缺陷，未做。已本地修改、未推送、未編譯（本機無 JDK/Gradle daemon 連不上）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/guide/ChannelProgrammes.kt`：新增 LazyListState.centerOnItem，按實際 viewport 與行高量測捲到正中，取代猜「上方留 2 行」；換台等新 layout 落地再量測，同台換節目且下一節目已在畫面上時平滑 animateScrollBy；頭尾不足時捲到最接近中央。
- `app/src/main/java/app/tiviate/ui/phone/PhoneHome.kt`：ThisChannel 以當前節目 id 為 key，開啟/換台立即居中，節目結束下一節目開始時平滑自動居中（now 每 30 秒 tick）；用 id 非 index，避免 EPG 重載 index 位移誤捲。
- `app/src/main/java/app/tiviate/ui/phone/PhoneGuide.kt`：ProgrammeDetails 原被塞進影片下方 Column、被列表 weight(1f) 擠成細縫，改包進自己的 Dialog window；內容加 verticalScroll、按鈕列改 FlowRow 換行、標題/簡介不再截斷、空白簡介不佔位。
- `app/src/main/java/app/tiviate/player/ForegroundReturn.kt`（新）：純判定 shouldRefreshLiveOnForeground 與門檻 FOREGROUND_REFRESH_AWAY_MS=15_000，離開 ≥15 秒才刷新。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：新增 refreshLiveAfterForeground，可 seek 直播窗口 seekToDefaultPosition 跳直播邊緣丟舊緩衝，不可 seek（TS/FLV、原生播放器）走 goLive 新連線；寫 EventLog 一行。DASH/DRM/回看守衛不碰。
- `app/src/main/java/app/tiviate/player/PlayerController.kt`：新增 onForegroundReturn，VOD/回看/無當前頻道跳過，轉交引擎。
- `app/src/main/java/app/tiviate/MainActivity.kt`：onPause 記 pausedAtMs，onResume 算離開時長觸發刷新；onStop 非背景播放（已停播會 retune）清計時、進 PiP 清除、multi-window 回焦點不刷新。
- `app/src/test/java/app/tiviate/player/ForegroundReturnTest.kt`（新）：門檻與 DASH/DRM/回看/VOD/暫停/倒退/恢復中/軟解 fallback 排除測試。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 菜單名改「即時翻譯」

用戶要求影視與 Xivimate 的即時語音與字幕翻譯菜單改名「即時翻譯」（簡體即时翻译），簡單明瞭。英文同步縮短為 Live translation。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：一級菜單/分組標題鍵改 Live translation。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：各設定所屬分組名改 Live translation。
- `app/src/main/assets/i18n/zh.json`：Live translation 譯「即时翻译」，移除重複鍵。
- `app/src/main/assets/i18n/zh-Hant.json`：Live translation 譯「即時翻譯」，移除重複鍵。
- `app/src/test/java/app/tiviate/data/ai/SettingsCatalogueTest.kt`：分組名斷言同步。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 即時語音翻譯預設關閉（舊安裝一次性遷移關）

用戶要求影視與 Xivimate 都預設即時語音翻譯關閉。Xivimate 新裝本來就預設關（aiLiveSubtitles=false）；舊安裝若存下開啟，遷移 defaults_version 7→8 一次性改關（手機版與電視版都套用），之後用戶再打開不再被關閉。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：turnOnNewDefaults 遷移版號 7→8，一次性把 ai_live_subtitles 設為 false；新裝預設本來就是關、未改。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：新增遷移單測（新裝預設關、defaults_version 7 存開啟一次性改關且不重複）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 原生換台優化：播放器複用、surface 保持、鄰台預熱、快速取消舊嘗試

用戶回報江西 AVS2 能播了，但換台不穩定、做不到 DIYP 那樣幾乎絲滑換台出畫面。根因形狀：此前每次換台都 release 系統 MediaPlayer 再新建、surface 先交回 Media3 再被原生路線搶回，兩次顯示面交接都是廠商固件上的競態與延遲；鄰台預熱只有 DNS 且等 3 秒；黑屏靜默重試要等 2–5 秒才再試。修法：系統播放器實例跨換台複用（reset 不 release，reset 失敗才新建；失敗路徑仍 release，黑屏重試仍是全新播放器）、換台 park 保留實例與 surface/holder 不交回 Media3（新台走 Media3 路線時才釋放並交回）、舊嘗試 session 遞增即刻取消（回調失效、reset 斷連）、鄰台預熱加裸 TCP 預連（不發 HTTP 請求、不開串流會話，單連接供應商不受影響；組播不預加入）且提前到出畫後 1.5 秒、連按換台跟隨延遲 250→120ms、無畫判定 4→3 秒、prepare 超時 20→8 秒、靜默重試等待 2–5 秒縮到 0.6–1.5 秒（SERVER_DIED 仍 10 秒不重入崩潰的 mediaserver）。DASH/DRM（N1 MPD）不動，手機版不動。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證；絲滑與否以 TCL 實機連續換台手感為準。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 live/park()（取消舊嘗試、保留實例與 surface）；start() 複用既有 MediaPlayer（reset，失敗才新建）；active 改 live 且實例存在；無畫判定 4→3 秒；prepare 超時 20→8 秒。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：play() 換台 park 原生播放器而非 stopNative 交回 surface（走 Media3 時 startCurrent 才釋放交回）；startNative 不再 stop 已 idle 的 Media3、不再重複把 view 設 null；靜默重試預設延遲 2→0.6 秒、各失敗路徑 5→1.5 秒（SERVER_DIED 10 秒不變）、不可用頻道重試 5→2 秒。
- `app/src/main/java/app/tiviate/player/NeighborWarm.kt`：新增 endpointOf/endpointsToWarm/preconnect（裸 TCP 連接即關、不發 HTTP、組播不預連）。
- `app/src/main/java/app/tiviate/ui/player/PlayerViewModel.kt`：鄰台預熱 3→1.5 秒並加 TCP 預連；連按換台跟隨延遲 250→120ms。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：無畫判定斷言同步 3 秒。
- `app/src/test/java/app/tiviate/player/NeighborWarmTest.kt`：新增 endpoint 埠/預設埠/組播不預連斷言。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 修建置錯誤：Media3Engine Unresolved reference 'label'（611、2010）

Compile Kotlin first 閘門報 Media3Engine.kt:611、2010 Unresolved reference 'label'：兩處事件日誌用了不存在的 label 變數（label 只定義在 startNative 內）。兩處 kind 都已確定非空（611 在 kind != null 判斷內、2010 在 kind ?: return false 之後），改用 kind.label，行為不變。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：611、2010 兩處日誌 `${label}` 改 `${kind.label}`。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 所有換台先原生解碼（系統播放器/TCL 私有庫）、失敗靜默換庫不彈卡、畫面縮小再修

用戶要求所有換台讀取優先原生解碼調 TCL 私有庫、失敗再公共庫，並回報遼寧台換貴州台出現無法觀看錯誤、換台先彈無法播放後出畫、畫面縮小。覆蓋檢查缺口：此前只有 AVS2（強制開關/MStar/已學頻道）先走系統播放器，未知頻道先經 Media3 demux 識別才切換；換庫後切回直達 Media3 不再先私有庫；nativeUnavailable 換台 fail-fast 直接彈卡；原生啟動不計 startCount，上一台非同步 failover 的錯誤卡可落到新台；surface 尺寸在 layout 前檢查（仍是預覽尺寸）所以縮小修復沒落地。修法：電視版直播換台（面板/指南預覽、全屏上下換台、Try again、回直播同一入口）一律先交系統 MediaPlayer 走固件私有解碼，不等 codec 識別，失敗靜默換 Media3 公共庫（本輪內不彈回，下一台/切回重新先原生）；MStar AVS2 永不換 Media3（HAL 崩 mediaserver）改靜默重試，SERVER_DIED 延遲靜默重試，兩庫都失敗靜默循環重試不彈卡；出畫即清錯誤狀態，上一台的 stale 給卡被擋。例外不變：DASH/DRM（N1 MPD 不動）、回看/VOD、外掛字幕、軟體/外部解碼模式、FLV/Stalker、直播回看緩衝開啟時保持 Media3 路線；手機版不動；多畫面仍 Media3 硬解優先。畫面縮小：layout 完成後（layout listener＋post）與 surfaceChanged 時恢復佈局尺寸。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：開關文件改所有直播換台原生優先；新增純函數 nativeLiveFirst（電視+開關+直播+非 DASH/DRM/外掛字幕+連結形狀）與 nativeMedia3FallbackAllowed（未知 codec/AVS3/AVS2 靜默換庫，MStar/SERVER_DIED/關開關/本輪已換拒絕）。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 kind 無關的 nativeLiveEligible；記住 bound SurfaceView，surfaceChanged 時尺寸與佈局不同即 setSizeFromLayout 恢復全屏（layout 後時序）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：play() 換台入口所有合格直播先 startNative（已學帶 kind、未知通用路線），換庫記憶不跨台；startNative kind 可空（通用標籤 Live、通用資格、通用學習 nativeLiveChannels、出畫清卡、啟動計 startCount 擋上一台非同步 failover 落卡）；stopNative 通用路線也還 surface 給 Media3；nativeFailed 備援連結/加擾剝除/全新播放器/靜默重試擴到通用路線，失敗靜默換 Media3，MStar/SERVER_DIED/命名解碼失敗改靜默重試；tracks 識別與 startCurrent 的 fail-fast 彈卡改靜默重試；gaveUp 兩庫都失敗靜默循環（DASH/DRM 不進此路）；showIssue 原生出畫時擋 stale 卡；Try again/回直播先原生；開關切換清通用學習。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：原生路線尺寸恢復改 layout listener＋post（layout 後檢查），不再在 composition 時用預覽尺寸判斷。
- `app/src/main/res/values/ids.xml`：新增 native_size_listener id（layout listener 一次性標記）。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：開關名稱/說明改「換台優先強制使用系統播放器」、所有直播先私有庫失敗靜默換 Media3 不彈卡、DASH/DRM/回看保持 Media3。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：同一名稱/說明同步（設定目錄/MCP）。
- `app/src/main/assets/i18n/zh.json`：開關名稱與說明簡體譯文同步。
- `app/src/main/assets/i18n/zh-Hant.json`：開關名稱與說明繁體譯文同步。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：新增 everyLiveZapNativeFirst 真值表與通用靜默換庫斷言（未知 codec/AVS3 可換，MStar/SERVER_DIED/關開關/本輪已換/AVS+ 拒絕）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 AVS2 4K 樣本不能播放：AV3A 音軌加擾，原生路線剝除加擾流重試

用戶上傳 AVS2 3840x2160 50fps 樣本（87MB、19 秒）說不能播放，其他 13 個 4K 正常。查樣本特殊之處：三條軌——AVS2 視頻（stream_type 0xD2、Main10 profile 0x22、3840x2160p50、明文）、AC-3 5.1（明文）、AV3A/Audio Vivid（0xD5＋av3a 註冊描述符）——但 AV3A 的全部 4495 個 TS 包 transport_scrambling_control 為 2/3（奇偶密鑰加擾），無 PES 前綴、無 AATF 同步，載荷是密文；ffprobe 只認得視頻與 AC-3。代碼此前完全沒有加擾處理：Media3 的 AV3A reader 見不到幀同步、該軌為空，但整條 TS 交給固件系統播放器時，它可能選中宣告的 Audio Vivid 軌並整體失敗，明文畫面與 AC-3 跟著不能播。修法不動已正常路線：系統播放器直接連結失敗後（SERVER_DIED 除外），每頻道一次改走本地代理剝除加擾包、並把加擾流從 PMT 移除（改 section 長度與 MPEG CRC）後重試；記住該頻道，之後原生嘗試直接走過濾版，「Try again」清除回到直連優先。本地模擬剝除後 ffprobe 只剩 AVS2 3840x2160＋AC-3 5.1。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TsScrambleFilter.kt`（新）：TsScrambleFilter 流式過濾（丟加擾包、PAT 認 PMT PID、PMT 重寫移除加擾 ES 並修 CRC、其餘逐字節透傳、任意分塊）＋TsScrambleProxy 本地代理（http/https 帶頻道 headers、file/content 本地讀、Range 跳讀）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：原生失敗後加擾剝除重試（每頻道一次、SERVER_DIED 不重試）、scrambleFilteredKeys 記住頻道使後續原生嘗試直走過濾版、換台/stop 停代理、Try again 清除標記。
- `app/src/test/java/app/tiviate/player/TsScrambleFilterTest.kt`（新）：樣本形狀 PAT/PMT（AVS2＋AC-3＋加擾 AV3A）丟包與 PMT 移除＋CRC 校驗、明文流逐字節透傳（含分塊）、加擾位偵測。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 全面審計同類可空型別編譯錯誤：介面放寬根治＋workflow 快速編譯閘門

用戶問總出現 Argument type mismatch（可空型別傳給非空參數）能否避免。審計結論：本次 build log 只報 Media3Engine 兩處，代表同一 module 其餘主源碼已通過型別檢查；靜態掃描近期改動 59 檔的可空傳參，命中皆為 smart-cast／同名 overload／遮蔽的非空局部變數等誤報，無其他真缺口。根治改介面而非逐處打補丁：TvAvs 三個常被可空 kind 呼叫的查詢改接受 Kind?（null 回 null/false），之後任何呼叫端傳可空 kind 都不再編譯失敗；Media3Engine 兩處安全呼叫簡化回直傳。另在 workflow 加快速編譯閘門：SDK 裝好後、FFmpeg/sherpa 長編譯前先跑 phone/tv Kotlin 編譯，同類錯誤幾分鐘內暴露、不再等原生編譯完。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs.kt`：isSoftwareForced／selectedDecoderName／avsTunnelingSupportedFor 參數 Kind→Kind?，null 安全回 false/null/false，既有非空呼叫行為不變。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：2210、2300 兩處 kind?.let 安全呼叫簡化為直傳 selectedDecoderName(kind)。
- `build-tiviate.yml`（用戶檔案，不在 repo 推送清單）：Install SDK 後新增 Compile Kotlin first 步驟（compilePhoneReleaseKotlin＋compileTvReleaseKotlin），需用戶重新上傳覆蓋後生效。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 修建置錯誤：Media3Engine TvAvs.Kind? 型別

建置 log 兩處 Argument type mismatch（Media3Engine.kt:2210、2300，phone/tv 都失敗）：kind 為 TvAvs.Kind?，直接傳給要求非空 Kind 的 TvAvs.selectedDecoderName。改 kind?.let { TvAvs.selectedDecoderName(it) }，kind 為空時解碼器名為 null，mStarAvs2NativeOnly 本就接受可空、回 false，行為不變。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：2210、2300 兩處 selectedDecoderName 改安全呼叫。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 字體大小預設中（電視版，舊安裝再套用一次）

用戶要求字體大小預設中。檢查結果：電視版（手機版同）新裝預設本來就是中（FontSize.MEDIUM），且 defaults_version 2 遷移已在舊安裝一次性設過中；但已跑完該遷移、之後存下其他字體的現有安裝不會再被套用。補遷移 defaults_version 6→7：電視版舊安裝存下的字體大小一次性改回中，之後用戶再改不再被覆蓋；手機版不動（預設本來就是中）。節目指南獨立字體（guideFontSize，未設時跟隨主字體）未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：turnOnNewDefaults 遷移版號 6→7（電視版一次性把 font_size 設為 MEDIUM；新裝預設本來就是中、未改）。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：新增遷移單測（新裝預設中、defaults_version 6 存大字一次性改中且不重複、手機不動）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 顯示頻道號碼預設關閉（電視版）

用戶要求這些設置作預設，並補充顯示頻道號碼預設關閉。電視版「顯示頻道號碼」改為預設關（手機版維持預設開、不動）：新裝無存值時不顯示號碼；遷移 defaults_version 5→6，電視版舊安裝存下的開啟一次性改關，之後用戶再打開不再被關閉。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：AppSettings.showChannelNumbers 預設改電視版關/手機開、read() 無存值同預設；turnOnNewDefaults 遷移版號 5→6（電視版一次性關閉該開關）。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：新增遷移單測（新裝電視預設關/手機開、舊版開啟一次性關閉且不重複、手機不動）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 AVS2 預設先調私有庫（系統播放器），失敗再換 Media3 公共庫

用戶確認設置方向：預設優先啟動調用 TCL 私有庫、播放不成功再換公共庫。電視版「AVS2 強制使用系統播放器」改為預設開（手機版維持預設關）：AVS2 頻道 demux 識別後先交系統 MediaPlayer 走固件私有解碼（如 TCL），失敗（格式/無畫判定用完、或系統播放器打不開源）不再直接彈錯誤卡，改換 Media3 公共庫接手（完整聲音與軌道），在本輪運行內記住該頻道、切回來直達 Media3 不再坐黑屏等私有判定，Try again 清除後私有庫重新領先；demux 再識別 AVS2 不會把頻道彈回私有庫造成循環，Media3 也無解碼器時給誠實錯誤卡而非黑屏有聲。例外守衛不變：MStar AVS2（TCL）永不換 Media3（其 MediaCodec HAL 開了就崩 mediaserver，仍只走系統播放器＋可選命名解碼器第二級）、SERVER_DIED 不重試不換庫、已出畫過的已學頻道維持靜默重試不彈卡（TCL 顯示面競態）；未學頻道且 Media3 在後等待時私有判定縮短（全新播放器重試 3→1 次、取消靜默輪次），免得非 MStar 盒子黑屏近一分鐘才換公共庫。遷移：defaults_version 4→5，電視版舊安裝存下的關閉一次性改開，之後用戶關掉不再被打開，手機版不動。命名解碼器開關仍預設關、只在 Media3 不能接手時（MStar）才輪到。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：AvsPrefs.forceNativeAvs2 預設改電視版開/手機關、read() 無存值同預設；turnOnNewDefaults 遷移版號 4→5（電視版一次性打開該開關）。
- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：文件改電視版預設開；新增純函數 avs2Media3FallbackAllowed（AVS2＋非 SERVER_DIED＋開關開＋非 MStar＋本輪未換過）與 nativeNoPictureRetryLimit（Media3 等待時 1 次、否則 3 次）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：新增 media3AfterNativeKeys 本輪記憶；avs2NativeFirst 對已換庫頻道不再彈回私有庫；nativeFailed 未學頻道縮短判定（重試上限/取消靜默輪次）、格式與打不開源失敗改 startMedia3AfterNativeFailure 換 Media3（記頻道、清學習/不可用、緩衝狀態、日誌記 falling back to Media3）；Media3 無解碼器時錯誤卡；Try again/解碼模式變更/開關切換清除記憶；出畫清除記憶；persist 註解同步。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：開關說明改電視版預設開、私有庫先行失敗換 Media3，註解同步。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：同一說明同步（設定目錄/MCP）。
- `app/src/main/assets/i18n/zh.json`：說明簡體譯文同步。
- `app/src/main/assets/i18n/zh-Hant.json`：說明繁體譯文同步。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：預設斷言改電視開/手機關；新增遷移單測（新裝預設、舊版關閉一次性打開且不重複、手機不動）。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：預設測試改電視版開；新增 avs2Media3FallbackAllowed 真值表（MStar/SERVER_DIED/開關關/已換過/非 AVS2 全拒）與重試上限斷言。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 解碼預設：原生硬解優先，不行再換 Media3 公共庫

用戶要求優先預設硬件原生解碼、不行再換公共庫讀取。檢查結果：電視版新裝預設本來就是原生硬解，但該模式原為嚴格「只用硬解、不兜底」——晶片沒有該格式硬解、硬解開不了或凍結時直接失敗；舊安裝存下的平台順序預設也不會遷移。改為原生硬解優先＋Media3 兜底：選擇器把晶片解碼器排最前、Media3 其餘解碼器排後（decoder fallback 已開，硬解缺席/初始化失敗自動換下一個），凍結/卡住/卡頓的軟體逃生在該模式開放，FFmpeg/libdav1d/libvpx 擴展渲染器不再被剝除（排在 MediaCodec 之後）；tunneling 查詢仍只給硬解（軟體不能 tunneling），DV/基礎層/AVS/多畫面同規則。遷移：defaults_version 3→4，電視版存有舊平台順序預設（或未存）一次性遷到原生硬解優先，明確選的軟體/ExoPlayer/外部/系統檢視保留，之後改回平台順序不再被覆蓋；手機版不動（其選擇器本來就硬解優先、除非用戶偏好軟體）。菜單名稱改「優先使用原生硬體解碼器」。N1 MPD/DRM 路徑未動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：DecoderMode.HARDWARE 標籤改「Native hardware decoder first」；turnOnNewDefaults 遷移版號 3→4（電視版舊 DEFAULT/未存一次性遷 HARDWARE，外部播放器與明確選擇不動，來源/EPG 自動載入守衛同步收緊為 version<3）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：softwareFallbackAllowed 納入 HARDWARE；選擇器 DV/基礎層/AVS/一般分支硬解排前、Media3 其餘排後（tunneling 硬解限定），避免清單只在「始終軟體」保持空；卡頓與解碼器失敗的替代清單硬解優先、軟體可兜底；不再剝除軟體擴展渲染器。
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：刪除已無呼叫的 stripSoftwareVideoRenderers（嚴格只用硬解的剝除邏輯）。
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：多畫面同規則（硬解優先＋Media3 兜底、DV 基礎層排序、不再剝除軟體渲染器）。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：解碼菜單 HARDWARE 說明改硬解優先、Media3 接手；註解同步。
- `app/src/main/assets/i18n/zh.json`：名稱與說明簡體譯文同步。
- `app/src/main/assets/i18n/zh-Hant.json`：名稱與說明繁體譯文同步。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：新增遷移單測（新裝電視預設 HARDWARE、舊 DEFAULT 一次遷移且不重複、明確 SOFTWARE 不遷、手機不動）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 TCL AVS2 先彈無法播放後出畫、切台舊畫面縮小卡住

用戶視頻回報：AVS2 先彈無法播放錯誤卡、之後才出畫；切台時舊畫面縮小卡住。修法：靜默重試由已學頻道擴大到未學頻道（未學上限 2 輪、已學不設上限、SERVER_DIED 仍不重試），期間維持緩衝狀態、錯誤卡延遲到輪次用完才彈，未學頻道不再首輪就標記不可用；出畫/換台/Try again 重置輪次。切台 surface 尺寸恢復全屏：同一 holder 由面板預覽切全屏時原快路徑不查尺寸、buffer 停在預覽大小使舊畫面縮小，改尺寸真的不同才 setSizeFromLayout 恢復佈局尺寸並重交 surface，VideoSurface 原生路徑同查。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 NATIVE_UNLEARNED_SILENT_ROUNDS=2 與 nativeSilentRetryAllowed 純函數；attach 同 holder 快路徑加尺寸檢查與恢復日誌。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：nativeSilentRounds/pendingNativeKind、nativeFailed 未學頻道靜默重試分支（錯誤卡延遲）、silentNativeRetry 用 pending kind、play/Try again/出畫重置。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：原生路徑 holder 尺寸與佈局不同時 setSizeFromLayout 恢復全屏。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：nativeSilentRetryAllowed 真值表（未學有界、已學不限、SERVER_DIED 不重試）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 TCL AVS2 已學頻道黑屏：縮短無畫判定、自動重試、不彈錯誤卡

用戶回報只開「AVS2 強制使用系統播放器」、原本能解 AVS2，新進 app 選台黑屏出聲音 7-8 秒後彈錯誤。無畫判定由 prepared 後 10 秒縮短為 4 秒（固件會出畫通常聲音後兩秒內，久等只拖延真正能修顯示面競態的全新播放器重試）；同連結全新系統播放器重試由 1 次增至 3 次（備援連結形式仍先試）；已學頻道（出畫過學習/持久化/MStar 識別）黑屏不再取消學習、不標記不可用、不彈錯誤卡，改緩衝狀態下 2 秒後靜默重調、失敗 5 秒再試直至出畫，換台/Try again/stop 取消待定靜默重試。SERVER_DIED 仍不重試並彈錯（mediaserver 已崩）；未學頻道維持原判定與錯誤卡；第二級命名解碼器開關不變、預設關。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 NATIVE_RENDER_TIMEOUT_MS=4000（原 companion 10000）、NATIVE_NO_PICTURE_RETRIES=3、nativeLearnedSilentRetry 純函數（已學且非 SERVER_DIED）；prepared/resume 無畫超時改用新常數。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：同連結重試上限改 NATIVE_NO_PICTURE_RETRIES 並日誌記次數；nativeFailed 已學頻道分支（保留學習、緩衝無錯誤、2 秒靜默重調、起播失敗 5 秒再排）；play/Try again/stop 取消待定靜默重試。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：nativeLearnedSilentRetry 真值表與兩個常數斷言。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 頻道面板右欄：視頻窗占高度約 60%、下方台名與 EPG 詳情

用戶提出右側視頻口加大、占右欄約 60%，下面放電視台名稱與 EPG。電視版頻道面板右欄改為上下 60／40：960×540dp 設計畫布下視頻窗預留高 324dp（原 16:9 約 223dp），下方 216dp 放電視台名稱、節目名、時間、進度與簡介（標題改最多兩行、簡介照剩餘空間省略）。欄寬不變（30／30／40、左欄約 8 漢字）；視頻窗比 16:9 高，面板預覽改填滿窗口（ZOOM 裁左右兩邊、不拉伸變形），全屏仍用頻道自己的顯示模式。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：TvChannelPanelLayout 新增 previewHeight（設計高 60%），面板右欄預留改用它（原按右欄寬 16:9 推高）；ProgrammeDetailsUnderPreview 標題改最多兩行適應下方 40%。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：電視版面板視頻窗改同讀 previewHeight 定高（原寬度加 16:9 比例），預覽顯示模式改 ZOOM 填滿較高窗口、縮放固定 100%，全屏不變。
- `app/src/test/java/app/tiviate/ui/player/ChannelPanelLayoutTest.kt`：新增 previewHeight 單測（960dp 寬時 324dp、下方剩 216dp）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 頻道面板欄寬再調：左欄約 8 個漢字、預覽收窄、節目表加寬

用戶試過左欄約 10 個漢字後回報不行、右邊太寬，改試約 8 個漢字。電視版頻道面板兩級欄寬統一改為 30／30／40：一級分組／頻道／預覽、深一級頻道／節目表／預覽。960dp 設計寬下三欄為 288／288／384dp：頻道欄 336→288dp（扣 logo／間距／內邊距後名稱約 214dp、約容 8 個漢字，兩級同寬不跳動），節目表欄 192→288dp 加寬，右側預覽欄 432→384dp 收窄（預覽窗同讀此分割、自動跟隨，16:9 高度隨之縮小）。無節目表時同為分組／頻道／預覽 30／30／40，分組隱藏時頻道／預覽 60／40。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：TvChannelPanelLayout 兩級分割改 30／30／40（無節目表時分組隱藏 60／40），註解同步（左欄約 8 漢字、節目表加寬、預覽收窄）；PlayerScreen 預覽窗同讀此分割、自動跟隨。
- `app/src/test/java/app/tiviate/ui/player/ChannelPanelLayoutTest.kt`：欄寬單測更新為 960dp 兩級 288／288／384dp、頻道欄同寬、預覽欄兩級不變、三欄合計全寬。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 頻道面板左欄加寬：頻道名稱約顯示 10 個漢字

用戶更正：要加寬的是最左側頻道欄（名稱最多約 10 個漢字），右側預覽欄不變。電視版頻道面板深一級（分組隱藏）欄寬由頻道／節目表／預覽 25／30／45 改為 35／20／45：960dp 設計寬下頻道欄 240→336dp（與一級分組顯示時同寬、切換層級不跳動），扣 logo／間距／內邊距後名稱約有 262dp、約容 10 個漢字；節目表欄 288→192dp 讓出寬度，右側預覽欄維持 432dp 不變。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：TvChannelPanelLayout 深一級分割改 35／20／45，註解同步（左欄約 10 漢字、預覽寬度不變）；PlayerScreen 預覽窗同讀此分割、自動跟隨。
- `app/src/test/java/app/tiviate/ui/player/ChannelPanelLayoutTest.kt`：新增欄寬單測（960dp 兩級分割、頻道欄同寬、預覽欄不變、三欄合計全寬）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 TCL AVS2 切台黑屏有聲不穩定修復

TCL 上 AVS2 已能出畫、聲音正常，但切新頻道有概率黑屏只出聲音。查到四個切台競態缺口：原生播放器釋放時未先交還 surface（廠商顯示面異步釋放、壓到下一台）；每次切台 attach 都拆 holder 回調並無條件 setSizeFromLayout 重建 surface；surface 只在 prepare 前交一次，上一台顯示面未放完時新畫面掛不上；黑屏有聲（10 秒無 rendering-start）直接判 FORMAT、取消學習並標記頻道不可用，且出畫過的連結形式（原始組播／rtp2http 單播）沒記住、切回來重擲一次。修法：釋放前 setSurface(null)+reset；同一 holder 切台不拆不重建、尺寸真的不同才 setSizeFromLayout；prepared 後與首次拿到視頻尺寸時各重交一次 surface；出畫的連結形式按頻道記住（本輪運行）、切回優先試它、另一形式作備援（備援已試判定按形式分開，防重複嘗試）；黑屏有聲先同連結形式換一個全新系統播放器重試一次（每台一次、Try again 重置），仍無畫才判 FORMAT 取消學習。SERVER_DIED 不重試、N1 MPD 不動。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 nativeAttemptsPicturedFirst/nativeIsRawMulticast 純函數；attach 同 holder 快路徑（不拆回調、不重建 surface）、setSizeFromLayout 改尺寸真的不同才做；prepared 後 start 完與 onVideoSizeChanged 首次真尺寸時 reattachSurface 重交 surface；stop 清視頻尺寸監聽、setSurface(null) 交還顯示面、stop+reset+release。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：nativePictureUrls 記每頻道出畫連結形式、rendering-start 時學習、起播 attempts 出畫形式優先、第二形式作備援（備援起播按形式選 originalMulticastRetry/httpFallbackRetry 與已試判定）；nativeLastUrl 記當前形式；黑屏有聲 FORMAT 在備援用完後同形式全新播放器重試一次（nativeNoPictureRetries，play/Try again 重置），仍失敗才取消學習標記不可用。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：新增 picturedRouteFirstOnSwitchBack（出畫形式優先、無記錄/陌生連結保持原序、raw multicast 判定）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 即時語音翻譯與字幕：字幕顯示三檔、一鍵檢測、保存並應用、一級菜單加寬

菜單名稱改「即時語音翻譯與字幕」（簡體「即时语音翻译与字幕」），一級菜單寬度上限 230→320dp、額外留白 44→56dp，完整顯示不截斷。二級菜單最後補齊截圖三項且都真執行：字幕顯示雙語（預設）／僅譯文／僅原文（選擇對話框，播放疊加照模式顯示，舊雙語開關存檔自動遷移）；一鍵檢測目前翻譯配置與延時（用所選後端與語言真翻譯一句範例、繞過快取與失敗暫停、計時，結果常駐顯示可用毫秒與譯文或失敗原因）；保存並應用（整段寫回保存、清翻譯快取與失敗暫停、重啟辨識，播放中立即生效並顯示已保存）。順修免費後端時字幕軌翻譯被 AI 服務未選擋住的問題。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：新增 SubtitleDisplayMode（雙語/僅譯文/僅原文）與 aiSubtitleDisplayMode 欄位/key/讀寫，舊 ai_subtitles_bilingual 存檔遷移（開=雙語、關=僅譯文），寫入時雙語旗標與模式同步。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：新增 test()（真翻譯範例句計時、回成功/毫秒/譯文或失敗原因）與 applySettings()（清當前行、快取與失敗暫停）；translate 拆出帶設定參數的內部版供檢測共用。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：疊加字幕照顯示模式（雙語原文上譯文下、僅譯文、僅原文）；免費後端不需 AI 服務即可翻譯字幕軌。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：一級菜單加寬完整顯示長標籤；移除舊雙語開關列，後端說明後加字幕顯示（選擇對話框）、一鍵檢測（執行中/結果常駐）、保存並應用（寫回+清快取+重啟辨識+已保存提示）三列。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：雙語列換成字幕顯示/一鍵檢測/保存並應用三列登記（助手 open-only 不變）。
- `app/src/main/assets/i18n/zh.json`、`app/src/main/assets/i18n/zh-Hant.json`：菜單名改即時語音翻譯與字幕，新增字幕顯示三檔、檢測、保存並應用等簡繁文案。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 即時語音字幕二級菜單照影視截圖對齊＋免費翻譯後端

二級菜單照截圖：說明文、啟用播放音訊辨識開關、辨識語種（中英雙語預設）、語言包未下載（約大小）／下載／刪除、字幕翻譯語言、翻譯後端；各行開關關閉時仍顯示，辨識來源預設改本機。翻譯後端新增免 key 免費後端 Google（預設）／有道／Bing／DeepL／騰訊／MyMemory（照影視 FreeTextTranslation 非官方介面，可能限流/失效，失敗顯示辨識原文），另保留 AI 服務選項；免費後端不需 AI key 即時字幕也可翻譯。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/ai/FreeTranslation.kt`：新增 TranslationBackend 與六個免費後端請求/解析（Google gtx、MyMemory、有道、Bing edge token 快取、DeepL jsonrpc、騰訊 transmart）、各後端目標語言碼。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：後端非 AI 時走 FreeTranslation，AI 時原路徑不變。
- `app/src/main/java/app/tiviate/data/ai/LiveCaptions.kt`：免費後端時無 AI 服務也送翻譯。
- `app/src/main/java/app/tiviate/data/Settings.kt`：aiTranslationBackend（預設 Google）持久化；辨識來源預設改本機。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：二級菜單照截圖改名/常駐各行、翻譯語言與後端選擇對話框、免費後端說明。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：登記翻譯後端列、翻譯語言改名。
- `app/src/main/assets/i18n/zh.json`、`app/src/main/assets/i18n/zh-Hant.json`：簡繁新增對齊文案與後端名稱。
- `app/src/test/java/app/tiviate/data/ai/FreeTranslationTest.kt`：各後端語言碼單測。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 即時語音字幕和翻譯移到一級菜單（EPG 下面）

設定一級菜單在 EPG 下面新增「即時語音字幕和翻譯」（電視版順序：一般／播放清單／EPG／即時語音字幕和翻譯／外觀…；手機版同名入口），進去即 sherpa 本機辨識設定（即時字幕開關、來源雲端/本機、本地語言包、模型下載/取消/刪除、雲端語音模型）與字幕翻譯設定（AI 翻譯開關、雙語、譯文顏色、譯入語言）；這些列從 AI 助手區搬出、不再重複，AI 助手只留服務/key/模型與本地 AI 服務器。翻譯仍需 AI 服務（未選時頁面明示，本機辨識無 key 顯示原文）。一級菜單寬度上限放寬容納長標籤。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：新增 Section.LIVE_TRANSLATION（一級菜單 EPG 下、ClosedCaption 圖標、手機摘要開/關、二級標籤寬度）、LiveTranslationSection（搬入即時字幕與字幕翻譯全部列及語言包/譯入語言對話框）；AiSection 移除該區塊與不再用的 picking 狀態；一級寬度上限 180→230dp。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：搬移的 8 列 section 改登記「Live voice subtitles and translation」。
- `app/src/test/java/app/tiviate/data/ai/SettingsCatalogueTest.kt`：新區列入助手 open-only（不可代改）斷言。
- `app/src/main/assets/i18n/zh.json`、`app/src/main/assets/i18n/zh-Hant.json`：簡繁新增一級標籤、字幕翻譯標題與無 AI 服務提示等 4 條。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 本地 sherpa-onnx 即時語音翻譯（電視版優先）＋底部菜單翻譯開關

把影視（FongMi 自訂版）的本地 sherpa-onnx 即時語音翻譯移植進 Xivimate：設定→AI 助手→「根據聲音生成實時字幕」新增來源切換（雲端語音轉文字／本機辨識，預設雲端、現行為不變）與本地語言包（zh-en 預設、zh、yue 粵語 paraformer、en、fr、es、ja、de、ko），模型按需下載到 filesDir/asr/<modelId>（串流解 tar.bz2 只留 encoder/decoder/joiner/tokens、.part+rename+.complete、狀態未下載/下載中%/已就緒/失敗，失敗可重試、已就緒可刪除）。本地模式把既有 16k mono PCM 串流餵 sherpa OnlineRecognizer（endpoint 分段、partial 即時顯示、final 走既有 AI 字幕翻譯銜接；無 AI 服務/key 時顯示辨識原文，翻譯仍需 AI 服務）。sherpa 類全反射載入：無 workflow 注入 jar/so 也能編譯，缺運行庫或未下載模型時字幕行與事件日誌誠實報錯不崩、雲端路徑不受影響。電視版播放底部單行菜單在「設定」前新增「即時翻譯 開/關」按鈕（狀態可見、遙控可達、預設可見，既有存檔順序自動併入設定前，納入按鈕顯示/隱藏與排序設定；開關即時字幕會觸發播放器重建、短暫重新緩衝，同設定頁開關）。N1 MPD 路徑不動。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證；模型下載大（約 57 MB–1 GB，粵語約 1 GB 且吃效能）、首次建置要編 sherpa 兩 ABI 較久（之後快取）。逐檔：

- `app/src/main/java/app/tiviate/data/ai/SherpaModels.kt`：新增 LiveSubtitleSource（雲端預設/本機）、9 個語言包（同影視上游資產與大小）、模型管理器（StateFlow 狀態、單一下載、串流解包只留所需檔、進度、取消、刪除、舊 epoch 檔名相容）。
- `app/src/main/java/app/tiviate/data/ai/SherpaRecognizer.kt`：新增反射式 OnlineRecognizer 池與 session（transducer/paraformer 兩種 config 照影視參數：16k/80 維、greedy、endpoint 1.2s/0.6s/12s、執行緒數），缺 jar/so 丟 SherpaUnavailableException 誠實報錯。
- `app/src/main/java/app/tiviate/data/ai/LiveCaptions.kt`：本地模式串流餵 50ms 切片、partial 顯示尾段、endpoint/強制分段（160 字/4 秒）、短片段合併、語言包播放中切換、final 送既有 subtitleTranslator；雲端 6 秒分塊路徑原樣保留。
- `app/src/main/java/app/tiviate/data/Settings.kt`：aiLiveSubtitleSource（預設雲端）/aiLiveSubtitlePack（預設 zh-en）欄位與持久化；TV 預設按鈕列在設定前插入 option_live_translation（預設可見、隱藏集改 drop 8）、NEWER_CARDS 與 mergeCardOrder 保證既有存檔順序也落在設定前。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：即時字幕區塊移出 AI 服務條件（本地無 key 可用）；來源切換列、語言包選擇對話框、模型下載/取消/刪除列（真執行、進度與結果常駐、appScope 下載離開設定頁不中斷）、缺運行庫警告、雲端無服務/Claude 提示。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：電視版底部菜單「即時翻譯」按鈕（值顯示開/關、點擊切換 aiLiveSubtitles、本地缺運行庫/未下載模型/雲端無服務時 toast 指引）。
- `app/src/main/java/app/tiviate/ui/player/OptionsPanel.kt`：翻譯按鈕 Translate 圖標與「即時翻譯 開/關」標籤。
- `app/src/main/java/app/tiviate/ui/organise/Managers.kt`：按鈕顯示/隱藏排序清單加「Live translation」名稱。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：本地即時字幕不需 AI 服務即可疊加顯示；翻譯開啟時 partial 先顯示、final 譯文到達後替換。
- `app/src/main/java/app/tiviate/AppGraph.kt`：初始化 SherpaModelManager（filesDir＋http）。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：登記來源/語言包/模型下載三列（AI 助手區 open-only，助手不可代改）。
- `app/src/main/assets/i18n/zh.json`、`app/src/main/assets/i18n/zh-Hant.json`：簡繁各新增 28 條（來源、語言包、模型狀態、即時翻譯按鈕與提示）。
- `gradle/libs.versions.toml`、`app/build.gradle.kts`：commons-compress 1.28.0 依賴；app/libs/*.jar 注入點（workflow 放 sherpa jar，無 jar 也能編譯）。
- `app/proguard-rules.pro`：keep com.k2fsa.sherpa.onnx.**，防 R8 剝掉/改名反射與 JNI 類。
- `app/src/test/java/app/tiviate/data/ai/SherpaModelsTest.kt`：新增語言包解析/預設來源與語言包/下載 URL/paraformer 無 joiner/模型路徑/slot 與 int8 排名/已安裝判定/片段與 PCM 純邏輯測試。
- `app/src/test/java/app/tiviate/ui/organise/OptionCardsTest.kt`：預設可見列含即時翻譯（設定前）、clear channels 位置更新、既有順序併入與可隱藏測試。
- `build-tiviate.yml`（用戶檔案，不在 repo 推送清單）：加 sherpa-onnx v1.13.4 兩 ABI 編譯/快取/注入 jar+so、NDK 28.2、timeout 180、APK 內含 libsherpa-onnx-jni.so 驗證；需用戶重新上傳覆蓋到 GitHub 後再 Run，本地即時翻譯才有運行庫。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 AVS2 MediaCodec 第二級兜底（開關預設關）

用戶要求接上命名解碼器兜底：新增預設關閉開關「Try a named AVS2 decoder after the system player」（設定→播放→解碼）。系統播放器 FORMAT／10 秒無畫且 rtp2http 重試走完才啟：OkHttp 拉 http TS、自寫解複用（PAT→PMT 0xD2→PES）送命名固件組件（如 OMX.MS.AVS2.Decoder）到 PlayerView Surface，csd-0＋全尺寸 maxInputSize、普通 surface 不 tunneling、PTS 100/9 換算並按 PTS 配速、EOS flush 不丟尾幀。NETWORK 不進（走重連）、SERVER_DIED 絕不進（避免再崩 mediaserver）；無註冊組件日誌明示 no public route。只有視頻、無音頻/字幕/時移，事件日誌明示；每頻道每輪只試一次。N1 MPD 不變。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Avs2CodecFallback.kt`：新增 avs2CodecFallbackAllowed 純判定、Avs2TsDemuxer（PAT/PMT/PES、PTS）、Avs2CodecPlayer（OkHttp 拉流→命名 MediaCodec→Surface、配速、EOS flush、取消/釋放）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：nativeFailed FORMAT 分支在 rtp 重試耗盡後啟第二級兜底；codecFallbackActive 納入 tick/bindView/音軌清單守衛；stopNative/release 連帶停止；出畫/錯誤/結束狀態回報。
- `app/src/main/java/app/tiviate/data/Settings.kt`：AvsPrefs 加 tryNamedAvs2Decoder（預設 false）與 try_named_avs2_decoder key 讀寫。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：登記 setting_try_named_avs2_decoder。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：解碼組加開/關選擇列（預設關）。
- `app/src/main/assets/i18n/zh.json`、`app/src/main/assets/i18n/zh-Hant.json`：簡繁開關與說明文本。
- `app/src/test/java/app/tiviate/player/Avs2CodecFallbackTest.kt`：新增 gate 邊界、PTS 換算、PAT→PMT(0xD2)→PES 端到端與非 AVS2 忽略測試。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 AVS2 強制系統播放器開關＋學習表持久化

審計用戶上傳的 AVS2 原生補丁包（基於 226496f，git apply 乾淨套入）：核心原生路徑既有，兩個真缺口補上。新增預設關閉開關「Force system player for AVS2」（設定→播放→解碼），打開後 demux 一識別 AVS2 就直交系統 MediaPlayer，不再要求探測到 MStar 組件名；系統播放器真正出畫的頻道學習表持久化（native_avs2_channels，裝置本地、上限 512），重啟後直達原生，失敗移除、換解碼模式清空。既有 gate 全保留（電視版、非軟解/外部、無 DASH/DRM/回看/外掛字幕、rtp2http 組播優先、N1 MPD 不變），開關預設關不影響現有行為。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：新增 forceNativeAvs2 判定與 nativeAvs2Diagnosis 診斷日誌純函數。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：avs2NativeFirst 統一判定（開關或 MStar HAL）、學習表恢復/持久化回調、診斷日誌。
- `app/src/main/java/app/tiviate/player/PlayerController.kt`：onLearnedNativeAvs2 寫回 SettingsStore。
- `app/src/main/java/app/tiviate/data/Settings.kt`：AvsPrefs 嵌套類、force_native_avs2 與 native_avs2_channels 兩個 key、裝置本地分類。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：登記 setting_force_native_avs2。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：解碼組加開關列。
- `app/src/main/assets/i18n/zh.json`、`app/src/main/assets/i18n/zh-Hant.json`：簡繁文本。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：新增開關邊界與診斷測試。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：key 分類與讀寫往返測試。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 MStar AVS2 rtp2http 先直投原始組播、失敗再 http

TCL 實測 AVS2 黑屏有聲音：DIYP「原生」是把原始 rtp 組播 URL 交系統 MediaPlayer 出畫，rtp2http http 單播形固件私有鏈路不認出畫。原生路徑順序翻轉，只限 MStar AVS2 的 rtp2http 單播連結：先從路徑還原原始 rtp/udp 組播直投系統 MediaPlayer，失敗（setDataSource 拒絕／無畫超時／格式／網絡，SERVER_DIED 除外不重試已崩的 mediaserver）再試 http 單播一次；出畫後清除備援連結，之後串流結束不換路。非 MStar／AVS3 維持 http 先、無畫才重試原始組播；原始 rtp 改寫代理、DRM/DASH/回看/外掛字幕、N1 MPD 路徑不變。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：startNative 判定 MStar AVS2＋rtp2http 還原組播時首試原始組播（eligibility 按實際交出的 rtp 連結、deliberate raw 放行），http 單播存 nativeHttpFallbackUrl；新增 httpFallbackRetry 參數與 nativeHttpFallbackTried 防循環；同步拒絕與 nativeFailed（SERVER_DIED 除外）切 http 備援一次；rendering-start 出畫後清備援；事件日誌記首試組播 scheme/host/port 與切 http 備援。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 nativeRtp2HttpAttempts 純函數定嘗試順序（組播先／單播先／無組播單一連結）；originalMulticastFromRtp2Http 說明更新為 MStar AVS2 組播先行。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：nativeRtp2HttpAttempts 三種順序用例（MStar 組播先、其他單播先、無還原組播只單播）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 TCL AVS2 原生路徑有聲無畫修復

用戶實測 TCL AVS2 只有聲音沒畫面。查出三個真缺口：rtp2http 單播連結（http://host/rtp/239.x:port）不是我們的改寫、從未武裝原始組播重試，而 DIYP 正是播原始 rtp 組播出畫；Media3 先把 surface buffer 固定成串流尺寸 3840×2160，原生路徑只跳過後續 setFixedSize、未還原，固件私有路徑可能黑屏有聲；PlayerView 在 player=null（原生路徑狀態）時黑色 shutter 蓋住 surface，同樣讀作有聲黑屏。另 prepared 時 0×0 不再立即判死（廠商播放器可能 start 後才報尺寸），改由 10 秒無 rendering-start 超時判有聲無畫並觸發原始組播重試。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 originalMulticastFromRtp2Http 從 rtp2http 路徑還原原始組播；attach 時 holder.setSizeFromLayout 還原 Media3 的 4K fixed buffer 並記 surface 尺寸日誌；surfaceChanged 重交 surface 並記日誌；prepared 0×0 延後判定。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：startNative 對 rtp2http 單播武裝原始組播重試（無畫/失敗、SERVER_DIED 除外、只試一次）並記日誌；原生擁有 surface 期間 shutter 透明、stopNative/bindView 還原黑色。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：rtp2http 還原組播用例（正常/udp/非組播/已原始/壞端口）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 頻道面板欄寬調整（左側加大、預覽稍窄）

左側頻道欄稍微加大、頻道名保留顯示約 6 個字，右側預覽欄稍微窄點：分組顯示時三欄 20／35／45（分組／頻道／預覽），分組隱藏時 25／30／45（頻道／節目表／預覽），960dp 時頻道欄 240dp、預覽欄 432dp。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：`TvChannelPanelLayout.widths` 欄寬比例調整（原 20／30／50），PlayerScreen 預覽尺寸同源自動跟隨。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 修頻道面板右側視頻預覽裁切

截圖右欄預覽被裁切、比例不對：電視版界面在固定 960dp 設計畫布上繪製（Theme 正規化 density），但頻道面板欄寬與預覽尺寸用系統 `screenWidthDp` 計算，非 320dpi 設備（如回報 1280dp）20/30/50 欄寬溢出畫布，預覽欄被擠窄、16:9 預覽被頻道／節目表欄蓋住只剩右側一條。改用設計畫布寬度，預覽恢復右欄上方完整 16:9（960dp 時 464×261dp）。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：電視版 `screenWidth` 改 `Tokens.TvDesignWidthDp`（960dp），手機版仍用系統寬度。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：電視版預覽 `videoModifier` 寬度改以 960dp 畫布算右欄，與面板欄寬一致。
- `app/src/main/java/app/tiviate/ui/guide/GuideScreen.kt`：此頻道預覽欄寬（44%／34%）改以 960dp 畫布計算，同根因一併修。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 修建置錯誤（ChannelPanel 圖標 import）

建置 log `build-log_10_f2z7.zip`：`compilePhoneReleaseKotlin`／`compileTvReleaseKotlin` 失敗，`ChannelPanel.kt:1559-1560` Unresolved reference `Bookmark`／`FiberManualRecord`（RailEntry.MyList／Recordings 圖標缺 import）。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：補 `androidx.compose.material.icons.rounded.Bookmark` 與 `FiberManualRecord` import。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 電視版全部菜單一級左鍵／最末級右鍵翻主側邊菜單 TV

電視版全部菜單統一：所有一級菜單左鍵、最末級菜單右鍵都翻主側邊菜單（搜尋／TV／我的片單／錄像／設定）並焦點落 TV。邊緣觸發：左右先做既有空間移動（下一欄／下一卡／列內選項），移動無處可去才翻；seek、音量、指南移時間、此頻道詳情、stepper、文字編輯等既定左右作用保留。頻道面板前兩條已落地，本條補指南／設定／播放菜單／搜尋體育片單錄像助理。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/guide/GuideScreen.kt`：groups 左鍵翻 rail 焦點強制 TV；GuideLaunch.openMenu 優先於 restore 必開 rail＋TV；rail 進 groups 清旗標，Back 回 rail 落上次操作項保留；grid/list 右鍵既定作用不動。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：一級左鍵、末級葉子右鍵（二級／三級／entered 子菜單／播放清單／EPG 子菜單）翻主側邊菜單 TV；摺疊組標題、子頁行、同列右側控件、文字編輯不翻；Back 不變。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：播放主側邊菜單覆蓋層（focusOnTv，返回原級原焦點）；Options/Picker 底層焦點掛起與恢復；閒置關閉連帶清主菜單。
- `app/src/main/java/app/tiviate/ui/player/OptionsPanel.kt`：底部列第一鈕左鍵、資訊區左鍵翻 TV；列內左右選項與 seek 保留，長按步進不誤觸。
- `app/src/main/java/app/tiviate/ui/player/Pickers.kt`：播放器 ChoiceDialog 右鍵翻 TV（字幕同步先移停點、最右才翻）；其他畫面 ChoiceDialog 不變。
- `app/src/main/java/app/tiviate/ui/components/TvMainMenu.kt`：新增 flipToMainMenuTv 與 Modifier.tvMainMenuEdges 共用邊緣處理（文字編輯守衛、長按 repeat 不 flip）。
- `app/src/main/java/app/tiviate/ui/search/SearchScreen.kt`：搜尋／體育／雷達列與側欄死邊緣 flip，體育模式先關閉。
- `app/src/main/java/app/tiviate/ui/search/SportsTables.kt`：積分榜／我的球隊死邊緣 flip。
- `app/src/main/java/app/tiviate/ui/library/LibraryHome.kt`：片單右邊緣與分組抽屜右鍵 flip，左鍵開抽屜保留。
- `app/src/main/java/app/tiviate/ui/library/LibraryScreens.kt`：片單全覽 chips／海報格死邊緣 flip。
- `app/src/main/java/app/tiviate/ui/library/RecordingsScreen.kt`：錄像每筆首鈕左鍵、末鈕右鍵 flip。
- `app/src/main/java/app/tiviate/ui/assistant/AssistantScreen.kt`：助理建議／按鈕死邊緣 flip，欄位編輯守衛。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 電視版最末級菜單右鍵翻主側邊菜單

電視版頻道面板最末級（右側設定／搜尋／體育／退出菜單）按右鍵，改為翻到主側邊菜單（搜尋／TV／我的片單／錄像／設定）並焦點落 TV，與一級分組左鍵翻主菜單統一成環；右側菜單左鍵仍回打開它的欄目。主菜單右鍵／左鍵／返回／OK 選 TV 回到打開主菜單前的欄目（分組／頻道／節目表）原焦點。其他末級右鍵查核：指南網格右鍵是節目時間移動、此頻道右鍵是節目詳情、設定葉子行右鍵停留（開關/子頁面），均有既定作用、不翻主菜單。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：新增 mainMenuReturn/openMainMenu/closeMainMenu；右側菜單右鍵改開主菜單（記住打開前欄目）、左鍵不變回原欄目；分組左鍵改走 openMainMenu("groups")；主菜單右鍵/左鍵/返回/選 TV 改走 closeMainMenu 回原欄目原焦點；焦點恢復在主菜單開啟時不搶。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 電視版頻道面板左鍵翻主側邊菜單

電視版頻道面板一級分組菜單（左列）按左鍵，改為翻到主側邊菜單（搜尋／TV／我的片單／錄像／設定，覆蓋分組列）並焦點落 TV，不再開右側菜單；右鍵／左鍵／返回／OK 選 TV 回到頻道面板分組，焦點回原分組。右側菜單仍由頻道／節目表右鍵打開。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：新增 mainMenuFocused 主菜單狀態與左側覆蓋層（TvGuideLeftMenu，寬同分組列、跟隨側邊菜單順序/隱藏設定）；分組左鍵改開主菜單；右鍵/左鍵/返回關閉回分組；主菜單開啟時分組/頻道/節目表不可聚焦、自動預覽停、焦點恢復不搶；RailEntry 新增 MyList/Recordings 及標籤/圖標。
- `app/src/main/java/app/tiviate/ui/guide/GuideSideNav.kt`：TvGuideLeftMenu 新增 focusOnTv，開啟時不論順序/隱藏都焦點落 TV。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：主菜單錄像開 Recordings、我的片單開 Library（無片單/兒童模式落收藏頻道）；傳入側邊菜單順序/隱藏設定。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 回退 MStar AVS2 放寬兩項（DRM・DASH／起播前強行原生）

回退上一條放寬中的兩項：MStar AVS2 不再放寬 DRM/DASH eligibility（系統播放器同樣播不了 MPD/Widevine，放寬只把明確的不支持格式變成不明錯誤），DRM/DASH 回到既定 Media3 路徑；不做起播前強行原生（切台瞬間拿不到編碼類型，強行原生會誤傷 H.264/H.265），保留 demux 識別 MStar AVS2 後攔截交系統播放器、以及已學頻道直達原生。原始 rtp/udp 重試保留。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：nativeAvsEligible 移除 mStarAvs2NativeOnly 放寬參數，DRM/DASH 一律不 eligible；nativeAvsUrlOk 移除 allowMpd，.mpd 一律拒。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：mStarAvs2NativeRoute 恢復拒 DRM/DASH/.mpd；startNative 不再傳 MStar 放寬標誌；nativeFailed 移除 MStar DRM/DASH 系統播放器失敗專屬分支。demux 識別攔截、已學頻道直達、原始 rtp/udp 重試不變。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：MStar DRM/DASH eligible 用例改為 DRM/DASH/mpd 一律不 eligible。
- `CHANGELOG.md`：本條回退逐檔說明。

### 2026-12-26 MStar AVS2 原生通道放寬（默認路徑／DRM・DASH／原始組播重試）

TCL/MStar AVS2 原生通道更徹底：demux 一識別 MStar AVS2 即記住頻道並直切 TvNativePlayer（不等 unsupported-track fallback），之後每次起播在 Media3 demux 前直達原生；MStar AVS2 的 DRM/DASH 流同樣交系統播放器（MediaCodec 一樣崩 mediaserver），失敗報不支持格式、不回 HAL；rtp/udp 改寫 http 時事件日誌保留原始組播 scheme/host/port，改寫路徑失敗（SERVER_DIED 除外）再試一次原始 rtp/udp 直投固件播放器。回看/外掛字幕仍走 Media3；補丁 tiviate-mstar-avs2-native_6_rk1t.patch 核心已覆蓋，其 AVS3 一併繞過無崩潰實證、未擴大。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：新增 mStarNativeChannels 已學頻道（demux 識別即記、起播/Try again 直達原生、換解碼模式清除）；onTracksChanged 識別 MStar AVS2 立即 force 原生；mStarAvs2NativeRoute 放寬 DRM/DASH（allowMpd）；startNative 傳 mStar 標誌、記錄原始組播資訊日誌、改寫失敗原始 rtp/udp 重試一次（含 setDataSource 拒絕）；nativeFailed 改寫失敗先原始重試、MStar DRM/DASH 失敗報 UNSUPPORTED_FORMAT 並記 nativeUnavailable。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：nativeAvsEligible 新增 mStarAvs2NativeOnly 參數放寬 DRM/DASH；nativeAvsUrlOk 新增 allowMpd（FLV 仍拒、回看/外掛字幕仍拒）。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：MStar AVS2 DRM/DASH/mpd eligible、回看/外掛字幕/FLV 仍拒、非 MStar 不變用例。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 MStar AVS2 起播前走系統播放器＋SERVER_DIED 自愈（P0+P2）

TCL 75V2 實測：普通 `video/avs2` 路徑進 `OMX.MS.AVS2.Decoder` 後，vendor HAL（MS_MFC_AVSDec_Init）在 configure/start 階段 SIGSEGV mediaserver，黑屏兜底來不及執行。改為 MStar AVS2 在 track selection 階段（demux 已識別、MediaCodec 未建立/configure）即拒絕，引擎直接交系統 MediaPlayer；已學會原生頻道每次 (re)start 在 demux 前直達原生。Amlogic/N1、AVS+/AVS3、DRM/DASH/回看/外掛字幕路徑不變。原生 SERVER_DIED 記入 nativeUnavailable，切回快速失敗不重觸崩潰（手動 Try again 才清）；Media3 解碼/server-died 錯誤若仍發生，強切原生不再試下一個 MediaCodec。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs.kt`：新增 `mStarAvs2NativeOnly(kind, decoderName)`（只 AVS2＋MStar 組件）；`TvAvsVideoRenderer.supportsFormat` 對其回 FORMAT_UNSUPPORTED_SUBTYPE、`getDecoderInfos` 回空，MediaCodec 不建立不 configure；installVideoRenderer 傳入引擎路由判定。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：新增 `mStarAvs2NativeRoute`（電視版、非軟解/外部模式、無 DRM/DASH/回看/外掛字幕、URL 形狀可交原生）與 `forceMStarAvs2Native`；onTracksChanged 識別被拒的 MStar AVS2 後 force 系統播放器（代理/eligibility 拒絕或已記不可用時誠實錯誤卡，不回 HAL）；startCurrent 已學原生直達、nativeUnavailable 快速失敗、原生播放中不被 stale restart 蓋掉；handleError 解碼/server-died 錯誤強切原生；nativeFailed SERVER_DIED 記 nativeUnavailable 並清已學原生；request 改 @Volatile 供 renderer 判定讀取。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：NativeFailure 新增 SERVER_DIED（不再歸 NETWORK 可再試）；新增 `isServerDiedCause` 辨識 Media3 錯誤鏈的 mediaserver 死亡。
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：mStarAvs2NativeOnly 用例（MStar AVS2 真、Amlogic/AVS3/AVS+ 假）。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：SERVER_DIED 改期望獨立分類；isServerDiedCause 用例。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 AVS2 路徑確認（demux 日誌／selector 優先／quirks／非 tunneling）
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：TS demux 產出 format 時事件日誌記錄 MIME／尺寸／幀率／maxInputSize（如 video/avs2 3840x2160），區分 demux 與解碼器問題；新增 probedFirst/probedDecoderForMime 供 selector 把 probed 組件排第一；allocate quirks 由全尺寸 setMaxInputSize＋csd-0 序列頭處理（既有，確認保留）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：AVS MediaCodecSelector 強制 probed 組件優先（TCL 為 OMX.MS.AVS2.Decoder），非 tunneling 普通 surface 路徑不變。
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：probedFirst 排序用例。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 AVS tunneling 按組件真實能力判定
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：新增 tunneledDecoderNames(kind)，以 MediaCodecUtil.getDecoderInfos(AVS MIME, false, tunneling=true) 查詢固件真實 tunneled 組件清單（快取、只查 AVS MIME 不查 AVC/HEVC alias、過濾 MStar）；avsTunnelingSupported 改為選中組件在 tunneled 清單內才成立，不再按 3840x2160 尺寸猜測；renderer supportsFormat（含無 probed 組件 fallback）同按清單 claim。無 tunneled 組件（如 TCL 75V2 僅註冊普通 video/avs2／OMX.MS.AVS2.Decoder）直接走普通解碼器；MStar 禁用保留。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：4K AVS 強制 tunneling 與 forceTunneling 改按真實能力判定；已學 tunneling 頻道在選中組件無 tunneled 宣告時取消學習並重建（泛化原 MStar 專用取消）；MediaCodec selector 的 AVS tunneling 查詢只回真實 tunneled 清單，不再把普通解碼器冒充 tunneled 回傳（MStar 過濾保留）。
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：tunneling 用例改能力清單判定（清單內可 tunnel、普通 OMX.MS.AVS2.Decoder 即使在清單也不 tunnel、空清單無人 tunnel）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 TCL MStar AVS 解碼器禁用 tunneling
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：新增 isMStarDecoder（OMX.MS.*/c2.ms.*）與 selectedDecoderName；avsTunnelingSupported 加解碼器名參數，MStar AVS 解碼器（TCL OMX.MS.AVS2.Decoder，allocate-on-ports/loaded-to-idle quirks）任何尺寸不 claim tunneling，renderer 以選中/候選解碼器名判定；AVS format 全尺寸 setMaxInputSize（原僅 4K），配合 allocate-on-input-ports 分配輸入緩衝；選中 MStar 解碼器時事件日誌列名並註明 tunneling disabled。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：4K AVS 強制 tunneling 與 forceTunneling 改按選中解碼器判定（MStar 不進）；已學 tunneling 頻道偵測到 MStar AVS 時取消學習並重建、日誌列解碼器名；MediaCodec selector 對 MStar AVS 的 tunneling 查詢改回普通（非 tunnel）解碼器清單。
- `app/src/main/java/app/tiviate/player/TvFlvExtractor.kt`：FLV AVS format 同步 setMaxInputSize。
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：MStar 4K 不 tunnel、其他廠商 4K 仍 claim、isMStarDecoder 判定用例。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-26 建置修復：Spacer import
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：補 `Spacer` import，修 phone/tv 編譯 Unresolved reference。
- `CHANGELOG.md`：本條逐檔說明。


這是 Xivimate 自訂 fork 的更新記錄，與下方 Tiviate 官方版本更新分開。**以後每次推送都要同步在這裡補一條**（最新在最上面），寫明日期、改了什麼、影響哪台裝置／哪個 APK、驗證狀態（已推送／已建置／已實機驗證），並且**逐檔列出哪個文件更新什麼內容**（含新增文件與測試文件；只改說明的文件也要列）。回退或取消的改動也要記錄並逐檔列明，不把已取消的功能寫成生效。提交訊息不能代替這裡的說明。

### 2026-12-26

#### 所有菜單遙控導航全面檢查（→子級／↓同級下／↑同級上／←上一級）

電視版導航模型統一：右鍵只進子級（分組標題、子頁面行），葉子行右鍵停留不跳同級；上下走同級鏈，子級末行再下到同級下面菜單（信息欄→歷史/當前頻道末行↓到面板超時，首行↑到按鈕隱藏開關，面板超時與歷史同級），首/末無同級時繞回同級另一端；左鍵/返回逐級退回並落回上次操作行。修歷史/當前頻道右鍵無反應：進子級先驗證行真的拿到焦點，不再第一下就落到面板容器（慢盒子行未佈局時面板顯示但無高亮、方向鍵退出父級）；播放清單/EPG 子菜單同修，子級上下越界接同級上/下項。另修全菜單審計真缺陷：長按 OK 不再鬆手誤執行、菜單內 MENU/字幕/音軌鍵、彈窗返回與焦點陷阱、焦點死路與索引失同步。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：一級右進二級、二級右/OK進三級、左/返回逐級退回落上次行（最深 entered 組才答返回）；子級上下越界接同級下/上行並繞回同級另一端；進子級驗證行焦點、面板容器上下右落首/末行；葉子行右鍵停留、子頁面 NavRow 右鍵打開（動作行不觸發）；底部菜單大小右鍵不再跳同級；播放清單/EPG 子菜單上下越界接同級項；語言/國家/刪除清單/還原/EPG 掃碼等彈窗返回與焦點修復
- `app/src/main/java/app/tiviate/ui/components/Controls.kt`：TvRowChain 加 moveBounded/hasAfter/focusAfter/focusLast/hasSameRowRight，同級鏈越界接續與同行右側控件探測
- `app/src/androidTest/java/app/tiviate/SettingsTest.kt`：新增逐級返回測試與歷史↓面板超時、↑按鈕隱藏、右進左回、面板超時右鍵停留測試
- `app/src/main/java/app/tiviate/ui/player/Pickers.kt`：ChoiceDialog 可選返回關閉、字幕同步 focusSuspended 不搶錯誤卡焦點、選項增減時焦點索引與 requester 按行身份同步
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：字幕同步傳 focusSuspended、This game 載入佔位、頻道表上錯誤卡上下可移、菜單內 MENU 切全菜單/關閉、字幕/音軌專用鍵開對應選擇器
- `app/src/main/java/app/tiviate/ui/player/OptionsPanel.kt`：底部菜單選項增減時 bottomIndex 跟隨焦點按鈕、requester 按 tag 保留、焦點重試只認最新一次
- `app/src/main/java/app/tiviate/ui/components/Focus.kt`：長按 OK 無長按動作時鬆手也不執行焦點按鈕
- `app/src/main/java/app/tiviate/ui/AppRoot.kt`：焦點還原看 requestFocus 布爾回傳，不再把失敗當成功
- `app/src/main/java/app/tiviate/ui/settings/SyncSection.kt`：同步碼缺登入狀態焦點落第一行
- `app/src/main/java/app/tiviate/ui/components/WhatsNewDialog.kt`：更新說明長文可聚焦捲動
- `app/src/main/java/app/tiviate/ui/guide/GuideScreen.kt`：指南載入即聚焦網格、此頻道右鍵開節目詳情、詳情彈窗焦點陷阱與返回
- `app/src/main/java/app/tiviate/ui/search/SportsBoard.kt`：比賽詳情載入/空狀態可聚焦、內容到達落第一行
- `app/src/main/java/app/tiviate/ui/search/SportsTables.kt`：賽季彈窗空狀態可聚焦
- `app/src/main/java/app/tiviate/ui/welcome/WelcomeScreen.kt`：電視版歡迎頁補還原最新/還原備份/同步碼/同步入口（原彈窗存在但到不了）
- `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：返回逐級（分組→頻道→關閉）、佔位行不保留上一頻道焦點、載入後焦點跟隨
- `app/src/main/java/app/tiviate/ui/welcome/FileBrowser.kt`：內部空間/磁碟根為頂層，頂層返回離開、不再走 /storage/emulated，頂層隱藏上一層
- `app/src/main/java/app/tiviate/ui/organise/ContextSheet.kt`：子彈窗返回落回開啟行、左鍵關閉、上下繞回
- `CHANGELOG.md`：自訂區段加本次逐檔說明

#### 修 TV 單元測試編譯＋原生/組播邊界

TV 單元測試（compileTvDebugUnitTestKotlin）編譯修復；原生兜底 eligibility 改按 playableUrl 實際改寫結果判定（代理起不來時 udp/rtp 不判 eligible）；本地組播代理收包後 soTimeout=0，群組靜默不中斷 HTTP；原生 setDataSource 失敗記事件日誌、尺寸變化去重；已知原生不可用頻道切回快速失敗（Try again／換解碼模式清除）。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：移除重複 @Test
- `app/src/test/java/app/tiviate/player/TvAv3aTest.kt`：TrackIdGenerator(1, 1)
- `app/src/test/java/app/tiviate/player/TvDraTest.kt`：TrackIdGenerator(1, 1)
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：9 處 TrackIdGenerator(1, 1)；sequenceHeader 改 internal（保留 filler/sequence 用例）
- `app/src/test/java/app/tiviate/player/TvDashManifestTest.kt`：$Number$ 美元符轉義
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：先算 playableUrl 再判 eligibility、hasUdpProxy 取實際改寫；nativeUnavailable 快速失敗
- `app/src/main/java/app/tiviate/player/MulticastProxy.kt`：進入收包循環前 soTimeout=0
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：失敗記 EventLog.problem；onVideoSizeChanged 按尺寸去重
- `CHANGELOG.md`：自訂區段加本次逐檔說明

#### 取消設定搜尋圖標行（手機＋電視版）

設定一級「一般」上方搜尋／貼上圖標行手機版與電視版都取消：電視版 TwoPaneSettings 無搜尋 header、焦點直接落一級菜單，手機版 PhoneSettings 移除搜尋框與結果面板，SectionList／SectionTiles 不再有搜尋入口。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：移除 SettingsSearchField／SearchResults、手機版 query 狀態與返回邏輯、SectionList header 參數與 SectionTiles results 分支
- `app/src/androidTest/java/app/tiviate/Release0928Test.kt`：設定搜尋測試改為斷言無 settings_search 節點
- `CHANGELOG.md`：自訂區段加本次逐檔說明

#### Tvheadend 信號顯示（電視版信息欄）

播放 Tvheadend 頻道時信息欄顯示頻率／信號強度／SNR（如 602MHz、信號 100%、SNR 27.9 dB），每 2 秒輪詢 `/api/status/subscriptions`＋`/api/status/inputs` 按頻道名配對 mux；非 Tvheadend、手機版不輪詢不顯示。status 接口需 Tvheadend 管理員權限，登入無權限或無讀數時自動隱藏。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/tvheadend/TvheadendClient.kt`：新增 TvheadendSignal、signalFor 輪詢接口與 parseSignal 配對／刻度換算（相對 65535=100%、絕對 1000=1dB）
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：電視版播放 Tvheadend 頻道時每 2 秒輪詢信號並傳入信息欄
- `app/src/main/java/app/tiviate/ui/player/ZapBanner.kt`：信息欄加頻率／信號／SNR 標籤行
- `app/src/main/java/app/tiviate/ui/player/OptionsPanel.kt`：底部菜單信息區同步顯示信號標籤
- `app/src/main/assets/i18n/zh.json`：新增信號／信噪比簡體譯文 3 條
- `app/src/main/assets/i18n/zh-Hant.json`：新增信號／訊噪比繁體譯文 3 條
- `app/src/test/java/app/tiviate/data/tvheadend/TvheadendClientTest.kt`：新增 602MHz／100%／27.9dB 配對解析測試
- `CHANGELOG.md`：自訂區段加本次逐檔說明


#### 修 Room schema 15.json 截斷建置錯誤

kspPhoneReleaseKotlin 讀到截斷的 15.json（JsonDecodingException）：DB v15 無完整 schema 檔，且 phone/tv KSP 並行共用同一 schema 資料夾會邊寫邊讀。補齊完整 15.json（v14 基礎＋channel qualityFamily/qualityRank 與索引、custom_group_member playlistId 主鍵，identityHash 取建置 log 值）並讓 KSP 任務串行。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/schemas/app.tiviate.data.db.TiviateDatabase/15.json`：新增完整 v15 Room schema
- `app/build.gradle.kts`：phone/tv 各 variant KSP 任務 mustRunAfter 串行，避免並行寫讀 schema
- `CHANGELOG.md`：自訂區段加本次逐檔說明

#### 修 0.9.28 同步後建置錯誤（3 處）

phone/tv 兩 flavor Kotlin 編譯失敗：SearchScreen ToggleChoice lambda 需回 Boolean、SettingsScreen PlaylistCard 殘留未定義 more、Folded 的 LaunchedEffect 誤入 SideEffect。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/search/SearchScreen.kt`：ToggleChoice lambda 回傳 it
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：What to load 改只看 hasLibrary；設定搜尋 LaunchedEffect 移出 SideEffect
- `CHANGELOG.md`：自訂區段加本次逐檔說明

#### 原生兜底審計修復＋本地組播代理（rtp/udp）

電視版 AVS2/AVS3 系統原生兜底：prepared 不再算成功，10 秒無 rendering-start 判格式失敗且不記成功頻道，成功只在真正出畫時記錄；原生失敗分網絡（NO_CONNECTION、可再試、保留已學頻道）與格式（UNSUPPORTED_FORMAT）。新增真正本地組播代理：rtp://／udp:// 加入 multicast、剝 RTP 頭、轉 localhost HTTP TS，Media3 與原生都可用，未配 udpxy 也能播（配了 udpxy 仍優先外部）。原生模式跳過 VideoSurface setFixedSize；headers User-Agent 去重。DRM 階段持久化維持取消、不做。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：渲染超時、NativeFailure 分類、nativeHeaders 去重、組播 eligibility 需代理
- `app/src/main/java/app/tiviate/player/MulticastProxy.kt`：新增本地組播轉 localhost HTTP TS 代理（加入群組、RTP 剝頭、WiFi multicast lock）
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：prepared 不記成功、失敗分流、playableUrl 接本地代理、停播/釋放關代理、暴露 nativeSurfaceActive
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：原生模式跳過 setFixedSize
- `app/src/main/AndroidManifest.xml`：加 ACCESS_WIFI_STATE／CHANGE_WIFI_MULTICAST_STATE 權限
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：組播 eligibility、失敗分類、UA 去重、multicast 解析與 RTP 剝頭測試
- `CHANGELOG.md`：自訂區段加本次逐檔說明

#### 電視版取消幫助與反饋、關於改二次開發署名

Xivimate 電視版（tv APK）設定→關於不再顯示「幫助與反饋」菜單，設定搜尋也不再給出該菜單的入口；關於右側改為「基於 https://github.com/Amitk2108/tiviate 二次開發／開發者：無名」，移除 Amit Kumar 與個人 GitHub 鏈接展示，保留上游項目鏈接。手機版不變。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：電視版隱藏 Help and feedback 分組、搜尋過濾該分組、寬度標籤同步、AboutHero 電視版改二次開發署名
- `app/src/main/assets/i18n/zh.json`：新增簡體「基于 %s 二次开发」「开发者：%s」「无名」
- `app/src/main/assets/i18n/zh-Hant.json`：新增繁體「基於 %s 二次開發」「開發者：%s」「無名」
- `app/src/androidTest/java/app/tiviate/SettingsTest.kt`：新增電視版無幫助菜單與署名測試，原幫助/捐贈測試限手機版
- `CHANGELOG.md`：自訂區段加本次逐檔說明

#### 同步上游官方 0.9.28（code 79，33062802）

保留全部自訂（電視界面、EPG、AVS/DRA 解碼、原生兜底、簡繁），接上游 Sports Mode、Trakt/Simkl、SMB 網絡資料夾、設定搜尋、畫質合併官方版與自訂版並存；DB 改號 v15，15.json 待建置再生。已本地合併、未推送、未編譯、未實機驗證。逐檔：

- `CHANGELOG.md`：自訂區段加本次同步逐檔說明，下方接官方 0.9.28 更新
- `NOTICE`：同步上游 0.9.28，保留自訂
- `PRIVACY.md`：同步上游 0.9.28，保留自訂
- `README.md`：版本改 0.9.28，保留 Xivimate 說明
- `app/build.gradle.kts`：versionCode 79／versionName 0.9.28，保留包名/flavors/簽名
- `app/proguard-rules.pro`：加 smbj 網絡資料夾 keep 規則，保留 AVS/DRA JNI keep
- `app/src/androidTest/java/app/tiviate/FeatureSprintTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/FixtureServer.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/MigrationTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/PhoneFeaturesTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/PhoneRelease0918Test.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/PhoneRelease0928Test.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/ReadmeScreenshots.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/Release086Test.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/Release0918Test.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/Release0925Test.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/Release0928McpTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/Release0928Test.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/SettingsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/SportsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/androidTest/java/app/tiviate/TiviateTestRunner.kt`：上游 0.9.28 測試更新/新增
- `app/src/main/assets/demo.m3u`：同步上游 0.9.28，保留自訂
- `app/src/main/assets/i18n/ar.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/bg.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/bn.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/cs.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/da.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/de.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/el.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/en-US.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/es.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/fi.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/fr.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/gu.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/he.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/hi.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/hr.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/hu.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/it.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/ka.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/kn.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/lt.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/lv.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/ml.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/mr.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/nb.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/nl.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/pa.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/pl.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/pt-BR.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/pt-PT.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/ro.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/ru.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/sk.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/sl.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/sr.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/sv.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/ta.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/te.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/tr.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/uk.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/vi.json`：上游 0.9.28 翻譯更新
- `app/src/main/assets/i18n/zh-Hant.json`：補齊 201 條繁體新條目（1671 條）
- `app/src/main/assets/i18n/zh.json`：上游 0.9.28 簡體新條目（1671 條）
- `app/src/main/assets/whats_new.json`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/AppGraph.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/MainActivity.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/TiviateApp.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/ChannelQuery.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/ChannelRepository.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/Follows.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/GameDetails.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/LibraryRepository.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/MetaRepository.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/Parental.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/PhoneLink.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/PlaylistRepository.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/Profiles.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/Reminders.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/Settings.kt`：Sports/NAS/Trakt 設定，保留字體預設中與遷移
- `app/src/main/java/app/tiviate/data/Sports.kt`：上游 Sports Mode/提醒/積分榜
- `app/src/main/java/app/tiviate/data/SportsAlertWorker.kt`：上游 Sports Mode/提醒/積分榜
- `app/src/main/java/app/tiviate/data/SportsPicks.kt`：上游 Sports Mode/提醒/積分榜
- `app/src/main/java/app/tiviate/data/SportsScores.kt`：上游 Sports Mode/提醒/積分榜
- `app/src/main/java/app/tiviate/data/Standings.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/Trackers.kt`：上游 Trakt/Simkl 整合
- `app/src/main/java/app/tiviate/data/ai/Assistant.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/ai/McpOpenApi.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/ai/McpServer.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/ai/McpServerManager.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/ai/McpSkill.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/ai/McpTools.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/backup/Backup.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/backup/CloudSync.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/backup/DeviceSyncManager.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/db/Daos.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/db/Entities.kt`：quality 欄位＋custom_group_member 新主鍵，保留 fold 欄位
- `app/src/main/java/app/tiviate/data/db/Migrations.kt`：上游遷移改號 MIGRATION_14_15，保留全鏈
- `app/src/main/java/app/tiviate/data/db/ProfileEntity.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/db/TiviateDatabase.kt`：DB 改號 v15（上游 v13 接自訂 v14 之後）
- `app/src/main/java/app/tiviate/data/record/NetworkFolder.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/record/Recordings.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/record/SportsRecordings.kt`：上游 Sports Mode/提醒/積分榜
- `app/src/main/java/app/tiviate/data/sync/PlaylistSyncer.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/sync/SyncWorker.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/data/update/WhatsNew.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：SMB 網絡資料夾播放，保留硬解/AVS/原生兜底/DRM 逐級
- `app/src/main/java/app/tiviate/player/PlayerController.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/player/SmbDataSource.kt`：上游 SMB 網絡資料夾
- `app/src/main/java/app/tiviate/ui/AppRoot.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/Navigator.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/assistant/AssistantScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/components/BottomSheet.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/components/Controls.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/components/ReminderPrompt.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/components/WhatsNewDialog.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/guide/GuideScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/guide/GuideSideNav.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/guide/GuideViewModel.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/images/Images.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/library/LibraryDetails.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/library/LibraryHome.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/library/LibraryScreens.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/library/RecordingsScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/library/VodPlayerScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/organise/ContextSheet.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/organise/Dialogs.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/organise/Managers.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/phone/PhoneGuide.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/phone/PhoneHome.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/phone/PhoneParts.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/phone/Rotation.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/player/OptionsPanel.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/player/PlayerViewModel.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/player/ThisGame.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/profiles/ProfilePicker.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/search/SearchScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/search/SportsBoard.kt`：上游 Sports Mode/提醒/積分榜
- `app/src/main/java/app/tiviate/ui/search/SportsMode.kt`：上游 Sports Mode/提醒/積分榜
- `app/src/main/java/app/tiviate/ui/search/SportsTables.kt`：上游 Sports Mode/提醒/積分榜
- `app/src/main/java/app/tiviate/ui/settings/SettingIcons.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：設定搜尋/Trakt/Simkl/NAS 接進電視逐級界面
- `app/src/main/java/app/tiviate/ui/settings/SettingsSearch.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/settings/SyncSection.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/settings/TrackersSection.kt`：上游 Trakt/Simkl 整合
- `app/src/main/java/app/tiviate/ui/welcome/AddPlaylistScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/main/java/app/tiviate/ui/welcome/WelcomeScreen.kt`：同步上游 0.9.28，保留自訂
- `app/src/test/java/app/tiviate/data/FollowsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/GameDetailsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/IntroDbLookupTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/OrganiseTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/ParentalTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/ProfilesTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/QualityCopiesTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/RemindersTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/SportsAlertTextTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/SportsPicksTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/SportsScoresTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/StandingsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/TrackedMediaTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/TrackersTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/ai/McpOpenApiTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/ai/McpServerTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/ai/McpToolsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/ai/PickModelTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/ai/RetiredModelTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/backup/BackupTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/backup/CloudSyncTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/record/NetworkFolderTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/record/SportsRecordingsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/sync/PlaylistSyncerTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/sync/XtreamCategoryIdsSyncTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/data/update/WhatsNewTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/ui/I18nTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/ui/organise/OptionCardsTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/ui/settings/SettingsSearchTest.kt`：上游 0.9.28 測試更新/新增
- `app/src/test/java/app/tiviate/ui/welcome/DemoPlaylistTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/main/kotlin/app/tiviate/core/m3u/M3uModels.kt`：同步上游 0.9.28，保留自訂
- `core/src/main/kotlin/app/tiviate/core/m3u/M3uParser.kt`：同步上游 0.9.28，保留自訂
- `core/src/main/kotlin/app/tiviate/core/match/ChannelCountry.kt`：同步上游 0.9.28，保留自訂
- `core/src/main/kotlin/app/tiviate/core/match/EventChannels.kt`：同步上游 0.9.28，保留自訂
- `core/src/main/kotlin/app/tiviate/core/match/GameMatcher.kt`：同步上游 0.9.28，保留自訂
- `core/src/main/kotlin/app/tiviate/core/match/QualityFamily.kt`：同步上游 0.9.28，保留自訂
- `core/src/main/kotlin/app/tiviate/core/match/SportsDetector.kt`：上游 Sports Mode/提醒/積分榜
- `core/src/main/kotlin/app/tiviate/core/meta/IntroDb.kt`：同步上游 0.9.28，保留自訂
- `core/src/main/kotlin/app/tiviate/core/sports/Espn.kt`：上游 Sports Mode/提醒/積分榜
- `core/src/main/kotlin/app/tiviate/core/sports/Leagues.kt`：上游 Sports Mode/提醒/積分榜
- `core/src/main/kotlin/app/tiviate/core/sports/Networks.kt`：上游 Sports Mode/提醒/積分榜
- `core/src/main/kotlin/app/tiviate/core/sports/SportsAlerts.kt`：上游 Sports Mode/提醒/積分榜
- `core/src/test/kotlin/app/tiviate/core/m3u/M3uParserTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/match/EventChannelsTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/match/GameMatcherTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/match/QualityFamilyTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/match/SportsDetectorTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/meta/IntroDbTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/sports/EspnJsonTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/sports/LeaguesTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/sports/NetworksTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/kotlin/app/tiviate/core/sports/SportsAlertsTest.kt`：上游 0.9.28 測試更新/新增
- `core/src/test/resources/espn/nhl_schedule.json`：上游 0.9.28 測試更新/新增
- `docs/SKILL.md`：同步上游 0.9.28，保留自訂
- `docs/openapi.yaml`：加 Trakt/Simkl key 欄位，保留 guide 欄位
- `fastlane/metadata/android/en-US/changelogs/79.txt`：上游商店文案/更新說明
- `gradle/libs.versions.toml`：上游依賴版本（SMB 等），Media3 維持 1.11.2
- `sync-relay/README.md`：上游同步 relay 更新
- `sync-relay/schema.sql`：上游同步 relay 更新
- `sync-relay/src/index.js`：上游同步 relay 更新
- `sync-relay/test/index.test.mjs`：上游 0.9.28 測試更新/新增
- `tools/ai/settings_catalogue.py`：上游工具腳本更新

- **EPG 全載入、加速與啟動自動加載**：電視版頻道列表／指南一打開就整類預載當前／下一節目及未來 24 小時節目表，不等遙控選到才載；節目寫入批次加大到 16000、指南頻道批次 8000、EPG 下載改 6 線程；啟動立即背景加載 M3U 與 EPG（電視版預設開，已裝裝置一次性遷移打開，之後可自行關閉）。已推送並建置，實機效果待驗證。逐檔內容：
  - `README.md`：EPG 說明改為 6 線程下載、節目批次 16000、啟動立即背景加載、頻道列表／指南整類預載。
  - `app/src/main/java/app/tiviate/MainActivity.kt`：啟動時先套用一次性新預設（`turnOnNewDefaults()`）。
  - `app/src/main/java/app/tiviate/data/ChannelRepository.kt`：新增 `epgRefs()`，只讀整類頻道的 EPG 連結供預載。
  - `app/src/main/java/app/tiviate/data/Settings.kt`：一次性遷移版本升到 3，電視版把節目源與 EPG 啟動自動加載兩個開關打開一次。
  - `app/src/main/java/app/tiviate/data/db/Daos.kt`：新增單欄文字 raw query；頻道批次寫入 2000 改 8000。
  - `app/src/main/java/app/tiviate/data/sync/EpgSyncer.kt`：EPG 下載 3 改 6 線程、緩衝 64KB 改 256KB、寫入佇列 1 改 2 批、節目批次 4000 改 16000、指南頻道批次 2000 改 8000。
  - `app/src/main/java/app/tiviate/data/sync/SyncWorker.kt`：電視版啟動更新延遲 5 秒改 0 秒。
  - `app/src/main/java/app/tiviate/ui/AppRoot.kt`：讀啟動開關前先套用一次性新預設，註解改為立即背景加載。
  - `app/src/main/java/app/tiviate/ui/guide/GuideScreen.kt`：指南就緒／換分組時觸發整類 EPG 預載。
  - `app/src/main/java/app/tiviate/ui/guide/GuideViewModel.kt`：新增 `preloadAllProgrammes()` 整類預載（900 連結一批）、預載資料不被捲動淘汰；後續修正補 `kotlinx.coroutines.isActive` import。
  - `app/src/main/java/app/tiviate/ui/player/ChannelPanel.kt`：接收預載節目表，電視版取消焦點停留與可見列 debounce 延遲，節目欄直接讀預載快取。
  - `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：把預載節目表傳給頻道面板。
  - `app/src/main/java/app/tiviate/ui/player/PlayerViewModel.kt`：新增 `preloadCategoryEpg()` 整類預載當前／下一節目與節目表（900 連結一批、未來 24 小時），換分組與 EPG 更新後重載；後續修正補 `kotlinx.coroutines.isActive` import。
  - `app/src/test/java/app/tiviate/data/ChannelRepositoryTest.kt`：新增整類 EPG 連結去重與順序測試。
  - `app/src/test/java/app/tiviate/data/SettingsTest.kt`：新增電視版啟動自動加載一次性遷移測試。
- **AVS2／AVS3 序列頭解析修正**：按 AVS+／AVS2／AVS3 各自的位布局解析（AVS2 的 `field_coded` 與 Main10 的 `encoding_precision`、AVS3 的保留位），AVS2-P2 4K50 樣本正確讀出 3840×2160、50fps、10-bit，不再誤判寬高與幀率；解碼器選擇同時看 4K@50/60 與 10-bit 能力。已推送並建置，TCL 實機出畫面待驗證。逐檔內容：
  - `app/src/main/java/app/tiviate/player/Media3Engine.kt`：4K AVS tunneling 已試頻道由單一 key 改集合，A→B→A 切台不重複重建。
  - `app/src/main/java/app/tiviate/player/TvAvs.kt`：序列頭按 kind 分派解析；PMT 描述符長度越界即停止；解碼器能力打分看 4K@50/60 與 10-bit 並快取能力查詢；tunneling 只認常見 UHD 尺寸區間；PES 只掃描一次並重用 start code 結果。
  - `app/src/main/java/app/tiviate/player/TvFlvExtractor.kt`：FLV 的 AVS config／sample 序列頭改傳 kind 解析，並重用掃描結果。
  - `app/src/main/java/app/tiviate/player/TvHdrVivid.kt`：HDR Vivid 偵測可接收已掃描的 start code 結果，不重掃。
  - `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：新增真實 AVS2 Main10 序列頭、AVS2／AVS3 合成布局、截斷描述符、tunneling 尺寸與 4K 能力選解碼器測試；測試序列頭改按 kind 生成。
  - `app/src/test/java/app/tiviate/player/TvFlvExtractorTest.kt`：FLV AVS2／AVS3 測試序列頭改按 kind 生成。
- **DRA／AV3A 音軌降級**：DRA 硬解失敗時改走 libdra 軟解（只影響 DRA，不動其他音路）；AV3A 無硬解、或 libdra 也失敗時關音軌保畫面並提示，不再整台播放失敗。DASH／DRM 不走此降級。已推送並建置，實機出聲待驗證。逐檔內容：
  - `app/src/main/java/app/tiviate/player/Media3Engine.kt`：新增 `draSoftwareForced` 與 `privateAudioDegrade()`，DRA 硬解失敗後 libdra 排最前，AV3A 或 libdra 失敗時關音保畫面；明確排除 DASH／DRM。
  - `app/src/test/java/app/tiviate/player/AudioDecoderFallbackTest.kt`：新增 DRA→libdra→保畫面、AV3A 直接保畫面、AAC／視頻不介入的降級判定測試。
- **AVS2 解析補強**：剝除 CBR 填充 extension（樣本中佔視頻流約 38%），不再餵給解碼器或撐大 csd；新增 PMT AVS2 video 描述符（tag 0x40，私有 stream_type 時）識別。已推送並建置，是否為黑屏根因未實機證實。逐檔內容：
  - `README.md`：AVS 說明補 PMT AVS2 video 描述符識別與 CBR 填充不餵解碼器。
  - `app/src/main/java/app/tiviate/player/TvAvs.kt`：新增 `avs2VideoDescriptor()` 解析並驗證 tag 0x40 描述符；新增填充 extension 辨認與剝除，TS AU 與 csd-0 都跳過填充。
  - `app/src/main/java/app/tiviate/player/TvFlvExtractor.kt`：FLV AVS sample 同樣剝除填充 extension。
  - `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：新增樣本 PMT 描述符識別（私有類型認、已知視頻類型與台名／截斷不認）及填充不進 AU／csd 測試。
- **系統 MediaPlayer 原生兜底**：電視版 AVS2／AVS3 在 Media3 硬解黑屏／失敗／韌體未向第三方註冊解碼器時，最後改走系統原生播放器（Android MediaPlayer，與電視原生播放器的「原生」同一條系統路徑）；成功後該頻道本輪直達原生路徑。只限電視版 AVS2／AVS3，DASH／DRM／回看不走此路，音軌／字幕選擇在原生路徑不可用。已推送並建置（build #53 成功），TCL／E900V22C 實機出畫面待驗證。逐檔內容：
  - `README.md`：AVS 說明補系統原生播放器兜底與其限制，已知限制改為原生路徑未開放時仍沒圖像。
  - `app/src/main/java/app/tiviate/player/Media3Engine.kt`：接入原生兜底觸發（無註冊解碼器、黑屏／凍結、解碼失敗、緩衝有數據無畫面）、頻道學習、Surface 交接、暫停／seek／速度／Stats 與切台停止。
  - `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增系統 MediaPlayer 包裝（URL 資格檢查、Surface attach、prepared／出畫／錯誤回調、20 秒未 prepared 失敗釋放）。
  - `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：新增原生兜底 URL 與資格條件測試。
- **回退記錄**：同日曾加入的 DRM 階段持久化與 N1 直接 Widevine L3 起播已取消，代碼回退到當日 07:40 的逐級 DRM 重試行為（每次開播從頭、失敗才逐級重試）；這兩項不生效，不要再重引入，除非重新明確要求並實機驗證。

## 0.9.28 — 2026-12-26

### New
- **Let an AI app on your Wi-Fi set up Tiviate** (PR #204 by rodvieirasilva, #140): Settings → AI assistant → Local AI
  server has two switches, both off: **MCP server** and **Skill server (REST API)**. An AI app on a computer or phone on
  the same Wi-Fi (Claude, Cursor and others) can then add playlists, organise groups, link missing guides and control the
  player, with your fixed code (6 digits or more). It runs only while Tiviate is open on screen and only on Wi-Fi or
  Ethernet. It never gives out playlist logins, keys or the PIN, and a backup or setup it sends asks on the TV first.
  Merged with fixes: a backup sent back keeps this device's logins, keys and PIN, and a right code no longer resets the
  count of wrong ones.
- **Link a device with a one-time code**: Settings → Sync → Link a device with a one-time code shows a short code (10
  letters and numbers). Type it on the new device (Settings → Sync → Sync code, or Restore with a sync code on its first
  screen) and your setup comes over. It works once, within 10 minutes, and your sync code isn't shown.
- **Search in Settings**: a search box at the top of Settings finds a setting by its name or its help line, in your
  language or in English. Choosing one opens its section on that row. Ask Tiviate's Open button now lands on the setting
  too.
- **What's new after an update**: a short window lists what the new version brings, once. Turn it off with "Don't show
  this after updates" or Settings → About → Show what's new after an update.
- **Try free demo channels** on the first screen: a Demo playlist of the Blender Foundation's open films (Big Buck Bunny,
  Elephants Dream, Sintel, Tears of Steel, Cosmos Laundromat; CC BY), to see Tiviate play before adding your own. It has
  no TV guide. Delete it like any playlist.
- **Your own groups across playlists** (a viewer's email): a group you make can hold channels from any of your playlists,
  and each plays from its own playlist, as Global favorites do. A playlist shows the groups made in it, those holding its
  channels and the mixed ones. Backups and sync keep them. Update every device that syncs: an older Tiviate doesn't know
  which playlist a group's channel is from, and a mixed group can lose the other playlists' channels when it syncs.
- **Lock a playlist with the PIN** (report 432): Settings → Playlists → a playlist → More choices → Lock with the PIN.
  Switching to it, playing its channels and films, and changing it in Settings then ask for the PIN, with the same "Stay
  unlocked" rules. Without a PIN yet, you choose one first.
- **Skip intro times from IntroDB** (Settings → Playback, off by default; needs your TMDB key): episodes offer Skip intro,
  Skip recap and, at the credits, Next episode, from times viewers share on introdb.app. Your own "Intro ends here" comes
  first.
- **Notify me on a series**: a button on the series' page. Once a day Tiviate asks your provider for the episodes of the
  series you follow; when one is added you get a notification ("New episode of …") and a New episodes tag on its poster
  and Continue watching card. Not while a kids profile watches.
- **Save recordings to a network folder** (Settings → Recording): a shared folder on your network (SMB: a NAS, a router's
  drive or a computer). Recordings are still made on the device; when one ends it is copied over Wi-Fi or Ethernet, and
  the device's copy is deleted only once the copy is checked. It then plays from the folder. Test checks that Tiviate can
  write there. The password stays on the device. Downloads stay on the device.
- **Sports: standings** from ESPN for each league (by conference or division where ESPN splits them): played, wins,
  draws, losses, difference, points, and on wide screens streak and last 10, with a coloured edge for qualifying places.
  OK or hold OK on a team follows or unfollows it.
- **Sports: My teams page**: each team you follow with its record, its place, the table around it and its games in the
  next two weeks; OK shows the whole season. Open Standings and My teams page from the TV's Sports column or the buttons
  above the scores on a phone. **Team logos** show on game cards, standings and My teams.
- **Sports remembers your channel**: Choose a channel keeps your pick for that game, or, with "Always use it for …", for
  the team. Your pick comes first and plays on OK.
- **Sports says why**: each channel suggested for a game says why (in your TV guide at that time, named after the game,
  the team's own channel, or a broadcaster ESPN lists), and a game with no channel says why not (no guide programme for it,
  only on a channel you hid, no channel for its broadcasters). Broadcasters cover US national and regional networks and
  Canadian, British and other European channels; a network matches only channels of its own country. Quality copies of
  one channel count once among the top suggestions.
- **Channels for games** (Settings → Sports): **Countries first** puts the channels of the countries you choose first;
  **Look for games in** finds the channels in another playlist.
- **This game** in the player's options: when the channel shows a game that is on or about to start, it lists the other
  channels showing it, and why.
- **Live now in multi-view**: choosing a tile's channel offers the games on now, with their channels.
- **Game reminders say Watch game** and play the best channel found for the game at that moment (your pick first).
- **Record games**: hold OK on a game → Record this game records it on its best channel, from kick-off to the sport's
  usual end. Settings → Sports → Record my teams' games (off by default) does it for every team you follow.
- **WNBA, CFL and PWHL** scores from ESPN, off until you pick them in Settings → Sports.
- **Live stats in Game details**: score by period, scoring plays (US sports), team stats side by side and injuries,
  refreshed every minute while the game is on. Hide scores leaves out what would tell the score.
- **EuroLeague, EuroCup and Liga ACB** (GitHub #205, Romerski): their games in your TV guide count as basketball, and
  channels named or grouped "Deportes" count as sports channels. There are no score cards for them: ESPN has no
  scoreboard for these leagues.
- **Sports Mode**: Settings → Sports → Open Tiviate in Sports Mode (off until you turn it on), or from Sports itself: your
  leagues and teams on the left, the day's games beside them and the chosen game playing in a big player, with Live TV
  inside it. Back leaves it.
- **Sports alerts when Tiviate is closed** (Settings → Sports, off until you turn it on): your teams' kick-offs, goals and
  final scores as notifications. Android lets an app check only every 15 minutes, so an alert can come up to 15 minutes
  late. With Hide scores on, they say no score.
- **Quality copies as one channel** (GitHub #202, Romerski): Settings → Playback → Show a channel's quality copies as one
  (off until you turn it on). "DAZN F1 4K / FHD / HD / SD" become one row; the quality you pick in Quality to play first
  plays, and the other copies are its sources and back-ups. Favorites and your own groups keep every copy.
- **Trakt and Simkl**: Settings → API keys → Trakt and Simkl. Connect with a code shown on the TV; the films and episodes
  you play are marked watched there, your watchlist shows in Movies & Series, and what you watched elsewhere is marked
  here. Nothing is sent until you connect. Tiviate uses Trakt but is not endorsed or certified by Trakt.
- **Fullscreen stays upright** (Reddit): Settings → Playback → Fullscreen stays upright makes the fullscreen button on a
  phone fill the upright screen instead of turning it sideways. Back returns to the list.
- **Look for more sound tracks** (reports 421, 422): when an HLS channel shows only one sound track, Audio offers Look for
  more sound tracks. It turns on Settings → Playback → Every sound track on HLS channels.
- **A single stream's link as a playlist** (a viewer's email): a channel's own HLS link added as an M3U link becomes that
  one channel, named after the playlist, instead of a list of stream pieces.
- **Tidier playlist settings** (Reddit): Settings → Playlists shows Use this playlist and Update now; the rest (Edit,
  Names editor, What to load, Choose countries, Lock with the PIN, Turn off, Move, Delete) is under More choices.

### Fixed
- **Ask Tiviate stopped working when the AI service retired its model** (reports 417, 423-428): with Gemini 2.5 and other
  retired models, Tiviate now moves to the model the service names, or else to the newest one of the same kind. If none
  works, Choose another model opens the list. A credit problem now says whether the account has no credit left or too
  many questions came at once.
- **Tiviate ran out of memory on small boxes** (report 433): devices that give apps little memory keep fewer pictures,
  pictures are let go once memory passes 80 %, a plain message says so if it stays nearly full, and the window after a
  crash says when Tiviate ran out of memory.
- **Phones: "Always open channels in another player"** (report 429) now also works when you pick a channel from the list
  or the TV guide.
- **Phones: the option sheets covered and dimmed the video** (GitHub #210, trmdi): they open below the video and leave it
  bright.
- **Option cards were cut off on narrow screens** (GitHub #211, crak3rjack): fewer, wider cards, and labels shrink to fit.
- **Search was slow with many guide sources** (reports 419, 431): it reads only the programmes of your playlists'
  channels, not the whole guide.

## 0.9.27 — 2026-12-25

### New
- **Subtitle sync** (GitHub #207, by rodvieirasilva): when subtitles come too early or too late, Options → Subtitle
  sync moves them later or earlier in 100 ms steps, up to a minute either way. It's kept for that channel, film or
  series, or for everything with "Apply to all". Also in Settings → Playback and through Ask Tiviate.
  After a seek with a delay set, a line from just before the new spot can be missed.

## 0.9.26 — 2026-12-24

### New
- **Sync with a code** (asked for by many): Settings → Sync → Sync code (encrypted) keeps one setup on all your TVs,
  phones and tablets across the internet, without an account, the way Brave's sync chain works. Your setup is locked
  on the device (AES-256-GCM, with a key made from the code) before it leaves; the server keeps only the locked bytes
  and can't read them. See the devices that use the code and remove one, change the code if it got out (the old one
  stops working at once), or delete it from the server. Playlist logins stay on each device unless you turn on
  "Sync playlist logins". The server's code is in `sync-relay/`; what it keeps is in PRIVACY.md.
- **Restore with a sync code** on the first screen: a new device gets the playlists, favourites, channel names and
  numbers and settings of your others. On a TV, the code can be sent from your phone.
- **Changes sync soon after you make them** (GitHub #203, Romerski): with "Sync by itself" on, a favourite, a group, a
  channel choice or a setting changed on one device goes to the others about half a minute later, not only when the
  app is opened or left.
- **Show Ask Tiviate** (GitHub #200, trmdi): Settings → AI assistant → Show Ask Tiviate off hides its buttons in the side
  menu, the options, Search and the phone's bar. Your key stays.
- **The Sources card can be hidden and moved** (GitHub #206, zlxyc): Settings → Remote control → Option cards now lists
  it like the other cards.

### Fixed
- **Tvheadend links with a login** (discussion #208, SileC): a link like `http://user:pass@host:9981/playlist/auth/channels`
  now also logs in where the server asks for a Digest login (Tvheadend's default), not only Basic.
- **Sync could undo another device's channel choices**: a device whose playlist hadn't loaded (its login wasn't entered
  yet) sent its empty channel list with any other change, and the other devices' hidden, renamed and renumbered
  channels went back. Each device now sends only what it changed; the choices it couldn't apply arrive once its
  channels have loaded. Also for Google Drive, WebDAV and folder sync.
- **The channel list opened a few rows above the playing channel** in a long group: it opens on the playing channel
  again, also before the list has finished loading.
- **Save to Downloads copied only a tiny list file** for a recording kept as HLS parts (0.9.25): those aren't offered
  until they can be saved whole.

## 0.9.25 — 2026-12-24

### New
- **Save a recording to Downloads** (GitHub #105, Denio-7): Recordings → Save to Downloads copies a finished recording to the Download/Tiviate folder, where a file manager can move it to a USB drive or share it. (Recordings kept as a folder on a FAT32 stick aren't offered yet.)
- **Order of the leagues** (discussion #184, drnks1-rgb): Settings → Sports → Order of the leagues puts the leagues in your order in Sports; those with a game on now still come first.

### Fixed
- **"Live events only" showed replays** (discussion #184): it now also leaves out replays, delayed showings and highlights on now, in the guide's own language (Repetição, Diferido, Wiederholung, Rediffusion, Highlights…).

## 0.9.24 — 2026-12-24

### New
- **A remote button for a channel** (GitHub #172): Settings → Remote control → Remote buttons → a button can play "Favorites: channel 1" to "channel 9", the channel in that place of your Favorites. Handy on boxes without number keys.
- **The Google Drive key from your phone** (GitHub #197): on a TV, Settings → Sync → Google Drive has "Easier with your phone": paste the client ID and secret on the phone instead of typing them with the remote.
- **Movies & Series: switch playlists on phones and tablets** (GitHub #201, found by djjuniord-boop): with two playlists or more that have films or series, the playlist chip sits next to Manage groups.

### Fixed
- **Subtitles picked on a live channel went back to CC seconds later** (report 410): some live streams list their tracks anew now and then; the subtitles and sound picked are put back on the new list.
- **Some channels took 5 seconds to switch with "Every sound track" on** (report 409): a channel whose stream can't be read that way plays the usual way until Tiviate restarts, also when its link changes each time.
- **Manage groups' Hide all and Show all were out of reach on a phone held upright** (GitHub #201): the buttons wrap onto a second line.

## 0.9.23 — 2026-12-24

### New
- **Each channel's sound and subtitles are remembered after Tiviate closes** (GitHub #172): the sound track and subtitles picked on a channel (subtitles off too) come back the next time it plays, also after a restart. They stay on the device they were picked on.

### Fixed
- **Phoenix TV and other FLV channels from ".php" links didn't play** (GitHub #174, found by zzq12345): their server sends a page asking for its own app when the player's name ("ExoPlayerLib") is in the request. When a link reads neither as a stream nor as an HLS list, Tiviate asks once more without that word.
- **A live FLV stream stamped hours in never showed a picture** (GitHub #174): when the first frame comes far past zero and the stream can't seek, it now starts at zero.
- **Ask Tiviate answered a channel's name with something else** (reports 405, 406): a message that is only a name, like "vtv", is looked up as a channel or programme.
- **Out of memory on Fire TV** (reports 403, 404): the cause isn't known yet; once Tiviate's memory passes 80 %, the log now says how much is in use and what was playing, so the next report shows it.

## 0.9.22 — 2026-12-24

### New
- **The TV side menu your way** (GitHub #198): Settings → Remote control → Side menu (show, hide, order) hides entries such as Ask Tiviate or Recordings and puts the rest in your order. TV always stays.
- **Left reaches the side menu from the video** (GitHub #198): in fullscreen, Left opens the channel list, then the groups (then your other playlists), and one more Left opens the side menu for Movies & Series, Sports, Recordings and the rest.
- **Back opens the menus** (Settings → General → Back, off by default; GitHub #198): in the TV guide, Back opens the groups, then the side menu, then leaves Tiviate.
- **Pick a sport** (discussion #199): Sports has a chip per sport (Football, Basketball, Ice hockey, American football…) above the games from your TV guide; a chip shows only that sport's games.
- **Sources from your other playlists** (Reddit): the player's Sources also lists the same channel in your other playlists, one per provider, to pick a link yourself instead of waiting for one to fail. It shows with two playlists or more.
- **The phone link's API is documented** (PR #196, #140): `docs/openapi.yaml`, kept true by a test.

## 0.9.21 — 2026-12-24

### Fixed
- **The time and battery sometimes stayed over a film or series held sideways on a phone**: the bars were hidden once, as the player opened, and nothing hid them again when something brought them back (turning the screen, the notification shade, Home and back, a call or an app on top). They are hidden again after each of those.

## 0.9.20 — 2026-12-24

### New
- **From the start** (discussion #184, #105): the programme on air plays from its beginning through the channel's archive, from the player's options or the TV guide's long-OK menu. The bar can't jump past now; at the live edge or the programme's end it goes on live.
- **Every sound track on HLS channels** (Settings → Playback, off by default; reports 278, 279, 330): channels that show one sound track where other players show two read the stream's own tracks. Any trouble falls back to the usual player.
- **Guide time per channel in minutes** (Reddit, ex58): the channel menu's Guide time now has ±5, 10, 15 and 45 minute steps and shows its value; the guide updates at once.
- **Phones** (#190, discussion #189): Audio, Subtitles, Quality and the Sleep timer open as a sheet over the upright screen; Picture-in-picture and Other player are in the row; Ask Tiviate is in the bottom bar.
- **Manage groups for Movies & Series on phones and tablets** (Reddit): a button on the page; it was only in a menu the remote's Left opens.
- **Filter for long AI model lists** (#192): a word like "free" or "deepseek" narrows OpenRouter's list.

### Fixed
- **Sync carried one box's playback settings to the others** (Reddit, n8th8n): tunnelling, decoders, refresh rate, buffer, passthrough, audio offset and sound options now stay on each device; a backup still keeps them.
- **Deleting a recording froze Tiviate, and keys pressed meanwhile closed it** (#191): the files are deleted in the background, and the row says "Deleting…".
- **Google Drive sync refused with "invalid_scope"** (#197): Google's TV sign-in doesn't allow the hidden app folder, so the setup now goes to a "Tiviate" folder the app made (it still sees only its own files), and Google's own error is shown. Sign in again once.
- **Playlist links with the login in them** (`http://user:pass@server/…`) answered 401 (#193): the login is sent.
- **Ask Tiviate**: "No model chosen" when the key was missing (report 397); a computer-use preview model picked automatically, which free accounts can't use (reports 388-393).
- **One stalled channel made every channel use the software video decoder** until Tiviate restarted: slow, with greyish colours on some TVs (#172). It now applies to that channel only.
- **The info bar over bright pictures when OK opens the options** (discussion #183): it gets the info bar's dark backing there too.
- **The phone's channel search** looks in every playlist, as Search does (report 402).
- **A USB drive plugged in while Tiviate runs** shows up in the recording folders (discussion #194).
- **Home screen cards** on a half-clear grey: dark logos were lost on the dark background (discussion #195).
- **Last channel and the Recent cards** have icons of their own (report 394).

## 0.9.19 — 2026-12-23

### Fixed
- **The TV guide closed Tiviate** on a box whose guide had an entry lasting weeks (reports 385, 386): its tile was laid out millions of pixels wide, more than the screen system can measure. A tile now reaches at most two screens past the guide's view.

## 0.9.18 — 2026-12-23

### New
- **Volume boost and Night mode** (Settings → Playback; Reddit, iAm_Dhillon), off by default: louder than the TV's maximum, or loud parts quieter and quiet speech louder. Decoded sound only (passthrough skips it).
- **Wide cards in the TV home-screen rows** (discussion #133): the channel's logo fitted inside a 16:9 card instead of cut off by a square one.
- **Record from the archive** (#105, Denio-7): while an archived programme plays, Record saves that programme (with a time limit, as some archive links never end).
- **Age ratings** (discussion #177): a film's or series' rating on its page (TMDB key), and Parental control → "Ask for the PIN for titles rated" (12+, 16+, 18+).
- **Search by actor or director** (discussion #176): with "Also search descriptions, cast and directors" on and a TMDB key, their films and series in your library.
- **Multi-view**: one big picture and two small, a small picture over a big one, and Sound off (discussion #122).
- **Info bar transparency** (Settings → Appearance; discussion #183): the info bar's own setting, dark by default. "Panel transparency" made for the guide no longer thins it over bright pictures.
- **Translation colour** for AI subtitles (discussion #175), and the TV's caption colour used when the subtitle look is "TV setting". With the original shown too, each line stays on one line, a little smaller when long, instead of four lines over the picture.
- **Picture subtitles position** (Settings → Playback; #172): DVB subtitles sent as pictures moved down or up from where the channel puts them.
- **Phones**: the row below the video holds This channel and the playing channel's Audio, Subtitles and Quality, and Ask Tiviate (#190, discussion #189); Channels and TV guide were the bottom bar's buttons again.
- **"Sync from another device"** on the first screen (Reddit): set up one box, then sync the others before adding any playlist.
- **Sports** as an action for a remote button (discussion #184).
- **Recording**: a recording started now begins at the live edge, not hours back in the channel's rewind window; a late booking takes the programme from its start (#185, PR #187 by rburns51).
- **Match TV refresh rate**: the frame rate is measured right for streams with timestamps in whole milliseconds (PR #188 by rburns51).
- **Phone link**: the fixed code opens on phones, sits last in Remote control and is edited in a dialog (PR #182 by rodvieirasilva).

### Fixed
- **Full HD channels that never started on Samsung phones** (reports 327, 336): their MP2 sound went to Samsung's own decoder, which held them. Tiviate's FFmpeg decoder takes MP2 there now, as VLC and Kodi do. A channel left loading now notes which decoder held it.
- **Speed in the archive did nothing** on some boxes (discussion #184): passthrough sound and tunnelling play only at 1×, so another speed decodes the sound until the next channel.
- **A crash opening "Channels without a guide"** while a playlist updated (report 332).
- **The resolution tag** said 576p for 1216×684 (#186): it now names the nearest usual size.
- **The channel list's details** show the playing channel's quality, sound and its audio and subtitle languages (discussion #173; they were only in the info bar).
- **Names editor**: the remote couldn't reach Apply (Reddit); the editor is its own window now.
- **Ask Tiviate**: with no model chosen it takes one from the service's list (reports 333–335); a busy service is asked once more (326) and a retired model swapped for another (331).
- **FLV channels**: the log names a picture format the player can't read in FLV, and why a stream wasn't read before it was tried as HLS (#174).
- **Multi-view**: an empty picture's list opens on its first channel, not on a layout (OK there changed the layout), and OK right after opening Multi-view works without an arrow first.
- **The first screen's buttons** wrap on the TV instead of cutting the last one's words.

## 0.9.17 — 2026-12-22

### Fixed
- **Recordings on FAT32 drives stopped at 4 GB** (discussion #180), the most a file can hold on most USB sticks: long Full HD recordings and matches were cut. On a FAT32 drive a recording is now kept as a folder: HLS channels segment by segment, other channels in parts of 256 MB, each with a list that plays it as one recording. On other drives recordings stay one file.

## 0.9.16 — 2026-12-22

### Fixed
- **Archive that got stuck after a jump** (report 325, #105): some providers answer the archive link (`?utc=`) with a short list that holds only what has played so far of a timeshift from the programme, so a jump further waited for data that never came. Tiviate now opens the archive again from the new place, and the bar keeps the right time while such a list moves on.
- **Clearer reports**: a live list that stops updating is named in words instead of a code name that pointed elsewhere (report 324).

## 0.9.15 — 2026-12-22

### New
- **Stalker portals' own TV guide** (#142, report 322): a portal playlist without a guide link now fills the TV guide from the portal itself, as a MAG box does.
- **Settings → Parental control → "Hide adult films and series"** (discussion #177), off by default: films and series the provider marks for adults, and the ones whose name or group says XXX, 18+ or Adult, leave every list, also inside ordinary groups. Providers send no age ratings, so this goes by those marks.
- **Settings → Appearance → "Also search descriptions, cast and directors"** (discussion #176), off by default: search also finds programmes by words in their description, and series by their cast, director and story.
- **Settings → Remote control → "Fixed code"** (PR #181 by rodvieirasilva, #140), off by default: "Easier with your phone" and Wi-Fi sync can keep a code you choose (6 digits or more) instead of a new one each time. Wrong codes still lock for a while; the code stays on this device (not in backups or sync).
- **Recordings keep the stream's subtitles** (PR #178 by dav-hofmann): they show when the recording plays. A subtitle list that doesn't load is left out; picture and sound record as before.

### Fixed
- **A film or recording went black after the home screen** (#179): back in Tiviate, it goes on from where it was.
- **Ask Tiviate on Groq's free plan** ("Request too large", report 321): asked again with a shorter list of settings, which fits the plan's limit.
- **OpenRouter models that need credits** now say so, and that models ending in ":free" work without them (report 320).
- **Panel transparency** now reaches the TV guide shown over the video (report 248).

## 0.9.14 — 2026-12-22

### Fixed
- **Archive (catch-up) going back to the start after a jump or a reconnect** (#105): an Xtream or Flussonic archive that arrives as one .ts stream can't seek, and the player sent every jump in it, and every reconnect, back to the programme's start. Tiviate now reopens the archive from the new place, the way other IPTV players do. The bar shows the place, and the report names it ("Archive reopened …").
- **More archive links to try** when the first doesn't play: Xtream's archive as HLS (`.m3u8`) and its older `timeshift.php` form, and on Huawei/ZTE servers the `/TVOD/` form of a `/PLTV/` channel.
- **Record while watching the archive recorded the live channel** (#105): Record isn't offered while an archive plays.
- **AI subtitles: the original line disappeared** with "Show the original above the translation" on, and a repeated line stopped the translation of the next one (discussion #175).
- **Pluto TV channels stalling** after a few minutes (reports 300, 301, 319): each channel now starts a Pluto session of its own instead of reusing the one written in the playlist.

## 0.9.13 — 2026-12-22

### Fixed
- **Stalker portals where channels didn't play** ("some portals work, some don't"): Tiviate asked the portal for a new link (create_link) for every channel, and some portals hand out links their stream server refuses (HTTP 404). Now each channel plays the way a MAG box plays it: its own link, unless the portal says that channel needs a new one. If the first choice fails, the other is tried, and the portal is remembered for the rest of its channels (report 305, Reddit). A portal's answer given as plain text is read too.
- **Stalker streams stopping after a few minutes** on some portals: while a portal channel plays, Tiviate tells the portal every 2 minutes that the box is still there, as a MAG box does.
- **A channel whose sound no decoder can play** (report 293: AAC sound with no channels) failed completely; it now plays without the sound and says so.
- **Rewind live TV ran a Fire TV out of memory** (report 297): each part of the rewind buffer is written straight to storage instead of being copied in memory first.
- **The names editor didn't remove prefixes or suffixes** (report 314): it now finds them whatever the spaces around their signs ("UK:" also removes "UK :"), and also with "Tidier channel names" on.
- **Gemini's error messages showed as code** ("[{"): their text is shown now, such as "This model is currently experiencing high demand" (reports 309, 311).

### New
- **M3U links with the provider's login in them** (get.php?username=…): the account's expiry date shows in Settings → Playlists, and when the playlist names no guide, the provider's own guide is added (report 292).

## 0.9.12 — 2026-12-22

### Fixed
- **Archive (catch-up) that never played** on providers whose archive link answers like live TV but starts at the programme (`?utc=`, `?offset=…&utcstart=`): Tiviate took it for live TV and gave up. It now checks where the list starts, or compares it with the channel's live list, and plays the archive (#105, discussion #99, reports 299, 315, 244).
- **"Another player" (VLC, MX Player) did nothing on Stalker portal channels**: the portal's real link is now asked for first and handed over (report 318).
- **FHD channels "stuck loading" with the stream already downloaded**: when a decoder takes data but gives nothing back, Tiviate now moves to the software one by itself (report 318).
- **Numbers after the programme times in the TV guide** ("· 567390586"): those were the provider's own programme ids, now left out; real episode numbers still show (discussion #171).

### New
- **The programme's description** in the TV guide's header also beside the smaller video preview (discussion #171).
- **Sound tracks and subtitles in the channel details**: "Audio: DE · EN" and "Subtitles: DE · EN" when a channel has them (discussion #173).
- **Settings → AI assistant → "Show the original above the translation"** for AI subtitles, off by default (discussion #175).
- **Subtitle position "Just above the bottom"**, between "At the bottom" and "A little higher" (#169).
- **Clearer logs** for the developer: why an archive link was taken for live TV, which decoder a stall is in, the player a channel was handed to. Problems Tiviate handles itself (a playlist link that falls back to the panel) are no longer sent as automatic reports.

## 0.9.11 — 2026-12-22

### Fixed
- **Continue watching kept only some series**: when the provider was slow to say which episode comes next, the card was dropped. Each series watched keeps its card now (one that opens the series when the provider doesn't answer), and the next episode is remembered over a restart. Going back to Movies & Series is quicker: series on My list and films looked at keep their details on the device (TychoKamphuis, PR #166).
- **The subtitle list could show the tracks of the channel before**: it now follows the tracks as they change (rodvieirasilva, PR #136).

### New
- **My list tab** in Movies & Series on TV, before Movies and Series: Continue watching and the titles on My list, without asking the provider (PR #166).
- **Settings → Playback → "Sync DVB subtitles to the picture (beta)"**, off by default: for providers whose DVB subtitles run on another clock than the picture (PR #136).
- Search shows a spinner while it is still looking (PR #166).

## 0.9.10 — 2026-12-22

### Fixed
- **Settings → AI assistant closed Tiviate** when the service address didn't start with `http://` or `https://`, or was left blank, and "Save and check" was pressed (reports 307, 308, 313). It now says to check the address. A key pasted with a character a key can't have, or a service answering in an unexpected way, now shows an error too, never a crash.
- **DVB subtitles showed nothing**: channels that send subtitles as pictures (DVB, in MPEG-TS) now show them (#172; found by rodvieirasilva in PR #136).
- **FLV channels played without sound** when the stream's header said it had none but sent AAC sound anyway (#174).
- **A channel stuttered when the device's video decoder gave its pictures out of order** (#170, a 1080i channel on a Lenovo tablet): Tiviate now notices and moves to the device's next decoder.
- **Left in Settings → TV guide** went to the top of that list instead of back to the sections (#105).

## 0.9.9 — 2026-12-21

### New
- **Ask Tiviate, an AI assistant with your own key** (Settings → AI assistant): Claude, ChatGPT, Gemini, Grok, DeepSeek,
  Qwen, Kimi, GLM, MiniMax, Mistral, Groq, OpenRouter, Ollama on your computer, or any OpenAI-compatible service. Ask in
  your own words, typed or spoken:
  - live TV: play a channel by name or number, the previous channel, a group's channels, favourites, what's on now and
    later, Radar, a programme from the archive or from its start;
  - the player: pause, skip forward and back, speed, reload, picture-in-picture, another link, another player (VLC),
    sound and subtitle tracks, the sleep timer;
  - Movies & Series: find titles and play them (a film from where you stopped, a series' next episode), Continue
    watching, My list, recently added, categories; play a recording;
  - multi-view with the channels you name; hide, show and rename channels and groups (with Undo); find the channels
    without a guide and link the right one (with Undo);
  - Sports: today's, yesterday's and tomorrow's games with scores and the channels showing them, following teams;
  - reminders and recordings (also every episode of a show), and cancelling the ones still to come;
  - playlists: switch, update, when an Xtream account expires; Tiviate's version and updates;
  - settings: changes 110+ of them (each with Undo) and says where the others are, with a button that opens them;
  - "how do I…" questions about the whole app, and "why isn't this channel playing?" from Tiviate's own log, with a
    button that sends the developer a report.
  In the side menu, in Search (the sparkle next to the microphone, or "Ask Tiviate about…" when nothing is found), as a
  player option card (so a remote button can open it), on phones, and from a phone on the same Wi-Fi ("Type on your
  phone": type or speak there, for Fire TV whose microphone is Alexa's). It remembers the conversation after a restart.
  Off until you choose a service; your logins and links never go to the AI, and the key stays on the device (see
  PRIVACY.md).
- **AI subtitles** (Settings → AI assistant, each off until you turn it on): **translate subtitles** into your language
  as they appear, and, as a test, **live subtitles from the sound** with a service that offers speech-to-text (OpenAI,
  Groq).
- **Sports and Radar open at once**: they load in the background from the TV guide on the device (Reddit).
- **Subtitle size, position and background** (Settings → Playback), over the TV's caption style (#165).
- **"All channels in all playlists"** in the groups (Settings → Appearance → Groups list) (#139).
- **The channel list alone**: Settings → Appearance → Screens → "The channel's details beside the list" (discussion #131).
- **The Sources tile names each link** with its playlist and, once played, its resolution (discussion #167).
- **"Catch-up" in the corner while the archive plays** can be turned off (Settings → Playback) (#105).

### Fixed
- **Car screens (Android Automotive)**: a shaky tap on the channel tile scrolled the row instead of opening the list, and
  Back did nothing; Back now opens the TV guide on screens that never turn upright (#155).
- **An archive link that loads its list and then never plays** gives way to the next kind of link by itself (iLook, #105).
- **The Archive tile** shows in fullscreen on phones too, and opens the channel's programmes (#105).
- **Reports now say which video and sound decoders a channel used** and how much was loaded when it stopped, to find why
  some Full HD channels stop after a second (Reddit).

## 0.9.8 — 2026-12-21

### Fixed
- **Out of memory on Fire TV sticks**: the player's buffer now stays within a quarter of the app's memory (a film could fill
  it), and a playlist whose server is gone or a guide link that always fails no longer makes every start, and every return
  from the home screen, download all the guides again (reports 280–295).
- **Live TV rewind ran out of memory** on channels that stop marking keyframes (report #289), and lets go of the channel's
  connection when it's left or gives up (#159).
- **Pressing "Up one folder" quickly in the file browser closed Tiviate** (report #261).
- **On TVs, "Restore a backup" works with the remote**: Tiviate's own folder list opens in the folder backups are saved to,
  where Fire TV's picker showed the file but couldn't select it (Reddit).
- **Updates opened a file manager on Haier TVs**: Tiviate now asks Android's installer by name (discussion #148).
- **"Match TV refresh rate" picked 25 or 30 Hz** on TVs that offer them: 25 fps now gets 50 Hz and 30 fps 60 Hz
  (discussion #121).
- **Search found Chinese, Japanese and Korean words only at the start of a name**: now anywhere in it (discussion #141).
- **A new group added by an Xtream provider didn't appear**: a channel now shows in every group the provider lists it in
  (Reddit, #161).
- **The channel list described the live programme while an archived one played** (#153).
- **Guide downloads stalled at about 76 % over HTTP/2** (#163).
- **Big M3U panels**: a `get.php` link that times out or answers HTTP 884 loads through the panel's API; Choose countries
  works on phones and keeps Norway; a deleted playlist leaves the list at once (#164).
- **A recording cut short by Android stayed "Recording"** for ever: it goes on in the same file or ends with what it saved
  (#157, #162); every recording gets a file of its own (#158); series recordings are booked by the background update too (#144).
- **Back from another player** (VLC, MX) with "Always open channels in another player", Tiviate's own player no longer starts
  the channel again (Reddit).
- **"Show the status bar when the phone is upright" off** now stays off after fullscreen video, and the video reaches the top
  (#73, email).
- **Phones held sideways at small sizes**: the info bar stays at the bottom and the option tiles keep their labels (#150).
- **A provider's 407** now says the account is in use elsewhere, instead of "Can't reach the stream".

### New
- **Recording channels whose sound comes separately** (a folder with the picture and every sound track). Contributed by
  @dav-hofmann (#154).
- **Full stereo upmix** with an adjustable rear speaker level. Contributed by @TychoKamphuis (#147).
- **Settings → Playback → "Restart a channel stuck loading after"**, 5 to 30 seconds (Reddit).
- **Settings → TV guide → "Show Radar"** to take Radar out of the side menus (Reddit).
- **Phones: the channel list** has a tinted row for the playing channel, a › that opens a channel's programmes and grey
  progress bars on the others (#145).
- **Phones: programme descriptions** under what's on and under each programme in This channel, with "Programme descriptions"
  on; before, only a programme's details showed them (#146).

### Security
- **Wrong phone-link codes lock it for a while**, twice as long each time. Contributed by @rburns51 (#160).

Thanks to @rburns51 for #144, #158, #159, #160, #161 and #162, and to @djjuniord-boop for the patches in #164.

## 0.9.7 — 2026-12-17

### Fixed
- **Tiviate could close while streams loaded** when two connections stored a server's cookies at the same moment (report #249).
- **A series' season closed Tiviate** when the provider listed an episode twice; it is shown once now, and "next episode" no
  longer plays it again (report #251).
- **Picking subtitles reset the sound track to the first one** with subtitles on "for all channels" (GitHub #137).
- **"Match TV refresh rate" never switched with tunneling on** for streams that don't state their frame rate (most MPEG-TS
  channels): Tiviate now counts the frames shown to find it (discussion #121).
- **The "New" mark broke into one letter per line** in a tight row (GitHub #97).

### Improved
- **Easier to read**: times, descriptions and past programmes in a brighter colour, past programmes no longer faded, and the info
  banner dark behind all its text instead of fading out under the channel name (Reddit).
- **Programmes booked to record have a red dot in the TV guide**, so they aren't booked twice (Reddit).
- **Recordings in the player's options** (once there are any), next to Movies & Series, which now has its own icon (Reddit).
- **Record after the end: 45 and 90 minutes** too, for sports that run long (Reddit).
- **Search**: the channel playing has the green bars, and what's on now has its progress bar (GitHub #124).
- **Home screen rows on Fire TV** with launchers that show them, such as Projectivy (discussion #133).
- **Audio, subtitle and quality picks find their track by what it is**, not its place in a list that may have changed while the
  picker was open. Contributed by @rodvieirasilva (#135).

## 0.9.6 — 2026-12-16

### Fixed
- **Live TV froze while the sound played on** with some boxes' own video decoder (Reddit and report #240, Google TV
  Streamer): when no new picture comes for six seconds while the sound plays, Tiviate switches to the software video
  decoder by itself and carries on (the same as "Prefer software video decoder"), and the report says so.
- **The sound track picked on a channel is remembered for it** too, like the subtitles in 0.9.5 (GitHub #134, zlxyc).
- **The archive of "append" playlists asked a wrong address** when the channel's link had no query: `manifest.mpd&offset=…`
  instead of `manifest.mpd?offset=…`, which servers refused (report #232).
- **Playback stopped with "Detaching surface timed out"** on slower boxes as the picture moved between the guide's preview and
  fullscreen, in the archive and live (report #237, Vontar X3): the player now waits for the box.
- **The phone guide could close Tiviate** when the channel list emptied (a playlist update) while it was finding the channel
  playing (report #231).

### Improved
- **Movies & Series in the player's options** (after Exit), so it is one press away also with the TV guide turned off
  (discussion #15).
- **Settings → Appearance → "Solid black info bar"**: the info bar on solid black instead of a fade over the picture
  (Reddit).
- **Phones, Back at the first screen while the sound plays on in the background** leaves Tiviate as Home does, instead of
  closing it: coming back no longer starts the stream again (GitHub #115).
- **Match TV refresh rate**: the setting's text says what it does, 50 Hz for 25 or 50 fps and 60 Hz for 30 or 60 fps
  (discussion #121).

## 0.9.5 — 2026-12-16

### Fixed
- **Channels that said "Your provider denied access" or "This channel's protection couldn't be unlocked" while other
  players showed them.** Tiviate now reads playlists the way those players do:
  - request headers from `#EXTHTTP:{"cookie":…}` lines, from Kodi's `link|Cookie=…&User-Agent=…`, and from Kodi's
    `stream_headers` / `manifest_headers`, sent with every request for the channel (stream, pieces, licence, multi-view,
    recording);
  - cookies a server sets are sent back to it while Tiviate is open;
  - a DASH manifest reached with a token in its address passes the token on to its pieces (`manifest.mpd?token=…`
    links that stayed black, GitHub #127);
  - ClearKey licence servers that answer with plain `kid:key`, `{"kid":"key"}` or base64 keys, or take only a GET.
- **The remote froze while a very big guide updated** on slower TVs (GitHub #130, TCL Android 9): the guide is now read
  at background priority with short pauses, so the screen keeps answering; the update takes a few seconds longer.
- **Subtitles picked on a channel are remembered for it** (a language, or Off) and come back when you return, whatever
  "Enable subtitles on all channels" says (GitHub #126, zlxyc).

### Improved
- **Channel list with the small video window**: the columns are shares of the screen, so on every TV the third column
  holds the whole video window with the full description under it (discussion #121's sketch; GitHub #127).
- **Right on a programme beside the channel list** opens its whole description, picture and times (GitHub #127).
- **TV guide**: the description at the top uses all the room there is instead of four lines (discussion #132).
- **Search**: each channel found shows what's on now (GitHub #124, trmdi).
- **Match TV refresh rate**: the report now says the channel's frame rate, the screen's mode, the modes on offer and the
  one picked (discussion #121).

## 0.9.4 — 2026-12-16

### Fixed
- **Full HD channels looping**: a channel started for a moment, then loaded again every 20 to 40 seconds, with no
  error, while other players showed it fine (report #234, gilvicentefc). Its server gives the live stream a made-up
  length, and the player went to that "end" to measure the stream, on a second connection that never brought the
  picture. Live channels are now read as they come, as other players do; films, recordings and the archive keep
  their length for seeking. A stream stuck loading is now written in the report too.

## 0.9.3 — 2026-12-16

### New
- **Stalker portals: Movies & Series.** A portal's films and series now load into Movies & Series, in the portal's
  groups, as for an Xtream login; series open on their seasons and episodes, and everything plays through a fresh link
  from the portal (GitHub #108, kidkanjas). Series that older portals list among their films show as series too.
- **Stalker portals: the archive.** Channels with an archive on the portal (tv_archive) can play aired programmes, from
  the TV guide or with Left, through the portal's own guide (GitHub #111).

### Fixed
- **Phone guide: a sideways drag turned into scrolling** when the finger drifted up or down. Which way a drag goes is
  now decided at its start, and a sideways one stays sideways (GitHub #123, trmdi).

### Improved
- **The player's channel list with the preview window**: the programme's description goes under the video, whole,
  instead of four lines at the foot of the programmes (discussion #121, puxxi2003).
- **Multi-view, one big and three small**: hold OK on a small picture (double tap or long press on a touch screen) to
  make it the big one (discussion #122, AlexYangYH).

## 0.9.2 — 2026-12-15

### A new look on TV
- **TV guide**: each show says how long is left (or "Starts in 7 min") and when it ends, with the episode and a "New"
  mark; the time now in a bubble over its line; moving bars on the channel playing; a channel without a guide is one
  quiet row ("No guide · OK plays the channel"). Shows can be coloured by genre (Settings → Appearance, off by default).
  Shows too short for a name are joined into one tile ("+3"), and a time label is shown whole or not at all.
- **OK on a show still to come** offers Remind me, Record and Watch now. The long-press options are grouped in panels.
- **Search**, **Sports** (the day, "Live events only" and the leagues on the left, the big game beside the preview on
  top, the games by state below, placeholders while loading) and **Radar** (the kinds with how many shows each has, a
  timeline with a Now line that opens on what just started, the show's details on the right).
- **Movies & Series**: film and series pages with the poster, the facts, the story and the credits; Play goes on where
  you stopped ("Resume from 12:40 · S1 E3"); seasons as tabs and episodes as cards; "More like this" from the same group.
- **The player's channel list**: the groups with icons and counts as in the guide, on solid panels; the programme on
  now marked in a channel's list.
- **Add playlist**, **Settings** and the **welcome screen** redesigned.

### Phones
- **Live**: the playlist first in the row under the video, and a channel search right there (the video keeps playing).
- **TV guide**: one straight line for the time now; short shows joined; one short line under each title; an hour on
  screen by default (Settings → TV guide changes it); the Now button only once now is out of view.
- **Movies & Series**: a carousel that no longer shakes the page and shows the whole poster; "Show all ›" beside each
  row; new film and series pages with Play across the width.
- **The tabs stay on Search and Settings.** Settings pages scroll under a small title bar, and a long value no longer
  squeezes the setting's name.
- **Add playlist**: the button stays at the bottom within reach; rarely used fields fold under "Advanced".

### Fixed
- **The phone guide's first tiles shook while dragging** (GitHub #89).
- **The guide's top area**: a programme's picture ran over its title and description on some screens; the picture now only
  shows where the text keeps its room (GitHub #113).
- **On phones, Back, Save or Cancel on a playlist's edit page went to the top of Settings**; it now returns to Playlists (GitHub #116).
- **Channels from iptv-org playlists found no guide**: their ids carry the feed ("arte.de@SD") and guides write "ARTE.de"; they now match (GitHub #114).
- **Catch-up showed the programme on air now** in the info bar and under the phone's video; it shows the one being watched (reports #229).
- **Device sync emptied the guide** on the other TV when the playlists differed: it now loads the guide again after the
  channels, and a TV waking from sleep checks for an old guide as Tiviate does at start (Reddit, n8th8n).
- **Films could play stretched** with no way to fix it: the film player has a Display button (Fit, Stretch, Fill screen…),
  kept apart from live TV's (Reddit, n8th8n).
- **Back from a search result** puts the focus on that result again, not in the search box (Reddit, n8th8n).
- **"Two-line channel names"** now also works in the TV guide (Reddit, Habsforthewin).
- **Reorder on phones**: a picked group or channel goes to the top or the bottom in one tap (Reddit, opolanin26).
- **Radar**: after choosing a kind, Right goes to its newest show that started.
- **A car screen's system bar covered the video and the menu** (a bar that can't be hidden, at the top): Tiviate now
  keeps clear of it on such screens (GitHub #120).
- **New setting**: Settings → Appearance → "Show video and sound details" hides the resolution and sound badges in the
  info bar (Reddit, Fickle_Orange_1787).
- **After switching playlists** the guide's top showed the last playlist's programme.
- **Left onto the show on air** now brings the guide back to now.
- **Back** with "Download season" or a text box open left the page; Back now also closes "Who's watching?".
- **Focus rings cut off** at the edges of lists and dialogs.
- **Search or Sports → full screen → Back** opens the guide on the playing channel's group.
- **"The episodes couldn't be loaded"** after a series page loaded twice.
- **A playlist named "… guide"** no longer gets "guide" twice in its guide's name.
- **Another player** (Settings → Playback): the one you pick is remembered.

## 0.9.1 — 2026-12-14

### Fixed
- **Blank space in the TV guide** (GitHub #98, and the owner's TV): a programme longer than the time on screen (a film
  that began earlier) was cut short, leaving the rest of its row empty. It now runs to its real end, on TVs and phones.
- **Same-Wi-Fi sync always failed** (GitHub #104; Reddit): "NetworkOnMainThreadException". Sync now talks to the other
  device in the background.
- **A crash on some ".m3u8" links** (report #178): a link that streams video instead of a list filled the memory; it is
  now played as a stream, and a list is never read past 2 MB.
- **The archive of channels whose link carries a token** (GitHub #103): with `catchup="append"` the archive's part was
  added with a second "?", which the server refused; it now goes on with "&".
- **Down on the "Unavailable" card** (GitHub #100) no longer slips to the options behind it.
- **An extra guide link typed and then "Update guide now"** (GitHub #106) is now added instead of lost.
- **The programmes beside the channel list** (GitHub #84) now show on boxes that call themselves tablets.
- **Back from a film or series opened from Search** (Reddit) comes back to the results, not an empty search.
- **Back in Movies & Series** (Reddit, dberthia) keeps the grid's sort and place.
- **Hidden groups no longer show in Reorder** (Reddit), for TV groups and for Movies & Series.
- **Programme pictures** (GitHub #97) show whole instead of cropped, and are never bigger than the video beside them
  (GitHub #102, with the smaller preview).
- **Radar's focused button** is no longer cut off at the top.

### Added
- **Smooth scrolling in the phone's TV guide** (GitHub #89): it follows the finger instead of jumping 2 minutes at a
  time, with the times on the half hours. **Time shown in the guide** (Settings → TV guide, phones and tablets): less
  time on screen makes each programme wider.
- **A Live button on the progress bar** (Sofiane): after rewinding live TV or from the archive, on phones and tablets;
  on a TV, Options → Back to live now also shows after rewinding.
- **Reminders that switch channel** (GitHub #94): Settings → TV guide → "Switch to the channel when it starts". The
  reminder counts down and, if nobody answers, plays the channel when the programme starts.
- **Global favorites in your own order** (email, Juan Carlos): long press → Reorder channels arranges favourites of
  several playlists in one list.
- **A filter in Manage groups** (Reddit, dberthia): type part of a name; Hide all, Show all and Invert then act on the
  groups it shows (for example every group of one language).
- **TV guide font size** (Reddit, dberthia): the guide's text apart from the rest of the app (Settings → Appearance).
- **Multi-view: two pictures side by side** (Reddit, dberthia), besides four equal and one big with three small.
- **Stalker portals with a username and password** (GitHub #109): two optional fields in the portal form.
- **The picture quality on the guide's preview** (discussion #107): 720p, 1080p, 4K.
- **Reload in Option cards** (GitHub #84), so it can be ordered and hidden like the others.
- **"Last channel"**: the option that goes back to the channel watched before is no longer called "Previous channel"
  (Reddit, dberthia).
- **No frame behind channel logos** once a logo has loaded (Sofiane).

## 0.9.0 — 2026-12-11

### Fixed
- **A playlist stuck on "Connecting to your provider", and playlists that couldn't be deleted** (GitHub #90): a big TV
  guide still downloading held up loading and deleting every playlist; guides, playlists and films now load side by
  side, and Delete no longer waits for a load that hangs.
- **HD channels that never opened** (TOX3, report #166): their HLS playlist describes other tracks than the stream has;
  Tiviate now reads the stream itself instead of trying a link form the provider refuses.
- **Channels with MPEG Layer 2 sound** (GitHub #88, Fire TV Stick 4K Max): when the box's own sound decoder fails,
  Tiviate plays the channel again with its software decoder.
- **Leaving the app while a channel loads** (GitHub #86): back in Tiviate, the channel plays again instead of "Tap a
  channel".
- **Same-Wi-Fi sync** (GitHub #92): it says why it failed (wrong code, or the other device didn't answer), and works
  when the network gives the other device an IPv6 address.
- **Backups on TVs without a Download folder** (GitHub #92, Dune): saved in Documents/Tiviate, which a file manager opens,
  instead of Tiviate's own hidden folder.
- **A playlist file on a USB drive** (report #162, Android 9): the drives are listed in the file browser once storage
  access is allowed.
- **The TV guide while scrolling** (GitHub #89): titles no longer re-wrap on every frame, and slivers too narrow for a
  title show no lone "…".

### Added
- **Reload** (GitHub #87): in the player's options, over the video on phones, and for a remote button: a frozen stream
  starts again without zapping away.
- **Largest text** (discussion #20): Settings → Appearance → Font size → Largest, with taller TV guide rows.
- **Start times in the phone's TV guide** (GitHub #89), under each title.
- **Manage Favorites from Global favorites**: moves the favourites of the channel's playlist.
- **Car steering-wheel Next/Previous through Android Auto** (GitHub #76, PR #91 by slzn): the media buttons session now
  has a title, which Android Auto needs.

## 0.8.9 — 2026-12-11

### Added
- **Playlists as sections in the groups** (Reddit, LAUNCHdano): with several playlists, the groups start with **All
  playlists** (Global favorites and **Recent from all playlists**), then each playlist as a section: the one in use open
  with its groups, the others closed (OK switches to one). OK on the open one closes it, and opens it again. In the TV
  guide, the player's channel list and the phone's Groups sheet; Settings → Appearance can turn it off.
- **The channel's programmes beside the channel list** (GitHub #83, #84; TV): Right goes to them, with what the channel
  aired (when its archive has it) above what's on now and later. OK plays an aired one from the archive, the one on now,
  or sets a reminder for a later one; Left or Back returns to the channel. Settings → Appearance can turn it off.
- **Search looks in every playlist** (Reddit, n8th8n): channels, programmes, films and series of the other enabled
  playlists come after the one in use, with the playlist's name.
- **Movies & Series from the playlist that has them** (n8th8n): live TV from an M3U link and films from an Xtream
  account beside it now work together.
- **Series in the phone's bottom bar** (report #159), next to Movies.
- **Lock groups in Movies & Series** (Reddit, WillingObscurity): Manage groups → Lock groups; their films and series
  ask for the PIN.
- **The TV guide stays in the player's options with the guide turned off** (Reddit, Vincenz-G), when the playlist has
  one; Right and Back keep their guide-less ways.
- **Films and series point to TMDB**: without a key, the details say what a free TMDB key adds (descriptions, pictures,
  cast) and open Settings → API keys.

- **Phones: Manage groups from the Groups list** (Reddit, opolanin26), to put them in order quickly.
- **Backup server addresses** for Xtream accounts (Add/Edit playlist): when the server doesn't answer, Tiviate tries the
  provider's other addresses, for the playlist's update and for a channel that can't connect; the one that answers
  becomes the server.
- **Record series**: hold OK on a programme (Menu in the guide) → Record series, every airing or skipping repeats; the
  show's coming airings on that channel are booked as the guide lists them.
- **Download a whole season**, now or tonight at 2:00, one episode after another (Settings → Recording → downloads on).
- **Mark season watched**, and **Episodes** in the film/episode player to jump to any episode.
- **Goal alerts for my teams** (Settings → Sports, with scores on): while Tiviate is open, a goal of a team you follow
  (football, hockey) shows for a few seconds.
- **A PIN on a grown-up profile** (Settings → Profiles → a profile → Ask for the PIN).
- **"New" on first showings** in the guide, when the guide marks them (XMLTV `<new/>`).
- **Test builds** (Settings → About): early versions with the newest fixes, before the release.
- **Multi-view**: the layout (one big and three small, or four equal) from a tile's OK menu.
- **Tidier Settings** (discussion #83): Playback's options under Picture and sound, Live TV and the archive, Films and
  series and More; the rarely needed ones folded under Advanced. In Appearance, App icon and Clock fold away.

### Fixed
- **The picture stretched for a moment when changing channels** on phones wider than 16:9 (Reddit, alex-young5808).
- **The update prompt's Install sat under the phone's Android buttons** (Reddit, gilvicentefc), and so could the PIN pad
  and other popups drawn over every screen.

## 0.8.8 — 2026-12-11

### Fixed
- **Crashes in 0.8.7** (reports): restoring a backup from a file on a Fire TV (it has no file picker; Tiviate now says
  so), the volume swipe on an Android 17 Samsung, and a list scrolling to the open group on a Huawei phone.
- **"Back to live" left the remote doing nothing** (#82): the focus now goes to Play/Pause.
- **HD channels without sound** (TOX3 box): when an HLS playlist names only its video, Tiviate reads the stream itself
  once and finds the sound.
- **A playlist file on a USB drive** (report #154): Add playlist → Local file has **Browse folders (USB drives)**, and
  the folder browser reaches the drives.
- **The device's storage after a TV guide update** (discussion #50): the database's log is cut back after each update.

### Added
- **Left on a channel with an archive opens what it aired** (reports #154 #155, as in TiviMate): with Settings → Remote
  control → "Left goes back to aired programmes" on, also in the channel list; hold Left for the groups.
- **Holding Left/Right in an archive goes faster** (#81): the set skip, then a minute, then five minutes at a time.
- **Brightness and volume swipes in films and episodes** (phones), as on live TV.
- **Phones: Groups** (report #151): a button before Favorites opens every group as a list, one under the other, with a
  search at the top, for playlists with hundreds of groups; the row of chips stays.

## 0.8.7 — 2026-12-10

### Added
- **Sync between devices** (Settings → Sync; Reddit): your playlists, favorites, groups, watch progress and settings
  stay the same on your devices, without an account with us. Four ways: **the same Wi-Fi** (no server: pick the other
  device and type the code it shows), **your own Google Drive** (a hidden folder only Tiviate sees; it needs your own
  free key, see docs/API_KEYS.md), **WebDAV** (Nextcloud, ownCloud, a NAS) or **a folder** another app keeps the same
  (Syncthing, Dropbox, a USB drive). It syncs by itself when the app opens and when you leave it, or with Sync now.
  What changed on one device goes to the other; a change on each device to different things (a favorite here, a
  setting there) keeps both; two set-up devices syncing for the first time ask which setup to keep. Where each device
  is (its last channel and group, its profile, its folders) stays its own.
- **A clock after a channel's name** in the channel list and the TV guide when it has an archive (report #149).
- **Channel counts beside the groups can be turned off** (Settings → Appearance; Reddit).

### Fixed
- **Car screens and other touch screens in the TV layout** (#79): tapping the group's name above the channel list (now
  with a back arrow) opens the groups, as Left does on a remote.
- **Phones: Record in a programme's details** recorded nothing when the sheet closed straight away; it now records, and
  the button then offers Cancel recording.
- **Stalker portals**: the logs show the shape of the stream link a portal gives (its server and form, nothing
  personal), to find out why some portals' streams don't start (report #150).

## 0.8.6 — 2026-12-10

### Added
- **Switch playlists from the home screen** (#70): with two or more playlists, the TV's side menu (Left, Left in the TV
  guide) starts with the playlist's name, and OK lists them to pick another; on phones the row of groups starts with it.
- **Radar** (#77): what started in the last half hour and what starts in the next two hours, across your channels, from
  your TV guide; pick a kind (Sports, Movies, Series, News, Kids, Documentaries) or see all. OK plays what's on, or sets a
  reminder for what's coming. In the side menu (TV) and on the Search page (phones), when the playlist has a guide.
- **Movies & Series groups in your own order** (Reddit): Manage groups → Reorder groups (Reset order puts the provider's
  back); backups keep it.
- **Sports: your provider's event channels** (Reddit): channels of "LIVE EVENTS" or "PPV" groups named after their game
  show under **Events** (idle ones such as "PPV 07" or "NO EVENT" are left out), and **Live events only** leaves out the
  games that start later.

## 0.8.5 — 2026-12-10

### Fixed
- **Picture froze while the sound went on** on Android 14 TVs that switch their refresh rate by themselves (QMS, e.g.
  Google TV Streamer; Reddit): Tiviate asks the TV for the video's frame rate only with Settings → Playback → Match
  refresh rate on.
- **An empty group trapped the remote** (Reddit): in an empty group (Catch-up without archives, Favorites before the
  first one), Left and OK lead back to the groups. Catch-up only shows when a channel has an archive, and a saved empty
  Catch-up group opens on All channels.
- **Phones, "This channel"**: tapping the programme on now of the channel playing shows its details (#72).
- **Phones held upright**: the status bar (clock, battery) stays visible; fullscreen video still hides it (#73; Settings
  → Playback to turn it off).
- **Phones: brightness and volume swipes** follow the finger smoothly, show their own level and are on by default (in
  Settings → Playback; reports #137 #139 #143).
- **TV guide**: rows are sized so the last one isn't cut in half (discussion #78).
- **"Show playlist and group name"** also shows on phones: in the options and above the channels.
- **Stalker portals whose stream server cut every connection** (reports #135 #136; they played in TiviMate): a portal's
  stream now goes out with the MAG box's details (its model, the MAC and the portal), as a MAG box sends them.
- **Sports**: the empty space beside the preview shows the highlighted game: channel, time and description (Reddit).

### Added
- **Loop lists** (Settings → Remote control, on): Down on the last channel or TV guide row goes back to the first, and
  the channel list and the option cards also go round the other way (Reddit, a viewer's email).
- **OK shows the info bar** (Settings → Remote control): OK shows what's on and the bar hides by itself (a viewer's email).
- **Media buttons change channel** (Settings → Remote control, off by default): Next and Previous on headphones, Bluetooth
  remotes and car steering wheels switch channels (#76).
- **Screen off** option card: the picture goes black and the sound goes on, for music channels; any button brings it back
  (Reddit).
- **Stalker portals: serial number and device ID** for portals that check them (Reddit).
- **The channel list shows what's on later** on the highlighted channel, under now and next (a viewer's email).
- **Delete a backup** from Settings → Other (Reddit), and **Clear history** in the Recent group's menu.
- **American English**: "program", "favorite" and "color" on devices set to English (US) (Reddit).

## 0.8.4 — 2026-12-08

### Fixed
- **A channel with an rtsp:// link closed Tiviate** (crash report): such channels now play. A link of a kind Tiviate
  can't play shows "This device can't play this channel" instead of closing the app.
- **Search**: Down goes through every channel found, moving on to the next column by itself (Right still jumps a column;
  #52).
- **"Play the last channel when Tiviate opens"** played the playlist's first channel when the last one was a favourite
  from another playlist; it plays that channel again (#70).
- **Multi-view**: Back in a tile's channel list goes up to the playlist's groups (with their channel counts), then to your
  playlists, so a channel from another playlist is quick to find (Reddit).

### Added
- **Speed for archive programmes**: a Speed card in the options while watching from the archive, and 1.1×, 1.15× and
  1.2× steps for films, episodes and the archive (a viewer's email).
- **Backups carry more**: where you stopped in films and episodes, watched marks, and each title's sound and subtitle
  choice, as well as everything they had before.
- Reports say more when a channel won't start (the server it tried to reach), to fix Stalker portals that don't play.

## 0.8.3 — 2026-12-07

### Added
- **Turn with the device, even with auto-rotate off** (phones, Settings → Playback, off by default; discussion #69):
  sideways goes fullscreen and upright brings back the list and the TV guide, whatever the rotation lock says.
- **Show Sports** (Settings → Sports, on by default): off takes Sports out of the menus and the games out of an empty
  Search, for viewers who don't watch any (Reddit).
- **Send a report to the developer** has an optional "How can I reach you?" box, so the developer can answer.

### Fixed
- **Stalker portals: channels loaded but wouldn't play** on portals whose stream servers only serve MAG boxes:
  a portal channel's stream now goes out as the MAG box the portal knows, unless the playlist sets its own User-Agent
  (Reddit).
- **Phones: turning the phone in Settings** jumped back to General; the open section stays open.
- **TV dialogs**: an empty text box is visible before you type in it.

## 0.8.2 — 2026-12-07

### Fixed
- **Search showed "Nothing found" for up to 15 seconds** on TVs with big TV guides (#52): channels now show at once,
  the guide's programmes follow, it says "Searching…" meanwhile, and the guide is read once instead of three times.
  The archive part of the results now lists a programme's latest airings first.
- **Back up now failed on some TVs** with "Unknown URL content://media/external/downloads": those TVs don't let apps
  save in Download, so the backup goes to Tiviate's own folder, says so, and is offered for Restore (Reddit).
- **Settings**: Left from a section's settings returns to that section, not the one beside it (Reddit).
- **Organise from your phone on TVs**: the panel opened below the screen and Down couldn't reach its code; it now
  scrolls into view (Reddit).
- **Settings with the channel playing** opens in one go: the switches no longer flip as it opens and the picture no
  longer shows through for a moment (Reddit).
- **An archive the server ignores** (Markíza, #31): when a channel's server answers an archive request with live TV,
  Tiviate tries the programme's next link, then plays the channel live and says there's no archive for it.
- **Phones: Send a report to the developer** opened a see-through sliver of a sheet; it opens the whole sheet.
- **Rewind live TV made some channels silent**: a channel that sends its sound as separate audio lists (HD sports
  channels with several languages) was kept without them, so it had no sound and no language to pick. Such a channel
  now plays as usual, with its sound and languages (TOX3 reports). A recording of one is refused with the reason
  instead of being saved without sound.
- **A channel that stopped for a moment**: when a channel that was playing answers "not found" for a few seconds,
  Tiviate keeps reconnecting for about 30 seconds instead of 4 before it shows the error (TOX3 report).
- **Send logs**: the share screen can show the log's preview again.

### Added
- **Back in the TV guide returns to the channel** (Settings → General, off by default; #63): Back then goes between
  the channel and the TV guide, and Exit Tiviate in the options leaves the app.
- **Air mouse and other pointers on TV boxes** (TOX3 report): in the TV guide a click picks a programme and a second
  click plays it, dragging moves through time, and the TV guide / This channel tabs and that list take clicks; a click
  on a text field (playlist address, login, Search) starts typing.
- **Reports say what played**: the tracks of each channel (codec, channels, language, which one plays, which the
  device can't play), the audio picked, and the settings that change the sound, so one report shows why a channel is
  silent.

## 0.8.1 — 2026-12-07

Fixes from the first crash reports sent by Tiviate itself (113 reports in two days).

### Fixed
- **Holding Up or Down in the TV guide closed Tiviate** when the group had no channels (an empty Favorites, the
  Catch-up group with no archive channels) or was still loading. This one crash was 95 of the 106 crash reports.
- **Rewind live TV closed Tiviate** on channels that send stream tables longer than their packet (Xiaomi MiTV, AZW
  GTKing and others); such a table is now skipped.
- A very long channel list (9,000+ channels) could close Tiviate while the guide updated; the list is now read in one go.
- A full device no longer closes Tiviate when a setting can't be saved.
- An empty crash record no longer sends a crash report with nothing in it.
- **Tunneled playback**: changing the audio or video track no longer breaks playback; the stream restarts where it
  was with the new track (Reddit).
- **Back up now** said "Couldn't read this backup" when saving failed; it now says it couldn't save, and why (Reddit).
- **Search on TVs**: the field filled the whole screen in 0.8.0 and hid the results; it's one line again (#52).
- **The question after a crash** (and other choice dialogs) keeps the remote on slow TVs, where the guide behind it
  could take the focus and leave nothing highlighted (#67).
- **Exit Tiviate** is in the options on every screen size: a car box with a small screen counted as a phone and only
  had Exit fullscreen (discussion #43).
- Phones: opening on the playing channel scrolls on the screen's own thread (#68, thanks @yuxi1989).

### Added
- **Recent channels in the options**: after **Previous channel**, up to three cards for the channels you watched before
  it. They show, hide and move with Previous channel in **Settings → Remote control → Option cards** (Reddit).

## 0.8.0 — 2026-12-05

### Added
- **Send a report to the developer** (Settings → About): what happened, in your words, goes to the developer with
  Tiviate's own recent events, so problems can be fixed without attaching logs. After a crash, the same choice is
  offered. **Send crash and problem reports automatically** (off until you turn it on) sends crashes, and problems
  Tiviate notices itself (a stream it can't decode, a broken search index; at most one a day), without asking. What a
  report holds and where it goes: [PRIVACY.md](PRIVACY.md). The relay that files reports is in `report-relay/`.
- **Closed captions (CC)** on live channels: captions carried inside the video are offered in **Subtitles** even when
  the stream doesn't announce them. They stay off until chosen (**Turn on for all channels** keeps them on) (Reddit).
- **Smaller video preview in the TV guide** (Settings → Appearance): more channels and programmes in view (Reddit).
- **Turn off a TV guide source** (Settings → TV guide): a playlist's own guide can be turned off, so the guide you
  added is used for its channels instead (#54).
- **Number every group 1, 2, 3…** (Settings → Playlists): each group counts its channels from 1 in the list, the TV
  guide and the channel banner, and the number keys pick from the group you are in (discussion #56).
- From @yuxi1989's pull requests:
  - **Catch-up badge**: watching from the archive, a small "Catch-up" in the corner says it isn't live (#59).
  - **Brightness and volume gestures** for phones and tablets (Settings → Playback, off until turned on): swipe up
    or down at the left edge for brightness, at the right edge for volume (#60).
  - **Phone**: the TV guide and the channel list open on the playing channel (#61, #62).
  - **Search**: on phones the field is visible again (it sat under the keyboard), with a clear button and a Search
    key (#64); a channel's repeats fold into one result when they play as its sources (#65); a note says when the
    matches stop at 50 (#66).

### Fixed
- **Back in the TV guide opened while watching** (Right, the Guide key or the Archive card) returns to the video
  instead of asking to exit; backing out of the video into the guide still leaves with two Backs (#63).
- **Subtitles** on a channel without any say so, instead of showing a lone "Off" (Reddit).
- **Archive**: when the first link for a programme is refused (HTTP 403, a server that can't be reached), Tiviate tries
  the programme's other links before giving up; before, a refusal stopped there (#31).
- **Catch-up**: the "on now" progress line no longer shows next to the archive's seek bar (#57), and an archive link
  with `playseek=` is no longer swapped to `.ts`, which some servers refuse (#58).

## 0.7.9 — 2026-12-05

### Fixed
- **Archive closed Tiviate on Android 7 boxes** (Amlogic TX9S, Formuler Z8 Pro): the archive links and the seek bar
  used `java.time`, which Android only has from version 8. They use Android 7's own time classes now. The same went
  for **ClearKey** channels (`java.util.Base64`). A test now fails if app code uses either again (#55).

## 0.7.8 — 2026-12-05

### Added
- **Organise from your phone** takes a **Stalker portal** too (portal address and MAC address): before, the phone page had
  only Xtream Codes and M3U, so a portal never reached the TV (Reddit).

### Fixed
- **Remote buttons**: Back in a button's press list went to Settings instead of one step back; Left took the focus out
  of the list (in every list dialog on a TV, now kept in the list); and the channel stopped there although **Keep the
  channel playing in Settings** was on (it now covers Remote buttons, Option cards and the group managers too) (Reddit).
- **Multi-view**: a tile the device can't decode (a TV box often plays one or two pictures at once) says so instead of
  "connection limit?", and the event log names the reason (Reddit).

## 0.7.7 — 2026-12-04

### Added
- **Left/Right skip in the archive**: watching a programme from the archive, Left and Right jump back and ahead (the
  channel list and TV guide are in the options). How far: **Settings → Playback → Skip with Left/Right in the archive**,
  5 s to 5 min; the remote's rewind and fast-forward keys use it too (#53).
- **Movies & Series**: Left (also on the Movies tab) opens the menu (Search, TV, Sports, Movies & Series, Recordings,
  Settings) beside the groups, as in the TV guide; Back from Movies & Series returns to that menu, and a remote button
  can open Movies & Series (Settings → Remote buttons). From a viewer's email.
- **Tiviate keeps its own event log** for bug reports: what played, the archive links it tried and the servers'
  answers, playlist and guide updates, errors (logins and links taken out). **Send logs** includes it: a phone's system
  log kept only minutes of other apps' noise (#31).
- **Send a report to the developer** (Settings → About) and a question after a crash, with an opt-in **Send crash
  reports automatically**; reports go through a small open relay (`report-relay/`) to the developer's private reports.
  Shown once the relay is running. What a report holds: [PRIVACY.md](PRIVACY.md).

### Changed
- **On by default** (most viewers never open Settings): favourite channels first in search, the Catch-up group, tidier
  channel names, matching guides more loosely, the best quality first in Sports, Continue watching on the Android TV
  home screen, the Speed and Download buttons for films and episodes. Earlier installs get them once; turn any off in
  Settings.

### Fixed
- **Search** found nothing for a channel that was there (a TV searching "ТНТ"): when the search index misses channels
  whose names match, it is built again and the search runs once more (#52).
- **TV guide**: a guide that spells a channel's id with other capitals in its programmes than in its channel list
  (common in guides merged from several files) showed no programmes for that channel, although it was linked
  (discussion #19).

## 0.7.6 — 2026-12-04

### Changed
- **Search** shows the channels found in columns of three instead of one long row, so a TV screen shows many more at
  once (#46).

### Fixed
- **Archive on EDEM links** (`/iptv/<token>/<id>/index.m3u8` with `tvg-rec`) played live TV: the server answers other
  archive file names with the live stream, so its own `?utc=` form is now tried first (#47).
- **A device whose clock isn't set** (one TV said March 2007) no longer empties the TV guide with an update: the guide
  stays as it is, and Settings → TV guide says the date is wrong (#51).
- **Send logs** now names each archive link tried and what the server answered, by file name and times only (no server
  address or login), to find why an archive doesn't play (#31).

## 0.7.5 — 2026-12-04

### Added
- **Sort favorites** (Settings → Playlists): My order, Name or Number (r/Tiviate).
- **Number favorites 1, 2, 3…** (Settings → Playlists, off by default): in Favorites the list counts from 1 and the
  remote's number keys pick from it (r/Tiviate).

### Changed
- **Moving through the groups** (channel list and TV guide) is smooth: a group's channels load once you stop on it for a
  moment, not for every group on the way; Right or OK loads it at once.
- **Sports**: the preview names its channel, and OK on it, or a second OK on the game playing, goes fullscreen; from
  Sports opened in the guide it went back to the guide.
- Phones: **one tap on the video opens the full menu** with the programme on now, Channels, TV guide and a new
  **Exit fullscreen** card, instead of a small row of buttons first (#48).
- TVs: the options open with **Channels, TV guide and a new Exit Tiviate card** in view (the row no longer starts
  scrolled past them); Exit also gives touch screens in the TV layout a way out (#48, discussion #43).
- **Update guide now** shows how far it is (a percentage, or the programmes read so far) and keeps showing it when you
  leave Settings and come back, instead of offering to start another update (#44).

### Fixed
- Turning on **Match guides more loosely** or **Match guides by channel id only** no longer closes Tiviate (#50).
- **Restoring a backup** no longer waits for every guide to download: the channels come back, the screens restart, and
  the guides and Movies & Series load in the background. Back closes the restore question on a TV, a restore cut short
  loads the playlists at the next start, and reopening Tiviate from Recents no longer asks again (#45).
- **Movies & Series**: a focused poster no longer pushes its row's name under the featured title (#49).
- Rows of cards (Movies & Series, Sports, Search, film and person pages) no longer cut off the edge of the focused card.
- Android 9 TVs (Fire TV, Mi Box): a series with very many episodes no longer fails to show where you stopped in them
  (found on a TV emulator: that Android's database takes at most 999 values in one query).

## 0.7.4 — 2026-12-03

Everything new is **off until you turn it on** in Settings (or is a new choice in a menu), so nothing changes by itself.

### Added
- **Profiles** (Settings → Profiles): each person's own favourites, recent channels, Continue watching, My list and
  followed teams; *Who's watching?* when Tiviate starts and from the side menu. A **kids profile** shows only the
  groups you choose, everywhere, and needs the PIN to leave it or to open anything but live TV, the guide, Search
  and Sports.
- **Rewind live TV** on any channel (Settings → Playback; keep 15, 30, 60 or 120 minutes): Tiviate keeps the stream
  on the device while you watch, so you can pause and go back even where the provider has no archive.
- **Organise from your phone** (Settings → Playlists): hide, rename and move groups and channels, favourite channels
  and add a guide link from a phone on the same Wi-Fi with the TV's code; **copy the setup to another TV** (backup
  to the phone, restore there).
- **Downloads** (Settings → Recording): films and episodes, kept and played with the recordings; a stopped download
  goes on where it stopped.
- **Sports**: **best quality first** (4K, FHD, HD, SD by the names), **spoiler-free scores** (all games or the teams
  you follow), **Game details** (hold OK: goals and cards, line-ups, form, the league table), a **preview** of a live
  game while you choose, **Watch in multi-view**; **rugby**, **golf**, **NASCAR**, football's **lower divisions,
  cups and international tournaments** (pick them in Settings → Sports).
- **Multi-view: one big and three small**, with *Make main picture*.
- **Speed button** for films and episodes (0.5× to 2×).
- **Recording padding**: start early and end late by the minutes you choose (1 and 2 by default, as before).
- **Your own channel numbers** (hold OK → Change number): a taken number swaps, the number keys use them, and they
  stay through playlist updates and in backups.
- **Catch-up group** with every channel that has an archive; **Continue watching** in the Android TV home screen's
  Watch Next row.
- **Tidier channel names** (styled letters made plain, separator rows hidden), **match guides more loosely**, **guide
  time per channel**, *No guide* and what's on now in *Assign guide*, **Choose countries**, **What to load** per
  account (Live TV, Movies, Series).
- A **recovery word** for a forgotten parental PIN; a **crash report** kept for the next start (logins taken out, sent
  only if you choose).
- **Held Up/Down** scrolls the channel list and the guide smoothly, faster the longer it is held, and stops when you let
  go (yuxi1989, #35).
- Long programme titles wrap onto up to three lines in the guide's *This channel* list (#33).
- **Match guides by channel id only** (Settings → Playlists, off): for a guide made for your list, a channel gets a guide
  only by its `tvg-id`, never by its name (#19).
- **Try catch-up even when the playlist says nothing about it** (Settings → Playback, off): many servers keep an archive
  anyway; the guide's ↺, *This channel* and *Archive* follow it (yuxi1989, #39).
- Phones: **Play the last channel when Tiviate opens** (Settings → General, off) resumes it upright, below the list
  (#42).

### Changed
- *Favorites from all playlists* is now called **Global favorites**, as short as the other groups (kilbonitz, Reddit).

### Fixed
- **Match refresh rate** now works on live MPEG-TS channels, which don't state their frame rate (Mi Box S, Reddit):
  Tiviate measures it from the frames, also on boxes that drop frames.
- Going back in a short live rewind window jumped to live instead.
- CH± and the number keys no longer change the channel behind the channel menu (yuxi1989, #34).
- **The options menu and the channel list hide after 10 s** without a key by default (Settings → Appearance can keep them
  open); a phone's tap controls hide after 5 s unless paused (#42).
- **Multi-view's channel list** has a channel selected again on long playlists, so the remote can pick one (#38).
- Phones: turning off **Show the TV guide** also removes the TV guide tab and chip (#42).
- The **seek bar** of a channel you can rewind sits right above the channel info, not across the middle of the picture
  (phones held sideways).
- Catch-up on Huawei/ZTE links (most China IPTV lists) without a catch-up type: their `playseek` form is tried first
  (yuxi1989, #36).

## 0.7.3 — 2026-12-03

### Added
- **Fully customisable remote** (Settings → Remote buttons): every button can have its own action for a **press**, a
  **double press** and a **hold**. **Advanced mode** adds OK, the arrows and CH±, behind a clear warning. Holding
  **Back for 5 seconds** on any screen always brings the normal keys back, so nobody can lock themselves out. New
  actions: next / previous channel in the list, and **next / previous playlist**.
- **Favorites from all playlists**: one list with the favourites of every enabled playlist, next to Favorites (shown
  when you have more than one playlist). Each channel plays with its own playlist's settings.
- In fullscreen, **Left keeps going**: the channel list, the groups, then the other playlists. In the TV guide's
  groups, a **long Left** jumps straight to the other playlists at the end of the list.
- **Repeats as sources** (Settings → Playback, off by default): a channel listed several times (multi-source lists)
  shows once and plays its other links as sources; a **Sources** card picks a link, and a link that fails moves to
  the next one. **One number for repeats** (Settings → Playlists, off by default) (thanks to PR #26, #27).
- The **Archive** card has the guide's ↺ icon (GitHub #16).

### Fixed
- **Catch-up that played live** (EDEM and other providers whose archive arrives as a live-style list): it now starts
  at the programme's start (GitHub #16).
- `catchup="shift"` with a **`catchup-source` link of its own** (often on another server) uses that link, then the
  live link's form (GitHub #31).
- **Channel search** finds Cyrillic, Greek and accented names whatever the case typed (GitHub #32).
- **TV guide**: a programme the guide lists twice, a few seconds apart and once with a "." added, shows once (GitHub
  #29). Run Settings → TV guide → Update guide now to clean an existing guide.

## 0.7.2 — 2026-12-02

### Added
- **Archive** in the player options (channels with catch-up): opens this channel's programmes in the TV guide on the
  one that aired last, ready to play from the archive (GitHub #16).
- **Use TextureView for the video** (Settings → Playback, off by default): keeps the last picture on screen while
  switching, for TVs that flash green; tunnelling stays off while it is on (thanks to PR #28).

### Changed
- **Catch-up** plays a past programme as the finished recording it is, with its full length to seek in, when the
  server sends it as a live playlist (thanks to PR #23).
- The catch-up seek bar spans the programme the guide announced, with the time of day at both ends (thanks to PR #24).
- Holding Left or Right on the seek bar sweeps faster the longer it is held, instead of inching (thanks to PR #25).

## 0.7.1 — 2026-12-02

### Fixed
- **TV guide**: a channel named with a space before its number ("HBO 2", "Sport 1") now finds the guide's channel
  written without one ("HBO2", "Sport1"), and the other way round (GitHub #9, #19).
- **Catch-up links with TiviMate's `${(b)yyyyMMddHHmmss}` / `${(e)…}` templates** are filled in, in the device's own
  time, as those archives expect; `{local:…}`, `{localend:…}` and `{localnow:…}` do the same. The UTC forms are
  unchanged (GitHub #21).
- On slow TV boxes a menu that slides in (the channel menu) takes the focus reliably (thanks to PR #22).

### Added
- **Remote buttons**: Rewind and Fast forward can get their own action, and any button can **Exit Tiviate**.
- **Restore a backup** on the first screen, after a reinstall or on a new TV (GitHub discussion #15).
- **Extra large** text and **Bigger channel logos** (Settings → Appearance), for reading from the sofa (discussion #20).
- Sports: Eredivisie, Belgian Pro League, Süper Lig and Saudi Pro League.
- Settings reopen on the section you used last (thanks to PR #22).
- **Close the PIN screen after** 30 s, 1 or 2 min without a key (Parental control): it goes back where it came from.

## 0.7.0 — 2026-11-30

### Added
- **Keep playing in the background** (phones and tablets; Settings → Playback, off by default): leaving Tiviate or
  turning the screen off keeps the sound playing, with play/pause and stop in a media notification. Opening
  Tiviate brings the picture back. Not on TVs.
- **Remote buttons** (Settings → Remote buttons): give the remote's extra keys (colour keys, Menu, Info, Guide, Record,
  Bookmark, Subtitles, Audio and more) your own action in fullscreen; Restore defaults puts them back.
- **Loading spinner on/off** and **Allow recording on/off** (removes Record from the player options and the guide).
- **Reminders**: choose how early they come (1–15 min), a countdown in the reminder, and Settings lists your reminders
  (OK cancels one).
- **Search**: recent searches under the empty field, Favorites first (setting), Movies & Series results, programmes
  you watched lately (OK replays one from catch-up when the channel has it), and a voice-search button where the device
  has a speech recognizer.
- **Channels and groups**: Remove from Recent, watch time in the channel menu, Reset order (channels and groups),
  Invert in the visibility and group managers, remove several favourites one after another, Show Favorites only.
- **Playlists**: turn a playlist off (kept, but not updated, switched to or used as a backup), move playlists up and
  down, and update a playlist when switching to it (setting).
- **TV guide**: order of added guide links (the higher one wins), Clear guide data, Channels without a guide (OK picks
  one by hand), and Programme descriptions off to save space on big guides.
- **Logos**: prefer the guide's channel logos (setting), and a logos folder whose pictures, named like a channel,
  replace its logo.
- **Parental control**: Stay unlocked for 10–120 minutes or ask for the PIN every time, and a one-minute pause after
  5 wrong PINs. Settings → General and Parental control now say that the PIN can lock Settings too.
- **Keep the channel playing in Settings** (Settings → General, off by default): a small picture beside the sections.
- **Playback**: prefer the software audio decoder, an audio passthrough switch (on as before; turn it off if a soundbar
  gives no sound), and a UDP proxy (udpxy) for udp:// and rtp:// channels.
- **Send logs** (Settings → About) for bug reports: links are cut down to their server name and logins are taken out.
- Opening a Tiviate backup from a file manager offers to restore it (the PIN first when Settings are locked).
- Clear picture cache (Settings → Appearance).

### Changed
- The loading screen's channel count is translated.

## 0.6.3 — 2026-11-30

### Fixed
- **Screens looked too dark** with Animations turned off (Settings → Appearance): the guide, Movies & Series,
  Settings and other screens could stay at about 60 % brightness, because a screen's fade-in was cut short and
  never finished.
- **Phones: "Open last channel fullscreen on start"** now really opens it fullscreen (landscape); Back goes to the
  Live screen with the channel still playing. With "Show the TV guide" off, the Live screen starts on the channels
  instead of the guide it showed last time.
- **Phones and tablets: Manage Favorites, Reorder channels, group and option-card order** couldn't be changed
  without a remote. Tap an item to pick it, then ▲ / ▼ move it; tap it again to put it down.

### Changed
- Ready for F-Droid: F-Droid builds leave out the in-app updater (F-Droid installs the updates), and the APK no
  longer carries Google's encrypted list of dependencies.

## 0.6.2 — 2026-11-29

### Fixed
- **Series stayed empty** with some providers (XUI.one panels, for example), with the message "Expected a name but
  was STRING at path $[0].release_date". They send a series' year under two names, and Tiviate stopped reading the
  list at the second one.
- **Films showed no description, cast or year** with the same providers, which send the plot and the cast under two
  names each. Series pages and episodes had the same problem.
- With a TMDB key, films got no details from TMDB either: TMDB sends a film's IMDb id twice.
- Subtitle search failed when one of the results came in two files (CD1 and CD2).

## 0.6.1 — 2026-11-29

### Added
- **Stalker portals**: add a portal with its address and the MAC address your provider registered (Welcome, or
  Settings → Playlists). Channels load in the portal's groups, and each channel asks the portal for a fresh link
  when it plays. For the TV guide, add your provider's XMLTV link in Settings → TV guide.

### Fixed
- Posters and backdrops loaded slowly with providers whose pictures are only on http: each one waited for a
  secure (https) attempt first. Tiviate now learns which servers answer over http.

## 0.6.0 — 2026-11-29

### Added
- **Sports** in the side menu (and in Search on phones): the games on now and later today, found in your own TV
  guide. OK plays a game (with a choice when several channels show it); OK on a later game sets a reminder.
  - **Scores and fixtures, if you turn them on** (Settings → Sports, off by default): live scores, kick-off times and
    results for yesterday, today and tomorrow in the leagues you pick, with the channels that show each game
    (*SHOWING IT* when your guide names both teams, *MAYBE* otherwise). Hold OK on a game to follow a team: its games
    come first, under **My teams**.
- **Play from another playlist**: when a channel can't play, Tiviate plays the same channel from one of your other
  playlists and says so ("Playing from …"). The channel list stays where it was. Settings → Playback can turn it off.
- **Multi-view counts your connections**: a tile no longer opens a stream that your provider account has no room
  for. It plays the channel from another playlist, or says the account is full.
- **Movies & Series for M3U links** from Xtream panels (…/get.php?username=…&password=…). The playlist stays M3U,
  with its channels and favorites as they were.
- **Continue watching keeps your series**: after the last episode you watched, the card offers the next one.
  **Hold OK** on a card to remove it (watching it again brings it back).
- **Still watching?** after three episodes in a row with no key pressed, before playing on all night.
- **Hide Movies & Series groups**: *Manage groups* is first in the groups (Left on the TV), with Hide all and Show
  all. Hidden groups leave the rows, the lists and search; your lists keep their titles.
- **App icon**: Settings → Appearance → App icon, eight to choose from (Classic, TV, Retro TV, Play, Satellite,
  Mono, Blue, Dark). The new icon shows once you leave Tiviate.
- **Movies & Series on the TV: Left opens the groups**, as in Live TV; OK opens one.
- **Hold OK on a group** (the guide's groups, or the categories in the player) for its menu: rename, hide, lock,
  sort, Manage groups (#14).
- **Support Tiviate**: Settings → About shows PayPal and UPI QR codes on the TV (buttons on phones).

### Fixed
- **Holding OK** on a channel opened its menu, and letting go picked the menu's first item (Add to favorites), so
  the menu closed at once (#14). The menu now stays open, and when it closes the channel you held is highlighted
  again. Holding OK on a film no longer pauses it as the controls appear.
- **Player options**: after you used a card (Audio, Subtitles, Sleep timer…), the row of cards jumped when you came
  back. It now stays where it was, on the same card.
- **Switching playlists**: Settings → Playlists has **Use this playlist** on the other playlists. Before, tapping a
  playlist did nothing and the only way was a chip at the very end of the groups.
- **Movies & Series**:
  - Series (and film descriptions) stayed empty with some providers: older panels send a notice before the data,
    or the list as an object instead of an array. Both now load. Films and series also load separately (one failing
    no longer stops the other), big lists get more time, and an empty tab says why, with **Try again**.
  - **Up** on the home went to *Watch now* instead of the row above.
- Settings → Option cards showed the **Record** and **Multi-view** cards as "option_record" and "option_multiview",
  in every language.
- Continue watching: leaving a film before it had started forgot where you had stopped; the row now shows what it
  knows at once, stays in view when new rows arrive above, and keeps the focus when you remove a card.
- A guide link that failed to update emptied its channels' programmes; they now stay until it loads again.
- Search showed channels (and their programmes) from groups you had hidden; it no longer does. The categories'
  *Search* and *Settings* are translated.

### Changed
- European Portuguese translation revised (thanks, Ricardo Simões, #13). New text is translated into all 40
  languages.

## 0.5.10 — 2026-11-27

### Changed
- **Left while watching opens the channel list**; Left again opens the categories (with Search and Settings), as in
  TiviMate. Before, one Left opened both, on the categories.
- The channel list is slimmer, and the categories column follows **Panel transparency** too (before, only the
  channel list did, so the setting seemed to do nothing).

### Fixed
- After a film or an episode played to its end, the next one opened closed straight away.
- **Sound behind Settings, Movies & Series**: live TV went on playing behind screens without the video. It now
  stops there and the same channel plays again, live, when you come back.

### Added
- **A new Movies & Series**:
  - **Home**: a large picture of the highlighted title at the top (until you move, recent titles take turns), with
    *Watch now* and *More info*; rows for Continue watching, Recently added, My list, Favorites and each group, with
    *Show all*. Search by name for films and series.
  - **Pages**: the provider's backdrop behind the details, **Trailer**, **My list** and **Favorite**; series show
    their seasons in a column and each episode with its picture, air date and description; **Go to episode** in long
    seasons.
  - **Show all**: sort by newest, A–Z or rating; series by genre. On the TV, the highlighted title's description
    shows beside the posters.
  - **Watching**: the next episode plays by itself (Settings → Player can turn it off); **Skip intro** once you mark
    where a series' intro ends; the sound and subtitles you pick are kept per film or series; **New episodes** on a
    series you watch.
- **Optional extras with your own free keys** (Settings → API keys, with a step-by-step guide; [docs/API_KEYS.md](docs/API_KEYS.md)):
  IMDb and Rotten Tomatoes ratings, the cast and their pages, **Top 10 today**, **Because you watched…** (TMDB and
  OMDb), and **subtitles from the internet** in the film player (OpenSubtitles). Nothing is sent without a key.
- **Easier with your phone**: on Add playlist and Settings → API keys, the TV shows a QR code, its address and a code.
  Scan it with the phone (same Wi-Fi) and send the login, a link, an M3U file or your keys; the playlist then loads.
- **Manage groups → Hide all / Show all**: for playlists with many groups.
- **Settings → Playlists → Don't load hidden groups**: channels in groups you hide (Manage groups, or hold OK →
  Hide group) are left out when a playlist loads, guide included. Much faster with very big playlists (tens of
  thousands of channels). Hidden groups stay in Manage groups; showing one again reloads the playlist. Off by
  default.

## 0.5.9 — 2026-11-26

### Added
- **Settings → Remote control → OK opens the channel list** (GitHub issue #10): OK while watching opens the channel
  list on the playing channel, as in TiviMate; hold OK or press Menu for the player options. Off by default.
- **European Portuguese** (Português, Portugal): thanks to Ricardo Simões (pull request #11). Choose it in Settings →
  General → Language; phones and TVs set to Portuguese outside Brazil use it by themselves (before, they showed
  English).

## 0.5.8 — 2026-11-25

### Fixed: This channel in the TV guide (GitHub issue #7)
- **This channel** listed the top row's channel, because the tabs sit above the top row. It now lists the channel
  playing in the preview.
- **Any channel's programmes:** hold OK on a channel in the guide and pick **Programmes**.

### Added
- **Settings → Remote control → Swap channel up and down**: Up and CH+ go to the previous channel, Down and CH− to
  the next. Off by default.
- **Settings → Appearance → Groups list → Manage groups**: show, hide and reorder groups (also in a channel's menu,
  hold OK).

## 0.5.7 — 2026-11-24

### Fixed
- **Settings on TV**: the last section, **About**, showed as a blank row. On a TV screen the list of sections didn't
  fit, and the last one got no room for its name. The list now scrolls to whichever section is selected.

### Also
- A 60-second video shows Tiviate: on the [website](https://amitk2108.github.io/tiviate/#video) and at the top of the
  README.

## 0.5.6 — 2026-11-24

### Fixed: guide gone after an update (GitHub issue #9)
- When several guides know a channel, the one with programmes for it now wins over one that only names it. Since
  0.5.2 Tiviate reads every guide link a playlist lists; a playlist's own guides come first, so one that named the
  channel but had no programmes could take it from the guide you added ("No EPG", channel logos gone).

### Fixed: archives and doubled programmes (GitHub issue #7)
- Archives a playlist states **for all its channels** on its first line (`#EXTM3U catchup="…" catchup-days="…"
  catchup-source="…"`) and archive **days without a type** (`tvg-rec="3"`, `timeshift="3"`) now count. With days
  only, the link decides: Xtream links use Xtream's archive, Flussonic-style links Flussonic's, others the common
  `?utc=` form (tried in turn). `tvg-rec="0"` keeps a channel out of the playlist's archive.
- Guides that list every programme twice (once with a "." added) show it once.

### Fixed: phones held upright (GitHub issue #8)
- **Open last channel fullscreen on start** (Settings → General) plays the last channel on the Live screen too, in
  the video on top.
- **Picture-in-picture when Home is pressed** (Settings → Playback) works from the Live screen too.

## 0.5.5 — 2026-11-23

### Added: any channel's programmes as a list on phones (GitHub issue #6)
- **Tap a channel's logo** in the channel list to see that channel's programmes below the video, while the channel
  you watch keeps playing. A tap on the rest of the row still plays the channel, as before.
- The **long-press menu** has **Programmes** too.
- In the list, a tap on what's **on now** plays it (or **Watch** at the top); the other programmes open their card:
  watch what aired from the archive (↺), or set a reminder or record what's coming.

## 0.5.4 — 2026-11-23

### Fixed (GitHub issue #4)
- **Screen saver while watching**: the screen now stays on whenever something plays, on every screen (full screen,
  the TV guide, search, multi-view, films, the phone's Live screen). Before, only the full-screen player and the guide
  kept it on, so the screen saver could start on other screens while a channel played. While paused it may start, as
  Android TV asks of apps.
- **TV guide**: after moving back (or ahead) in time, **Back** returns to the programme on air instead of offering to
  exit.

## 0.5.3 — 2026-11-23

### Added: watching while browsing and searching (GitHub issue #5)
- **Phones**: below the video, switch between **Channels**, **This channel** (its programmes: what aired, with ↺ to
  watch again from the archive, what's on and what's next) and the **TV guide**. The video keeps playing; the
  bottom bar's TV guide opens the guide right there, and a channel's logo in it plays that channel above.
- **TV**: in the guide, Up on the top row reaches **TV guide · This channel**; This channel lists the channel's
  programmes (OK plays, what aired from the archive; long OK: remind, record). The remote's Guide key switches to
  it too, where the TV passes that key on. Back returns to the timetable.
- **Search** keeps the playing channel in view (on top on phones, beside the title on TV). A result plays there
  and the search stays open; the channel already playing takes you back to watching.

## 0.5.2 — 2026-11-23

### Fixed: programme archives, part 2 (GitHub issue #4)
- Channel names in **Cyrillic, Greek and other alphabets** find their programmes in the guide when the playlist has
  no `tvg-id`. Before, Tiviate only compared Latin letters, so every "… HD" name looked the same ("НТВ HD" showed
  another channel's programmes, or none).
- New setting, off by default: **Settings → Remote control → Left goes back to aired programmes**. In the TV guide,
  on channels with an archive, Left then moves to programmes you can watch again (↺); hold Left for the groups.
  Without it, hold Left or press Rewind to go back in time, as before.

### Fixed: playlists with several guide links
- When a playlist's header lists several guide links (`x-tvg-url="a, b, c"`), Tiviate now reads all of them, each
  channel's programmes once. Before, only the first link was read: the Free-TV playlist, for example, got
  programmes for its Albanian channels only. A link that fails no longer stops the others.

## 0.5.1 — 2026-11-22

### Fixed: programme archives (GitHub issue #4)
- **Flussonic** archives (`catchup="flussonic"` or `"fs"`) play whatever the channel's link looks like. Servers name
  their archive links differently, so when one is refused Tiviate tries the next.
- The guide goes back **as far as the archive does** (`catchup-days`, up to 14 days) instead of one day.
- Programmes that aired **stay in the guide** after a refresh, also when the provider's guide no longer lists them.
- **Past half hours without programme information** can be played from the archive too.
- Playlists reload **once after an app update**, so what a new version reads from them works right away.

## 0.5.0 — 2026-11-21

### Added: DRM-protected channels (GitHub issue #3)
- Channels protected with **Widevine**, **ClearKey** or **PlayReady** now play when your playlist describes them
  with Kodi-style `#KODIPROP` lines (before or after `#EXTINF`):
  - `inputstream.adaptive.license_type` = `com.widevine.alpha`, `clearkey` / `org.w3.clearkey` or `com.microsoft.playready`
  - `inputstream.adaptive.license_key` = a licence server (`https://…|Header=value&…`), or ClearKey keys
    (`kid:key`, several separated by commas, or JSON)
  - `inputstream.adaptive.manifest_type=mpd` for DASH links without ".mpd"; `inputstream.adaptive.drm_legacy` works too
- **DASH (.mpd)** streams play, with or without DRM.
- When a channel's licence or keys are refused, Tiviate says so clearly instead of "Playback stopped".
- Tiviate unlocks channels only the way the playlist says (the provider's licence server or its keys), through
  Android's own DRM; nothing is bypassed.

### Good to know
- Protected and DASH channels can't be recorded.

## 0.4.1 — 2026-11-20

### Phones and tablets
- Menus and choices now open as **bottom sheets**: the long-press menu on a channel, the player's choices (audio,
  subtitles, display, sleep timer…), rename and group dialogs, the PIN pad, reminders and the update offer.
  Drag the handle down, tap above the sheet or press Back to close it.
- **Fixed**: Back on the long-press menu closed Tiviate instead of the menu.
- The phone's long-press menu starts with the channel (Search and Settings are in the bottom bar).

TVs are unchanged.

## 0.4.0 — 2026-11-20

### Added
- **Catch-up**: on channels whose provider keeps an archive (Xtream accounts, or M3U playlists with `catchup`),
  programmes that already aired show ↺ in the TV guide; OK plays them. Options → *Back to live* returns to the channel.
- **Movies & Series** (Xtream accounts): posters by group, Continue watching, details, seasons and episodes. Films and
  episodes carry on where you stopped. TV: guide → side menu → *Movies & Series*; phones: the *Movies* tab.
- **Recording**: record the channel you are watching (Options → *Record*) or a programme from the TV guide
  (long-press OK → *Record*), to the device or a USB drive. *Recordings* (guide side menu, or Settings → Recording)
  to watch or delete them; a REC badge shows while the channel on screen records.
- **Multi-view**: up to four channels at once (Options → *Multi-view*). The selected one has the sound; Back shows it
  fullscreen.
- **Parental control**: a PIN locks the channels and groups you choose (long-press → *Lock*), and Settings if you
  want. Settings → Parental control.
- **Reminders**: *Remind me* on programmes still to come (guide menu, a phone's programme card, Search); when it
  starts, Tiviate offers to switch to it.
- **Search** now also finds programmes later this week and ones you can still watch from the archive.
- **TV guide time offset** for guides in the wrong time zone: Settings → TV guide → a source → −1 h / +1 h.

### Good to know
- Recording and multi-view each use one of your provider's connections while they run.

## 0.3.3 — 2026-11-20

### Added: channels on the Android TV home screen (GitHub issue #2)
- Your Favorites and Recent channels now appear as rows on the Android TV home screen (Android 8.0 and newer).
  Pick a channel there and Tiviate opens fullscreen on it.
- The Favorites row is added by itself. Android TV lets an app add only one row automatically, so turn on the
  Recent row once: home screen → Customize channels → Tiviate → Recent.
- The rows follow the active playlist and update as you add favourites and watch channels.
- Fire TV and phones have no such rows, so nothing changes there.

## 0.3.2 — 2026-11-19

### Added: seek bar
- Films and series in your playlist, and live channels whose provider keeps a rewind window, now show a seek
  bar with the time played and the total length (live: how far behind live, and a tap on "Live" goes back).
- Phones and tablets: tap the video for the controls, then drag the dot, tap anywhere on the line, or use the
  10-second back and forward buttons.
- TV: in the options (Down), press Up to reach the seek bar, then Left/Right to move 10 seconds. The remote's
  rewind and fast-forward keys also move 10 seconds.
- Ordinary live channels can't be moved through, so they show no bar.

### Fixed
- A film paused for a while carries on from where it was (it used to start again from the beginning), and a
  film that reconnects after a network hiccup keeps its place.

## 0.3.1 — 2026-11-19

### Fixed on phones and tablets
- Tapping a text box now opens the keyboard everywhere (adding a playlist, Search, Settings). Before, taps on
  text boxes did nothing.
- The M3U link, Xtream Codes and Local file screens fit a phone: the explanation on top, full-width boxes below.
- The screen moves up above the keyboard, so the box you type in stays visible.

### Added
- A Paste button at the end of every text box on phones and tablets: copy a playlist link or login, tap Paste.

## 0.3.0 — 2026-11-19

### Added: phones and tablets (GitHub issue #1)
- Tiviate now works with touch. Taps, long-presses and scrolling work on every screen, with haptic feedback.
- The right layout is picked automatically: TV, phone or tablet, and again whenever the device is turned.
- Phones held upright: the video on top, what's on now, the groups as chips, the channel list, and a bottom
  bar with Live, TV guide, Search and Settings. Turn the phone (or tap Fullscreen) for fullscreen video.
- A touch TV guide: drag sideways through time, scroll through channels, tap a programme for its details and Watch.
- Every player option (audio, subtitles, display, zoom, quality, sleep timer…) is one tap away with Options.
- Tablets: upright they use the phone layout with what's on next beside each channel; sideways they use the
  TV layout, with touch.
- Settings on phones: a list of sections, each opening full width.
- Gesture navigation and three-button navigation both work: the app draws edge to edge and keeps clear of the
  system bars and camera cut-outs; fullscreen video hides the bars.

### Unchanged
- The TV app: same screens and remote keys. The TV test suite still passes.

## 0.2.5 — 2026-11-19

### Added (requested by viewers)
- Settings → Remote control → Left / Right change channel: Left and Right switch to the previous and next
  channel while watching. The channel list and groups are then on OK → Channels. Off by default.
- Settings → General → Show the TV guide: turn it off and Tiviate opens fullscreen, Right and the Guide key
  open the channel list, the TV guide card is hidden and Back leaves the app. On by default.

### Changed
- The "Always highest quality" setting is now translated into all 40 languages.

## 0.2.4 — 2026-10-29

### Fixed — your data
- An empty answer or an error page from the provider no longer wipes the playlist: channels, hidden/renamed
  channels and favourites are kept and the error is shown. Xtream without its group list keeps the groups.
- "Change details" after a failed edit no longer deletes the playlist.
- A failed restore changes nothing (it used to leave the app empty); backups from newer versions restore.
- Editing a playlist while it updates is no longer undone. Deleting a playlist always finishes.
- Channels assigned to a guide by hand now get their programmes, also after a restore.

### Fixed — playback
- A stream the provider closes is reconnected (it used to freeze on the last picture).
- A short error no longer locks a channel onto a link that doesn't work; "Try again" starts fresh.
- A playlist update no longer undoes a working .ts/.m3u8 choice.
- Pressing Home during a channel change no longer starts sound behind the home screen.
- The sleep timer no longer closes the app the next time it opens.
- Fast CH+/CH- presses land on the right channel; CH+/CH- follow the group picked in the guide.
- Pause during "Reconnecting…" stays paused. A failed save (storage full) no longer crashes the app.

### Fixed — remote and focus
- The channel list keeps the focus after choosing a group without the playing channel.
- The guide has focus on an empty group (no favourites yet, Recent cleared).
- Right or Back straight after moving to a group shows that group; switching playlist starts on All channels.
- A renamed custom group keeps its place; a deleted one falls back to All channels.
- The focus comes back after closing the update dialog.

## 0.2.3 — 2026-10-29

### Changed
- The channel selected with Up/Down in the guide has a big yellow frame around its name and programmes,
  and its name turns yellow, so it is noticed at once. The playing channel's outline is a lighter green.

### Fixed
- Pressing Back from the side menu no longer switches the guide to Favorites; it returns to the group you were on.

## 0.2.2 — 2026-10-24

### Added
- Settings → Playback → Always highest quality (on by default): the best stream quality the TV supports.
  Turn it off for automatic quality that follows your connection.

### Faster
- Moving through the guide on a Fire TV: about 46 ms → 14 ms per frame (libraries compiled ahead of time).
- Logos already saved on the TV are not loaded again at start; missing ones load later, a few at a time.
- No more stutter 5 s after each channel change (watch history no longer reloads the channel lists).
- Zapping and browsing groups no longer redraw every screen; the start-up guide refresh waits 45 s.

## 0.2.1 — 2026-10-24

### Changed
- The groups column (Left in the guide) sits beside the guide and pushes it right, instead of covering
  the channels.
- Moving through the groups shows each group's channels right away, in the guide and in the player's
  channel list; no OK needed.

### Fixed
- Xtream groups now show in the provider's category order (as the provider lists them), not in the order
  their first channel appears. Update the playlist once to apply it.

## 0.2.0 — 2026-10-24

### Added
- Updates inside the app from GitHub Releases: daily check (can be turned off), "Check for updates" in About,
  download with progress, install; "Later" skips that version. Fire TV gets a hint for allowing installs.
- Backup and restore (Settings → Other): playlists with logins, favorites, recent, own groups, channel choices,
  guide links and settings, saved to `Download/Tiviate`; restore from the list or any file.
- Automatic TS ↔ HLS fallback when a channel fails, remembered per channel for the session.
- Baseline profile: cold start on a Fire TV went from about 0.69 s to about 0.49 s.

### Fixed
- Pressing Install in the update dialog no longer changes the channel behind it.

## 0.1.0 — 2026-10-24

First public release, by Amit Kumar.

### Playback
- Media3 engine with hardware decoding, software fallback, auto-reconnect and clear error messages.
- FFmpeg audio decoder for AC3 / E-AC3 / DTS.
- One shared video surface: no black flash between fullscreen and the guide; the picture glides between them.
- Player options on OK: Channels, TV guide, Pause / Back to live, Audio, Subtitles, Display, Zoom, Quality,
  Audio sync, Stats, Sleep timer, Favorite, PiP, Other player, Channel options, Search, Settings.
- Subtitles on by default for English channels, off for Hindi and other channels (switchable).

### Guide and browsing
- TV guide with live preview, minutes left, empty slots shown as "No information", the playing channel marked
  in green, a clock-following focus, and an automatic refresh when the provider's guide runs out.
- Groups column with icons and counts, side menu, channel list, favorites, recent, own groups, search.
- Opens on the last group used; nothing plays until you press OK.

### Organising, playlists, look
- Long-press menus, hide/rename/reorder, names editor, sort modes, manual guide links.
- M3U, Xtream Codes and local files; playlist updates on start / daily / weekly / monthly.
- Modern TV design, 12 accent colours, font sizes, clock options, 40 languages.
- About screen with the author and a legal notice.
