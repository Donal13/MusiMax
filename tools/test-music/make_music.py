"""Makes a small music collection for trying MusiMax: made-up artists, real tags, covers, lyrics,
a cue sheet, and a few awkward files.

    python make_music.py <path to ffmpeg> <output folder>
"""
import os
import random
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

FFMPEG, OUT = sys.argv[1], Path(sys.argv[2])

# artist, album, year, genre, file type, cover colours, songs
ALBUMS = [
    ("The Paper Lanterns", "Harbour Lights", 2019, "Indie Rock", "flac", ("0xE8763A", "0x5B1A4B"),
     ["Low Tide", "Harbour Lights", "Salt & Static", "Lighthouse Keeper", "Northern Line"]),
    ("Mira Solane", "Velvet Hours", 2022, "Soul; R&B", "mp3", ("0x7A1F3D", "0xF2A65A"),
     ["Velvet Hours", "Slow Burner", "Say It Plain", "Midnight Kitchen", "Gold Leaf"]),
    ("Kōji Arden", "Glass Gardens", 2015, "Ambient", "opus", ("0x0F4C5C", "0x9AD1D4"),
     ["Moss", "Glass Gardens", "First Rain", "Paper Cranes"]),
    ("Voltage Parade", "Neon Arcade", 2021, "Electronic", "m4a", ("0x3A0CA3", "0xF72585"),
     ["Insert Coin", "Neon Arcade", "High Score", "Continue?", "Game Over"]),
    ("Björn & the Fjords", "Långt Hemifrån", 2008, "Folk", "ogg", ("0x2D6A4F", "0xD8F3DC"),
     ["Långt Hemifrån", "Snöfall", "Älven"]),
    ("Old Copper Trio", "Live at the Foundry", 1998, "Jazz", "wv", ("0x3E2723", "0xD7A86E"),
     ["Blue Rivet", "Anvil Waltz", "Smelter's Blues"]),
]
CODEC = {
    "flac": ["-c:a", "flac"], "mp3": ["-c:a", "libmp3lame", "-q:a", "4", "-id3v2_version", "3"],
    "opus": ["-c:a", "libopus", "-b:a", "96k"], "m4a": ["-c:a", "aac", "-b:a", "160k"],
    "ogg": ["-c:a", "libvorbis", "-q:a", "4"], "wv": ["-c:a", "wavpack"], "wma": ["-c:a", "wmav2", "-b:a", "128k"],
}


def run(*args):
    subprocess.run([FFMPEG, "-hide_banner", "-loglevel", "error", "-y", *map(str, args)], check=True)


def tune(seed, seconds):
    """A soft chord progression, different for each seed."""
    r = random.Random(seed)
    root = 110 * 2 ** (r.randrange(12) / 12)
    chords = r.choice([[0, 9, 5, 7], [0, 7, 9, 5], [9, 5, 0, 7], [0, 5, 9, 7]])
    beat = r.choice([1.6, 2.0, 2.4])
    step = f"mod(floor(t/{beat}),4)"
    pick = lambda add: "+".join(f"eq({step},{i})*{root * 2 ** ((c + add) / 12):.3f}" for i, c in enumerate(chords))
    voice = lambda add, amp: f"{amp}*sin(2*PI*mod(t,{beat})*({pick(add)}))"
    env = f"min(1,20*mod(t,{beat}))*exp(-0.7*mod(t,{beat}))"
    left = f"({voice(0, .30)}+{voice(7, .16)}+{voice(12, .10)})*{env}"
    right = f"({voice(0, .30)}+{voice(4, .16)}+{voice(19, .08)})*{env}"
    return ["-f", "lavfi", "-i", f"aevalsrc='{left}|{right}':s=44100:d={seconds}"]


def cover(path, colours, seed):
    a, b = colours
    run("-f", "lavfi", "-i", f"gradients=s=800x800:c0={a}:c1={b}:n=2:seed={seed}:type={'radial' if seed % 2 else 'linear'}", "-frames:v", 1, path)


