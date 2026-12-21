#!/usr/bin/env python3
"""Sign A Yue's YOYO offline phrasebook catalog for Yue Hub.

Reads cloudflare-worker/rules/yoyo-commands.src.json, validates it against the same
limits enforced in YueDeviceAssistants.kt, and writes cloudflare-worker/rules/yoyo-commands.json
using the maintainer P-256 private key at ~/.config/yue/ai-skills-signing.pem.
"""
import base64, json, os, re, subprocess, sys, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "cloudflare-worker/rules/yoyo-commands.src.json"
OUT = ROOT / "cloudflare-worker/rules/yoyo-commands.json"
APP = ROOT / "android/app/src/main/java/vn/tp/yue/ai/YueDeviceAssistants.kt"
KEY = Path(os.environ.get("YUE_SKILLS_KEY", Path.home() / ".config/yue/ai-skills-signing.pem"))


def const(name):
    m = re.search(rf"const val {name} = ([0-9* ]+)", APP.read_text())
    return eval(m.group(1))


def check(src):
    errs = []
    if src.get("schema") != 1:
        errs.append("schema must be 1")
    if not isinstance(src.get("revision"), int) or src["revision"] <= 0:
        errs.append("revision must be > 0")
    items = src.get("items", [])
    if not isinstance(items, list) or len(items) > const("MAX_YOYO_ITEMS"):
        errs.append("invalid or too many items")
        return errs
    for i, it in enumerate(items):
        zh = (it.get("zh") or "").strip()
        hint = (it.get("hintVi") or "").strip()
        keys = it.get("keys") or []
        if not zh or len(zh) > 120:
            errs.append(f"item {i}: invalid zh")
        if not hint or len(hint) > 160:
            errs.append(f"item {i}: invalid hintVi")
        if not keys or not all(isinstance(k, str) and k.strip() for k in keys):
            errs.append(f"item {i}: invalid keys")
    return errs


def main():
    src = json.loads(SRC.read_text(encoding="utf-8"))
    errs = check(src)
    payload = json.dumps(src, ensure_ascii=False, separators=(",", ":"))
    if len(payload) > const("MAX_YOYO_PAYLOAD"):
        errs.append("payload too large")
    if errs:
        sys.exit("yoyo-commands: " + "; ".join(errs))
    if OUT.exists():
        old = json.loads(json.loads(OUT.read_text(encoding="utf-8"))["payload"])
        if src["revision"] <= old["revision"] and json.loads(payload) != old:
            sys.exit(f"yoyo-commands: content changed, bump revision above {old['revision']}")
    if not KEY.exists():
        sys.exit(f"yoyo-commands: signing key not found at {KEY}")
    data = payload.encode("utf-8")
    sig = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(KEY)], input=data, capture_output=True, check=True).stdout
    pub_b64 = re.search(r'YOYO_PUBLIC_KEY_B64 =\s*"([^"]+)"', APP.read_text()).group(1)
    with tempfile.TemporaryDirectory() as d:
        pub = Path(d, "pub.der")
        pub.write_bytes(base64.b64decode(pub_b64))
        sf = Path(d, "sig")
        sf.write_bytes(sig)
        v = subprocess.run(["openssl", "dgst", "-sha256", "-verify", str(pub), "-keyform", "DER", "-signature", str(sf)], input=data, capture_output=True)
        if v.returncode != 0:
            sys.exit("yoyo-commands: signature does not match app public key")
    OUT.write_text(
        json.dumps({"keyId": "yue-skills-1", "payload": payload, "sig": base64.b64encode(sig).decode()}, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )
    print(f"yoyo-commands: revision {src['revision']}, {len(src['items'])} items, {len(payload)} bytes -> {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
