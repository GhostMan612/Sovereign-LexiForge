#!/usr/bin/env python3
"""Sideload a GGUF model into LexiForge's on-device model directory."""
import argparse
import subprocess
from pathlib import Path


def main() -> None:
    parser = argparse.ArgumentParser(description="Push a .gguf into the app's files/models")
    parser.add_argument("model", type=Path, help="local .gguf file")
    parser.add_argument("--serial", default="ZT4222BMWN")
    parser.add_argument("--package", default="com.sovereign.lexiforge")
    parser.add_argument("--name", help="destination filename (defaults to source name)")
    args = parser.parse_args()

    if not args.model.is_file():
        raise SystemExit(f"Missing model: {args.model}")
    if args.model.suffix.lower() != ".gguf":
        raise SystemExit("Only .gguf files are supported")

    name = args.name or args.model.name
    adb = ["adb", "-s", args.serial]
    package = args.package
    staged = f"/data/local/tmp/{name}"

    def run(*command: str) -> subprocess.CompletedProcess:
        return subprocess.run([*adb, *command], check=True, text=True, capture_output=True)

    print(f"stopping {package} ...")
    run("shell", "am", "force-stop", package)
    print(f"pushing {args.model.stat().st_size / 1e6:.1f} MB to {staged} ...", flush=True)
    run("push", str(args.model), staged)
    run("shell", "chmod", "666", staged)
    run("shell", "run-as", package, "mkdir", "-p", "files/models")
    run("shell", "run-as", package, "cp", staged, f"files/models/{name}")
    run("shell", "run-as", package, "chmod", "644", f"files/models/{name}")
    listing = run("shell", "run-as", package, "ls", "-l", f"files/models/{name}")
    print(listing.stdout.strip())
    run("shell", "rm", "-f", staged)
    print("launching app ...")
    run("shell", "am", "start", "-n", f"{package}/.MainActivity")
    print("done: Settings > On-Board GGUF should now show this model")


if __name__ == "__main__":
    main()
