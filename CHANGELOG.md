# Changelog

### 2026-12-27 安裝閃退修復（未實機驗證）
- `app/src/main/java/app/tiviate/data/Settings.kt`：settings flow 加 catch（IOException 等退回預設不崩）、update 擴大 catch（Cancellation 除外）、edit 讀舊值 runCatching，舊值型別不符不再首屏寫入崩潰。
- `app/src/main/java/app/tiviate/ui/AppRoot.kt`：啟動第一個 DB 查詢捕捉失敗落 Welcome 不再必崩循環；VideoHost 改 lambda 延遲建引擎；keepAwake/isPlaying 改讀不建引擎的 engineState。
- `app/src/main/java/app/tiviate/ui/player/VideoHost.kt`：改收 `() -> PlaybackEngine`，Welcome/Loading 不建 ExoPlayer。
- `app/src/main/java/app/tiviate/player/PlayerController.kt`：engineOrNull @Volatile＋synchronized 雙檢、背景取引擎 future 例外完成＋30 秒逾時、新增 engineState/bufferedMsOrNull 不建引擎讀法。
- `app/src/main/java/app/tiviate/TiviateApp.kt`：記憶體監看不再為了看一眼就建引擎。
- `app/src/main/java/app/tiviate/data/Logs.kt`：lastCrash runCatching，crash 檔損壞不再連環崩。
- `app/src/main/java/app/tiviate/data/db/Migrations.kt`：14→15 先 DROP 殘留 temp 表、12→13 名稱 null 守衛＋statement use 關閉。

All notable changes to Tiviate. Versions follow `versionName` in `app/build.gradle.kts`.

## Xivimate 自訂版更新說明
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：修 tunneling 更新 `it` 未解析（safe-call 鏈外無隱式 it），改 `let { selector -> ... }`。

### 2026-12-27 隔行識別改 idet 式多證據投票：Undetermined 不開 tunneling、達閾值才硬解去隔行

參考 FFmpeg idet 原理（逐幀場差/梳狀分析、多幀統計 TFF/BFF/Progressive/Undetermined）但直播不做軟解逐幀分析、不搶 CPU：把逐幀統計映射為多證據投票，決定仍交晶片硬解 tunneling 去隔行。審計現本地改動真缺口：單證據即觸發——標籤明示 1080i（弱證據）開播即 tunneling 並學習、標籤 1080p 即解除學習；救援監察（掉幀/半速/亂序場）任一單發即 tunneling 並學習，掉幀與網絡/解碼器故障同形；碼流 flag 與標籤矛盾時標籤被靜默丟棄；場率（1080 線 50/59.94）不作證據、UNKNOWN 不入事件日誌、無置信度；已作用判定被交替證據反轉無更高門檻（振盪只靠 progressive 解除/保留集合部分防）。已查不改：SPS/序列頭解析與 expectedShownFps 場率換算（半速監察以最強證據判定期望值、標籤隔行 25fps 仍以 50 判定故半速可累積）、凍結/卡住/4K AVS 能力 tunneling（解碼路徑救援非掃描判定，不受投票閘門）、MStar AVS2 守衛與 AVS tunneling 能力閘門、DASH/DRM/film 不進、手機版救援維持上游（投票閘門只電視版）、1080 線 25fps 無 SPS 時半速監察不武裝（25p 與 1080i25 無畫面分析不可分，屬 Undetermined 本義，靠掉幀+亂序累積）。本地兩樹（main＋無翻譯）同步、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Recovery.kt`：新增 `ScanEvidenceSource` 權重（bitstream/codec 70 單獨達閾、亂序場 60 單獨達閾、半速 50、標籤 35、掉幀 30、場率 25，閾值 60）、`ScanEvidence`、`scanEvidence`（碼流/codec 與標籤同時投票、矛盾不丟棄，AVS 無序列頭亦可標籤投票）、`fieldRateEvidence`（1080/576/480 線 48–62fps 弱投票，幀率報告不投票、720p 不投票）、`ScanVote`（每來源只投一次、靜態證據隨格式更換、救援證據本台累積、Undetermined 低於閾值、反轉已作用判定需 90 分且領先 20 防振盪、`describe` 輸出判定/雙分/證據占比/閾值/各來源投票供日誌）；`detectScanType` 改為最強證據包裝、語意不變。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：tick 改投票判定（靜態證據每秒重讀不灌分、判定變化才記一行 `Scan vote: undetermined/interlaced/progressive (interlaced X vs progressive Y, Z% of evidence, threshold 60): 來源=投票…`，Undetermined 亦記）；開播 tunneling 與逐行解除學習改以投票判定（標籤單獨不再觸發任一、標籤+場率達閾才 tunneling、弱逐行標籤不解除學習；解除學習亦可反轉本台投票 tunneling 並清單次嘗試鍵）；救援監察改傳證據來源（掉幀/半速/亂序場累積投票，Undetermined 不 tunneling 不避解碼器並記日誌等更多證據、證明逐行跳過 tunneling 但仍可避壞解碼器、軟體解碼幻燈片仍回硬解但 Undetermined 不帶 tunneling；DASH 不投票、手機版不閘門）；新增 `scanVote`/`scanActed`/`noteScanVote`，換台重置投票（重連同台累積保留），forceTunneling 日誌附投票置信度/證據並標記已作用判定（繼承學習不算 incumbent，舊規則學習仍可被逐行證據一次解除）。
- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：新增 `scanVoteNeedsAccumulatedEvidenceBelowBitstreamStrength`（標籤單獨 Undetermined、標籤+場率達閾、場率單獨不觸、25fps/720p 不投票、掉幀等半速累積、亂序單獨達閾、重讀不灌分、碼流與矛盾標籤雙投與 describe 內容、弱逐行標籤不解除）與 `scanVoteReversalNeedsMoreThanTheFirstDecision`（行為證據推翻假逐行 flag 需反轉門檻、交替證據低於門檻保留 incumbent）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 自動識別隔行/逐行掃描：SPS/序列頭正證據取代 1080 線+幀率猜測

審計真缺陷：舊判定 `interlacedBroadcast(height 1000..1100, fps 48..62)` 把逐行 1080p50/60 誤判隔行、開播即強制 tunneling 並學習到頻道（之後每台都進晶片路徑、部分固件卡頓），同時漏判以幀率報告的 1080i（25/29.97fps，香港地面波形狀之一）與全部 576i/480i；50i 與 25p/50p 只看高度+幀率本就分不出。另 LowFrameRateWatch 以報告幀率 25 為期望值且有 40fps 下限，半速去隔行（嘴唇慢）永不觸發。已查不改：卡頓救援（掉幀/半速/亂序場）仍不分掃描觸發並學習 tunneling、4K AVS 能力閘門 tunneling（非隔行誤判）、原生路線 codec-first 邊界、MStar AVS2 守衛、軟解無 deinterlace 選項可開（FFmpeg 軟解只作兜底、隔行優先晶片）。本地兩樹（main＋無翻譯）同步、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Recovery.kt`：刪 `interlacedBroadcast`，新增 `ScanType`/`detectScanType`/`expectedShownFps` 與 H.264 SPS（frame_mbs_only_flag，含 scaling list 跳過、emulation prevention、Annex-B 前綴）、HEVC SPS（progressive/interlaced source flags，雙標/皆無=未知）、MPEG-2 sequence extension（progressive_sequence）解析；AVS+/AVS2/AVS3 複用既有序列頭解析的 progressive/field_coded；AV1/VP8/VP9 逐行；無碼流證據時只認標籤明示的 480/576/720/1080/2160 i/p，其餘 UNKNOWN 不猜（720p/1080p/4K 不誤觸、未知靠卡頓監察救援學習）；`expectedShownFps` 把隔行幀率報告（20–31）換算場率（×2）供半速監察。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：tick 以 `Format.initializationData`+mime/label/codecs 判定掃描並逐頻道記一行事件日誌（Scan: interlaced/progressive …）；只有正證據隔行才開播 tunneling（電視版直播、非 film、非 DASH、無 DRM，AVS 仍過 forceTunneling 能力/MStar 閘門，拒絕不消耗單次嘗試、臨時關閉 tunnelingAllowed 恢復後可再試）；證明逐行且 tunneling 僅來自開台學習集時解除學習回普通 surface（用戶全域 tunneling 開關不動、本台卡頓救援仍可再強制）；LowFrameRateWatch 改以 `expectedShownFps` 判定；新增 `tunnelingLearnedAtStart`/`scanNotedKey`/`lastScan` 欄位與逐行解除學習的防振盪集合（解除後本輪救援證明仍需 tunneling 者本次運行保留、不再反覆解除/凍結/重學），forceTunneling 成功時標記為本台證據強制。
- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：`interlacedBroadcastShape` 換 `scanTypeComesFromTheBitstreamNotTheShape`（手工 SPS 1080i/1080p 向量、Annex-B 前綴、無 SPS=UNKNOWN、HEVC 旗標三態、AVS+ 序列頭、MPEG-2 擴展、AV1/VP9、標籤明示）與 `interlacedFrameRateReportsAreJudgedAtFieldRate`（25→50、29.97→59.94、逐行/未知不換算）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 修編譯錯誤：setTunnelingEnabled unresolved（Media3Engine.kt:1356）

CI compile gate 三 flavor 同錯：`setTunnelingEnabled` 只在 `DefaultTrackSelector.Parameters.Builder`，不在 `player.trackSelectionParameters.buildUpon()` 的基礎 `TrackSelectionParameters.Builder`。本地兩樹（main＋無翻譯）同步、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：保留當前 player 的 `trackSelector` 實例（欄位宣告在 `player` 之前，buildPlayer 每次重建時更新）；applyPreferences 移除基礎 builder 上的錯誤呼叫，改在參數賦值後以 `trackSelector.buildUponParameters().setTunnelingEnabled(...)` 原地更新（僅真變化時，避免無謂 reselection）；effective tunneling 語意不變（DASH 永不、AVS 軟解強制時關），免重建換台保留。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 DIYP 全局原生原理（codec-first 邊界內）：組播/已證原生直達系統播放器、實例複用、短失敗、學習引擎+線路

學習 DIYP 全局原生形狀但守用戶定案邊界：普通未知 m3u8/mpd 不全台原生探測（codec-first，MPD/DRM 不動），box 公共庫優先，phone 無 AVS2，MStar 守衛不變。審計現碼真缺口五項：(1) 電視版直播原始組播（rtp/udp）未知編碼仍先 Media3 本地代理 demux 辨識、且原生嘗試先經代理試錯；(2) 已證通用原生（組播/rtsp 等 codec 未知）只記本輪 nativeLiveChannels、重切台不直達、重啟後持久化引擎+線路判定不被用於直達，且出畫線路記成 127.0.0.1 代理形式；(3) learned AVS2/AVS3 直達繞過三產出閘門——box 公共庫優先、電視關開關、phone 都可能被學習帶回原生優先；(4) 原生失敗/切 Media3 頻道就釋放 MediaPlayer 實例，備選線路/靜默重調/下次原生切台都重建；(5) 已證通用原生失敗不短判（prepare 6 秒），且快速 render 判定與常規同為 2 秒。已查不改：白名單/指紋學習、MStar 原始組播優先、無畫 fresh player 重試、靜默輪次上限+冷卻、鄰台不預加入組播。只改本地兩樹（main＋無翻譯）同步、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：新增純函數 learnedNativeDirect（學習不拓寬路線：box 公共庫優先/關開關回 Media3/phone 永不，MStar AVS2 安全例外）、directMulticastNative（僅電視 private+開關+直播+原始 rtp/udp 直達，未知 m3u8/mpd/rtp2http/rtsp 不探測，DASH/DRM/外掛字幕/軟解/外部播放器閘門不變）、provenNativeDirect（已證原生同線路形式直達，換形式重新證明，box/phone/關開關不直達）；nativeVerdictFastFail 擴到已證通用原生（Media3 在後等待即短判，MStar 無後備維持耐心）。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增純函數 nativeMulticastAttempts（直達路線原始組優先、代理形式備選；非直達維持代理優先）與 nativeFailureRetainsInstance（僅無畫判定與 SERVER_DIED 釋放實例，其餘失敗保留複用）；fail() 依此 park 保留/釋放、串流結束與拒收連結改 park 保留、park(detachSurface) 供 Media3 插播時交還顯示平面但保留實例與 holder 綁定；短失敗快速判定 prepare 4 秒→3 秒、render 2 秒→1.5 秒（MStar 常規 6 秒/2 秒不變）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：directNativeKind 學習/mStar 表過 learnedNativeDirect 閘門；新增 directGenericNativeReason（已證原生或原始組播直達，play/startCurrent 共用、directNativeGuardKey 防同輪拒收後在 startCurrent 重試同一原生試錯、重連/Try again 仍可直達）；startNative 原始組播在原生優先路線（電視 private+開關、box 開開關、MStar 安全）原始組直投系統播放器、不先加入本地代理，udpxy 改寫作 http 備選、本地代理延後為失敗備選（startMulticastProxyFallback 一次，SERVER_DIED 不進）；出畫學習記錄頻道自身線路形式而非 127.0.0.1 代理/去擾形式、rtp2http 已證組播形式出畫者重啟後亦原始組優先；新增 parkNative（保留實例交還 surface，失敗備選/靜默重調/切 Media3/回直播/Try again/靜默耗盡改用，stop/release/軟解外部模式/film 結束仍釋放；park 不停組播代理供同台重試與 Media3 後備重用，靜默耗盡與切台負責離組）；Try again 學習直達同過閘門、靜默重調學習查詢補指紋；通用原生一律短判。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：新增 learnedNativeDirectKeepsBuildGate、directMulticastOnlyOnTvPrivateLive、provenNativeDirectNeedsSameFormAndPrivateRoute 斷言；shortVerdictOnlyWithFallbackWaiting 更新已證通用短判斷言。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：新增 rawMulticastGroupFirstOnDirectRoute、failureRetainsInstanceExceptNoPictureAndServerDied 斷言。
- `CHANGELOG.md`：本條逐檔說明（含邊界與已查不改項目）。