def song(path, seed, seconds, tags, art=None, codec=None):
    args = tune(seed, seconds)
    kind = path.suffix[1:]
    if art and kind in ("flac", "mp3", "m4a"):
        args += ["-i", art, "-map", "0:a", "-map", "1:v", "-c:v", "copy", "-disposition:v", "attached_pic"]
    for k, v in tags.items():
        args += ["-metadata", f"{k}={v}"]
    run(*args, *(codec or CODEC[kind]), path)


def main():
    jobs, covers = [], []
    for n, (artist, album, year, genre, kind, colours, songs) in enumerate(ALBUMS):
        folder = OUT / artist / album
        folder.mkdir(parents=True, exist_ok=True)
        art = folder / "cover.jpg"
        covers.append((art, colours, n))
        for i, title in enumerate(songs, 1):
            seconds = 24 + (n * 7 + i * 5) % 30
            tags = dict(title=title, artist=artist, album=album, album_artist=artist, date=year, genre=genre, track=f"{i}/{len(songs)}",
                        REPLAYGAIN_TRACK_GAIN=f"{-3 - i % 3}.20 dB", REPLAYGAIN_TRACK_PEAK="0.56", REPLAYGAIN_ALBUM_GAIN="-4.10 dB")
            jobs.append((folder / f"{i:02} {title.replace('?', '')}.{kind}", n * 100 + i, seconds, tags, art))
    lrc = OUT / "The Paper Lanterns/Harbour Lights/02 Harbour Lights.lrc"
    lines = ["Boats are coming home tonight", "Every window holds a light", "I can hear the water say", "All the storms have blown away",
             "", "Harbour lights, harbour lights", "Lead me through the longest nights", "Harbour lights, harbour lights", "Everything will be all right"]
    lrc.write_text("[ti:Harbour Lights]\n" + "\n".join(f"[00:{2 + 3 * i:02}.00]{t}" for i, t in enumerate(lines)), encoding="utf-8")

    # One recording of a whole album, with a cue sheet.
    folder = OUT / "Rips" / "Tidal Suite"
    folder.mkdir(parents=True, exist_ok=True)
    covers.append((folder / "folder.jpg", ("0x14213D", "0xFCA311"), 11))
    jobs.append((folder / "Tidal Suite.flac", 900, 90, {}, None))
    parts = [("Ebb", "00:00:00"), ("Slack Water", "00:28:40"), ("Flood", "00:55:10")]
    (folder / "Tidal Suite.cue").write_text(
        'REM GENRE Classical\nREM DATE 2004\nPERFORMER "Ines Marlowe"\nTITLE "Tidal Suite"\nFILE "Tidal Suite.wav" WAVE\n' +
        "".join(f'  TRACK {i:02} AUDIO\n    TITLE "{t}"\n    INDEX 01 {at}\n' for i, (t, at) in enumerate(parts, 1)), encoding="utf-8")

    # Awkward files: a compilation in two disc folders, no tags at all, an unusual format, and rubbish.
    for disc, (artist, title) in enumerate([("Mira Solane", "City Rain"), ("Voltage Parade", "Overdrive")], 1):
        folder = OUT / "Compilations/Summer Mix" / f"CD {disc}"
        folder.mkdir(parents=True, exist_ok=True)
        jobs.append((folder / f"01 {title}.mp3", 700 + disc, 25, dict(title=title, artist=artist, album="Summer Mix", compilation=1, track=1, disc=disc), None))
    loose = OUT / "Loose"
    loose.mkdir(exist_ok=True)
    jobs.append((loose / "Dana Reyes - Porch Song.mp3", 801, 26, {}, None))
    jobs.append((loose / "Old Recording.wma", 802, 22, dict(title="Old Recording", artist="Unknown Artist"), None))
    (loose / "broken.mp3").write_bytes(os.urandom(5000))

    with ThreadPoolExecutor(max_workers=8) as pool:
        list(pool.map(lambda c: cover(*c), covers))
        list(pool.map(lambda j: song(*j), jobs))
    print(f"{len(jobs)} audio files in {OUT}")


main()
