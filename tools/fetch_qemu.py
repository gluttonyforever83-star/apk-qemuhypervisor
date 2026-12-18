#!/usr/bin/env python3
"""Скачивает собранный под Android (bionic, arm64) QEMU из репозитория Termux и noVNC,
перепаковывает библиотеки в вид lib*.so для jniLibs и кладёт всё в проект.
Запускается из Gradle (задача fetchQemu) перед сборкой."""
import io, os, re, shutil, stat, subprocess, sys, tarfile, tempfile, time, urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT_LIB = os.path.join(ROOT, "app/src/main/jniLibs/arm64-v8a")
ASSETS = os.path.join(ROOT, "app/src/main/assets")
BASE = "https://packages.termux.dev/apt/termux-main"
PREFIX = "data/data/com.termux/files/usr/"
NOVNC = "https://github.com/novnc/noVNC/archive/refs/tags/v1.5.0.tar.gz"
PATCHELF = "https://github.com/NixOS/patchelf/releases/download/0.18.0/patchelf-0.18.0-x86_64.tar.gz"
WANT = [["qemu-system-x86-64-headless", "qemu-system-x86-64"], ["qemu-utils"], ["qemu-common"]]
SKIP_PKGS = {"python", "perl", "bash", "dash", "coreutils", "termux-tools", "termux-keyring", "termux-core",
             "termux-exec", "termux-licenses", "apt", "dpkg", "ca-certificates", "busybox", "gawk", "sed", "grep"}
SYSTEM = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libstdc++.so", "libEGL.so",
          "libGLESv2.so", "libGLESv3.so", "libOpenSLES.so", "libjnigraphics.so", "libvulkan.so", "libaaudio.so"}

def log(*a): print("[fetch_qemu]", *a, flush=True)

def get(url, tries=4):
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=120) as r: return r.read()
        except Exception as e:
            log("retry", url, e); time.sleep(2 * (i + 1))
    raise SystemExit("не удалось скачать " + url)

def parse_index():
    txt = get(BASE + "/dists/stable/main/binary-aarch64/Packages").decode("utf-8", "replace")
    pk = {}
    for st in txt.split("\n\n"):
        f = dict(re.findall(r"^([A-Za-z-]+): (.*)$", st, re.M))
        if "Package" in f and "Filename" in f: pk[f["Package"]] = f
    return pk

def deps_of(f):
    out = []
    for part in f.get("Depends", "").split(","):
        part = part.strip()
        if not part: continue
        out.append(re.sub(r"\s*\(.*\)", "", part.split("|")[0]).strip())
    return out

def closure(pk):
    roots = []
    for alts in WANT:
        n = next((a for a in alts if a in pk), None)
        if not n: raise SystemExit("нет пакета в Termux: " + "/".join(alts))
        roots.append(n)
    seen, stack = [], list(roots)
    while stack:
        n = stack.pop()
        if n in seen or n in SKIP_PKGS or n not in pk: continue
        seen.append(n); stack += deps_of(pk[n])
    return seen

def deb_data(blob):
    assert blob[:8] == b"!<arch>\n", "не ar-архив"
    pos = 8
    while pos + 60 <= len(blob):
        name = blob[pos:pos + 16].decode().strip(); size = int(blob[pos + 48:pos + 58])
        body = blob[pos + 60:pos + 60 + size]
        if name.startswith("data.tar"):
            if name.endswith(".zst"): raise SystemExit("deb со zstd не поддерживается")
            return body
        pos += 60 + size + (size % 2)
    raise SystemExit("нет data.tar в deb")

def outname(real):
    m = re.match(r"(.+?)\.so(?:\.(.*))?$", real)
    if not m: return real
    return m.group(1) + ("_" + m.group(2).replace(".", "_") if m.group(2) else "") + ".so"

def get_patchelf(tmp):
    p = shutil.which("patchelf")
    if p: return p
    data = get(PATCHELF)
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as t:
        m = next(x for x in t.getmembers() if x.name.endswith("bin/patchelf"))
        dst = os.path.join(tmp, "patchelf"); open(dst, "wb").write(t.extractfile(m).read())
    os.chmod(dst, 0o755); return dst

