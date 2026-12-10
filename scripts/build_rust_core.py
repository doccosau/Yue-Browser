#!/usr/bin/env python3
"""
Build libyue_core.so for Android ABIs using cargo-ndk with strict 16 KB ELF page alignment
(required by Android 15+ / Google Play) and size-optimized release profile.
"""
import argparse
import glob
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RUST_DIR = os.path.join(ROOT, "rust", "yue-core")
JNILIBS_DIR = os.path.join(ROOT, "android", "app", "src", "main", "jniLibs")


def find_ndk():
    for cand in (
        os.environ.get("ANDROID_NDK_HOME"),
        os.environ.get("ANDROID_NDK_ROOT"),
        os.environ.get("NDK_HOME"),
    ):
        if cand and os.path.isdir(cand):
            return cand
    for sdk in (
        os.environ.get("ANDROID_HOME"),
        os.environ.get("ANDROID_SDK_ROOT"),
        os.path.expanduser("~/Android/Sdk"),
        "/usr/local/lib/android/sdk",
    ):
        if sdk and os.path.isdir(os.path.join(sdk, "ndk")):
            vers = sorted(glob.glob(os.path.join(sdk, "ndk", "*")))
            if vers:
                return vers[-1]
    raise RuntimeError("Android NDK not found. Set ANDROID_NDK_HOME or ANDROID_HOME.")


def verify_16kb_alignment(so_path):
    readelf = "readelf"
    out = subprocess.check_output([readelf, "-W", "-l", so_path], text=True)
    load_lines = [line for line in out.splitlines() if line.strip().startswith("LOAD")]
    assert load_lines, f"No LOAD segments found in {so_path}"
    for line in load_lines:
        align_tok = line.strip().split()[-1]
        align_val = int(align_tok, 16)
        assert align_val >= 0x4000, (
            f"ELF LOAD segment in {so_path} has alignment {align_tok} (< 16KB 0x4000): {line}"
        )


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--abis",
        nargs="+",
        default=["arm64-v8a", "x86_64"],
        help="Android ABIs to compile (default: arm64-v8a x86_64)",
    )
    parser.add_argument("--platform", type=int, default=24, help="Android min API level (default: 24)")
    args = parser.parse_args()

    ndk = find_ndk()
    os.makedirs(JNILIBS_DIR, exist_ok=True)

    env = os.environ.copy()
    env["ANDROID_NDK_HOME"] = ndk
    extra_rustflags = "-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--gc-sections"
    env["RUSTFLAGS"] = (env.get("RUSTFLAGS", "") + " " + extra_rustflags).strip()

    cmd = ["cargo", "ndk", "--platform", str(args.platform), "-o", JNILIBS_DIR]
    for abi in args.abis:
        cmd.extend(["-t", abi])
    cmd.extend(["build", "--release"])

    print(">>", " ".join(cmd), flush=True)
    subprocess.check_call(cmd, cwd=RUST_DIR, env=env)

    for abi in args.abis:
        so_path = os.path.join(JNILIBS_DIR, abi, "libyue_core.so")
        assert os.path.isfile(so_path), f"Missing compiled library: {so_path}"
        verify_16kb_alignment(so_path)
        sz_kb = os.path.getsize(so_path) / 1024.0
        print(f"[RUST BUILD PASS] {abi}/libyue_core.so: {sz_kb:.1f} KiB (16 KB ELF aligned)")


if __name__ == "__main__":
    sys.exit(main() or 0)
