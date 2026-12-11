# Yue Hub Worker (Isolated Cloudflare Worker)

Deploy this Worker on a **separate Cloudflare Free account** from Nhạc Quán so the 100,000 req/day quota never collides.

## Features
- **Zero-maintenance Userscript Catalog (`GET /extensions.json`)**: Automatically crawls top public GitHub userscript repositories (`topic:userscript` / `topic:tampermonkey`) every 6 hours via Cron Trigger, parses `// ==UserScript==` headers, and caches in Cloudflare KV + Edge Cache.
- **OTA Release Proxy (`GET /ota?repo=owner/repo`)**: Caches GitHub Releases responses for 15 minutes so mobile IPs never hit anonymous rate limits.
- **Health Check (`GET /health`)**: Returns service status and last catalog sync timestamp.

## Quick Deploy
```bash
cd cloudflare-worker
npx wrangler login        # log in to your dedicated Yue Cloudflare account
npx wrangler kv namespace create EXTENSIONS_KV
# Paste the returned namespace ID into wrangler.toml
# Optional (raises GitHub rate limit to 5000 req/hr):
# npx wrangler secret put GITHUB_TOKEN
npx wrangler deploy
```

Once deployed (e.g. `https://yue-hub.<your-subdomain>.workers.dev`), paste the URL into **Extensions → Browse extensions → Worker Source** inside Yue Browser.
