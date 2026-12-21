/**
 * Yue Hub Cloudflare Worker (isolated Cloudflare account `tichphong.workers.dev`).
 *
 * Endpoints:
 *   GET /extensions.json  - Auto-synced community & curated .user.js catalog (60+ high-utility scripts)
 *   GET /themes.json      - Official & community .yth theme catalog (Nhac Quan + Honor Liquid Glass)
 *   GET /ota              - Cached latest release JSON proxy for Yue Browser (15 min TTL)
 *   GET /health           - Worker status & catalog freshness
 *   GET /shields/hotfix.txt - Small "Yue Hotfix" filter list, changed between app releases
 *   GET /sniff-rules.json - Per-site rules for the media sniffer (ignore patterns, Referer, minimum length)
 *   PUT /admin/rules/{hotfix|sniff}?key= - Maintainer replaces either file without a redeploy
 */

import HOTFIX_DEFAULT from "../rules/hotfix.txt";
import SNIFF_DEFAULT from "../rules/sniff-rules.json";
import AI_MANIFEST_DEFAULT from "../rules/ai-manifest.json";
// Signed in advance by scripts/sign_ai_skills.py; served untouched so the app can check the signature.
import AI_SKILLS from "../rules/ai-skills.json";
import YOYO_COMMANDS from "../rules/yoyo-commands.json";

const CATALOG_KV_KEY = "yue:extensions:catalog:v2";
const THEMES_KV_KEY = "yue:themes:catalog:v4";
const RULES_KV = { hotfix: "yue:rules:hotfix:v1", sniff: "yue:rules:sniff:v1" };
const OTA_CACHE_PREFIX = "yue:ota:v1:";
const GITHUB_HEADERS = {
  "User-Agent": "YueHub-Worker/1.1 (+https://github.com/doccosau/Yue-Browser)",
  "Accept": "application/vnd.github+json"
};

// Only Yue's own releases are proxied; the endpoint is not a general GitHub API relay.
const OTA_ALLOWED_REPOS = new Set(["doccosau/yue-browser"]);

/** True when `?key=` matches the ADMIN_KEY secret (set with `wrangler secret put ADMIN_KEY`). */
function isAdmin(env, url) {
  const expected = env.ADMIN_KEY;
  const given = url.searchParams.get("key") || "";
  if (!expected || given.length !== expected.length) return false;
  let diff = 0;
  for (let i = 0; i < expected.length; i++) diff |= expected.charCodeAt(i) ^ given.charCodeAt(i);
  return diff === 0;
}

const AWESOME_LIST_URL = "https://raw.githubusercontent.com/awesome-scripts/awesome-userscripts/master/README.md";