### 2026-12-27 所有格式秒開子任務B：非DRM DASH/點播/回看/檔案容器播放連接池與快起、Stalker 重開免 create_link、Tvheadend Digest 預先授權、SMB 連接重用

審計 DASH/MPD、MP4/MKV/WebM、Xtream/Stalker/Tvheadend/SMB/本地檔起播串行等待，只改本地兩樹（main＋無翻譯）同步、未推送、未編譯（本機無 JDK）、未實機驗證。邊界：N1 MPD 不變動——非 DRM DASH 只換播放專用連接池（manifest/init/segment 連接不被 EPG/logo 擠掉、換台回跳免 TCP/TLS 握手），timeout、load 重試、live offset、最高畫質、LoadControl 門檻、DRM stage/Widevine 全不動，DRM 連共用池都維持原樣；DASH 載入計時（manifest/timeSync/init/mediaStart）前一輪已加。真串行點五項：(1) 點播/回看/檔案容器（Xtream VOD .mp4/.mkv/.webm、catch-up、本地/SMB 錄影）仍用 preset 起播門檻 Medium 800ms/重啟 1500ms 且走共用連接池，直播快起 400/800 未涵蓋；(2) Stalker 每個 extractor 重開（sniff→MP4 moov/MKV cues seek→seek 回首樣本）都重新 create_link＋查 playlist 列拿 headers，串行 RTT 擋在首幀前且 token 可能中途輪換；(3) Tvheadend Digest 每個請求都付 Basic→401→Digest 一趟串行 RTT（換台、清單、指南、Range 重開皆然）；(4) SMB 每個重開都重付完整握手（TCP/negotiate/session/tree），且首讀等滿 1MB 才交給 extractor；(5) 非 DRM DASH/點播/回看連接被共用池 5 個 idle 槽擠掉。已查不改：MP4 moov 在檔尾的 Range 重開本身（extractor 必須 seek，未讀完的回應關閉後 socket 多半不可重用，連接池只幫得上完整回應/換台回跳）、Stalker 首次調台 handshake＋get_profile＋create_link（profile 是 portal 接受 token 的前提，不搶跑）、Xtream 直播備援地址與 VOD 連結副檔名（已帶 container 副檔名，extractor sniff 順序已對齊）、本地 file/content 開檔（便宜，門檻才是等待）、extractor sniff peek（已緩衝 byte、無額外網路）。預估收益為推估非實測：點播/回看/檔案容器 Medium 起播省 400ms 媒體量、重啟省 700ms（配速下載時近等值牆鐘）；Stalker 檔案型點播/回看省 1–2 趟 create_link＋DB 查詢；Tvheadend 首次之後每請求省一趟 401 RTT；SMB 重開省完整握手（LAN 約數十至數百 ms、Wi-Fi 更多）、首讀 1MB→256KB。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：播放連接池（liveHlsPool，名稱保留）由直播擴到全部非 DRM 來源（DASH/VOD/回看，DRM 維持共用池、DASH 其餘語意不動）；快起門檻閘門新增 fileFastStart（非 DRM、非 DASH、非回看本機清單，且回看/VOD key/檔案容器/本地或 SMB 連結，Small/Medium 400/800、Large/Very large 不動）；Stalker resolver 改 resolveForOpen(link, spec.position)＋headersCached；相關註解同步（池/門檻不再只述直播）。
- `app/src/main/java/app/tiviate/player/Recovery.kt`：StreamType 新增純函數 isFileContainer（.mp4/.mkv/.webm 等 film container 副檔名）與 isLocalLink（file/content/asset/android.resource/smb），供快起閘門用，lengthIsMadeUp 語意不變。
- `app/src/main/java/app/tiviate/data/stalker/StalkerPortal.kt`：StalkerLinks 新增 resolveForOpen（position>0 的重開重用本台已鑄連結 60 秒、position=0 調台/重連永遠新鑄、失敗不回填快取）、headersCached（headers 查列快取 60 秒、空結果不快取）；failed() 同步清除兩快取。
- `app/src/main/java/app/tiviate/data/sync/HttpClients.kt`：記住每 origin＋登入的 Digest challenge 並預先授權（nc 依 nonce 遞增、同 challenge 不倒退、只送回發出 challenge 的 origin 與該請求自身登入）；401 仍走原 challenge 重試並刷新記憶，伺服器改回 Basic 時忘記 challenge 並以 Basic 重試一次；TLS 降級守衛與 withUrlLogin 不變。
- `app/src/main/java/app/tiviate/player/SmbDataSource.kt`：新增 IdleConnectionCache（單槽、key＋TTL）；SMB 連接 close 後保留 idle 30 秒供同 server/share/登入的下一個 open 重用（檔案 handle 照關），idle session 被 NAS 斷掉時自動新連一次；open 失敗清理連接（原先 openRead 拋錯會漏連接）；首讀 fetch 1MB→256KB、其後維持 1MB；cache key 只含 host/port/share/登入名與密碼 hash，不存明文密碼。
- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：新增 fileContainersAndLocalLinks 斷言（mp4/mkv/webm/smb 命中、ts/mpd/stalker 不命中、本地連結判定）。
- `app/src/test/java/app/tiviate/data/stalker/StalkerOwnLinkTest.kt`：新增 aReopenPastZeroReusesThisTunesLinkAndZeroAsksAfresh（重開重用、0 新鑄、過期新鑄、headers 快取、failed 清快取）。
- `app/src/test/java/app/tiviate/data/sync/UrlDigestLoginTest.kt`：新增 theNextRequestAnswersTheRememberedChallengeAtOnce（首次 Basic→Digest、第二次直接 Digest、共 3 請求）。
- `app/src/test/java/app/tiviate/player/SmbIdleCacheTest.kt`：新增（同 key 且未過期才取出、取出一次、offer 回傳須關閉者、過期替換）。
- `CHANGELOG.md`：本條逐檔說明（含已查不改項目與邊界）。

### 2026-12-27 所有格式秒開子任務C：AVS2/AVS3 原生切換提前到選軌之前、logo 背景讓路＋獨立連接池、鄰台預熱並行

審計解碼器初始化/選軌/音軌字幕軌、換台重建、EPG/logo 背景競爭、連接池/DNS 預熱對所有編碼（H264/HEVC/AV1/VP9/AVS+/AVS2/AVS3/MPEG2）首幀影響，只修真串行點、不重做已落地（tunneling runtime 參數免重建、換台免 stop()、applyPreferences 參數去重＋音軌語言預置、字幕軌預設 disabled、解碼器清單快取、EPG PlaybackGate 讓路＋解析串行背景優先、直播專用連接池子任務A 已擴全部直播格式）；硬解優先與 MStar 守衛不變、MPD/DRM 不動。真串行點四項：(1) onTracksChanged 先 restoreAudio/preferSurround/guardAudioSelection/englishChannelSubtitles/keepPicks（逐項賦值 trackSelectionParameters 觸發 reselection、初始化將被丟棄的影音解碼器，Android 7 音軌守衛甚至 rebuildAndResume 整台重建）才檢查 AVS2/AVS3 原生切換與不支援軌切換；(2) forceMStarAvs2Native/avsSoftwareFallback/nativeFallback 重算 kind 時漏傳 Format.codecs，HLS CODECS 辨識出的 AVS2/AVS3 在這三處落空；(3) logo 預抓（prefetchLogos）無 PlaybackGate，延遲 10 秒後批次照樣在換台首幀秒數內開新下載，且圖片 client 與 app 共用連接池、logo 網格擠掉清單/EPG idle 連接；(4) 鄰台 DNS 解析與 bare TCP preconnect 逐台串行（死端點各等滿逾時、阻塞呼叫活過已取消的 warm job 進下一台），且 hostOf 對 IPv6 字面量剝出 "[" 永不預熱。已查不改：解碼器選擇器清單長度（首個支援者即用、能力查詢不逐個付）、forceHighest 選軌評估（最高畫質要求）、preferSurround/英文台字幕需 demux 後資訊（無安全預置 API 已驗證）、EPG 六線程已在飛下載不取消（浪費已抓部分）、bare TCP 預熱不開 HTTP（單連接帳號安全邊界）。預估收益為推估非實測：AVS2/AVS3 切原生台省一輪選軌 reselection＋解碼器初始化（Android 7 守衛觸發時省整台重建＋源重下載，秒級）；logo 批次不再與首幀搶頻寬/連接；鄰台預熱牆鐘由串行逾時和改並行上限 1.5 秒。已本地修改兩樹（main＋無翻譯分支）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：onTracksChanged 重排——AVS2/AVS3 已辨識原生切換與不支援軌切換（tookRoute 才 return、被拒 fallback 落回原流程）移到 restoreAudio/preferSurround/guardAudioSelection/englishChannelSubtitles/keepPicks/describeTracks 之前，普通編碼落回選軌流程不變；不支援軌切換亦在 HLS 無音軌 read-stream 重啟之前（同已辨識路徑的雙 demux 理由）；forceMStarAvs2Native/avsSoftwareFallback/nativeFallback 的 kindForFormat 補傳 format.codecs。
- `app/src/main/java/app/tiviate/player/NeighborWarm.kt`：resolve/preconnect 改 inParallel 並行（daemon 線程、總等待上限 1.5 秒、單項直跑）；hostOf 支援 IPv6 括號字面量（保留冒號、剝埠）。
- `app/src/main/java/app/tiviate/ui/components/ChannelLogo.kt`：prefetchLogos 每批次前 PlaybackGate.awaitTuningClear(4_000)，與 EPG 下載同一讓路規則（有界、logo 仍全載）。
- `app/src/main/java/app/tiviate/ui/images/Images.kt`：imageHttpClient 改獨立 ConnectionPool(5 idle/5 分鐘)，logo 不再擠掉共用池的清單/EPG idle 連接（dispatcher 本已獨立）。
- `app/src/test/java/app/tiviate/player/NeighborWarmTest.kt`：新增 IPv6 hostOf/endpointOf 斷言（帶埠/預設埠）。
- `app/src/test/java/app/tiviate/ui/ImageClientTest.kt`：連接池斷言改 assertNotSame（獨立池），移除 assertSame import。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 所有格式秒開子任務A：直播快起門檻/連接池擴到 TS·FLV·RTSP·RTP/UDP、RTSP UDP→TCP 逾時減半、組播代理先加入群組

審計 HLS/m3u8、TS、FLV、RTMP/RTSP/RTP/UDP 起播串行等待，只修真等待、不重做已落地（HLS target offset 6s、主 variant 對齊最高畫質、chunkless preparation、直播 load retry 1、connect 5s/read 10s、manifest 12s callTimeout、codec-first、鄰台預熱均已在碼）；MPD/DRM 語意不動、不恢復全台原生探測、最高畫質不降、單連接不平行探測。真等待三項：(1) 400/800ms 快起門檻與專用連接池原只給 HLS，配速直播 TS/FLV/RTSP（及 RTP/UDP 本機代理）每台仍付 Medium 800/1500ms 媒體量轉圈、TS/FLV dispatcher 重定向/重試連接被 EPG/logo 流量擠出共用池再付 TCP/TLS 握手；(2) RTSP 走 DefaultMediaSourceFactory 反射預設，UDP 被 NAT 擋時等 Media3 預設 8 秒無 RTP 才改 RTP-over-TCP；(3) 組播代理先讀完 HTTP 請求頭才 joinGroup，且逐 datagram 小寫入未關 Nagle。已查不改：extractor sniff 只 peek 已緩衝 byte 不多開網路（下載線程並行）、HLS 同 rendition 分片串行是 Media3 設計且平行預抓搶單連接、RTSP 維持 UDP 優先（通時延遲最低）。RTMP 未加 media3-datasource-rtmp：其 LibRtmp 原生庫上游未支援 16KB 頁面，DefaultDataSource 反射建構時載入失敗可能波及全部播放，待有 16KB 對齊版再評估（現況 rtmp 仍無 Media3 模組、原生路線亦不收 rtp/udp/rtsp/file/content 以外 scheme）。預估收益為推估非實測：TS/FLV/RTSP/RTP-UDP Medium 起播省 400ms 媒體量、重啟省 700ms（Small 省 100/200ms，配速時近等值牆鐘）；連接池換台回跳/重定向省 1–2 RTT 握手（連接已被擠掉時）；RTSP UDP 被擋時省 4 秒；組播 join 與 GET 重疊省請求頭往返量級、TCP_NODELAY 去 Nagle/延遲 ACK 抖動。已本地修改兩樹（main＋無翻譯分支）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：快起門檻閘門由 hlsLive 改 liveFastStart（liveFastFail＋非回看本機清單＋lengthIsMadeUp，涵蓋 HLS/TS/FLV/RTSP/RTP-UDP 代理/無副檔名直播，.mp4/.mkv 等影片容器與 MPD/DRM/回看/點播維持 preset，Large/Very large 仍不動，HLS target offset 與主 variant 仍只限 HLS）；直播專用 ConnectionPool 由只限 HLS 改全部 liveFastFail 格式；新增直播 RTSP 明確分支（RtspMediaSource.Factory、setTimeoutMs 4000、帶 r.userAgent、UDP 仍優先、回看/點播/帶外掛字幕維持原 factory 路徑）與常數 RTSP_UDP_FALLBACK_TIMEOUT_MS；hlsFastStartThresholds 註解改述直播通用（函數名保留）。
- `app/src/main/java/app/tiviate/player/MulticastProxy.kt`：serve() 改先 joinGroup 再讀請求頭（join 與客戶端 GET 重疊，session 追蹤/停止語意不變）；客戶端 socket 設 tcpNoDelay，逐 datagram 寫入不再被 Nagle 扣住。
- `app/src/test/java/app/tiviate/player/Media3EngineTest.kt`：liveHlsFastStartThresholdsRespectTheBufferPreset 補 RTSP_UDP_FALLBACK_TIMEOUT_MS=4000 斷言。
- `CHANGELOG.md`：本條逐檔說明（含 RTMP 未加模組的理由）。

### 2026-12-27 DIYP 對比：AVS2 白名單直達原生、學習表指紋、輕量辨識、短失敗判定

