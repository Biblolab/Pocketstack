# Pocketstack

Prototype Android companion for running a small Linux VM on an unrooted phone. The guest runs Alpine Linux with Docker/Compose plus Dockhand and a socket proxy, so Dockdroid can later connect to `http://127.0.0.1:3000`.

This is a prototype for hardware/runtime testing, not a finished product.

## What it does

- QEMU TCG aarch64 VM (`-accel tcg,thread=multi,tb-size=512`) bundled as native libraries in the APK.
- Alpine aarch64 guest with Docker, Docker Compose, Dockhand and `socket-proxy`.
- Foreground service (`specialUse`), wake lock, Wi-Fi lock, battery-optimization prompt.
- QEMU user networking only: `127.0.0.1:2222` → guest SSH, `127.0.0.1:3000` → guest Dockhand.
- Clean `VmBackend` interface; QEMU TCG is active and AVF/Gunyah is a probe-only backend.
- AVF permission check for `MANAGE_VIRTUAL_MACHINE` and `USE_CUSTOM_VIRTUAL_MACHINE`, with the exact `adb pm grant` commands shown in the app.

## Install

1. Install the APK from [Releases](https://github.com/Biblolab/Pocketstack/releases/latest).
2. Download the VM assets from the `vm-assets-v1` release. The app prefills that mirror URL; tap **Download all** in the VM assets card.
3. Tap **Start**. First boot is slow under TCG; wait for Dockhand.
4. Open `http://127.0.0.1:3000` on the phone for Dockhand.

Root SSH in the guest: `ssh -p 2222 root@127.0.0.1`, default password `pocketstack`.

## AVF / Gunyah probe

Grant the development permissions over adb, then tap **Recheck AVF** in the app:

```bash
adb shell pm grant com.biblolab.pocketstack android.permission.MANAGE_VIRTUAL_MACHINE
adb shell pm grant com.biblolab.pocketstack android.permission.USE_CUSTOM_VIRTUAL_MACHINE
```

The card reports the virtualization feature, both permissions, `/apex/com.android.virt/bin/vm`, `/dev/vhost-vsock`, hypervisor properties and whether the VirtualizationService binder is reachable. Actual AVF boot is not implemented yet.

## Build

- APK: `.github/workflows/release-apk.yml` bundles QEMU from Termux packages and builds a signed release.
- VM assets: `ROOTFS_SIZE_MB=4096 ./tools/build-vm-image.sh ./vm-assets`, or run `.github/workflows/vm-assets.yml`.

Based on [docker-mobile](https://github.com/farzanshibu/docker-mobile) (MIT). See `NOTICE.md` for third-party licenses, especially QEMU (GPLv2).
