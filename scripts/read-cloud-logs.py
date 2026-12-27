#!/usr/bin/env python3
import json, re, subprocess, urllib.request
from pathlib import Path

PROJECT_ID = "cekay-322611"
BUILD_GRADLE = Path(__file__).resolve().parent.parent / "app" / "build.gradle.kts"
DB_ID = re.search(r'FIRESTORE_DB_ID",\s*"\\"([^"]+)\\""', BUILD_GRADLE.read_text()).group(1)

def main():
    token = subprocess.check_output(["gcloud", "auth", "print-access-token", "--quiet"], text=True).strip()
    url = f"https://firestore.googleapis.com/v1/projects/{PROJECT_ID}/databases/{DB_ID}/documents:runQuery"
    query = {"structuredQuery": {"from": [{"collectionId": "debug_logs", "allDescendants": True}], "limit": 20}}
    req = urllib.request.Request(
        url,
        data=json.dumps(query).encode(),
        headers={"Authorization": f"Bearer {token}", "X-Goog-User-Project": PROJECT_ID, "Content-Type": "application/json"},
        method="POST",
    )
    rows = json.loads(urllib.request.urlopen(req, timeout=10).read().decode())
    docs = sorted(
        [r["document"] for r in rows if "document" in r],
        key=lambda d: d.get("fields", {}).get("createdAt", {}).get("timestampValue", ""),
        reverse=True,
    )
    if not docs:
        print(f"No logs in {DB_ID} yet.")
        return
    for d in docs:
        f = d.get("fields", {})
        print(
            f"[{f.get('createdAt', {}).get('timestampValue', '-')}] "
            f"{f.get('level', {}).get('stringValue', 'INFO')}/{f.get('tag', {}).get('stringValue', 'App')} "
            f"({f.get('deviceModel', {}).get('stringValue', '')}, v{f.get('appVersion', {}).get('stringValue', '')}): "
            f"{f.get('message', {}).get('stringValue', '')}"
        )
        trace = f.get("stackTrace", {}).get("stringValue", "")
        if trace:
            print("  Stacktrace:", "\n  ".join(trace.splitlines()[:8]))

if __name__ == "__main__":
    main()