// Core curated upstream scripts (always valid HTTPS .user.js URLs auto-parsed for live version & headers)
const ESSENTIAL_SEEDS = [
  { codeUrl: "https://raw.githubusercontent.com/doccosau/Yue-Browser/main/extensions/yue-voice-reader.user.js", homeUrl: "https://doccosau.github.io/Yue-Browser/", stars: 99999 },
  { codeUrl: "https://raw.githubusercontent.com/doccosau/Yue-Browser/main/extensions/yue-eq.user.js", homeUrl: "https://doccosau.github.io/Yue-Browser/", stars: 99998 },
  { codeUrl: "https://raw.githubusercontent.com/Anarios/return-youtube-dislike/main/Extensions/UserScript/Return%20Youtube%20Dislike.user.js", homeUrl: "https://github.com/Anarios/return-youtube-dislike", stars: 13900 },
  { codeUrl: "https://raw.githubusercontent.com/zerodytrash/Simple-YouTube-Age-Restriction-Bypass/main/dist/Simple-YouTube-Age-Restriction-Bypass.user.js", homeUrl: "https://github.com/zerodytrash/Simple-YouTube-Age-Restriction-Bypass", stars: 2500 },
  { codeUrl: "https://raw.githubusercontent.com/TheRealJoelmatic/RemoveAdblockThing/main/Youtube-Ad-blocker-Reminder-Remover.user.js", homeUrl: "https://github.com/TheRealJoelmatic/RemoveAdblockThing", stars: 6000 },
  { codeUrl: "https://userscripts.adtidy.org/release/adguard-extra/1.0/adguard-extra.user.js", homeUrl: "https://github.com/AdguardTeam/AdGuardExtra", stars: 5200 },
  { codeUrl: "https://github.com/adsbypasser/adsbypasser/releases/latest/download/adsbypasser.lite.user.js", homeUrl: "https://github.com/adsbypasser/adsbypasser", stars: 4100 },
  { codeUrl: "https://codeberg.org/mthsk/userscripts/raw/branch/master/simple-sponsor-skipper/simple-sponsor-skipper.user.js", homeUrl: "https://codeberg.org/mthsk/userscripts", stars: 3200 },
  { codeUrl: "https://update.greasyfork.org/scripts/498145/Youtube%20HD%20Premium.user.js", homeUrl: "https://greasyfork.org/scripts/498145", stars: 3100 },
  { codeUrl: "https://raw.githubusercontent.com/qsniyg/maxurl/master/userscript.user.js", homeUrl: "https://github.com/qsniyg/maxurl", stars: 1700 },
  { codeUrl: "https://raw.githubusercontent.com/XIU2/UserScript/master/Autopage.user.js", homeUrl: "https://github.com/XIU2/UserScript", stars: 10300 },
  { codeUrl: "https://raw.githubusercontent.com/XIU2/UserScript/master/DarkMode.user.js", homeUrl: "https://github.com/XIU2/UserScript", stars: 10300 },
  { codeUrl: "https://update.greasyfork.org/scripts/424595/Night%20Mode.user.js", homeUrl: "https://greasyfork.org/scripts/424595", stars: 2900 },
  { codeUrl: "https://github.com/immersive-translate/immersive-translate/releases/latest/download/immersive-translate.user.js", homeUrl: "https://github.com/immersive-translate/immersive-translate", stars: 20000 },
  { codeUrl: "https://update.greasyfork.org/scripts/536284/Ultimate-Text-Selection-Translator.user.js", homeUrl: "https://greasyfork.org/scripts/536284", stars: 1800 },
  { codeUrl: "https://update.greasyfork.org/scripts/438684/Pagetual.user.js", homeUrl: "https://github.com/hoothin/UserScripts", stars: 4400 },
  { codeUrl: "https://update.greasyfork.org/scripts/24204/Picviewer%20CE%2B.user.js", homeUrl: "https://github.com/hoothin/UserScripts", stars: 4400 },
  { codeUrl: "https://update.greasyfork.org/scripts/428243/Don%27t%20track%20me%20Google.user.js", homeUrl: "https://greasyfork.org/scripts/428243", stars: 2600 },
  { codeUrl: "https://update.greasyfork.org/scripts/4255/Linkify%20Plus%20Plus.user.js", homeUrl: "https://greasyfork.org/scripts/4255", stars: 2100 },
  { codeUrl: "https://update.greasyfork.org/scripts/469594/Double-click%20Image%20Downloader.user.js", homeUrl: "https://greasyfork.org/scripts/469594", stars: 1600 },
  { codeUrl: "https://raw.githubusercontent.com/Zingzy/instagram-background-play/main/instagram-background-play.user.js", homeUrl: "https://github.com/Zingzy/instagram-background-play", stars: 1400 },
  { codeUrl: "https://update.greasyfork.org/scripts/32/Show%20Password%20onMouseOver.user.js", homeUrl: "https://greasyfork.org/scripts/32", stars: 1500 },
  { codeUrl: "https://raw.githubusercontent.com/RobertWesner/YouTube-Play-All/main/script.user.js", homeUrl: "https://github.com/RobertWesner/YouTube-Play-All", stars: 1300 },
  { codeUrl: "https://raw.githubusercontent.com/Mr-Comand/youtube-shorts-remover-tampermonkey/main/base.user.js", homeUrl: "https://github.com/Mr-Comand/youtube-shorts-remover-tampermonkey", stars: 950 },
  { codeUrl: "https://raw.githubusercontent.com/makise-homura/watch-youtube-shorts-as-normal-videos/master/watch-youtube-shorts-as-normal-videos.user.js", homeUrl: "https://github.com/makise-homura/watch-youtube-shorts-as-normal-videos", stars: 900 },
  { codeUrl: "https://raw.githubusercontent.com/NullDev/YT-Anti-Anti-Adblock/master/yt-anti-anti-adblock.user.js", homeUrl: "https://github.com/NullDev/YT-Anti-Anti-Adblock", stars: 1100 },
  { codeUrl: "https://raw.githubusercontent.com/KervynH/Focused-YouTube/main/main.user.js", homeUrl: "https://github.com/KervynH/Focused-YouTube", stars: 850 },
  { codeUrl: "https://update.greasyfork.org/scripts/462804/KeepChatGPT.user.js", homeUrl: "https://github.com/xcanwin/KeepChatGPT", stars: 14900 },
  { codeUrl: "https://update.greasyfork.org/scripts/406540/Undiscord.user.js", homeUrl: "https://github.com/victornpb/undiscord", stars: 6700 },
  { codeUrl: "https://raw.githubusercontent.com/Mottie/GitHub-userscripts/master/github-sort-content.user.js", homeUrl: "https://github.com/Mottie/GitHub-userscripts", stars: 2050 }
];

const BLOCKED_NOISE_PATTERNS = [
  "pan.baidu.com",
  "yun.baidu.com",
  "bbs.3dmgame.com",
  "52pojie.cn",
  "blog.csdn.net",
  "zhihu.com",
  "bilibili.com",
  "iqiyi.com",
  "v.qq.com",
  "youku.com",
  "douyu.com",
  "xiaohongshu.com",
  "/beta/",
  "userscript_smaller.user.js",
  "416688"
];

