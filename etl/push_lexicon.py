#!/usr/bin/env python3
"""Sideload a lexicon.db into a debuggable LexiForge install via adb run-as."""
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
    args = parser.parse_args()

    if not args.db.exists():
        raise SystemExit(f"Missing database: {args.db}")
    adb = ["adb", "-s", args.serial]
    package = args.package

    def run(*command: str, check: bool = True) -> subprocess.CompletedProcess:
        return subprocess.run([*adb, *command], check=check, text=True, capture_output=True)

    print(f"stopping {package} ...")
    run("shell", "am", "force-stop", package)
    print(f"pushing {args.db.stat().st_size / 1e6:.1f} MB to device ...")
    run("push", str(args.db), "/sdcard/lexicon.db")
    run("shell", "run-as", package, "mkdir", "-p", "files")
    run("shell", "run-as", package, "rm", "-f", "files/lexicon.db.tmp", "files/lexicon.db.download")
    run("shell", "run-as", package, "cp", "/sdcard/lexicon.db", "files/lexicon.db")
    run("shell", "run-as", package, "chmod", "644", "files/lexicon.db")
    listing = run("shell", "run-as", package, "ls", "-l", "files/lexicon.db")
    print(listing.stdout.strip())
    run("shell", "rm", "-f", "/sdcard/lexicon.db")
    print("launching app ...")
    run("shell", "am", "start", "-n", f"{package}/.MainActivity")
    print("done")


if __name__ == "__main__":
    main()
