# Lenovo LOQ 15AHP10 (83JG) — Complete Ubuntu Setup & Control Manual

A complete hardware reference and Ubuntu Linux setup guide for the **Lenovo LOQ 15AHP10** (`83JG`), including NVIDIA RTX 50-series drivers, Wi-Fi stability fixes, GUI utilities for fan/thermal/GPU control, and AMD AI NPU setup.

## 1. Hardware Specifications

| Component | Specification |
| --- | --- |
| Model / Type | Lenovo LOQ 15AHP10 (Machine Type 83JG, BIOS R8CN series) |
| Processor (CPU) | AMD Ryzen 7 250 (8C/16T, up to 5.1 GHz, 16 TOPS XDNA 1 NPU) |
| Integrated GPU | AMD Radeon 780M (RDNA 3) |
| Discrete GPU | NVIDIA GeForce RTX 5050 or RTX 5060 Laptop GPU (8GB GDDR7, up to 100W TGP, Blackwell architecture) |
| Display | 15.6" FHD (1920×1080) IPS, Anti-Glare, 300 nits, 100% sRGB, 144Hz/165Hz, G-SYNC |
| Memory (RAM) | 2× DDR5-5600 SO-DIMM slots (Dual-Channel; officially up to 32GB, supports 64GB) |
| Storage | 2× M.2 PCIe 4.0 slots (Slot 1: M.2 2242 PCIe 4.0 x4; Slot 2: M.2 2280 PCIe 4.0 x2) |
| Wireless | Wi-Fi 6 (802.11ax 2×2) + Bluetooth 5.3 (Realtek RTL8852BE or MediaTek MT7921) |
| Audio | Realtek ALC3287 Codec, 2× 2W Stereo Speakers |
| Webcam | 5.0MP with Hardware E-Shutter Switch |
| Ports | 3× USB-A (5Gbps), 1× USB-C (10Gbps, DP 1.4, PD 65–100W / 140W Lenovo), 1× HDMI 2.1, 1× RJ-45 Gigabit LAN, 1× 3.5mm Audio Combo |
| Battery & Power | 60Wh (or 80Wh) with Rapid Charge Pro; 170W or 245W Slim Tip AC Adapter |
| Keyboard | Full-size with Numpad, White Backlight (or 4-Zone RGB on select models) |

## 2. Recommended Ubuntu Version & BIOS Settings

- **Recommended OS:** Ubuntu **24.04 LTS (with HWE Kernel 6.14+)**, **25.10**, or **26.04 LTS**. A kernel **6.14 or newer** is strongly recommended for full AMD Ryzen 200-series power management, `amdxdna` NPU support, and `rtw89` Wi-Fi stability.
- **BIOS Settings (F2 at boot):**
  - **Graphic Device:** Keep on **Switchable Graphics (Hybrid)** for battery life, or **Discrete Graphics** for maximum external display/gaming performance.
  - **Secure Boot:** If you leave Secure Boot enabled, Ubuntu will prompt you to create a MOK (Machine Owner Key) password when installing DKMS drivers (NVIDIA & `LenovoLegionLinux`). Enroll the key on the next reboot.

## 3. Initial System Preparation

Update Ubuntu and install the core build tools required for DKMS kernel modules and utilities:

```bash
sudo apt update && sudo apt upgrade -y
sudo apt install -y build-essential dkms linux-headers-$(uname -r) \
  git cmake pkg-config curl wget lm-sensors flatpak \
  gnome-software-plugin-flatpak
```

Add Flathub (used for some GUI utilities like EasyEffects):

```bash
flatpak remote-add --if-not-exists flathub https://dl.flathub.org/repo/flathub.flatpakrepo
```

## 4. Core Hardware Drivers

### 4.1 NVIDIA RTX 5050 / 5060 Driver (Open Kernel Module Required)

RTX 50-series (Blackwell) GPUs **require** the `-open` kernel module variant.

```bash
# Check available open drivers
ubuntu-drivers list

# Install the recommended open driver (e.g., 570-open, 580-open, or newer)
sudo apt install -y nvidia-driver-580-open
```

*(If 580-open is not in your repo, replace it with the highest nvidia-driver-XXX-open listed by ubuntu-drivers list.)*

**Fix the 45W GPU Power Cap (Enable Dynamic Boost):**

```bash
sudo systemctl enable --now nvidia-powerd
```

### 4.2 Realtek RTL8852BE Wi-Fi & Bluetooth Stability Fix

If your laptop uses the Realtek RTL8852BE card and drops Wi-Fi/Bluetooth after sleep or under load, disable aggressive PCIe power-saving:

```bash
cat << 'EOF' | sudo tee /etc/modprobe.d/rtw89.conf
options rtw89_pci disable_aspm_l1=y disable_aspm_l1ss=y
options rtw89_core disable_ps_mode=y
EOF

sudo update-initramfs -u
```

### 4.3 Audio Enhancement GUI (EasyEffects)

Since Nahimic Audio is Windows-only, install **EasyEffects** to improve the built-in 2×2W speakers:

```bash
flatpak install -y flathub com.github.wwmm.easyeffects
```

## 5. Complete Laptop Control Utilities & GUIs

### 5.1 LenovoLegionLinux (All-in-One Control & GUI)

This is the Linux equivalent of Lenovo Vantage / Legion Toolkit. It provides fan RPM monitoring, custom fan curves, thermal modes, battery conservation, rapid charge, and Fn-lock.

**Important for LOQ 15AHP10 (83JG):** You must use **v0.1.8 or newer** (or the latest `main` branch), which supports the `R8CN` BIOS WMI3 fan table.

**1. Install dependencies:**

```bash
sudo apt install -y python3-pyqt6 python3-yaml python3-argcomplete \
  python3-darkdetect python3-venv python3-pip
```

