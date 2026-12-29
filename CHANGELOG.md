# Nhật ký thay đổi — Yue Browser

## `v1.2.8`

Bản vá khẩn sửa triệt để lỗi **tải xuống sai `Content-Type` / sai đuôi tệp** (`.apkm` → `.zip`, `.apk` → `.bin`, ảnh/video **Xiaohongshu**) — vẫn giữ dung lượng **`7.00 MB`** (trần `8.00 MB`), **100% đồng bộ EN/VI (`1649` cặp chuỗi)** và chuẩn **an toàn với app ngân hàng VN / VNeID & Play Protect** *(`0` `addJavascriptInterface`, `android:allowBackup="false"`, OTA SHA-256 cert pinning)*.

- **Giữ đúng đuôi gói `.apkm` / `.xapk` / `.apks` / `.apk` (`YueFileType`, `DownloadCoordinator`, `DownloadHeaders`):**
  - Bổ sung nhận diện MIME/đuôi cho `.apkm`, `.xapk`, `.apks`, `.apkb`, `.apkx`, `.aab`, `.jar`, `.xpi`, `.crx`, `.cbz`, `.cbr`, `.odt/.ods/.odp`, `.kmz`, `.yth`, `.yuebak` và mở rộng lọc MIME rác (`binary/octet-stream`, `application/download`, `application/force-download`, `application/x-download`, `application/unknown`).
  - Tách bộ chọn tên tệp thuần Kotlin trước khi rơi về `URLUtil.guessFileName` (tránh Android tự đổi `.apk` → `.bin` khi server trả `application/octet-stream` hoặc `.apkm` → `.zip` khi trả `application/zip`); hỗ trợ `filename*=utf-8'lang'...` và `response-content-disposition` trên URL ký số S3/GitHub/R2.
  - Khóa `sanitizeFileName()` giữ nguyên đuôi tệp khi tên dài quá `140` ký tự (thường gặp trên APKMirror).
- **Chặn probe hạ cấp tên & bổ sung đọc Central Directory của ZIP trên Android 11+ (`DirectStore`, `YueDownloadService`, `YueBrowserActivity`, `YueDownloadsFileProvider`, `YueDownloadsActivity`):**
  - Bổ sung `YueFileType.shouldReplaceName()` và `resolveMime()` để HEAD/GET probe không ghi đè tên chuẩn (`.apk`/`.apkm`) thành `.bin`/`.zip`, đồng thời luôn gắn đúng MIME trước khi tạo bản ghi `MediaStore.Downloads` và khi bấm mở bản `.apk` cũ.
  - Kích hoạt `YueFileType.fixNameForFile()` cho cả **`DirectStore`** (Android 11+); thêm **`sniffZipSubtype()`** chỉ đọc Central Directory (0 giải nén) để tự nâng `download.bin` → `.apk` / `.apkm` / `.xapk` / `.apks` / `.docx` / `.xlsx` / `.pptx` / `.epub` / `.jar` và cập nhật nguyên tử `DISPLAY_NAME` + `MIME_TYPE` khi `IS_PENDING = 0`.
- **Sửa lỗi nhận diện tệp Xiaohongshu (`YueFileType`, `XhsExtractor`, `YueBrowserActivity`):**
  - Sửa `ftyp()` không còn nhận nhầm video H.265 `hev1` của Xiaohongshu là ảnh `image/heic` (tách riêng `HEIC_BRANDS`, giữ `hev1`/`hvc1` là `video/mp4`).
  - Bỏ gán cứng `.jpg`/`image/jpeg` ở `XhsExtractor` và nhấn giữ lưu ảnh (`!nd_..._webp` / `avif` / `png`), đồng thời vẫn đối chiếu magic byte thật sau khi tải xong.

## `v1.2.7`

Đợt nâng cấp lớn toàn diện về **bảo mật, tải xuống / HLS / DASH / YouTube, trình phát video Yue Pro Player, hiệu năng bộ nhớ & trải nghiệm trình duyệt** cùng **`Yue EQ v1.3.0`** và **kỹ năng dữ liệu VN trực tiếp (`vn_live_data`)** cho A Yue — nâng trần dung lượng lên `8.00 MB` nhưng APK thực tế vẫn chỉ **`7.00 MB`**, giữ nguyên chuẩn **100% an toàn với app ngân hàng VN / VNeID & Play Protect** *(`0` `addJavascriptInterface`, `android:allowBackup="false"`, OTA SHA-256 cert pinning)* và **100% đồng bộ EN/VI (`1649` cặp chuỗi)**.

- **Sửa lỗi người dùng & Popup đăng nhập OAuth (`YueBrowserActivity`, `TabManager`):**
  - Sửa lỗi nút `<button>` **`Đăng nhập bằng Google`** (Grab Express, Shopee, Canva, ChatGPT...) bị chặn im lặng trong `onCreateWindow` khi bật Shields — tạo tab thăm dò ẩn `probePopupOnlyAuthHost` (`2.5s`), tự mở popup ngay khi nhảy tới OAuth/đăng nhập (`accounts.google.*`, `/o/oauth2/`, `/gsi/`, Apple/Microsoft/Facebook/Zalo/Telegram OAuth, `/signin/`), tự đóng nếu là quảng cáo, và hỏi người dùng 1 lần cho popup lạ khác.
- **Sửa lỗi người dùng & Trình phát video (`YueVideoGestureOverlay`, `bg_play_bridge.js`, `YueCinemaActivity`):**
  - Bọc `JSONObject.quote` cho `SET_QUALITY`/`SET_AUDIO_TRACK`, bổ sung fallback đọc `qualities` & `audioTrack` từ `getPlayerResponse()`/`ytInitialPlayerResponse`, thêm `updateMeta(meta)` cập nhật nóng khi mở sheet, áp `YueTheme.tintSwitch()` cho mọi công tắc, đổi nút chỉnh tốc độ sang vector `YueIcons.MINUS`/`PLUS` và badge double-tap sang `REWIND_10`/`FORWARD_10`.
  - **Sửa dứt điểm lỗi vuốt tua video nhảy ngược về đầu** (gồm cả `vkvideo.ru` và các trang video tùy biến/iframe): bỏ spam `onSeekToSeconds()` mỗi `200ms` khi đang kéo, chỉ hiển thị HUD đích và luôn gửi **lệnh tua tương đối `SEEK_BY`** đúng 1 lần khi thả tay (`ACTION_UP`).
  - Bổ sung kiểm tra `seekEl.ownerDocument === document` chống tua kép trên `iframe` cùng nguồn, quét `<video>` xuyên Shadow DOM & subframe, kẹp giới hạn `duration - 0.3s`.
  - Tắt giữ-2× trên YouTube `/shorts/`, reset tốc độ khi đổi SPA, chỉ giả lập `visible` khi tab thực sự có media đang phát; thêm storyboard preview cho YouTube và nút **Fit / Fill / Stretch**.
- **Bảo mật & Ổn định lõi (`YuePasswordsActivity`, `YuePasswordVault`, `YueBrowserActivity`, `YueOtaUpdater`, `ShieldsManager`):**
  - Fail-closed khi xác thực khóa màn hình lỗi/null; giới hạn đọc nhập vault `6 MB`; bổ sung tùy chọn **`BiometricPrompt` `CryptoObject` (`v3:`)** trên API 28+ (tương thích ngược `v1:`/`v2:`).
  - Ghim cặp `(host -> leafCertSha256)` trong `onReceivedSslError`; bật **Safe Browsing** mặc định (kèm công tắc tắt trong Quyền riêng tư); cảnh báo `http://` ở `onReceivedHttpAuthRequest` và banner **`YueInsecureField`** cho ô mật khẩu/thẻ không mã hóa.
  - Siết prefix URL cho OTA; xóa cookie đầy đủ cờ `HttpOnly`/`SameSite=None`/`__Host-`/domain cha; Clear-on-Exit có cờ dirty flag + `WebView.clearCache(true)` an toàn; `YueIncognitoActivity` thêm `excludeFromRecents="true"`; sửa `TabManager` `!isMediaProtected()`, `YueTabSwitcherView` `/ cols`, `YueTtsController` `YueGeminiTts.stop`, Chromium UA động & throttle observer trong `shields_bootstrap.js`.
- **Tải xuống, HLS/DASH/MPD & Media Sniffer (`YueDownloadService`, `m3u8.rs`, `hls/mod.rs`, `YouTubeExtractor`, `YueYtSolver`, `FacebookExtractor`):**
  - **Rust `m3u8.rs` & `hls/mod.rs`:** nâng `MAX_SEGMENTS = 20_000`, hỗ trợ `#EXT-X-MAP BYTERANGE`, nhãn dọc theo `min(w, h)`, `strip_ts_disguise()`, lọc Dolby (`ac-3`/`ec-3`), chọn đúng `audio_url` khi tải audio-only, từ chối HTTP `200` trên `Range:`.
  - **`YueYtSolver` (Unlicense `yt-dlp/ejs`):** giải `sig` và `n` cho YouTube trong WebView ẩn qua `WebViewCompat.addWebMessageListener` (0 legacy JS bridge), cache `.pre` theo phiên bản player; bổ sung `TVHTML5` + `SAPISIDHASH` qua `YueNetBypass.open`.
  - Ghi thẳng **`MediaStore.Downloads`** qua `YueDownloadTarget` + `StatFs` pre-check, tự tải tiếp **5 phút** qua đổi Wi-Fi↔4G (`YueNetRetry` + `handBack` trên 403/429/503), nhận diện magic-byte (`YueFileType`), tải **DASH `.mpd`** (`YueDash`) và **inline `blob:` `#EXTM3U`**, mux interleave theo timestamp có trần `3_900 MB` và nút Hủy trực tiếp trên thông báo.
  - **`YueMediaProbe` & `YueMetaMedia`:** quét `nowPlaying` đa nền tảng, probe song song bỏ link chết/trùng master, xếp đúng video đang phát lên đầu; nâng cấp `FacebookExtractor` (IG/Threads, `efg=`, script tới `3.2 MB`); thêm tự chọn chất lượng **YouTube HD** (`YueYoutubeHd`).
