#!/usr/bin/env python3
"""MobileStudio Python 번들 빌더.

메인 APK:  Python 엔진 최소 번들 (libpython + libpyexec + lib-dynload + ssl/sqlite)
           + stdlib/assets zip  → 순수 Python wheel은 런타임 pip 설치
과학 APK:  과학 wheel 확장 (numpy/scipy/...) + site-packages overlay zip

참조: MobileStudio-AndroidPython tools/build_app_bundle.py
"""
import json
import os
import re
import shutil
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = Path("/home/limsemin/AndroidPython")
WHEELS = Path("/tmp/ms-python-bundle/wheels")
OSS = Path("/tmp/ms-oss")
APP = ROOT / "app"

MAIN_JNI = APP / "src/main/jniLibs/arm64-v8a"
SCI_JNI = APP / "src/python/jniLibs/arm64-v8a"
BASE_ZIP = APP / "src/main/assets/mobilestudio-python.zip"
SCI_ZIP = APP / "src/pythonFull/assets/mobilestudio-science.zip"

NDK = Path("/home/limsemin/Android/Sdk/ndk/28.2.13676358")
TOOL = NDK / "toolchains/llvm/prebuilt/linux-x86_64/bin"
STRIP = TOOL / "llvm-strip"
NM = TOOL / "llvm-nm"
PATCHELF = Path.home() / ".local/bin/patchelf"

EXT_SUFFIX = ".cpython-313-aarch64-linux-android.so"
ABI3_SUFFIX = ".abi3.so"

LIB_LIBS = {
    "chaquopy_openblas": "libopenblas.so",
    "chaquopy_libgfortran": "libgfortran.so",
    "chaquopy_libcxx": "libc++_shared.so",
    "chaquopy_freetype": "libfreetype.so",
    "chaquopy_libjpeg": "libjpeg.so",
    "chaquopy_libpng": "libpng.so",
    "chaquopy_libyaml": "libyaml.so",
    "chaquopy_libxml2": "libxml2.so",
    "chaquopy_libxslt": "libxslt.so",
    "chaquopy_libffi": "libffi.so",
}

SKIP_STD_DIRS = {"lib-dynload", "site-packages", "__pycache__", "test",
                 "idlelib", "tkinter", "turtledemo"}
PURE_COPY_DIRS = ("pip", "setuptools", "wheel", "certifi", "packaging",
                  "_distutils_hack", "distutils")
PURE_COPY_FILES = ("distutils-precedence.pth",)

EXCLUDE_DATA_EXT = (".a", ".h", ".hpp", ".hh", ".c", ".cc", ".cpp", ".cxx",
                    ".cmake", ".pc", ".pyx", ".pxd", ".pxi", ".pyxbld",
                    ".license", ".txt.in")


def verkey(v):
    parts = re.findall(r"\d+", v)
    return [int(x) for x in parts] or [0]


def module_name(rel: Path):
    name = rel.name
    for suf in (EXT_SUFFIX, ABI3_SUFFIX, ".so"):
        if name.endswith(suf):
            stem = name[: -len(suf)]
            return ".".join(list(rel.parts[:-1]) + [stem])
    return None


def is_python_ext(path: Path) -> bool:
    out = subprocess.run([str(NM), "-D", "--defined-only", str(path)],
                         capture_output=True, text=True).stdout
    return "PyInit_" in out


def strip_file(p: Path):
    subprocess.run([str(STRIP), "--strip-debug", str(p)], check=True)


def is_data_file(n: str) -> bool:
    if n.endswith(".so"):
        return False
    if "dist-info/" in n:
        return True
    return not n.lower().endswith(EXCLUDE_DATA_EXT)


def pick_wheels():
    chosen = {}
    for w in sorted(WHEELS.glob("*.whl")):
        pkg = w.name.rsplit("-", 3)[0]
        cur = chosen.get(pkg)
        if cur is None or verkey(_wver(w.name)) > verkey(_wver(cur.name)):
            chosen[pkg] = w
    return chosen


def _wver(name: str) -> str:
    return name.split("-")[1]


