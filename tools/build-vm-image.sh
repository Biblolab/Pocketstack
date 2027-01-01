#!/usr/bin/env bash
# =============================================================================
# tools/build-vm-image.sh
#
# Builds the three VM assets Vmdroid loads at runtime:
#
#   vmlinuz-virt    - Ubuntu 24.04 LTS arm64 kernel
#   initramfs-virt  - matching initramfs (virtio + ext4)
#   rootfs.img      - ext4 rootfs with plain Ubuntu, SSH, sudo and curl
#
# The guest deliberately starts with no Docker and no Dockhand: it is a normal
# minimal Ubuntu box so the selfhost guide / Pangolin installer can be followed
# inside it.
#
# Usage:
#   ./tools/build-vm-image.sh [output-dir]
#
# Environment:
#   ROOTFS_SIZE_MB   rootfs image size in MB (default 6144)
#   ROOT_PW          guest root password (default "vmdroid")
#   UBUNTU_BASE_URL  optional override for the arm64 Ubuntu base tarball
#
# Needs an arm64 build host with sudo (native chroot, no binfmt) and curl.
# Output: <output-dir>/{vmlinuz-virt,initramfs-virt,rootfs.img,rootfs.img.gz}
# =============================================================================
set -euo pipefail

OUT="${1:-$(pwd)/vm-assets}"
ROOTFS_SIZE_MB="${ROOTFS_SIZE_MB:-6144}"
ROOT_PW="${ROOT_PW:-vmdroid}"
UBUNTU_BASE_URL="${UBUNTU_BASE_URL:-https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.3-base-arm64.tar.gz}"

if [ "$(uname -m)" != "aarch64" ] && [ "$(uname -m)" != "arm64" ]; then
    echo "build-vm-image.sh must run on an arm64 host (guest is aarch64)" >&2
    exit 1
fi

SUDO=""
if [ "$(id -u)" -ne 0 ]; then
    SUDO="sudo"
fi

mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
WORK="$(mktemp -d /tmp/vmdroid-ubuntu.XXXXXX)"
ROOT="$WORK/root"
mkdir -p "$ROOT"

unmount_all() {
    for d in dev/pts dev proc sys; do
        $SUDO umount "$ROOT/$d" 2>/dev/null || true
    done
}

cleanup() {
    set +e
    unmount_all
    $SUDO rm -rf "$WORK"
}
trap cleanup EXIT

echo "==> [1/3] Downloading Ubuntu 24.04 arm64 base rootfs"
curl -fsSL "$UBUNTU_BASE_URL" -o "$WORK/ubuntu-base.tar.gz"
$SUDO tar -xzf "$WORK/ubuntu-base.tar.gz" -C "$ROOT"

# Run apt inside the rootfs with host networking/DNS.
$SUDO cp /etc/resolv.conf "$ROOT/etc/resolv.conf"
$SUDO mkdir -p "$ROOT/proc" "$ROOT/sys" "$ROOT/dev/pts"
$SUDO mount --bind /proc "$ROOT/proc"
$SUDO mount --bind /sys "$ROOT/sys"
$SUDO mount --bind /dev "$ROOT/dev"
$SUDO mount --bind /dev/pts "$ROOT/dev/pts"

echo "==> [2/3] Installing Ubuntu userland, kernel, OpenSSH and networkd"
$SUDO chroot "$ROOT" /usr/bin/env ROOT_PW="$ROOT_PW" DEBIAN_FRONTEND=noninteractive bash -s <<'EOS'
set -euo pipefail
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin

apt-get update
apt-get install -y --no-install-recommends \
    linux-image-virtual \
    initramfs-tools \
    systemd-sysv \
    openssh-server \
    sudo \
    curl \
    ca-certificates \
    iproute2 \
    iputils-ping \
    procps \
    less \
    nano \
    tzdata

# --- identity + login --------------------------------------------------------
echo "vmdroid" > /etc/hostname
cat > /etc/hosts <<'EOF'
127.0.0.1 localhost
127.0.1.1 vmdroid
EOF

echo "root:${ROOT_PW}" | chpasswd
mkdir -p /etc/ssh/sshd_config.d
cat > /etc/ssh/sshd_config.d/10-vmdroid.conf <<'EOF'
PermitRootLogin yes
PasswordAuthentication yes
KbdInteractiveAuthentication yes
UsePAM yes
EOF
ssh-keygen -A >/dev/null

