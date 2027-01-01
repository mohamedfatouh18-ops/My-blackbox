import zipfile, struct, re, collections
from loguru import logger
logger.disable("androguard")
from androguard.core.apk import APK
from androguard.core.dex import DEX

A = '{http://schemas.android.com/apk/res/android}'
path = '/tmp/app.apk'
apk = APK(path)
out = []


def p(*x):
    out.append(' '.join(str(i) for i in x))


p('== BASIC ==')
p('package', apk.get_package(), 'version', apk.get_androidversion_name())
p('minSdk', apk.get_min_sdk_version(), 'targetSdk', apk.get_target_sdk_version())

p('\n== PERMISSIONS ==')
for x in sorted(set(apk.get_permissions())):
    p(x)

m = apk.get_android_manifest_xml()
app = m.find('application')
p('\n== APPLICATION ATTRS ==')
for k, v in app.attrib.items():
    p(k.replace(A, ''), '=', v)

p('\n== QUERIES ==')
for q in m.findall('queries'):
    for c in q.iter():
        if c is not q:
            p(c.tag, {k.replace(A, ''): v for k, v in c.attrib.items()})

p('\n== COMPONENTS (grouped) ==')
keep = ('process', 'isolatedProcess', 'exported', 'foregroundServiceType', 'useAppZygote', 'externalService')
groups = collections.Counter()
for c in app:
    if c.tag not in ('activity', 'service', 'provider', 'receiver'):
        continue
    name = re.sub(r'\d+', 'N', c.get(A + 'name', ''))
    attrs = tuple(sorted((k.replace(A, ''), re.sub(r'\d+$', 'N', v))
                         for k, v in c.attrib.items() if k.replace(A, '') in keep))
    groups[(c.tag, name, attrs)] += 1
for (t, n, a), c in sorted(groups.items()):
    p(t, n, dict(a), 'x%d' % c)

p('\n== NATIVE LIBS (name, size, min LOAD align) ==')
z = zipfile.ZipFile(path)
for i in z.infolist():
    if not i.filename.endswith('.so'):
        continue
    d = z.read(i)
    align = '?'
    if d[:4] == b'\x7fELF' and d[4] == 2:
        off = struct.unpack_from('<Q', d, 32)[0]
        size, num = struct.unpack_from('<HH', d, 54)
        al = [struct.unpack_from('<Q', d, off + k * size + 48)[0] for k in range(num)
              if struct.unpack_from('<I', d, off + k * size)[0] == 1]
        align = min(al) if al else '?'
    p(i.filename, i.file_size, align)

p('\n== ASSETS ==')
for i in z.infolist():
    if i.filename.startswith('assets/'):
        p(i.filename, i.file_size)

classes, strings = [], set()
key = re.compile(r'PackageInstaller|isolated|WebView|setDataDirectorySuffix|com\.google\.android\.gms|'
                 r'com\.android\.vending|GmsCore|PlayIntegrity|AppZygote|createSession', re.I)
for d in apk.get_all_dex():
    dx = DEX(d)
    classes += [c.get_name()[1:-1] for c in dx.get_classes()]
    strings |= {s for s in dx.get_strings() if len(s) < 160 and key.search(s)}

engine = [c for c in classes if re.search(r'niunaijun|blackbox|vcore', c, re.I)]
p('\n== ENGINE CLASSES (%d of %d) ==' % (len(engine), len(classes)))
hot = re.compile(r'Package|Install|WebView|Gms|Google|Isolat|Service|ActivityManager|Provider|Account|Zygote|Process', re.I)
for c in sorted({c.split('$')[0] for c in engine if hot.search(c)}):
    p(c)

p('\n== RELEVANT STRINGS ==')
for s in sorted(s for s in strings if not s.startswith('Landroidx'))[:500]:
    p(repr(s))

open('report/report.txt', 'w').write('\n'.join(out))
