# NSSC Player

**Samsung Seamless Codec on Android — without a Samsung phone or root.**

NSSC Player is an Android music player that sends local audio to compatible Samsung Galaxy Buds using Samsung Seamless Codec (SSC). It uses an external USB Bluetooth HCI adapter and its own Bluetooth host/transport path instead of Android's built-in Bluetooth audio pipeline.

> **v1.0.0 — first stable public release.** NSSC now supports all four implemented SSC mode profiles: Standard 44.1 kHz, Standard 48 kHz, HiFi 48 kHz and UHQ 96 kHz.

## Features

### Samsung Seamless Codec
- **Standard SSC 44.1 kHz / 16-bit**.
- **Standard SSC 48 kHz / 16-bit**.
- **SSC HiFi 48 kHz / 24-bit**.
- **SSC UHQ v2 96 kHz / 24-bit**.
- Capability-aware mode negotiation, including UHQ compatibility handling.
- Bitrate selection and stream-side handling for the supported modes.
- PCM conversion and resampling for common source formats.

### Music player
- Local music library with folder browsing and search.
- Playback queue, queue reordering, shuffle and folder-scoped playback.
- FLAC decoding and PCM resampling.
- Background playback, Android media-session and lock-screen controls.
- AVRCP command handling is implemented but remains experimental; earbud playback, track-skip and volume controls are not yet working reliably and are still being developed.
- Adjustable sleep timer.
- ReplayGain and standalone parametric equalizer (PEQ) preset import.
- Optional stereo DSP presets (crossfeed, width and bass shaping).
- Optional generic HRTF-style binaural virtual-speaker rendering with Studio, Natural, Cinema and Gaming angles; head tracking is not included, and the current renderer is analytical rather than a measured/personalised SOFA dataset.

### Bluetooth and maintenance
- External USB Bluetooth HCI adapter discovery and permission handling.
- Pairing, connection status and diagnostics.
- Manual update checking and GitHub issue feedback.

## Requirements

- Android 8.0 (API 26) or newer.
- USB host/OTG support and a compatible USB Bluetooth HCI adapter.
- Compatible Samsung Galaxy Buds that advertise the SSC vendor codec and the selected mode.
- The USB adapter must remain connected while listening.

NSSC Player uses the external USB adapter directly. The phone's internal Bluetooth controller is not supported by this project.

### Development-tested setup

Development and primary hardware testing have used a REDMAGIC 11S Pro, a Realtek RTL8761BU USB Bluetooth adapter (USB ID 0BDA:A728), and Galaxy Buds4 Pro. This does not guarantee compatibility with other phones, Android builds, adapters or earbud models. See [hardware compatibility](docs/HARDWARE_COMPAT.md).

## Install

1. Download the latest stable APK from [GitHub Releases](https://github.com/KattySaurus/NSSC-Player/releases).
2. Install the APK. Android may ask you to allow installs from your browser or file manager.
3. Connect the USB Bluetooth adapter using a suitable USB-C OTG adapter.
4. Open NSSC Player and grant USB access when prompted.
5. Put your supported Galaxy Buds into pairing mode.
6. Open the Bluetooth section, scan, then pair and connect.
7. Select the SSC mode you want to use and start playback.

If Android reports that the app cannot be installed as an update, the existing installation may have been signed with a different key. Back up anything important before uninstalling; uninstalling removes app-private settings and queue state.

## Known limitations

- A compatible external USB Bluetooth adapter is required; internal-phone Bluetooth is not supported.
- Adapter, phone and earbud compatibility is not universal. A device must advertise support for the selected SSC mode.
- The four selectable profiles are the SSC modes implemented by NSSC; they do not imply support for every possible proprietary codec extension or future SSC revision.
- Source fidelity depends on the decoder's actual PCM output. A 24-bit SSC transport mode cannot restore precision lost if a decoder supplies only 16-bit PCM.
- USB power, OTG behaviour and background-process policies vary by phone.
- Automated CI build and unit tests do not replace testing across Android devices and hardware combinations.

## Troubleshooting and feedback

Use the built-in diagnostics if adapter discovery, pairing or streaming fails. When [opening an issue](https://github.com/KattySaurus/NSSC-Player/issues), include the app version, Android device/OS, adapter model, selected SSC mode and relevant logs. Remove Bluetooth addresses, device serials and other personal identifiers from logs before posting them publicly.

## Licensing and project status

Original NSSC Player code is licensed under the MIT License; see [LICENSE](LICENSE). Third-party components retain their own licences and restrictions. **In particular, the included BTstack version is restricted to personal, non-commercial use.** That restriction means the complete bundled application cannot honestly be described as unrestricted, OSI-approved open-source software, and the MIT licence does not override it. See [third-party notices](THIRD_PARTY_NOTICES.md) before redistributing or using the bundled build commercially.

Credits to Qwen4-35B-A3B for doing part of the work and ChatGPT for doing the rest, couldn't have debugged this without them.

NSSC Player is an independent community project and is not affiliated with or endorsed by Samsung. Samsung, Galaxy Buds and Samsung Seamless Codec are trademarks or product names of their respective owners.

The app is provided as-is, without warranty.