// Exclude desktop-only interactions (hover/mouseover, keyboard hotkeys, widescreen bars, mouse double-click)
const DESKTOP_ONLY_PATTERNS = [
  "mouseover",
  "onmouseover",
  "hotkey",
  "keyboard shortcut",
  "keybind",
  "double-click",
  "double click",
  "widescreen",
  "tooltip",
  "wiki sidebar",
  "tab icon",
  "youtube-classic",
  "share-google-slides",
  "amazon-wishlist",
  "pricelens",
  "letterboxd",
  "stremio",
  "play sound when finish generating"
];

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") {
      return corsJson({ ok: true }, 204);
    }
    if (url.pathname.startsWith("/admin/rules/")) {
      return handleRulesAdmin(request, env, url);
    }
    if (request.method !== "GET") {
      return corsJson({ error: "Method not allowed" }, 405);
    }

    if (url.pathname === "/health" || url.pathname === "/") {
      const cached = await readCatalog(env, request);
      return corsJson({
        service: "yue-hub-worker",
        status: "ok",
        catalogCount: cached ? cached.items.length : 0,
        updatedAt: cached ? cached.updatedAt : null
      }, 200, 60);
    }

    if (url.pathname === "/extensions.json") {
      const wantsRefresh = url.searchParams.get("refresh") === "1";
      const wantsReset = url.searchParams.get("reset") === "1";
      // Manual rebuilds cost GitHub subrequests and KV writes, so only the maintainer may trigger them.
      if ((wantsRefresh || wantsReset) && !isAdmin(env, url)) {
        return corsJson({ error: "Forbidden" }, 403);
      }
      const force = wantsRefresh;
      const reset = wantsReset;
      const previous = reset ? null : await readCatalog(env, request);
      let catalog = (force || reset) ? null : previous;
      if (!catalog) {
        const fresh = await syncCatalog(env, previous);
        if (fresh.items.length > 0) {
          catalog = fresh;
          ctx.waitUntil(persistCatalog(env, request, catalog));
        } else if (previous) {
          catalog = previous;
        } else {
          catalog = fresh;
        }
      }
      return corsJson(catalog, 200, 3600);
    }

    if (url.pathname === "/themes.json") {
      const wantsRefresh = url.searchParams.get("refresh") === "1";
      if (wantsRefresh && !isAdmin(env, url)) {
        return corsJson({ error: "Forbidden" }, 403);
      }
      let catalog = wantsRefresh ? null : await readThemesCatalog(env, request);
      if (!catalog) {
        catalog = await syncThemesCatalog();
        if (catalog.items.length > 0) {
          ctx.waitUntil(persistThemesCatalog(env, request, catalog));
        }
      }
      return corsJson(catalog, 200, 3600);
    }

    if (url.pathname === "/shields/hotfix.txt") {
      const text = await readRules(env, "hotfix");
      return new Response(text, {
        headers: {
          "Content-Type": "text/plain; charset=utf-8",
          "Access-Control-Allow-Origin": "*",
          "Cache-Control": "public, max-age=1800"
        }
      });
    }

    if (url.pathname === "/sniff-rules.json") {
      const text = await readRules(env, "sniff");
      return new Response(text, {
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Access-Control-Allow-Origin": "*",
          "Cache-Control": "public, max-age=1800"
        }
      });
    }

    if (url.pathname === "/ai-manifest.json") {
      return corsJson(AI_MANIFEST_DEFAULT, 200, 21600);
    }

    if (url.pathname === "/ai-skills.json") {
      return corsJson(AI_SKILLS, 200, 3600);
    }

    if (url.pathname === "/yoyo-commands.json") {
      return corsJson(YOYO_COMMANDS, 200, 3600);
    }

    if (url.pathname === "/ota") {
      const repo = url.searchParams.get("repo") || "doccosau/Yue-Browser";
      if (!OTA_ALLOWED_REPOS.has(repo.toLowerCase())) {
        return corsJson({ error: "Repo not allowed" }, 400);
      }
      const ota = await getCachedOtaRelease(env, request, repo, ctx);
      return corsJson(ota.body, ota.status, 900);
    }

    return corsJson({ error: "Not found" }, 404);
  },

  async scheduled(_event, env, ctx) {
    const req = new Request("https://yue-hub.internal/extensions.json");
    const previous = await readCatalog(env, req);
    const fresh = await syncCatalog(env, previous);
    if (fresh.items.length > 0) {
      ctx.waitUntil(persistCatalog(env, req, fresh));
    }
  }
};

/** The maintainer's copy in KV when there is one, otherwise the copy bundled at deploy time. */
async function readRules(env, kind) {
  if (env.EXTENSIONS_KV) {
    try {
      const v = await env.EXTENSIONS_KV.get(RULES_KV[kind]);
      if (v) return v;
    } catch (_) {}
  }
  return kind === "hotfix" ? HOTFIX_DEFAULT : JSON.stringify(SNIFF_DEFAULT);
}

