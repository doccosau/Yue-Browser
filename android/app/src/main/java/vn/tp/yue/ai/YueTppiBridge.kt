package vn.tp.yue.ai

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/**
 * Signed 2-way Ecosystem Bridge between Yue Browser (A Yue) and TP Power Intelligence (TPPI).
 * Uses scoped ContentResolver.call("vn.tp.powerintelligence.yuebridge") with SHA-256 certificate
 * pinning so only genuine TPPI builds can exchange live battery telemetry and control commands.
 */
object YueTppiBridge {

    internal const val TPPI_PKG = "vn.tp.powerintelligence"
    internal const val TPPI_DEBUG_PKG = "vn.tp.powerintelligence.debug"
    internal const val TPPI_AUTHORITY = "vn.tp.powerintelligence.yuebridge"
    internal const val PINNED_RELEASE_SHA256 =
        "a8149bdaf712f4141163787ad374d417e26e7c1a05ad5fb7305cc4fe4bcf233f"

    private val BRIDGE_URI: Uri by lazy { Uri.parse("content://$TPPI_AUTHORITY") }
    private val PINNED_DIGEST: ByteArray = hexToBytes(PINNED_RELEASE_SHA256)

    data class BridgeOutcome(
        val ok: Boolean,
        val message: String,
        val rawJson: JSONObject = JSONObject(),
        val card: AgentActionCard? = null
    )

    @Volatile
    private var bridgeReadyCache: Boolean? = null

    @Volatile
    private var cachedBridgeVersion: Int = 0

    @Volatile
    private var cachedReadEnabled: Boolean = true

    @Volatile
    private var cachedControlEnabled: Boolean = true

    @Volatile
    private var cachedCapabilities: Set<String> = emptySet()

    private fun isDebugApp(ctx: Context): Boolean =
        (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun isTppiInstalled(ctx: Context): Boolean =
        isPackageInstalled(ctx, TPPI_PKG) || (isDebugApp(ctx) && isPackageInstalled(ctx, TPPI_DEBUG_PKG))

    fun isTppiBridgeReady(ctx: Context): Boolean {
        bridgeReadyCache?.let { return it }
        val info = resolveVerifiedProvider(ctx)
        val ok = info != null
        if (ok) bridgeReadyCache = true
        return ok
    }

    /** Clears cached readiness (useful after install/update or tests). */
    fun invalidateCache() {
        bridgeReadyCache = null
        cachedBridgeVersion = 0
        cachedCapabilities = emptySet()
    }

    /** Pre-warms TPPI ContentProvider and caches bridgeVersion + toggle state without blocking UI. */
    fun warmup(ctx: Context) {
        val obj = callBridge(ctx, "ping", null, null) ?: return
        if (obj.optBoolean("ok")) {
            cachedBridgeVersion = obj.optInt("bridgeVersion", 1)
            cachedReadEnabled = obj.optBoolean("readEnabled", true)
            cachedControlEnabled = obj.optBoolean("controlEnabled", true)
            val caps = obj.optJSONArray("capabilities")
            if (caps != null) {
                cachedCapabilities = buildSet {
                    for (i in 0 until caps.length()) add(caps.optString(i))
                }
            }
        }
    }

    fun getSnapshotAll(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_snapshot_all", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val rt = obj.optJSONObject("realtime")
        val health = obj.optJSONObject("health")
        val pred = obj.optJSONObject("prediction")
        val cut = obj.optJSONObject("cutoff")
        val parts = buildList {
            if (rt != null) {
                val lvl = rt.optInt("level", -1)
                val temp = rt.optDouble("temperatureC", Double.NaN)
                val pwr = rt.optDouble("powerW", Double.NaN)
                val state = if (rt.optBoolean("isCharging")) "đang sạc" else "đang xả"
                val base = buildString {
                    if (lvl >= 0) append("Pin $lvl% ($state)")
                    if (!pwr.isNaN()) append(", %.1fW".format(Locale.US, pwr))
                    if (!temp.isNaN()) append(", %.1f°C".format(Locale.US, temp))
                }
                if (base.isNotBlank()) add(base)
            }
            if (health != null && !health.isNull("healthPercent")) {
                add("SoH %.1f%%".format(Locale.US, health.optDouble("healthPercent")))
            }
            if (pred != null && pred.optBoolean("hasSufficientData")) {
                val rem = pred.optString("formattedRemainingTime")
                if (rem.isNotBlank()) add("còn khoảng $rem")
            }
            if (cut != null && cut.optBoolean("smartChargeEnabled")) {
                add("giới hạn sạc ${cut.optInt("smartChargeLimit", 80)}%")
            }
        }
        val titleLvl = rt?.optInt("level", -1) ?: -1
        val title = if (titleLvl >= 0) "Pin $titleLvl% • TPPI" else "TP Power Intelligence"
        val sub = if (parts.isEmpty()) "Dữ liệu trực tiếp từ TPPI" else parts.joinToString(" • ")
        return BridgeOutcome(
            ok = true,
            message = if (parts.isEmpty()) "Đã lấy ảnh chụp dữ liệu pin từ TP Power Intelligence." else sub + ".",
            rawJson = obj,
            card = tppiCard(title, sub, "dashboard")
        )
    }

    fun getRealtime(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_realtime", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val lvl = obj.optInt("level", -1)
        val temp = obj.optDouble("temperatureC", 0.0)
        val pwr = obj.optDouble("powerW", 0.0)
        val cur = obj.optInt("currentMa", 0)
        val volt = obj.optInt("voltageMv", 0)
        val charging = obj.optBoolean("isCharging")
        val charger = obj.optString("chargerType").ifBlank { obj.optString("chargeTier") }
        val state = if (charging) {
            if (charger.isNotBlank()) "Đang sạc ($charger)" else "Đang sạc"
        } else {
            "Đang dùng pin"
        }
        val msg = "$state • $lvl% • %.1fW (%d mA, %d mV) • %.1f°C.".format(
            Locale.US, pwr, cur, volt, temp
        )
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = tppiCard("Pin $lvl% • %.1f°C".format(Locale.US, temp), "%.1fW • $state".format(Locale.US, pwr), if (charging) "supercharge" else "dashboard")
        )
    }