- **Tiện ích trình duyệt, Bộ nhớ & AI:**
  - **`YuePageBottomFit` + chế độ thanh "Ẩn hẳn" (`YueBarsHandle` kèm tùy chọn tay nắm bên trái)**, **`YueToolbarSwipeController`** vuốt ngang đổi tab 1:1 & kéo dọc mở dải tab live **`YueLiveTabStripOverlay`** (chọn nhanh hoặc kéo sâu để đóng tab), **`YueUndoBar`** hoàn tác đóng tab 5s, **`YueTabThumbStore`** + tìm kiếm tab bỏ dấu + nhãn "Ngủ".
  - **`YueMemoryGuard`** điều chỉnh số tab sống theo RAM (`2 / 3 / 4–6`), ngủ tab rỗi 30 phút, `onTrimMemory`; **`YueCacheJanitor`** dọn thông minh mỗi 12h; **`YueOfflinePages`** (thư viện `.mht` path-jail); **`YueBlockCheck`** DNS precheck chủ động; **`YueJumpGuard`** chặn nhảy app/site ngoài ý muốn.
  - **`YueTranslator`** 12 ngôn ngữ (thêm `zh-TW`/`id`), 2 endpoint (`gtx` → `clients5`), quét shadow root + iframe cùng nguồn; **`YueMediaKeepAlive`** grace 90s; **`YueReaderActivity`** tải ảnh thật & đọc trực tiếp; **`YueReadingPositions`** & **`YueContinueWatching`**; **`YueCrashLog`**; **`YueUpdateJob`** nền 12h; **Clear Data** lọc theo mốc thời gian.
  - **Menu `YueSheets` & A Yue:** header SiteCardMenu gọn + gợi ý ngữ cảnh động (`YueSiteCardHints`) + **sắp xếp / ẩn hiện công cụ**; **`YueAnswerCheck`** trích dẫn `[n]` từ `groundingMetadata` & đánh dấu số liệu chưa kiểm chứng (kèm cảnh báo khi câu hỏi dữ liệu sống không có nguồn), nút **Kiểm chứng lại**, múi giờ VN mặc định; `YueGoogleTtsUtils` chuẩn hóa viết tắt VN + cắt im lặng MP3; `YueGeminiTts.buildWavTimeline()`.
  - **Tinh chỉnh sau nghiệm thu máy thật (`Honor BSN_AN00`):** khử trùng lặp mục âm thanh `M4A`/độ phân giải trong Media Sniffer (`MediaSnifferRegistry`, `YueMediaProbe`, `YueMediaSnifferSheet`), rút gọn nhãn nút `"Mở ngoài"` và chip `"Đã lưu"`, đưa nhãn `"Ngủ"` thành huy hiệu riêng trong `YueTabSwitcherView` (không bị cắt bởi tên tab dài), thêm fallback JVM `fallbackInspectHlsMasterJvm` cho HLS master playlist (đã kiểm chứng tải **`1920×1080`, `487 MB`, `10m34s`**), nhãn `"Video DASH (ghép thành .mp4)"` cho `.mpd` (chặn `probeRemoteMetaQuick` ghi đè), chống tab nền chiếm `MediaSession` (`activeTabId()`), và bổ sung fallback `window.__INITIAL_STATE__.video.playUrlInfo` đúng chuẩn của `m.bilibili.com`.
  - **Yue Silk Motion & tối ưu toàn bộ thao tác vuốt (`YueMotion`, `YueToolbarSwipeController`, `YueLiveTabStripOverlay`, `YueSmoothFling`, `YueTabSwitcherView`, `YueSheets`, `YueBarsHandle`, `YueCinemaActivity`):** bổ sung bộ đường cong riêng **`SILK_GLIDE`**, **`SOFT_SPRING`**, hàm **`rubberBand()`** đàn hồi ở biên và **`tabTransition()`** trượt chuyển tab bằng GPU layer liền mạch (không cắt giật). Gỡ `createSwipeToolbarRow()` trùng lặp, né dải tab Vivaldi, đổi kéo dải live tab sang bước **`52dp/tab`** (ngưỡng đóng **`112dp`**), cache `pullToRefreshCache`, tôn trọng `systemGestureInsets` & hủy khóa mép khi 2 ngón/cuộn dọc, làm dịu `YueSmoothFling` (`BOOST = 0.14f`), thêm `VelocityTracker` + `ACTION_POINTER_DOWN` cho vuốt đóng tab & menu 2 trang, không nuốt vuốt đóng sheet trên dải Tiện ích, khóa trục `1.5×` & trừ `slop` ở `YueCinemaActivity`, và chừa đáy 22% cho seekbar HTML5.
  - **Yue Pro Player UI chuyên nghiệp (`YueVideoGestureOverlay`, `YuePlayerScrubber`, `YuePlayerEdgeHud`, `YuePlayerOptionsSheet`, `YuePlayerModels`, `YueFullscreenEqDrawer`, `bg_play_bridge.js`):** giữ nguyên lõi `<video>` của WebView (`0 KB` ExoPlayer), ẩn an toàn UI gốc hay lỗi trên YouTube Mobile/Desktop, Bilibili, VKVideo, Video.js, Plyr, JW Player, ArtPlayer, DPlayer và HTML5 `<video controls>`.
    - **Bố cục 3 tầng thuận 2 ngón cái:** thanh trên thả nổi thoáng mắt (`[←]` · tiêu đề/kênh/độ phân giải · đồng hồ/pin kiểu MX · `[PiP]` · `[Tải]`); cụm giữa `[⏮] [↶10] [▶/❚❚ + buffer spinner] [10↷] [⏭]`; thanh dưới 2 hàng cân đối gồm `YuePlayerScrubber` (`48dp` hit zone, nở `3→6dp`, buffer thật, vạch chương, đoạn lặp A–B, heatmap, tua mịn `0.25×`) giữa `00:50` / `05:12` *(chạm để đổi thời gian còn lại)* và hàng nút trái **`[Khóa] [Xoay] [Tắt tiếng]`** — phải **`[1.0x] [CC] [Sliders] [⤡ Thoát Fullscreen]`**. Pill mở khóa đặt đúng góc dưới-trái.
    - **Kính khói đen sâu (`YuePlayerPalette`) + `Options Sheet` 2 tầng gọn mắt:** dùng nền `#0E131A` pha `8%` màu nhấn + `accentOnDark()` chống rửa đục trên theme Sáng (đồng bộ cả `YueFullscreenEqDrawer` và `YuePlayerEdgeHud`). Màn chính gọn 1 khung với lưới 2×4 nút nhanh và hàng giá trị 1 chạm; toàn bộ trang con bỏ dải chip cuộn ngang (Chất lượng dạng radio dọc, Tốc độ `−/+/slider` + lưới 3×3, Phụ đề `Switch` + radio + thanh 4 ô, Tỷ lệ & Hẹn giờ lưới 2×3, A–B hộp tóm tắt + 2 nút cân đối, Chương có chấm & pill thời gian, Màn hình kèm thẻ Stats 2×2).
    - **Mở khóa phát & tải YouTube 2K / 4K / 5K / 8K + mặc định cao nhất tự hạ dần (`YouTubeExtractor`, `YueYoutubeHd`, `bg_play_bridge.js`, `YueMediaSnifferSheet`):** nâng trần tải `selectAdaptiveStreams` từ `1080p` lên **`4320p` (8K)** (ưu tiên H.264 đến `1080p`, nhận `av01` AV1 trên Android 10+ và `hev1`/`hvc1` để ghép MP4 chuẩn); đổi mặc định `YueYoutubeHd` sang **`Cao nhất (2K/4K/8K, tự hạ nếu chậm)`** tự hạ từng nấc khi đệm `>= 3.2s` hoặc lỗi (nhường quyền khi chọn tay `markManual()`); chuyển toàn bộ cụm **Tối ưu YouTube** sang đúng mục **Cài đặt → Phát nền**.
    - **Đổi luồng âm thanh / Lồng tiếng AI YouTube (`bg_play_bridge.js`, `YuePlayerModels`, `BackgroundMediaController`, `YuePlayerOptionsSheet`):** tự đọc `getAvailableAudioTracks()` / `getAudioTrack()` (fallback `<video>.audioTracks`), nhận diện nhãn `Gốc` / `AI lồng tiếng`, chuyển trực tiếp qua `setAudioTrack()` (`SET_AUDIO_TRACK`); dòng menu chỉ tự hiện khi video có từ `2` luồng trở lên.
    - **Phụ đề YouTube gọn & căn giữa tự động:** thu tỷ lệ `11.5 / 13.5 / 16.5 / 20px`, nền mờ dịu, căn giữa đáy (`bottom: 94px`, `max-width: 78vw`), nhớ tùy chọn cỡ chữ/nền; sửa `fsWasPortrait` để thoát fullscreen trả đúng chiều dọc khi hệ thống tắt tự xoay.
    - **Inline Capsule dọc rút gọn còn 8 nút thiết yếu** (`[▶/❚❚] [1x] [Mute] [PiP] [EQ] [Tải] [⤢] [×]`) có đồng bộ trực tiếp trạng thái phát/tắt tiếng/tốc độ.
  - **Tăng tốc tải YouTube & Bộ tối ưu YouTube + Nhạc Quán (`GoogleVideoChunker`, `YueDownloadService`, `YueYoutubeTweaks`, `ExternalAppLauncher`, `YueSheets`):**
    - **Tải đa luồng toàn cầu cho mọi CDN có chữ ký (`GoogleVideoChunker`, `DownloadHeaders`, `YueDownloadService`):** YouTube đọc thẳng `clen=` từ `*.googlevideo.com/videoplayback` và cắt mảnh **`8 MB`** bằng `&range=start-end` (`4–6` luồng song song, đệm `128 KB`); **Facebook, Instagram, Threads, Bilibili, TikTok, Douyin, Xiaohongshu, S3, CloudFront, R2** mở 1 `GET` duy nhất kèm `Range: bytes=0-1048575` (**0 `HEAD` probe, 0 byte thừa**) rồi tự nâng cấp phần còn lại sang `runMultiSegmentDownload` (`206` tổng `>= 2 MB`) hoặc đọc tiếp nguyên luồng (`200`), vẫn giữ 1 luồng cho web trung gian 1 lần (`snaptik`, `dlpanda`, `savefrom`...).
    - **Sửa lỗi đen video khi đổi tỷ lệ khung hình (`bg_play_bridge.js`):** lưu đủ `14` thuộc tính inline (`FIT_PROPS`), dùng `position: fixed` + tính pixel theo `window.innerWidth × window.innerHeight` (chống sập `height: 0` trên `m.youtube.com`), tự tính lại khi xoay màn hình và khôi phục trọn vẹn khi chọn `Vừa khung` / thoát fullscreen.
    - **Tối ưu YouTube ngay trong Cài đặt → Phát nền (0 ext cần cài, hỗ trợ cả SPA `onSpaUrlChanged`):** mặc định bật *Tự bỏ qua tạm dừng "Tiếp tục xem?"* và *Ẩn banner "Mở ứng dụng"*; tùy chọn opt-in **Luôn ưu tiên âm thanh gốc** *(tự tắt lồng tiếng AI)*, **Nhớ tốc độ phát mặc định**, **Mở Shorts dạng video thường**, **Ẩn bình luận**, **Ẩn đề xuất & feed trang chủ**, *Ẩn kệ Shorts*, *SponsorBlock* (ẩn danh SHA-256 4 ký tự đầu) và *Return YouTube Dislike* (mặc định tắt, gửi ID video ra ngoài).
    - **Đưa nút “Mở bằng Nhạc Quán” ra chỗ dễ thấy:** hiện ngay khi mở YouTube (và máy đã cài `vn.io.nhacquan`) ở **Cài đặt phát fullscreen**, **Menu chính**, **bảng Chia sẻ/Xuất** và **bảng Ổ khóa**.
- **Ngoài APK (0 byte bloat):**
  - **`Yue EQ v1.3.0` (`extensions/yue-eq.user.js`):** thêm **GEQ 5/10/13/21 băng tần**, **Parametric EQ 4 băng**, **3-band Multiband Compressor (MBC)**, **Dry Mix (0–100%)**, **Cân bằng L/R**, và **Nhập/Xuất JSON (`.yueeq.json` / `.xeq.json`)**.
  - **A Yue Skill `vn_live_data` (`ai-skills.json` rev 10):** tra cứu trực tiếp giá vàng SJC/DOJI/PNJ, xăng dầu Petrolimex, tỷ giá ER-API, chứng khoán VNDirect và crypto Binance.

## `v1.2.6`

Nâng cấp toàn diện **Sao lưu & Khôi phục v2 (`.yuebak` mã hóa)**, bổ sung **giọng lồng tiếng miền Nam phim HK/Trung (`tvb_south`)**, **chia sẻ API key Gemini từ A Yue cho Yue Voice (`v1.5.0`)**, và nâng lõi TTS lên **Gemini 3.8** (đã kiểm chứng live) — vẫn giữ chuẩn **100% an toàn với app ngân hàng VN / VNeID & Play Protect** *(không thêm quyền nguy hiểm, giữ `android:allowBackup="false"`, `0` `addJavascriptInterface`)* và gọn dưới trần **`7.00 MB`**.

- **Sao lưu & Khôi phục v2 + tệp mã hóa `.yuebak` (`YueBackupManager`, `YueCookieBackup`, `YueBackupDialogs`, `ai_core/mod.rs`):**
  - Định dạng mới `yue_backup_v2` (vẫn khôi phục tương thích ngược `yue_backup_v1`), chạy nền I/O kèm thanh tiến độ và xem trước thời điểm sao lưu (`exportedMs`).
  - Khắc phục triệt để việc sao lưu/khôi phục **Cài đặt trình duyệt** (áp dụng nóng ngay sau khi restore, đồng bộ `YueThemeEngine`, `YueNetBypass`, `YueDnsVpnService`, lọc bỏ khóa cục bộ thiết bị; chỉ mang `KEY_ISP_BYPASS_HOSTS` khi chọn kèm Lịch sử).
  - Bổ sung đầy đủ: **Lịch sử duyệt web** (giữ `visited_ms`, tăng trần lên `500`, có nút xuất riêng `.json`), **thư mục & thứ tự Dấu trang** (kèm xuất/nhập HTML nền), **toàn bộ 26 thiết lập A Yue AI** (`custom_models`, `daily_brief`, `audio_route`), **bộ nhớ / kỹ năng (cả `ai_removed_skills` & trạng thái bật/tắt) / nhắc việc (bỏ qua nhắc 1 lần quá hạn, tự dời lịch lặp, giữ trạng thái tạm dừng) / theo dõi trang / lịch sử chat AI / tab đang mở (tùy chọn)**.
  - Bổ sung **container mã hóa `YUEB1` bằng Rust** (`PBKDF2-HMAC-SHA256` 210.000 vòng + `ChaCha20-Poly1305`, AAD chống sửa đổi, giới hạn nén gzip `32 MB`) để sao lưu tùy chọn **API key A Yue** (tự mã hóa lại theo thiết bị đích) và **Cookie WebView** (snapshot SQLite `wal_checkpoint`, kiểm tra header + trần `8 MB`, hoán đổi an toàn trước khi khởi tạo WebView khi mở lại ứng dụng). Tệp JSON thường luôn từ chối trường nhạy cảm giả mạo.
- **Lõi Gemini 3.8 TTS & giọng miền Nam HK/Trung (`YueGeminiTts`, `YueAiVoiceEngine`, `YueAiKeyStore`, `YueAiSettingsPage`):**
  - Gộp toàn bộ gọi REST / xoay key / `AudioTrack` vào `YueGeminiTts` dùng chung giữa **A Yue** và **Yue Voice** (bỏ hoàn toàn model cũ `gemini-2.5-flash-preview-tts` bị gán cứng).
  - Tự dò danh sách model TTS sống từ `GET /v1beta/models` (cache 24h) và ưu tiên dòng **Gemini 3.8**:
    - **Yue Voice** & phong cách diễn cảm (`tvb_south`, `storyteller`, `tich_phong`, `custom`): ưu tiên **`gemini-3.8-flash-tts`** → `gemini-3.8-flash-lite-tts`.
    - **A Yue** phong cách nhanh (`natural`, `cheerful`, `brisk`): ưu tiên **`gemini-3.8-flash-lite-tts`** → `gemini-3.8-flash-tts`.
  - Cập nhật **schema Gemini 3.8** (chỉ dẫn diễn xuất tách sang `speechMetadata.style`, `parts[0].text` giữ nguyên văn) và thêm bộ **bóc chunk `RIFF/WAVE` (`fmt ` + `data`)** loại bỏ header `44B` cùng **`~7.7 KB` metadata cuối file** (hết tiếng nổ đầu & rè cuối câu), vẫn tương thích ngược `audio/L16` thô.
  - Thêm phong cách **Miền Nam lồng tiếng HK/Trung (`tvb_south`)** kèm chỉ dẫn ngữ điệu, lấy hơi, Hán Việt; nâng trần custom prompt từ `160` lên **`2000` ký tự**.
  - **Tiết kiệm quota Gemini TTS (giảm 4×–6× lượt gọi):** gộp đoạn đọc lên **`1200–1250` ký tự/request** (cả A Yue lẫn Yue Voice `v1.5.1`, trần `1800` ký tự/request, tự fallback về từng đoạn khi đổi sang Edge/giọng máy), bổ sung **cache PCM RAM LRU** (`4` mục / `<= 10 MB` cho pause/replay 0 request), và **cooldown `429` `60s` theo từng model** (giới hạn tối đa `2` model mỗi lượt).
