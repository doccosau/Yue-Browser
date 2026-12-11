package vn.tp.yue.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import vn.tp.yue.nativecore.YueNative
import java.io.StringReader
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed AndroidKeyStore AES-256-GCM cipher for stored web credentials.
 * v2 binds GCM Additional Authenticated Data (AAD) to `host|username` to prevent row tampering.
 * Keys never leave the device keystore; credentials stay sealed until explicitly unlocked.
 */
object YuePasswordVault {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "yue_pwd_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        kg.init(spec)
        return kg.generateKey()
    }

    private fun aadBytes(host: String, username: String): ByteArray =
        "${host.lowercase()}|$username".toByteArray(Charsets.UTF_8)

    fun encryptFor(host: String, username: String, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(aadBytes(host, username))
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(sealed, Base64.NO_WRAP)
        return "v2:$ivB64:$ctB64"
    }

    fun decryptEntry(entry: YuePrefsClient.CredentialEntry): String {
        val token = entry.passwordEnc
        val isV2 = token.startsWith("v2:")
        if (!isV2 && !token.startsWith("v1:")) return ""
        val parts = token.split(':', limit = 3)
        if (parts.size != 3) return ""
        return runCatching {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val sealed = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            if (isV2) {
                cipher.updateAAD(aadBytes(entry.host, entry.username))
            }
            String(cipher.doFinal(sealed), Charsets.UTF_8)
        }.getOrDefault("")
    }

    const val AUTOFILL_YUE_ONLY = 0
    const val AUTOFILL_HYBRID = 1
    const val AUTOFILL_THIRD_PARTY_ONLY = 2

    fun getAutofillMode(ctx: Context): Int {
        val raw = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_AUTOFILL_MODE, AUTOFILL_HYBRID)
        if (raw == AUTOFILL_YUE_ONLY && !YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_SAVE_PASSWORDS, true)) {
            return AUTOFILL_THIRD_PARTY_ONLY
        }
        return raw.coerceIn(AUTOFILL_YUE_ONLY, AUTOFILL_THIRD_PARTY_ONLY)
    }

    fun setAutofillMode(ctx: Context, mode: Int) {
        val m = mode.coerceIn(AUTOFILL_YUE_ONLY, AUTOFILL_THIRD_PARTY_ONLY)
        YuePrefsClient.putInt(ctx, YuePrefsClient.KEY_AUTOFILL_MODE, m)
        YuePrefsClient.putBool(ctx, YuePrefsClient.KEY_SAVE_PASSWORDS, m != AUTOFILL_THIRD_PARTY_ONLY)
    }

    enum class DuplicatePolicy {
        SKIP_EXISTING,
        OVERWRITE
    }

    data class CsvImportResult(
        val imported: Int,
        val skipped: Int,
        val errorCode: Int = 0 // 0=ok, 1=encrypted json unsupported
    )

    private data class ImportCandidate(
        val host: String,
        val username: String,
        val password: String
    )

    fun generateStrongPassword(length: Int = 16): String {
        val upper = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        val lower = "abcdefghijkmnopqrstuvwxyz"
        val digits = "23456789"
        val symbols = "@#%*-_+="
        val all = upper + lower + digits + symbols
        val rng = SecureRandom()
        val chars = ArrayList<Char>(length)
        chars.add(upper[rng.nextInt(upper.length)])
        chars.add(lower[rng.nextInt(lower.length)])
        chars.add(digits[rng.nextInt(digits.length)])
        chars.add(symbols[rng.nextInt(symbols.length)])
        while (chars.size < length) {
            chars.add(all[rng.nextInt(all.length)])
        }
        for (i in chars.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        return chars.joinToString("")
    }

    fun saveLogin(ctx: Context, urlOrHost: String, username: String, plainPassword: String): Boolean {
        val host = extractCleanHost(urlOrHost)
        val u = username.trim()
        if (host.isEmpty() || u.isEmpty() || plainPassword.isEmpty()) return false
        val enc = runCatching { encryptFor(host, u, plainPassword) }.getOrDefault("")
        if (enc.isEmpty()) return false
        YuePrefsClient.saveCredential(ctx, host, u, enc)
        return true
    }

    /** Matches exact host as well as `www.`/`m.` and parent/subdomain siblings (e.g. facebook.com <-> m.facebook.com). */
    fun hostsMatchForCredential(pageUrlOrHost: String, entryHost: String): Boolean {
        val pageHost = YueNative.nativeExtractHost(pageUrlOrHost).lowercase()
        val credHost = YueNative.nativeExtractHost(entryHost).lowercase()
        if (pageHost.isEmpty() || credHost.isEmpty()) return false
        if (pageHost == credHost) return true
        val pageReg = YueNative.nativeExtractRegistrableDomain(pageHost)
        val credReg = YueNative.nativeExtractRegistrableDomain(credHost)
        return pageReg.isNotEmpty() && pageReg == credReg
    }

    fun listEntriesForUrl(ctx: Context, url: String): List<YuePrefsClient.CredentialEntry> {
        val host = YueNative.nativeExtractHost(url).lowercase()
        if (host.isEmpty()) return emptyList()
        return YuePrefsClient.loadCredentials(ctx)
            .filter { entry -> hostsMatchForCredential(host, entry.host) }
            .sortedByDescending { it.host.equals(host, ignoreCase = true) }
    }

    fun extractCleanHost(urlOrHost: String): String {
        val trimmed = urlOrHost.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("android://", ignoreCase = true) ||
            trimmed.startsWith("about:", ignoreCase = true) ||
            trimmed.startsWith("chrome:", ignoreCase = true)
        ) return ""
        val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
        return YueNative.nativeExtractHost(withScheme).lowercase()
    }

    /**
     * Imports logins from 3rd-party browser/password manager exports:
     * - CSV (`,` / `;` / `\t`): Chrome, Edge, Brave, Firefox, Opera, Coc Coc, Bitwarden, Proton Pass, KeePass, Safari
     * - JSON: Bitwarden / Vaultwarden, Proton Pass
     * - XML: KeePass 2.x / KeePassXC / KeePassDX
     */
    fun importThirdPartyFile(
        ctx: Context,
        rawText: String,
        policy: DuplicatePolicy = DuplicatePolicy.SKIP_EXISTING,
        onProgress: ((Int) -> Unit)? = null
    ): CsvImportResult {
        val cleaned = rawText.removePrefix("\uFEFF").trimStart()
        if (cleaned.isEmpty()) return CsvImportResult(0, 0)
        return when {
            cleaned.startsWith("{") || cleaned.startsWith("[") -> importJson(ctx, cleaned, policy, onProgress)
            cleaned.startsWith("<") -> importKeepassXml(ctx, cleaned, policy, onProgress)
            else -> importCsv(ctx, cleaned, policy, onProgress)
        }
    }

    fun importCsv(
        ctx: Context,
        rawCsv: String,
        policy: DuplicatePolicy = DuplicatePolicy.SKIP_EXISTING,
        onProgress: ((Int) -> Unit)? = null
    ): CsvImportResult {
        val cleaned = rawCsv.removePrefix("\uFEFF")
        val delimiter = detectCsvDelimiter(cleaned)
        val rows = parseCsvRows(cleaned, delimiter)
        if (rows.isEmpty()) return CsvImportResult(0, 0)

        val header = rows.first().map { it.trim().lowercase() }
        var urlIdx = header.indexOfFirst { it in setOf("url", "login_uri", "uri", "origin", "website", "web site", "site", "hostname", "host", "domain") }
        var userIdx = header.indexOfFirst { it in setOf("username", "login_username", "user", "login name") }
        if (userIdx < 0) {
            userIdx = header.indexOfFirst { it in setOf("email", "account", "login") }
        }
        var passIdx = header.indexOfFirst { it in setOf("password", "login_password", "pass", "pwd") }
        val typeIdx = header.indexOfFirst { it == "type" }
        var startRow = 1

        if (urlIdx < 0 || userIdx < 0 || passIdx < 0) {
            when {
                rows.first().size >= 4 -> {
                    urlIdx = 1
                    userIdx = 2
                    passIdx = 3
                    startRow = if (header.any { it.contains("pass") || it.contains("user") }) 1 else 0
                }
                rows.first().size == 3 -> {
                    urlIdx = 0
                    userIdx = 1
                    passIdx = 2
                    startRow = if (header.any { it.contains("pass") || it.contains("user") }) 1 else 0
                }
                else -> return CsvImportResult(0, rows.size)
            }
        }

        val candidates = ArrayList<ImportCandidate>(rows.size)
        var preSkipped = 0
        for (idx in startRow until rows.size) {
            val row = rows[idx]
            if (typeIdx in row.indices) {
                val t = row[typeIdx].trim().lowercase()
                if (t.isNotEmpty() && t != "login") {
                    preSkipped++
                    continue
                }
            }
            val host = extractCleanHost(row.getOrNull(urlIdx).orEmpty())
            val user = row.getOrNull(userIdx).orEmpty().trim()
            val pwd = row.getOrNull(passIdx).orEmpty()
            if (host.isEmpty() || user.isEmpty() || pwd.isEmpty()) {
                preSkipped++
            } else {
                candidates.add(ImportCandidate(host, user, pwd))
            }
        }
        return commitCandidates(ctx, candidates, preSkipped, policy, onProgress)
    }

    private fun importJson(
        ctx: Context,
        rawJson: String,
        policy: DuplicatePolicy,
        onProgress: ((Int) -> Unit)?
    ): CsvImportResult {
        val trimmed = rawJson.trimStart()
        val candidates = ArrayList<ImportCandidate>()
        var preSkipped = 0

        if (trimmed.startsWith("[")) {
            val arr = try {
                JSONArray(trimmed)
            } catch (_: Exception) {
                return CsvImportResult(0, 1)
            }
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val loginObj = obj.optJSONObject("login")
                val user = (loginObj?.optString("username", "")?.takeIf { it.isNotBlank() }
                    ?: obj.optString("username", "").ifBlank {
                        obj.optString("user", "").ifBlank {
                            obj.optString("login_username", "").ifBlank { obj.optString("email", "") }
                        }
                    }).trim()
                val pwd = loginObj?.optString("password", "")?.takeIf { it.isNotEmpty() }
                    ?: obj.optString("password", "").ifEmpty {
                        obj.optString("login_password", "").ifEmpty { obj.optString("pwd", "") }
                    }
                val hosts = LinkedHashSet<String>()
                for (k in arrayOf("url", "uri", "origin", "website", "host", "domain")) {
                    val h = extractCleanHost(obj.optString(k, ""))
                    if (h.isNotEmpty()) hosts.add(h)
                }
                hosts.addAll(collectJsonHosts(loginObj?.optJSONArray("uris") ?: obj.optJSONArray("uris"), "uri"))
                hosts.addAll(collectJsonStringHosts(obj.optJSONArray("urls")))
                if (hosts.isEmpty() || user.isEmpty() || pwd.isEmpty()) {
                    preSkipped++
                } else {
                    for (h in hosts) candidates.add(ImportCandidate(h, user, pwd))
                }
            }
            return commitCandidates(ctx, candidates, preSkipped, policy, onProgress)
        }

        val root = try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            return CsvImportResult(0, 1)
        }
        if (root.optBoolean("encrypted", false)) {
            return CsvImportResult(0, 0, errorCode = 1)
        }

        // Bitwarden / Vaultwarden JSON
        val bwItems = root.optJSONArray("items")
        if (bwItems != null) {
            for (i in 0 until bwItems.length()) {
                val item = bwItems.optJSONObject(i) ?: continue
                if (item.optInt("type", 1) != 1) {
                    preSkipped++
                    continue
                }
                val login = item.optJSONObject("login") ?: continue
                val user = login.optString("username", "").trim()
                val pwd = login.optString("password", "")
                val uris = login.optJSONArray("uris")
                val hosts = collectJsonHosts(uris, "uri")
                if (hosts.isEmpty() || user.isEmpty() || pwd.isEmpty()) {
                    preSkipped++
                } else {
                    for (h in hosts) candidates.add(ImportCandidate(h, user, pwd))
                }
            }
        }

        // Proton Pass JSON
        val vaults = root.optJSONObject("vaults")
        if (vaults != null) {
            val keys = vaults.keys()
            while (keys.hasNext()) {
                val vObj = vaults.optJSONObject(keys.next()) ?: continue
                val items = vObj.optJSONArray("items") ?: continue
                for (i in 0 until items.length()) {
                    val data = items.optJSONObject(i)?.optJSONObject("data") ?: continue
                    if (data.optString("type", "") != "login") {
                        preSkipped++
                        continue
                    }
                    val content = data.optJSONObject("content") ?: continue
                    val user = content.optString("itemUsername", "").ifBlank { content.optString("itemEmail", "") }.trim()
                    val pwd = content.optString("password", "")
                    val urls = content.optJSONArray("urls")
                    val hosts = collectJsonStringHosts(urls)
                    if (hosts.isEmpty() || user.isEmpty() || pwd.isEmpty()) {
                        preSkipped++
                    } else {
                        for (h in hosts) candidates.add(ImportCandidate(h, user, pwd))
                    }
                }
            }
        }
        return commitCandidates(ctx, candidates, preSkipped, policy, onProgress)
    }

    private fun importKeepassXml(
        ctx: Context,
        rawXml: String,
        policy: DuplicatePolicy,
        onProgress: ((Int) -> Unit)?
    ): CsvImportResult {
        val candidates = ArrayList<ImportCandidate>()
        var preSkipped = 0
        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(rawXml))
            var inEntry = false
            var inHistory = false
            var groupDepth = 0
            var recycleDepth = Int.MAX_VALUE
            var curGroupNameReadPending = false
            var curKey = ""
            var curHost = ""
            var curUser = ""
            var curPass = ""
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "Group" -> {
                            groupDepth++
                            curGroupNameReadPending = true
                        }
                        "Name" -> if (curGroupNameReadPending && !inEntry) {
                            curGroupNameReadPending = false
                            val gName = parser.nextText().trim().lowercase()
                            if ((gName == "recycle bin" || gName == "trash" || gName == "thùng rác") && groupDepth < recycleDepth) {
                                recycleDepth = groupDepth
                            }
                        }
                        "History" -> inHistory = true
                        "Entry" -> if (!inHistory && groupDepth < recycleDepth) {
                            curGroupNameReadPending = false
                            inEntry = true
                            curHost = ""
                            curUser = ""
                            curPass = ""
                        }
                        "Key" -> if (inEntry && !inHistory) curKey = parser.nextText().trim()
                        "Value" -> if (inEntry && !inHistory) {
                            val v = parser.nextText()
                            when (curKey.lowercase()) {
                                "url" -> curHost = extractCleanHost(v)
                                "username" -> curUser = v.trim()
                                "password" -> curPass = v
                            }
                            curKey = ""
                        }
                    }
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "Group" -> {
                            if (groupDepth == recycleDepth) recycleDepth = Int.MAX_VALUE
                            if (groupDepth > 0) groupDepth--
                            curGroupNameReadPending = false
                        }
                        "History" -> inHistory = false
                        "Entry" -> if (inEntry && !inHistory) {
                            inEntry = false
                            if (curHost.isNotEmpty() && curUser.isNotEmpty() && curPass.isNotEmpty()) {
                                candidates.add(ImportCandidate(curHost, curUser, curPass))
                            } else {
                                preSkipped++
                            }
                        }
                    }
                }
                ev = parser.next()
            }
        } catch (_: Exception) {
            return CsvImportResult(0, preSkipped + 1)
        }
        return commitCandidates(ctx, candidates, preSkipped, policy, onProgress)
    }

    private fun collectJsonHosts(arr: JSONArray?, field: String): List<String> {
        if (arr == null) return emptyList()
        val set = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val h = extractCleanHost(arr.optJSONObject(i)?.optString(field, "").orEmpty())
            if (h.isNotEmpty()) set.add(h)
        }
        return set.toList()
    }

    private fun collectJsonStringHosts(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val set = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val h = extractCleanHost(arr.optString(i, ""))
            if (h.isNotEmpty()) set.add(h)
        }
        return set.toList()
    }

    private fun commitCandidates(
        ctx: Context,
        candidates: List<ImportCandidate>,
        preSkipped: Int,
        policy: DuplicatePolicy,
        onProgress: ((Int) -> Unit)?
    ): CsvImportResult {
        if (candidates.isEmpty()) return CsvImportResult(0, preSkipped)
        val existingSet = HashSet<String>()
        if (policy == DuplicatePolicy.SKIP_EXISTING) {
            for (e in YuePrefsClient.loadCredentials(ctx)) {
                existingSet.add("${e.host.lowercase()}|${e.username}")
            }
        }
        var imported = 0
        var skipped = preSkipped
        val total = candidates.size
        for (i in candidates.indices) {
            val c = candidates[i]
            val key = "${c.host}|${c.username}"
            if (policy == DuplicatePolicy.SKIP_EXISTING && key in existingSet) {
                skipped++
            } else if (saveLogin(ctx, c.host, c.username, c.password)) {
                existingSet.add(key)
                imported++
            } else {
                skipped++
            }
            if (onProgress != null && (i % 8 == 0 || i == candidates.lastIndex)) {
                onProgress(((i + 1) * 100) / total)
            }
        }
        return CsvImportResult(imported, skipped)
    }

    private fun detectCsvDelimiter(text: String): Char {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return ','
        var commas = 0
        var semis = 0
        var tabs = 0
        var inQ = false
        for (ch in firstLine) {
            when {
                ch == '"' -> inQ = !inQ
                !inQ && ch == ',' -> commas++
                !inQ && ch == ';' -> semis++
                !inQ && ch == '\t' -> tabs++
            }
        }
        return when {
            semis > commas && semis >= tabs -> ';'
            tabs > commas && tabs > semis -> '\t'
            else -> ','
        }
    }

    fun exportCsv(ctx: Context): Pair<Int, String> {
        val entries = YuePrefsClient.loadCredentials(ctx)
        val sb = StringBuilder("name,url,username,password\n")
        var count = 0
        for (e in entries) {
            val plain = decryptEntry(e)
            if (plain.isEmpty()) continue
            sb.append(csvEscape(e.host)).append(',')
                .append(csvEscape("https://${e.host}")).append(',')
                .append(csvEscape(e.username)).append(',')
                .append(csvEscape(plain)).append('\n')
            count++
        }
        return count to sb.toString()
    }

    private fun csvEscape(field: String): String {
        return if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"${field.replace("\"", "\"\"")}\""
        } else {
            field
        }
    }

    private fun parseCsvRows(text: String, delimiter: Char = ','): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = text.length
        while (i < len) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    delimiter -> {
                        row.add(cell.toString())
                        cell.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < len && text[i + 1] == '\n') i++
                        row.add(cell.toString())
                        cell.setLength(0)
                        if (row.any { it.isNotBlank() }) rows.add(row)
                        row = mutableListOf()
                    }
                    '\n' -> {
                        row.add(cell.toString())
                        cell.setLength(0)
                        if (row.any { it.isNotBlank() }) rows.add(row)
                        row = mutableListOf()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            if (row.any { it.isNotBlank() }) rows.add(row)
        }
        return rows
    }
}
