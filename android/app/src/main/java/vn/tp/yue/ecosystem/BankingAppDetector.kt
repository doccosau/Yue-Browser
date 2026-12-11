package vn.tp.yue.ecosystem

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import vn.tp.yue.R
import java.net.URLEncoder

data class BankingAppInfo(
    val packageName: String,
    val appId: String,
    val appName: String,
    val shortName: String,
    val brandHexColor: Long
)

object BankingAppDetector {

    val SUPPORTED_BANKS = listOf(
        BankingAppInfo("com.tpb.mb.gprsandroid", "tpb", "TPBank Mobile", "TPBank", 0xFF7925C7),
        BankingAppInfo("com.mbmobile", "mb", "MB Bank", "MB Bank", 0xFF0052CC),
        BankingAppInfo("com.vcb.digibank", "vcb", "VCB Digibank", "Vietcombank", 0xFF006633),
        BankingAppInfo("com.VCB", "vcb", "Vietcombank", "VCB", 0xFF006633),
        BankingAppInfo("vn.com.techcombank.bb.app", "tcb", "Techcombank Mobile", "Techcombank", 0xFFE50914),
        BankingAppInfo("com.vnpay.bidv", "bidv", "BIDV SmartBanking", "BIDV", 0xFF005B94),
        BankingAppInfo("com.vietinbank.ipay", "icb", "VietinBank iPay", "VietinBank", 0xFF0072CE),
        BankingAppInfo("com.vnpay.vpbankonline", "vpb", "VPBank NEO", "VPBank", 0xFF009639),
        BankingAppInfo("com.vpbank.neo", "vpb", "VPBank NEO", "VPBank", 0xFF009639),
        BankingAppInfo("mobile.acb.com.vn", "acb", "ACB ONE", "ACB", 0xFF0060A9),
        BankingAppInfo("vn.banvietbank.mobilebanking", "timo", "Timo / BVBank", "BVBank", 0xFFE57B00),
        BankingAppInfo("com.mservice.momotransfer", "momo", "Ví MoMo", "MoMo", 0xFFA50064),
        BankingAppInfo("com.mservice.momopay", "momo", "Ví MoMo", "MoMo", 0xFFA50064),
        BankingAppInfo("vn.com.vng.zalopay", "zalopay", "ZaloPay", "ZaloPay", 0xFF008FE5),
        BankingAppInfo("com.bplus.vtpay", "viettelpay", "Viettel Money", "ViettelPay", 0xFFEE0033)
    )

    fun getInstalledBankingApps(context: Context): List<BankingAppInfo> {
        val pm = context.packageManager
        val installedList = mutableListOf<BankingAppInfo>()
        val seenAppIds = mutableSetOf<String>()
        for (bank in SUPPORTED_BANKS) {
            if (seenAppIds.contains(bank.appId)) continue
            try {
                pm.getPackageInfo(bank.packageName, 0)
                installedList.add(bank)
                seenAppIds.add(bank.appId)
            } catch (_: PackageManager.NameNotFoundException) {
            }
        }
        return installedList
    }

    fun launchBankTransfer(
        context: Context,
        bankApp: BankingAppInfo,
        amount: Long? = null,
        accountNumber: String = VietQrGenerator.DEFAULT_ACCOUNT_NUMBER,
        accountName: String = VietQrGenerator.DEFAULT_ACCOUNT_NAME,
        memo: String = VietQrGenerator.DEFAULT_MEMO
    ) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Yue Donate STK", accountNumber))

        Toast.makeText(
            context,
            context.getString(R.string.bank_app_copied_opening, VietQrGenerator.TPBANK_NAME, accountNumber, accountName, bankApp.shortName),
            Toast.LENGTH_SHORT
        ).show()

        try {
            val encodedName = URLEncoder.encode(accountName, "UTF-8")
            val encodedMemo = URLEncoder.encode(memo, "UTF-8")
            val amountParam = if (amount != null && amount > 0) "&am=$amount" else ""
            val deepLinkUrl = "https://dl.vietqr.io/pay?app=${bankApp.appId}&ba=$accountNumber@tpb$amountParam&bn=$encodedName&tn=$encodedMemo"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLinkUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val probeBrowser = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            val browserPkgs = context.packageManager
                .queryIntentActivities(probeBrowser, PackageManager.MATCH_DEFAULT_ONLY)
                .map { it.activityInfo.packageName }
                .toHashSet()
            val resolved = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            val nativeHandlers = resolved.filter {
                val pkg = it.activityInfo.packageName
                pkg != context.packageName && (pkg == bankApp.packageName || pkg !in browserPkgs)
            }
            if (nativeHandlers.isNotEmpty()) {
                context.startActivity(intent)
                return
            }
            val launchIntent = context.packageManager.getLaunchIntentForPackage(bankApp.packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
            } else {
                Toast.makeText(context, context.getString(R.string.bank_app_cannot_open, bankApp.appName), Toast.LENGTH_SHORT).show()
            }
        } catch (_: Throwable) {
            try {
                val launchIntent = context.packageManager.getLaunchIntentForPackage(bankApp.packageName)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launchIntent)
                } else {
                    Toast.makeText(context, context.getString(R.string.bank_app_cannot_open, bankApp.appName), Toast.LENGTH_SHORT).show()
                }
            } catch (_: Throwable) {
                Toast.makeText(context, context.getString(R.string.bank_app_cannot_open, bankApp.appName), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