- **Yue Voice `v1.5.1` dùng chung API key A Yue & khóa bảo mật (`YueUserscriptEngine`, `extensions/yue-voice-reader.user.js`):**
  - Nếu A Yue đã nhập API key Gemini, **Yue Voice** dùng thẳng không cần nhập lại; **raw API key tuyệt đối không bao giờ lọt vào WebView JS**.
  - Khóa cứng quyền gọi `engine: "gemini"` và `GM_tts.getAiStatus()` chỉ cho script **Yue Voice chính chủ** dựa trên `sourceUrl` bất biến từ kho `doccosau/Yue-Browser` (chặn script bên thứ 3 giả mạo `@author`/`@namespace`/`@updateURL`).
- **Ổn định hóa bắt link & tải video Facebook (`FacebookExtractor`, `bg_play_bridge.js`):**
  - Thêm `FacebookExtractor` riêng (chạy thích ứng `300ms / 1.2s / 2.8s` và dừng ngay khi bắt được video), ưu tiên đúng `video_id` / `/reel/<id>` đang xem thay vì video feed bên cạnh.
  - Quét Relay/Comet `<script>` tới `1.6 MB` và phản hồi **`/api/graphql/`** / `/video/playback/` khi lướt Feed/Reels SPA; bổ sung `progressive_url`, `hd_src` / `sd_src` / `*_no_ratelimit`, giải mã đầy đủ escape JSON/XML.
  - Bóc **`dash_manifest` / `dash_manifest_xml_string`** ghép video H.264 độ phân giải cao nhất với âm thanh AAC qua `recordDash` (không mất tiếng); bổ sung fallback tách `bytestart`/`byteend` riêng cho `fbcdn.net` và lệnh `RESET_SNIFF_CACHE` khi đổi trang SPA.
- **Đồng bộ YueBridge `v4` với Tịch Phong Nhạc Quán `v2.5.0`:**
  - Vá fallback mở Full Player (`vn.io.nhacquan.action.OPEN_PLAYER`), mở cờ `soundcloud_unrepost`/`soundcloud_unfollow`, thêm `supportsCapability()` báo nâng cấp khi gặp Nhạc Quán cũ.
  - Hỗ trợ `kind` filter Morphe cho `chieu_am_search`, tải video Chiếu Âm vào Tàng Ảnh Các (`download_video`), bật/tắt lời song ngữ (`bilingual_lyrics`), biến tấu âm thanh (`SLOW_REVERB`/`BRIGHT_FAST`/`ORIGINAL`), mở các màn mới (`shorts`, `settings/skins`, `settings/hwa`, `settings/tpus`, `settings/widgets`, `settings/sessions`, `member`).
  - Mở rộng bộ lệnh 0-token (`YueNhacQuanCommand`) và cập nhật tri thức hệ sinh thái `v2.5.0` (`YueAiEcosystemKnowledge`, `ai-manifest.json`).
- **Tích hợp Nhạc Quán (`vn.io.nhacquan`):**
  - Cập nhật package ID sang `vn.io.nhacquan` và bổ sung nút **Mở bằng Nhạc Quán** trong menu chia sẻ/trang khi mở link YouTube / `music.youtube.com` (nếu đã cài).
- **Tinh chỉnh theme Kính mờ (`Frosted Glass` / `honor-liquid-glass` `v1.0.5`) theo chất Tịch Phong Sương Vân:**
  - Giữ nguyên tên/ID & bảng màu Sáng/Tối gốc; thêm `HonorLiquidGlassCompat.styleFor(skin)` để mọi bề mặt (toolbar, dock tab switcher, nút nổi A Yue, sheet) đi đúng nhánh kính sương mờ `FROST` (bỏ AGSL lens/noise và không còn gọi cứng `LIQUID`).
  - Nâng độ mờ `RenderEffect` về đúng chuẩn **`26dp` FULL / `16dp` BALANCED**, hạ bão hòa nền `1.35f → 1.12f`, cân lại alpha live toolbar `0.45 / 0.48` và bổ sung viền sáng mảnh `hairlineEdge` cho thanh toolbar dính cạnh; chuyển `FLAG_BLUR_BEHIND` / `setBackgroundBlurRadius` sang đơn vị `dp` (`26dp`, trần `96px`) cho Sheet, Dialog, Cài đặt và A Yue để xuyên rõ trang web mờ sống phía sau (khi duyệt `WebView`, thanh dính giữ sương tĩnh `0.68 / 0.76` đảm bảo 120Hz).
  - Thêm `YueThemeEngine.loadBlurredThemeWallpaper()` + `blurBitmapFast()` (`<=180px`, ~1ms) và `FrostedCardBackdropDrawable` để **tất cả thẻ trên NTP** (thanh tìm kiếm, **thẻ Lối tắt**, **chip Yêu thích**, thẻ bảo vệ) đều có nền mờ thật + sương chéo `0.62` Dark / `0.72` Light. Đồng bộ `frostMistButtonDrawable()` trên menu/quick strip/omnibox/A Yue composer và gói `themes/honor-liquid-glass.yth` lên `1.0.5` (`toolbarAlpha: 196`, `blurRadius: 26`, `pillRadiusDp: 26`).
- **Kiểm thử & song ngữ:**
  - Đồng bộ 100% EN/VI (`1474` keys, 0 emoji/symbol), **`6.80 MB`** (đạt 10/10 cổng `verify_yue_apk.py`), Kotlin unit test `136 passed / 0 failed / 3 skipped`, Rust unit test `59 passed / 0 failed` (`YueBackupManagerTest`, `YueNhacQuanBridgeV4Test`, `FacebookExtractorTest`, `YueGeminiTts`, `YueSkillsAgentsTest`).

---

## `v1.2.5`

Nâng cấp lõi **vượt chặn nhà mạng toàn cục (`net_bypass.rs`)** cho mọi trang bị đầu độc DNS và chặn SNI DPI có ghép gói TCP (điển hình `rou.video` và các trang Cloudflare/CDN tương tự), bổ sung quản lý từng trang trong Cài đặt và gợi ý 1 chạm bật lại trên trang lỗi — vẫn giữ chuẩn **100% an toàn với app ngân hàng VN / VNeID & Play Protect** *(không VPN toàn máy, không thêm quyền mới, không giải mã HTTPS)* và gọn dưới trần **`7.00 MB`**.

- **Lõi vượt chặn DPI/SNI nhanh & ổn định hơn (`rust/yue-core/src/net_bypass.rs`):**
  - Đổi thứ tự mặc định sang **`[Split::Records, Split::Segments]`**: vượt ngay các ISP ghép gói TCP trong **`~0.1–0.5s`** thay vì treo `14–21s` ở `Split::Segments` (máy chủ cũ trả TLS alert `0x15` vẫn tự rơi về `Split::Segments` và nhớ theo host).
  - Đổi vòng lặp `greet()` sang thử từng IP × cả 2 kiểu cắt, bỏ qua ngay IP không kết nối được, giảm timeout kết nối/phản hồi xuống `4s/4s`.
  - Cho `diagnose()` kiểm tra tối đa **2 IP thật** và dùng timeout `1.8s` riêng cho bước phụ phân biệt `DNS` vs `NAME` (`WRONG_DNS_TIMEOUT`), giúp chẩn đoán nhanh gấp đôi.
- **Quản lý danh sách trang bị chặn (`YueNetBypass`, `YueSettingsActivity`):**
  - Thêm mục **Thêm trang bị chặn** trong **Cài đặt → Quyền riêng tư** (chuẩn hóa URL/tên miền qua `normalizeManualHost`, chặn IP nội bộ/`localhost`).
  - Cho phép **xóa lẻ từng trang** trực tiếp từ danh sách (kèm nút **Quên tất cả** có xác nhận), hiển thị cả khi đang tạm tắt switch.
- **Gợi ý bật lại 1 chạm trên trang lỗi (`YueBrowserActivity`):**
  - Khi người dùng từng tắt *Mở trang bị nhà mạng chặn* (`STATE_OFF`) và gặp lỗi tải trên trang công khai `http(s)://`, hiện dòng gợi ý ngay dưới thông báo lỗi để 1 chạm bật lại và tải lại trang.
- **Kiểm thử & song ngữ:**
  - Đồng bộ thêm 6 key EN/VI (0 emoji/symbol), bổ sung unit test cho `split_order`, `normalizeManualHost` và kiểm chứng live `rou.video`, `medium.com`, `www.bbc.com`, `example.com`.

---

## `v1.2.4`

Nâng cấp **Lên lịch tác vụ tự động kiểu ChatGPT (Scheduled Tasks)**, bổ sung nhà cung cấp **`FreeAI (Free Auto)`**, mở rộng **engine kỹ năng 0-API-key** và các tối ưu tốc độ / bộ nhớ — vẫn giữ chuẩn **100% an toàn với app ngân hàng VN / VNeID & Play Protect** *(không Accessibility, không NotificationListener, không SYSTEM_ALERT_WINDOW, không mic chạy nền, không foreground service cho lịch chạy)* và gọn **`6.74 MB`** (trần `7.00 MB`).

- **Lên lịch tác vụ tự động kiểu ChatGPT (`YueScheduledTaskJob`, `YueReminders`, `YueAgentScheduling`, `YueAiChatActivity`, `YueAiSettingsPage`):**
  - Chuyển thực thi tác vụ AI sang `JobScheduler` (`BIND_JOB_SERVICE`), loại bỏ lỗi bị Android / MagicOS hủy giữa chừng sau ~10s `goAsync()`.
  - Sửa lỗi ép tác vụ 1 lần thành lặp hàng ngày: `""` / `"once"` giữ nguyên một lần và tự đánh dấu `done = 1` sau khi chạy; `"daily"` / `"weekly"` / `"monthly"` mới gắn `ai_*`.
  - Lưu **toàn bộ kết quả** vào một phiên chat thật (`YueAiRepository`), ghi metadata (`paused`, `lastRunMs`, `lastSessionId`, `lastPreview`) trong SharedPreferences (giữ nguyên `DB_VERSION = 15`); bấm thông báo mở thẳng đúng phiên báo cáo qua `EXTRA_SESSION_ID`.
  - Thêm giao diện quản lý đầy đủ trong **Cài đặt A Yue → Nhắc việc & Lịch tự động**: nút **Tạo lịch tự động** (prompt + giờ `HH:mm` + chu kỳ), hiển thị trạng thái tạm dừng / lần chạy gần nhất và menu thao tác (**Mở kết quả gần nhất**, **Chạy ngay**, **Tạm dừng / Tiếp tục**, **Xóa**).
  - Nâng trần `MAX_AI_ROUTINES = 6`, `MAX_AI_RUNS_PER_DAY = 12`; tự fallback sang engine offline / tìm web 0-key nếu chưa nhập API key.
  - Hỗ trợ hiểu câu nói tự nhiên (*"mỗi sáng 7h tóm tắt giá vàng"*, *"lên lịch..."*).
- **Engine kỹ năng 0-API-key (`YueOfflineSkillEngine`, `YueAiActionCardView`):**
  - Tự chạy trước LLM (0 token, tức thì) cho lịch âm / đổi ngày, xem ngày tốt theo mục đích & năm sinh, tứ trụ / tử vi, nhắc việc, theo dõi trang web, tìm bookmark/lịch sử/tab và thời tiết cơ bản.
  - Khi chưa nhập API key: tự trả lời playbook hướng dẫn từ kỹ năng đã ký P-256, hỗ trợ **tìm kiếm web trực tiếp 0-key** (`YueAgentTools.webSearch`) và thẻ nâng cấp về trang Cài đặt AI.
- **Bổ sung `FreeAI (Free Auto)` & tối ưu tốc độ (`YueAiConfig`, `YueAiRouter`, `YueAiModelCatalog`, `YueAiClient`, `YueAiLatencyStats`, `ai-manifest.json`):**
  - Thêm provider `FreeAI` (`https://www.freeai.com/api/v1`) vào pool miễn phí tự failover, lọc chỉ model `:free` / `free=true` và tự gửi `reasoning_effort` (`low` / `medium` / `high`) cho model suy luận.
  - Thêm bảng **Thống kê tốc độ thực tế** (TTFT trung bình, tổng thời gian trung bình, số lượt, nút đặt lại) lưu cục bộ 40 lượt gần nhất trong **Cài đặt A Yue → Dịch vụ AI**.
  - Đã deploy live `yue-hub-worker` (`e514ca9c-ffc3-47da-b317-257d043e4252`) với cấu hình `freeai` trong `/ai-manifest.json`.
- **Bộ nhớ & kiểm thử:**
  - Wire `YueApp.onTrimMemory` để giải phóng cache favicon / theme khi app xuống nền (`UI_HIDDEN` / `BACKGROUND`).
  - Bổ sung unit test cho `YueOfflineSkillEngine`, Scheduled Tasks (1 lần vs lặp lại, tạm dừng/tiếp tục), `FreeAI` (`reasoning_effort`, lọc model free) và `YueAiLatencyStats.summarize`; cách ly test dữ liệu `YueReminders`.
  - Đồng bộ song ngữ EN/VI (`1426` keys, 0 emoji/symbol).

---

## `v1.2.3`

Nâng cấp toàn diện **A Yue** theo chuẩn **100% an toàn với app ngân hàng VN / VNeID & Google Play Protect** *(không Accessibility, không NotificationListener, không SYSTEM_ALERT_WINDOW, không mic chạy nền 24/7, không widget thừa)* — vẫn gọn **`6.72 MB`** (trần `7.00 MB`).

