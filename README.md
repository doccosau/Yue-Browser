# Yue Browser (`vn.tp.yue`) — by Tịch Phong

> Trình duyệt Android siêu nhẹ (**~6.72 MB** `arm64-v8a`), có trợ lý **A Yue AI** dùng key miễn phí của chính bạn, tải xuống đa luồng trong nền, phát video chạy nền & PiP mượt mà, tùy biến tinh gọn đa phong cách, kết hợp mỹ cảm cổ phong **Nguyệt (Trăng) × Hệ sinh thái Tịch Phong**.

[![GitHub Releases](https://img.shields.io/github/v/release/doccosau/Yue-Browser?display_name=tag&style=flat-square)](https://github.com/doccosau/Yue-Browser/releases)
[![Android MinSDK](https://img.shields.io/badge/Android-7.0%2B%20(API%2024--35)-0F766E?style=flat-square)](https://github.com/doccosau/Yue-Browser)
[![Core](https://img.shields.io/badge/Core-Kotlin%20%2B%20Rust%20(16%20KB%20ELF)-1E293B?style=flat-square)](rust/yue-core)
[![Zero Telemetry](https://img.shields.io/badge/Telemetry-Zero%20Firebase%20%2F%20GMS-047857?style=flat-square)](android/app/src/main/AndroidManifest.xml)

---

## Tính năng nổi bật

- **Siêu nhẹ & không phình to:** Dung lượng `arm64-v8a` chỉ **~6.72 MB** (giới hạn `<= 7.00 MB`), toàn bộ biểu tượng và minh họa vẽ bằng **SVG thuần** (0 emoji, 0 Compose/Material/Firebase/Play Services), hỗ trợ căn lề trang **16 KB ELF** chuẩn Android 15+.
- **Trợ lý A Yue AI (dùng key của bạn, ưu tiên gói miễn phí):**
  - Tự chọn model và đổi nguồn khi hết lượt giữa `Gemini`, `Groq`, `Mistral`, `OpenRouter :free`, `NVIDIA`; nhớ hạn mức từng model và báo giờ có lại lượt. `DeepSeek` có tính phí nên chỉ dùng khi bạn chọn. App không kèm sẵn key nào; key của bạn lưu trên máy.
  - Tóm tắt, dịch và hỏi đáp về trang đang mở kể cả trang dài, tìm web, **nghiên cứu nhiều nguồn** có dẫn nguồn, thời tiết, trí nhớ dài hạn và 12 kỹ năng tích hợp sẵn.
  - **Nhắc việc** bằng lời nói tự nhiên (parser giờ VN tự nhiên: *6 rưỡi sáng mai*, *7 giờ kém 15*, *nửa tiếng nữa*...), **theo dõi trang** (chương mới, còn hàng, đổi giá) chạy nền không tốn lượt AI, **lịch âm** chính xác tính ngay trên máy, **Macro 0-token** (có giao diện quản lý & sao lưu mã hóa), và **23 kỹ năng ký số** P-256 tự cập nhật từ Yue Hub (máy Honor, mua sắm, lịch âm, macro, hệ sinh thái Tịch Phong...).
  - **An toàn 100% với app ngân hàng VN / VNeID & Play Protect:** không dùng `AccessibilityService`, `NotificationListenerService`, `SYSTEM_ALERT_WINDOW`, mic chạy nền 24/7 hay `QUERY_ALL_PACKAGES`.
  - Gọi nhanh từ thanh công cụ, trang chủ, nút nổi, **Quick Settings Tile "Gọi A Yue"**, **Share Sheet "Hỏi A Yue"** (văn bản/liên kết/ảnh), **App Shortcuts** (`A Yue`, `Lịch âm`), **Deep Link `yue://ai|lunar|open|dl`** hoặc đặt làm trợ lý mặc định; hỗ trợ chế độ **Khi gọi A Yue** (nghe ngay / kèm màn hình / dịch màn hình), chip gợi ý theo ngữ cảnh trang, lệnh 0-token (**đèn pin, âm lượng %, media keys hệ thống, xem báo thức**) và câu dừng giọng nói lịch sự.
  - Cầu nối **Honor YOYO** offline **89 câu Việt → Trung** (ưu tiên khớp từ khóa dài nhất) kèm cập nhật nóng ký số P-256 `/yoyo-commands.json`; điều khiển **Tịch Phong Nhạc Quán** (phát nhạc, đài cá nhân, hàng chờ, xáo trộn/lọc trùng, playlist, EQ, chất lượng âm thanh, SoundCloud mini app, hẹn giờ tắt). Một số lệnh cần bản Nhạc Quán mới.
- **Giao diện Yue UI, Đồng bộ màu trang web & Trình chuyển Tab đa chế độ:**
  - 6 bố cục (*Yue UI Thanh nổi*, *Thanh đáy gọn*, *Thanh trên chuẩn*, *Hai tầng đối xứng*, *Cụm kép dưới đáy*, *Thanh tab ngang*), 3 chế độ menu công cụ cân đối 20 nút, 6 bảng màu (*Theo hệ thống, Sáng, Tối, AMOLED, Nguyệt Bạch, Mặc Lam*) và 5 màu nhấn cổ phong (*Thiên Thanh, Thanh Lam, Chu Sa, Phỉ Thúy, Tử Đằng*).
  - **Đồng bộ màu giao diện theo từng tab trang web** (tự thích ứng thanh trạng thái, điều hướng và thanh công cụ theo `theme-color` / nền đầu trang).
  - **Theme `.yth` & Kho giao diện:** cài 1 chạm bộ theme cổ phong *Tịch Phong*, tự tạo, nhập/xuất theme; hiệu ứng **Kính mờ (Frosted Glass)** trên thanh công cụ, trang chủ, menu và hộp thoại.
  - **Trình chuyển Tab 4 chế độ** (*Lưới 2 cột, Thẻ xếp dọc, Thẻ xếp ngang* có thu phóng phối cảnh & vuốt lên đóng tab, *Danh sách thu gọn*) cùng **hộp thoại SVG thống nhất** thay thế hoàn toàn popup hệ thống cũ.
- **Khiên chặn quảng cáo chuẩn Brave (`adblock-rust` + `ArcSwap`):**
  - Đóng gói sẵn FlatBuffers `shields.dat` (> 21.000 luật từ Brave, uBlock Origin `filters`/`quick-fixes`/`unbreak`, ABPVN, Peter Lowe, AdGuard Mobile) khởi động < 15 ms.
  - Tích hợp sẵn thư viện scriptlet uBlock Origin (`set-constant`, `json-prune`, `trusted-rpfr`, `trusted-replace-xhr-response`, `trusted-click-element`, `aopr`, `aeld`, `nostif`, `nowoif`, v.v.) và bộ lọc phần tử nâng cao (`:has-text`, `:upward`, `:matches-css`, `:remove()`).
  - Tách riêng bộ máy cho quy tắc thủ công của người dùng & *Chọn chặn phần tử trực quan*; tự động cập nhật bộ lọc nền mỗi 12 giờ.
  - **Chống nhảy trang khi bấm play:** trong 10 giây sau khi chạm trình phát, trang không thể mở cửa sổ, đẩy tab sang trang khác hay tự bấm link; lớp quảng cáo trong suốt bị gỡ để video chạy từ lần chạm đầu. Chặn nhầm thì có nút **Mở**, xem lại trong **Nhật ký chuyển trang**.
  - Script của Yue và tiện ích không chạy trong trang xác minh (Cloudflare, Turnstile, hCaptcha, reCAPTCHA, Arkose, DataDome).
- **Phát Video Chạy Nền, Hình trong hình (PiP) & Media Control hoàn chỉnh:**
  - Chặn quảng cáo YouTube chuyên sâu (`yt_ad_shield.js` lọc `adPlacements`/`adSlots` tại gốc và tua/ẩn quảng cáo), giữ luồng âm thanh & GPU surface ổn định không đen màn hình.
  - Hỗ trợ **PiP** cả toàn màn hình lẫn video nhúng với nút **Nghe nhạc nền (Headphones)** ngay trong cửa sổ nổi PiP.
  - Hiển thị **ảnh bìa (Artwork)** trên màn hình khóa & thanh thông báo, giữ đúng địa chỉ nguồn trang (ví dụ **`nhacquan.io.vn`** dù phát qua nguồn YouTube nhúng), và chạm thông báo quay lại đúng tab đang phát mà không tải lại trang.
- **DNS Bảo mật (DoH/DoT Dual-Stack IPv4 + IPv6):** Split-tunnel VPN nội bộ viết bằng Rust (`rustls`) hỗ trợ Cloudflare, Google, AdGuard DNS, Quad9, OpenDNS, CleanBrowsing hoặc máy chủ DoH tùy chỉnh; tự phản hồi `TCP RST|ACK` cổng DoT (853) tránh lỗi *DNS riêng tư không có kết nối mạng*, phát hiện xung đột Private DNS máy và ngắt/bật kết nối tức thì ngay trên công tắc ứng dụng.
- **Mở trang bị nhà mạng chặn:** nhận ra trang bị chặn (DNS giả hoặc cắt kết nối theo tên trang), hỏi một lần rồi mới mở. Chỉ trang đó đi qua proxy nhỏ ngay trên máy với DNS bảo mật; nội dung vẫn mã hóa từ máy tới trang. Bật/tắt trong *Cài đặt → Quyền riêng tư*.
- **Trình tải xuống đa luồng trong nền & Bắt media:** Tải đa luồng tăng tốc (1 / 4 / 8 luồng), chạy nền kèm thông báo tiến trình, hỗ trợ tạm dừng/tiếp tục/lọc tệp; bắt video/HLS/DASH, âm thanh, ảnh theo từng tab và giải mã HLS AES-128 sang `.mp4` ngay trong thư viện Rust.
- **Công cụ thiết thực cho người dùng Việt & Quốc tế:**
  - **Dịch trang tức thì** ngay trên giao diện trang (chuyển đổi 1 chạm giữa Bản dịch và Bản gốc cho 10 ngôn ngữ).
  - **Quét mã QR siêu nhẹ** (`Camera2` + Rust `rqrr`, hỗ trợ đèn pin, quét ảnh từ thư viện, ảnh cắt sát viền và mã QR nền tối).
  - **Chế độ máy tính (Desktop)** giả lập `navigator.userAgentData` + viewport `1120px`, đổi User Agent toàn cục/theo từng trang, xem mã nguồn trang, mở liên kết bằng ứng dụng đã cài trên máy (hỗ trợ YouTube / Morphe / ReVanced, **Tịch Phong Nhạc Quán**, Zalo, Shopee, MoMo).
  - **Hệ sinh thái Tịch Phong & Ủng hộ dự án (VietQR):** Trung tâm ứng dụng Tịch Phong (*Power Intelligence, Nhạc Quán, Honor Toolkit, 24 Tiết Khí, Tịch Phong Share, Theme Extractor*), tự kiểm tra phiên bản mới, kèm tạo mã VietQR & 1 chạm mở 15+ ứng dụng ngân hàng Việt Nam; **Trang Giới thiệu (About)** chuyên sâu trong Cài đặt.
  - **Quản lý Dấu trang & Lịch sử toàn màn hình**, **Tab Ẩn danh cô lập tiến trình riêng (`:incognito`)** với `FLAG_SECURE`, và **Song ngữ Việt / Anh**.
  - **Chế độ Đọc sách (Reader Mode)** trích xuất bài viết sạch sẽ với 3 nền (*Giấy sáng, Vàng dịu, Ban đêm*) và phóng to/thu nhỏ chữ tức thì.
  - **Xuất & Chia sẻ toàn diện:** Sao chép liên kết sạch 1 chạm (tại thanh địa chỉ, Site Info, Menu nhanh), **tạo & chia sẻ Mã QR ngoại tuyến**, in/lưu **PDF**, lưu trang **ngoại tuyến (.mht)**, chụp ảnh màn hình / **chụp cuộn toàn trang**, thu phóng cỡ chữ `50%–200%`.
  - **Tiện ích mở rộng & Kho tiện ích di động (`.user.js`):** Duyệt và cài đặt trực tiếp các tiện ích tối ưu cho di động qua Kho tiện ích tích hợp, xem trang Chi tiết kèm nút dịch theo yêu cầu, quản lý quyền/tệp phụ trợ (`@require`/`@resource`/`GM_*`) và thực thi `document-start` vượt CSP với nhân khớp URL trong Rust. Hai tiện ích chính chủ: **Yue Voice** (đọc trang bằng giọng tự nhiên) và **Yue EQ** (chỉnh âm thanh theo tai nghe/loa).
  - **Quyền từng trang web & Sửa Cookie:** Chặn kịch bản, chặn cửa sổ bật lên, ghi nhớ chế độ máy tính, quyền vị trí và xem/sửa/xóa Cookie trực tiếp, kèm **Bảng kiểm tra trang (Web Inspector)** và **Cử chỉ vuốt video toàn màn hình** (độ sáng, âm lượng, tua).
  - **Kho mật khẩu mã hóa phần cứng (`AndroidKeyStore AES-256-GCM`) & Sao lưu toàn bộ:** Bảo vệ bằng khóa màn hình trước khi xem/sao chép; xuất/khôi phục toàn bộ cài đặt, dấu trang và xuất/nhập dấu trang chuẩn `.html` tương thích Chrome/Firefox/Via.

---

## Cơ chế Cập nhật OTA qua GitHub Releases

Yue tích hợp sẵn trình cập nhật OTA ([`YueOtaUpdater.kt`](android/app/src/main/java/vn/tp/yue/ota/YueOtaUpdater.kt)) kiểm tra trực tiếp từ **GitHub Releases** (`doccosau/Yue-Browser`):

1. **Tự động & Thủ công:** Kiểm tra phiên bản mới định kỳ mỗi 24 giờ khi mở app (có thể tắt trong Cài đặt) hoặc bấm **Cài đặt → Giới thiệu về Yue → Kiểm tra cập nhật**.
2. **Chọn đúng kiến trúc CPU:** Tự chọn tệp APK khớp `Build.SUPPORTED_ABIS` (`arm64-v8a`) từ mục `assets` của bản phát hành mới nhất.
3. **Kiểm định an toàn 3 lớp trước khi cài đặt:**
   - Chỉ tải qua `HTTPS` từ tên miền hợp lệ của GitHub.
   - Kiểm tra **SHA-256** (khớp với `digest` từ GitHub API hoặc tệp `SHA256SUMS.txt` đi kèm release).
   - So khớp **Package ID (`vn.tp.yue`)**, chặn hạ cấp (`versionCode`), và đối chiếu **chứng chỉ ký APK (Signing Certificate SHA-256)** khớp với bản đang cài trên máy trước khi gọi bộ cài Android.

---

## Kiến trúc mã nguồn

```text
yue-browser/
├── VERSION                          # Phiên bản đồng bộ toàn dự án (ví dụ: 1.1.6 -> 10106)
├── .github/workflows/android.yml    # CI chạy tay: build Rust + Gradle + 10-Gate, xuất APK dạng artifact
├── scripts/
│   ├── generate_launcher_icons.py   # Sinh bộ icon Nguyệt Quỹ cho 5 mật độ + Adaptive Monochrome
│   ├── build_rust_core.py           # Biên dịch libyue_core.so (cargo-ndk, căn lề 16 KB ELF)
│   ├── player_guard_test_server.py  # Trang giả lập các chiêu nhảy trang để thử trên máy ảo
│   └── verify_yue_apk.py            # Bộ kiểm định chất lượng 10 cổng bắt buộc
├── cloudflare-worker/               # Yue Hub: kho tiện ích, kho theme, bộ lọc hotfix, danh mục model AI
├── extensions/                      # Yue Voice & Yue EQ (.user.js)
├── themes/                          # Bộ theme .yth chính thức
├── landing/                         # Trang giới thiệu & tài liệu nhà phát triển (GitHub Pages)
├── rust/yue-core/src/               # Thư viện lõi bản địa (JNI -> libyue_core.so)
│   ├── adblock_engine.rs            # adblock-rust + ArcSwap + FlatBuffers snapshot + PermissionMask
│   ├── scriptlets.rs                # Thư viện scriptlet uBO + redirect surrogates
│   ├── ai_core/                     # Mã hóa key AI, đọc luồng trả lời, xử lý văn bản cho A Yue
│   ├── edge_tts/                    # Đọc giọng nói tự nhiên cho Yue Voice
│   ├── net_bypass.rs                # Proxy nội bộ mở trang bị nhà mạng chặn (DoH + tách ClientHello)
│   ├── dns_vpn/                     # Tun DNS parser IPv4/IPv6 + DoH/DoT connection pool (rustls)
│   ├── hls/                         # Trình phân tích & tải HLS + giải mã AES-128
│   ├── media_sniffer.rs             # Phân loại đa phương tiện thông minh
│   ├── qr_scanner.rs                # Bộ giải mã QR 3 lượt trên rqrr
│   ├── userscripts.rs               # Phân tích header & so khớp URL chuẩn Userscript
│   └── url_engine.rs                # Chuẩn hóa URL WHATWG, dọn tham số theo dõi, kiểm tra SSRF
└── android/app/src/main/java/vn/tp/yue/
    ├── ai/                          # A Yue: điều phối model, hạn mức, công cụ, giọng nói, cầu nối Nhạc Quán
    ├── core/                        # YueBrowserActivity, TabManager, YuePlayerGuard, YuePageGuard, YueNetBypass
    ├── data/                        # YueDbHelper (v13), YueDataProvider, YueBackupManager, YuePasswordVault
    ├── dns/                         # YueDnsVpnService, YueSecureDnsActivity
    ├── downloads/                   # DownloadCoordinator, YueDownloadService, LinkRefresher, SpeedLimiter
    ├── ecosystem/                   # YueEcosystemPage, EcosystemOtaChecker, YueDonatePage, VietQrGenerator
    ├── media/                       # BackgroundMediaController, YueVideoGestureOverlay, PipController, YueCinemaActivity
    ├── ota/                         # YueOtaUpdater (GitHub Releases OTA)
    ├── qr/                          # YueQrScannerActivity, QrMatrixEncoder
    ├── shields/                     # ShieldsManager, YueShieldsActivity, ElementBlocker
    ├── userscripts/                 # YueUserscriptEngine, YueExtensionsStoreActivity, YueEdgeTts, UserscriptAssetStore
    └── ui/                          # YueTheme, YueThemeEngine, YueAiChatActivity, YueAuroraView, YueTabSwitcherView, YueSettingsActivity
```

---

## Hướng dẫn Build từ mã nguồn

### Yêu cầu môi trường
- **JDK 17** (`JAVA_HOME`)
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

# 3. Đóng gói Release APK (R8 full minify + resource shrink)
cd android
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew assembleRelease --no-daemon

# 4. Chạy bộ kiểm định 10 cổng chất lượng
cd ..
python3 -B scripts/verify_yue_apk.py
```

### Phát hành phiên bản mới (Build trực tiếp trên máy & Upload GitHub Release)

1. Cập nhật số phiên bản trong tệp `VERSION` (ví dụ `1.1.6`) rồi build + kiểm định + đóng gói thư mục `dist/`:
   ```bash
   cd android && JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew assembleRelease --no-daemon
   cd .. && python3 -B scripts/verify_yue_apk.py
   VER=$(cat VERSION | tr -d '[:space:]')
   mkdir -p dist
   cp android/app/build/outputs/apk/release/app-arm64-v8a-release.apk "dist/Yue-${VER}-arm64-v8a.apk"
   (cd dist && sha256sum "Yue-${VER}-arm64-v8a.apk" > SHA256SUMS.txt)
   ```
2. Commit thay đổi và đẩy tag `v1.1.6` lên GitHub:
   ```bash
   git add -A
   git commit -m "Release v1.1.6"
   git tag -a v1.1.6 -m "Release v1.1.6"
   git push origin main --tags
   ```
3. Mở trang **Releases** trên GitHub cho tag vừa tạo và đính kèm 2 tệp `dist/Yue-<VER>-arm64-v8a.apk` và `dist/SHA256SUMS.txt` để người dùng Yue nhận OTA trực tiếp trong ứng dụng.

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