async function handleRulesAdmin(request, env, url) {
  const kind = url.pathname.slice("/admin/rules/".length);
  if (!(kind in RULES_KV)) return corsJson({ error: "Not found" }, 404);
  if (!isAdmin(env, url)) return corsJson({ error: "Forbidden" }, 403);
  if (!env.EXTENSIONS_KV) return corsJson({ error: "No storage" }, 500);
  if (request.method === "DELETE") {
    await env.EXTENSIONS_KV.delete(RULES_KV[kind]);
    return corsJson({ ok: true, kind, source: "bundled" });
  }
  if (request.method !== "PUT") return corsJson({ error: "Method not allowed" }, 405);
  const text = await request.text();
  if (text.length > 512 * 1024) return corsJson({ error: "Too large" }, 413);
  if (kind === "sniff") {
    try {
      const parsed = JSON.parse(text);
      if (parsed.schema !== 1 || !Array.isArray(parsed.sites)) throw new Error("schema");
      for (const site of parsed.sites) {
        for (const re of site.ignore || []) new RegExp(re);
      }
    } catch (e) {
      return corsJson({ error: "Invalid sniff rules: " + e.message }, 400);
    }
  }
  await env.EXTENSIONS_KV.put(RULES_KV[kind], text);
  return corsJson({ ok: true, kind, bytes: text.length });
}

async function readCatalog(env, request) {
  if (env.EXTENSIONS_KV) {
    try {
      const raw = await env.EXTENSIONS_KV.get(CATALOG_KV_KEY, "json");
      if (raw && Array.isArray(raw.items) && raw.items.length > 0) return raw;
    } catch (_) {}
  }
  try {
    const cache = caches.default;
    const hit = await cache.match(new Request(new URL("/extensions.json", request.url).toString()));
    if (hit) {
      const parsed = await hit.json();
      if (parsed && Array.isArray(parsed.items) && parsed.items.length > 0) return parsed;
    }
  } catch (_) {}
  return null;
}

async function persistCatalog(env, request, catalog) {
  const payload = JSON.stringify(catalog);
  if (env.EXTENSIONS_KV) {
    try {
      await env.EXTENSIONS_KV.put(CATALOG_KV_KEY, payload, { expirationTtl: 86400 * 3 });
    } catch (_) {}
  }
  try {
    const cacheUrl = new URL("/extensions.json", request.url).toString();
    await caches.default.put(
      new Request(cacheUrl),
      new Response(payload, {
        headers: {
          "Content-Type": "application/json; charset=utf-8",
          "Cache-Control": "public, max-age=21600"
        }
      })
    );
  } catch (_) {}
}

function isBlockedNoise(text) {
  const low = String(text || "").toLowerCase();
  return BLOCKED_NOISE_PATTERNS.some((p) => low.includes(p)) ||
    DESKTOP_ONLY_PATTERNS.some((p) => low.includes(p));
}

function nameFromCodeUrl(codeUrl) {
  const seg = decodeURIComponent((codeUrl.split("/").pop() || "").split("?")[0]);
  return seg.replace(/\.user\.js$/i, "").replace(/[-_]+/g, " ").trim() || "Userscript";
}

function inferHomeUrl(codeUrl) {
  try {
    const u = new URL(codeUrl);
    if (u.hostname === "raw.githubusercontent.com") {
      const parts = u.pathname.split("/").filter(Boolean);
      if (parts.length >= 2) return `https://github.com/${parts[0]}/${parts[1]}`;
    }
    if (u.hostname === "update.greasyfork.org") {
      const m = u.pathname.match(/\/scripts\/(\d+)/);
      if (m) return `https://greasyfork.org/scripts/${m[1]}`;
    }
    if (u.hostname === "github.com") {
      const parts = u.pathname.split("/").filter(Boolean);
      if (parts.length >= 2) return `https://github.com/${parts[0]}/${parts[1]}`;
    }
  } catch (_) {}
  return "";
}