- **Gọi nhanh & Tích hợp hệ thống sạch (`YueAssistTileService`, `YueVoiceInteractionSessionService`, `YueAiSettingsPage`, `AndroidManifest`):**
  - Thêm **Quick Settings Tile "Gọi A Yue"** 1 chạm từ thanh thông báo.
  - Thêm tùy chọn **"Khi gọi A Yue"**: *Nghe lệnh ngay (nhanh nhất)* / *Nghe kèm nội dung màn hình* / *Dịch màn hình ngay*; thêm hướng dẫn 1 chạm mở cài đặt tối ưu pin cho máy Honor/OEM.
  - Thêm **Share Sheet (`ACTION_SEND`)** nhãn *"Hỏi A Yue"* cho cả văn bản/liên kết lẫn ảnh `content://` (giải mã an toàn ≤ 1600px, giới hạn 12 MB); riêng liên kết trần có thêm nút **"Mở liên kết trong Yue"**.
  - Thêm **App Shortcut "Lịch âm"** và **Deep Link `yue://ai`, `yue://lunar`, `yue://open?url=`, `yue://dl?url=`** (chỉ chấp nhận `http://`/`https://`).
- **Tự động hóa 0-token & Ngôn ngữ tự nhiên (`YueLocalActionRouter`, `YueAgentMacros`, `YueBackupManager`):**
  - Bổ sung lệnh trực tiếp: **bật/tắt đèn pin**, **âm lượng** (tăng/giảm/tắt/mở tiếng/đặt `%` theo đa phương tiện/chuông/báo thức), **xem báo thức/hẹn giờ**, **media keys hệ thống** (tách biệt với Nhạc Quán) và câu **dừng vòng lặp giọng nói** lịch sự (*"cảm ơn nhé"*, *"thôi"*, *"dừng nghe"*).
  - Thêm **Parser giờ tiếng Việt tự nhiên**: hỗ trợ `6 rưỡi sáng mai`, `7 giờ kém 15 tối`, `chiều 3h15`, `nửa tiếng nữa`, `1 tiếng rưỡi`, `2 tiếng nữa`.
  - Thêm **Macro 0-token** (sẵn 3 mẫu: `đi ngủ`, `làm việc`, `tiết kiệm pin`), tạo/xem/chạy/xóa bằng giọng nói hoặc trong **Cài đặt A Yue → Macro (0 token)**; tự đồng bộ vào **Sao lưu mã hóa** (`custom_macros`).
  - Thêm **chip gợi ý thông minh theo ngữ cảnh trang** (0 token, offline): tự phân biệt `FOREIGN`, `SHOPPING`, `VIDEO`, `ARTICLE`, `GENERAL`.
- **Cầu nối Honor YOYO ký số P-256 (`YueDeviceAssistants`, `cloudflare-worker`):**
  - Mở rộng kho lệnh Việt → Trung offline từ **15 → 89 câu** kèm thuật toán ưu tiên khớp từ khóa dài nhất (hết lỗi `"tắt đèn pin"` khớp nhầm `"đèn pin"`).
  - Hỗ trợ cập nhật nóng qua endpoint ký số **`/yoyo-commands.json`** (ECDSA P-256 khớp khóa pin `YueSkillHub`, chống hạ cấp revision).
- **Bảo mật WebView & trải nghiệm duyệt web:**
  - Chuyển `PullToRefreshJsBridge` sang `WebViewCompat.addWebMessageListener` (giữ `0` `addJavascriptInterface` trên toàn bộ mã nguồn) và tinh chỉnh `YueSwipeRefreshLayout` tránh kéo làm mới nhầm trong vùng cuộn con / `overscroll-behavior: none`.
  - Nâng cấp **cầu nối Nhạc Quán v3** (`YueNhacQuanCommand`, `YueEcosystemBridge`, `YueAgentTools`): mở đài cá nhân (theo bài/tâm trạng, không thích/hoàn tác), xáo trộn/lọc trùng hàng chờ, phát lại từ đầu, xem chất lượng âm thanh, tải bài đang phát, dừng âm thanh thiền định và mở mini app SoundCloud.
- **Yue Hub Skills (`ai-skills.json` revision `9`):** nâng lên **23 kỹ năng ký số P-256** (`yue_browser_expert` v4, `yoyo_screen_translator` v3, thêm `macro_automation` v1) — đã deploy live.

---

## `v1.2.2`

Bản vá khắc phục lỗi **không tải được trang đăng nhập Instagram** (`"Đã xảy ra lỗi và không tải được trang"`) và sửa triệt để lỗi gọi đúp sự kiện / tái sử dụng `XMLHttpRequest` trong `xhr_bridge.js` — vẫn giữ trọn **`6.68 MB`** (trần `7.00 MB`), bảo toàn nguyên vẹn các bản vá cũ.

- **Khắc phục lỗi tải trang đăng nhập Instagram & tương thích SPA (`YueSameOriginXhrBridge`, `ShieldsManager`, `shields_bootstrap.js`, `xhr_bridge.js`):**
  - Giới hạn `YueSameOriginXhrBridge.shouldBridgeHost(host)` chỉ bật bridge Java `HttpURLConnection` cho các host thực sự cần: **host đã chấp nhận bỏ qua cảnh báo SSL** (chứng chỉ tự ký/hết hạn như `103.82.20.93`) và **địa chỉ IP trực tiếp** (IPv4/IPv6). Toàn bộ domain HTTPS thông thường (`instagram.com`, `facebook.com`, Google, ngân hàng, ...) chạy thẳng `XMLHttpRequest` gốc của Chromium — giữ nguyên HTTP/2, `Sec-Fetch-*`, `Sec-CH-UA-*`, `progress` events và TLS fingerprint chuẩn.
  - Sửa lỗi `emitEvent()` gọi đúp `xhr['on' + type]` + `xhr.dispatchEvent(ev)` làm mọi `onreadystatechange` / `onload` / `onerror` chạy 2 lần liên tiếp trên các site có dùng bridge.
  - Xóa các thuộc tính bị shadow (`readyState`, `status`, `statusText`, `responseURL`, `responseText`, `response`) khi gọi `open()` lại hoặc khi replay `fallback`, tránh kẹt đối tượng `XMLHttpRequest` được tái sử dụng.
  - Truyền cờ `"xhrBridge"` qua `/__yue_shields_init__` và thêm kiểm tra phòng vệ phía native trong `handleXhrRequest`; bổ sung unit test `YueSameOriginXhrBridgeTest`.

---

## `v1.2.1`

Bản vá tập trung **chống popup quảng cáo khi bấm xem phim** (điển hình `motphimt.com` và các site WordPress dùng plugin `popup-protect`) và **bổ sung nút tua tới `+10s` trên cửa sổ PiP** — vẫn giữ trọn **`6.68 MB`** (trần `7.00 MB`).

- **Chặn popup quảng cáo khi bấm link / xem phim (`player_guard.js`, `YuePlayerGuard`, `YueBrowserActivity`):**
  - Mở rộng `isExtra(url)` trong `player_guard.js` để chặn cả popup cross-site mở kèm khi người dùng vừa bấm một link thật khác (kể cả trên trang danh sách/chi tiết chưa có `<video>`), vẫn giữ nguyên same-site, OAuth và link tải xuống (`download`).
  - Cho `blockLink(a)` (chặn synthetic `a.click()` / `dispatchEvent(click)`) và nhánh `!ev.isTrusted` trong `onClick` kiểm tra `isExtra(a.href)` thay vì chỉ khi đang trong cửa sổ `guarding()` sau cú chạm player.
  - Bổ sung `YuePlayerGuard.blocksExtraWindow(source, link, target, sinceLinkTap)` ở tầng native và snapshot `openerLinkTapUrl` / `openerLinkTapMs` lúc mở `popupTab` (chống mất dấu khi tab gốc chuyển trang), dọn sạch khi load trang mới và bỏ qua server-side redirect (`request.isRedirect`).
  - Thêm bộ lọc `Yue Hotfix` chặn trực tiếp `/wp-content/plugins/popup-protect/popup.js`, `attacheatableoverlabor.com` và `uplcm.com` (đã đẩy live lên Yue Hub worker).
  - Thêm unit test `extraWindowFromLinkTapBlocked` trong `YuePlayerGuardTest`.
- **Tùy chọn "Nút thứ 3 trên PiP" (`PipController`, `YueSettingsActivity`):**
  - Trên máy hỗ trợ `>= 4` nút PiP: vẫn giữ đủ **`[-10s] [Play/Pause] [+10s] [Nghe nền]`**.
  - Trên máy giới hạn `3` nút (đa số máy Android): đổi mặc định sang **`[-10s] [Play/Pause] [+10s]`** để khắc phục lỗi chỉ có tua lùi mà không có tua tới; đồng thời thêm mục **Cài đặt → Media / PiP → Nút thứ 3 trên PiP** cho phép chuyển giữa **Tua tới +10s** và **Nghe nền** bất cứ lúc nào.
  - Thêm `KEY_PIP_PREFER_BG_AUDIO`, `pipPreferBgAudioCache` (đưa vào `lastPipParamsKey` để cập nhật PiP tức thời), chuỗi song ngữ EN/VI và unit test `PipControllerTest`.
- **Ưu tiên `gemini-helium` cho A Yue (`YueAiConfig`, `YueAiRouter`, `ai-manifest.json`):**
  - Đưa **`gemini-helium`** lên đầu danh sách model `smart` (trước `gemini-4-hydrogen`) cả trên app lẫn `yue-hub-worker` live (`/ai-manifest.json`).
  - Hỗ trợ `thinkingLevel` (`low` / `medium`) cho `gemini-helium` thay vì để mặc định `high`, giúp phản hồi nhanh hơn và tiết kiệm token suy luận.
  - Cập nhật unit test `YueAiClientTest.slowStrongModelIsSkippedThenRested` theo thứ tự model `smart` mới.

---

## `v1.2.0`

Nâng cấp kiến trúc **Kính mờ thích ứng 3 bậc (`HonorLiquidGlassCompat`)** bao trọn mọi thiết bị Android (từ máy cũ Android 7, máy tầm trung 8 GB RAM chip `Mali-G52` / `mt6768`, đến flagship 120 Hz) — loại bỏ tận gốc lỗi nghẽn `RenderThread` / Skia Vulkan (`issueDrawCommands` giảm mạnh, `SW Path Mask` về `0 B`, `Scratch Surface` giảm từ `45 MB` → `2 MB`), vẫn giữ trọn **`6.68 MB`** (trần `7.00 MB`).

- **Dọn sạch lỗi gốc Skia Vulkan trên 100% máy:**
  - Xóa hẳn `BlurMaskFilter(0.25f * density)`, `BlendMode.PLUS`, `canvas.clipPath(clip)` và `HIGHLIGHT_AGSL` trên stroke (thay bằng hardware outline + specular `LinearGradient` sắc nét).
  - Tái dùng `saturateEffect()` ở `DialogLiquidBackdropDrawable`, cache `hasWeb` 250ms kèm `notifySceneChanged()`, bỏ hẳn `noisePaint`/tree-walk/overdraw khi đang xem WebView/video.
  - Phẳng hóa kính lồng nhau trên Trang chủ (`YueNtpView`: `searchPill` và `telemetryCard` dùng `applyCardGlassIfActive` thay vì lồng `RenderEffect` trong `YueSwipeRefreshLayout.sourceNode`; bỏ vẽ `YueThemePatternDrawable` thừa dưới ảnh nền kín).
  - Trả lại margin chuẩn cho toolbar khi mở WebView (giảm alpha-blending xuyên dưới thanh công cụ), giảm `BACKDROP_BLUR` A Yue từ `60` xuống `32`.
- **Phân tầng kính tự thích ứng 3 bậc + `FrameMetrics` tự hạ bậc:**
  - `FULL` *(API 33+, không tiết kiệm pin, không low-RAM, mượt)*: blur (≤ 8.5dp) + lens khúc xạ nhẹ trên pill bo tròn + `FLAG_BLUR_BEHIND` (≤ 32px) + Cài đặt kính trong suốt.
  - `BALANCED` *(API 31–32 hoặc hạ bậc 1)*: 1 pass blur nhẹ (≤ 5.5dp), tắt AGSL lens / `noisePaint` / `setTranslucent` full-screen ở Cài đặt (hiện artwork đồng bộ cực mượt).
  - `LITE` *(API < 31, low-RAM, tiết kiệm pin, hoặc hạ bậc 2)*: kính tĩnh bán trong suốt + trọn vẹn ảnh nền gốc + viền sáng sắc nét (`0 RenderEffect`, `0 FLAG_BLUR_BEHIND`).
  - Tự đo `DRAW_DURATION + COMMAND_ISSUE_DURATION` qua `FrameMetrics` (không hardcode blacklist chip); nếu ≥ 18/30 frame vượt `13.5 ms`, tự hạ bậc `FULL → BALANCED → LITE`.
- **Công tắc mới trong Cài đặt Giao diện:**
  - Thêm mục **Chất lượng kính mờ** (`Tự động` / `Đầy đủ` / `Nhẹ mượt`) khi đang dùng theme kính.
- **Lưu ý nâng cấp OTA:** Người dùng đang ở `v1.1.7` / `v1.1.8` vui lòng tải APK `v1.2.0` cài đè thủ công **1 lần duy nhất** (cùng chứng chỉ `6c36b9e2...`, không mất dữ liệu) để nhận bộ kiểm tra chữ ký OTA mới đã vá từ `v1.1.9`.

---

## `v1.1.9`

Bản vá độ tin cậy cho **Trình cập nhật OTA (`YueOtaUpdater`)** và tối ưu hệ thống toàn diện cho **9 theme `.yth` & Kính mờ** (đặc biệt `Tím Mộng Mơ`, `Tịch Phong Dark`, `Frosted Glass`) — giữ nguyên chất lượng artwork và độ mượt **`6.68 MB`** (trần `7.00 MB`).

