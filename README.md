# WakePanel

A full-screen Android keypad that turns an old tablet or phone into a dedicated remote for an
**LG webOS TV** and a **SteamOS PC**: power, volume, inputs, navigation, and Wake-on-LAN / sleep for
the PC, all on one screen.

Built for repurposing old hardware: it runs on **Android 5.1+**, including older Amazon Fire tablets,
and needs no Google Play Services, no cloud account, and no server. Everything talks directly to your
devices over your home network.

---

## Contents

- [Features](#features)
- [How it works](#how-it-works)
- [Requirements](#requirements)
- [Building](#building)
- [Installing on a device](#installing-on-a-device)
- [Setup](#setup)
  - [1. TV](#1-tv)
  - [2. SteamOS PC](#2-steamos-pc)
  - [3. The app](#3-the-app)
- [Using WakePanel](#using-wakepanel)
- [Themes](#themes)
- [Project structure](#project-structure)
- [Troubleshooting](#troubleshooting)
- [Security notes](#security-notes)
- [Known limitations](#known-limitations)
- [Credits and licenses](#credits-and-licenses)

---

## Features

**TV (LG webOS: tested target LG C4 / webOS 24)**
- Power on (Wake-on-LAN) and power off
- Volume up/down (hold to repeat) and mute
- HDMI 1–4 with custom labels (e.g. "PC", "Switch")
- D-pad, OK, Back, Home, Settings menu, Play, Pause
- One-tap pairing; the TV's MAC address is detected automatically

**PC (SteamOS, or any Linux with SSH and systemd)**
- Wake (Wake-on-LAN)
- Sleep (`systemctl suspend` over SSH, key-based)
- Live "awake / asleep" status

**Interface**
- Material-style dark UI: clock header, status chips, grouped cards, ripple keys, Material icons
- 7 backgrounds × 7 accent colors, switchable from the keypad or Settings
- Two-column layout in landscape, stacked layout in portrait
- Immersive full-screen and optional keep-screen-on, for a tablet that lives on a stand

---

## How it works

| Action | Mechanism |
|---|---|
| TV on, PC wake | Wake-on-LAN magic packet (UDP broadcast, ports 9 and 7) |
| TV control | LG's local SSAP WebSocket API: `wss://<tv>:3001` (falls back to `ws://<tv>:3000` on older firmware). Buttons go over the TV's pointer-input socket. |
| PC sleep | SSH (JSch) into the PC and run `sudo -n systemctl suspend` |
| PC status | TCP connect to the PC's SSH port every 15 seconds |

The TV pairing key, device addresses, SSH key and theme are stored in the app's private storage on the
device.

---

## Requirements

**To build**
- Arch Linux (for `build.sh`), or any OS with JDK 17 and the Android SDK
- About 2 GB of disk space for the SDK and Gradle caches

**To run**
- Android 5.1 (API 22) or newer
- The tablet/phone, TV and PC on the same local network (same subnet, so broadcasts reach)
- PC connected by **Ethernet** for reliable Wake-on-LAN

---

## Building

### Arch Linux (recommended)

```bash
chmod +x build.sh
./build.sh              # builds WakePanel.apk in the project root
./build.sh --install    # builds, then installs on a device connected over ADB
```

What `build.sh` does:
1. Installs `jdk17-openjdk`, `unzip` and `curl` with pacman if they are missing.
2. Downloads the Android command-line tools to `~/Android/Sdk` (or `$ANDROID_HOME` / `$ANDROID_SDK_ROOT`
   if set), accepts the SDK licenses, and installs `platforms;android-34`, `build-tools;34.0.0` and
   `platform-tools`.
3. Downloads Gradle 8.7 into `./.tools` (git-ignored).
4. Runs `gradle assembleRelease` and copies the result to `WakePanel.apk`.

The first build takes a few minutes; later builds are fast.

### Other systems / Android Studio

Open the folder in Android Studio (it will offer to create a Gradle wrapper), or with Gradle 8.7 and
JDK 17 installed:

```bash
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
gradle assembleRelease
# output: app/build/outputs/apk/release/app-release.apk
```

### GitHub Actions

`.github/workflows/build.yml` builds the APK on every push to `main`, on pull requests and on manual
runs. Download it from the run's **Artifacts** section (`WakePanel-apk`).

> The release build is signed with the build machine's debug key. That's fine for sideloading, but
> APKs built on different machines (or different CI runs) have different signatures. Android won't
> install one over another, so uninstall first, or add your own release keystore (see
> [Known limitations](#known-limitations)).

---

## Installing on a device

**With ADB:** enable Developer options → USB debugging on the device, connect it, and run
`./build.sh --install`.

**Without ADB:** copy `WakePanel.apk` to the device (USB, cloud drive, email) and open it.
- **Fire tablet:** Settings → Security & Privacy → Apps from Unknown Sources → allow the app you open
  the APK with (Files or Silk).
- **Other Android:** allow "Install unknown apps" for your file manager or browser when prompted.

---

## Setup

### 1. TV

1. On the TV, open **Settings → General → Devices → TV Management** (on some firmware: **Network**) and
   turn on **Turn on via Wi-Fi** (also called *Mobile TV On*). Without this, the TV ignores
   Wake-on-LAN.
2. In your router, give the TV a **fixed IP address** (DHCP reservation).

### 2. SteamOS PC

Do these in **Desktop Mode**, in Konsole.

**a. Enable Wake-on-LAN**

1. In the BIOS/UEFI, enable Wake-on-LAN. It's often called "Wake on LAN", "Power on by PCI-E" or
   "Resume by LAN". Disable **ErP** / deep-sleep if present.
2. Enable it on the wired connection (this survives reboots):

   ```bash
   nmcli connection show
   nmcli connection modify "Wired connection 1" 802-3-ethernet.wake-on-lan magic
   ```

   Replace `"Wired connection 1"` with the name from the first command.

**b. Enable SSH and allow passwordless suspend**

```bash
passwd                                   # only if you never set a password for "deck"
sudo systemctl enable --now sshd
echo 'deck ALL=(ALL) NOPASSWD: /usr/bin/systemctl suspend' | sudo tee /etc/sudoers.d/wakepanel
```

The sudoers rule allows exactly one command, `systemctl suspend`, without a password, and nothing
else.

**c. Note the PC's addresses**

```bash
ip -brief addr      # IP address of the wired interface
ip link             # MAC address: the "link/ether" value of the wired interface
```

Give the PC a **fixed IP address** in your router too.

> A major SteamOS update can reset `sshd` and `/etc/sudoers.d`. If **Sleep** stops working after an
> update, repeat step b.

### 3. The app

Open WakePanel; Settings opens automatically on first launch.

**Television**
1. Enter the TV's **IP address**.
2. Optionally rename the **HDMI 1–4** buttons.
3. Go back to the keypad. The TV shows a pairing prompt: **accept it** with the TV remote.
   The TV's MAC address is then saved automatically, so **On** works from then on.

**Computer**
1. Enter the PC's **IP address** and **MAC address**. Leave the SSH user as `deck` and port `22` unless
   you changed them.
2. Enter the `deck` **password**, then tap **1 · Install this tablet's SSH key**. The app generates an
   RSA key and adds it to `~/.ssh/authorized_keys` on the PC.
3. Tap **2 · Test SSH and sleep permission**. You should see *"SSH works and the PC allows sleep."*
4. **Clear the password field.** The key is used from now on.

Prefer not to type the password into the app? Tap **Copy public key** and add that line to
`~/.ssh/authorized_keys` on the PC yourself.

**Other**
- **Wake-on-LAN broadcast address:** leave blank. The app sends to the Wi-Fi subnet broadcast,
  `255.255.255.255` and the device's own IP. Set it (e.g. `192.168.1.255`) only if wake doesn't work.
- **Keep screen on:** on by default, for a tablet on a stand.

---

## Using WakePanel

| Card | Keys |
|---|---|
| **Television** | On · Off · Home |
| **Volume** | Down · Mute · Up (hold Down or Up to repeat) |
| **Inputs** | HDMI 1–4 (your labels) |
| **Navigate** | Back · ▲ · Settings / ◀ · OK · ▶ / Play · ▼ · Pause (hold arrows to repeat) |
| **Computer** | Wake · Sleep (asks to confirm) |

The chips at the top show live status:
- **TV:** Connected (accent), Connecting / Waking (amber), Offline (red)
- **PC:** Awake (accent), Waking (amber), Asleep (grey)

The app reconnects to the TV automatically when it comes back, and after **On** it keeps retrying
while the TV boots.

---

## Themes

Tap the **palette** button on the keypad, or go to **Settings → Appearance**.

- **Backgrounds:** Slate, Midnight, Pure black, Aurora, Dusk, Ocean, Graphite
- **Accents:** Teal (default), Mint, Sky, Amber, Rose, Lavender, White

Changes apply immediately and are remembered. To add your own, edit `Themes.backdrops` and
`Themes.accents` in `Theme.kt`. Backgrounds are CSS-style layers (`BgLayer.Linear` angles and
`BgLayer.Radial` ellipses), drawn by `BackdropDrawable`.

---

## Project structure

```
.
├── build.sh                         # one-command build for Arch Linux
├── build.gradle.kts                 # plugin versions (AGP 8.5.2, Kotlin 1.9.24)
├── settings.gradle.kts
├── gradle.properties
├── .github/workflows/build.yml      # CI build, uploads the APK
└── app/
    ├── build.gradle.kts             # app config, minSdk 22, deps: OkHttp, JSch
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/app/wakepanel/
        │   ├── MainActivity.kt      # keypad screen, actions, status polling
        │   ├── SettingsActivity.kt  # setup screen, SSH key install/test
        │   ├── LgTv.kt              # LG webOS SSAP client (pairing, requests, buttons)
        │   ├── Wol.kt               # Wake-on-LAN sender
        │   ├── Ssh.kt               # SSH key generation and command execution
        │   ├── Prefs.kt             # settings storage
        │   ├── Theme.kt             # backgrounds, accents, BackdropDrawable
        │   └── Ui.kt                # design tokens, KeyView, StatusChip, ThemePicker
        └── res/
            ├── drawable/            # Material icons + adaptive icon foreground
            ├── mipmap/              # launcher icon (Android 5.1–7.1)
            ├── mipmap-anydpi-v26/   # adaptive launcher icon (Android 8+)
            └── values/colors.xml
```

The UI is built in code (no XML layouts, no AppCompat), which keeps the APK small and the app
compatible with old Fire OS versions.

**Dependencies**
- [OkHttp 4.12](https://square.github.io/okhttp/): WebSockets to the TV
- [JSch 0.2.x (mwiede fork)](https://github.com/mwiede/jsch): SSH with modern algorithms
- `desugar_jdk_libs`: Java library support on old Android versions

---

## Troubleshooting

**TV shows "Offline"**
- Check the IP address, and that the TV and tablet are on the same network.
- Some routers isolate Wi-Fi clients ("AP isolation" / "client isolation"); turn that off.

**TV On does nothing**
- Confirm **Turn on via Wi-Fi** is enabled on the TV.
- The TV's MAC must be known: connect once while the TV is on, or enter it in Settings.
- Try setting the broadcast address (e.g. `192.168.1.255`) in Settings.

**TV asks to pair every time, or pairing is refused**
- Settings → **Re-pair TV**, go back, and accept the prompt again.
- Changing the TV IP in Settings clears the pairing automatically.

**PC won't wake**
- Use Ethernet; Wake-on-LAN over Wi-Fi rarely works.
- `nmcli connection show "Wired connection 1" | grep wake-on-lan` should show `magic`.
- Check the BIOS setting, and that ErP / deep sleep is off.
- Some boards only wake from sleep, not from full shutdown.

**Sleep fails**
- *"SSH failed: Auth fail"*: the key isn't installed. Re-enter the password and install it again.
- *"sudo needs a password"*: the sudoers rule is missing; repeat [setup step 2b](#b-enable-ssh-and-allow-passwordless-suspend).
- *"Connection refused"*: `sshd` isn't running: `sudo systemctl enable --now sshd`.

**Fire tablet goes to the lock screen**
- Keep "Keep screen on" enabled, and consider disabling the lock screen and lock-screen ads in Fire OS
  settings.

---

## Security notes

- TV control uses the TV's self-signed certificate, so WakePanel accepts any certificate for the TV
  connection. This is how LG's own apps and Home Assistant behave, and it's acceptable on a trusted home
  network. Don't expose the TV's ports to the internet.
- SSH uses `StrictHostKeyChecking=no` (the PC's host key isn't pinned). Use WakePanel on your own LAN.
- The SSH private key and the TV pairing key live in the app's private storage. Anyone with physical
  access to an unlocked tablet can sleep your PC or control your TV, which is the point of a keypad.
- The sudoers rule permits only `systemctl suspend`. Clear the SSH password from Settings after
  installing the key.

---

## Known limitations

- **Signing:** release builds use the machine's debug key. To publish or update across machines, create
  a keystore and add a `signingConfigs.release` block in `app/build.gradle.kts`.
- **No Gradle wrapper is committed.** `build.sh` downloads Gradle itself, and CI uses
  `gradle/actions/setup-gradle`. Run `gradle wrapper --gradle-version 8.7` once if you want `./gradlew`.
- Only LG webOS TVs are supported, and PC sleep assumes systemd and a sudoers rule (SteamOS / most Linux).
- Wake-on-LAN needs the devices on the same broadcast domain; it won't cross VLANs or the internet.

---

## Credits and licenses

- Icons: [Material Symbols](https://fonts.google.com/icons) (round), Apache License 2.0.
- The LG pairing manifest matches the one used by Home Assistant's
  [aiowebostv](https://github.com/home-assistant-libs/aiowebostv) library.
- Theme palette inspired by the Material UI dark theme of
  [digital-clock-app](https://jm5557.github.io/digital-clock-app/).

Add a `LICENSE` file with the license you choose for this repository.
