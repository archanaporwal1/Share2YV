#!/usr/bin/env python3
"""
Share2YV Release & Keystore Injector Utility
--------------------------------------------
1) Generate or read a release keystore (.jks) and export clean single-line
   Base64 (`KEYSTORE_BASE64`) ready to copy-paste into GitHub Repository Secrets.
2) Bump `versionCode` and `versionName` in `app/build.gradle.kts` and emit
   `version.json` for the in-app auto-updater popup.
3) Generate CI release metadata (`version.json`) in GitHub Actions.
"""

from __future__ import annotations

import argparse
import base64
import datetime
import getpass
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

import urllib.error
import urllib.request

ROOT_DIR = Path(__file__).resolve().parent
APP_GRADLE_PATH = ROOT_DIR / "app" / "build.gradle.kts"
VERSION_JSON_PATH = ROOT_DIR / "version.json"
DEFAULT_KEYSTORE_PATH = ROOT_DIR / "my-upload-key.jks"
BASE64_OUT_PATH = ROOT_DIR / "keystore_base64.txt"
KEY_ALIAS = "upload"


def read_gradle_version() -> tuple[int, str]:
    text = APP_GRADLE_PATH.read_text(encoding="utf-8")
    code_match = re.search(r"versionCode\s*=\s*(\d+)", text)
    name_match = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    if not code_match or not name_match:
        raise RuntimeError(f"Could not find versionCode/versionName in {APP_GRADLE_PATH}")
    return int(code_match.group(1)), name_match.group(1)


def write_gradle_version(new_code: int, new_name: str) -> None:
    text = APP_GRADLE_PATH.read_text(encoding="utf-8")
    updated = re.sub(r"(versionCode\s*=\s*)\d+", rf"\g<1>{new_code}", text, count=1)
    updated = re.sub(r'(versionName\s*=\s*)"[^"]+"', rf'\g<1>"{new_name}"', updated, count=1)
    APP_GRADLE_PATH.write_text(updated, encoding="utf-8")


def parse_semver(version_str: str) -> tuple[int, int, int]:
    parts = [int(p) for p in re.findall(r"\d+", version_str)]
    while len(parts) < 3:
        parts.append(0)
    return parts[0], parts[1], parts[2]


def format_semver(ver_tuple: tuple[int, int, int]) -> str:
    return f"{ver_tuple[0]}.{ver_tuple[1]}.{ver_tuple[2]}"


def compute_next_version_name(current: str, part: str) -> str:
    major, minor, patch = parse_semver(current)
    if part == "major":
        return f"{major + 1}.0.0"
    if part == "minor":
        return f"{major}.{minor + 1}.0"
    return f"{major}.{minor}.{patch + 1}"


def make_tag_name(version_name: str, version_code: int) -> str:
    return f"v{version_name}-b{version_code}"


def build_apk_url(repo: str | None, version_name: str | None = None, tag_name: str | None = None) -> str:
    if repo:
        clean_repo = repo.strip("/")
        if tag_name and version_name:
            return f"https://github.com/{clean_repo}/releases/download/{tag_name}/Share2YV-v{version_name}-signed.apk"
        return f"https://github.com/{clean_repo}/releases/latest/download/Share2YV-release.apk"
    return "https://yourview.in/share/Share2YV-release.apk"


def fetch_github_releases_state(repo: str, token: str | None) -> tuple[set[str], int, tuple[int, int, int]]:
    """Return (existing_tags, max_published_code, max_published_semver) from GitHub Releases/Tags."""
    existing_tags: set[str] = set()
    max_code = 0
    max_semver = (0, 0, 0)
    clean_repo = repo.strip("/")
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "Share2YV-Release-Injector",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"

    for endpoint in ("releases", "tags"):
        url = f"https://api.github.com/repos/{clean_repo}/{endpoint}?per_page=100"
        req = urllib.request.Request(url, headers=headers, method="GET")
        try:
            with urllib.request.urlopen(req, timeout=12) as resp:
                payload = json.loads(resp.read().decode("utf-8"))
        except (urllib.error.URLError, urllib.error.HTTPError, TimeoutError, json.JSONDecodeError) as exc:
            print(f"Warning: could not query GitHub {endpoint} for {clean_repo}: {exc}", file=sys.stderr)
            continue

        if not isinstance(payload, list):
            continue
        for item in payload:
            tag = item.get("tag_name") if endpoint == "releases" else item.get("name")
            if not tag or not isinstance(tag, str):
                continue
            existing_tags.add(tag)
            rel_match = re.match(r"^v(\d+\.\d+(?:\.\d+)?)(?:-b(\d+))?$", tag)
            if not rel_match:
                continue
            ver_part = rel_match.group(1)
            code_part = rel_match.group(2)
            if code_part:
                max_code = max(max_code, int(code_part))
            parsed = parse_semver(ver_part)
            if parsed > max_semver:
                max_semver = parsed

    return existing_tags, max_code, max_semver