# --- networking via systemd-networkd + QEMU user-mode DHCP -------------------
mkdir -p /etc/systemd/network
cat > /etc/systemd/network/10-eth0.network <<'EOF'
[Match]
Name=eth0

[Network]
DHCP=yes
DNS=1.1.1.1
DNS=8.8.8.8
IPv6AcceptRA=no
EOF
rm -f /etc/resolv.conf
cat > /etc/resolv.conf <<'EOF'
nameserver 1.1.1.1
nameserver 8.8.8.8
EOF

cat > /etc/fstab <<'EOF'
/dev/vda / ext4 rw,noatime,errors=remount-ro 0 1
EOF

# --- QEMU's PL031 RTC keeps the guest clock aligned with the phone -----------
# rtc-pl031 is in linux-modules-extra; pull just that one module instead of
# installing hundreds of MB of unrelated drivers.
KVER="$(ls /lib/modules | head -n1)"
mkdir -p /tmp/rtcmod
(
    cd /tmp/rtcmod
    apt-get download "linux-modules-extra-${KVER}" >/dev/null 2>&1 || true
    DEB="$(ls linux-modules-extra-*.deb 2>/dev/null | head -n1 || true)"
    if [ -n "$DEB" ]; then
        MEMBER="$(dpkg-deb -c "$DEB" | awk '/rtc-pl031\.ko/ && !found {sub(/^\.\//,"",$6); found=$6} END {print found}')"
        if [ -n "$MEMBER" ]; then
            mkdir -p "/lib/modules/${KVER}/kernel/drivers/rtc"
            dpkg-deb --fsys-tarfile "$DEB" > /tmp/rtcmod/modules-extra.tar
            tar -xOf /tmp/rtcmod/modules-extra.tar "./$MEMBER" \
                > "/lib/modules/${KVER}/kernel/drivers/rtc/$(basename "$MEMBER")"
        fi
    fi
)
rm -rf /tmp/rtcmod
depmod -a "$KVER"

# --- boot: serial console + virtio storage/network + RTC ---------------------
cat > /etc/initramfs-tools/modules <<'EOF'
virtio_blk
virtio_pci
virtio_net
virtio_scsi
ext4
rtc-pl031
EOF
update-initramfs -u -k all

systemctl enable serial-getty@ttyAMA0.service >/dev/null 2>&1 || true
systemctl enable ssh.service >/dev/null 2>&1 || true
systemctl enable systemd-networkd.service >/dev/null 2>&1 || true
systemctl enable systemd-networkd.socket >/dev/null 2>&1 || true

# Keep the image lean; the guide runs apt update itself.
apt-get clean
rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/*.deb
rm -rf /var/log/installer /var/log/*.log 2>/dev/null || true
EOS

unmount_all

# --- copy out kernel/initramfs ------------------------------------------------
KERNEL="$(ls "$ROOT"/boot/vmlinuz-* 2>/dev/null | head -n1)"
INITRD="$(ls "$ROOT"/boot/initrd.img-* 2>/dev/null | head -n1)"
if [ -z "$KERNEL" ] || [ -z "$INITRD" ]; then
    echo "ubuntu kernel or initramfs not found under $ROOT/boot" >&2
    exit 1
fi
$SUDO cp "$KERNEL" "$OUT/vmlinuz-virt"
$SUDO cp "$INITRD" "$OUT/initramfs-virt"
$SUDO chmod 0644 "$OUT/vmlinuz-virt" "$OUT/initramfs-virt"

echo "==> [3/3] Packing ${ROOTFS_SIZE_MB} MB ext4 rootfs"
IMG="$OUT/rootfs.img"
rm -f "$IMG"
truncate -s "${ROOTFS_SIZE_MB}M" "$IMG"
$SUDO mkfs.ext4 -F -q -O ^metadata_csum_seed,^orphan_file -d "$ROOT" "$IMG" >/dev/null
$SUDO chown "$(id -u):$(id -g)" "$IMG"
gzip -kf "$IMG"
$SUDO chown "$(id -u):$(id -g)" "$OUT/vmlinuz-virt" "$OUT/initramfs-virt" "$IMG" "$OUT/rootfs.img.gz" 2>/dev/null || true
chmod 0644 "$OUT/vmlinuz-virt" "$OUT/initramfs-virt" "$IMG" "$OUT/rootfs.img.gz"

echo
echo "Done. Files in $OUT:"
ls -lh "$OUT"
echo
echo "Root login: root / $ROOT_PW"
