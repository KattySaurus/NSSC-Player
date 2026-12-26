# NSSC Player

**Samsung Seamless Codec on Android — without a Samsung phone or root.**

NSSC Player is an experimental Android music player that sends local audio to compatible Samsung Galaxy Buds using Samsung Seamless Codec (SSC). It uses an external USB Bluetooth HCI adapter and its own Bluetooth host/transport path instead of Android's built-in Bluetooth audio pipeline.

> **v1.0.0 — stable baseline.** This branch is based on the public v1.0.0 release, with a small UI polish pass and SSC HiFi as the default mode.

## Features

- SSC **Standard** — 44.1 or 48 kHz, 16-bit.
- SSC **HiFi** — 48 kHz, 24-bit (default).
- SSC **UHQ** — 96 kHz, 24-bit.
- Local music library and folder browsing.
- Playback queue, queue reordering, shuffle and folder-scoped playback.
- Background playback and Android media-session controls.
- FLAC decoding and PCM resampling.
- USB adapter discovery, pairing and connection diagnostics.
- Manual update checking and GitHub issue feedback.

**Standard SSC is available in the current development branch.** It accepts 16-bit sources directly and down-converts 24-bit sources to PCM16 before encoding. The 24-bit FLAC direct-decoder path has been repaired, but Standard-mode playback still needs validation on the target phone and earbuds before being treated as release-ready.

## Requirements

- Android 8.0 (API 26) or newer.
- USB host/OTG support and a compatible USB Bluetooth HCI adapter.
- Compatible Samsung Galaxy Buds that advertise the SSC vendor codec.
- The USB adapter must remain connected while listening.

The phone's internal Bluetooth controller is not supported by this release.

### Development-tested setup

Development has primarily used a REDMAGIC 11S Pro, a Realtek RTL8761BU USB Bluetooth adapter (USB ID 0BDA:A728), and Galaxy Buds4 Pro. This does not guarantee compatibility with other phones, Android builds, adapters or earbud models. See [hardware compatibility](docs/HARDWARE_COMPAT.md).

## Install

1. Download the latest stable APK from [GitHub Releases](https://github.com/KattySaurus/NSSC-Player/releases). Avoid development builds unless you are specifically testing them.
2. Install the APK. Android may ask you to allow installs from your browser or file manager.
3. Connect the USB Bluetooth adapter using a suitable USB-C OTG adapter.
4. Open NSSC Player and grant USB access when prompted.
5. Put your supported Galaxy Buds into pairing mode.
6. Open the Bluetooth section in Settings, scan, then pair and connect.
7. Choose Standard, HiFi or UHQ and start playback. Use Standard when you specifically want the regular 16-bit SSC modes.

An earlier development APK may not accept an in-place update if it was signed with a different key or has a higher version code. Back up anything important before reinstalling.

## Known limitations

- Standard SSC has been restored in the current development branch; verify 24-bit-file down-conversion on your device before relying on it.
- A compatible external USB Bluetooth adapter is required.
- Adapter and earbud compatibility is not universal.
- USB power, OTG behaviour and background-process policies vary by phone.
- Automated CI build and unit tests do not replace testing across Android devices and hardware combinations.
- Earbud AVRCP touch controls are not currently working; use Android's normal media-session controls instead.
- The in-app updater requires a public repository and a published stable release.

## Troubleshooting and feedback

Use the built-in diagnostics if adapter discovery, pairing or streaming fails. When [opening an issue](https://github.com/KattySaurus/NSSC-Player/issues), include the app version, Android device/OS, adapter model and relevant logs. Remove Bluetooth addresses, device serials and other personal identifiers from logs before posting them publicly.

## Licensing and project status

Original NSSC Player code is licensed under the MIT License; see [LICENSE](LICENSE). Third-party components retain their own licences and restrictions. **In particular, the included BTstack version is restricted to personal, non-commercial use.** That restriction means the complete bundled application cannot honestly be described as unrestricted, OSI-approved open-source software, and the MIT licence does not override it. See [third-party notices](THIRD_PARTY_NOTICES.md) before redistributing or using the bundled build commercially.

Credits to Qwen4-35B-A3B for doing part of the work and ChatGPT for doing the rest, couldn't have debugged this without them.