def fetch_novnc():
    dst = os.path.join(ASSETS, "novnc")
    if os.path.exists(os.path.join(dst, "vnc.html")): return
    log("noVNC"); data = get(NOVNC)
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as t:
        for m in t.getmembers():
            rel = m.name.split("/", 1)[1] if "/" in m.name else ""
            if not m.isfile() or not (rel == "vnc.html" or rel.split("/")[0] in ("app", "core", "vendor")): continue
            p = os.path.join(dst, rel); os.makedirs(os.path.dirname(p), exist_ok=True)
            open(p, "wb").write(t.extractfile(m).read())

def fetch_qemu():
    if os.path.exists(os.path.join(OUT_LIB, "libqemu_x86_64.so")) and os.path.exists(os.path.join(OUT_LIB, "libqemu_img.so")): return
    tmp = tempfile.mkdtemp(); pe = get_patchelf(tmp)
    pk = parse_index(); pkgs = closure(pk); log("пакеты:", " ".join(pkgs))
    files, alias, exes, share_syms = {}, {}, {}, []
    share_dir = os.path.join(ASSETS, "qemu-share"); libdir = os.path.join(tmp, "libs"); os.makedirs(libdir)
    for n in pkgs:
        log("скачиваю", n)
        data = deb_data(get(BASE + "/" + pk[n]["Filename"]))
        with tarfile.open(fileobj=io.BytesIO(data), mode="r:*") as t:
            for m in t.getmembers():
                nm = m.name[2:] if m.name.startswith("./") else m.name
                if not nm.startswith(PREFIX): continue
                rel = nm[len(PREFIX):]
                if rel.startswith("lib/") and "/" not in rel[4:] and ".so" in rel:
                    b = rel[4:]
                    if m.issym() or m.islnk(): alias[b] = os.path.basename(m.linkname)
                    elif m.isfile():
                        p = os.path.join(libdir, b); open(p, "wb").write(t.extractfile(m).read()); files[b] = p
                elif rel in ("bin/qemu-system-x86_64", "bin/qemu-img") and m.isfile():
                    p = os.path.join(tmp, os.path.basename(rel)); open(p, "wb").write(t.extractfile(m).read()); exes[rel[4:]] = p
                elif rel.startswith("share/qemu/") and len(rel) > 11:
                    p = os.path.join(share_dir, rel[11:])
                    if m.isfile():
                        os.makedirs(os.path.dirname(p), exist_ok=True); open(p, "wb").write(t.extractfile(m).read())
                    elif m.issym(): share_syms.append((p, m.linkname))
    for p, link in share_syms:  # символические ссылки в share -> копии
        src = os.path.normpath(os.path.join(os.path.dirname(p), link))
        if os.path.isfile(src) and not os.path.exists(p): shutil.copyfile(src, p)
    for need in ("qemu-system-x86_64", "qemu-img"):
        if need not in exes: raise SystemExit("в пакетах Termux не найден " + need)

    def real(n):
        while n not in files and n in alias: n = alias[n]
        return n if n in files else None
    def needed(path):
        r = subprocess.run([pe, "--print-needed", path], capture_output=True, text=True)
        return [x.strip() for x in r.stdout.splitlines() if x.strip()]
    bundle, mapping = {}, {}
    def visit(path):
        for n in needed(path):
            if n in SYSTEM: continue
            r = real(n)
            if not r: log("ВНИМАНИЕ: не найдена библиотека", n); continue
            o = outname(r); mapping[n] = o
            if o not in bundle: bundle[o] = files[r]; visit(files[r])
    for e in exes.values(): visit(e)

    os.makedirs(OUT_LIB, exist_ok=True)
    targets = {"libqemu_x86_64.so": (exes["qemu-system-x86_64"], False), "libqemu_img.so": (exes["qemu-img"], False)}
    for o, src in bundle.items(): targets[o] = (src, True)
    for o, (src, is_lib) in targets.items():
        dst = os.path.join(OUT_LIB, o); shutil.copyfile(src, dst); os.chmod(dst, 0o755)
        args = [pe, "--set-rpath", "$ORIGIN"]
        if is_lib: args += ["--set-soname", o]
        for n in needed(dst):
            if n in mapping: args += ["--replace-needed", n, mapping[n]]
        subprocess.run(args + [dst], check=True)
    log("готово:", len(targets), "файлов в", OUT_LIB)
    shutil.rmtree(tmp, ignore_errors=True)

if __name__ == "__main__":
    fetch_novnc(); fetch_qemu()