def write_version_manifest(
    version_code: int,
    version_name: str,
    repo: str | None,
    notes: str,
    mandatory: bool,
    tag_name: str | None = None,
) -> Path:
    resolved_tag = tag_name or make_tag_name(version_name, version_code)
    manifest = {
        "versionCode": version_code,
        "versionName": version_name,
        "tagName": resolved_tag,
        "apkUrl": build_apk_url(repo, version_name=version_name, tag_name=resolved_tag),
        "releaseNotes": notes,
        "mandatory": mandatory,
        "publishedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }
    VERSION_JSON_PATH.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    return VERSION_JSON_PATH


def cmd_secrets(args: argparse.Namespace) -> int:
    keystore_path = Path(args.keystore).expanduser().resolve()

    if args.generate or not keystore_path.exists():
        if not keystore_path.exists() and not args.generate:
            print(f"Keystore not found at {keystore_path}. Generating a new upload keystore...")
        keytool = shutil.which("keytool")
        if not keytool:
            print("Error: 'keytool' not found on PATH. Install JDK 17+ and retry.", file=sys.stderr)
            return 1

        store_pw = args.store_password or getpass.getpass("Enter new Keystore password (min 6 chars): ")
        key_pw = args.key_password or getpass.getpass("Enter Key password (press Enter to reuse store password): ")
        if not key_pw:
            key_pw = store_pw
        if len(store_pw) < 6 or len(key_pw) < 6:
            print("Error: Keystore and key passwords must be at least 6 characters.", file=sys.stderr)
            return 1

        dname = args.dname or "CN=Share2YV, OU=Engineering, O=YourView, L=Bengaluru, ST=KA, C=IN"
        cmd = [
            keytool,
            "-genkeypair",
            "-v",
            "-keystore", str(keystore_path),
            "-alias", KEY_ALIAS,
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "10000",
            "-storepass", store_pw,
            "-keypass", key_pw,
            "-dname", dname,
        ]
        subprocess.run(cmd, check=True)
        print(f"Generated release keystore at: {keystore_path}")
    else:
        store_pw = args.store_password or "<your-store-password>"
        key_pw = args.key_password or "<your-key-password>"

    raw_bytes = keystore_path.read_bytes()
    b64_single_line = base64.b64encode(raw_bytes).decode("ascii")
    BASE64_OUT_PATH.write_text(b64_single_line, encoding="utf-8")

    print("\n" + "=" * 72)
    print("GITHUB REPOSITORY SECRETS (Settings -> Secrets and variables -> Actions)")
    print("=" * 72)
    print(f"1) KEYSTORE_BASE64  (also saved to {BASE64_OUT_PATH.name} for easy copy):")
    print(b64_single_line)
    print("-" * 72)
    print(f"2) STORE_PASSWORD : {store_pw}")
    print(f"3) KEY_PASSWORD   : {key_pw}")
    print(f"   (keyAlias in app/build.gradle.kts is fixed to '{KEY_ALIAS}')")
    print("=" * 72)
    return 0


def cmd_bump(args: argparse.Namespace) -> int:
    current_code, current_name = read_gradle_version()
    new_code = current_code + 1
    new_name = args.version if args.version else compute_next_version_name(current_name, args.part)

    write_gradle_version(new_code, new_name)
    repo = args.repo or os.environ.get("GITHUB_REPOSITORY")
    tag_name = make_tag_name(new_name, new_code)
    manifest_path = write_version_manifest(
        version_code=new_code,
        version_name=new_name,
        repo=repo,
        notes=args.notes,
        mandatory=args.mandatory,
        tag_name=tag_name,
    )

    print(f"Updated app/build.gradle.kts: {current_name} ({current_code}) -> {new_name} ({new_code})")
    print(f"Wrote release manifest: {manifest_path}")
    return 0


def cmd_ci_manifest(args: argparse.Namespace) -> int:
    code, name = read_gradle_version()
    repo = args.repo or os.environ.get("GITHUB_REPOSITORY")
    token = os.environ.get("GITHUB_TOKEN") or os.environ.get("GH_TOKEN")

    if args.auto_increment and repo:
        existing_tags, max_code, max_semver = fetch_github_releases_state(repo, token)
        current_semver = parse_semver(name)
        candidate_tag = make_tag_name(name, code)

        if code <= max_code or candidate_tag in existing_tags or current_semver <= max_semver:
            new_code = max(code, max_code) + 1
            base_semver = max(current_semver, max_semver)
            new_name = compute_next_version_name(format_semver(base_semver), args.bump_part)
            while make_tag_name(new_name, new_code) in existing_tags:
                new_code += 1
                new_name = compute_next_version_name(new_name, "patch")
            write_gradle_version(new_code, new_name)
            print(f"Auto-incremented release version: {name} ({code}) -> {new_name} ({new_code})")
            code, name = new_code, new_name

    tag_name = make_tag_name(name, code)
    manifest_path = write_version_manifest(
        version_code=code,
        version_name=name,
        repo=repo,
        notes=args.notes,
        mandatory=args.mandatory,
        tag_name=tag_name,
    )
    print(f"Generated CI manifest {manifest_path} for Share2YV {tag_name} (versionCode={code})")

    github_output = os.environ.get("GITHUB_OUTPUT")
    if github_output:
        with open(github_output, "a", encoding="utf-8") as fh:
            fh.write(f"version_code={code}\n")
            fh.write(f"version_name={name}\n")
            fh.write(f"tag_name={tag_name}\n")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Share2YV Keystore Base64 & Version Injector")
    sub = parser.add_subparsers(dest="command", required=True)

    p_secrets = sub.add_parser("secrets", help="Generate/encode keystore to single-line Base64 for GitHub Secrets")
    p_secrets.add_argument("--keystore", default=str(DEFAULT_KEYSTORE_PATH), help="Path to .jks keystore file")
    p_secrets.add_argument("--generate", action="store_true", help="Force generating a new keystore")
    p_secrets.add_argument("--store-password", default="", help="Keystore password")
    p_secrets.add_argument("--key-password", default="", help="Key password")
    p_secrets.add_argument("--dname", default="", help="Certificate X.509 distinguished name")
    p_secrets.set_defaults(func=cmd_secrets)

    p_bump = sub.add_parser("bump", help="Increment versionCode/versionName and update version.json")
    p_bump.add_argument("--part", choices=["patch", "minor", "major"], default="patch")
    p_bump.add_argument("--version", default="", help="Explicit versionName override (e.g. 1.2.0)")
    p_bump.add_argument("--repo", default="", help="GitHub repository (owner/name)")
    p_bump.add_argument("--notes", default="Performance improvements, bug fixes, and latest Share2YV enhancements.")
    p_bump.add_argument("--mandatory", action="store_true", help="Mark update popup as mandatory")
    p_bump.set_defaults(func=cmd_bump)

    p_ci = sub.add_parser("ci-manifest", help="Generate version.json from app/build.gradle.kts in CI")
    p_ci.add_argument("--repo", default="", help="GitHub repository (owner/name)")
    p_ci.add_argument("--notes", default="New Share2YV signed release available.")
    p_ci.add_argument("--mandatory", action="store_true")
    p_ci.add_argument(
        "--auto-increment",
        action="store_true",
        help="Ensure versionCode and versionName exceed existing GitHub Releases so APKs are never overwritten",
    )
    p_ci.add_argument("--bump-part", choices=["patch", "minor", "major"], default="patch")
    p_ci.set_defaults(func=cmd_ci_manifest)

    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