async function collectSeeds(env) {
  const seedMap = new Map();
  for (const s of ESSENTIAL_SEEDS) {
    if (!seedMap.has(s.codeUrl)) {
      seedMap.set(s.codeUrl, { ...s, score: 100000 + s.stars });
    }
  }

  // 1 fetch: community curated awesome-userscripts README
  try {
    const res = await fetch(AWESOME_LIST_URL, { headers: { "User-Agent": GITHUB_HEADERS["User-Agent"] } });
    if (res.ok) {
      const md = await res.text();
      const re = /https:\/\/[^\s)"'<>]+\.user\.js/g;
      let m;
      while ((m = re.exec(md)) !== null && seedMap.size < 90) {
        const u = m[0];
        if (isBlockedNoise(u)) continue;
        if (!seedMap.has(u)) {
          seedMap.set(u, {
            codeUrl: u,
            homeUrl: inferHomeUrl(u),
            stars: 1200,
            score: 50000
          });
        }
      }
    }
  } catch (_) {}

  // Up to 12 additional GitHub discovery scripts (within subrequest budget)
  try {
    const ghHeaders = { ...GITHUB_HEADERS };
    if (env.GITHUB_TOKEN) ghHeaders["Authorization"] = `Bearer ${env.GITHUB_TOKEN}`;
    const q = encodeURIComponent("topic:tampermonkey mobile OR youtube OR copy OR bypass OR dark OR translate stars:>25 NOT baidu NOT bilibili NOT csdn NOT zhihu");
    const apiRes = await fetch(
      `https://api.github.com/search/repositories?q=${q}&sort=stars&order=desc&per_page=10`,
      { headers: ghHeaders }
    );
    if (apiRes.ok) {
      const data = await apiRes.json();
      const candidates = (data.items || []).filter((r) =>
        r && r.full_name && !r.archived && !isBlockedNoise(r.full_name + " " + (r.description || ""))
      ).slice(0, 6);
      const repoHits = await Promise.all(candidates.map(async (r) => {
        try {
          const htmlRes = await fetch(`https://github.com/${r.full_name}`, {
            headers: { "User-Agent": "Mozilla/5.0 (compatible; YueHub/1.1)" }
          });
          if (!htmlRes.ok) return [];
          const html = await htmlRes.text();
          const escaped = r.full_name.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
          const re = new RegExp(`/${escaped}/blob/[^/]+/([^"'<>\\s]+\\.user\\.js)`, "gi");
          const out = [];
          let m;
          while ((m = re.exec(html)) !== null && out.length < 2) {
            const fp = decodeURIComponent(m[1]);
            if (fp.toLowerCase().endsWith(".dev.user.js")) continue;
            const enc = fp.split("/").map((seg) => encodeURIComponent(seg)).join("/");
            const rawUrl = `https://raw.githubusercontent.com/${r.full_name}/${r.default_branch || "main"}/${enc}`;
            if (!isBlockedNoise(rawUrl)) {
              out.push({
                codeUrl: rawUrl,
                homeUrl: r.html_url || `https://github.com/${r.full_name}`,
                stars: r.stargazers_count || 100,
                descFallback: r.description || "",
                authorFallback: r.owner?.login || r.full_name.split("/")[0],
                score: r.stargazers_count || 100
              });
            }
          }
          return out;
        } catch (_) {
          return [];
        }
      }));
      for (const arr of repoHits) {
        for (const s of arr) {
          if (!seedMap.has(s.codeUrl)) seedMap.set(s.codeUrl, s);
        }
      }
    }
  } catch (_) {}

  return Array.from(seedMap.values()).slice(0, 75);
}

async function syncCatalog(env, previousCatalog) {
  const prevByUrl = new Map();
  if (previousCatalog && Array.isArray(previousCatalog.items)) {
    for (const item of previousCatalog.items) {
      if (item && item.codeUrl) prevByUrl.set(item.codeUrl, item);
    }
  }

  const seeds = await collectSeeds(env);
  const itemsByUrl = new Map();

  // Keep already-enriched items & queue un-enriched / oldest items up to <= 28 header fetches (Cloudflare Free 50-subrequest limit safe!)
  const toEnrich = [];
  for (const seed of seeds) {
    const prev = prevByUrl.get(seed.codeUrl);
    // First-party Yue scripts are always re-read so version/description bumps show up on the next sync.
    const firstParty = seed.codeUrl.indexOf("/doccosau/Yue-Browser/") !== -1;
    if (firstParty) {
      toEnrich.unshift(seed);
    } else if (prev && prev.enriched === true) {
      itemsByUrl.set(seed.codeUrl, { ...prev, stars: Math.max(prev.stars || 0, seed.stars || 0) });
    } else {
      toEnrich.push(seed);
    }
  }

  // Enrich up to 28 seeds in bounded parallel batches of 7
  const batchTarget = toEnrich.slice(0, 28);
  const batchSize = 7;
  for (let i = 0; i < batchTarget.length; i += batchSize) {
    const chunk = batchTarget.slice(i, i + batchSize);
    const parsed = await Promise.all(chunk.map((s) => fetchAndParseHeader(s)));
    for (let j = 0; j < chunk.length; j++) {
      const seed = chunk[j];
      const meta = parsed[j];
      if (!meta || !meta.ok) {
        const prevItem = prevByUrl.get(seed.codeUrl);
        if (prevItem) itemsByUrl.set(seed.codeUrl, prevItem);
        continue;
      }
      if (isBlockedNoise(seed.codeUrl + " " + meta.name + " " + meta.description)) continue;
      itemsByUrl.set(seed.codeUrl, {
        id: seed.codeUrl,
        name: meta.name || nameFromCodeUrl(seed.codeUrl),
        version: meta.version || "1.0",
        description: meta.description || seed.descFallback || "",
        author: meta.author || seed.authorFallback || "Community",
        stars: seed.stars || 0,
        match: meta.matches.slice(0, 3).join(", "),
        codeUrl: seed.codeUrl,
        homeUrl: seed.homeUrl || inferHomeUrl(seed.codeUrl),
        enriched: true
      });
    }
  }

  // Include remaining un-enriched seeds with clean metadata fallback so full 55-75 catalog is visible right away
  for (const seed of toEnrich.slice(28)) {
    if (itemsByUrl.has(seed.codeUrl)) continue;
    itemsByUrl.set(seed.codeUrl, {
      id: seed.codeUrl,
      name: nameFromCodeUrl(seed.codeUrl),
      version: "latest",
      description: seed.descFallback || "",
      author: seed.authorFallback || "Community",
      stars: seed.stars || 0,
      match: "",
      codeUrl: seed.codeUrl,
      homeUrl: seed.homeUrl || inferHomeUrl(seed.codeUrl),
      enriched: false
    });
  }

  const items = Array.from(itemsByUrl.values()).sort((a, b) => {
    const ea = a.enriched ? 1 : 0;
    const eb = b.enriched ? 1 : 0;
    if (ea !== eb) return eb - ea;
    return (b.stars || 0) - (a.stars || 0);
  });

  return {
    schema: 2,
    source: "yue-curated-community",
    updatedAt: new Date().toISOString(),
    items: items.map(({ enriched, ...publicFields }) => ({ ...publicFields, enriched }))
  };
}

