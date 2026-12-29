"""Packs the presets and textures of the visuals into desktop/resources/windows-x64/visuals.

    python -I tools/projectm/presets.py <folder> [<folder for single files>]

<folder> holds three repositories of github.com/projectM-visualizer, unpacked: presets-milkdrop-original,
presets-cream-of-the-crop and presets-milkdrop-texture-pack. leave-out.txt next to this script names the
presets that don't work. With a second folder every preset is also written there, to try them one by one.
"""
import glob, hashlib, os, re, shutil, sys, zipfile

here = os.path.dirname(os.path.abspath(__file__))
source, single = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None
target = os.path.join(here, '../../desktop/resources/windows-x64/visuals')
CODE = re.compile(rb'^((?:per_frame_init_|per_frame_|per_pixel_|wave_\d+_(?:init|per_frame|per_point)|shape_\d+_(?:init|per_frame)))(\d+)=(.*)$')
WORD = rb'[A-Za-z0-9_.]'
GROUP = 32  # Presets.kt knows it too.


def repaired(data):
    """MilkDrop reads the lines of a formula as one, so some break off in the middle of a name. projectM wants names whole."""
    lines, last, block = data.replace(b'\r\n', b'\n').replace(b'\r', b'\n').split(b'\n'), None, None
    for i, line in enumerate(lines):
        m = CODE.match(line)
        if not m:
            last = None
            continue
        text = m[3].split(b'//')[0]
        if m[1] != block:
            last, block = None, m[1]
        if last is not None and text:
            before = lines[last]
            if re.search(WORD + rb'$', before) and re.match(WORD, text) and b'=' in before and not before.endswith(b'='):
                head = re.match(WORD + rb'+', text)[0]
                lines[last] = before + head
                lines[i] = m[1] + m[2] + b'=' + text[len(head):]
                text = text[len(head):]
        if text:
            last = i
            lines[i] = m[1] + m[2] + b'=' + text
    return b'\n'.join(lines)


def folder(name):
    return sorted(glob.glob(glob.escape(source) + f'/{name}*'))[0].replace('\\', '/')


def long(path):
    """Some paths are longer than Windows likes."""
    return '\\\\?\\' + os.path.abspath(path) if os.name == 'nt' else path


leave_out = set()
if os.path.exists(here + '/leave-out.txt'):
    with open(here + '/leave-out.txt', encoding='utf-8') as f:
        leave_out = {line.strip() for line in f if line.strip() and not line.startswith('#')}

found, seen, left = {}, set(), 0
for repository, inside in (('presets-milkdrop-original', 'Winamp'), ('presets-cream-of-the-crop', 'More')):
    root = long(folder(repository))
    for path, _, files in os.walk(root):
        for file in files:
            if not file.lower().endswith('.milk'):
                continue
            kind = os.path.relpath(path, root).replace('\\', '/').split('/')[0]
            # Those marked ! only fade to black, for shows.
            if kind.startswith('!'):
                continue
            name = f'{inside}/{file[:-5]}.milk' if inside == 'Winamp' else f'{inside}/{kind}/{file[:-5]}.milk'
            if name in leave_out:
                left += 1
                continue
            with open(os.path.join(path, file), 'rb') as f:
                data = repaired(f.read())
            key = hashlib.sha1(data).digest()
            if key in seen or name in found:
                continue
            seen.add(key)
            found[name] = data

os.makedirs(target + '/textures', exist_ok=True)
# In groups, with those of one author together: they have much in common, which makes the archive a third as large.
order = sorted(found, key=lambda name: (name.split('/')[-1].lower(), name))
with zipfile.ZipFile(target + '/presets.zip', 'w', compresslevel=9) as z:
    z.writestr(zipfile.ZipInfo('names'), '\n'.join(order), zipfile.ZIP_DEFLATED)
    for i in range(0, len(order), GROUP):
        z.writestr(zipfile.ZipInfo(str(i // GROUP)), b'\0'.join(found[name].replace(b'\0', b'') for name in order[i:i + GROUP]), zipfile.ZIP_DEFLATED)
textures = 0
for file in glob.glob(glob.escape(folder('presets-milkdrop-texture-pack')) + '/textures/*'):
    shutil.copy(file, target + '/textures')
    textures += 1
if single:
    os.makedirs(single, exist_ok=True)
    with open(single + '/names.txt', 'w', encoding='utf-8') as names:
        for i, name in enumerate(sorted(found)):
            with open(f'{single}/{i:05}.milk', 'wb') as f:
                f.write(found[name])
            names.write(name + '\n')
print(f'{len(found)} presets, {left} left out, {textures} textures, {os.path.getsize(target + "/presets.zip") >> 20} MB')
