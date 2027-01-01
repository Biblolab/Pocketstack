# Vmdroid

Prototype Android companion for running a small Linux VM on an unrooted phone. The guest is a plain Ubuntu 24.04 LTS system with SSH, sudo and curl — no Docker or Dockhand preinstalled — so you can log in through the app's built-in Terminal and follow the selfhost guide / Pangolin installer inside it.

This is a prototype for hardware/runtime testing, not a finished product.

## What it does

- QEMU TCG aarch64 VM (`-accel tcg,thread=multi,tb-size=512`) bundled as native libraries in the APK.
- Plain Ubuntu 24.04 LTS arm64 guest (kernel 6.8, systemd).
- Built-in **Terminal** (serial console) in the app: log in as `root` / `vmdroid`.
- Foreground service (`specialUse`), wake lock, Wi-Fi lock, battery-optimization prompt.
- QEMU user networking only:
  - `127.0.0.1:2222` → guest SSH
  - `127.0.0.1:8080` → guest port 80
  - `127.0.0.1:8443` → guest port 443
  - `127.0.0.1:3000` → guest port 3000
- Clean `VmBackend` interface; QEMU TCG is active and AVF/Gunyah is a probe-only backend.
- AVF permission check for `MANAGE_VIRTUAL_MACHINE` and `USE_CUSTOM_VIRTUAL_MACHINE`, with in-app Wireless debugging pairing to grant both permissions.

## Install

1. Install the APK from [Releases](https://github.com/Biblolab/Vmdroid/releases/latest).
2. Download the VM assets from the `vm-assets-v2` release. The app prefills that mirror URL; tap **Download all** in the VM assets card (it replaces old Alpine files).
3. Tap **Start**. First boot is slow under TCG; wait for SSH to come up.
4. In **Terminal**, log in with `root` / `vmdroid`, then follow your guide.

SSH from another device on the phone is optional: `ssh -p 2222 root@127.0.0.1` (password `vmdroid`).

## Grant AVF permissions on the phone (no PC)

Vmdroid bundles the Termux `adb` client so it can pair with Android's own Wireless debugging and grant the two permissions itself.

1. Open **Developer options** from the app (or Settings → About phone → tap Build number 7 times).
2. Turn on **Wireless debugging**.
3. Tap **Pair device with pairing code**. Enter the full **IP:Port** and **Wi-Fi pairing code** shown in that popup into Vmdroid, then tap **Pair & grant**.
4. Vmdroid discovers the connection port over mDNS and grants both permissions. If auto-discovery fails, it asks for the `IP:Port` shown on the main Wireless debugging screen.
5. Tap **Recheck AVF**. After an app update, Recheck AVF reconnects with the saved adb key and retries the grants without re-pairing.

Second option if you already have adb on a PC:

```bash
adb shell pm grant com.biblolab.vmdroid android.permission.MANAGE_VIRTUAL_MACHINE
adb shell pm grant com.biblolab.vmdroid android.permission.USE_CUSTOM_VIRTUAL_MACHINE
```

The card reports the virtualization feature, both permissions, `/apex/com.android.virt/bin/vm`, `/dev/vhost-vsock`, hypervisor properties and whether the VirtualizationService binder is reachable. Actual AVF boot is not implemented yet.

## Build

- APK: `.github/workflows/release-apk.yml` bundles QEMU from Termux packages and builds a signed release.
- VM assets: `ROOTFS_SIZE_MB=6144 ./tools/build-vm-image.sh ./vm-assets`, or run `.github/workflows/vm-assets.yml` (needs an arm64 host with sudo).
- The VM asset builder downloads the official Ubuntu 24.04 arm64 base rootfs, installs `linux-image-virtual`, `initramfs-tools`, `systemd-sysv`, `openssh-server`, `sudo`, `curl`, `iproute2`, `iputils-ping`, pulls the single `rtc-pl031` module for clock sync, and packs a 6 GB ext4 rootfs.

Based on [docker-mobile](https://github.com/farzanshibu/docker-mobile) (MIT). See `NOTICE.md` for third-party licenses, especially QEMU (GPLv2).
