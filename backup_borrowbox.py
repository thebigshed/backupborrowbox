#!/usr/bin/env python3
"""
Pull BorrowBox audiobooks from Android via ADB and join each book into a single MP3.
Requires the phone connected via USB with USB debugging enabled.
Output goes to ~/Downloads.
"""

import struct
import subprocess
import sys
import tempfile
from pathlib import Path

ADB = "/home/david/Old Hard Disk/Android/Sdk/platform-tools/adb"
BORROWBOX_REMOTE = "/sdcard/Android/data/com.bolindadigital.BorrowBoxLibrary/files"
OUT_DIR = Path.home() / "Downloads"


# ---------------------------------------------------------------------------
# ADB helpers
# ---------------------------------------------------------------------------

def adb(*args, check=False):
    return subprocess.run([ADB, *args], capture_output=True, check=check)

def adb_ls(path):
    r = adb("shell", f"ls -1 '{path}' 2>/dev/null")
    return [l.strip() for l in r.stdout.decode(errors="replace").splitlines() if l.strip()]

def adb_pull(remote, local, check=True):
    r = adb("pull", remote, str(local))
    if check and r.returncode != 0:
        out = r.stdout.decode(errors="replace").strip()
        err = r.stderr.decode(errors="replace").strip()
        raise RuntimeError(f"adb pull failed (rc={r.returncode}): {out or err}")


# ---------------------------------------------------------------------------
# ID3 parsing
# ---------------------------------------------------------------------------

def _sync_safe_int(data: bytes, offset: int) -> int:
    return ((data[offset] & 0x7F) << 21 | (data[offset+1] & 0x7F) << 14 |
            (data[offset+2] & 0x7F) << 7  | (data[offset+3] & 0x7F))

def _sync_safe_bytes(n: int) -> bytes:
    return bytes([(n >> 21) & 0x7F, (n >> 14) & 0x7F, (n >> 7) & 0x7F, n & 0x7F])

def id3v2_size(data: bytes) -> int:
    """Return total byte length of the ID3v2 header (0 if absent)."""
    if len(data) < 10 or data[:3] != b"ID3":
        return 0
    return _sync_safe_int(data, 6) + 10

def has_id3v1(data: bytes) -> bool:
    return len(data) >= 128 and data[-128:-125] == b"TAG"

def read_tags(data: bytes) -> dict:
    """Return dict with keys TIT2, TALB, TPE1 (strings)."""
    tag_size = id3v2_size(data)
    if tag_size <= 10:
        return {}
    version = data[3]
    tags = {}
    offset = 10
    while offset + 10 <= tag_size:
        fid = data[offset:offset+4].decode("latin1")
        if version == 4:
            fsize = _sync_safe_int(data, offset + 4)
        else:
            fsize = struct.unpack(">I", data[offset+4:offset+8])[0]
        if not fid.strip("\x00") or fsize <= 0 or offset + 10 + fsize > tag_size:
            break
        if fid in ("TIT2", "TALB", "TPE1"):
            payload = data[offset+10 : offset+10+fsize]
            if payload:
                enc = payload[0]
                raw = payload[1:]
                try:
                    if enc == 0:
                        text = raw.decode("latin1")
                    elif enc == 1:
                        text = raw.decode("utf-16")
                    elif enc == 2:
                        text = raw.decode("utf-16-be")
                    else:
                        text = raw.decode("utf-8")
                    tags[fid] = text.strip("\x00﻿").strip()
                except Exception:
                    pass
        offset += 10 + fsize
    return tags


# ---------------------------------------------------------------------------
# ID3v2 tag writer
# ---------------------------------------------------------------------------

def _text_frame(fid: str, text: str) -> bytes:
    payload = b"\x03" + text.encode("utf-8")
    return fid.encode("latin1") + _sync_safe_bytes(len(payload)) + b"\x00\x00" + payload

def make_id3v2_tag(title: str, artist: str) -> bytes:
    frames = _text_frame("TIT2", title) + _text_frame("TALB", title)
    if artist:
        frames += _text_frame("TPE1", artist)
    return b"ID3\x04\x00\x00" + _sync_safe_bytes(len(frames)) + frames


# ---------------------------------------------------------------------------
# Main logic
# ---------------------------------------------------------------------------

def safe_filename(s: str) -> str:
    result = "".join(c if c not in r'/\:*?"<>|' else "-" for c in s).strip()
    return result or "BorrowBox audiobook"

def find_book_dirs():
    books = []
    for account in adb_ls(BORROWBOX_REMOTE):
        audiobooks_path = f"{BORROWBOX_REMOTE}/{account}/audiobooks"
        for book in adb_ls(audiobooks_path):
            books.append((book, f"{audiobooks_path}/{book}"))
    return books

def backup_book(book_name: str, remote_dir: str, out_dir: Path, tmpdir: Path):
    parts = sorted(
        [f for f in adb_ls(remote_dir) if f.lower().endswith(".mp3package")],
        key=lambda f: int(f.rsplit(".", 1)[0]) if f.rsplit(".", 1)[0].isdigit() else 999999,
    )
    if not parts:
        print(f"  Skipped {book_name}: no .mp3package files found")
        return

    # Pull first file to read title from tags
    first_local = tmpdir / parts[0]
    adb_pull(f"{remote_dir}/{parts[0]}", first_local)
    first_data = first_local.read_bytes()

    tags = read_tags(first_data)
    title = (
        tags.get("TALB")
        or tags.get("TIT2", "").removeprefix("001 - ")
        or f"BorrowBox-{book_name}"
    )
    artist = tags.get("TPE1", "")

    out_path = out_dir / f"{safe_filename(title)}.mp3"
    if out_path.exists() and out_path.stat().st_size > 0:
        print(f"  Skipped \"{title}\": already exists")
        return

    print(f"  Joining \"{title}\" ({len(parts)} part(s))...")

    tmp_out = out_dir / f"{safe_filename(title)}.mp3.tmp"
    try:
        with tmp_out.open("wb") as out_f:
            out_f.write(make_id3v2_tag(title, artist))
            for i, fname in enumerate(parts):
                if i == 0:
                    data = first_data
                else:
                    local = tmpdir / fname
                    adb_pull(f"{remote_dir}/{fname}", local)
                    data = local.read_bytes()
                start = id3v2_size(data)
                end = len(data) - 128 if has_id3v1(data) else len(data)
                out_f.write(data[start:end])
        tmp_out.rename(out_path)
        print(f"  Saved: {out_path}")
    except Exception as e:
        tmp_out.unlink(missing_ok=True)
        print(f"  FAILED \"{title}\": {e}")


def main():
    OUT_DIR.mkdir(exist_ok=True)

    print("Checking ADB connection...")
    r = adb("devices")
    devices = [l for l in r.stdout.decode().splitlines()[1:] if "device" in l and "offline" not in l]
    if not devices:
        print("No device found. Connect your phone via USB with USB debugging enabled.")
        sys.exit(1)
    print(f"Device: {devices[0].split()[0]}\n")

    print("Finding BorrowBox audiobooks...")
    books = find_book_dirs()
    if not books:
        print(f"No audiobooks found under {BORROWBOX_REMOTE}")
        print("Make sure you have downloaded at least one audiobook in the BorrowBox app.")
        sys.exit(1)
    print(f"Found {len(books)} book(s).\n")

    with tempfile.TemporaryDirectory() as tmpdir:
        for book_name, remote_dir in books:
            backup_book(book_name, remote_dir, OUT_DIR, Path(tmpdir))

    print("\nDone. Files saved to", OUT_DIR)


if __name__ == "__main__":
    main()
