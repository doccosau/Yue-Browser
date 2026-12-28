# Yue Browser (`vn.tp.yue`) — by Tịch Phong

> Trình duyệt Android siêu nhẹ (**`7.00 MB`** `arm64-v8a`), tích hợp **Yue Pro Player**, tải video đa luồng hỗ trợ **YouTube 2K–8K**, trợ lý **A Yue AI** dùng key miễn phí của chính bạn, phát nền & PiP mượt mà, kết hợp mỹ cảm cổ phong **Nguyệt (Trăng) × Hệ sinh thái Tịch Phong**.

[![GitHub Releases](https://img.shields.io/github/v/release/doccosau/Yue-Browser?display_name=tag&style=flat-square)](https://github.com/doccosau/Yue-Browser/releases)
[![Android MinSDK](https://img.shields.io/badge/Android-7.0%2B%20(API%2024--35)-0F766E?style=flat-square)](https://github.com/doccosau/Yue-Browser)
[![Core](https://img.shields.io/badge/Core-Kotlin%20%2B%20Rust%20(16%20KB%20ELF)-1E293B?style=flat-square)](rust/yue-core)
[![Zero Telemetry](https://img.shields.io/badge/Telemetry-Zero%20Firebase%20%2F%20GMS-047857?style=flat-square)](android/app/src/main/AndroidManifest.xml)

---

## Tính năng nổi bật (`v1.2.7`)

- **Siêu nhẹ & không phình to:** Dung lượng `arm64-v8a` chỉ **`7.00 MB`** (trần kiểm định `<= 8.00 MB`, `195` tệp Kotlin), toàn bộ biểu tượng vẽ bằng **SVG thuần** (0 emoji, 0 ExoPlayer/Compose/Material/Firebase/Play Services, `0` `addJavascriptInterface`), căn lề trang **16 KB ELF** chuẩn Android 15+.
- **Trình phát video Yue Pro Player & Tối ưu YouTube (0 extension cần cài):**
  - Phủ giao diện **Yue Pro Player** 3 tầng kính khói đen đồng bộ theo theme lên lõi `<video>` WebView (tương thích YouTube Mobile/Desktop, Bilibili, VKVideo, Video.js, Plyr, JW Player, ArtPlayer, DPlayer và HTML5 `<video controls>`).
  - **Scrubber & Cử chỉ vuốt mượt:** `48dp` vùng chạm, hiển thị buffer thật, vạch chương, lặp A–B, heatmap, tua mịn `0.25×`; vuốt tua xem trước HUD và gửi 1 lệnh `SEEK_BY` duy nhất khi thả tay (chống nhảy về đầu trên `vkvideo.ru` và iframe).
  - **Bảng cài đặt 2 tầng gọn mắt:** Chất lượng (mở khóa **2K / 4K / 5K / 8K** với tự hạ dần khi giật hoặc chọn tay), Tốc độ (`−/+/slider` + lưới 3×3), **Phụ đề YouTube gọn & căn giữa tự động**, **Đổi luồng âm thanh / Lồng tiếng AI YouTube** (tự hiện khi có từ `2` luồng), Tỷ lệ khung hình (`Vừa khung / Lấp đầy / Kéo giãn / 16:9 / 4:3 / 21:9`), Hẹn giờ tắt, Lặp A–B, Chương, Màn hình & thông số stream 2×2.
  - **Inline Capsule dọc** 8 nút thiết yếu, giữ đúng chiều dọc khi thoát fullscreen nếu máy tắt tự xoay, hỗ trợ **PiP** kèm nút nghe nền và **Ảnh bìa (Artwork)** trên màn hình khóa (giữ đúng nguồn trang, chạm thông báo quay lại đúng tab).
  - **Cụm Tối ưu YouTube (`Cài đặt → Phát nền`):** mặc định bật *Tự bỏ qua "Tiếp tục xem?"* và *Ẩn banner "Mở ứng dụng"*; tùy chọn **Luôn ưu tiên âm thanh gốc** (chặn lồng tiếng AI), **Nhớ tốc độ phát mặc định**, **Mở Shorts dạng video thường**, **Ẩn kệ Shorts / bình luận / đề xuất**, *SponsorBlock* (ẩn danh tiền tố SHA-256 4 ký tự) và *Return YouTube Dislike* (mặc định tắt).
- **Tải xuống đa luồng toàn cầu & Bắt media thông minh:**
  - **YouTube (`GoogleVideoChunker` + `YueYtSolver`):** giải mã `sig`/`n` ngay trên máy qua `WebViewCompat.addWebMessageListener` (Unlicense `yt-dlp/ejs`, 0 legacy JS bridge), hỗ trợ **240p → 4320p (8K)** (H.264 tới 1080p, AV1 Android 10+ / HEVC cho 2K–8K) và cắt mảnh **`8 MB` `&range=`** tải **`4–6` luồng song song**.
  - **Mọi CDN có chữ ký** (Facebook, Instagram, Threads, Bilibili, TikTok, Douyin, Xiaohongshu, S3, CloudFront, R2): mở 1 `GET` duy nhất kèm `Range: bytes=0-1048575` (**0 HEAD probe, 0 byte thừa**) rồi tự nâng cấp phần còn lại sang đa luồng (`206 >= 2 MB`), vẫn giữ 1 luồng cho web trung gian 1 lần.
  - Ghi thẳng **`MediaStore.Downloads`** kèm kiểm tra dung lượng `StatFs`, **tự nối tải 5 phút** khi đổi Wi-Fi ↔ 4G, nhận diện magic-byte, tải **HLS (tới `20.000` segment, AES-128, `#EXT-X-MAP BYTERANGE`, `strip_ts_disguise`)** & **DASH `.mpd`** (mux MP4 trần `3.9 GB`), hỗ trợ `FacebookExtractor` (IG/Threads, `dash_manifest`) và `m.bilibili.com`, nút **Hủy** ngay trên thông báo.
- **Trợ lý A Yue AI (dùng key của bạn, ưu tiên gói miễn phí):**
  - Tự chọn model và failover giữa `Gemini`, `Groq`, `OpenRouter :free`, `FreeAI (Free Auto)`, `NVIDIA NIM`, `Mistral` (kèm thống kê tốc độ thực tế TTFT). `DeepSeek` chỉ dùng khi bạn tự chọn. Key lưu mã hóa trên máy; app không kèm sẵn key nào.
  - Tóm tắt, dịch, hỏi đáp trang dài, **nghiên cứu nhiều nguồn**, **kiểm chứng câu trả lời (`YueAnswerCheck`)** với trích dẫn `[n]` từ `groundingMetadata` và đánh dấu số liệu chưa xác minh, múi giờ VN mặc định.
  - **Lên lịch tác vụ tự động (`JobScheduler`)** kiểu ChatGPT (1 lần hoặc lặp hàng ngày/tuần/tháng, lưu toàn bộ kết quả vào phiên chat thật), **nhắc việc tự nhiên**, **theo dõi trang nền**, **lịch âm** tính offline, **Macro 0-token**, và **24 kỹ năng ký số P-256** tự cập nhật từ Yue Hub — gồm **`vn_live_data`** (giá vàng SJC/DOJI/PNJ, xăng dầu Petrolimex, tỷ giá ER-API, chứng khoán VNDirect, crypto Binance).
  - **Giọng đọc Gemini 3.8 TTS:** lõi dùng chung giữa A Yue & Yue Voice (`speechMetadata.style`, bóc RIFF/WAVE sạch, phong cách **`tvb_south` miền Nam lồng tiếng HK/Trung**, gộp đoạn giảm 4×–6× lượt gọi, cache PCM RAM, cooldown `429`).
  - **An toàn 100% với app ngân hàng VN / VNeID & Play Protect:** không `AccessibilityService`, không `NotificationListenerService`, không `SYSTEM_ALERT_WINDOW`, không mic nền 24/7, không `QUERY_ALL_PACKAGES`, `android:allowBackup="false"`.
  - Gọi nhanh qua **Quick Settings Tile**, **Share Sheet "Hỏi A Yue"**, **App Shortcuts**, **Deep Link `yue://ai|lunar|open|dl`**, cầu nối **Honor YOYO** offline (`89` câu Việt → Trung) và **YueBridge `v4`** điều khiển đầy đủ **Tịch Phong Nhạc Quán** (`vn.io.nhacquan`, nút *Mở bằng Nhạc Quán* hiện ngay khi xem YouTube ở Cài đặt phát, Menu, Chia sẻ và Ổ khóa).
- **Khiên chặn quảng cáo Brave (`adblock-rust` + `ArcSwap`) & Bảo mật:**
  - Đóng gói sẵn FlatBuffers `shields.dat` (`~1.35 MB`, > 21.000 luật Brave, uBlock Origin, ABPVN, Peter Lowe, AdGuard Mobile) khởi động < 15 ms, thư viện scriptlet uBO, lọc phần tử nâng cao, tự cập nhật nền mỗi 12 giờ.
  - **Chống nhảy trang khi bấm play (`YuePlayerGuard`)**, **`YueJumpGuard`** chặn mở app/site ngoài ý muốn, không can thiệp trang xác minh (Cloudflare/Turnstile/hCaptcha/reCAPTCHA/Arkose/DataDome).
  - **Popup đăng nhập OAuth (`Đăng nhập bằng Google`):** thăm dò ẩn `2.5s` cho nút `<button>` (Grab Express, Shopee, Canva, ChatGPT...), tự mở popup OAuth/đăng nhập hợp lệ, tự đóng nếu là quảng cáo và hỏi 1 lần với popup lạ.
  - **Bảo mật trình duyệt:** bật **Safe Browsing** mặc định, ghim `(host -> leafCertSha256)` khi gặp lỗi SSL, cảnh báo ô mật khẩu/thẻ `http://` (**`YueInsecureField`**), cảnh báo `onReceivedHttpAuthRequest`, xóa cookie đầy đủ cờ `HttpOnly`/`SameSite=None`/`__Host-`, Tab Ẩn danh cô lập tiến trình `:incognito` (`FLAG_SECURE`, `excludeFromRecents="true"`).
  - **DNS Bảo mật (DoH/DoT Dual-Stack IPv4 + IPv6)** viết bằng Rust (`rustls`) và **Mở trang bị nhà mạng chặn (`net_bypass.rs`)** ưu tiên `[Split::Records, Split::Segments]` (~0.1–0.5s), hỗ trợ thêm/xóa lẻ từng tên miền trong *Cài đặt → Quyền riêng tư*.
- **Giao diện Yue UI, Silk Motion & Quản lý bộ nhớ:**
  - 6 bố cục (gồm chế độ thanh **"Ẩn hẳn"** kèm tay nắm `YueBarsHandle`), 6 bảng màu, 5 màu nhấn, đồng bộ màu theo trang web, **theme `.yth`** & **Kính mờ (`Frosted Glass` theo chất Tịch Phong Sương Vân)** trên thanh công cụ, NTP, menu và hộp thoại.
  - **Yue Silk Motion & vuốt mượt:** đường cong `SILK_GLIDE` / `SOFT_SPRING`, `rubberBand()`, `tabTransition()` GPU layer; vuốt ngang thanh địa chỉ đổi tab 1:1, kéo dọc mở dải tab live, hoàn tác đóng tab `5s`, tìm kiếm tab bỏ dấu + thumbnail + huy hiệu `"Ngủ"`, sắp xếp/ẩn hiện công cụ trong SiteCardMenu.
  - **`YueMemoryGuard`** tự giới hạn số tab sống theo RAM (`2 / 3 / 4–6`) và ngủ tab rỗi sau 30 phút; **`YueCacheJanitor`** dọn thông minh mỗi 12h; **`YueReadingPositions`** & **`YueContinueWatching`**; **`YueCrashLog`**; Clear Data lọc theo mốc thời gian.
- **Công cụ thiết thực, Kho mật khẩu & Sao lưu mã hóa `.yuebak`:**
  - **Dịch trang tức thì** **12 ngôn ngữ** (thêm `zh-TW`, `id`, 2 endpoint `gtx` → `clients5`, xuyên shadow root & iframe cùng nguồn).
  - **Chế độ Đọc sách** (3 nền, tải ảnh thật & đọc trực tiếp), **Quét & tạo mã QR** (`Camera2` + Rust `rqrr`), **Thư viện trang ngoại tuyến `.mht`** (path-jail), **PDF**, **Chụp cuộn toàn trang**, **Web Inspector**, **Chế độ máy tính**, **Quyền từng trang & sửa Cookie**, **Song ngữ Việt / Anh (`1649` chuỗi đồng bộ)**.
  - **Kho mật khẩu mã hóa phần cứng** (`AndroidKeyStore AES-256-GCM`, fail-closed khóa màn hình, tùy chọn **`BiometricPrompt` `CryptoObject` (`v3:`)** API 28+).
  - **Sao lưu & Khôi phục v2 (`.yuebak`):** định dạng `yue_backup_v2` (tương thích `v1`) gồm cài đặt, lịch sử (`500`), thư mục dấu trang (`.html`), 26 thiết lập A Yue, bộ nhớ/kỹ năng/nhắc việc/chat/tab; tùy chọn sao lưu **API key A Yue & Cookie WebView** trong container mã hóa Rust **`YUEB1`** (`PBKDF2-HMAC-SHA256` 210.000 vòng + `ChaCha20-Poly1305`).
  - **Kho tiện ích mở rộng (`.user.js`):** 2 tiện ích chính chủ đi kèm 0 byte trong APK:
    - **Yue Voice `v1.5.1`:** đọc truyện/báo tự nhiên, dùng chung API key Gemini của A Yue (không lộ raw key vào WebView JS, khóa quyền `sourceUrl` chính chủ), gộp đoạn tiết kiệm quota.
    - **Yue EQ `v1.3.0`:** GEQ 5/10/13/21 băng, Parametric EQ 4 băng, 3-band Multiband Compressor (MBC), Dry Mix, Cân bằng L/R, Limiter, Surround, Nhập/Xuất JSON (`.yueeq.json` / `.xeq.json`).
  - **Hệ sinh thái Tịch Phong & VietQR:** trung tâm ứng dụng Tịch Phong, tự kiểm tra phiên bản mới, hỗ trợ tạo mã VietQR cho 15+ ngân hàng VN.

---

## Cơ chế Cập nhật OTA qua GitHub Releases

Yue tích hợp sẵn trình cập nhật OTA ([`YueOtaUpdater.kt`](android/app/src/main/java/vn/tp/yue/ota/YueOtaUpdater.kt)) và tác vụ nền [`YueUpdateJob.kt`](android/app/src/main/java/vn/tp/yue/ota/YueUpdateJob.kt) (chu kỳ 12 giờ) kiểm tra trực tiếp từ **GitHub Releases** (`doccosau/Yue-Browser`):

1. **Tự động & Thủ công:** Kiểm tra định kỳ nền (có thể tắt trong Cài đặt) hoặc bấm **Cài đặt → Giới thiệu về Yue → Kiểm tra cập nhật**.
2. **Chọn đúng kiến trúc CPU:** Tự chọn APK khớp `Build.SUPPORTED_ABIS` (`arm64-v8a`) từ `assets` của bản phát hành mới nhất.
3. **Kiểm định an toàn 3 lớp trước khi cài đặt:**
   - Chỉ tải qua `HTTPS` từ tên miền hợp lệ của GitHub (siết prefix URL).
   - Kiểm tra **SHA-256** (khớp `digest` từ GitHub API hoặc tệp `SHA256SUMS.txt`).
   - So khớp **Package ID (`vn.tp.yue`)**, chặn hạ cấp (`versionCode`), và đối chiếu **chứng chỉ ký APK (Signing Certificate SHA-256)** khớp với bản đang cài trên máy.

---

## Kiến trúc mã nguồn

```text
yue-browser/
├── VERSION                          # Phiên bản đồng bộ toàn dự án (1.2.7 -> 10207)
├── .github/workflows/android.yml    # CI chạy tay: build Rust + Gradle + 10-Gate
├── scripts/
│   ├── generate_launcher_icons.py   # Sinh bộ icon Nguyệt Quỹ (5 mật độ + Adaptive Monochrome)
│   ├── build_rust_core.py           # Biên dịch libyue_core.so (cargo-ndk, căn lề 16 KB ELF)
│   ├── push_worker_rules.py         # Đẩy luật hotfix / sniff lên Yue Hub KV
│   ├── sign_ai_skills.py            # Ký P-256 danh mục kỹ năng A Yue
│   ├── sign_yoyo_commands.py        # Ký P-256 cầu nối Honor YOYO
│   ├── player_guard_test_server.py  # Trang giả lập chống nhảy trang khi bấm play
│   └── verify_yue_apk.py            # Bộ kiểm định chất lượng 10 cổng bắt buộc
├── cloudflare-worker/               # Yue Hub: kho tiện ích, theme, hotfix, AI manifest & 24 skills
├── extensions/                      # Yue Voice v1.5.1 & Yue EQ v1.3.0 (.user.js)
├── themes/                          # Bộ theme .yth chính thức (gồm Frosted Glass v1.0.5)
├── landing/                         # Trang giới thiệu (GitHub Pages)
├── rust/yue-core/src/               # Thư viện lõi bản địa (JNI -> libyue_core.so)
│   ├── adblock_engine.rs            # adblock-rust + ArcSwap + FlatBuffers snapshot
│   ├── scriptlets.rs                # Thư viện scriptlet uBO + redirect surrogates
│   ├── ai_core/                     # Container YUEB1 (PBKDF2 + ChaCha20-Poly1305), SSE, text
│   ├── edge_tts/                    # Đọc giọng nói tự nhiên Microsoft Edge
│   ├── mp3_enc.rs                   # Nén MP3 cho giọng đọc
│   ├── net_bypass.rs                # Proxy nội bộ vượt chặn DPI/SNI (DoH + Split::Records)
│   ├── dns_vpn/                     # Tun DNS parser IPv4/IPv6 + DoH/DoT pool (rustls)
│   ├── hls/                         # Parser & tải HLS (20k segments, AES-128, BYTERANGE)
│   ├── media_sniffer.rs             # Phân loại đa phương tiện thông minh
│   ├── qr_scanner.rs                # Giải mã QR 3 lượt (rqrr)
│   ├── userscripts.rs               # Phân tích header & khớp URL chuẩn Userscript
│   └── url_engine.rs                # Chuẩn hóa URL WHATWG, lọc tracking, kiểm tra SSRF
└── android/app/src/main/
    ├── assets/                      # js/ (bg_play_bridge, shields_bootstrap, page_translate), ytsolver/
    └── java/vn/tp/yue/
        ├── ai/                      # A Yue: router, quota, FreeAI, Gemini 3.8 TTS, YueAnswerCheck, Nhạc Quán
        ├── core/                    # YueBrowserActivity, TabManager, YueNetBypass, YueTranslator, YueMemoryGuard
        ├── data/                    # YueDbHelper (v15), YueBackupManager (v2), YuePasswordVault (v3), OfflinePages
        ├── dns/                     # YueDnsVpnService, YueSecureDnsActivity
        ├── downloads/               # YueDownloadService, GoogleVideoChunker, YueDash, YueNetRetry, YueFileType
        ├── ecosystem/               # YueEcosystemPage, EcosystemOtaChecker, YueDonatePage, VietQrGenerator
        ├── media/                   # YueVideoGestureOverlay, YuePlayerOptionsSheet, YouTubeExtractor, YueYtSolver, YueYoutubeTweaks
        ├── nativecore/              # Cầu nối JNI Rust
        ├── ota/                     # YueOtaUpdater, YueUpdateJob
        ├── qr/                      # YueQrScannerActivity, QrMatrixEncoder
        ├── shields/                 # ShieldsManager, YueShieldsActivity, ElementBlocker
        ├── userscripts/             # YueUserscriptEngine, YueExtensionsStoreActivity, YueGeminiTts, YueGoogleTtsUtils
        └── ui/                      # YueTheme, YueMotion (Silk), YueToolbarSwipeController, YueBarsHandle, YueSettingsActivity
```

---

## Hướng dẫn Build từ mã nguồn

### Yêu cầu môi trường
- **JDK 17** (`JAVA_HOME` — lưu ý JDK 25 không tương thích Gradle 8.11.1)
- **Android SDK** (`compileSdk 35`, `NDK 27.0.12077973`)
- **Rust toolchain** (`rustup target add aarch64-linux-android`) + `cargo-ndk`
- **Python 3**

### Các bước build & kiểm định

```bash
# 1. Sinh biểu tượng ứng dụng
python3 -B scripts/generate_launcher_icons.py

# 2. Chạy unit test & biên dịch nhân Rust (căn lề 16 KB)
cd rust/yue-core && cargo test --lib && cd ../..
python3 -B scripts/build_rust_core.py --abis arm64-v8a

# 3. Chạy unit test Kotlin & đóng gói Release APK (R8 full minify + resource shrink)
cd android
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew :app:testDebugUnitTest :app:assembleRelease --no-daemon

# 4. Chạy bộ kiểm định 10 cổng chất lượng
cd ..
python3 -B scripts/verify_yue_apk.py android/app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

### Phát hành phiên bản mới (Build máy local & Upload GitHub Release)

1. Cập nhật phiên bản trong `VERSION` (ví dụ `1.2.7`), build + kiểm định + đóng gói `dist/`:
   ```bash
   cd android && JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew assembleRelease --no-daemon
   cd .. && python3 -B scripts/verify_yue_apk.py android/app/build/outputs/apk/release/app-arm64-v8a-release.apk
   VER=$(cat VERSION | tr -d '[:space:]')
   mkdir -p dist
   cp android/app/build/outputs/apk/release/app-arm64-v8a-release.apk "dist/Yue-${VER}-arm64-v8a.apk"
   (cd dist && sha256sum "Yue-${VER}-arm64-v8a.apk" > SHA256SUMS.txt)
   ```
2. Commit thay đổi và đẩy tag lên GitHub:
   ```bash
   git add -A
   git commit -m "Release v1.2.7"
   git tag -a v1.2.7 -m "Yue Browser v1.2.7"
   git push origin main v1.2.7
   ```
3. Mở trang **Releases** trên GitHub cho tag vừa tạo và đính kèm `dist/Yue-<VER>-arm64-v8a.apk` cùng `dist/SHA256SUMS.txt` để người dùng Yue nhận OTA trực tiếp.

> **Lưu ý về chữ ký APK cho OTA:** Bản phát hành đọc keystore release cố định từ `android/local.properties` (`yue.storeFile`, `yue.storePassword`, `yue.keyAlias`, `yue.keyPassword`) hoặc biến môi trường (`YUE_KEYSTORE_PATH`, `YUE_KEYSTORE_PASSWORD`, `YUE_KEY_ALIAS`, `YUE_KEY_PASSWORD`) — tuyệt đối không commit tệp `.jks` lên repo — giúp mọi bản cập nhật OTA giữ nguyên một chứng chỉ ký duy nhất.

---

## Nhật ký thay đổi

Xem chi tiết lịch sử các phiên bản tại [CHANGELOG.md](CHANGELOG.md) hoặc trang [GitHub Releases](https://github.com/doccosau/Yue-Browser/releases).

---

## Giấy phép & Phát triển

Mã nguồn Yue Browser được phát hành miễn phí bởi **Tịch Phong (DCS)** dưới giấy phép chuẩn mã nguồn mở quốc tế **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**, kết hợp với chính sách thương hiệu riêng tại **[TRADEMARK.md](TRADEMARK.md)**:

- **Mã nguồn mở chuẩn OSI (`GPL-3.0`)**: Tự do sử dụng, kiểm chứng, học tập và sửa đổi. Mọi bản fork/sửa đổi khi phân phối **bắt buộc phải mở toàn bộ mã nguồn** theo đúng `GPL-3.0`, không được đóng nguồn hay chèn SDK theo dõi ẩn.
- **Thương hiệu, Mỹ thuật & Hạ tầng (`All Rights Reserved`)**: Mọi bản fork/clone bắt buộc phải xóa và thay thế tên **Yue Browser / A Yue / Tịch Phong / DCS**, package ID `vn.tp.yue`, bộ icon Nguyệt Quỹ, bộ ảnh nền WebP Cổ Phong độc quyền trong `themes/` và backend riêng (`*.tichphong.workers.dev`) — xem chi tiết tại [TRADEMARK.md](TRADEMARK.md).
- **Theme `.yth` & Extension `.user.js` cộng đồng**: Là tác phẩm độc lập, **không** bị ép theo `GPL-3.0` (tác giả tự do chọn giấy phép riêng).
- **Lưu ý phân biệt**: Yue Browser là trình duyệt Android độc lập của hệ sinh thái Tịch Phong (DCS), không liên kết với các dự án phần mềm khác tình cờ chứa từ *"Yue"*.

Chi tiết ghi công thư viện mã nguồn mở và bộ lọc cộng đồng xem tại [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Kho mã nguồn chính thức: [github.com/doccosau/Yue-Browser](https://github.com/doccosau/Yue-Browser)
