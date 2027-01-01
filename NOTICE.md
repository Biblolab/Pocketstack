# Third-party notices

Vmdroid is based on [docker-mobile](https://github.com/farzanshibu/docker-mobile) by the Docker Mobile contributors, used under the MIT License (see `LICENSE`).

The APK bundles `qemu-system-aarch64` and its runtime shared libraries built from the Termux packages (`qemu-system-aarch64-headless` and dependencies). QEMU is licensed under the GNU General Public License version 2 (GPLv2); its TCG components are BSD/Expat-licensed. QEMU source: https://www.qemu.org and https://github.com/termux/termux-packages. A written offer to provide the corresponding QEMU source is available from the project maintainer on request.

The APK also bundles `adb` and its runtime libraries from the Termux `android-tools` package (Android SDK platform-tools, Apache-2.0; Termux build).

The guest image includes Alpine Linux (MIT and other licenses), Docker Engine / Docker CLI / Compose (Apache-2.0), Dockhand (Fnsys), and tecnativa/docker-socket-proxy.
