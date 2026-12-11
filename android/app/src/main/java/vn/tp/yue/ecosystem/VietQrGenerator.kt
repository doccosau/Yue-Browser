package vn.tp.yue.ecosystem

import android.graphics.Bitmap
import android.graphics.Color
import vn.tp.yue.qr.QrMatrixEncoder
import java.util.Locale

/**
 * Offline EMVCo / NAPAS 247 VietQR payload builder & bitmap renderer.
 * Reuses Yue's built-in pure-Kotlin QrMatrixEncoder (zero extra QR library bloat).
 */
object VietQrGenerator {

    const val TPBANK_NAME = "TPBank"
    const val TPBANK_FULL_NAME = "Ngân hàng TMCP Tiên Phong"
    const val TPBANK_BIN = "970423"
    const val DEFAULT_ACCOUNT_NUMBER = "93150637084"
    const val DEFAULT_ACCOUNT_NAME = "DO CHI DANH"
    const val DEFAULT_MEMO = "Ung ho Yue"

    fun buildVietQrPayload(
        bankBin: String = TPBANK_BIN,
        accountNumber: String = DEFAULT_ACCOUNT_NUMBER,
        memo: String = DEFAULT_MEMO
    ): String {
        val tag00 = "000201"
        val tag01 = "010212"

        val aid = "0010A000000727"
        val acctBytes = accountNumber.toByteArray(Charsets.UTF_8).size
        val binSub = String.format(Locale.US, "0006%s01%02d%s", bankBin, acctBytes, accountNumber)
        val subTag01 = String.format(Locale.US, "01%02d%s", binSub.toByteArray(Charsets.UTF_8).size, binSub)
        val subTag02 = "0208QRIBFTTA"

        val tag38Val = aid + subTag01 + subTag02
        val tag38 = String.format(Locale.US, "38%02d%s", tag38Val.toByteArray(Charsets.UTF_8).size, tag38Val)

        val tag53 = "5303704"
        val tag58 = "5802VN"

        val cleanMemo = memo.take(25)
        val memoBytes = cleanMemo.toByteArray(Charsets.UTF_8).size
        val subTag62 = String.format(Locale.US, "08%02d%s", memoBytes, cleanMemo)
        val tag62 = String.format(Locale.US, "62%02d%s", subTag62.toByteArray(Charsets.UTF_8).size, subTag62)

        val payloadWithoutCrc = tag00 + tag01 + tag38 + tag53 + tag58 + tag62 + "6304"
        val crc = calculateCrc16Ccitt(payloadWithoutCrc)
        return payloadWithoutCrc + crc
    }

    fun calculateCrc16Ccitt(data: String): String {
        var crc = 0xFFFF
        val bytes = data.toByteArray(Charsets.UTF_8)
        for (b in bytes) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            for (i in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return String.format(Locale.US, "%04X", crc)
    }

    fun generateVietQrBitmap(
        accountNumber: String = DEFAULT_ACCOUNT_NUMBER,
        bankBin: String = TPBANK_BIN,
        memo: String = DEFAULT_MEMO,
        size: Int = 560
    ): Bitmap {
        val payload = buildVietQrPayload(bankBin, accountNumber, memo)
        return QrMatrixEncoder.renderBitmap(payload, size, Color.BLACK, Color.WHITE)
    }
}