照 DIYP（原生秒開）與 Xivimate 解碼方式對比落實四項，兩樹（main＋無翻譯）同步、本地未推送、未編譯、未實機驗證；MPD/DRM 不動、普通 m3u8 仍 codec-first 直達 Media3（不恢復全台原生探測）、機頂盒版仍公共庫優先（白名單不繞過，只有電視私有路線/開關開/MStar 安全守衛直達原生）、不做串流探測抓取（不花單次 token）。(1) 白名單直達原生：連結本身明示 codec（路徑有界 avs2/avs3 token 如 `/avs2/`、`cctv4k-avs2.ts`，或 `?codec=avs2`／`?vcodec=video/avs3`／`?avs2=1`）首次換台就直達系統播放器，不先 Media3 demux 雙啟動；主機名含 avs2、隨機 id 含字母、token 值含 avs2 都不算，猜錯由原生失敗路徑取消學習並靜默交 Media3。(2) 學習表指紋：學習同時存頻道鍵與串流指紋（rtp2http 單播折疊回原組播、剝 userinfo/預設埠/權杖簽名到期等易變參數、SHA-256 截斷，存表不帶原始網址/權杖），清單刪掉重加、同一源在另一清單、單播/組播雙形態都命中直達原生；失敗取消學習連指紋一起刪；上限 512→1024（雙鍵）。附帶修：辨識時所有 AVS2 都進 MStar 表（繞過機頂盒公共庫優先與不回彈記憶），改只有真 MStar 元件進；原生失敗交 Media3 後 startCurrent/play 仍可能因學習表彈回原生，改 directNativeKind 統一守衛 media3AfterNativeKeys。(3) 輕量辨識：HLS 主清單 CODECS 屬性（Format.codecs 如 `avs2.04.10...`）在清單階段就辨識 AVS2/AVS3 並切原生，不等分片 demux＋解碼器初始化嘗試；有界 token，`xavs2y`/音訊 codec 不誤判；不支援軌路徑辨識到 AVS2 直達原生時同步學習（鍵＋指紋）。(4) 短失敗判定：有後備路等待時（未知 codec 探測、或已辨識/白名單/已學 AVS2/AVS3 且靜默 Media3 後備存在）系統播放器 prepare/render 判定 4 秒/2 秒；無後備的 MStar AVS2 保留既定耐心但 prepare 8→6 秒、render 3→2 秒（有聲無畫到此即顯示平面競態，fresh player 才修得好）。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：新增純函數 `avsWhitelistKind`（白名單有界 token/codec 參數辨識）、`nativeStreamFingerprint`（串流指紋 canonical＋SHA-256）、`learnedNativeKind`（鍵→指紋查表）、`nativeVerdictFastFail`（短判定條件）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：新增 `learnNative`（鍵＋指紋雙學習、只有真 MStar 進 MStar 表）、`unlearnNative`（含指紋取消）、`directNativeKind`（已學/指紋/白名單直達原生統一入口＋不回彈守衛）；`play()` 與 `startCurrent()` 改走 directNativeKind；onTracksChanged 辨識與不支援軌辨識傳入 `Format.codecs`、學習改 learnNative；原生出畫學習改 learnNative（以請求連結算指紋，不用本機代理形態）；原生失敗 SERVER_DIED/FORMAT 取消學習改 unlearnNative；startNative 的 fastFail 改 nativeVerdictFastFail（AVS2/AVS3 有 Media3 後備時也短判定）；學習表上限 512→1024。
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：`kindForFormat` 新增 `codecs` 參數（預設 null，舊呼叫不變），標籤之後、MIME 之前以有界 token 辨識 HLS CODECS 的 avs2/avs3/cavs。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：既定判定 prepare 8→6 秒、render 3→2 秒（fast 判定維持 4 秒/2 秒）。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：新增 `avsWhitelistNamesTheCodec`、`nativeFingerprintIsTheStreamNotThePlaylist`、`shortVerdictOnlyWithFallbackWaiting`。
- `app/src/test/java/app/tiviate/player/TvAvsTest.kt`：kindForFormat 新增 CODECS 辨識斷言（avs2/cavs3/cavs 命中、xavs2y/avc1 不誤判）。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：render 判定斷言 3000→2000ms。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 本機代理 m3u8 起播慢審計：live target offset、LoadControl 快起、主 variant 對齊最高畫質、HLS 專用連接池

只看 HLS 路徑（startCurrent HLS source 建法、allowChunklessPreparation、live start offset/targetLiveOffset、segment 下載並行、extractor、LoadControl startMs、OkHttp），找真串行等待；MPD/DRM/回看/點播不動、不降畫質（forceHighestSupportedBitrate 維持）、不平行雙連接搶單連接帳號。審計結論：(1) 未設 targetOffsetMs，Media3 預設 3×targetDuration（6 秒分片代理清單起播點在直播邊緣後 18 秒、10 秒分片 30 秒，再往回 snap 到分片起點），首抓的是舊分片（本機代理未必還熱存）且畫面落後直播一大截；(2) 主 variant 清單由頻寬估計選（起播估計低，先載低碼率 variant 清單），電視版/最高畫質又強制選最高 variant，其清單再串行抓第二次才輪到分片；(3) LoadControl 起播門檻 Medium 800ms／重啟 1500ms，分片被代理即時配速時門檻就是轉圈；(4) 共用連接池只有 5 個 idle 槽，換台間被 EPG/logo/清單流量擠掉，下一台先付 TCP（https 再加 TLS）握手才拿到第一個清單 byte。已查不改：allowChunklessPreparation 本為 Media3 預設開（本次只寫明 true，防日後預設變；第二試讀串流本身維持 false，CODECS 不全仍自動 chunkful）、segment 同 rendition 串行下載是 Media3 設計且平行預抓會搶單連接（音/影 rendition 與清單刷新本就不同線程並行）、extractor sniff 只 peek 已緩衝 byte 不多開網路、OkHttp dispatcher 只管 async（Media3 同步 execute 不受 per-host 上限）、extractor/字幕時鐘守衛維持。預估收益為推估非實測：target offset 起播點前移 0–2 個分片（2 秒分片不變、4 秒省 1 片、6/10 秒省 2 片；舊片需回源/逐片產生時第一幀約省 1–2 個分片等待，否則主要縮短直播延遲）、主 variant 對齊省一次串行 variant 清單抓取（master 多 variant 且最高碼率大於起播估計時，約一個清單 RTT＋代理回源時間，單 variant 清單無差）、LoadControl 快起 Medium 起播省 400ms 媒體量／重啟省 700ms（Small 省 100/200ms，配速下載時近等值牆鐘，快速下載時趨近 0）、專用連接池換台回跳省 1–2 RTT 握手（連接已被擠掉時）。已本地修改兩樹（main＋無翻譯分支）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：直播 HLS 直連（liveFastFail＝非 DASH/無 DRM/非回看/非點播，且非回看緩衝本機清單）MediaItem LiveConfiguration 加 targetOffsetMs=6000（速度仍固定 1x、不追邊緣）；buildPlayer 的 DefaultLoadControl 外包 HlsFastStartLoadControl（只覆寫 shouldStartPlayback，loading/allocator/back buffer 全委派原 preset，非直播 HLS 含 MPD/DRM 永遠走原判定），startCurrent 依 preset 設門檻（Small/Medium 起播 400ms／重啟 800ms，Large/Very large 弱網選擇不動）；HLS 兩路徑（主路徑與無音軌第二試）在電視版或最高畫質開時 setPlaylistTrackerFactory(HighestPrimaryPlaylistTrackerFactory)——只對 tracker 報告高頻寬估計使主 variant＝最高碼率 variant，與 forceHighest 選軌對齊，播放器自身頻寬計量/ABR/畫質不動；主路徑明寫 setAllowChunklessPreparation(true)；直播 HLS 串流客戶端改用 engine 持有的專用 ConnectionPool(8 idle/5 分鐘) 跨換台保留，MPD/DRM/回看/點播維持共用池；新增純函數 hlsFastStartThresholds 與常數 HLS_LIVE_TARGET_OFFSET_MS。
- `app/src/test/java/app/tiviate/player/Media3EngineTest.kt`：新增 liveHlsFastStartThresholdsRespectTheBufferPreset，斷言 Small/Medium=400/800、Large/Very large=0/0（不動）、target offset=6000。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 解碼首幀慢審計：tunneling 免整台重建、換台免 stop()、參數去重、音軌選擇預置

換台到首幀逐項審計（decoder init／surface 綁定／rebuildBeforeStart 觸發頻率／tunneling／track selection／audio 等待／subtitle track／applyPreferences／EventLog／EPG 競爭），只修真缺陷，MPD/DRM 語意不動（DASH 永不 tunneling、DRM 路徑未碰）。真缺陷四項：(1) tunneling 本是 TrackSelectionParameters 的 runtime 參數，卻走整台 player release＋surface 重綁＋源重下載——已學 tunneling 台與普通台互換、或全域 tunneling 開時 MPD 與 m3u8 互換，每次換台都重建；1080 線規則剛出畫又 forceTunneling 重建重下載再轉圈。(2) live 換台每次 setMediaSource 前先 player.stop()，所有 renderer reset、影音 decoder 與 AudioTrack 全釋放，下一台首幀前付全額 decoder re-init；stop() 本只是 playback thread 佇列訊息，setMediaSource 同線程先釋放舊源連接再 prepare 新源，單連接串行保證不變。(3) applyPreferences 每台無條件賦值 trackSelectionParameters（參數未變也使還在播的舊台 selection 失效重選），且 soundOff 另一次賦值。(4) 已存音軌選擇要等 tracks 列出才 override 切換（audio decoder 先以預設軌初始化再切；tunneling 時更整源 restart）。已查無需改：surface 只在重建/原生切換時重綁、setFixedSize 只在尺寸真變時；字幕軌預設 disabled（subtitlesForAll/英文台/已存選擇才啟用）；EventLog 已非同步批次寫；EPG 新下載已有 PlaybackGate 讓路、解析串行背景優先、面板預載關閉即停；解碼器清單 MediaCodecUtil 內部快取＋TvAvs/TvHdr 快取。已本地修改兩樹（main＋無翻譯分支）、未推送、未編譯（本機無 JDK）、未實機驗證；預估收益為推估非實測：tunneling 相關換台省整台重建＋源重下載（約 0.5–2 秒級，1080 線台省第二次轉圈）、一般 live 換台省 decoder/AudioTrack 釋放重建（約 0.2–0.8 秒級，視晶片）、已存音軌台省 audio 切換/tunneling 整源 restart。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：applyPreferences 新增 setTunnelingEnabled(effectiveTunneling && !anySoftwareForced) runtime 參數（DASH 仍永不 tunneling）、已存音軌選擇語言作初始 preferredAudioLanguages 第一順位（restoreAudio 仍補精確選擇；engine 建構期 request 為 null 不碰 audioPicks）、enableAudio 參數併入 soundOff 重新啟用、參數與現行相等時不賦值（不失效舊台 selection）；play() 改先算 speed/software/escape/tunnelingForced 旗標再 applyPreferences，wantTunneling 變化與 DASH 跨界不再設 rebuildBeforeStart（rebuild 只剩 speedChanged／softwareVideo 台／decoderInitSoftwareEscape）；reconfigure 的 tunneling 開關移出 needsRebuild、改 prefsChanged 走 applyPreferences；startCurrent 移除 liveFastFail 的 player.stop()（DASH/DRM 本就未走此路，未變）；forceTunneling 與 tick 內 AVS tunneling unlearn 改 applyPreferences(keepOverrides=true) 原地 reselection，保留源/緩衝/音軌字幕選擇，不再 rebuildAndResume 重下載。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 審計：本機代理 MPD 起播慢（轉圈 8 圈、最快 3 圈）——無安全加速改動，只加 DASH 載入計時

