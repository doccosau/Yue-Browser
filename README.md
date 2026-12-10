# Yue Browser (`vn.tp.yue`) — by Tịch Phong

> Trình duyệt Android siêu nhẹ (**~4.8 MB** `arm64-v8a`), tốc độ cao, phát video chạy nền & PiP mượt mà như Brave, tùy biến tinh gọn như Via, kết hợp mỹ cảm cổ phong **Nguyệt (Trăng) × Tịch Phong Ecosystem × MagicOS 11**.

[![GitHub Releases](https://img.shields.io/github/v/release/doccosau/Yue-Browser?display_name=tag&style=flat-square)](https://github.com/doccosau/Yue-Browser/releases)
[![Android MinSDK](https://img.shields.io/badge/Android-7.0%2B%20(API%2024--35)-0F766E?style=flat-square)](https://github.com/doccosau/Yue-Browser)
[![Core](https://img.shields.io/badge/Core-Kotlin%20%2B%20Rust%20(16%20KB%20ELF)-1E293B?style=flat-square)](rust/yue-core)
[![Zero Telemetry](https://img.shields.io/badge/Telemetry-Zero%20Firebase%20%2F%20GMS-047857?style=flat-square)](android/app/src/main/AndroidManifest.xml)

---

## Tính năng nổi bật

- **Siêu nhẹ & không phình to:** Dung lượng `arm64-v8a` chỉ dưới **5 MB** (giới hạn kiến trúc ≤ 6.00 MB), toàn bộ biểu tượng và minh họa vẽ bằng **SVG thuần** (0 emoji, 0 Compose/Material/Firebase/Play Services), hỗ trợ căn lề trang **16 KB ELF** chuẩn Android 15+.
- **Giao diện Yue UI & 6 bố cục trình duyệt:** `Yue UI` (mặc định — pill nổi tối giản), `Via Cổ điển`, `Chrome Hiện đại`, `Brave Gọn nhanh`, `Firefox Tinh gọn`, `Vivaldi Tab Strip` kèm 6 bảng màu (*Theo hệ thống, Sáng, Tối, AMOLED, Nguyệt Bạch, Mặc Lam*), 5 màu nhấn cổ phong (*Thiên Thanh, Thanh Lam, Chu Sa, Phỉ Thúy, Tử Đằng*) và tùy biến bật/tắt từng thành phần Trang chủ.
- **Khiên chặn quảng cáo chuẩn Brave (`adblock-rust` + `ArcSwap`):**
  - Đóng gói sẵn FlatBuffers `shields.dat` (> 21.000 luật từ Brave, uBlock Origin `filters`/`quick-fixes`/`unbreak`, ABPVN, Peter Lowe, AdGuard Mobile) khởi động < 15 ms.
  - Tích hợp sẵn thư viện scriptlet uBlock Origin (`set-constant`, `json-prune`, `trusted-rpfr`, `trusted-replace-xhr-response`, `trusted-click-element`, `aopr`, `aeld`, `nostif`, `nowoif`, v.v.) và bộ lọc phần tử nâng cao (`:has-text`, `:upward`, `:matches-css`, `:remove()`).
  - Tách riêng bộ máy cho quy tắc thủ công của người dùng & *Chọn chặn phần tử trực quan*; tự động cập nhật bộ lọc nền mỗi 12 giờ.
- **Phát Video Chạy Nền & Hình trong hình (PiP):**
  - Tự động giữ luồng âm thanh & `MediaSession` (màn hình khóa / tai nghe Bluetooth) ổn định cho YouTube và các trang đa phương tiện.
  - Hỗ trợ **PiP** cả toàn màn hình lẫn video nhúng với nút **Nghe nhạc nền (Headphones)** ngay trong cửa sổ nổi PiP.
- **DNS Bảo mật (DoH/DoT Dual-Stack IPv4 + IPv6):** Split-tunnel VPN nội bộ viết bằng Rust (`rustls`) hỗ trợ Cloudflare, Google, AdGuard DNS, Quad9, OpenDNS, CleanBrowsing hoặc máy chủ DoH tùy chỉnh; tự ngắt khi ứng dụng xuống nền để tiết kiệm pin.
- **Bắt link đa phương tiện & Trình tải HLS AES-128:** Bắt video/HLS/DASH, âm thanh, ảnh theo từng tab; tải và giải mã HLS streaming sang `.mp4` ngay trong thư viện Rust.
- **Công cụ thiết thực cho người dùng Việt & Quốc tế:**
  - **Dịch trang tức thì** ngay trên giao diện trang (chuyển đổi 1 chạm giữa Bản dịch và Bản gốc cho 10 ngôn ngữ).
  - **Quét mã QR siêu nhẹ** (`Camera2` + Rust `rqrr`, hỗ trợ đèn pin, quét ảnh từ thư viện, ảnh cắt sát viền và mã QR nền tối).
  - **Chế độ máy tính (Desktop)** giả lập `navigator.userAgentData` + viewport `1120px`, đổi định danh trình duyệt toàn cục/theo từng trang, xem mã nguồn trang, mở liên kết bằng ứng dụng đã cài trên máy (hỗ trợ cả YouTube / Morphe / ReVanced, Zalo, Shopee, MoMo).
  - **Quản lý Dấu trang & Lịch sử toàn màn hình**, **Tab Ẩn danh cô lập tiến trình riêng (`:incognito`)** với `FLAG_SECURE`, và **Song ngữ Việt / Anh**.

---

## Cơ chế Cập nhật OTA qua GitHub Releases

Yue tích hợp sẵn trình cập nhật OTA ([`YueOtaUpdater.kt`](android/app/src/main/java/vn/tp/yue/ota/YueOtaUpdater.kt)) kiểm tra trực tiếp từ **GitHub Releases** (`doccosau/Yue-Browser`):

1. **Tự động & Thủ công:** Kiểm tra phiên bản mới định kỳ mỗi 24 giờ khi mở app (có thể tắt trong Cài đặt) hoặc bấm **Cài đặt → Giới thiệu về Yue → Kiểm tra cập nhật**.
2. **Chọn đúng kiến trúc CPU:** Tự chọn tệp APK khớp `Build.SUPPORTED_ABIS` (`arm64-v8a` hoặc `x86_64`) từ mục `assets` của bản phát hành mới nhất.
3. **Kiểm định an toàn 3 lớp trước khi cài đặt:**
   - Chỉ tải qua `HTTPS` từ tên miền hợp lệ của GitHub.
   - Kiểm tra **SHA-256** (khớp với `digest` từ GitHub API hoặc tệp `SHA256SUMS.txt` đi kèm release).
   - So khớp **Package ID (`vn.tp.yue`)**, chặn hạ cấp (`versionCode`), và đối chiếu **chứng chỉ ký APK (Signing Certificate SHA-256)** khớp với bản đang cài trên máy trước khi gọi bộ cài Android.

---

## Kiến trúc mã nguồn

```text
yue-browser/
├── VERSION                          # Phiên bản đồng bộ toàn dự án (ví dụ: 1.0.0 -> 10000)
├── .github/workflows/android.yml    # CI build Rust + Gradle + 10-Gate + tự phát hành Release khi push tag v*
├── scripts/
│   ├── generate_launcher_icons.py   # Sinh bộ icon Nguyệt Quỹ cho 5 mật độ + Adaptive Monochrome
│   ├── build_rust_core.py           # Biên dịch libyue_core.so (cargo-ndk, căn lề 16 KB ELF)
│   └── verify_yue_apk.py            # Bộ kiểm định chất lượng 10 cổng bắt buộc
├── rust/yue-core/src/               # Thư viện lõi bản địa (JNI -> libyue_core.so)
│   ├── adblock_engine.rs            # adblock-rust + ArcSwap + FlatBuffers snapshot + PermissionMask
│   ├── scriptlets.rs                # Thư viện scriptlet uBO + redirect surrogates
│   ├── dns_vpn/                     # Tun DNS parser IPv4/IPv6 + DoH/DoT connection pool (rustls)
│   ├── hls/                         # Trình phân tích & tải HLS + giải mã AES-128
│   ├── media_sniffer.rs             # Phân loại đa phương tiện thông minh
│   ├── qr_scanner.rs                # Bộ giải mã QR 3 lượt trên rqrr
│   └── url_engine.rs                # Chuẩn hóa URL WHATWG, dọn tham số theo dõi, kiểm tra SSRF
└── android/app/src/main/java/vn/tp/yue/
    ├── core/                        # YueBrowserActivity, TabManager, ExternalAppLauncher, YueTranslator
    ├── data/                        # YueDbHelper, YueDataProvider, YuePrefsClient (SQLite IPC đa tiến trình)
    ├── dns/                         # YueDnsVpnService, YueSecureDnsActivity
    ├── downloads/                   # DownloadCoordinator, YueDownloadsActivity, YueDownloadsFileProvider
    ├── media/                       # BackgroundMediaController, MediaPlaybackService, PipController, YueCinemaActivity
    ├── ota/                         # YueOtaUpdater (GitHub Releases OTA)
    ├── qr/                          # YueQrScannerActivity
    ├── shields/                     # ShieldsManager, YueShieldsActivity, ElementBlocker
    └── ui/                          # YueTheme, YueIcons, YueIllustrations, YueToolbarHost, YueSettingsActivity
```

---

## Hướng dẫn Build từ mã nguồn

### Yêu cầu môi trường
- **JDK 17** (`JAVA_HOME`)
- **Android SDK** (`compileSdk 35`, `NDK 27.0.12077973`)
- **Rust toolchain** (`rustup target add aarch64-linux-android x86_64-linux-android`) + `cargo-ndk`
- **Python 3**

### Các bước build & kiểm định

```bash
# 1. Sinh biểu tượng ứng dụng
python3 -B scripts/generate_launcher_icons.py

# 2. Chạy unit test & biên dịch nhân Rust (căn lề 16 KB)
cd rust/yue-core && cargo test --lib && cd ../..
python3 -B scripts/build_rust_core.py --abis arm64-v8a x86_64

# 3. Đóng gói Release APK (R8 full minify + resource shrink)
cd android
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew assembleRelease --no-daemon

# 4. Chạy bộ kiểm định 10 cổng chất lượng
cd ..
python3 -B scripts/verify_yue_apk.py
```

### Phát hành phiên bản mới (OTA tự động qua GitHub)

1. Cập nhật số phiên bản trong tệp `VERSION` (ví dụ `1.0.1`).
2. Commit thay đổi và đẩy tag `v1.0.1` lên GitHub:
   ```bash
   git add -A
   git commit -m "Release v1.0.1"
   git tag v1.0.1
   git push origin main --tags
   ```
3. GitHub Actions ([`android.yml`](.github/workflows/android.yml)) sẽ tự động build, chạy kiểm định 10 cổng, tạo `SHA256SUMS.txt` và đăng bản phát hành công khai để người dùng Yue nhận OTA trực tiếp trong ứng dụng.

> **Lưu ý về chữ ký APK cho OTA:** Máy người dùng sẽ xác minh chứng chỉ ký của bản cập nhật khớp với bản đang cài. Khi build phát hành trên GitHub Actions, hãy cấu hình keystore phát hành thống nhất thay cho khóa debug mặc định nếu phân phối rộng rãi cho người dùng cuối.

---

## Giấy phép & Phát triển

Phát triển bởi **Tịch Phong** · Kho mã nguồn chính thức: [github.com/doccosau/Yue-Browser](https://github.com/doccosau/Yue-Browser)
