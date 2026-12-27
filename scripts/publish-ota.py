#!/usr/bin/env python3
import datetime, json, os, re, subprocess, sys, tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
BUILD_GRADLE = REPO_ROOT / "app" / "build.gradle.kts"
DEFAULT_APK = REPO_ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"

def run(cmd: list[str], input_text: str | None = None) -> str:
    return subprocess.check_output(cmd, cwd=REPO_ROOT, input=input_text, text=True).strip()

def extract_build_info() -> tuple[int, str, str]:
    text = BUILD_GRADLE.read_text(encoding="utf-8")
    vc = int(re.search(r"versionCode\s*=\s*(\d+)", text).group(1))
    vn = re.search(r'versionName\s*=\s*"([^"]+)"', text).group(1)
    repo = re.search(r'GITHUB_REPO",\s*"\\"([^"]+)\\""', text).group(1)
    return vc, vn, repo

def main():
    notes = sys.argv[1] if len(sys.argv) > 1 else "Signed Antigravity OTA Build"
    apk_path = Path(sys.argv[2]) if len(sys.argv) > 2 else DEFAULT_APK
    version_code, version_name, github_repo = extract_build_info()
    slug = github_repo.split("/")[-1]
    apk_name = f"{slug}.apk"
    apk_size = apk_path.stat().st_size
    title = f"Build #{version_code} (v{version_name})"

    apk_blob = run(["git", "hash-object", "-w", str(apk_path)])
    manifest = {
        "versionCode": version_code,
        "versionName": version_name,
        "title": title,
        "notes": notes,
        "apkFileName": apk_name,
        "apkSizeBytes": apk_size,
        "apkDownloadUrl": f"https://github.com/{github_repo}/raw/ota/{apk_name}",
        "publishedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }
    with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False, encoding="utf-8") as tmp:
        json.dump(manifest, tmp, indent=2, ensure_ascii=False)
        tmp_path = tmp.name
    try:
        manifest_blob = run(["git", "hash-object", "-w", tmp_path])
    finally:
        os.unlink(tmp_path)

    tree_sha = run(
        ["git", "mktree"],
        input_text=f"100644 blob {apk_blob}\t{apk_name}\n100644 blob {manifest_blob}\tota-manifest.json\n",
    )
    commit_sha = run(["git", "commit-tree", tree_sha, "-m", f"OTA {title}: {notes}"])
    subprocess.check_call(["git", "push", "-f", "origin", f"{commit_sha}:refs/heads/ota"], cwd=REPO_ROOT)
    print(f"Published {title} ({apk_size // 1024} KB) -> https://github.com/{github_repo}/raw/ota/{apk_name}")

if __name__ == "__main__":
    main()
