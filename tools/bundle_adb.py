#!/usr/bin/env python3
"""Assemble Termux `adb` and its runtime shared libraries into jniLibs.

Android only extracts files named lib*.so from lib/<abi>/, so the adb client is
shipped as libadb.so and every shared-library dependency is copied/renamed the
same way the QEMU bundler does it. The app then executes libadb.so with
LD_LIBRARY_PATH=nativeLibraryDir to pair with its own wireless debugging port.
"""
import os
import shutil
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bundle_qemu as bq  # reuse index/deb/ELF patching helpers

SYSTEM = {
    "libc.so", "libm.so", "libdl.so", "libstdc++.so", "liblog.so",
    "libandroid.so", "libz.so", "libEGL.so", "libGLESv2.so", "libGLESv3.so",
    "libOpenSLES.so", "libjnigraphics.so", "libvulkan.so", "libnativewindow.so",
    "libmediandk.so", "libaaudio.so", "libcamera2ndk.so", "libneuralnetworks.so",
}
PREFIX = os.path.join("data", "data", "com.termux", "files", "usr")


def stage_packages(work):
    pkgs = bq.load_index()
    names = bq.closure(pkgs, ["android-tools"])
    stage = os.path.join(work, "stage")
    shutil.rmtree(stage, ignore_errors=True)
    os.makedirs(stage, exist_ok=True)
    for name in names:
        deb = bq.fetch(pkgs, name)
        bq.unpack(deb, os.path.join(stage, name))
    return stage


def index_files(stage):
    libs, adb = {}, None
    for pkg in os.listdir(stage):
        base = os.path.join(stage, pkg, PREFIX)
        libdir = os.path.join(base, "lib")
        if os.path.isdir(libdir):
            for fn in os.listdir(libdir):
                p = os.path.join(libdir, fn)
                real = os.path.realpath(p)
                if os.path.isfile(real) and ".so" in fn:
                    libs.setdefault(fn, real)
        b = os.path.join(base, "bin", "adb")
        if os.path.isfile(b):
            adb = b
    return libs, adb


def needed_of(path):
    buf, found = bq.elf_dyn_strings(path)
    if buf is None:
        return []
    return [name for tag, _at, name in found if tag == bq.DT_NEEDED]


def main():
    dest = sys.argv[1]
    work = os.path.join(bq.HERE, "work_adb")
    os.makedirs(work, exist_ok=True)
    bq.WORK = work

    stage = stage_packages(work)
    libs, adb = index_files(stage)
    if not adb:
        raise SystemExit("adb binary not found in staged android-tools package")

    keep, missing, queue = {}, set(), list(needed_of(adb))
    while queue:
        soname = queue.pop()
        if soname in SYSTEM or soname in keep:
            continue
        src = libs.get(soname)
        if src is None:
            missing.add(soname)
            continue
        keep[soname] = src
        queue.extend(needed_of(src))

    print(f"adb runtime closure: {len(keep)} libs (system/unbundled: {sorted(missing)})")
    os.makedirs(dest, exist_ok=True)
    rename = {so: bq.android_name(so) for so in keep}
    rename.update({s: s for s in SYSTEM})

    for soname, src in sorted(keep.items()):
        out_name = rename[soname]
        out = os.path.join(dest, out_name)
        if os.path.exists(out):
            continue
        shutil.copyfile(src, out)
        os.chmod(out, 0o755)
        bq.patch_elf(out, rename)

    adb_out = os.path.join(dest, "libadb.so")
    shutil.copyfile(adb, adb_out)
    os.chmod(adb_out, 0o755)
    bq.patch_elf(adb_out, rename)

    # Verify every DT_NEEDED of adb resolves locally or to Android system libs.
    have = set(os.listdir(dest))
    bad = [n for n in needed_of(adb_out) if n not in have and n not in SYSTEM]
    print(f"adb installed as libadb.so; unresolved: {bad if bad else 'none'}")
    if bad:
        raise SystemExit(f"unresolved adb dependencies: {bad}")


if __name__ == "__main__":
    main()