async function fetchAndParseHeader(seed) {
  const result = { ok: false, name: "", version: "", description: "", author: "", matches: [] };
  try {
    const res = await fetch(seed.codeUrl, {
      headers: { "User-Agent": GITHUB_HEADERS["User-Agent"], "Range": "bytes=0-32767" }
    });
    if (!res.ok) return result;
    const ct = (res.headers.get("content-type") || "").toLowerCase();
    if (ct.includes("text/html")) return result;
    const text = (await res.text()).slice(0, 32768);
    const start = text.indexOf("==UserScript==");
    if (start < 0) return result;
    const rawEnd = text.indexOf("==/UserScript==", start);
    const end = rawEnd > start ? rawEnd : text.length;
    result.ok = true;
    const block = text.slice(start, end);
    let enName = "";
    let enDesc = "";
    for (const line of block.split(/\r?\n/)) {
      const m = line.match(/\/\/\s*@([A-Za-z0-9:_-]+)\s+(.+)/);
      if (!m) continue;
      const key = m[1].toLowerCase();
      const val = m[2].trim();
      if (key === "name" && !result.name) result.name = val;
      else if (key === "name:en" && !enName) enName = val;
      else if (key === "version" && !result.version) result.version = val;
      else if (key === "description" && !result.description) result.description = val;
      else if (key === "description:en" && !enDesc) enDesc = val;
      else if (key === "author" && !result.author) result.author = val;
      else if ((key === "match" || key === "include") && result.matches.length < 4) result.matches.push(val);
    }
    if (enName) result.name = enName;
    if (enDesc) result.description = enDesc;
  } catch (_) {}
  return result;
}

async function getCachedOtaRelease(env, request, repo, ctx) {
  const kvKey = `${OTA_CACHE_PREFIX}${repo}`;
  if (env.EXTENSIONS_KV) {
    try {
      const cached = await env.EXTENSIONS_KV.get(kvKey, "json");
      if (cached) return { status: 200, body: cached };
    } catch (_) {}
  }
  const ghHeaders = { ...GITHUB_HEADERS };
  if (env.GITHUB_TOKEN) {
    ghHeaders["Authorization"] = `Bearer ${env.GITHUB_TOKEN}`;
  }
  const res = await fetch(`https://api.github.com/repos/${repo}/releases/latest`, { headers: ghHeaders });
  if (!res.ok) {
    return { status: res.status, body: { error: `GitHub returned ${res.status}` } };
  }
  const json = await res.json();
  if (env.EXTENSIONS_KV) {
    ctx.waitUntil(env.EXTENSIONS_KV.put(kvKey, JSON.stringify(json), { expirationTtl: 900 }));
  }
  return { status: 200, body: json };
}

function corsJson(data, status = 200, maxAgeSec = 0) {
  return new Response(status === 204 ? null : JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET, PUT, DELETE, OPTIONS",
      "Cache-Control": maxAgeSec > 0 ? `public, max-age=${maxAgeSec}` : "no-store"
    }
  });
}

