#!/usr/bin/env python3
"""Run the native harness over a directory of images and summarize the results.

The harness embeds a controlled test mark, detects it, restores the image with a
fixed parameter set, and reports fidelity. This script parses those markers,
prints a table, and flags hard failures. Restoration degrading the mark is an
expected outcome (it is the feature), so it is reported but never flagged.

Usage:
    python3 scripts/stress_batch.py test_images/stress
    python3 scripts/stress_batch.py test_images/stress --json-out /tmp/stress.json
"""
from __future__ import annotations

import argparse
import csv
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_HARNESS = ROOT / "app/src/main/cpp/harness/build/pe_harness"
SUFFIXES = {".png", ".jpg", ".jpeg"}

DECODE_RE = re.compile(r"^DECODE ok=(\d+) format=(\w+) (\d+)x(\d+) ms=([\d.]+)")
PIXEL_RE = re.compile(
    r"^PIXEL ok=(\d+) ms=[\d.]+ noise=([\d.]+) edges=([\d.]+) "
    r"sharpness=([\d.-]+) blockiness=([\d.-]+)"
)
CLEAN_RE = re.compile(r"^DETECT_CLEAN status=(\w+) z=([\d.-]+) match=([\d.]+) blocks=(\d+)")
EMBED_RE = re.compile(r"^EMBED ms=([\d.]+) blocks=(\d+) marked=(\d+)")
MARKED_RE = re.compile(
    r"^DETECT_MARKED status=(\w+) z=([\d.-]+) match=([\d.]+) ber=([\d.]+) conf=([\d.]+)"
)
WRONG_RE = re.compile(r"^DETECT_WRONG_KEY status=(\w+) z=([\d.-]+)")
QUALITY_RE = re.compile(r"^QUALITY_EMBED mse=([\d.]+) psnr=([\d.]+) ssim=([\d.]+) maxdiff=(\d+)")
RESTORE_RE = re.compile(r"^DETECT_AFTER_RESTORE status=(\w+) z=([\d.-]+)")
JPEG_RE = re.compile(r"^DETECT_AFTER_JPEG95 status=(\w+) z=([\d.-]+)")
INSPECT_RE = re.compile(r"^INSPECT (.*)$")

MARKED_MIN_BLOCKS = 100
MIN_EMBED_PSNR = 40.0


def f(value: str) -> float:
    return float(value)


