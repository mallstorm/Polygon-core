#!/usr/bin/env python3
"""Assert the release dropped only unused Bouncy Castle PQC tables, not PDF assets."""
from pathlib import Path
import sys
from zipfile import ZipFile

PACKAGES = ("org/bouncycastle/pqc/crypto/picnic/", "org/bouncycastle/pqc/crypto/sike/")
TABLES = {"lowmc.properties", "p434.properties", "p503.properties", "p610.properties", "p751.properties"}
apk = Path(sys.argv[1])
with ZipFile(apk) as bundle:
    infos = bundle.infolist()
    unwanted = [x.filename for x in infos if x.filename.startswith(PACKAGES) and Path(x.filename).name in TABLES]
    dexes = [x for x in infos if x.filename.startswith("classes") and x.filename.endswith(".dex")]
    if not dexes:
        sys.exit("APK has no DEX to verify")
    if unwanted:
        sys.exit(f"Unexpected Picnic/SIKE tables: {unwanted}")
    for entry in dexes:
        dex = bundle.read(entry)
        if any(marker.encode() in dex for marker in (*PACKAGES, *TABLES)):
            sys.exit(f"{entry.filename} still references a stripped PQC algorithm or table")
    assets = [x for x in infos if x.filename.startswith("assets/com/tom_roush/")]
    if not assets or not any("/cmap/" in x.filename.lower() for x in assets):
        sys.exit("PDFBox CMaps or other text resources missing")
    print(f"APK bytes={apk.stat().st_size}; PDFBox assets={sum(x.compress_size for x in assets)} bytes")