    fun getHealth(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_health", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val sohText = if (obj.isNull("healthPercent")) {
            "chưa đủ phiên sạc để ước tính SoH"
        } else {
            "SoH %.1f%%".format(Locale.US, obj.optDouble("healthPercent"))
        }
        val est = if (obj.isNull("estimatedFullCapacityMah")) null else obj.optInt("estimatedFullCapacityMah")
        val design = if (obj.isNull("designCapacityMah")) null else obj.optInt("designCapacityMah")
        val capText = if (est != null && design != null) " ($est/$design mAh)" else ""
        val cycles = if (obj.isNull("totalCyclesCount")) null else obj.optDouble("totalCyclesCount")
        val cycText = if (cycles != null) " • %.1f chu kỳ".format(Locale.US, cycles) else ""
        val sessions = "${obj.optInt("validSessionsCount", 0)}/${obj.optInt("requiredSessionsCount", 0)} phiên hợp lệ"
        val msg = "Sức khỏe pin: $sohText$capText$cycText • $sessions."
        return BridgeOutcome(
            ok = true,
            message = msg,
            rawJson = obj,
            card = tppiCard("Sức khỏe pin", "$sohText$capText", "health")
        )
    }

    fun getPrediction(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_prediction", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val msg = if (!obj.optBoolean("hasSufficientData")) {
            "TPPI chưa đủ dữ liệu sử dụng để dự đoán chính xác thời lượng pin còn lại."
        } else {
            val rem = obj.optString("formattedRemainingTime").ifBlank { "%.1f giờ".format(Locale.US, obj.optDouble("timeRemainingHours")) }
            val to20 = obj.optString("formattedTarget20Percent")
            val onRate = obj.optDouble("onScreenDrainRatePerHour", 0.0)
            val offRate = obj.optDouble("standbyDrainRatePerHour", 0.0)
            buildString {
                append("Dự đoán còn khoảng $rem")
                if (to20.isNotBlank()) append(" (chạm 20% lúc $to20)")
                append(" • Hao sáng màn %.1f%%/h, chờ %.2f%%/h.".format(Locale.US, onRate, offRate))
            }
        }
        val sub = if (obj.optBoolean("hasSufficientData")) obj.optString("formattedRemainingTime") else "Đang học thói quen pin"
        return BridgeOutcome(true, msg, obj, tppiCard("Dự đoán thời lượng pin", sub, "dashboard"))
    }

    fun getAdvice(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_advice", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val title = obj.optString("statusTitle").ifBlank { "Lời khuyên pin" }
        val summary = obj.optString("healthSummary")
        val readiness = obj.optInt("dataReadinessPercent", 0)
        val tips = obj.optJSONArray("actionableAdviceList")
        val firstTip = if (tips != null && tips.length() > 0) tips.optString(0) else ""
        val msg = buildString {
            append("$title (dữ liệu $readiness%)")
            if (summary.isNotBlank()) append(": $summary")
            if (firstTip.isNotBlank()) append(" • $firstTip")
        }
        return BridgeOutcome(true, msg, obj, tppiCard(title, "Độ sẵn sàng dữ liệu $readiness%", "dashboard"))
    }

    fun getBms(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_bms", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val parts = buildList {
            if (!obj.isNull("cycleCount")) add("${obj.opt("cycleCount")} chu kỳ BMS")
            if (!obj.isNull("voltageOcvMv")) add("OCV ${obj.optInt("voltageOcvMv")} mV")
            if (!obj.isNull("resistanceMohm")) {
                val est = if (obj.optBoolean("isResistanceEstimated")) " (ước tính)" else ""
                add("nội trở %.1f mΩ$est".format(Locale.US, obj.optDouble("resistanceMohm")))
            }
            if (!obj.optBoolean("isPrivileged")) add("chưa có Shizuku/Root")
        }
        val msg = if (parts.isEmpty()) "Chưa đọc được chỉ số BMS sâu trên máy này." else "BMS: " + parts.joinToString(" • ") + "."
        return BridgeOutcome(true, msg, obj, tppiCard("Chỉ số BMS", parts.joinToString(" • ").ifBlank { "TP Power Intelligence" }, "health"))
    }

    fun getRecentSessions(ctx: Context, limit: Int = 5): BridgeOutcome {
        val clamped = limit.coerceIn(1, 10)
        val extras = Bundle().apply { putInt("limit", clamped) }
        val obj = callBridge(ctx, "get_recent_sessions", clamped.toString(), extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val count = obj.optInt("count", 0)
        val sessions = obj.optJSONArray("sessions") ?: JSONArray()
        val msg = if (count == 0 || sessions.length() == 0) {
            "Chưa có phiên sạc nào được ghi lại trong TPPI."
        } else {
            val latest = sessions.optJSONObject(0)
            val peakW = if (latest != null && !latest.isNull("peakPowerW")) "%.1fW".format(Locale.US, latest.optDouble("peakPowerW")) else "?"
            val peakT = if (latest != null && !latest.isNull("peakTempC")) "%.1f°C".format(Locale.US, latest.optDouble("peakTempC")) else "?"
            val range = if (latest != null) "${latest.optInt("startLevel")}%->${if (latest.isNull("endLevel")) "?" else "${latest.optInt("endLevel")}%"}" else ""
            "Đã lấy $count phiên sạc gần nhất. Gần nhất: $range, đỉnh $peakW, tối đa $peakT."
        }
        return BridgeOutcome(true, msg, obj, tppiCard("Phiên sạc gần đây", "$count phiên • Chạm để xem", "supercharge"))
    }

    fun getThermalSummary(ctx: Context, days: Int = 7): BridgeOutcome {
        val clamped = days.coerceIn(1, 30)
        val extras = Bundle().apply { putInt("days", clamped) }
        val obj = callBridge(ctx, "get_thermal_summary", clamped.toString(), extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val covered = obj.optInt("daysCovered", 0)
        val hotPct = obj.optDouble("hotPct", 0.0)
        val warmPct = obj.optDouble("warmPct", 0.0)
        val peak = obj.optDouble("peakTempC", 0.0)
        val msg = if (covered == 0) {
            "TPPI chưa có nhật ký nhiệt độ trong $clamped ngày gần nhất."
        } else {
            "Nhiệt độ $covered/$clamped ngày: nóng %.1f%%, ấm %.1f%%, đỉnh %.1f°C.".format(Locale.US, hotPct, warmPct, peak)
        }
        return BridgeOutcome(true, msg, obj, tppiCard("Lịch sử nhiệt độ", "Đỉnh %.1f°C • Nóng %.1f%%".format(Locale.US, peak, hotPct), "health"))
    }

    fun getAppActivity(ctx: Context, limit: Int = 5): BridgeOutcome {
        val clamped = limit.coerceIn(1, 10)
        val extras = Bundle().apply { putInt("limit", clamped) }
        val obj = callBridge(ctx, "get_app_activity", clamped.toString(), extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        if (!obj.optBoolean("hasUsagePermission", true)) {
            return BridgeOutcome(
                ok = true,
                message = "TPPI chưa được cấp quyền Theo dõi sử dụng ứng dụng (Usage Access) để thống kê app hao pin.",
                rawJson = obj,
                card = tppiCard("Ứng dụng hao pin", "Cần cấp quyền trong TPPI", "activity")
            )
        }
        val items = obj.optJSONArray("items") ?: JSONArray()
        val topNames = buildList {
            for (i in 0 until minOf(3, items.length())) {
                val it = items.optJSONObject(i) ?: continue
                add("${it.optString("appName")} (${it.optInt("estimatedDrainMah")} mAh)")
            }
        }
        val msg = if (topNames.isEmpty()) "Chưa ghi nhận ứng dụng hao pin đáng kể." else "Top hao pin: " + topNames.joinToString(", ") + "."
        return BridgeOutcome(true, msg, obj, tppiCard("Ứng dụng hao pin", topNames.firstOrNull() ?: "Chưa có dữ liệu", "activity"))
    }

    fun getStandbyAudit(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_standby_audit", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        if (!obj.optBoolean("hasReport")) {
            return BridgeOutcome(
                ok = true,
                message = "TPPI chưa có báo cáo kiểm toán hao pin qua đêm nào.",
                rawJson = obj,
                card = tppiCard("Hao pin qua đêm", "Chưa có báo cáo", "activity")
            )
        }
        val msg = "Qua đêm tụt ${obj.optInt("drainPercent")}% (${obj.optInt("startLevel")}%->${obj.optInt("endLevel")}%) " +
            "trong %.1f giờ (%.2f%%/h, xếp loại ${obj.optString("grade")}).".format(
                Locale.US, obj.optDouble("durationHours"), obj.optDouble("drainPctPerHour")
            )
        return BridgeOutcome(true, msg, obj, tppiCard("Hao pin qua đêm", "Xếp loại ${obj.optString("grade")} • %.2f%%/h".format(Locale.US, obj.optDouble("drainPctPerHour")), "activity"))
    }

    fun getCutoffStatus(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "get_cutoff_status", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val smart = if (obj.optBoolean("smartChargeEnabled")) "bật (${obj.optInt("smartChargeLimit", 80)}%)" else "tắt"
        val overnight = if (obj.optBoolean("overnightProtection")) "bật" else "tắt"
        val turbo = if (obj.optBoolean("chargeTurboSwitch")) "bật" else "tắt"
        val bypass = if (obj.optBoolean("bypassCharging")) "bật" else "tắt"
        val hwCut = if (obj.optBoolean("hardwareCutOffEnabled")) "bật" else "tắt"
        val msg = "Sạc thông minh: $smart • Bảo vệ qua đêm: $overnight • Turbo: $turbo • Bypass: $bypass • Ngắt sạc phần cứng: $hwCut."
        return BridgeOutcome(true, msg, obj, tppiCard("Chế độ sạc", "Thông minh $smart • Bypass $bypass", "supercharge"))
    }

    fun setSmartCharge(ctx: Context, enabled: Boolean): BridgeOutcome =
        callBoolToggle(ctx, "set_smart_charge", enabled, "sạc thông minh")

    fun setOvernightProtection(ctx: Context, enabled: Boolean): BridgeOutcome =
        callBoolToggle(ctx, "set_overnight_protection", enabled, "bảo vệ sạc qua đêm")

    fun setChargeTurbo(ctx: Context, enabled: Boolean): BridgeOutcome =
        callBoolToggle(ctx, "set_charge_turbo", enabled, "sạc siêu nhanh (Turbo)")

    fun setBypassCharging(ctx: Context, enabled: Boolean): BridgeOutcome =
        callBoolToggle(ctx, "set_bypass_charging", enabled, "sạc bypass")

    fun setHardwareCutoff(ctx: Context, enabled: Boolean): BridgeOutcome =
        callBoolToggle(ctx, "set_hardware_cutoff", enabled, "ngắt sạc phần cứng")

    fun setChargeLimit(ctx: Context, limit: Int): BridgeOutcome {
        if (limit !in 70..100) {
            return BridgeOutcome(false, "Giới hạn sạc phải nằm trong khoảng 70 đến 100%.")
        }
        val extras = Bundle().apply { putInt("limit", limit) }
        val obj = callBridge(ctx, "set_charge_limit", limit.toString(), extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val synced = obj.optBoolean("romSynced", false)
        val msg = if (synced) {
            "Đã đặt giới hạn sạc $limit% trên TP Power Intelligence."
        } else {
            "Đã đặt giới hạn sạc $limit% (chỉ nhắc thông báo, chưa ghi ROM do thiếu Shizuku/Root)."
        }
        return BridgeOutcome(true, msg, obj, tppiCard("Giới hạn sạc $limit%", if (synced) "Đã đồng bộ ROM" else "Chỉ nhắc thông báo", "supercharge"))
    }

    fun triggerCooling(ctx: Context): BridgeOutcome {
        val obj = callBridge(ctx, "trigger_cooling", null, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val frozen = obj.optInt("frozenCount", 0)
        val msg = if (frozen > 0) {
            "Đã kích hoạt làm mát và hạn chế $frozen ứng dụng chạy nền bất thường."
        } else {
            "Đã quét làm mát: máy đang sạch, không có ứng dụng chạy nền bất thường."
        }
        return BridgeOutcome(true, msg, obj, tppiCard("Làm mát máy", if (frozen > 0) "Đã hạn chế $frozen app" else "Không có app bất thường", "tools"))
    }

    fun freezeApp(ctx: Context, packageName: String): BridgeOutcome {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return BridgeOutcome(false, "Thiếu tên gói ứng dụng (packageName) cần hạn chế.")
        val extras = Bundle().apply { putString("package_name", pkg) }
        val obj = callBridge(ctx, "freeze_app", pkg, extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val mode = obj.optString("mode")
        val msg = "Đã hạn chế chạy nền ứng dụng $pkg" + if (mode.isNotBlank()) " ($mode)." else "."
        return BridgeOutcome(true, msg, obj, tppiCard("Hạn chế ứng dụng", pkg, "activity"))
    }

    fun openScreen(ctx: Context, screen: String = "dashboard"): BridgeOutcome {
        val clean = screen.trim().lowercase(Locale.ROOT).ifBlank { "dashboard" }
        val obj = callBridge(ctx, "open_screen", clean, null) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val (label, routeKey) = when (clean) {
            "health", "battery_health", "soh" -> "Sức khỏe pin" to "health"
            "supercharge", "charge", "charging", "sessions" -> "Sạc nhanh & Phiên sạc" to "supercharge"
            "activity", "app_activity", "apps", "drain" -> "Ứng dụng hao pin" to "activity"
            "tools", "cooling", "automation" -> "Công cụ & Làm mát" to "tools"
            "settings" -> "Cài đặt" to "settings"
            else -> "Bảng điều khiển pin" to "dashboard"
        }
        return BridgeOutcome(true, "Đã mở màn hình $label trong TP Power Intelligence.", obj, tppiCard("TP Power Intelligence", label, routeKey))
    }

    private fun callBoolToggle(ctx: Context, method: String, enabled: Boolean, labelVi: String): BridgeOutcome {
        val extras = Bundle().apply { putBoolean("enabled", enabled) }
        val arg = if (enabled) "on" else "off"
        val obj = callBridge(ctx, method, arg, extras) ?: return notReadyOutcome(ctx)
        if (!obj.optBoolean("ok")) return errorOutcome(obj)
        val verb = if (enabled) "bật" else "tắt"
        val msg = "Đã $verb $labelVi trong TP Power Intelligence."
        return BridgeOutcome(true, msg, obj, tppiCard(labelVi.replaceFirstChar { it.uppercase() }, if (enabled) "Đang bật" else "Đã tắt", "supercharge"))
    }

    internal fun buildCardDeepLink(screen: String): String {
        val clean = screen.trim().lowercase(Locale.ROOT)
        val key = if (clean in setOf("dashboard", "health", "supercharge", "activity", "tools", "settings")) clean else "dashboard"
        return "tppi://screen/$key"
    }

    private fun tppiCard(title: String, subtitle: String, screen: String = "dashboard"): AgentActionCard =
        AgentActionCard("app", title, subtitle, actionUrl = buildCardDeepLink(screen), actionPackage = TPPI_PKG)

    private fun errorOutcome(obj: JSONObject): BridgeOutcome {
        val err = obj.optString("error")
        val fallback = obj.optString("message").ifBlank { err.ifBlank { "TPPI chưa xử lý được lệnh này." } }
        val msg = when {
            err == "unauthorized_caller" -> "Chữ ký Yue Browser chưa được TP Power Intelligence xác thực."
            err == "bridge_read_disabled" -> "Quyền đọc dữ liệu pin cho A Yue đang tắt trong Cài đặt riêng tư của TP Power Intelligence."
            err == "bridge_control_disabled" -> "Quyền điều khiển sạc và làm mát cho A Yue đang tắt trong Cài đặt riêng tư của TP Power Intelligence."
            err == "rom_sync_failed" -> obj.optString("message").ifBlank { "Cần Shizuku hoặc Root để thay đổi thiết lập này trên Honor." }
            err == "invalid_limit_range" -> "Giới hạn sạc phải nằm trong khoảng 70 đến 100%."
            err.startsWith("invalid_screen:") -> "Màn hình TPPI không hợp lệ."
            err.endsWith("_timeout") -> "TP Power Intelligence phản hồi quá lâu, thử lại sau."
            else -> fallback
        }
        return BridgeOutcome(false, msg, obj)
    }

    private fun callBridge(ctx: Context, method: String, arg: String?, extras: Bundle?): JSONObject? {
        if (!isTppiBridgeReady(ctx)) return null
        return runCatching {
            val res = ctx.contentResolver.call(BRIDGE_URI, method, arg, extras) ?: return@runCatching null
            val raw = res.getString("json").orEmpty()
            if (raw.isBlank()) return@runCatching null
            JSONObject(raw)
        }.getOrNull()
    }

    private fun notReadyOutcome(ctx: Context): BridgeOutcome =
        if (!isTppiInstalled(ctx)) {
            BridgeOutcome(false, "Thiết bị chưa cài đặt TP Power Intelligence (tppi.nhacquan.io.vn).")
        } else {
            BridgeOutcome(false, "Cần cập nhật TP Power Intelligence lên bản 3.1.0 trở lên để kết nối với A Yue.")
        }

    private fun resolveVerifiedProvider(ctx: Context): ProviderInfo? = runCatching {
        val pm = ctx.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.resolveContentProvider(TPPI_AUTHORITY, PackageManager.ComponentInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveContentProvider(TPPI_AUTHORITY, 0)
        } ?: return@runCatching null

        val pkg = info.packageName
        val isDebug = isDebugApp(ctx)
        if (!isTrustedPackage(pkg, isDebug)) return@runCatching null
        if (pkg == TPPI_DEBUG_PKG && isDebug) return@runCatching info
        if (verifyPackageSha256(pm, pkg, PINNED_DIGEST)) info else null
    }.getOrNull()

    internal fun isTrustedPackage(pkg: String, isDebugBuild: Boolean): Boolean =
        pkg == TPPI_PKG || (isDebugBuild && pkg == TPPI_DEBUG_PKG)

    internal fun matchesPinnedDigest(actualSha256: ByteArray, expectedSha256: ByteArray = PINNED_DIGEST): Boolean =
        actualSha256.size == expectedSha256.size && MessageDigest.isEqual(actualSha256, expectedSha256)

    private fun verifyPackageSha256(pm: PackageManager, pkg: String, expectedDigest: ByteArray): Boolean = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        if (Build.VERSION.SDK_INT >= 28) {
            val pi = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
            }
            val si = pi.signingInfo ?: return@runCatching false
            val signers = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            signers?.any { matchesPinnedDigest(md.digest(it.toByteArray()), expectedDigest) } == true
        } else {
            @Suppress("DEPRECATION")
            val pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            pi.signatures?.any { matchesPinnedDigest(md.digest(it.toByteArray()), expectedDigest) } == true
        }
    }.getOrDefault(false)

    private fun isPackageInstalled(ctx: Context, pkg: String): Boolean = runCatching {
        val pm = ctx.packageManager
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0)
        }
        true
    }.getOrDefault(false)

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.lowercase(Locale.ROOT)
        val out = ByteArray(clean.length / 2)
        var i = 0
        while (i < out.size) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            i++
        }
        return out
    }
}