只看 DASH 路徑審計，結論是 app 側沒有不改變行為的加速點可做，未動 DRM stage／Widevine／既有能播路徑語意（N1 MPD 邊界）：DashMediaSource 建法與 DefaultMediaSourceFactory 一致（BundledChunkExtractor、maxSegmentsPerLoad=5、預設 load-error policy 3 次重試、fallback target live offset 30 秒），manifest 只抓一次（同頻道重進是 no-op、鄰台預熱只做裸 TCP 不抓串流），音/視訊 init segment 本來就各走自己的 Loader 並行載入，TvDashManifestParser 是整份讀入記憶體後解析（本機代理 manifest 小、非串行瓶頸，修復只在解析失敗時才跑）。起播串行鏈在 Media3 內部與代理側：manifest →（manifest 若帶 UTCTiming http/ntp 還多一趟串行校時，ntp 甚至可能等 SNTP 逾時）→ init segment → 第一段 media segment → LoadControl 起播緩衝（預設 Medium 800ms）→ 解碼器初始化；live offset 由 manifest 的 suggestedPresentationDelay／ServiceDescription 決定（MediaItem 只鎖播放速度），offset 太貼 live edge 時第一段可能還沒被代理產生完、被 hold 或 404 後走預設重試退避，forceHighest（電視版強制最高畫質）使第一段就是最高碼率段——這幾項要改都會改變延遲／畫質／失敗恢復語意，不在本次邊界內，未改。本次只加純觀測計時，讓下次實機事件日誌的 Startup 行能指出時間花在哪一步，再決定是否值得動上述語意。已本地修改兩樹、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/StartupMetrics.kt`：新增 `load(label, atMs, durationMs)` 首載標記（每 label 只記第一次、時間早於本頻道請求的舊回調丟棄、`begin()` 清空），`finish()` 在 starts 前依到達順序附上如 `manifest=+300ms(240ms) timeSync=+900ms(580ms) init=+1100ms(180ms) mediaStart=+1120ms`；無標記時輸出與舊版完全相同。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：analytics listener 新增 `onLoadStarted`／`onLoadCompleted`，只在當前請求是 DASH 時記錄 manifest／timeSync（UTCTiming）／init 完成與第一段 media 載入開始到 StartupMetrics；純觀測、不餵任何播放決策，DASH/DRM 路徑本身未動。
- `app/src/test/java/app/tiviate/player/StartupMetricsTest.kt`：新增 `dashLoadMarksAreFirstOnlyAndStaleOnesDropped`，覆蓋首載只記一次、manifest refresh 不算起播、舊頻道時間戳丟棄、換台清空、無標記輸出不變。
- `CHANGELOG.md`：本條逐檔說明（含審計結論與未改項目）。

### 2026-12-27 編譯修復（續）：DeviceSyncManager smart cast／HttpClients withCallTimeout／Recovery 條件型別

CI compilePhoneReleaseKotlin 三處錯誤，兩樹同修。未編譯、未實機驗證，推送後 Run 驗證 compile gate。逐檔：

- `app/src/main/java/app/tiviate/data/backup/DeviceSyncManager.kt`：drive 分支先把 syncDriveClientId／syncDriveClientSecret／syncDriveRefresh 讀入 local val 再判空使用；平坦 sync* 是 computed property（custom getter），編譯器無法 smart-cast 到 String。
- `app/src/main/java/app/tiviate/data/sync/HttpClients.kt`：manifestCallTimeout 改用 `chain.call().timeout().timeout(12, TimeUnit.SECONDS)` 後 proceed；本版 OkHttp 的 Interceptor.Chain 無 withCallTimeout，12 秒 HLS manifest 總逾時意圖不變，分段/TS/FLV 不受影響。
- `app/src/main/java/app/tiviate/player/Recovery.kt`：decodeRoutes 條件加括號 `parts[2] != (if (pictured) "1" else "0")`；原寫法 else 分支吞入後續 `||` 造成 String 與 Boolean 型別不符。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 編譯修復（續）：補推 Recovery.kt／TvNativePlayer.kt 配套定義

CI compilePhoneReleaseKotlin 報 Unresolved reference 'failureWorthLearning'／'RouteEngine'（Media3Engine.kt:3266）與 'NATIVE_LEARNED_SILENT_ROUNDS'（TvAvs2NativeRoute.kt:210）。本地兩樹定義都在且同 package（app.tiviate.player）：RouteEngine／failureWorthLearning 在 Recovery.kt、NATIVE_LEARNED_SILENT_ROUNDS 在 TvNativePlayer.kt，屬先前推送漏了配套檔、遠端仍是舊版。補推這兩檔（兩樹內容一致）即應消除；Media3Engine.kt／TvAvs2NativeRoute.kt 不用再推。未編譯、未實機驗證，推送後 Run 驗證 compile gate。逐檔：

- `app/src/main/java/app/tiviate/player/Recovery.kt`：補推現行版，含 RouteEngine、LearnedRoute／RouteVerdicts、encode/decodeLearnedRoutes／decodeFailedRoutes、routeScore、failureWorthLearning、SilentBudget 等 Media3Engine 已呼叫的定義。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：補推現行版，含 NATIVE_LEARNED_SILENT_ROUNDS／NATIVE_UNLEARNED_SILENT_ROUNDS 與 nativeSilentRetryAllowed 等 TvAvs2NativeRoute／Media3Engine 已呼叫的定義。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 編譯修復（續）：AppSettings 再分組 SyncPrefs／AppearancePrefs，234 → 190 參數

上一條 AiPrefs 分組後 AppSettings 234 參數，CI 仍在 SyncingScreen.kt:79 的 copy() 報同樣推論錯誤（Cannot infer K, V／ExperimentalStdlibApi opt-in），即 234 仍太接近上限。照既有 SportsPrefs／NasPrefs／AvsPrefs／AiPrefs 模式再分兩組，大幅留餘裕：同步 15 欄移入 SyncPrefs、外觀 31 欄移入 AppearancePrefs，AppSettings 234 − 46 + 2 = 190 參數（4 個 Long 共 194 槽，copy$default 約 201 槽，離 255 上限尚有約 54 槽）。讀取維持平坦（AppSettings body 同名 computed property 轉 sync.*／appearance.*，全樹讀取點不改），寫入改 sync.copy(...)／appearance.copy(...)（混合平坦欄的 copy 正確拆分，接收者皆為 it／s 簡單變數、無重複求值問題），DataStore 鍵名與存值不變（舊設定照讀）。另修一處既有真缺陷：turnOnNewDefaults 的 runCatching 防護多一個 `}`（括號平衡檢查發現，會提前關閉 SettingsStore），移除後恢復原意。已本地修改、未推送、未編譯（本機無 JDK／完整 Gradle 快取）、未實機驗證；靜態核對：參數計數、全樹 copy／建構子掃描無殘留平坦寫入（剩餘同名 copy 皆為巢狀 sync.copy／appearance.copy，及 3 處 TextStyle.copy(fontSize) 與設定無關）、變更檔括號平衡。推送後 Run 驗證 compile gate。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：新增 SyncPrefs（syncMode／syncAuto／syncWebdavUrl／syncWebdavUser／syncWebdavPass／syncDriveClientId／syncDriveClientSecret／syncDriveRefresh／syncFolder／syncCloudCode／syncCloudDevice／cloudSyncLogins／syncBases／syncLastAt／syncLastResult）與 AppearancePrefs（groupCounts／playlistSections／accent／backgroundTheme／fontSize／panelTransparency／clockSize／clockShowDate／clockFormat／clockBackground／showStreamBadges／solidInfoBar／infoBarTransparency／clockCorner／logoStyle／twoLineNames／twoLineTitles／genreColours／showPlaylistAndGroup／showAllChannels／showFavoritesGroup／allPlaylistsChannels／showRecentGroup／showCatchupGroup／plainChannelNames／looseGuideMatch／guideIdOnly／homeWatchNext／guideOffsets／animations／language），型別／預設／註解原樣搬移；AppSettings 以單一 `sync: SyncPrefs`、`appearance: AppearancePrefs` 取代 46 欄位並加 46 個同名 computed property；read() 改 sync = SyncPrefs(...)／appearance = AppearancePrefs(...) 組裝，edit() 寫入改讀 next.sync.*／next.appearance.*（49 處，鍵名不變），withPhoneKeys 改 sync.copy(syncDriveClientId／syncDriveClientSecret)；turnOnNewDefaults 移除多餘的 `}`。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：24 處外觀設定 copy 改 s.copy(appearance = s.appearance.copy(...))。
- `app/src/main/java/app/tiviate/data/ai/SettingsExtras.kt`：4 處（language／plainChannelNames／looseGuideMatch／guideIdOnly）改 appearance.copy。
- `app/src/main/java/app/tiviate/data/backup/DeviceSyncManager.kt`：8 處同步狀態 copy 改 it.copy(sync = it.sync.copy(...))。
- `app/src/main/java/app/tiviate/ui/organise/ContextSheet.kt`：1 處 guideOffsets 改 appearance.copy。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：43 處外觀／語言／時鐘／群組清單 copy 改 appearance.copy（BigTitle 的 TextStyle.copy(fontSize) 未動）。
- `app/src/main/java/app/tiviate/ui/settings/SyncSection.kt`：8 處同步設定 copy 改 sync.copy。
- `app/src/androidTest/java/app/tiviate/PhoneFeaturesTest.kt`（1 處）、`PlayerExtrasTest.kt`（3 處，含混合 activePlaylistId／startFullscreen＋language 拆分）、`Release087Test.kt`（2 處）、`Release090Test.kt`（1 處）、`Release091Test.kt`（1 處混合拆分）、`Release0925Test.kt`（1 處）、`Release0926Test.kt`（3 處，含混合 activePlaylistId 拆分）、`Release0928Test.kt`（2 處，含混合 activePlaylistId／lastChannelKey 拆分）：測試 copy 改 sync.copy／appearance.copy。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：2 處 copy 改 appearance.copy，1 處 AppSettings 建構改 sync = SyncPrefs(syncDriveClientId = ...)。
- `app/src/test/java/app/tiviate/data/backup/BackupTest.kt`：2 處混合 copy（activePlaylistId／zoomPercent 留外層）改 sync.copy。
- `app/src/test/java/app/tiviate/ui/UiLogicTest.kt`：2 處 AppSettings 建構改 appearance = app.tiviate.data.AppearancePrefs(fontSize = ...)。
- `tools/ai/settings_catalogue.py`：setter() 巢狀欄位讀取同時接受平坦 computed（it.accent）與巢狀（it.appearance.accent）寫法，重跑產生器不再丟失外觀設定的 setter（未重跑產生器、未改產出）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 編譯修復：AppSettings 參數超 JVM 上限，AI 設定分組 AiPrefs

Actions compileTvReleaseKotlin/compileBoxReleaseKotlin 失敗，錯誤落在 SyncingScreen.kt:79 的 `it.copy(activePlaylistId = playlistId, lastChannelKey = null, lastGroup = null)`（Cannot infer K, V / opt-in 類推論錯誤）。根因不在該行：AppSettings 平坦欄位累積到 252 個（2 個 Long 佔雙槽），data class 的 copy() 已達 255 槽上限，其合成 copy$default／合成建構子還要加 8 個 mask 參數與 marker，超過 JVM 255 參數上限，copy() 推論在呼叫點爆掉。修法照既有 AvsPrefs/SportsPrefs/NasPrefs 分組：AI 助理＋即時翻譯 19 欄位移入巢狀 AiPrefs，AppSettings 降至 234 參數（copy$default 246 槽，留有餘裕）；讀取維持平坦（AppSettings body computed property 轉 ai.*，全樹讀取點不改），寫入改 ai.copy(...)，DataStore 鍵名與存值不變（舊設定照讀）。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證；推送後 Run build-tiviatev5.yml 驗證 compile gate。逐檔：

- `app/src/main/java/app/tiviate/data/Settings.kt`：新增 AiPrefs（aiService/assistantShown/aiKey/aiModel/aiAddress/aiChangesSettings/aiSubtitles/aiSubtitleLanguage/aiTranslationBackend/aiCustomTranslationAddress/aiCustomTranslationModel/aiCustomTranslationKey/aiSubtitlesBilingual/aiSubtitleDisplayMode/aiTranslationColor/aiLiveSubtitles/aiSpeechModel/aiLiveSubtitleSource/aiLiveSubtitlePack，預設值不變）；AppSettings 以單一 `ai: AiPrefs` 取代 19 欄位並加同名 computed property；read() 改 ai = AiPrefs(...) 組裝、withPhoneKeys 改 ai.copy(aiKey = ...)；edit() 寫入仍走 computed 讀取、鍵名不變。
- `app/src/main/java/app/tiviate/data/ai/Assistant.kt`：4 處 copy(aiModel = pick) 改 copy(ai = it/s.ai.copy(aiModel = pick))。
- `app/src/main/java/app/tiviate/ui/player/PlayerScreen.kt`：底部即時翻譯開關 copy(aiLiveSubtitles) 改 ai.copy。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：19 處 AI/即時翻譯設定 copy 改 ai.copy（服務/金鑰/模型/地址/助理開關/字幕/後端/自定義大模型/顯示模式/語言包等）。
- `app/src/androidTest/java/app/tiviate/AssistantTest.kt`、`PhoneFeaturesTest.kt`、`PhoneRelease0918Test.kt`、`Release0926Test.kt`、`Release0928Test.kt`、`SubtitlesTest.kt`：測試 copy 改 ai.copy（混合非 AI 參數保留在外層）。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`、`ai/AiSubtitlesTest.kt`、`ai/RetiredModelTest.kt`、`ai/McpToolsTest.kt`：AppSettings 建構/copy 改 ai = AiPrefs(...)／ai.copy。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 安全審計 X-02..X-05：更新器綁定本 fork＋摘要/簽名驗證、TLS 不再無條件降級、PhoneLink 本地綁定＋6 位碼、EPG 下載上限

照 2026-12-27 審計報告修 X-02..X-05；X-01（公開固定簽名）用戶定案不換、不動 signing/ 與 workflow。已本地修改兩樹（main＋無翻譯分支，翻譯差異未帶入無翻譯樹）、未推送、未編譯（本機無 JDK）、未實機驗證。注意：更新器改指本 fork 後，需本 fork 有 Release 且資產名為 `xivimate-<phone|tv|box>-<armeabi-v7a|arm64-v8a>.apk`（workflow 現行命名）並帶 GitHub digest 才會提供更新；在此之前手動檢查更新只會顯示無更新，不再下載上游 APK。SELF_UPDATE 維持關閉（不自動提示）。逐檔：

- `app/src/main/java/app/tiviate/data/update/UpdateChecker.kt`（X-02）：更新源由上游 `Amitk2108/tiviate` 改本 fork `zzq12345/tiviate`；只認本 build 資產名（依 AVS2_ROUTE 定 phone/tv/box、依 SUPPORTED_ABIS 定 ABI，認不出就不提供更新，不再取第一個 .apk）；資產須帶 GitHub `digest`（sha256）且大小在 1..512MB 才算更新；下載按 stated 大小封頂（超量即中止）、串流算 SHA-256 與 digest 常量時間比對、再以 PackageManager 驗封包名與簽名證書集合與已安裝 app 完全一致，任一不符刪檔拋錯，未驗證 APK 不進安裝器。
- `app/src/main/java/app/tiviate/data/sync/HttpClients.kt`（X-03）：TLS 失敗自動降級明文收窄為唯一已知需要情形——電視/機頂盒 build、無 Authorization/Cookie、無 URL 登入、無 body 的 GET `.flv` 連結（鳳凰秀 dispatcher 型）；清單/EPG/Tvheadend 等一律保留 TLS 錯誤，不再被主動干擾握手逼成明文送登入或注入回應；降級事件日誌帶 host。
- `app/src/main/java/app/tiviate/data/PhoneLink.kt`（X-04）：改綁 Wi-Fi/乙太網 site-local 地址（複用 McpServer.localBindAddress，無家庭網路不啟動，不再 0.0.0.0 全網卡）；對端非本地網段、Host 非本地、Origin 非本地一律 403 且在比對代碼前拒絕（不燒鎖定額度，防 DNS rebinding）；隨機碼 4 位→6 位（鎖定節奏不變，約 35 猜/首小時對 1,000,000 碼）；並發上限 8（超額 503）、請求頭上限 64；address() 用實際綁定地址；手機頁代碼欄加寬容 6 位。
- `app/src/main/java/app/tiviate/data/sync/EpgSyncer.kt`（X-05）：每條指南連結下載上限 512MB（stated 長度先擋、串流計數再擋，超限刪臨時檔、舊指南保留）；指南專用 client 加 10 分鐘 callTimeout（慢速滴流不再無限佔下載槽，串流播放路徑不加）；解壓後 XML 上限 1GB（BoundedInputStream，防 gzip/xz/zip bomb）；進度百分比夾限 1.0。
- `app/src/test/java/app/tiviate/data/update/UpdateCheckerTest.kt`：改測本 build 資產挑選（他 flavor/無 digest/超大/認不出 ABI 皆無更新）、資產名與 digest 解析、更新源為本 fork。
- `app/src/test/java/app/tiviate/data/sync/UrlLoginTest.kt`：新增 tlsDowngradeAllowed 斷言（僅電視無憑證 .flv GET 可降級，清單/EPG/帶 Authorization/Cookie/URL 登入/http 皆不可）。
- `app/src/test/java/app/tiviate/data/PhoneLinkTest.kt`：既有 start 改傳 loopback 綁定、原始 socket Host 改 127.0.0.1、錯碼改 6 位；新增綁定/6 位碼/Host/Origin 拒絕與同站 Origin 放行斷言。
- `app/src/test/java/app/tiviate/data/ai/McpServerTest.kt`：PhoneLink start 改傳 loopback 綁定。
- `app/src/test/java/app/tiviate/data/sync/BoundedGuideTest.kt`：新增（BoundedInputStream 超限拋錯、EPG 上限/超時常數合理範圍）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 高優先執行審計：代理舊連接洩漏、回看緩衝重定向與無界讀取、HLS 忙迴圈、字幕舊行失敗誤暫停

