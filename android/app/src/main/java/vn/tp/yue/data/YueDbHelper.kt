package vn.tp.yue.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Pure Android SQLite storage (zero Room/ORM bloat) backing YueDataProvider.
 * Safely synchronized across processes through YueDataProvider in the main process.
 */
class YueDbHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE kv_settings (
                k TEXT PRIMARY KEY NOT NULL,
                v TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE tabs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                title TEXT NOT NULL,
                is_active INTEGER NOT NULL DEFAULT 0,
                updated_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL,
                visited_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_history_visited ON history(visited_ms DESC)")

        db.execSQL(
            """
            CREATE TABLE bookmarks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL,
                created_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE shortcuts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                url TEXT NOT NULL,
                position INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE site_settings (
                host TEXT PRIMARY KEY NOT NULL,
                shields_disabled INTEGER NOT NULL DEFAULT 0,
                custom_ua TEXT NOT NULL DEFAULT '',
                allow_external_app INTEGER NOT NULL DEFAULT 0,
                block_js INTEGER NOT NULL DEFAULT 0,
                allow_popups INTEGER NOT NULL DEFAULT 0,
                remember_desktop INTEGER NOT NULL DEFAULT 0,
                allow_location INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE downloads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                external_id INTEGER NOT NULL,
                filename TEXT NOT NULL,
                url TEXT NOT NULL,
                local_uri TEXT NOT NULL DEFAULT '',
                mime_type TEXT NOT NULL DEFAULT '',
                total_bytes INTEGER NOT NULL DEFAULT 0,
                downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                status INTEGER NOT NULL DEFAULT 0,
                is_hls INTEGER NOT NULL DEFAULT 0,
                referer_url TEXT NOT NULL DEFAULT '',
                part_path TEXT NOT NULL DEFAULT '',
                created_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE adblock_subscriptions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                url TEXT NOT NULL UNIQUE,
                enabled INTEGER NOT NULL DEFAULT 1,
                builtin INTEGER NOT NULL DEFAULT 0,
                rule_count INTEGER NOT NULL DEFAULT 0,
                last_updated_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        seedDefaultShortcuts(db)
        seedBuiltinSubscriptions(db)
        createV3Tables(db)
    }

    private fun createV3Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS userscripts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                version TEXT NOT NULL DEFAULT '1.0',
                description TEXT NOT NULL DEFAULT '',
                match_rules TEXT NOT NULL DEFAULT '',
                include_rules TEXT NOT NULL DEFAULT '',
                exclude_rules TEXT NOT NULL DEFAULT '',
                run_at TEXT NOT NULL DEFAULT 'document-end',
                code TEXT NOT NULL,
                source_url TEXT NOT NULL DEFAULT '',
                enabled INTEGER NOT NULL DEFAULT 1,
                updated_ms INTEGER NOT NULL DEFAULT 0,
                namespace TEXT NOT NULL DEFAULT '',
                author TEXT NOT NULL DEFAULT '',
                update_url TEXT NOT NULL DEFAULT '',
                meta_json TEXT NOT NULL DEFAULT '{}'
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS credentials (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                host TEXT NOT NULL,
                username TEXT NOT NULL,
                password_enc TEXT NOT NULL,
                updated_ms INTEGER NOT NULL DEFAULT 0,
                UNIQUE(host, username)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // Upgrade existing installs cleanly with official uBlock Origin lists for YouTube & Mobile
            val uboSubs = listOf(
                Triple("uBlock Filters (Ads & YouTube)", "https://ublockorigin.github.io/uAssets/filters/filters.txt", 1),
                Triple("uBlock Quick Fixes (YouTube)", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", 1),
                Triple("uBlock Unbreak", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", 1)
            )
            for ((name, url, en) in uboSubs) {
                val cv = ContentValues().apply {
                    put("name", name)
                    put("url", url)
                    put("enabled", en)
                    put("builtin", 1)
                    put("rule_count", 0)
                    put("last_updated_ms", 0L)
                }
                db.insertWithOnConflict("adblock_subscriptions", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
        if (oldVersion < 3) {
            val cols = arrayOf(
                "ALTER TABLE site_settings ADD COLUMN block_js INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE site_settings ADD COLUMN allow_popups INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE site_settings ADD COLUMN remember_desktop INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE site_settings ADD COLUMN allow_location INTEGER NOT NULL DEFAULT 0"
            )
            for (sql in cols) {
                runCatching { db.execSQL(sql) }
            }
            createV3Tables(db)
        }
        if (oldVersion < 4) {
            val v4Cols = arrayOf(
                "ALTER TABLE downloads ADD COLUMN referer_url TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE downloads ADD COLUMN part_path TEXT NOT NULL DEFAULT ''"
            )
            for (sql in v4Cols) {
                runCatching { db.execSQL(sql) }
            }
        }
        if (oldVersion < 5) {
            val v5Cols = arrayOf(
                "ALTER TABLE userscripts ADD COLUMN namespace TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE userscripts ADD COLUMN author TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE userscripts ADD COLUMN update_url TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE userscripts ADD COLUMN meta_json TEXT NOT NULL DEFAULT '{}'"
            )
            for (sql in v5Cols) {
                runCatching { db.execSQL(sql) }
            }
        }
        if (oldVersion < 6) {
            runCatching {
                db.execSQL("UPDATE adblock_subscriptions SET name = 'AdGuard Mobile Ads' WHERE name = 'AdGuard Mobile Ads (Via)'")
            }
        }
    }

    private fun seedDefaultShortcuts(db: SQLiteDatabase) {
        val defaults = listOf(
            "Google" to "https://www.google.com/",
            "YouTube" to "https://m.youtube.com/",
            "VnExpress" to "https://vnexpress.net/",
            "Dân Trí" to "https://dantri.com.vn/",
            "Tinh Tế" to "https://tinhte.vn/",
            "Wikipedia" to "https://vi.wikipedia.org/",
            "GitHub" to "https://github.com/"
        )
        defaults.forEachIndexed { idx, (title, url) ->
            val cv = ContentValues().apply {
                put("title", title)
                put("url", url)
                put("position", idx)
            }
            db.insert("shortcuts", null, cv)
        }
    }

    private fun seedBuiltinSubscriptions(db: SQLiteDatabase) {
        // Full union of Velo + Via + Brave + uBlock Origin filter lists
        data class Sub(val name: String, val url: String, val enabled: Int)
        val subs = listOf(
            Sub("Brave Specific", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-specific.txt", 1),
            Sub("Brave Android Mobile", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-android-specific.txt", 1),
            Sub("Brave Unbreak", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-unbreak.txt", 1),
            Sub("uBlock Filters (Ads & YouTube)", "https://ublockorigin.github.io/uAssets/filters/filters.txt", 1),
            Sub("uBlock Quick Fixes (YouTube)", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", 1),
            Sub("uBlock Unbreak", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", 1),
            Sub("ABPVN (Vietnam Ads)", "https://easylist-downloads.adblockplus.org/abpvn.txt", 1),
            Sub("Peter Lowe AdServers", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext", 1),
            Sub("AdGuard Mobile Ads", "https://filters.adtidy.org/extension/ublock/filters/11.txt", 1),
            Sub("Cookie Notices (EasyList)", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt", 1),
            Sub("EasyList (Global Ads)", "https://easylist.to/easylist/easylist.txt", 0),
            Sub("EasyPrivacy (Trackers)", "https://easylist.to/easylist/easyprivacy.txt", 0),
            Sub("uBlock Annoyances", "https://ublockorigin.github.io/uAssets/filters/annoyances-others.txt", 0),
            Sub("AdGuard Tracking Protection", "https://filters.adtidy.org/extension/ublock/filters/3.txt", 0)
        )
        for (s in subs) {
            val cv = ContentValues().apply {
                put("name", s.name)
                put("url", s.url)
                put("enabled", s.enabled)
                put("builtin", 1)
                put("rule_count", 0)
                put("last_updated_ms", 0L)
            }
            db.insert("adblock_subscriptions", null, cv)
        }
    }

    companion object {
        private const val DB_NAME = "yue_browser.db"
        private const val DB_VERSION = 6
    }
}
