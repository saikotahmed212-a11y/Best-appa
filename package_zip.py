#!/usr/bin/env python3
"""Packages AutoPilot v7 cleanly into AutoPilot-v7-Fixed.zip, excluding secrets and build caches."""
import os
import zipfile

OUTPUT_ZIP = "AutoPilot-v7-Fixed.zip"
EXCLUDE_DIRS = {".git", ".gradle", "build", "app/build", "__pycache__", ".idea", "public/assets/aistudio"}
EXCLUDE_FILES = {".env", "local.properties", "debug.keystore", OUTPUT_ZIP}

def should_skip(rel_path: str) -> bool:
    norm = rel_path.replace("\\", "/").lstrip("./")
    if not norm:
        return True
    parts = norm.split("/")
    for d in EXCLUDE_DIRS:
        if norm == d or norm.startswith(d + "/") or (d in parts and "/" not in d):
            return True
    if os.path.basename(norm) in EXCLUDE_FILES:
        return True
    if norm.endswith(".apk") or norm.endswith(".aab") or norm.endswith(".zip"):
        return True
    return False

def main():
    count = 0
    with zipfile.ZipFile(OUTPUT_ZIP, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for root, dirs, files in os.walk("."):
            dirs[:] = [d for d in sorted(dirs) if not should_skip(os.path.join(root, d))]
            for fn in sorted(files):
                full = os.path.join(root, fn)
                rel = os.path.relpath(full, ".").replace("\\", "/")
                if should_skip(rel):
                    continue
                zf.write(full, arcname=f"AutoPilot-v7/{rel}")
                count += 1
    size_kb = os.path.getsize(OUTPUT_ZIP) / 1024.0
    print(f"Created {OUTPUT_ZIP} with {count} files ({size_kb:.1f} KB)")

if __name__ == "__main__":
    main()
