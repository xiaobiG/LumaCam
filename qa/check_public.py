#!/usr/bin/env python3
"""Review the Git index, including files that an ignore rule no longer protects.

This check reports paths and rule names only. It does not replace a secrets scanner
or a manual review of commits, release notes, screenshots and APK contents.
"""
from pathlib import PurePosixPath
import hashlib
import re
import subprocess
import sys


def git(*args):
    return subprocess.check_output(["git", *args])


private_names = {
    "local.properties", "keystore.properties", "key.properties", "signing.properties",
    ".gradle", ".idea", ".vscode", ".scratch", ".ds_store", "verification", "build",
    "node_modules", "secrets", "private", "__pycache__", ".env", ".kotlin", "captures",
}
private_suffixes = {
    ".p12", ".key", ".apk", ".zip", ".keystore", ".jks", ".pem", ".cer", ".crt", ".pfx",
    ".aab", ".idsig", ".iml", ".log", ".mp4", ".mov", ".pcm", ".hprof", ".bak", ".so",
}
checks = {
    "home directory": re.compile(r"/(?:Users|home)/[A-Za-z0-9_.-]+/|[A-Za-z]:\\Users\\[^\\]+\\"),
    "local SDK": re.compile(r"(?m)^\s*(?:sdk|ndk)\.dir\s*="),
    "private key": re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----"),
    "access token": re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9]{32,}|github_pat_[\w]{40,}|AKIA[A-Z0-9]{16})\b"),
    "device identifier": re.compile(r"(?i)\b(?:android_serial|device_serial)\s*=\s*[0-9a-z]{8,}"),
}

errors = 0
count = 0
for entry in git("ls-files", "--stage", "-z").split(b"\0"):
    if not entry:
        continue
    metadata, raw_name = entry.split(b"\t", 1)
    mode, sha, stage = metadata.decode().split()
    path = PurePosixPath(raw_name.decode())
    count += 1
    reasons = []
    if mode not in {"100644", "100755"} or stage != "0":
        reasons.append("unexpected file type or unmerged entry")
    elif (private_names.intersection(part.lower() for part in path.parts)
          or path.suffix.lower() in private_suffixes or path.name.startswith(".env.")):
        reasons.append("private or generated path")
    elif str(path) == "app/src/main/assets/person.tflite":
        # Compare against the upstream model card's LFS object ID.
        digest = hashlib.sha256(git("cat-file", "blob", sha)).hexdigest()
        if digest != "0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb":
            reasons.append("unexpected EfficientDet model")
    elif str(path) == "docs/viewer.png":
        # Approved blank login screen. Re-review content and metadata before changing it.
        digest = hashlib.sha256(git("cat-file", "blob", sha)).hexdigest()
        if digest != "c2eabc6ab6fc5f0490bf8b8a59a5f5a51f35a49ecb17ff883e7973e1c32c7a9f":
            reasons.append("screenshot requires review")
    elif str(path) != "gradle/wrapper/gradle-wrapper.jar":
        data = git("cat-file", "blob", sha)
        try:
            text = data.decode("utf-8")
            reasons.extend(rule for rule, pattern in checks.items() if pattern.search(text))
        except UnicodeDecodeError:
            reasons.append("binary requires review")
    if reasons:
        print(f"{path}: {', '.join(reasons)}", file=sys.stderr)
        errors += 1
if errors or not count:
    sys.exit(1)
print(f"Checked {count} indexed files.")
