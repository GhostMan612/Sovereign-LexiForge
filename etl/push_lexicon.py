#!/usr/bin/env python3
"""Sideload a lexicon.db into a debuggable LexiForge install via adb run-as.

The DB is staged in /data/local/tmp (world-readable) and copied with run-as,
which avoids Android's scoped-storage restrictions on /sdcard.
"""
import argparse
import subprocess
from pathlib import Path

HERE = Path(__file__).resolve().parent
DEFAULT_DB = HERE / "lexicon.db"


def main() -> None:
    parser = argparse.ArgumentParser(description="Push lexicon.db into the app's filesDir")
    parser.add_argument("--db", type=Path, default=DEFAULT_DB)
    parser.add_argument("--serial", default="ZT4222BMWN")
    parser.add_argument("--package", default="com.sovereign.lexiforge")
    parser.add_argument("--reuse-device-copy", action="store_true", help="Skip adb push if already staged on device")
    args = parser.parse_args()

    if not args.db.exists():
        raise SystemExit(f"Missing database: {args.db}")
    adb = ["adb", "-s", args.serial]
    package = args.package
    staged = "/data/local/tmp/lexicon.db"

    def run(*command: str, check: bool = True) -> subprocess.CompletedProcess:
        return subprocess.run([*adb, *command], check=check, text=True, capture_output=True)

    print(f"stopping {package} ...")
    run("shell", "am", "force-stop", package)
    if not args.reuse_device_copy:
        print(f"pushing {args.db.stat().st_size / 1e6:.1f} MB to {staged} ...", flush=True)
        run("push", str(args.db), staged)
    else:
        print(f"reusing {staged}")
    run("shell", "chmod", "666", staged)
    run("shell", "run-as", package, "cp", staged, "files/lexicon.db")
    run("shell", "run-as", package, "chmod", "644", "files/lexicon.db")
    listing = run("shell", "run-as", package, "ls", "-l", "files/lexicon.db")
    print(listing.stdout.strip())
    print("launching app ...")
    run("shell", "am", "start", "-n", f"{package}/.MainActivity")
    print("done")


if __name__ == "__main__":
    main()