const THEME_RAW_BASE = "https://raw.githubusercontent.com/doccosau/Yue-Browser/main/themes/";
const THEME_SEEDS = [
  {
    id: "honor-liquid-glass",
    name: "Frosted Glass",
    author: "Yue Browser Official Team",
    version: "1.0.4",
    category: "honor",
    isDark: false,
    honorLiquidGlass: true,
    useBaseUiColors: true,
    description: "Refractive frosted glass material on toolbars, home cards, menus, and settings.",
    colors: { bg: "#F2F6FA", toolbarBg: "#CCFFFFFF", surface: "#D9FFFFFF", pillBg: "#B3E8F0F8", divider: "#260F172A", textPrimary: "#0F172A", textSecondary: "#475569", accent: "#0EA5E9", accentSoft: "#240EA5E9", danger: "#DC2626" },
    effects: { honorLiquidGlass: true, toolbarAlpha: 204, blurRadius: 36, pillRadiusDp: 22 },
    ntp: { useLunarHalo: true, pattern: "prism-sheen", patternAlpha: 24, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "center", scrimAlpha: 0 }
  },
  {
    id: "jade-classic",
    name: "Xanh Cổ Phong",
    author: "Yue Browser Official Team",
    version: "1.0.3",
    category: "nhacquan",
    isDark: false,
    description: "Nhạc Quán Jade Classic — trúc ngọc & tường vân thanh nhã trên nền bạch ngọc.",
    colors: { bg: "#ECFDF5", toolbarBg: "#FFFFFF", surface: "#FFFFFF", pillBg: "#D1FAE5", divider: "#A7F3D0", textPrimary: "#022C22", textSecondary: "#047857", accent: "#059669", accentSoft: "#1F059669", danger: "#DC2626" },
    effects: { honorLiquidGlass: false, toolbarAlpha: 255, blurRadius: 0, pillRadiusDp: 20 },
    ntp: { useLunarHalo: true, pattern: "jade-cloud", patternAlpha: 22, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "bottom", scrimAlpha: 0 }
  },
  {
    id: "ink-wash",
    name: "Thủy Mặc Sơn Thủy",
    author: "Yue Browser Official Team",
    version: "1.0.3",
    category: "nhacquan",
    isDark: false,
    description: "Nhạc Quán Ink Wash — giấy tuyên chỉ ấm áp cùng nét núi mây thủy mặc trầm tĩnh.",
    colors: { bg: "#F8F5F0", toolbarBg: "#FFFFFF", surface: "#FFFFFF", pillBg: "#EFECE6", divider: "#DDD6CC", textPrimary: "#2C353D", textSecondary: "#50616D", accent: "#68B0AB", accentSoft: "#2468B0AB", danger: "#C93756" },
    effects: { honorLiquidGlass: false, toolbarAlpha: 255, blurRadius: 0, pillRadiusDp: 20 },
    ntp: { useLunarHalo: true, pattern: "ink-mountain", patternAlpha: 20, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "bottom", scrimAlpha: 0 }
  },
  {
    id: "imperial-gold",
    name: "Cung Đình Hoàng Kim",
    author: "Yue Browser Official Team",
    version: "1.0.3",
    category: "nhacquan",
    isDark: true,
    description: "Nhạc Quán Imperial Gold — huyền đêm cung đình điểm xuyết mây chỉ vàng cổ điển.",
    colors: { bg: "#161823", toolbarBg: "#1F2133", surface: "#1F2133", pillBg: "#2A2D42", divider: "#363A54", textPrimary: "#F8FAFC", textSecondary: "#CBD5E1", accent: "#EACD76", accentSoft: "#29EACD76", danger: "#F87171" },
    effects: { honorLiquidGlass: false, toolbarAlpha: 255, blurRadius: 0, pillRadiusDp: 20 },
    ntp: { useLunarHalo: true, pattern: "imperial-frame", patternAlpha: 24, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "bottom", scrimAlpha: 0 }
  },
  {
    id: "deep-red",
    name: "Đỏ Trầm",
    author: "Yue Browser Official Team",
    version: "1.0.3",
    category: "nhacquan",
    isDark: true,
    description: "Tịch Phong Deep Red — đêm chu sa trầm lắng trên nền lụa gấm & ấn triện Cổ Phong.",
    colors: { bg: "#1A0B0D", toolbarBg: "#261013", surface: "#261013", pillBg: "#35171B", divider: "#4A2126", textPrimary: "#FDF2F2", textSecondary: "#E5B4B4", accent: "#EF4444", accentSoft: "#2EEF4444", danger: "#FCA5A5" },
    effects: { honorLiquidGlass: false, toolbarAlpha: 255, blurRadius: 0, pillRadiusDp: 20 },
    ntp: { useLunarHalo: true, pattern: "crimson-seal", patternAlpha: 24, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "bottom", scrimAlpha: 28 }
  },
  {
    id: "purple-dream",
    name: "Tím Mộng Mơ",
    author: "Yue Browser Official Team",
    version: "1.0.3",
    category: "nhacquan",
    isDark: true,
    honorLiquidGlass: true,
    description: "Tịch Phong Purple Dream — đêm tím kính mờ dịu mắt cùng trăng khuyết sương lam & tinh tú.",
    colors: { bg: "#120F24", toolbarBg: "#1C1736", surface: "#1C1736", pillBg: "#28214B", divider: "#3B316B", textPrimary: "#F5F3FF", textSecondary: "#C4B5FD", accent: "#A78BFA", accentSoft: "#2EA78BFA", danger: "#FCA5A5" },
    effects: { honorLiquidGlass: true, toolbarAlpha: 214, blurRadius: 30, pillRadiusDp: 22 },
    ntp: { useLunarHalo: true, pattern: "starlight-mist", patternAlpha: 26, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "center", scrimAlpha: 24 }
  },
  {
    id: "zen",
    name: "Zen",
    author: "Yue Browser Official Team",
    version: "1.0.3",
    category: "nhacquan",
    isDark: false,
    description: "Tịch Phong Zen — vòng Enso & cát thiền tĩnh lặng tập trung.",
    colors: { bg: "#FAFAF9", toolbarBg: "#FFFFFF", surface: "#FFFFFF", pillBg: "#F5F5F4", divider: "#E7E5E4", textPrimary: "#1C1917", textSecondary: "#78716C", accent: "#525252", accentSoft: "#1F525252", danger: "#DC2626" },
    effects: { honorLiquidGlass: false, toolbarAlpha: 255, blurRadius: 0, pillRadiusDp: 20 },
    ntp: { useLunarHalo: true, pattern: "zen-ripple", patternAlpha: 24, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "center", scrimAlpha: 0 }
  },
  {
    id: "tet-holiday",
    name: "Tết Nguyên Đán",
    author: "Yue Browser Official Team",
    version: "1.0.3",
    category: "nhacquan",
    isDark: false,
    description: "Nhạc Quán Tết Nguyên Đán — mai vàng sắc xuân trên nền giấy lụa ấm áp.",
    colors: { bg: "#FFFBEB", toolbarBg: "#FFFFFF", surface: "#FFFFFF", pillBg: "#FEF3C7", divider: "#FDE68A", textPrimary: "#450A0A", textSecondary: "#7F1D1D", accent: "#991B1B", accentSoft: "#1F991B1B", danger: "#DC2626" },
    effects: { honorLiquidGlass: false, toolbarAlpha: 255, blurRadius: 0, pillRadiusDp: 20 },
    ntp: { useLunarHalo: true, pattern: "tet-blossom", patternAlpha: 22, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "bottom", scrimAlpha: 0 }
  },
  {
    id: "tich-phong-dark",
    name: "Tịch Phong Dark",
    author: "Yue Browser Official Team",
    version: "1.0.3",
    category: "nhacquan",
    isDark: true,
    honorLiquidGlass: true,
    description: "Tịch Phong Dark — kính mờ đêm nguyệt thực ngọc lam dịu mắt cho đọc truyện ban đêm.",
    colors: { bg: "#0F172A", toolbarBg: "#1E293B", surface: "#1E293B", pillBg: "#273549", divider: "#334155", textPrimary: "#F1F5F9", textSecondary: "#94A3B8", accent: "#14B8A6", accentSoft: "#2914B8A6", danger: "#F87171" },
    effects: { honorLiquidGlass: true, toolbarAlpha: 214, blurRadius: 32, pillRadiusDp: 22 },
    ntp: { useLunarHalo: true, pattern: "lunar-orbit", patternAlpha: 26, backgroundImage: "ntp_bg.webp", backgroundImageWide: "ntp_bg_wide.webp", anchor: "center", scrimAlpha: 24 }
  }
];