- **Sửa lỗi kiểm tra chữ ký OTA (`YueOtaUpdater`):**
  - Đánh dấu tệp APK tải về chỉ đọc (`setReadOnly()`) trước khi `PackageManager.getPackageArchiveInfo()` phân tích gói (thân thiện Android 14–17).
  - Gọi riêng `GET_SIGNING_CERTIFICATES` (chuẩn AOSP) qua `PackageInfoFlags.of(...)` trên API 33+, fallback riêng `GET_SIGNATURES` cho ROM hãng trả `signingInfo` rỗng.
  - Sửa `extractCertHashes()` kiểm tra `isNotEmpty()` qua cả `apkContentsSigners` → `signingCertificateHistory` → `signatures` (tránh trường hợp mảng rỗng `[]` không fallback).
  - Tách riêng thông báo **"Không đọc được chữ ký bảo mật của tệp cập nhật"** khỏi **"Chữ ký bảo mật bản cập nhật không khớp"**; nếu đã khớp SHA-256 từ GitHub Releases mà ROM vẫn trả rỗng thì giao cho `PackageInstaller` của Android tự kiểm tra và chặn nếu khác key.
- **Tối ưu hệ thống cho toàn bộ 9 theme & Kính mờ:**
  - `YueThemeEngine`: chọn ảnh dọc/ngang theo **cấu hình cửa sổ/màn hình** (tránh Bottom Sheet / A Yue thu gọn trên điện thoại dọc nạp thêm bitmap ngang `1920×1200`), giảm ~50% RAM; thêm khóa `wpLock` chống decode trùng khi nhiều view vẽ cùng lúc.
  - `HonorLiquidGlassCompat`: thêm cờ `backdropDirty` + nhớ tọa độ để không quay lại `RenderNode` khi đứng yên, duyệt cây `containsLiveWeb` đúng **1 lần/frame**, nâng cấp shader `REFRACTION_AGSL` từ **7-tap RGB dispersion → 1-tap khúc xạ quang học sạch** (kèm chặn `NaN` ở tâm/biên, nhẹ GPU 7×), tái sử dụng `saturateEffect()`, trần `blurDp` `11dp` và hạ `FLAG_BLUR_BEHIND` Cài đặt về `24px`.
  - `YueThemePatternDrawable`: loại bỏ toàn bộ cấp phát thừa mỗi frame (`RectF` trong `drawStarlightMist` của `Tím Mộng Mơ`, `LinearGradient` cache trong `drawInkMountains` và `drawPrismSheen`).

---

## `v1.1.8`

Tối ưu toàn diện **Hệ thống Theme `.yth` & Kính mờ (`Frosted Glass`)**: nâng cấp bộ artwork mới sắc nét cho cả **điện thoại (`1080×2400`) lẫn máy gập / máy tính bảng (`1920×1200`)**, đồng bộ nền ảnh xuyên suốt mọi màn hình, hết giật khi vào trang web và sửa lỗi cập nhật theme từ trang Chi tiết — vẫn gọn **`6.68 MB`** (trần `7.00 MB`).

- **Đồng bộ Theme & Artwork trên toàn bộ giao diện:**
  - Nạp đúng ảnh nền `.yth` (hỗ trợ cả `"backgroundImage"` lẫn `"wallpaper"` và chuẩn hóa cả 9 gói `.yth` về chung `theme.json` + `ntp_bg.webp` + `ntp_bg_wide.webp`).
  - Dùng chung 1 bitmap cache duy nhất trong `YueThemeEngine` để hiển thị đồng bộ ảnh nền artwork kèm lớp phủ veil dịu trên **Trang chủ, Cài đặt** (card bán trong suốt), **Menu / Bottom Sheet**, **A Yue AI**, **Kho giao diện**, **Chi tiết theme** và **Trình chuyển Tab** (giữ nguyên nền tối riêng của Ẩn danh).
  - Bổ sung **9 ảnh nền ngang `1920×1200 WebP`** kèm `anchor` (`bottom` / `center`): điện thoại dọc giữ nguyên ảnh dọc `1080×2400`, còn **máy gập mở ra (~1:1)** & **tablet ngang (16:10)** tự động chuyển sang ảnh ngang sắc nét không bị cắt artwork.
- **Nâng cấp bộ 9 Theme Cổ Phong & Kính mờ:**
  - Vẽ lại 4 artwork `1080×2400` + `1920×1200` chi tiết cho **Xanh Cổ Phong** (trúc ngọc & tường vân), **Thủy Mặc Sơn Thủy** (núi mây *shanshui* trên giấy tuyên chỉ), **Cung Đình Hoàng Kim** (mây chỉ vàng trên nền huyền đêm) và **Tết Nguyên Đán** (hoa mai vàng nơ đỏ trên lụa xuân).
  - Đồng nhất tone tối sang cho **Đỏ Trầm** (`isDark: true`), bổ sung chất liệu **Kính mờ nhuộm màu** cho **Tím Mộng Mơ** (`isDark: true`) và **Tịch Phong Dark**.
- **Sửa lỗi & Tối ưu mượt cho Kính mờ (`Frosted Glass`):**
  - Hết giật lúc mới vào trang web: bỏ cache trễ `200ms` ở `isWebBehind()`, chặn trực tiếp `drawBackdrop()` khi có `WebView`, cho `LiquidSync` bỏ qua view ẩn/`WebView` và dọn listener khi `clearGlass()`.
  - Thanh công cụ dính mép bỏ bo góc `16dp` gây hở khe ở 4 góc màn hình; thanh nổi `TICH_PHONG_ZEN` giảm bóng đổ cho mặt kính trong hơn; tinh chỉnh khúc xạ AGSL & tán sắc RGB nhẹ mắt hơn; đọc đúng `toolbarAlpha` / `blurRadius` từ `.yth`.
  - Tự phủ scrim dịu khi dùng theme `useBaseUiColors` (như `Frosted Glass`) với ảnh nền sáng ở chế độ Tối; mở lại bộ chọn Sáng/Tối & Màu nhấn trong Cài đặt; gọi `setTranslucent(false)` & khôi phục màu nền cửa sổ khi rời theme kính; tắt chụp tĩnh chồng trên `WebView` ở dialog/sheet.
- **Sửa lỗi cập nhật theme từ Kho giao diện:**
  - Xử lý `REQ_DETAIL` trong `YueThemeStoreActivity.onActivityResult()` để cập nhật giao diện Kho ngay khi quay lại từ trang Chi tiết và truyền `RESULT_OK` về Cài đặt/Trình duyệt; thêm `?v=<version>`, `useCaches = false`, chống bấm đúp và hạ cache catalog từ `6 tiếng` xuống `30 phút`.

---

## `v1.1.7`

Nâng cấp lớn cho **Trình tải xuống & Bóc tách Media**: tải trực tiếp **YouTube M4A / Ogg Opus gốc / MP3 (192 kbps)**, tách tiếng video trên máy, tải **Xiaohongshu / RedNote không logo**, và sửa triệt để lỗi bị chặn `403` / báo sai hết hạn link trên các trang trung gian tải video — vẫn gọn **`6.68 MB`** (trần `7.00 MB`).

- **Trình tải xuống đa năng ổn định hơn (`DownloadHeaders`):**
  - Tự chọn bộ header thông minh (`Origin`, `Referer` đúng nền tảng, `Accept`, `Accept-Language`, User-Agent thật từ WebView) và tự động thử chuỗi dự phòng (kèm bỏ `Range` khi cần) nếu gặp lỗi `400/401/403/405/416` hoặc trang HTML lỗi giả dạng file.
  - Bỏ bước `HEAD` dò trước trên URL ký số / trang trung gian (`dlpanda`, `snaptik`, `xhscdn`...) để tránh đốt token dùng 1 lần hoặc kích hoạt chặn bot `403`.
  - Phân biệt rõ thông báo lỗi **403 (bị chặn)**, **401 (cần đăng nhập)** và **410 (link hết hạn)** thay vì gộp chung; tự dọn các file `.pending-` rỗng `0 byte` khi tải lỗi hẳn.
- **Tải âm thanh YouTube & Đóng gói `.opus` chuẩn (Ogg/Opus):**
  - Tách riêng luồng âm thanh **`M4A` (AAC gốc)** và **`OPUS` gốc** ngay trong tab **Âm thanh** của trình bắt media kèm hiển thị bitrate.
  - Tự kiểm tra `Range: bytes=0-0` trước khi xuất link (bỏ qua client `IOS` bị `403`, ưu tiên `VISIONOS` kèm nhận diện tag mã hóa `c=EgVo2aDSNQ`).
  - Tích hợp bộ đóng gói lại **`OpusOggMuxer`** chuẩn RFC 3533 / RFC 7845 (`+0 KB` thư viện ngoài): tự remux luồng WebM/Opus gốc của YouTube sang file **`.opus` (Ogg/Opus)** nguyên bản (không mã hóa lại, không giảm chất lượng), lưu thẳng vào **`Music/Yue`** để các ứng dụng nghe nhạc Android quét và tua mượt mà; thêm nút **Đóng gói sang OPUS (gốc)** trong menu Tải xuống cho file `.webm` cũ.
- **Tách tiếng video (`.m4a`) & Chuyển đổi MP3 (`192 kbps`) ngay trên máy:**
  - Thêm **Tách âm thanh (M4A)** cho video đã tải (`MediaExtractor` + `MediaMuxer`, `+0 KB`) và tùy chọn **Chỉ tải tiếng (M4A)** cho luồng HLS/DASH.
  - Tích hợp **MP3 (`192 kbps`)** siêu nhẹ (`MediaCodec` giải mã PCM + **`libmp3lame 3.100`** LGPL-2.0+ tối giản chỉ **`+111.3 KiB`** trong `libyue_core.so`, không dùng FFmpeg), hỗ trợ cả **Tải & chuyển MP3** trực tiếp từ trình bắt media lẫn **Chuyển sang MP3 (192 kbps)** từ danh sách Tải xuống, lưu vào **`Music/Yue`**.
- **Tải trực tiếp Xiaohongshu / RedNote không logo (`XhsExtractor`):**
  - Đọc trực tiếp `window.__INITIAL_STATE__` trên cả bản **desktop** (`noteDetailMap`) và **mobile web** (`noteData.data.noteData`) cho các domain `xiaohongshu.com`, `xhslink.com`, `rednote.com`, `rednote.io`.
  - Ưu tiên trích xuất **`video.consumer.originVideoKey`** (badge **`NO WM`**, video gốc sạch không gắn logo tải về của nền tảng) cùng album ảnh sạch ưu tiên `WB_DFT`. Lưu ý: không thể xóa logo do người đăng tự ghép cứng vào khung hình gốc.

---

## `v1.1.6`

Bản nâng cấp toàn diện cho **Trợ lý A Yue** từ trí tuệ suy luận, kho kỹ năng, giao diện hiển thị Rich Widget cho tới giọng nói diễn cảm — vẫn giữ **~6.5 MB siêu nhẹ**, zero telemetry và tối ưu không hao token.

- **Trí tuệ A Yue chuẩn Hermes & Văn phong 3-trong-1 Tịch Phong Thiên Sơn:**
  - Nâng cấp vòng lặp suy luận `Reason -> Plan -> Act -> Observe -> Recover`: tự chia nhỏ tác vụ nhiều bước, tự sửa lỗi công cụ theo `recovery_hint`, mở khóa nhóm công cụ thông minh theo kỹ năng khớp ngữ cảnh, và tích hợp văn phong Tịch Phong Thiên Sơn (*thanh nhã, ấm áp, trực diện, không máy móc*).
  - Bổ sung bộ nhớ thụ động **0 token** (`extractAndSavePassiveMemories` tự ghi nhận tên gọi/sở thích tự nhiên), tự gợi ý cố định quy trình lặp lại thành kỹ năng riêng (**0 token**), cùng hiệu ứng suy luận **Mặt Trăng Lơ Lửng** (`YueLunarThinkingView`) chuyển động nhịp nhàng theo từng trạng thái suy nghĩ/tìm kiếm/thực thi.
  - Đồng bộ bộ **22 kỹ năng ký số** trên Yue Hub (`revision: 8`), tự làm mới cache kỹ năng & manifest ngay lập tức mỗi khi cài bản cập nhật mới (gỡ sạch 2 link blog cũ đã ngưng và đồng bộ link trang chủ `yue.tichphongthienson.info.vn`).
- **Widget Studio v2 — 4 nhóm thẻ Tier-1 Pro & 12 dạng Widget động (`yue-widget`):**
  - **Thẻ Tier-1 trực tiếp từ Tool (nền chuyển sắc Kính mờ × Cổ Phong):**
    - *Thời tiết Pro:* 3 ô chỉ số riêng (*Cảm giác / Độ ẩm / Mưa*) + dải dự báo 4 ngày kèm icon thời tiết vector mini và thanh dải nhiệt độ min–max.
    - *Lịch Âm & Ngày Lành Pro:* Bố cục tờ lịch Á Đông (số ngày Âm lớn, Can Chi, Nạp Âm Ngũ Hành, Trực, Tiết Khí, pill Hoàng Đạo/Hắc Đạo, lưới chip Giờ Hoàng Đạo) + thẻ Top ngày đẹp 1 chạm nút **Nhắc**.
    - *Tử Vi Đẩu Số Pro:* Bảng 4 cột **Tứ Trụ**, hộp **Cung Mệnh / Cung Thân + Chính Tinh**, 4 pill trạng thái **Hạn năm**, và nút **Xem đủ 12 Cung** mở popup bảng lá số đầy đủ.
    - *Nhạc Quán / Nhắc việc / Theo dõi trang:* Nền chuyển sắc & icon badge màu riêng từng loại.
  - **12 dạng Widget nội dung động & Markdown Pro:** Đánh bóng `metrics` (trend pill xanh/đỏ), `timeline`, `checklist` (thanh tiến độ `x/y` + lưu DB ngay khi tick), `compare`, `bars` (bảng 6 màu), `quote` (*Tịch Phong* / *Mẫu soạn sẵn*); bổ sung 6 dạng mới `steps` (hướng dẫn từng bước), `alert` (`info|tip|warn|danger`), `vocab` (từ vựng/phiên âm/ví dụ song ngữ), `profile` (thông số nhanh), `recipe` (công thức + nguyên liệu 2 cột) và biểu đồ vòng tròn `donut` vẽ bằng Canvas thuần.
  - **Lưu thẻ bền vững (DB v15):** Toàn bộ thẻ thời tiết, lịch âm, tử vi, ảnh chụp màn hình và trạng thái tick checklist được lưu nguyên vẹn vào lịch sử chat.