def parse(name: str, text: str) -> dict:
    row: dict = {"name": name, "structural": None, "c2pa": None, "issues": []}
    for line in text.splitlines():
        if m := DECODE_RE.match(line):
            row.update(decoded=int(m[1]), format=m[2], width=int(m[3]), height=int(m[4]), decode_ms=f(m[5]))
        elif m := INSPECT_RE.match(line):
            try:
                meta = json.loads(m[1])
                row["structural"] = meta.get("structurallyValid")
                row["c2pa"] = meta.get("metadataPresence", {}).get("c2pa")
            except json.JSONDecodeError:
                row["issues"].append("inspect-json")
        elif m := PIXEL_RE.match(line):
            row.update(noise=f(m[2]), edges=f(m[3]), sharpness=f(m[4]), blockiness=f(m[5]))
        elif m := CLEAN_RE.match(line):
            row.update(clean=m[1], clean_z=f(m[2]), clean_match=f(m[3]), clean_blocks=int(m[4]))
        elif m := EMBED_RE.match(line):
            row.update(embed_ms=f(m[1]), blocks=int(m[2]), marked=int(m[3]))
        elif m := MARKED_RE.match(line):
            row.update(marked_status=m[1], marked_z=f(m[2]), match=f(m[3]), ber=f(m[4]), confidence=f(m[5]))
        elif m := WRONG_RE.match(line):
            row.update(wrong_key=m[1], wrong_z=f(m[2]))
        elif m := QUALITY_RE.match(line):
            row.update(mse=f(m[1]), psnr=f(m[2]), ssim=f(m[3]), maxdiff=int(m[4]))
        elif m := RESTORE_RE.match(line):
            row.update(after_restore=m[1], restore_z=f(m[2]))
        elif m := JPEG_RE.match(line):
            row.update(after_jpeg95=m[1], jpeg95_z=f(m[2]))

    if row.get("decoded") != 1:
        row["issues"].append("decode")
        return row
    if row.get("structural") is False:
        row["issues"].append("structure")
    if row.get("clean") != "NotDetected":
        row["issues"].append(f"clean:{row.get('clean')} z={row.get('clean_z')}")
    if row.get("wrong_key") != "NotDetected":
        row["issues"].append(f"wrong-key:{row.get('wrong_key')}")
    marked = row.get("marked", 0)
    if marked >= MARKED_MIN_BLOCKS:
        if row.get("marked_status") != "Detected":
            row["issues"].append(f"marked:{row.get('marked_status')} z={row.get('marked_z')}")
        if row.get("psnr", 0.0) <= MIN_EMBED_PSNR:
            row["issues"].append(f"psnr={row.get('psnr')}")
        if row.get("after_jpeg95") != "Detected":
            row["issues"].append(f"jpeg95:{row.get('after_jpeg95')}")
    return row


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("image_dir", type=Path)
    ap.add_argument("--harness", type=Path, default=DEFAULT_HARNESS)
    ap.add_argument("--json-out", type=Path)
    ap.add_argument("--csv-out", type=Path)
    ap.add_argument("--timeout", type=float, default=180.0)
    args = ap.parse_args()

    if not args.harness.is_file():
        print(f"harness not found: {args.harness}", file=sys.stderr)
        return 2
    images = sorted(p for p in args.image_dir.iterdir() if p.suffix.lower() in SUFFIXES)
    if not images:
        print(f"no images in {args.image_dir}", file=sys.stderr)
        return 2

    rows = []
    for path in images:
        proc = subprocess.run(
            [str(args.harness), str(path)],
            capture_output=True,
            text=True,
            timeout=args.timeout,
        )
        row = parse(path.stem, proc.stdout + "\n" + proc.stderr)
        if proc.returncode != 0:
            row["issues"].append(f"exit={proc.returncode}")
        rows.append(row)
        status = "FAIL " + ", ".join(row["issues"]) if row["issues"] else "PASS"
        print(f"[{len(rows):02d}/{len(images)}] {path.name:24} {status}")

    print()
    header = (
        f"{'image':22} {'size':11} {'clean z':>8} {'marked z':>9} {'psnr':>6} "
        f"{'restore':>10} {'rest z':>7} {'jpeg95':>8}"
    )
    print(header)
    print("-" * len(header))
    for r in rows:
        size = f"{r.get('width')}x{r.get('height')}" if r.get("decoded") else "-"
        print(
            f"{r['name']:22} {size:11} {r.get('clean_z', float('nan')):8.2f} "
            f"{r.get('marked_z', float('nan')):9.2f} {r.get('psnr', float('nan')):6.2f} "
            f"{r.get('after_restore', '-'):>10} {r.get('restore_z', float('nan')):7.2f} "
            f"{r.get('after_jpeg95', '-'):>8}"
        )

    failed = [r for r in rows if r["issues"]]
    print()
    print(f"STRESS TOTAL {len(rows)} PASS {len(rows) - len(failed)} FAIL {len(failed)}")
    if failed:
        for r in failed:
            print(f"  FAIL {r['name']}: {', '.join(r['issues'])}")
    restore_degraded = [
        r for r in rows if r.get("after_restore") == "NotDetected" and r.get("marked", 0) >= MARKED_MIN_BLOCKS
    ]
    print(f"Restoration degraded the controlled mark on {len(restore_degraded)} image(s) (expected behaviour).")

    if args.json_out:
        args.json_out.write_text(json.dumps(rows, indent=2) + "\n")
    if args.csv_out:
        fields = [
            "name", "format", "width", "height", "noise", "edges", "sharpness", "blockiness",
            "clean", "clean_z", "clean_blocks", "blocks", "marked", "marked_status", "marked_z",
            "match", "ber", "confidence", "wrong_key", "wrong_z", "mse", "psnr", "ssim", "maxdiff",
            "after_restore", "restore_z", "after_jpeg95", "jpeg95_z", "c2pa", "structural",
        ]
        with args.csv_out.open("w", newline="") as fh:
            writer = csv.DictWriter(fh, fieldnames=fields, extrasaction="ignore")
            writer.writeheader()
            for r in rows:
                writer.writerow({k: r.get(k) for k in fields})
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