檢查啟動、換台起播、AVS2/AVS3 路由、字幕三模式、EPG/清單與競態/洩漏路徑，只修真缺陷、不重做已落地（codec-first、電視私有/盒子公共庫/手機無 AVS2、MStar 永不開 MediaCodec、MPD/DRM、最高畫質、live offset、啟動自動加載、字幕三模式、即時翻譯預設關均未動）。四項真缺陷（含僅 main 的字幕項）：(1) 兩個 localhost 代理（組播轉 http、加擾剝除）換客戶端/停止時只關客戶端 socket，舊 serve 線程卡在組播 receive/上游讀取不醒，舊組播加入/服務商連接與新客戶端並存（單連接帳號雙開、每次重連漏一線程）；(2) 回看緩衝 HLS 相對分片以重定向前的 resolver 連結解析（重定向到 CDN 路徑後分片全 404、緩衝永遠填不滿），且 variant/刷新清單與分片/init 讀取無上限（串流型回應整段讀入記憶體），currentCall 發佈不在 stop 的鎖內（舊 fill 可覆蓋新台的 currentCall，stop 取消錯的 call），且恰好 2 分片的清單 initial 索引 -1 崩 fill；(3) 清單 TARGETDURATION 為 0/負數時 HLS 跟隨者零等待緊迴圈重問清單（打爆服務器/CPU），HlsAsTs open 被拒/失敗時已開的分片連接不關（呼叫者可能永不 close open 失敗的 source，佔單連接）。(4) 字幕翻譯後端是阻塞 socket，換行取消 job 停不了請求，舊行稍後失敗會把新行翻譯暫停 60 秒（Save-and-apply 後同理），CancellationException 也被當後端失敗。 已本地修改兩樹（main＋無翻譯分支，翻譯差異未帶入無翻譯樹）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/MulticastProxy.kt`：新增 ProxySession 資源登記（追蹤後關閉一律拒絕、關閉時全部一起關）；組播代理換客戶端/停止改關整個 session（客戶端 socket＋組播 socket），session 交換與 stop 同鎖，請求頭行數上限 64。
- `app/src/main/java/app/tiviate/player/TsScrambleFilter.kt`：加擾剝除代理同改 ProxySession（客戶端 socket＋上游串流一起關，換客戶端先關舊上游再開新連接），session 交換與 stop 同鎖，請求頭行數上限 64，上游回應無 body 時關閉回應不洩漏。
- `app/src/main/java/app/tiviate/player/LiveBuffer.kt`：HLS 相對分片改以重定向落點 URL 解析（首清單/variant/刷新都更新落點）；variant/刷新清單改走 2MB 上限的 playlistText；分片改 boundedBytes 按其 stated 長度限額（liveBufferSegmentLimitBytes：下限 32MB、16MB/s、stated 上限 600s）、init 上限 16MB；currentCall 在 stop 的鎖內發佈且世代不符拒絕，舊 fill 不再覆蓋新台的 call；2 分片清單 initial last 改 getOrNull 兜底不再索引 -1。
- `app/src/main/java/app/tiviate/data/record/StreamRecorder.kt`：Hls.media 的 TARGETDURATION 夾限 1–120 秒、分片 duration 夾限 0–3600 秒、HOLD-BACK 不為負，跟隨者不再零等待緊迴圈或被假大值卡死。
- `app/src/main/java/app/tiviate/player/HlsAsTsDataSource.kt`：open 開分片/探測失敗或被拒時關閉上游連接再拋出；佇列空改 ParserException 拒絕而非 NoSuchElementException。
- `app/src/test/java/app/tiviate/player/ProxySessionTest.kt`：新增（session 全關、關後追蹤拒絕、untrack 不關、重複 close 不重關）。
- `app/src/test/java/app/tiviate/player/LiveBufferTest.kt`：新增重定向清單相對分片解析與分片限額斷言。
- `app/src/test/java/app/tiviate/data/record/StreamRecorderTest.kt`：playlistParsing 補 TARGETDURATION 0/負/假大與負 duration 夾限斷言。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：翻譯失敗只在失敗行仍是畫面上那行且 epoch 未變時才暫停 60 秒（translationFailurePauses）；CancellationException 直接上拋不當失敗；clear/applySettings 遞增 epoch，舊翻譯不再回寫快取（舊後端/語言）或顯示。僅 main，無翻譯分支無此檔。
- `app/src/test/java/app/tiviate/data/ai/AiSubtitlesTest.kt`：新增 translationFailurePauses 斷言（當前行同 epoch 才暫停、舊行/已清/epoch 變不暫停）。僅 main。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 AVS 硬解要點核對：MStar AVS2 永不開 MediaCodec、機頂盒電視身份

照 AVS 硬解要點逐項核對現行代碼，只補真缺口、不重做已落地。已在碼核對（不重做）：所有設備硬解優先/原生系統硬解先行不行換 Media3 公共庫（selector 硬解排序、extension 軟解在後）、電視私有庫優先/機頂盒公共庫+晶片硬解/手機無 AVS2（三 flavor AVS2_ROUTE private/public/none、forceNativeAvs2 預設電視開盒子關、命名解碼器第二級開關預設關且 SERVER_DIED 不進）、掃描註冊解碼器不寫死 OMX.amlogic.avs2.decoder（ALL_CODECS+alias、廠商=晶片、事件日誌列名與 max 尺寸、探測優先非 secure/非 tunnel 且 4K@50/60/10bit 評分）、TS 0x42/0xD2/0xD4＋registration AVSV/CAVS/AVS2/AVS3、PMT tag 0x40 只在私有 stream_type 且全欄位驗證才信任、填充 extension 剝除、序列頭按 kind 解析（AVS2 field_coded+profile 0x22 encoding_precision、AVS3 library/reserved 位、TS/FLV 傳 kind、3840x2160/50fps/10bit）、廠商解碼器 FORMAT_HANDLED 不看能力表、maxInputSize=寬×高/2（TS/FLV）、硬解 open 失敗/黑屏凍結切 AVS+ 社區補丁軟解、AVS2/AVS3 無軟解走系統原生（davs2/uavs3d 已取消不重編、TvAvs3Soft 未安裝且永不 claim）、花屏/綠屏有幀不觸發（凍結判定看幀不動、格式不變不重發避免綠閃）、DRA 硬解優先失敗切 libdra、AV3A 硬解優先無軟解關音軌保畫面、加擾 AV3A 本地代理剝包+PMT 移除、decodersFor/decoderNames/DV/decoderInfo/tunneled/capabilities 快取。tunneling 現行規則比要點更嚴且不回退：只認固件自報 tunneled AVS 清單、MStar 永不 tunnel、主動 tunnel 只在 3840 寬 AVS 且解碼器自報可 tunnel 時（1080 以下 AVS 不主動 tunnel；香港 1080i 非 AVS 去隔行 tunnel 為既有定案不動）。MPD/DRM、最高畫質、codec-first、NativeRouteGate 冷卻均未動。真缺口兩項已修：MStar AVS2 拒軌原受路由閘門限制（request 形狀/DASH/DRM/回看/字幕/解碼模式，多畫面 tile 根本未傳閘門），閘門外仍可能開 OMX.MS.AVS2.Decoder 崩 mediaserver；電視身份原只認 UiMode/Leanback，N1/E900 類盒子不報 Leanback 時通用廠商（晶片）解碼器兜底不啟用，且身份確定後只清空探測答案、衍生快取未清。已本地修改兩樹（main＋無翻譯分支，翻譯差異未帶入）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs.kt`：installVideoRenderer 新增 tvBuild 參數（電視/機頂盒 build 即電視身份，不只靠固件 UiMode/Leanback 回報），身份由未知轉確定時清空探測答案並連帶清 decoderInfo/tunneled 衍生快取（decodersFor/capabilities 與身份無關保留）；TvAvsVideoRenderer 的 MStar AVS2 拒軌改無條件（移除路由閘門參數，supportsFormat/getDecoderInfos 任何模式/容器/tile 都不交 MediaCodec，系統播放器也接不了時軌道不支援而非崩 mediaserver；命名解碼器第二級為獨立直連播放器不受影響）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：installVideoRenderer 傳 tvBuild=FORM_FACTOR tv、移除舊閘門參數；AVS2 MIME 的 selector pool 在所有模式（不只 tunneling 查詢）濾除 MStar 元件作第二道防線（統一/alias MIME 下標籤 AVS2 由 renderer 拒軌覆蓋）。
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：tile installVideoRenderer 傳 tvBuild=tv；tile selector 對 AVS2 MIME 濾除 MStar 元件（tile 無系統播放器路線，該台 tile 無畫而非崩 mediaserver）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 最佳優化總審計：分項計時、換台 generation、緩衝競態、解碼器快取

