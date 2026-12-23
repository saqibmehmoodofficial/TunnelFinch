<p align="center"><img src="fastlane/metadata/android/en-US/images/icon.png" width="96" alt="TunnelFinch icon"></p>
<h1 align="center">TunnelFinch</h1>
<p align="center">Route Android apps through your own HTTPS, HTTP or SOCKS5 proxy.</p>
<p align="center">
  <a href="https://github.com/saqibmehmoodofficial/TunnelFinch/releases/download/v1.5.0/TunnelFinch-1.5.0.apk"><strong>Download the signed APK</strong></a> ·
  <a href="https://github.com/saqibmehmoodofficial/TunnelFinch/releases/latest">Release notes</a> ·
  <a href="PRIVACY.md">Privacy</a> ·
  <a href="LICENSE">GPL-3.0-only</a>
</p>

**Android 9 and newer** · Package ID <code>org.tunnelfinch.android</code>

You need your own proxy server. TunnelFinch uses Android’s VPN service and requires no root access or TunnelFinch account.

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1-home.png" width="30%" alt="Home screen with two saved proxy profiles">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2-settings.png" width="30%" alt="Proxy import and export in Settings">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3-connected.png" width="30%" alt="Live connection speeds in dark mode">
</p>

Choose all apps or a set of apps, set a default or per-profile DNS provider, and control connections through a home widget, Quick Settings or the notification. SOCKS5 UDP requires provider support. Android controls always-on VPN and network blocking.

## Getting started

1. Install the [signed APK](https://github.com/saqibmehmoodofficial/TunnelFinch/releases/download/v1.5.0/TunnelFinch-1.5.0.apk). If you already use 1.4.1 or earlier, [move your profiles](#moving-profiles) first.
2. Add a trusted proxy on Home, enter the server details and save. Prefer HTTPS because HTTP and SOCKS5 transmit login details without encryption.
3. Tap Connect and approve Android VPN access. Open a page and check Logs for an established stream. Connected indicates the local VPN is running.
4. Review [privacy and network contacts](PRIVACY.md) before use.

## Moving profiles

Disconnect and open **Settings → Proxy files**. Export writes all profiles, logins, the default proxy, default DNS and profile DNS overrides to an encrypted `.tfb` file. Choose a unique password of at least 12 characters. The file uses AES-256-GCM with a fresh 16-byte salt, PBKDF2-HMAC-SHA256 with 600,000 iterations and a random 12-byte IV. Lost passwords cannot be recovered.

Import accepts that file or a UTF-8 text list with one proxy URL per line. Each URL requires a port. Use percent encoding for special characters in credentials or names. Text lists are unencrypted.

```text
https://proxy.example.org:443#Work
socks5://user:example%40password@proxy.example.org:1080#Travel
http://192.0.2.1:8080
```

Review the servers before confirming. A malformed file is rejected as a whole. Exact duplicates are skipped. With existing profiles the current default and DNS stay unchanged. Otherwise both are restored from backup. Limits are 1 MiB per file and 500 profiles per import or export. The app does not transfer logs, appearance, per-app routing or Android permissions.

**Upgrading from 1.4.1 or earlier** requires the [Classic 1.4.2 migration update](https://github.com/saqibmehmoodofficial/TunnelFinch/releases/download/v1.5.0/TunnelFinch-Classic-1.4.2.apk) to export profiles. Keep the previous installation until you verify the import. The new ID installs separately. Review app routing, reapprove VPN access, switch Android always-on settings, and replace widgets or tiles. Do not assume blocking remains enabled during the switch.

## Building on Linux

Use JDK 17, Android SDK Platform 35, Build Tools 34.0.0 and NDK r27d. The checked-in Gradle 8.10.2 wrapper verifies the distribution checksum. Set ANDROID_HOME to your SDK directory.

```sh
sdkmanager 'platforms;android-35' 'build-tools;34.0.0' 'ndk;27.3.13750724'
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.3.13750724"
bash gradlew testDebugUnitTest lintRelease assembleRelease
bash tests/check-native.sh
```

The host smoke test also needs Python 3, GNU make and a C compiler. The first build needs dependency downloads. Gradle builds the bundled tunnel source for four ABIs with ndk-build. No external proxy or keys are required for tests. The unsigned release is under `app/build/outputs/apk/release/`. Sign locally with Android SDK apksigner and keep the key private. Different signers cannot update each other's installations.

## Verify your download

The [checksum file](https://github.com/saqibmehmoodofficial/TunnelFinch/releases/download/v1.5.0/TunnelFinch-1.5.0-SHA256SUMS.txt) lists each release asset. To verify the Android signing certificate, run `apksigner verify --print-certs TunnelFinch-1.5.0.apk`. The SHA-256 fingerprint of the direct release certificate is

```text
77ddb66329ca75bf9de4bec06d80a27ca787ce882406fa1c3152bff29e591c67
```

Classic uses the previous certificate so it can update earlier installations.

## Distribution

See [F-Droid and GitHub release notes](docs/distribution.md), [third-party notices](docs/sources.md), [security reporting](SECURITY.md) and [contributing](CONTRIBUTING.md).

Copyright 2026 TunnelFinch contributors. Licensed under the [GNU General Public License version 3 only](LICENSE), without warranty. This modified program includes earlier MIT-licensed work. Original and third-party notices remain in [app assets](app/src/main/assets) and the native source.