- **Nâng cấp 3 Nấc Đa năng & Lõi tính trên máy (0 Token):**
  - **Đọc & So sánh đa Tab (`get_open_tabs` / `compare_open_tabs`):** Hỏi hoặc so sánh nhanh các trang đang mở trong trình duyệt.
  - **Bản tin đầu ngày 0 token (`YueDailyBrief`):** Tự tổng hợp Thời tiết + Âm lịch + Nhắc việc + Theo dõi trang, song ngữ EN/VI.
  - **Nhắc việc lặp lại:** Hỗ trợ lịch lặp *Hàng ngày / Hàng tuần / Hàng tháng* + lịch AI tự động (giới hạn an toàn tối đa 3 lịch Fast-tier); bấm *Xong* vẫn giữ kỳ kế tiếp.
  - **Xem Ngày Lành & Tử Vi Đẩu Số Mức 2 tính trực tiếp trên máy:** Mở rộng `YueLunar` (Nạp Âm 60 Hoa Giáp, 12 Trực, Hoàng Đạo/Hắc Đạo, Tam Nương/Nguyệt Kỵ/Lục Xung tuổi, `findGoodDays`) và bổ sung `YueTuVi` an đủ **14 Chính Tinh vào 12 Cung**, Tứ Trụ, Bản Mệnh, Ngũ Hành Cục và Hạn năm (*Thái Tuế, Tam Tai, Kim Lâu, Hoang Ốc*) cục bộ 100%.
- **Expressive Voice Studio — Giọng đọc diễn cảm & Lồng tiếng AI:**
  - **Miễn phí (0 token):** Chọn giọng đọc Google/Android TTS trên máy hoặc Edge Neural (`Hoài My` / `Nam Minh`); **5 sắc thái giọng điệu & nhấn nhá** (*Tịch Phong dịu ấm, Tự nhiên, Tươi vui, Kể chuyện lồng tiếng, Nhanh gọn*) tự biến điệu theo dấu câu (`?`, `!`, `...`); tinh chỉnh tốc độ/cao độ kèm nút **Nghe thử giọng ngay**.
  - **Giọng AI lồng tiếng Gemini (`gemini-2.5-flash-preview-tts`):** Dùng chung pool API key Gemini sẵn có, **7 chất giọng diễn viên** (`Aoede`, `Kore`, `Leda`, `Zephyr`, `Puck`, `Charon`, `Fenrir`), hỗ trợ chỉ đạo lồng tiếng tùy chỉnh, tự động hạ về Edge / Cloud / Giọng máy khi mất mạng hoặc hết lượt.
- **Tối ưu nhận mic tiếng Việt & Bản quyền:**
  - Cải thiện độ nhạy ngắt mic và tốc độ chốt câu tiếng Việt mượt mà hơn.
  - Áp dụng chính thức giấy phép **GNU GPL-3.0** kèm Chính sách Thương hiệu riêng (`TRADEMARK.md`).

---

## `v1.1.5`

Nâng cấp **Dịch màn hình phủ trực tiếp & Dịch cuộn nhiều trang** theo phong cách Google Lens / YOYO mà vẫn giữ an toàn tuyệt đối cho app ngân hàng, cùng loạt tối ưu lớn cho **giọng nói tiếng Việt** và **máy nội địa (Honor / CN ROM)**.

- **Dịch màn hình phủ trực tiếp & Dịch cuộn (`Cuộn tiếp`):**
  - Bấm **Dịch màn hình** (hoặc nói *"dịch màn hình"* / *"dịch cuộn"*) để quét nhanh và **phủ bản dịch tiếng Việt trực tiếp lên đúng vị trí chữ gốc**, tự lấy màu nền xung quanh ô chữ và co cỡ chữ vừa khít khung.
  - Hỗ trợ **Chạm ô chữ** để xem đối chiếu câu gốc – bản dịch và sao chép nhanh; bật tắt tức thì **Ảnh gốc / Bản dịch**; bấm **Cuộn tiếp** để cuộn xuống đoạn dưới và tự chụp nối tiếp thành nhiều trang liền mạch; **Lưu ảnh** đã dịch về `Pictures/Yue` hoặc chuyển sang **Hỏi A Yue**.
  - Bổ sung **Chụp màn hình** 1 chạm lưu thẳng vào Thư viện (`Pictures/Yue`); hoàn toàn dùng chuẩn `MediaProjection` / `PixelCopy` (không `AccessibilityService`, không vẽ đè toàn hệ thống) nên an toàn tuyệt đối với VCB, MB, BIDV, Techcombank, VNeID, MoMo.
- **Nhận dạng giọng nói tiếng Việt & TTS 3 tầng cho máy nội địa:**
  - Chọn linh hoạt chế độ nghe trong **Cài đặt → A Yue → Giọng nói**: **Trên máy (0 tốn token)** tối ưu từ vựng tiếng Việt & hệ sinh thái (A Yue, Nhạc Quán, Chiếu Âm, YOYO...) hoặc **AI chính xác cao** (`whisper-large-v3-turbo` / Gemini) kèm bộ lọc chống bịa chữ khi im lặng.
  - Sửa dứt điểm lỗi mic bị giữ *"Đang nghe..."* bằng watchdog chốt câu theo bản nháp và ngưỡng ngắt im lặng động theo đỉnh giọng nói, kèm cắt khoảng lặng thừa trước khi dịch âm thanh.
  - Nâng cấp **giọng đọc 3 tầng tự động**: Edge Neural TTS (`vi-VN-HoaiMyNeural`, timeout `1.6s`) → giọng đám mây miễn phí `translate_tts` (0 API key, 0 tốn token) → Google TTS tiếng Việt ngoại tuyến; chặn tuyệt đối TTS tiếng Trung của ROM nội địa đọc câu tiếng Việt và tự nhắc cài Google TTS trong Cài đặt khi máy thiếu gói tiếng Việt.
- **Nhạc Quán & Yue Hub:**
  - Sửa lệnh *"mở bài mới nhất trên Nhạc Quán"* (phát đúng bài hát mới đăng gần nhất thay vì mở Bảng xếp hạng).
  - Cập nhật kho kỹ năng ký số Yue Hub (`revision 5`, 13 kỹ năng) bổ sung kỹ năng dịch màn hình đa ngôn ngữ.

---

## `v1.1.4`

A Yue giờ biết **nhắc việc**, **theo dõi trang web**, **xem lịch âm** và tự học thêm kỹ năng mới mà không cần cập nhật app.

- **Nhắc việc:** cứ nói tự nhiên, như "chiều mai nhắc anh gọi khách" hay "thứ 7 này nhắc em đóng tiền điện". Đến giờ, Yue gửi thông báo, bạn bấm **Xong** hoặc **Nhắc lại sau 10 phút**. Tắt máy rồi mở lại thì lời nhắc vẫn còn.
- **Theo dõi trang web:** đang đọc truyện, chờ hàng về hay chờ giảm giá? Chỉ cần nói "theo dõi trang này, có chương mới thì báo anh". Yue tự xem lại trang và chỉ báo khi thật sự có gì mới. Việc này không tốn lượt hỏi A Yue.
- **Xem lịch âm:** hỏi ngày âm, rằm, mùng 1, ngày giỗ, can chi, tiết khí hay giờ hoàng đạo, A Yue đều trả lời đúng. Ngày giỗ theo âm lịch thì A Yue cho biết năm nay rơi vào ngày nào dương lịch, và nhắc trước cho bạn.
- **A Yue biết thêm nhiều việc:**
  - **Máy Honor:** hướng dẫn từng bước khi Zalo, Messenger báo trễ, máy tụt pin, nóng máy, sạc chậm. Máy nội địa thì có thêm CH Play, tiếng Việt, gỡ app rác, gọi VoLTE, Wi-Fi chập chờn.
  - **Mua sắm:** so giá giữa các nơi bán, tóm tắt đánh giá sản phẩm, cảnh báo giá ảo, báo khi giảm giá.
  - **Hệ sinh thái Tịch Phong:** biết các app của Tịch Phong và mở đúng trang chủ khi bạn muốn xem hoặc tải.
- **Cài đặt → A Yue AI** có 3 mục mới: **Kỹ năng** (bật, tắt từng kỹ năng, thêm kỹ năng Học tiếng Trung, Phụ bếp, Bạn đọc truyện), **Nhắc việc** và **Theo dõi trang**.
- Trang **Hệ sinh thái** mở đúng trang chủ của từng app.
- Lần đầu dùng nhắc việc, Yue sẽ xin quyền gửi thông báo. Hãy cho phép để không lỡ lời nhắc.

---

## `v1.1.3`

Tối ưu toàn diện giao diện màn hình lớn cho **máy gập** (`Honor Magic V5`, `Galaxy Z Fold`...) và **máy tính bảng Android (`>= 600dp` / `>= 960dp`)**, đồng thời tái thiết **Kho giao diện 2 tab thông minh (`Khám phá` | `Đã cài`)** giúp quản lý theme gọn gàng, không trùng lặp trên mọi kích thước màn hình.

- **Giao diện màn hình lớn cho Máy gập & Máy tính bảng (`>= 600dp` / `>= 960dp`):**
  - Khắc phục triệt để lỗi tràn/cắt chữ ở khung chi tiết bên phải trong **Cài đặt 2 khung** nhờ đo động chiều rộng thực tế của khung cuộn (`YueTheme.createScrollView`), thay cho chiều rộng toàn màn hình.
  - Hợp nhất hoàn toàn **Khiên chặn quảng cáo**, **DNS bảo mật** và **Tiện ích mở rộng** vào khung chi tiết bên phải của **Cài đặt 2 khung** trên màn hình lớn (điện thoại `< 600dp` vẫn giữ nguyên giao diện 1 cột gọn nhẹ).
  - Nâng cấp **Kho giao diện**, **Kho tiện ích mở rộng** và **Trình quản lý mật khẩu** sang lưới responsive tự động **1 cột** (điện thoại) / **2 cột** (`>= 600dp`) / **3 cột** (`>= 960dp`), tự động co giãn tức thì khi gập/mở máy hoặc xoay ngang/dọc.
- **Kho giao diện 2 tab thông minh (`Khám phá` | `Đã cài`):**
  - Tách riêng 2 tab **Khám phá** và **Đã cài (N)** để loại bỏ hoàn toàn tình trạng giao diện đã cài bị nhân đôi trên cùng một màn hình; đồng bộ trọn vẹn màu sắc và phong cách theo mọi giao diện (theme) đang áp dụng.
  - Nâng cấp thẻ **Giao diện đang dùng** với ô xem trước bảng màu (`swatch`), nút quay về `YueUI Theme` nhanh, chip lọc cuộn ngang mượt (`Tất cả`, `Tịch Phong`, `Kính mờ`, `Tối`) và banner thông báo khi có bản cập nhật mới.
  - Bổ sung tìm kiếm trực tiếp theo thời gian thực kèm nút xóa nhanh (`X`), ưu tiên hiển thị giao diện đang dùng và bản cập nhật trong tab **Đã cài**, kèm thao tác Xuất `.yth` và hộp thoại xác nhận an toàn trước khi gỡ bỏ.

---

## `v1.1.2`

Ra mắt **Trợ lý Agent A Yue AI** thế hệ mới tích hợp sâu vào hệ sinh thái **Tịch Phong Thiên Sơn**, giao diện **Kính mờ (`Frosted Glass`)** đồng bộ hệ thống Theme `.yth`, cầu nối 2 chiều với **Tịch Phong Nhạc Quán** & **YOYO**, cùng cơ chế tự định vị và tri thức chuẩn xác. Duyệt web cũng yên tâm hơn: bấm play không còn bị nhảy trang, trang xác minh không bị script can thiệp, và mở được trang bị nhà mạng chặn.

- **Giao diện A Yue Agent & Hệ thống Theme `.yth`:**
  - Cửa sổ nổi **Kính mờ (`Frosted Glass`)** đồng bộ trọn vẹn màu sắc, viền sáng rim và họa tiết `.yth` trên toàn bộ điểm mở (thanh công cụ, trang chủ, nút nổi trên trình duyệt và phím tắt màn hình chính `AYueLauncher`).
  - Hiệu ứng gọi A Yue mới (`YueAuroraView`): dải cực quang lấy màu từ theme dâng từ đáy màn hình, chạy dọc viền rồi tụ thành quầng sáng quanh thẻ; thẻ bung lên từ ô nhập, phông nền mờ dần theo. Ánh sáng và sóng giọng nói phản hồi khi nghe, suy nghĩ và đọc.
  - Lớp phủ chạy tràn dưới thanh trạng thái và thanh điều hướng; phóng to/thu gọn liền mạch, vuốt lên để mở toàn màn hình, vuốt Back thẻ co theo ngón tay, thẻ đi theo bàn phím.
  - Cài đặt A Yue chia trang như Cài đặt trình duyệt: Trả lời & phong cách, Giọng nói, Cách mở, Dịch vụ AI (mỗi dịch vụ một trang, key được che bớt, thêm/xóa từng key), Quyền truy cập. Mỗi dịch vụ giữ Model ID riêng. A Yue có mục riêng ở đầu trang Cài đặt.