**2. Clone, build, and install the DKMS kernel module:**

```bash
git clone https://github.com/johnfanv2/LenovoLegionLinux.git
cd LenovoLegionLinux/kernel_module
make
sudo make install
sudo modprobe legion-laptop
```

**3. Install the CLI and Desktop GUI (legion_gui):**

```bash
cd ../python/legion_linux
sudo pip3 install --break-system-packages .
```

**4. Launch the GUI:**

```bash
sudo legion_gui
```

*(Note: To apply custom fan curves, switch the laptop to Custom mode first.)*

### 5.2 CoolerControl (Modern Fan & Temperature Dashboard GUI)

CoolerControl gives you a sleek desktop dashboard for CPU/GPU/fan monitoring and automated fan curves using the `legion-laptop` `hwmon` interface.

```bash
curl -1sLf 'https://dl.cloudsmith.io/public/coolercontrol/coolercontrol/setup.deb.sh' | sudo -E bash
sudo apt update
sudo apt install -y coolercontrol
sudo systemctl enable --now coolercontrold
```

Launch **CoolerControl** from your Ubuntu Applications menu.

### 5.3 LACT (NVIDIA GPU Control & Monitoring GUI)

Use **LACT (Linux Application Control Tool)** to monitor RTX 5050/5060 temperatures, VRAM, clocks, and adjust GPU power limits.

```bash
# Download and install the latest Ubuntu .deb from GitHub releases
LACT_URL=$(curl -s https://api.github.com/repos/ilya-zlobintsev/LACT/releases/latest \
  | grep -oP '"browser_download_url": "\K[^"]*ubuntu-2404\.deb(?=")' | head -n 1)

wget -O /tmp/lact.deb "$LACT_URL"
sudo apt install -y /tmp/lact.deb
sudo systemctl enable --now lactd
```

Launch **LACT** from your Applications menu.

### 5.4 Battery Conservation Mode (GNOME Top-Bar GUI)

If you want a quick toggle in the Ubuntu GNOME top bar to cap battery charging at ~75–80%:

1. Install the Extension Manager app:
  ```bash
  sudo apt install -y gnome-shell-extension-manager
  ```
2. Open **Extension Manager**, go to **Browse**, and install **Battery Health Charging** (by `maniacx`). It automatically detects Lenovo's `ideapad_acpi` conservation mode.

### 5.5 RyzenAdj (CPU Temperature & Wattage Capping)

Capping the Ryzen CPU temperature (e.g., to 85°C) or TDP is one of the best ways to keep the laptop cool and quiet.

```bash
sudo apt install -y libpci-dev
git clone https://github.com/FlyGoat/RyzenAdj.git
cd RyzenAdj
mkdir build && cd build
cmake -DCMAKE_BUILD_TYPE=Release ..
make -j$(nproc)
sudo cp ryzenadj /usr/local/bin/
```

**Example usage (Cap CPU temp at 85°C and sustained power at 45W):**

```bash
sudo ryzenadj --tctl-temp=85 --stapm-limit=45000 --fast-limit=55000 --slow-limit=45000
```

### 5.6 Keyboard Backlight / 4-Zone RGB GUI

- **White Backlight models:** Works natively via `Fn + Space`.
- **4-Zone RGB models:** Install **OpenRGB** via Flatpak:
  ```bash
  flatpak install -y flathub org.openrgb.OpenRGB
  ```

## 6. AMD AI NPU Setup (Ryzen 7 250)

The Ryzen 7 250 includes a 16 TOPS **XDNA 1** NPU. The `amdxdna` driver is built into kernel 6.14 and newer.

### Step 1: Verify Kernel Detection

Ensure IOMMU is enabled in BIOS and check that Linux detects the NPU:

```bash
journalctl -k | grep -i xdna
ls -l /dev/accel/
```

You should see `/dev/accel/accel0`.

### Step 2: Install XRT & AMDXDNA Runtime

Download the latest Ubuntu `.deb` packages for **XRT** and **xrt-plugin-amdxdna** from AMD's official `amd/xdna-driver` GitHub releases page, then install them:

```bash
sudo apt install -y ./xrt_*amd64-base.deb ./xrt_plugin*amdxdna*.deb
```

Verify the NPU status:

```bash
/opt/xilinx/xrt/bin/xrt-smi examine
```

**Tip:** On Linux, official high-level Ryzen AI packages target XDNA 2. For local LLMs, Whisper, and PyTorch on this laptop, your **NVIDIA RTX 5050 / 5060 (CUDA)** will be significantly faster and works out of the box with Ollama, `llama.cpp`, and PyTorch.

## 7. Quick Reference: Shortcuts & Useful Commands

### Hardware Shortcuts

| Shortcut | Function |
| --- | --- |
| Fn + Q | Cycle Thermal Modes (Blue = Quiet, White = Balanced, Red = Performance, Purple = Custom) |
| Fn + Space | Cycle Keyboard Backlight Brightness / Mode |
| Fn + R | Switch Display Refresh Rate (60Hz ↔ 144Hz/165Hz) |
| Fn + Esc | Toggle Fn-Lock |

### Terminal Cheat Sheet

```bash
# Enable Battery Conservation Mode (cap charge ~75-80%)
echo 1 | sudo tee /sys/bus/platform/drivers/ideapad_acpi/VPC2004:00/conservation_mode

# Disable Battery Conservation Mode (charge to 100%)
echo 0 | sudo tee /sys/bus/platform/drivers/ideapad_acpi/VPC2004:00/conservation_mode

# Check NVIDIA GPU live wattage, temp, and utilization
watch -n 1 nvidia-smi

# Check CPU & Fan sensors
sensors
```