照全部建議逐項核對現行代碼，只補真缺口、不重做已落地、不照貼有害項。已在碼核對（不重做）：codec-first（未知編碼直達 Media3、識別 AVS2/AVS3 才切原生、電視私有/盒子公共庫/手機無 AVS2、MStar 守衛）、直播 load retry 1、重連退避 0.5/1/2/4s、回退預算 3 路徑/12s、manifest .m3u8 12s callTimeout（僅 manifest）、共用 Dispatcher 64/10、真 CDN endpoint 預熱、看門狗分階段（首幀 5s 短探測/8s、已播用設定）、LiveBuffer 首分片出畫＋背景續填＋stop 取消 call＋刪檔背景、AVS 首次降損（識別即學習/3s 判定）、無音軌 HLS 學習不重啟、EPG PlaybackGate 讓路、EventLog 非同步、NativeRouteGate 冷卻/上限、播放器重用（僅 rebuild 旗標時重建）、鄰台預熱/預取取消、圖片電視/盒子 2 條背景優先線程、AVS/DRA/AV3A 探測與 capabilities 快取。不照貼：blanket callTimeout（切斷 progressive TS/FLV 長連接）、直播專用 Dispatcher（同步 execute 不受 per-host 上限管、無效）、LiveBuffer 並行直連（單連接帳號被踢）、縮短原生 prepare/render（慢固件被切走不回頭、MStar 無回頭路）、手機圖片降優先（手機 UI/體驗不動、電視盒子已背景線程）。MPD/DRM/回看/點播等待與重試、最高畫質優先、live offset、啟動自動加載 M3U+EPG、EPG 全類預載均未動。真缺口四項已修：起播只有總 tuneMs 無分項、回看緩衝完成守衛只比 URL（A→B→A 同連結舊完成可落新台）、LiveBuffer 兩次 start 競態可留舊 fill 佔單連接、decodersFor/decoderNames/DV 清單每次重查註冊表。已本地修改兩樹（main＋無翻譯分支，翻譯差異未帶入）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/StartupMetrics.kt`：新增。分項計時（request→prepare→tracks 識別→decoder 初始化→首幀／原生 prepared→rendering-start），標記只取首次、重啟次數計入、每輪調台只報一次；純計時不做播放決策。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：接 StartupMetrics（play 開始、prepare/原生接手、tracks、decoder 初始化、首幀與原生 rendering-start 寫 EventLog 一行 `Startup (Media3/native): total=… prepare=+… tracks=+… decoder=+… starts=n`，首幀同時補 tuneMs）；新增 tuneGeneration（每次 play/stop 遞增）與 bufferJob，play/stop/dropBuffer 取消舊緩衝啟動，回看緩衝完成改以 generation 判定而非 URL 相等，舊台完成不再落到換回的同連結新台。
- `app/src/main/java/app/tiviate/player/LiveBuffer.kt`：start 先在鎖內領新 generation 再清理（兩次 start 競態時後領者使先者 fill 失效，不再雙 fill 佔單連接），超時只停自己的 fill、不誤停新台緩衝；stop 改鎖內遞增＋取消；get 帶 gen 參數，開 call 前/發佈 currentCall 後/回應後三處查 generation，過期 fill 永不開新連接（原競態可留一條連接至讀超時）。
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：decodersFor 按 MIME 快取（含空結果，註冊表運行期不變），AV3A/DRA 探測不再逐 type 重查。
- `app/src/main/java/app/tiviate/player/TvHdr.kt`：decoderNames 按 video/audio 快取（設定頁每次進不再掃註冊表）；dolbyVisionDecoders 按 (policy, secure, tunneling) 快取（每次建播放器/多畫面小窗不再重查），原邏輯移 dolbyVisionDecodersUncached 不變。
- `app/src/test/java/app/tiviate/player/StartupMetricsTest.kt`：新增（首次標記、重啟計數、每輪只報一次、原生分項斷言）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 NativeRouteGate：原生靜默輪數跨換台上限＋冷卻

補真缺口：SilentBudget 每輪調台重置，A→B→A 換回黑台就再給十輪靜默重試，換台迴圈可無限敲固件播放器（單連接帳號也反覆佔連接）。新增 NativeRouteGate 以頻道計靜默輪數、跨換台不重置：上限 10 輪（同已學靜默寬鬆上限，TCL 顯示面競態仍有多輪機會），花完冷卻 60 秒——冷卻期不再排靜默輪，改換線、無候選才錯誤卡；冷卻期滿恢復新額度、不是永久封殺；出畫（原生 rendering-start 或 Media3 首幀）與手動 Try again 立即清除該頻道計數，解碼模式變更全清。直接原生嘗試不閘（用戶換台的一次嘗試照走），只閘其後靜默重調；SERVER_DIED 靜默輪照計，不再反覆進已崩 mediaserver。定案不破：先檢查編碼、電視私有/盒子公共庫/手機無 AVS2、MStar 守衛、MPD/DRM 不動。已本地修改兩樹（main＋無翻譯分支）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：新增 NativeRouteGate（每頻道靜默輪數上限 10＋冷卻 60 秒、冷卻期滿重置額度、clear/clearAll、上限 512 頻道淘汰最舊）與 NATIVE_ROUTE_COOLDOWN_MS。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：scheduleSilentNativeRetry 在 SilentBudget 之外再花 NativeRouteGate 輪數，冷卻中改 exhaustSilent（釋放後換線/錯誤卡，log 帶剩餘冷卻秒數）；原生 rendering-start、Media3 首幀、手動 Try again 清該頻道，解碼模式變更全清。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：新增 nativeRouteGateCapsRoundsThenCoolsDown（上限/冷卻/期滿恢復/清除/各頻道獨立斷言）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 起播慢新分析五點：回看緩衝首分片出畫、AVS 首次順序、無音軌學習、EPG 讓路、事件日誌非同步

照新分析五點逐項審計，只修真缺口、不照貼：(A) 真缺口——回看緩衝開啟時換台在 prepare 前等滿 2 個分片（plain TS 兩個約 2s 切片，4s 上限常先到期、白等後才直連），且超時/換台時只取消協程、socket 讀取未中斷，緩衝連接與直連短暫並存（單連接帳號風險），刪舊分片還在主線程；改首分片出畫＋背景續填（仍是唯一連接，不做先直連並行緩衝）、stop 真取消 OkHttp call、設定/刪除移 IO/背景。(B) 部分真——codec-first、學習持久化（AVS2/AVS3、rtp/udp 經代理或原始組播、電視私有/盒子公共庫/MStar 守衛）核對已在碼；真缺口是無音軌重啟排在 AVS 識別之前（AVS2 HLS 無音軌先全重啟才切原生）、box 公共庫失敗判定要等 6s 卡住看門狗、不支援軌切原生多一跳 main.post、rtsp 無播放器部件還等 1.5s 靜默延遲才進原生；原生 prepare 8s/render 3s 不縮（慢但會出畫的固件被切去 Media3 後不再回頭，MStar 更無回頭路），box 已學原生不跨重啟持久化是公共庫優先定案、不改。(C) 真缺口——無音軌 HLS 全重啟只記單一 URL，另一台介入或重啟 app 就再雙起播，真靜音台每次換台也重啟；改學習頻道（重啟找到聲音才學、跨重啟直達讀串流本身，真靜音本輪不再重啟）。音軌解碼失敗換軌/降級的既有重啟（Now News 等已驗證路徑）不動。(D) 部分真——EPG 解析本已串行背景優先、寫入背景線程，但 6 條下載在起播秒數內照常開新連接搶頻寬/連接；改新下載在調台未出畫時有界延後（最多 4s、調台窗 8s 自動失效），已在飛的不丟棄，啟動自動加載 M3U+EPG 預設開、6 線程、全類預載定案不變。(E) 真缺口——EventLog 同步 append（每行開/寫/關、過半上限整檔讀寫、持鎖）在主線程/播放回呼上；改單背景線程批次非同步寫（有界佇列、滿了丟日誌行不擋呼叫者、logcat 仍同步、text() 等佇列排空才回，報告不缺行）。MPD/DRM/回看/點播等待、最高畫質優先、AVS2/AVS3 軟解取消均不動；手機版只受通用路徑影響（無音軌學習、EventLog、EPG 讓路、回看首分片），AVS 判定縮短只限電視/機頂盒。已本地修改兩樹（main＋無翻譯分支，翻譯差異未帶入）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/LiveBuffer.kt`：起播門檻 2 分片→首分片（START_READY=1，READY=2 只作保留下限），HLS 初始只抓倒數第二個分片、不再先下載整個窗口；stop() 取消在飛 OkHttp call 真釋放單連接；start() 設定與刪舊分片移 Dispatchers.IO，clear() 刪除移背景且有 generation 守衛不刪新頻道緩衝；4s 上限保留（GOP 長的台首分片本就慢，縮短只會每台放棄回看）。
- `app/src/main/java/app/tiviate/player/TsSegmenter.kt`：新增 firstTargetUs，首段在 1s 後第一個關鍵幀切（其後維持 2s），plain TS 首畫早一個 GOP。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：onTracksChanged 改 AVS2/AVS3 識別切原生排在無音軌重啟之前；不支援 AVS 軌同步切原生（去掉 main.post 一跳）；AVS 卡住判定改 avsStuckLimitMs（電視/盒 AVS2/AVS3 3s）；rtsp 等無播放器部件連結立即進系統播放器（去 1.5s 靜默延遲，被拒才錯誤卡，閘門不變）；無音軌學習（hlsReadStreamChannels 持久、hlsSilentChannels 真靜音本輪不重啟、來源選擇與 tracks-mismatch 守衛同認學習表）；PlaybackGate 接線（play 調台開始、首幀/原生 rendering-start/stop 結束）。
- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：新增 avsStuckLimitMs 純函數（電視/盒 AVS2/AVS3 3s、AVS+/手機 6s）。
- `app/src/main/java/app/tiviate/data/Settings.kt`：AppSettings 新增 hlsReadStreamChannels（裝置本地、screenSettings 排除不重繪），DataStore `hls_read_stream_channels` 讀寫。
- `app/src/main/java/app/tiviate/player/PlayerController.kt`：接 onLearnedHlsReadStream 落盤（未載入設定時合併不覆蓋，同學習路線作法）。
- `app/src/main/java/app/tiviate/data/PlaybackGate.kt`：新增。調台未出畫窗（8s 上限）與 awaitTuningClear 有界等待，給背景下載讓路用。
- `app/src/main/java/app/tiviate/data/sync/EpgSyncer.kt`：每條指南連結下載前 awaitTuningClear(4s)，只延後未開始的新下載；在飛下載、串行背景解析、6 線程與啟動自動加載不變。
- `app/src/main/java/app/tiviate/data/EventLog.kt`：改單背景線程（最低優先）批次非同步寫入，有界佇列 2000 行、每批最多 256 行一次 append、輪替每批至多一次且大批不超上限，text() 以屏障等排空；note/problem/logcat 介面不變。
- `app/src/test/java/app/tiviate/data/PlaybackGateTest.kt`：新增調台窗有界/結束清除/等待有界斷言。
- `app/src/test/java/app/tiviate/data/EventLogTest.kt`：新增 500 行排隊後 text() 全數依序落地的斷言。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：新增 avsStuckLimitMs 斷言（電視/盒 AVS2/AVS3 3s、AVS+/手機 6s）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 直播起播增量（Qwen 要點）：雙向學習、釋放再回落、靜默上限

併入 Qwen 四要點，審計後只補缺口：首幀看門狗上一條已做（首幀 5s 短探測/8s 分階段與重緩衝分開、原生 render 3s 判定），本次不重複；釋放再回落上一條已有換線先 stop＋dropBuffer，本次補 startCurrent 換源前顯式釋放；雙向學習與靜默總上限為真缺口（原學習只記成功、已學原生靜默重試無上限）。注意：已學 AVS2 靜默由「無限」改為寬鬆上限 10 輪（TCL 顯示面競態仍有多輪機會），花完先換線、候選耗盡才錯誤卡，不再無限靜默。定案其餘不破（先檢查編碼、電視私有/盒子公共庫/手機無 AVS2、MStar 守衛、MPD/DRM 不動、預算/封頂、單連接串行不並行探測）。已本地修改兩樹、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Recovery.kt`：學習表改雙向（encode 帶出畫旗標 1/0、decodeLearnedRoutes 成功半邊＋decodeFailedRoutes 失敗半邊）；新增 RouteVerdicts（同形態＋引擎最新判定勝出、異組合互不清除）、routeScore（出畫形態 0／中性 1／死形態 2）、failureWorthLearning（帳號忙碌/拒絕存取/DRM 不學、不降優先）、SilentBudget（每輪調台靜默總上限 10 輪）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：routeVerdicts 雙向記錄（成功首幀/rendering-start；失敗記於直播卡住換線、換下一條線、alternatives 錯誤換線、gaveUp、原生回落 Media3、靜默花完；回看/點播不記），play() 依 routeScore 排序且死形態原連結降到中性/出畫 alternative 之後直達；釋放再回落補 startCurrent 換源前 liveFastFail 先 player.stop() 釋放舊連接/surface（DASH/DRM/回看/點播原樣）；靜默上限接 scheduleSilentNativeRetry 與 surface 未就緒 repost（共用 SilentBudget，調台/Try again/出畫重置），花完 exhaustSilent 先釋放原生＋Media3＋緩衝再換線、無候選才錯誤卡；已學原生靜默輪數照計。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：新增 NATIVE_LEARNED_SILENT_ROUNDS=10，nativeSilentRetryAllowed 已學改有限上限（未學 2 輪、SERVER_DIED 不重試不變）。
- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：學習表往返改雙半邊；新增雙向判定/排序/不學清單與 SilentBudget 斷言。
- `app/src/test/java/app/tiviate/player/NativeAvsPlayerTest.kt`：已學靜默改斷言上限內允許、上限到拒絕（原 99 輪仍允許）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 直播起播：換線優先、學習路線、串行短探測

照直播起播分析審計真缺口（不照貼）：既有 alternatives 只在回看卡住與錯誤時換線，直播首幀卡住只重連同一條死線、其他清單副本要等重連排程花完才 failover；學習表只有頻道→AVS 種類，沒有線路形態/引擎/是否出畫；首幀判定一律分階段 8s，沒有「有下一條線就短探測換線」。本次補齊，定案不破：先檢查編碼非 AVS2/AVS3 不調原生、電視私有優先/盒子公共庫優先/手機無 AVS2、MStar AVS2 守衛、MPD/DRM 不動（備用地址不進 DASH/DRM、換線守衛排除 DASH/DRM/回看/點播）、最高畫質優先與 live offset 不動、鄰台預熱仍只 DNS＋裸 TCP（副本預取只查資料庫、不開串流）、回退預算 12s/3 路徑（直播 alternatives 卡住換線也花預算、備用地址最多 3 條）、看門狗分階段 8s（已播重緩衝用設定值、已學習出畫組合不短探測）、重試封頂不變。單連接帳號不並行探測：換線前先停當前連接再開下一條，串行短探測＋換線，候選耗盡才錯誤卡。已本地修改兩樹（main＋無翻譯分支）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Recovery.kt`：新增 LinkForm（http/組播 rtp·udp/rtsp/其他）與 linkForm、RouteEngine（Media3 公共庫/系統播放器私有路線）、LearnedRoute（頻道→線路形態→引擎→出畫，只存出畫組合）與 encode/decodeLearnedRoutes（`form|engine|1|channelKey`）；新增 firstFrameLimitMs（未學習＋有下一條線才 5s 短探測、已學習出畫或無候選維持分階段 8s、已播/DASH/DRM/回看/點播用設定值）與 switchLineOnStall（只直播首幀未出畫＋有候選才換線）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：tick 看門狗改 firstFrameLimitMs（起播與起播後重緩衝分開）；直播首幀卡住先換 alternatives 下一條（原只回看，現直播同走且花回退預算），無 alternatives 時經 onSwitchLine 串行換下一條線（先 stop＋dropBuffer 釋放單連接、無候選則恢復同線重連排程、不彈錯誤卡）；學習路線記錄（Media3 首幀渲染 onRenderedFirstFrame、原生 rendering-start 才記，prepared/有聲無畫不記，上限 512、回看/點播不記），play() 直達已驗證形態（已學習形態的 alternative 領先、形態不同時它先播且原連結留作下一候選，DASH/DRM/回看/點播不重排），reconfigure 還原學習表；新增 nextLineAvailable/onSwitchLine/onLearnedRoutes 回呼。
- `app/src/main/java/app/tiviate/player/PlayerController.kt`：playOwn 把服務商備用地址（最多 3 條、非 DASH/DRM）作串行 alternatives 隨台下發並標 tried 防 failover 重複；調台/retry/手選來源時背景預取下一條線（同清單副本/其他清單副本，只查資料庫不開串流），nextLineAvailable 同步廉價判定、switchLine 依備用地址→預取副本串行切換並再預取下一候選（副本上限不變）；學習路線落盤（未載入設定時合併不覆蓋）；resetChain/stop 清預取。
- `app/src/main/java/app/tiviate/data/Settings.kt`：AppSettings 新增 learnedRoutes（裝置本地、screenSettings 排除不重繪），DataStore `learned_routes` 讀寫。
- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：新增 LearnedRouteTest（形態分類、學習表往返/未出畫丟棄/壞資料丟棄、短探測只未學習＋有候選、換線守衛排除已播/DASH/DRM/回看/點播/無候選）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 加載慢 P0/P1：超時/重試疊加封頂、回退總預算、真 CDN 預熱

