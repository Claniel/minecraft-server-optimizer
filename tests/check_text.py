#!/usr/bin/env python3
"""Fail if any tracked text file has a long dash or a spaced double hyphen."""
import subprocess
import sys

SKIP = {"gradlew", "gradlew.bat"}
BAD = ("\u2014", "\u2013", " -" "- ")


def main():
    found = []
    for name in subprocess.check_output(["git", "ls-files"], text=True).splitlines():
        if name in SKIP or name.endswith((".jar", ".png", ".ico")):
            continue
        with open(name, encoding="utf-8", errors="ignore") as fh:
            for number, line in enumerate(fh, 1):
                if any(b in line for b in BAD):
                    found.append(f"{name}:{number}: {line.strip()[:120]}")
    print("\n".join(found) if found else "no long dashes")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