- **Trí tuệ Agent, Pool đa nhà cung cấp & Kỹ năng chuẩn xác:**
  - Pool AI miễn phí (`Gemini`, `Groq`, `Mistral`, `OpenRouter :free`, `NVIDIA`) tự nhớ hạn mức từng model, báo giờ có lại lượt và làm tiếp câu trả lời khi đổi nguồn, không chạy lại thao tác đã xong. `DeepSeek` có tính phí nên chỉ dùng khi được chọn.
  - Chế độ `Auto` chọn theo câu hỏi: `gemini-3.5-flash-lite` cho câu thường, `gemini-4-hydrogen` cho lập trình, phân tích và lên kế hoạch. Model đang quá tải được bỏ qua sau vài giây và tạm nghỉ, câu hỏi chuyển ngay sang model khác.
  - Luôn có sẵn công cụ tìm web, đọc trang, thời tiết và trí nhớ; tìm web có nguồn dự phòng Google News và Wikipedia khi DuckDuckGo chặn; hội thoại dài được tóm tắt tự động; câu trả lời bị cắt sẽ được viết tiếp.
  - **Nghiên cứu nhiều nguồn:** tìm, đọc song song tối đa 6 trang và chỉ gửi đoạn liên quan cho AI, trả lời kèm nguồn. Trang cần JavaScript được mở bằng trình duyệt ẩn chạy ở tiến trình riêng, không dùng cookie hay tài khoản của bạn.
  - Đọc trọn trang dài khi tóm tắt, dịch; khi hỏi một ý thì tự chọn đoạn liên quan.
  - Lưu lịch sử hội thoại, bộ nhớ dài hạn và **12 kỹ năng tích hợp sẵn** — bổ sung skill `yue_browser_expert` cùng cơ chế chặn `web_search` lạc đề để không bị nhầm lẫn thông tin với các dự án khác trùng tên.
  - Hợp nhất toàn bộ cài đặt A Yue vào **Cài đặt trình duyệt → A Yue AI**, thêm mục **"Cách A Yue gọi bạn"** đồng bộ vào lời chào Smart Brief theo buổi và xưng hô tự nhiên trong hội thoại.
- **Smart Brief Thời tiết, Giọng nói & Cầu nối Hệ sinh thái:**
  - Thẻ thời tiết minh họa vector với khả năng tự định vị đa nguồn (`Network`/`GPS`/`Fused`) kèm đổi tên khu vực tiếng Việt cho ROM nội địa không có GMS, nút làm mới vị trí trực tiếp và công cụ `get_current_location_weather` xem được mọi địa điểm, dự báo 7 ngày.
  - Hỗ trợ đọc giọng nói rảnh tay & đối thoại liên tục; cầu nối 2 chiều với **Tịch Phong Nhạc Quán** (Tri Âm tạo playlist, phát kho nhạc, Chiếu Âm, Tàng thư Drive/Telegram/Máy, chỉnh EQ, hẹn giờ tắt…) và cầu nối dịch tự động sang tiếng Trung giản thể cho trợ lý **YOYO** (Honor).
  - **Điều khiển trọn vẹn Nhạc Quán** (cần bản Nhạc Quán mới): hàng chờ, tạo/sửa/đổi tên playlist, thích/bỏ thích, âm lượng, tốc độ, EQ tùy chỉnh, tai nghe, lời bài hát, hẹn giờ tắt. Xóa playlist luôn hỏi lại. Gõ có dấu hay không dấu đều hiểu và không tốn lượt AI.
  - Nhạc mặc định lấy từ **kho Nhạc Quán**; chỉ dùng Chiếu Âm khi bạn nhắc Chiếu Âm, YouTube, MV hoặc video. Kho không có bài thì A Yue hỏi trước khi tìm bên Chiếu Âm.
  - Trò chuyện nhiều lượt với **Tri Âm Đạo Sĩ**; câu trả lời chỉ báo đang phát khi nhạc thật sự chạy.
- **Duyệt web:**
  - **Bấm play không còn bị nhảy trang:** trong 10 giây sau khi bấm trình phát, trang không thể mở cửa sổ, đẩy tab sang trang khác, tự bấm link hay gửi biểu mẫu ra ngoài. Lớp quảng cáo trong suốt bị gỡ ngay dưới ngón tay nên video chạy từ lần bấm đầu. Link bạn thật sự bấm vẫn mở bình thường; chặn nhầm thì có nút **Mở** trên thông báo.
  - Shields có thêm **Nhật ký chuyển trang** để xem trang nào đã tự mở hoặc bị chặn (chỉ lưu trong bộ nhớ).
  - **Trang xác minh (Cloudflare, Turnstile, hCaptcha, reCAPTCHA, Arkose, DataDome):** script của Yue và tiện ích không chạy trong các trang này, tránh bị lặp vô hạn. Vào được trang thật thì đủ tính năng như cũ.
  - **Mở trang bị nhà mạng chặn:** Yue nhận ra trang bị chặn (DNS trả địa chỉ giả hoặc cắt kết nối theo tên trang) và hỏi bạn một lần trước khi mở. Chỉ trang bị chặn đi đường riêng qua DNS bảo mật, nội dung vẫn mã hóa từ máy bạn tới trang. Không còn gợi ý mở bằng HTTP không an toàn cho các trang này. Bật/tắt và xóa danh sách trong **Cài đặt → Quyền riêng tư**.

---

## `v1.1.1`

Ra mắt **Hệ thống Theme `.yth` & Kho giao diện**, hiệu ứng **Kính mờ (`Frosted Glass`)** toàn ứng dụng, nâng cấp bộ theme **Tịch Phong Cổ Phong**, hoàn thiện thanh công cụ trên cả 6 bố cục, tăng cường chống quảng cáo khi chạm và bổ sung tùy chọn đóng tab khi xóa dữ liệu duyệt web.

- **Hệ thống Theme `.yth` & Kho giao diện:**
  - Hỗ trợ gói giao diện `.yth` (cả JSON đơn lẫn ZIP Bundle kèm ảnh nền WebP), nhập/xuất tệp `.yth`, tạo theme trực tiếp trong app và đồng bộ cập nhật 1 chạm từ Kho giao diện (`Cloudflare Worker`).
  - Đổi tên giao diện mặc định thành **`YueUI Theme`**; phân nhóm bộ sưu tập **`Tịch Phong`** với 8 theme Cổ Phong (`Xanh Cổ Phong`, `Thủy Mặc Sơn Thủy`, `Cung Đình Hoàng Kim`, `Đỏ Trầm`, `Tím Mộng Mơ`, `Zen`, `Tết Nguyên Đán`, `Tịch Phong Dark`), mỗi theme đều có ảnh nền `1080×2400 WebP` riêng đóng gói trong `.yth` và họa tiết vector Cổ Phong đồng bộ trên Cài đặt, Menu & Thanh công cụ.
  - Bổ sung hiệu ứng **Kính mờ (`Frosted Glass`)** chuẩn Android SDK (`RenderNode` + `RenderEffect` + AGSL `REFRACTION_AGSL` / `HIGHLIGHT_AGSL` + `FLAG_BLUR_BEHIND`) trên cả **6 bố cục thanh công cụ**, **Trang chủ (NTP)**, **Menu công cụ**, **Cài đặt**, **Tab Switcher** và **Hộp thoại** (không ảnh hưởng hiệu năng lướt web).
- **Giao diện, Bố cục & Cài đặt:**
  - Mở **tự ẩn thanh công cụ khi vuốt** cho cả 6 bố cục (`Yue UI (Thanh nổi)`, `Thanh đáy gọn (1 hàng)`, `Thanh trên chuẩn (Cổ điển)`, `Hai tầng đối xứng (Trên + Dưới)`, `Cụm kép dưới đáy (2 tầng)`, `Thanh tab ngang (Trên đỉnh)`).
  - Tái thiết Cài đặt Giao diện: thêm nút chuyển nhanh về **`YueUI Theme`**, ẩn `Màu nhấn` và `Chế độ giao diện` khi đang dùng theme tuỳ chỉnh để tránh nhầm lẫn.
- **Bảo mật, Quyền riêng tư & Hệ sinh thái:**
  - Gia cố Shields chống chuyển hướng quảng cáo kích hoạt đúng lúc chạm trên player (`tab.isVideoProtected()` + `ANTI_TAP_HIJACK_JS` vô hiệu hóa lớp phủ trong suốt).
  - Thêm tùy chọn **"Các tab đang mở (N)"** (tự nhận biết số tab đang mở, mặc định bỏ tích) trong **Xóa dữ liệu duyệt web**.
  - Ra mắt chuyên trang tài liệu SDK dành cho nhà phát triển (`Theme .yth` & `Extension .user.js`) tại `developers.html`.

---

## `v1.1.0`

Nâng cấp tải video YouTube chất lượng cao, chặn chuyển hướng quảng cáo ẩn trên trình phát phim, sửa lỗi tương thích web Cloudflare/player mã hóa và khắc phục triệt để các lỗi trắng màn hình.

- **Tải video YouTube & Trình bắt media:**
  - Hỗ trợ lấy và tải video YouTube 360p–1080p MP4 trực tiếp (`visitorData` + `VISIONOS` / `ANDROID_VR` / `IOS`), lọc bỏ link WebView dễ lỗi 403/hết hạn.
  - Tải song song luồng hình + tiếng cho YouTube DASH, tăng buffer đọc lên `64 KB` và chuyển nút **Tải** sang **1 chạm tải ngay chất lượng cao nhất** (nhấn giữ để chọn độ phân giải khác).
- **Chặn quảng cáo & Link ẩn trên player:**
  - Thêm bảo vệ 2 lớp khi Shields bật: tự vô hiệu hóa lớp phủ `<a>`/`<div>` trong suốt đè lên `<video>`, chặn `window.open()` và chuyển hướng `location.href` sang trang cờ bạc/quảng cáo khi chạm tua/dừng.
  - Cập nhật hotfix chặn quảng cáo trên các trang truyện (Nettruyen/Shopee).
- **Sửa lỗi & Tương thích trang web:**
  - Sửa lỗi trắng màn hình khi vuốt Back trên trang đọc truyện (Nettruyen) và khi quay lại trình duyệt sau thời gian dài chạy nền.
  - Sửa lỗi không hiển thị nội dung khi phóng to/thu nhỏ cửa sổ hoặc chuyển qua lại giữa chế độ máy tính/màn hình rộng trên tablet.
  - Khắc phục lỗi không phát được video trên các trang dùng Cloudflare và player chống hook (như `hoathinh3d.si`), vẫn giữ nguyên đọc truyện mượt trên STV.

---

## `v1.0.9`

Sửa lỗi che khuất nội dung web trên mọi bố cục, tối ưu cuộn mượt trên YouTube, nâng cấp trình phát video kiểu YouTube native và tích hợp bảng Yue EQ trực tiếp khi xem video.

- **Bố cục & Cuộn trang mượt mà:**
  - Sửa triệt để lỗi thanh công cụ che khuất phần đầu/đáy trang web (như header và nút tìm kiếm YouTube ở bố cục **Cổ điển**, **Chia đôi**, **Tab trên**) và tránh cộng dồn padding trên Trang tab mới.
  - Giữ kích thước `WebView` ổn định khi cuộn (hết giật và hết nhân đôi hiệu ứng ẩn header trên YouTube); viên thuốc nổi **Yue UI Thanh nổi** vẫn tự ẩn/hiện mượt bằng GPU (`YueMotion`).
- **Trình phát video toàn màn hình & Thanh con nhộng:**
  - **Phóng tràn khung (Pinch-to-fill)** mượt bằng GPU trên `videoView` (khắc phục hoàn toàn lỗi đen màn hình, hết xung đột giữa chụm 2 ngón với vuốt tua) và tự đẩy phụ đề lên vùng an toàn.
  - **Tua (Seek) chuẩn YouTube native:** vuốt ngang tua trực tiếp kèm thumbnail xem trước, đường sóng cong Bezier mượt và mốc thời gian `mm:ss / mm:ss`; tự mở rộng biên độ tua cho video dài (`>= 20 phút`); chạm đúp trái/phải (`« 10s` / `10s »`) kèm vầng cung lan tỏa, chạm đúp giữa để Phát/Tạm dừng.
  - **Thanh công cụ con nhộng** dời ra chính giữa phía trên khi toàn màn hình (không đè nút Cài đặt/CC/Cast của YouTube) và tự hiện dạng viên thuốc gọn ở phía dưới khi đang phát video ngoài trang; bổ sung **Nghe âm thanh nền 1 chạm**, **Hẹn giờ tắt** (15/30/60 phút), **Nút tải xuống / bắt link video** (kèm quét MP4 trực tiếp trên YouTube nếu khả dụng), và giữ nguyên tốc độ phát khi qua tập mới.
  - **Bảng Yue EQ trượt cạnh phải (~50% màn hình):** chỉnh trực tiếp 10 dải tần, Preset, Psycho Bass, LUFS, Tăng độ lớn và Âm vòm 3D ngay khi đang xem video (hoặc nhắc cài từ Kho nếu chưa có), đồng bộ với **Yue EQ `1.2.2`**.
- **PiP & Chạy nền:**
  - Đóng cửa sổ PiP (`X`) là dừng hẳn video thay vì tiếp tục phát ngầm.
  - Gia cố chạy nền khi tắt PiP và thoát ra màn hình chính (kể cả từ chế độ toàn màn hình); đồng bộ lại trạng thái icon khóa ban đầu trên trình phát.

---

## `v1.0.8`

Xem video toàn màn hình thật sự, trình tải xuống bền bỉ hơn, dấu trang có thư mục và đọc offline, cùng DNS bảo mật và Shields được nâng cấp.

- **Video toàn màn hình & Bộ điều khiển mới:**
  - Tự xoay theo chiều video (ngang/dọc), phủ kín tai thỏ/camera đục lỗ (Android 9–14) và tự trả lại hướng cũ khi thoát (có thể tắt trong *Cài đặt → Cử chỉ*).
  - Thanh điều khiển mới: tốc độ 0.5x–2x, nhấn giữ tua nhanh 2x, chụm hai ngón phóng to/thu vừa khung, khóa màn hình, xoay, PiP, tải video và giữ nguyên vuốt chỉnh sáng/âm lượng/tua.