用戶貼外部分析（超時與重試層層疊加、單一 OkHttpClient 搶槽、回看緩衝白等、預熱沒命中真 CDN 等），要求照修。審計後只修真缺口、不照貼：blanket callTimeout 不做——progressive TS/FLV 直播是一條長連接 call，12-15s callTimeout 會把正常播放中的畫面切斷，改只給 HLS manifest 本身 12s 上限（滴流 manifest 不觸發 read 不活動超時）；直播專用 Dispatcher 不做——Media3/LiveBuffer/多畫面串流載入是同步 execute，OkHttp Dispatcher 的 per-host 上限只管 async 呼叫，拆了沒有效果，改放寬共用客戶端 async 上限（清單/EPG 同 host 排隊才是真問題）；LiveBuffer 先直連出畫＋背景並行緩衝不做——回看緩衝本就是對服務商的唯一連接，並行直連是第二條連接，單連接帳號會被踢，只縮短等待並避開未寫完的最後分片；AVS2 已學頻道無限靜默重試不封頂——那是 TCL 顯示面競態的定案行為（換台不彈錯誤卡），未學頻道本已有輪數上限；最高畫質優先（forceHighestSupportedBitrate）與 live offset 維持定案不動，快啟低碼率開關未加（需實機 A/B）。DASH/DRM/回看/點播所有等待與重試維持原樣。已本地修改兩樹（main＋無翻譯分支）、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Recovery.kt`：RetryPolicy 預設退避 1/2/4/8/16s→0.5/1/2/4s（帳號忙碌長排程不變）；新增 stuckLimitMs（首次直播起播卡住判定上限 8s、已播/DASH/DRM/回看/點播用設定值）與 TuneFallbackBudget（一輪換台格式/連結串行回退最多 3 條路徑且只在起播 12s 內）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：直播快速失敗路徑 LoadErrorHandlingPolicy 重試 2→1（HLS 兩路徑＋全音軌＋預設工廠；回看/點播 HLS 維持 2、DASH/DRM 預設不動）；串流客戶端加 manifest 12s call 上限攔截器（僅 liveFastFail）並記錄重定向最終落點 host:port（finalStreamEndpoint）；tick 看門狗改分階段（首次起播 ≤8s，log 顯示實際上限）；handleError 的格式/連結回退（https→http、stated-mpd→HLS、容器→HLS、HLS→FLV、plain UA、FLV→HLS、alternatives、換形）全走 fallbackBudget，play/retryNow 重置，解碼/音軌/DRM 恢復不花預算。
- `app/src/main/java/app/tiviate/data/sync/HttpClients.kt`：共用客戶端 Dispatcher maxRequests 64/maxRequestsPerHost 10（原預設 64/5，async 清單/EPG 同 host 不再排在 5 條後）；新增 manifestCallTimeout 攔截器（.m3u8/.m3u 路徑 12s call 上限，其餘不動）。
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：小窗非 DASH/DRM 客戶端加 manifest 12s 上限；小窗來源工廠與 HLS 工廠 LoadErrorHandlingPolicy 重試改 1（DASH/DRM 小窗維持預設）。
- `app/src/main/java/app/tiviate/player/LiveBuffer.kt`：回看緩衝起播等待上限 10s→4s（超時退回直連）；HLS 首次取分片避開可能未寫完的最後一個分片（取其前 READY 個，下一輪輪詢完整取回）。
- `app/src/main/java/app/tiviate/ui/player/PlayerViewModel.kt`：鄰台預熱 endpoints 加入當前頻道重定向實際落點（真 CDN host:port），不只清單原始 dispatcher host；仍只 DNS＋裸 TCP、不開串流連接。
- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：backoff 斷言同步 0.5/1/2/4s；新增 TuneBudgetTest（回退 3 路徑/12s 上限、stuckLimitMs 分階段）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 全部加載慢全面優化：起播超時疊加、換台全表掃描、多畫面預設緩衝、點播排隊

用戶回報加載轉圈十多圈，要求啟動、清單、EPG、圖片、換台、點播全面查。審計結論（只修真缺陷）：主播放器 LoadControl 本已激進（預設 Medium 起播 800ms／重啟 1500ms、Small 500/1000ms），轉圈主因不在門檻而在等待疊加——直播串流共用共用 HTTP 客戶端（連接 8s＋讀 20s），再疊 Media3 預設 3 次載入重試、20s 卡住看門狗與引擎重連退避，死台/卡台一輪可轉一分鐘以上；換台每次 CH+/− 都向資料庫要整個分類全部頻道 id（大清單十萬行全掃，鄰台預熱再掃兩次），調台還沒開始就先等查詢；多畫面小窗沒設 LoadControl，吃 Media3 預設（起播 2.5s、卡住重啟 5s、緩衝往 50s 下載），四窗互相搶頻寬；啟動更新的點播庫（電影/劇集）排在 EPG 下載＋解析之後才開始，大指南要等幾分鐘；直播回看（LiveBuffer）開 HLS 時從清單最舊分片逐個下載整個窗口，既搶頻寬又讓畫面落後直播一個窗口，起不來還要等 20s 才退回直連。查過未改：live offset（未設 targetLiveOffset，HLS 預設約 3 個分片；改小只增卡頓不減轉圈）、ABR 初始碼率（電視版 forceHighestSupportedBitrate 為用戶定案「最高畫質優先」，不動）、HLS 分片/chunkless preparation（預設開、第二試關，維持）、AVS2 先檢查編碼（未知直達 Media3、識別 AVS2/AVS3 才切原生，維持）、MPD/DRM（本次所有超時/重試改動都以非 DASH、無 DRM 為閘，MPD/DRM/回看/點播維持原等待與預設重試）、啟動即時自動加載 M3U+EPG 與 EPG 6 線程下載/串行解析/寫入管線（用戶定案，維持）、圖片 TV 2 線程背景解碼與 logo 預取延遲（低端盒防遙控卡，維持；只放寬同 host 並發上限）、換台 120ms 合併與頻道面板預覽停留 600ms（定案手感，維持）、清單/EPG/點播分頁與批次寫入（已分頁/分批，維持）。已本地修改兩樹、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：直播（非 DASH、無 DRM、非回看、非點播）串流客戶端連接超時 8s→5s、讀超時（無數據間隔，有數據流動不受影響）20s→10s；同閘門下 HLS（兩條路徑）、全音軌 progressive 與 DefaultMediaSourceFactory 的 LoadErrorHandlingPolicy 重試 3→2 次（引擎重連/換格式/換連結本就是下一步，第三次靜默重試只多一輪讀超時轉圈）；DASH/DRM/回看/點播維持共用客戶端 8s/20s 與 Media3 預設重試，不動。
- `app/src/main/java/app/tiviate/data/ChannelRepository.kt`：orderedIds 加快取（最多 4 個分類），以 Room InvalidationTracker 版本失效（channel/favorite/custom_group_member/group_pref/playlist 寫入失效；history 只在 Recent/AllRecent/最多觀看排序時計入，每分鐘觀看歷史寫入不沖快取）；換台/鄰台預熱/位置查詢不再每次全掃分類 id。favoriteAt/channelAt 改走同序 id 快取＋byId，不再把整個分類頻道行載入記憶體（順序與原 list() 完全相同，不折疊）。
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：小窗播放器加 LoadControl（min 5s/max 15s/起播 500ms/重啟 1000ms/target 16MB，原 Media3 預設約 min/max 50s/起播 2500ms/重啟 5000ms）；小窗直播客戶端同主播放器快速失敗（連接 5s/讀 10s），DASH/DRM 小窗維持共用等待。
- `app/src/main/java/app/tiviate/data/PlaylistRepository.kt`：scheduledUpdate 中點播庫改為清單重載後立即背景啟動（syncLibraryLater，與 EPG 並行），不再 await 在 EPG 階段之後；無 scope（測試）維持原串行位置。
- `app/src/main/java/app/tiviate/player/LiveBuffer.kt`：HLS 回看只取清單最後 READY（2）個分片起播、不再下載整個窗口積壓，回看深度隨新分片向前累積；起播等待上限 20s→10s，超時退回直連不再多轉 10s。
- `app/src/main/java/app/tiviate/data/sync/EpgSyncer.kt`：指南下載客戶端連接超時 8s→5s（死指南 host 不再多占 6 個下載槽之一 3s）；讀超時維持 20s（面板生成大指南首字節慢）。
- `app/src/main/java/app/tiviate/data/sync/PlaylistSyncer.kt`：清單慢客戶端連接超時 15s→8s（與共用客戶端一致）；讀超時維持 90s（面板建大清單慢）。
- `app/src/main/java/app/tiviate/ui/images/Images.kt`：圖片專用 dispatcher 並發上限 maxRequests 64→32、maxRequestsPerHost 5→10，同 host 海報/logo 網格不再排在前 5 張後面（TV 實際並發仍受 2 條背景抓取線程限制，手機受益）；連接 3s/讀 8s 不變。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：BufferPreset 斷言同步現行數值（Small 起播/重啟 750/2000→500/1000、Medium 1500/3000→800/1500；程式數值此前已調、測試未跟上，本次只改測試）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 盒子版裝後無法運行＋直播誤判：box manifest、連結副檔名優先於 manifest_type

用戶回報機頂盒版安裝後無法運行、盒子版直播不行、YouTube 解析出的 m3u8 轉圈很久/直播播不了（截圖 Manifest Malformed：XmlPullParserException unterminated entity ref；另一張 HTTP 404）、鳳凰秀 FLV 出現 Manifest Malformed/404。靜態審計結論：box flavor 啟動路徑（TiviateApp/TiviateActivity/AppIcons）、applicationId（`app.xivimate.custom.box`）、FileProvider authority（`${applicationId}.files`）、圖標資源、ABI splits、native so（CMake＋workflow jniLibs）、固定簽名與 tv 版同構，無 flavor 專屬閃退點；真缺陷是 box 沒有自己的 manifest 來源集（`app/src/` 只有 tv/phone），tv 版的 sensorLandscape 宣告沒帶到 box。直播誤判根因：播放器選容器時清單 stated 的 `manifest_type` 蓋過連結本身的副檔名——YouTube live 的 .m3u8 若清單帶 `manifest_type=mpd` 就被送 DASH 解析器，死在 Manifest Malformed 永遠到不了 HLS；.flv 連結被 stated 成 hls/mpd 同理到不了 FLV extractor；無副檔名 resolver stated mpd 但實際回 HLS/FLV 時，舊路徑只會 plain DASH 重試一次（就是截圖那個 unterminated entity ref）再進重連迴圈。404 來源：簽名 manifest（googlevideo 的 expire/signature 在路徑裡）失敗後被 otherFormat 把 .m3u8 換成 .ts，這種連結沒有 .ts 分身，換形只製造一個 404 蓋掉真拒絕原因（過期 403）。修後：連結自帶容器（.m3u8/.mpd/.flv/查詢 type=flv）優先、清單 stated 只補無副檔名連結、重試 forced 最高；.mpd 連結照舊 DASH、MPD/DRM 已驗證路徑不動；stated-mpd 的無副檔名連結回非 MPD 時改 HLS 一次、再 malformed 走既有 FLV 重試；stated/連結 FLV 回非 FLV 時改 HLS 一次（鳳凰秀既有 UA 去 ExoPlayerLib 重試仍排在前面、https→http 與首幀歸零不動）；簽名/googlevideo 連結不再換形。box 普通直播台本就直達 Media3（公共庫優先、AVS2 識別才兜底原生，學習表只在開關開時還原、box 預設關），本次未改該路徑。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證；workflow 校驗需重新上傳覆蓋後再 Run。逐檔：

- `app/src/box/AndroidManifest.xml`：新增（與 tv 版相同，TiviateActivity sensorLandscape），box flavor 不再缺 manifest 來源集。
- `app/src/main/java/app/tiviate/player/Recovery.kt`：StreamType 新增 resolveMime（forced＞連結副檔名＞manifest_type），isDash 改走 resolveMime；StreamFallback.otherFormat 對 googlevideo/expire/signature 簽名連結回 null 不換形。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：MediaItem mime 改 resolveMime；bufferable 改用 isDash 判定；handleError 新增兩條有界回退——stated-mpd 無副檔名連結 Manifest Malformed 改 HLS 一次（.mpd/DRM 不進此分支、plain 
### 啟動閃退防護
- `Settings.kt`：DataStore 損壞自動重置、讀取失敗回預設、遷移失敗不崩。
- `TiviateDatabase.kt`：Room 身份/遷移不符時重建而非閃退循環。
DASH 重試不變）、FLV 連結 container-unsupported 改 HLS 一次（排在 plain-agent 重試之後、triedFlv 花掉防回彈）。
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：多畫面 mime 同改 resolveMime，不再 manifest_type 蓋副檔名。
- `app/src/test/java/app/tiviate/player/RecoveryTest.kt`：新增 resolveMime/isDash 優先序斷言（.m3u8＋stated mpd 為 HLS、.mpd＋stated hls 為 DASH、無副檔名取 stated、forced 最高）與 otherFormat 簽名連結不換形斷言。
- workflow（不在 repo 推送清單）：`~/workspace/user/files/build-tiviate.yml` 與 `build-tiviate-no-translation.yml` 新增 Verify APK identity and ABI 步驟，逐 APK 用 aapt 校驗 applicationId 對 flavor、有 launchable-activity、且含檔名 ABI 的 lib/ 目錄，錯 ABI/錯包名在 Actions 就失敗、不再產出裝上打不開的 APK；需用戶重新上傳覆蓋 `.github/workflows/build-tiviatev4.yml`（無翻譯分支對應 workflow）後再 Run。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 僅譯文仍顯示原文譯文：封死殘留路徑

用戶選「僅譯文」屏幕仍顯示一句原文一句譯文。徹底查殘留路徑，封死四處：翻譯未啟用/後端不可用時顯示判定兜底回辨識原文（僅譯文改空白、永不回原文）；頻道自帶字幕層只在 update 隱藏且翻譯判定為假時不隱藏（改第一幀就隱藏，僅譯文＋翻譯/辨識任一開就隱藏）；多畫面小窗 PlayerView 字幕層從未隱藏（翻譯/辨識開時隱藏）；後端回傳夾帶原文在譯文上方（剝除回聲原文，譯文行只剩譯文）。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：subtitleDisplayLines 翻譯未啟用/後端不可用時，僅譯文回空白不再兜底辨識原文（僅原文/雙語維持）；新增 stripEchoedOriginal 剝除後端夾帶的原文（整段或逐行回聲），快取與顯示都走清洗後譯文。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：新增 hideChannelSubtitles（翻譯中/即時辨識中，或僅譯文＋翻譯/辨識任一開），頻道字幕層在 PlayerView 建立第一幀與 update 都隱藏，不再與譯文並排顯示原文。
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：多畫面小窗 PlayerView 字幕層在翻譯/辨識開時建立與 update 都隱藏，不在主譯文旁再畫頻道原文。
- `app/src/test/java/app/tiviate/data/ai/AiSubtitlesTest.kt`：僅譯文未啟用翻譯改斷言空白、雙語維持辨識原文；新增 stripEchoedOriginal 夾帶原文剝除斷言。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 先檢查編碼：非 AVS2/AVS3 不調原生解碼，m3u8/MPD 直達 Media3

用戶回報 Xivimate 播 m3u8 要轉 4-8 圈才出圖、MPD 轉 4 圈，建議先檢查是不是 AVS2，不是 AVS2/AVS3 就不需要調原生解碼。根因：此前每次換台都先把連結交系統播放器（私有庫）通用探測，失敗/無畫判定後才換 Media3，普通 H.264/HEVC m3u8 也要白等這一輪。修後：未知編碼一律直達 Media3 公共庫起播（MPD 本來就不走原生，維持原路徑不變），Media3 解封識別編碼後只有 AVS2/AVS3 才切系統播放器原生解碼（電視私有優先；機頂盒維持公共庫優先、不支援才兜底；MStar AVS2 HAL 崩潰守衛不變）；已學會的 AVS2/AVS3 頻道換台仍直達原生、不重跑解封；「Try again」未知編碼也不再探測。AVS2/AVS3 本身也快速出圖：解封一識別就立即學習並持久化（AVS3 以 avs3: 前綴存、AVS2 沿用原存法），不必等出畫，下次換台與重開 app 都直達原生；識別後同回調立即切換、不再多跳一幀 main.post。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：nativeLiveFirst 新增 kind 參數，只認已識別的 AVS2/AVS3（未知/AVS+/非 AVS 一律 false）；新增 encodeLearnedNative/decodeLearnedNative（AVS3 學習持久化、AVS2 存法相容舊版）；檔頭與函數註解同步「先檢查編碼、非 AVS 不探測」。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：play() 移除未知頻道通用原生探測分支（只剩已學 AVS2/AVS3 直達原生、其餘 startCurrent 直達 Media3）；onTracksChanged 解封識別後 AVS2/AVS3 都可切原生（新增 avsNativeFirst：AVS2 沿用既有規則、AVS3 只在電視私有路線＋開關開時切、機頂盒/手機維持原兜底），識別即學習持久化並同回調立即切換；學習還原/持久化改走 encode/decodeLearnedNative；retryNow 移除未知編碼原生探測。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：everyLiveZapNativeFirst 改為 onlyIdentifiedAvs2Avs3NativeFirst，覆蓋 AVS2/AVS3 為真、未知編碼（含 m3u8）與 AVS+ 為假、其餘閘門不變；新增 learnedAvs2Avs3SurviveRestart（AVS2/AVS3 學習存取往返、AVS+ 不學習）。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 即時翻譯加自定義收費大模型：API 地址／模型／key

免費後端不能用時可切自定義大模型。翻譯後端新增「自定義大模型（收費）」，選了就在即時翻譯菜單裡直接填 API 地址、模型、key（OpenAI 兼容接口，如 OpenAI/DeepSeek/OpenRouter/Ollama 中轉），與 AI 助手那邊的服務設定互相獨立；一鍵檢測與保存並應用照常真執行。key 只存本機、不進備份/同步。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/ai/FreeTranslation.kt`：TranslationBackend 新增 CUSTOM「Custom AI model (paid)」，免費端點入口對 CUSTOM 與 AI 一樣拒絕（不走免費接口）。
- `app/src/main/java/app/tiviate/data/Settings.kt`：新增 aiCustomTranslationAddress/Model/Key 三欄與持久化鍵 ai_custom_translation_address/model/key；key 列入 deviceOnly，不進備份/同步。
- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：後端選 CUSTOM 時用自定義地址/模型/key 建 OpenAiChat 翻譯（地址或模型未填直接報錯、一鍵檢測看得到），不依賴 AI 助手服務是否開啟。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：即時翻譯選自定義大模型後顯示 API 地址（hint https://api.openai.com/v1）、模型（hint gpt-4o-mini）、key（密碼欄）三個輸入行，改了即存。
- `app/src/main/java/app/tiviate/data/ai/McpTools.kt`：SECRET_SETTING_KEYS 補 ai_custom_translation_key，備份/同步快照剝除。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：翻譯後端說明補自定義收費大模型。
- `app/src/main/assets/i18n/zh.json`：新增自定義大模型/API 地址/說明簡體譯文。
- `app/src/main/assets/i18n/zh-Hant.json`：新增自定義大模型/API 地址/說明繁體譯文。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 即時翻譯三種顯示模式修復：僅譯文不先閃原文、雙語原文上譯文下