def main():
    manifest = {}
    counter = 0

    for d in (MAIN_JNI, SCI_JNI):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True)
    staging = Path("/tmp/ms-bundle/python-root")
    if staging.exists():
        shutil.rmtree(staging)
    (staging / "lib/python3.13").mkdir(parents=True)
    sp_dst = staging / "lib/python3.13/site-packages"
    sp_dst.mkdir()
    sp_sci = Path("/tmp/ms-bundle/sp-sci")
    if sp_sci.exists():
        shutil.rmtree(sp_sci)
    sp_sci.mkdir(parents=True)

    def add_native(src: Path, mod: str, jni: Path):
        nonlocal counter
        counter += 1
        libname = f"libms{counter:04d}_{mod.replace('.', '_')}.so"
        shutil.copy2(src, jni / libname)
        strip_file(jni / libname)
        manifest[mod] = libname

    def add_lib(src: Path, libname: str, jni: Path):
        dest = jni / libname
        shutil.copy2(src, dest)
        strip_file(dest)

    # ---------- 메인 엔진 ----------
    add_lib(RUNTIME / "lib/libpython3.13.so", "libpython3.13.so", MAIN_JNI)
    add_lib(RUNTIME / "bin/python3.13", "libpyexec.so", MAIN_JNI)
    add_lib(OSS / "sslout/lib/libssl_python.so", "libssl_python.so", MAIN_JNI)
    add_lib(OSS / "sslout/lib/libcrypto_python.so", "libcrypto_python.so", MAIN_JNI)
    add_lib(OSS / "sqlite/sqlite-amalgamation-3540100/libsqlite3_python.so",
            "libsqlite3_python.so", MAIN_JNI)
    print("[main] engine libs ok")

    src_std = RUNTIME / "lib/python3.13"
    dst_std = staging / "lib/python3.13"
    for item in src_std.iterdir():
        if item.name in SKIP_STD_DIRS:
            continue
        if item.is_dir():
            shutil.copytree(item, dst_std / item.name,
                            ignore=shutil.ignore_patterns(
                                "__pycache__", "*.pyc", "*test*", "tests"))
        else:
            shutil.copy2(item, dst_std / item.name)

    for so in sorted((src_std / "lib-dynload").glob("*.so")):
        mod = so.name.split(".cpython-313-")[0]
        add_native(so, mod, MAIN_JNI)
    print(f"[main] lib-dynload: {len(list((src_std/'lib-dynload').glob('*.so')))} modules")

    for name in (*PURE_COPY_DIRS, *PURE_COPY_FILES):
        p = src_std / "site-packages" / name
        if not p.exists():
            continue
        if p.is_dir():
            shutil.copytree(p, sp_dst / name,
                            ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
        else:
            shutil.copy2(p, sp_dst / name)
    print("[main] pure site-packages core ok")

    # ---------- 과학 wheels ----------
    chosen = pick_wheels()
    print(f"[sci ] wheels: {len(chosen)}")
    cv2_conf_dir = None
    for pkg, wheel in sorted(chosen.items()):
        with zipfile.ZipFile(wheel) as zf:
            infos = [i for i in zf.infolist() if not i.is_dir()]
            for info in infos:
                n = info.filename
                if n.endswith(".pyc") or "__pycache__" in n:
                    continue
                if n.endswith(".so"):
                    tmp = Path("/tmp/ms-bundle/.tmp.so")
                    tmp.write_bytes(zf.read(n))
                    try:
                        if is_python_ext(tmp):
                            mod = module_name(Path(n))
                            last = mod.rsplit(".", 1)[-1] if mod else ""
                            if mod and last != "tests" and not last.endswith("_tests") \
                                    and ".tests." not in mod:
                                head = mod.split(".")[0]
                                if head == "cv2" and mod == "cv2.cv2":
                                    mod = "cv2"
                                add_native(tmp, mod, SCI_JNI)
                                if head == "cv2":
                                    cv2_conf_dir = Path(n).parent
                        else:
                            base = os.path.basename(n)
                            dest = SCI_JNI / base
                            if not dest.exists():
                                shutil.copy2(tmp, dest)
                                strip_file(dest)
                    finally:
                        tmp.unlink(missing_ok=True)
                elif is_data_file(n):
                    target = sp_sci / n
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_bytes(zf.read(n))

    # chaquopy 런타임 라이브러리 (NEEDED 해석용)
    for prefix, libname in LIB_LIBS.items():
        matches = sorted(WHEELS.glob(f"{prefix}-*.whl"))
        if not matches:
            print(f"[warn] {prefix} wheel missing")
            continue
        with zipfile.ZipFile(matches[-1]) as zf:
            so_files = [i for i in zf.namelist() if ".so" in os.path.basename(i)]
            tmp = Path("/tmp/ms-bundle/.tmp_lib.so")
            tmp.write_bytes(zf.read(so_files[0]))
        add_lib(tmp, libname, SCI_JNI)
        tmp.unlink(missing_ok=True)

    omp = list((NDK / "toolchains/llvm/prebuilt/linux-x86_64/lib/clang").glob(
        "*/lib/linux/aarch64/libomp.so"))
    if omp:
        add_lib(omp[0], "libomp.so", SCI_JNI)

    # libgfortran soname 정규화
    gf = SCI_JNI / "libgfortran.so"
    if gf.exists() and PATCHELF.exists():
        subprocess.run([str(PATCHELF), "--set-soname", "libgfortran.so", str(gf)], check=True)
        for so in SCI_JNI.glob("*.so"):
            if so == gf:
                continue
            out = subprocess.run([str(PATCHELF), "--print-needed", str(so)],
                                 capture_output=True, text=True).stdout
            if "libgfortran.so.3" in out:
                subprocess.run([str(PATCHELF), "--replace-needed",
                                "libgfortran.so.3", "libgfortran.so", str(so)], check=True)

    # cv2 로더 우회 (config-3.13.py)
    if cv2_conf_dir is not None:
        conf = sp_sci / "cv2" / "config-3.13.py"
        if conf.exists():
            cv2_lib = manifest.get("cv2", "")
            gen = (
                "import os\nimport tempfile\n"
                "_ms_lib = (os.environ.get('MS_NATIVE_LIB_DIR')\n"
                "           or os.environ.get('MOBILESTUDIO_NATIVE_LIB_DIR', ''))\n"
                f"_ms_target = os.path.join(_ms_lib, {cv2_lib!r})\n"
                "_ms_dir = os.path.join(os.environ.get('TMPDIR', tempfile.gettempdir()), 'ms-cv2-link')\n"
                "_ms_link = os.path.join(_ms_dir, 'cv2.cpython-313-aarch64-linux-android.so')\n"
                "try:\n"
                "    os.makedirs(_ms_dir, exist_ok=True)\n"
                "    if _ms_lib and (not os.path.exists(_ms_link)\n"
                "                    or os.readlink(_ms_link) != _ms_target):\n"
                "        if os.path.lexists(_ms_link):\n"
                "            os.remove(_ms_link)\n"
                "        os.symlink(_ms_target, _ms_link)\n"
                "except OSError:\n"
                "    pass\n"
                "PYTHON_EXTENSIONS_PATHS = [\n"
                "    _ms_dir if os.path.exists(_ms_link) else _ms_lib,\n"
                "    os.path.dirname(os.path.abspath(__file__)),\n"
                "] + PYTHON_EXTENSIONS_PATHS\n"
            )
            conf.write_text(gen)
            (sp_sci / "cv2" / "config.py").write_text("BINARIES_PATHS = []\n")

    # ---------- ms_ext_hook (전체 manifest) ----------
    manifest["__pyexec__"] = "libpyexec.so"
    hook = PY_EXT_HOOK.replace("__MANIFEST_JSON__", json.dumps(manifest, sort_keys=True))
    (sp_dst / "ms_ext_hook.py").write_text(hook)
    sitecust = (RUNTIME / "lib/python3.13/site-packages/sitecustomize.py")
    if sitecust.exists():
        shutil.copy2(sitecust, sp_dst / "sitecustomize.py")

    # ---------- pip.conf ----------
    (staging / "pip.conf").write_text(
        "[global]\n"
        "index-url = https://mobilestudio-androidide.github.io/MobileStudio-AndroidPython/simple/\n"
        "extra-index-url = https://pypi.org/simple\n"
        "only-binary = :all:\n"
        "disable-pip-version-check = true\n")

    # ---------- zip 2종 ----------
    def zip_dir(root: Path, out: Path, sub: str = ""):
        out.parent.mkdir(parents=True, exist_ok=True)
        if out.exists():
            out.unlink()
        base = root / sub if sub else root
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
            for p in sorted(base.rglob("*")):
                if p.is_file():
                    zf.write(p, p.relative_to(base))

    # base: 엔진 + 코어 site-packages (과학 파일 병합 전)
    zip_dir(staging, BASE_ZIP)
    # science: 전체 site-packages (코어 + 과학) 오버레이
    shutil.copytree(sp_sci, sp_dst, dirs_exist_ok=True)
    zip_dir(staging, SCI_ZIP, sub="lib/python3.13/site-packages")

    mb = lambda d: round(sum(f.stat().st_size for f in Path(d).rglob("*") if f.is_file()) / 1e6, 1)
    print(f"main jni : {mb(MAIN_JNI)} MB ({len(list(MAIN_JNI.glob('*.so')))} files)")
    print(f"sci  jni : {mb(SCI_JNI)} MB ({len(list(SCI_JNI.glob('*.so')))} files)")
    print(f"base zip : {round(BASE_ZIP.stat().st_size/1e6,1)} MB")
    print(f"sci  zip : {round(SCI_ZIP.stat().st_size/1e6,1)} MB")
    print(f"modules  : {len(manifest)}")


PY_EXT_HOOK = '''"""MobileStudio native-extension import hook (bundled builds).

targetSdk 29+ forbids mmap-PROT_EXEC of .so files under app-writable
storage, so every extension module ships inside the APK (jniLibs) and is
loaded from ``MS_NATIVE_LIB_DIR`` (set by PyBridge to
``applicationInfo.nativeLibraryDir``).  Manifest entries whose .so is not
present in this build are skipped, so one manifest serves all flavors.
"""
import importlib.machinery
import importlib.util
import os
import sys

_MANIFEST = __MANIFEST_JSON__
_LIB_DIR = os.environ.get("MS_NATIVE_LIB_DIR", "")
SELF_BOOTSTRAP = {"cv2"}


def _install() -> None:
    if not _LIB_DIR or not _MANIFEST:
        return

    class NativeExtFinder:
        def find_spec(self, fullname, path=None, target=None):
            if fullname in SELF_BOOTSTRAP:
                return None
            fname = _MANIFEST.get(fullname)
            if not fname:
                return None
            full = os.path.join(_LIB_DIR, fname)
            if not os.path.exists(full):
                return None
            loader = importlib.machinery.ExtensionFileLoader(fullname, full)
            return importlib.util.spec_from_loader(fullname, loader, origin=full)

    sys.meta_path.append(NativeExtFinder())


_install()
'''


if __name__ == "__main__":
    main()
