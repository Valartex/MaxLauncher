# Справочник ближайших городов для автономного поиска на часах.
# Исходные файлы GeoNames (CC BY 4.0): cities5000.zip, alternateNamesV2.zip.
import io
import pathlib
import struct
import sys
import zipfile

folder = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(folder / 'cities5000.zip') as archive:
    rows = {}
    for line in io.TextIOWrapper(archive.open('cities5000.txt'), encoding='utf-8'):
        parts = line.rstrip('\n').split('\t')
        if parts[7] in ('PPL', 'PPLC', 'PPLA', 'PPLA2', 'PPLA3', 'PPLA4', 'PPLA5'):
            rows[parts[0]] = (parts[1], parts[8], float(parts[4]), float(parts[5]))

names = {}
with zipfile.ZipFile(folder / 'alternateNamesV2.zip') as archive:
    for line in archive.open('alternateNamesV2.txt'):
        if b'\tru\t' not in line:
            continue
        item = line.decode('utf-8').rstrip('\n').split('\t')
        key = item[1]
        if item[2] != 'ru' or key not in rows or item[6] or item[7] or not item[3].strip():
            continue
        if key not in names or item[4] == '1':
            names[key] = item[3].strip()

target = pathlib.Path('src/main/assets/cities.bin')
target.parent.mkdir(parents=True, exist_ok=True)
with target.open('wb') as out:
    out.write(struct.pack('>I', len(rows)))
    for key, (name, country, lat, lon) in sorted(rows.items(), key=lambda item: item[1][2]):
        label = (names.get(key, name) + ' · ' + country).encode('utf-8')
        out.write(struct.pack('>hhB', round(lat*100), round(lon*100), len(label)))
        out.write(label)
print(len(rows), len(names), target.stat().st_size)