用戶選「僅保留譯文」卻先顯示一句原文、再顯示一句譯文。根因兩處：翻譯未回來時先把原文塞進譯文行等譯文回來再換；即時辨識 partial 也會頂進譯文行。修後三種模式嚴格分開：僅原文（即時 partial 照常即時顯示、頻道字幕顯示原文行，不顯示譯文）；僅譯文（只顯示真譯文，翻譯進行中/失敗/冷卻時該行空白，原文與 partial 永不先閃）；雙語（上面原文、下面譯文，原文是譯文所屬的 final 段落、不拿下一段 partial 配上一句譯文，譯文與原文相同不重複畫兩行）。翻譯未啟用/無後端時即時辨識原文照常顯示（無譯文可顯示，不受模式影響）。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/data/ai/SubtitleTranslator.kt`：譯文行（text）只放真譯文——新行翻譯進行中、後端失敗、失敗冷卻、AI 回空白/工具回覆時一律留空，不再拿原文頂替；原文獨立放在 original 行；新增純判定 subtitleDisplayLines 與 SubtitleDisplayLines（original 上、translation 下），三種模式與即時 partial/頻道字幕/未啟用翻譯的顯示選擇集中一處。
- `app/src/main/java/app/tiviate/ui/player/VideoSurface.kt`：移除舊的 line/source/main 拼湊（partial 頂譯文行、雙語拿 partial 配譯文），改用 subtitleDisplayLines 決定兩行；繪製順序維持原文行在上（較小較灰）、譯文行在下。
- `app/src/main/java/app/tiviate/data/ai/FreeTranslation.kt`：註解同步失敗行為（譯文行留空，原文只在僅原文/雙語模式顯示）。
- `app/src/test/java/app/tiviate/data/ai/AiSubtitlesTest.kt`：新增 subtitleDisplayModesShowOnlyTheirLines，覆蓋僅譯文進行中空白/譯文落地/partial 不顯示、僅原文 partial 即時、雙語原文上譯文下且不配下一段 partial、首段前 partial、譯文同原文不重複、頻道字幕三模式、未啟用翻譯顯示辨識原文。
- `CHANGELOG.md`：本條逐檔說明。

### 2026-12-27 三種建置：Xivimate手機／Xivimate電視／Xivimate機頂盒

用戶要求改三種並分開命名、包名共存：手機端不需要 AVS2；電視端先調固件私有庫、用系統播放器原生解碼播 AVS2；機頂盒端先調 Media3 公共庫、用晶片原生硬解播 AVS2。新增 box flavor（界面與電視版相同，FORM_FACTOR 維持 tv，只差 AVS2 路線與預設），三種 app 名稱 Xivimate手機／Xivimate電視／Xivimate機頂盒，包名 `app.xivimate.custom.phone`／`.tv`／`.box` 可互相共存（機頂盒版是全新 app，清單/設定不自動帶過）。產出 6 個 APK：`xivimate-phone-armeabi-v7a.apk`、`xivimate-phone-arm64-v8a.apk`、`xivimate-tv-armeabi-v7a.apk`、`xivimate-tv-arm64-v8a.apk`、`xivimate-box-armeabi-v7a.apk`（N1/E900V22C）、`xivimate-box-arm64-v8a.apk`。已本地修改、未推送、未編譯（本機無 JDK）、未實機驗證；workflow 需重新上傳覆蓋 `.github/workflows/build-tiviatev4.yml` 後再 Run。逐檔：

- `app/build.gradle.kts`：新增 box flavor（包名後綴 `.box`、versionNameSuffix `-box`、FORM_FACTOR=tv 沿用電視界面/預設）；三 flavor 新增 BuildConfig `AVS2_ROUTE`（phone=`none`、tv=`private`、box=`public`）與 app 名稱 resValue（Xivimate手機／Xivimate電視／Xivimate機頂盒，Play 建置保留 TVphile）；KSP 串行清單補 box 各 variant 任務。
- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：新增 Avs2Route（NONE/PRIVATE_FIRST/PUBLIC_FIRST）、avs2Route 解析與 avs2SystemPlayerFirst 純判定（手機永不系統播放器優先；電視開關預設開私有優先；機頂盒開關預設關公共庫優先，MStar HAL 崩潰守衛在兩種 AVS2 建置都仍先走系統播放器，機頂盒手動開開關可改私有優先）。
- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：avs2NativeFirst 改走 avs2SystemPlayerFirst（機頂盒 demux 識別 AVS2 不再切系統播放器，先由 Media3＋晶片硬解播，不支援/失敗才走既有 nativeFallback 靜默兜底；電視維持私有優先）；渲染器安裝傳 avs2Supported（手機 false）；nativeFallback 手機 AVS2 直接回 false 不兜底。
- `app/src/main/java/app/tiviate/player/TvAvs.kt`：installVideoRenderer/TvAvsVideoRenderer 新增 avs2Supported，手機版 AVS2 軌道 supportsFormat 直接 FORMAT_UNSUPPORTED_SUBTYPE 不宣告（AVS+/AVS3 不受影響）。
- `app/src/main/java/app/tiviate/ui/player/MultiViewScreen.kt`：多畫面渲染器安裝同步傳 avs2Supported。
- `app/src/main/java/app/tiviate/data/Settings.kt`：forceNativeAvs2 預設與讀取 fallback 改只在 AVS2_ROUTE=private（電視）為開，機頂盒/手機預設關；defaults_version 5 遷移（一次性打開）只套電視版，機頂盒新裝不被打開。
- `app/src/main/java/app/tiviate/ui/settings/SettingsScreen.kt`：「換台優先系統播放器」說明依路線顯示（機頂盒版寫預設關、公共庫先行；電視版原文不變）。
- `app/src/main/java/app/tiviate/data/ai/SettingsCatalogue.kt`：該開關說明同步三種建置差異。
- `app/src/main/assets/i18n/zh.json`：新增機頂盒版開關說明簡體譯文。
- `app/src/main/assets/i18n/zh-Hant.json`：新增機頂盒版開關說明繁體譯文。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：預設斷言改 AVS2_ROUTE=private；新增 threeBuildAvs2Routes 三種路線判定測試。
- `app/src/test/java/app/tiviate/data/SettingsTest.kt`：AVS2 預設/遷移測試改以 AVS2_ROUTE=private 為準（機頂盒/手機不被遷移打開）。
- `README.md`：下載表改三種×32/64 共 6 個 APK（名稱/包名/AVS2 路線/N1 改用 box 32 位），workflow 說明改 build-tiviatev4 三 flavor。
- `CHANGELOG.md`：本條逐檔說明。
- workflow（不在 repo 推送清單）：`~/workspace/user/files/build-tiviate.yml` 名稱改 phone/tv/box，Kotlin 快速閘門加 compileBoxReleaseKotlin，建置加 assembleBoxRelease，產出加 `xivimate-box-armeabi-v7a.apk`／`xivimate-box-arm64-v8a.apk`；需用戶重新上傳覆蓋 `.github/workflows/build-tiviatev4.yml` 後再 Run。

### 2026-12-27 起播優化：少轉圈、快速失敗換路徑

用戶回報播放要轉很多圈才出節目。根因：每台先走原生通用探測，失敗還要繞加擾剝除重試＋全新播放器重試＋8 秒 prepare／3 秒無畫判定才換 Media3，且 Media3 已學會的台換台又重跑原生判定。已本地修改、未推送、未編譯、未實機驗證。逐檔：

- `app/src/main/java/app/tiviate/player/Media3Engine.kt`：已學 Media3 的台（media3AfterNativeKeys）換台直達 Media3 不再重跑原生探測（Try again 清記憶仍可原生領先）；加擾剝除重試只給 AVS2（通用台跳過，少一整輪原生嘗試）；通用探測傳 fastFail 給原生播放器。
- `app/src/main/java/app/tiviate/player/TvNativePlayer.kt`：start 新增 fastFail，通用探測 prepare 判定 8→4 秒、無畫判定 3→2 秒（已學原生/AVS2 維持原耐心）。
- `app/src/main/java/app/tiviate/player/TvAvs2NativeRoute.kt`：nativeNoPictureRetryLimit 通用探測＋Media3 等待時回 0，不做全新播放器重試直接換庫。
- `app/src/main/java/app/tiviate/data/Settings.kt`：緩衝預設起播/重啟門檻降低（Small 750/2000→500/1000ms、Medium 1500/3000→800/1500ms），min/max 不變。
- `app/src/main/java/app/tiviate/ui/player/PlayerViewModel.kt`：鄰台預熱改等出畫（最多約 6 秒輪詢）後立即 DNS＋裸 TCP 預連，原固定 1.5 秒檢查多半還在緩衝就放棄、從未預熱。
- `app/src/test/java/app/tiviate/player/NativeAvs2RouteTest.kt`：通用探測重試上限 0 斷言。
- `CHANGELOG.md`：本條逐檔說明。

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