- **Trình tải xuống & Bắt media:**
  - Tự tạm dừng chờ mạng/Wi‑Fi và tải tiếp khi có mạng lại; hỗ trợ **Lấy link mới** khi link hết hạn, ghi thẳng vào thư mục `Download` trên Android 11+, chia lại phần tải chậm, giới hạn số file tải cùng lúc (1–5) và tốc độ trên dữ liệu di động.
  - Hỗ trợ tạm dừng/tiếp tục video HLS (`m3u8`), sửa lệch âm thanh HLS khi ghép MP4, và tự tải + ghép video/audio DASH (ví dụ Bilibili) thành một file MP4.
  - Gộp các độ phân giải của cùng video kèm ảnh bìa, thời lượng, dung lượng, đặt tên theo tiêu đề trang và lọc bỏ clip quảng cáo theo quy tắc từ Yue Hub.
- **Dấu trang & Đọc sau:**
  - Hỗ trợ **Thư mục** (giữ nguyên khi nhập/xuất HTML), thanh **Yêu thích** trên tab mới, kéo để sắp xếp, biểu tượng trang web và lưu bài **Đọc sau offline** (nhấn giữ nút Đọc).
- **DNS bảo mật & Chặn quảng cáo (Shields):**
  - DNS hỗ trợ thêm `tls://` (DoT), máy chủ dự phòng, đo tốc độ hàng loạt và nhật ký 300 truy vấn gần nhất trong bộ nhớ.
  - Bổ sung bộ lọc **AdGuard Base + EasyList**, **Yue Hotfix** từ Yue Hub, bóc tracker ẩn (CNAME), thống kê chặn 7 ngày và xem nhanh/ẩn phần tử từ biểu tượng ổ khóa.
- **Giao diện & Tối ưu:**
  - Thêm thông báo nhanh **YueToast** đồng bộ giao diện toàn ứng dụng; chuyển icon launcher (API 24–25) sang WebP không mất dữ liệu (~6.04 MB APK).
- **Sửa lỗi:** Khắc phục tự chuyển chế độ máy tính khi xoay ngang trên điện thoại, lỗi độ sáng sau khi thoát toàn màn hình, lỗi tải file lớn (> 200 MB), crash khi tải HLS ở bản release và trạng thái tải bị kẹt khi đóng app đột ngột.

---

## `v1.0.7`

Giọng đọc Microsoft miễn phí cho Yue Voice, Yue EQ hiểu thiết bị âm thanh đang dùng, và hiệu ứng chuyển động mượt trên toàn ứng dụng.

- **Yue Voice 1.4.0 — Giọng Microsoft Edge miễn phí, không cần key:**
  - Bộ đọc Edge chạy ngay trong Yue (lõi Rust), hơn 300 giọng Neural: Hoài My, Nam Minh, Xiaoxiao, Jenny…
  - Chế độ **Tự động** chọn giọng theo ngôn ngữ của từng đoạn (Việt, Trung, Anh, Nhật, Hàn).
  - Tìm giọng, lọc theo ngôn ngữ, giọng yêu thích và nghe thử ngay trong cài đặt.
  - **Tô sáng từng từ** đúng lúc giọng đọc phát âm.
  - Đoạn kế tiếp được chuẩn bị sẵn trong lúc đang đọc nên chuyển đoạn liền mạch; tạm dừng rồi đọc tiếp không phải tải lại.
  - Khi mạng lỗi, Yue Voice dừng lại và hiện nút **Thử lại** hoặc **Đọc bằng giọng máy**; có thể bật tự đọc tạm bằng giọng máy.
  - Bỏ giọng Azure (không còn phải nhập key); key Azure cũ đã lưu được xóa.
  - Lưu ý: đây là dịch vụ trực tuyến không chính thức của Microsoft, giọng tiếng Việt đôi lúc chậm hoặc lỗi.
- **Yue EQ 1.2.1 — Hiểu thiết bị âm thanh đang dùng:**
  - Tự nhận loa ngoài, loa Bluetooth, tai nghe Bluetooth, tai nghe dây, DAC USB, HDMI và ô tô; tai nghe, DAC và ô tô giữ âm thanh nguyên bản, chỉ loa ngoài mới được tinh chỉnh. Có thể đánh dấu một thiết bị Bluetooth là loa.
  - **Âm lượng thông minh** theo chuẩn LUFS, bù trầm bổng khi nghe nhỏ.
  - Preset **Tự động** chọn kiểu nhạc, video hoặc giọng nói theo trang.
  - Bộ giới hạn true-peak, tăng độ lớn (+2,5 đến +10 dB) và 14 kiểu âm thanh vòm 3D kèm 7 kiểu phòng vang.
- **Chuyển động mượt trên toàn ứng dụng:**
  - **Vuốt lùi xem trước** (Android 13 trở lên): trang trượt theo ngón tay, kể cả trong các trang cài đặt.
  - Bảng và hộp thoại mở, đóng có hiệu ứng, kéo xuống để đóng; danh sách tab, thanh địa chỉ, thanh tìm kiếm và dịch trang đều có chuyển động.
- **Sửa lỗi:**
  - Thoát video toàn màn hình bị nhảy lên đầu trang (cả tab thường và tab ẩn danh).
  - Yue EQ có lúc không nhận ra tai nghe Bluetooth và coi là loa ngoài.

---

## `v1.0.6`

Hoàn thiện khung tiện ích mở rộng, ra mắt 2 tiện ích chính chủ của Yue, sắp xếp lại toàn bộ cài đặt và đưa Yue lên đảo động trên thanh trạng thái.

- **Ra mắt Yue Voice — Đọc truyện và báo:** Đọc to truyện chữ và bài báo bằng giọng có sẵn trên máy, hoặc giọng Microsoft Hoài My, Nam Minh khi nhập key Azure Speech của riêng bạn (gói F0 miễn phí 500.000 ký tự mỗi tháng). Tự sang chương mới, hẹn giờ tắt, tô sáng đoạn đang đọc, và tự chuyển về giọng của máy khi giọng Microsoft gặp lỗi.
- **Ra mắt Yue EQ — Âm thanh loa ngoài Honor:** 5 preset 10 băng tần cho loa ngoài (*Trầm Lực, Thanh Ca, Linh Tiêu, Hòa Tấu, Đàm Thoại*) cùng chế độ Tùy chỉnh, Psycho Bass làm dày tiếng trầm cho loa nhỏ, bộ giới hạn chống vỡ tiếng và tùy chọn tắt EQ riêng cho từng trang.
- **Hoàn thiện khung tiện ích mở rộng:**
  - Thanh **Tiện ích đang bật** ngay trong menu, kèm bảng riêng cho từng tiện ích: chạy lệnh trên trang hiện tại, xem cấu hình đã lưu và khôi phục mặc định.
  - Hiển thị icon riêng của tiện ích (`@icon`) và huy hiệu xác thực **Tiện ích chính chủ Yue**.
  - Trang **Chi tiết tiện ích** hiển thị mô tả tính năng riêng của từng tiện ích.
  - Tiện ích tự theo bảng màu, màu nhấn và chế độ sáng, tối đang dùng của Yue.
  - API giọng đọc `GM_tts` cho tiện ích, hỗ trợ đổi bộ đọc và mở nhanh cài đặt giọng nói Android.
- **Bảo mật:**
  - Vá lỗ hổng ở XHR cùng nguồn khiến một trang web có thể mượn cookie đăng nhập để đọc dữ liệu của trang khác.
  - Cách ly API tiện ích: trang web không còn đọc được dữ liệu tiện ích đã lưu (ví dụ key Azure) hay giả danh tiện ích; tiện ích chỉ gọi được các API `GM_*` đã khai báo trong `@grant`.
  - Không ghi nội dung đang đọc vào nhật ký hệ thống.
- **Đảo động trên thanh trạng thái:**
  - **Yue Voice lên đảo của mọi hãng:** khi đang đọc truyện, tên chương và tiến độ (đoạn x trên y) hiện ở viên nhạc của Honor Magic Capsule, Xiaomi HyperIsland, Samsung Now Bar, OPPO / OnePlus Fluid Cloud, vivo Origin Island và màn hình khóa. Điều khiển ngay trên đảo: phát, tạm dừng, đoạn trước, đoạn sau, kéo thanh tiến độ để nhảy đoạn.
  - **Đọc tiếp khi khóa màn hình:** Yue Voice không còn ngừng đọc khi tắt màn hình hoặc chuyển sang ứng dụng khác.
  - **Tiến độ tải xuống lên đảo** trên Android 16 trở lên (Live Updates): phần trăm hiện ngay trên thanh trạng thái.
  - Mục **Media › Đảo động trên thanh trạng thái**: bật/tắt và xem nhanh quyền Live Updates của hệ thống.
- **Trang cài đặt Thao tác mới**, gom mọi cử chỉ về một chỗ:
  - Cuộn trang: **Cuộn quán tính mượt** (mới), tự ẩn thanh công cụ, kéo để tải lại.
  - Vuốt: vuốt cạnh để lùi/tiến, cử chỉ trên video toàn màn hình.
  - Nhấn giữ: nút Home, nút Menu.
  - Phím cứng: **Phím âm lượng để lật trang** (mới), tự trả về chỉnh âm lượng khi đang phát âm thanh.
- **Tùy chọn mới:**
  - **Trang chủ cho nút Home:** chọn Trang tab mới của Yue hoặc một địa chỉ riêng.
  - **Luôn cho phép phóng to:** chụm hai ngón để phóng to cả trên trang chặn thu phóng.
  - **Giữ màn hình sáng** khi đọc truyện, đọc báo dài.
  - **Chặn video tự phát:** video và âm thanh chỉ chạy khi bấm phát.
- **Cài đặt gọn và khoa học hơn:**
  - Trang **Trang chủ & Tab mới** riêng (nút Home, logo, lối tắt, hình nền), tách khỏi Giao diện.
  - Duyệt web chia rõ: Tab & trang, Đọc & thu phóng, Dịch trang, Bản desktop & User-Agent, Ứng dụng ngoài.
  - Quyền riêng tư chia rõ: Bảo vệ khi duyệt, Mật khẩu, Xóa dữ liệu; bỏ các mục trùng với trang chính.
- **Sửa lỗi:**
  - Nút điều khiển trên thông báo phát nhạc/video bị tính hai lần (bấm +10s tua 20 giây, bấm Tiếp bỏ qua hai mục).
  - Nút Home ở bố cục mặc định không mở trang chủ đã chọn.
- **Yue Voice 1.3.3:** công bố phiên đọc lên đảo động và nhận lệnh điều khiển từ đảo và màn hình khóa.

> **Dành cho người viết tiện ích:** Nếu tiện ích có khai báo `@grant`, hãy khai báo đủ mọi API `GM_*` đang dùng (giống Tampermonkey). Tiện ích không khai báo `@grant` nào vẫn chạy như trước.

---

## `v1.0.5`

- Sửa lỗi không xóa được tiện ích mở rộng / dữ liệu tiện ích trong trang quản lý Tiện ích.
- Cải tiến XHR cùng nguồn (giữ cookie WebView, không gắn header nhận diện WebView ngoài ý muốn, pin đúng chứng chỉ SSL đã chấp nhận) giúp tải chương ổn định trên các trang đọc truyện như `103.82.20.93`.

---

## `v1.0.4`

- Sửa lỗi hộp thoại cập nhật OTA bị tràn màn hình khi dùng font chữ lớn, đảm bảo nút **Cập nhật** luôn hiển thị.
- Nâng cấp xử lý popup chuẩn Chrome: chặn mặc định kèm thông báo cho phép 1 chạm theo từng trang.

---

## `v1.0.3`

- **Chế độ Tablet & Máy gập (`>= 600dp`):** Tự động bật thanh Tab ngang trên đỉnh, tự tải web bản Máy tính và chia Cài đặt 2 cột trên màn hình lớn; tự thu gọn về giao diện điện thoại khi gập lại.
- **Thêm vào màn hình chính:** Ghim trực tiếp trang web ra màn hình chính Android từ **Lưu & Xuất trang** kèm nhận diện icon và đặt tên tùy chỉnh.
- **Nâng cấp Trình chuyển Tab & Độ hoàn thiện UI:** Làm mới thẻ Tab theo mỹ cảm **Yue (Nguyệt Sắc)** hỗ trợ 2 cột dọc, sửa lỗi góc thừa trên hộp thoại/thẻ tab, chạm ngoài để đóng thanh công cụ và thêm màn hình chào mừng lần đầu.
- **Cấu hình trang web & Tốc độ tải:** Bổ sung đầy đủ tùy chọn chuẩn trình duyệt (JavaScript, Pop-up, Bản máy tính mặc định, Do Not Track, Tải ảnh, WebRTC) và nạp thẳng bản Mobile khi không bật Desktop.

---

## `v1.0.2`

- **Trình tải xuống đa luồng trong nền:** Tải song song 4–8 luồng, tạm dừng/tiếp tục/lọc tệp và hiển thị tiến trình đầy đủ trên thanh thông báo.
- **Hệ sinh thái Tiện ích mở rộng hoàn chỉnh:** Bổ sung Kho tiện ích di động, trang Chi tiết tiện ích kèm nút dịch theo yêu cầu, hỗ trợ `GM_*`/`@require`/`@resource` và thực thi `document-start` xuyên CSP.
- **Kho mật khẩu & Tự động điền:** Mã hóa phần cứng `AndroidKeyStore AES-256-GCM`, nhập từ Chrome/Edge/Firefox/Bitwarden/KeePass, hỗ trợ dịch vụ tự động điền bên thứ 3.
- **Tinh chỉnh UI & Trải nghiệm duyệt web:** Cân đối lại 6 bố cục trình duyệt, 3 chế độ menu công cụ 20 nút, Trình chuyển Tab trực quan, tự ẩn thanh công cụ mượt hơn trên trang cuộn nội bộ và mở liên kết liền mạch.
- **Chính sách mã nguồn mở:** Áp dụng giấy phép `TP-NCCL-1.0` kèm `THIRD_PARTY_NOTICES.md`.