async function readThemesCatalog(env, request) {
  if (env.EXTENSIONS_KV) {
    try {
      const raw = await env.EXTENSIONS_KV.get(THEMES_KV_KEY, "json");
      if (raw && Array.isArray(raw.items) && raw.items.length > 0) return raw;
    } catch (_) {}
  }
  try {
    const cache = caches.default;
    const hit = await cache.match(new Request(new URL("/themes.json?v=4", request.url).toString()));
    if (hit) {
      const parsed = await hit.json();
      if (parsed && Array.isArray(parsed.items) && parsed.items.length > 0) return parsed;
    }
  } catch (_) {}
  return null;
}

async function persistThemesCatalog(env, request, catalog) {
  if (env.EXTENSIONS_KV) {
    try {
      await env.EXTENSIONS_KV.put(THEMES_KV_KEY, JSON.stringify(catalog), { expirationTtl: 6 * 3600 });
    } catch (_) {}
  }
  try {
    const cache = caches.default;
    await cache.put(new Request(new URL("/themes.json?v=4", request.url).toString()), corsJson(catalog, 200, 3600));
  } catch (_) {}
}

async function syncThemesCatalog() {
  const items = await Promise.all(THEME_SEEDS.map(async (seed) => {
    const downloadUrl = `${THEME_RAW_BASE}${seed.id}.yth`;
    try {
      const res = await fetch(downloadUrl, { headers: { "User-Agent": GITHUB_HEADERS["User-Agent"] } });
      if (res.ok) {
        const parsed = await res.json();
        return {
          ...seed,
          name: parsed.name || seed.name,
          author: parsed.author || seed.author,
          version: parsed.version || seed.version,
          isDark: typeof parsed.isDark === "boolean" ? parsed.isDark : seed.isDark,
          description: parsed.description || seed.description,
          colors: parsed.colors || seed.colors,
          effects: parsed.effects || seed.effects || {},
          downloadUrl,
          payload: parsed
        };
      }
    } catch (_) {}
    return {
      ...seed,
      downloadUrl,
      payload: {
        schemaVersion: 1,
        id: seed.id,
        name: seed.name,
        author: seed.author,
        version: seed.version,
        description: seed.description,
        isDark: seed.isDark,
        useBaseUiColors: !!seed.useBaseUiColors,
        colors: seed.colors,
        effects: seed.effects || { honorLiquidGlass: !!seed.honorLiquidGlass, toolbarAlpha: 255, blurRadius: 0, pillRadiusDp: 20 },
        ntp: seed.ntp || { useLunarHalo: true, scrimAlpha: 0 }
      }
    };
  }));
  return {
    schema: 1,
    updatedAt: new Date().toISOString(),
    count: items.length,
    items
  };
}
