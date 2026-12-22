# Hardware compatibility

Compatibility entries are based on configurations used during development. A working result with one phone and adapter does not guarantee compatibility with other hardware or firmware.

| Adapter | USB ID | Chipset | Status | Notes |
|---|---|---|---|---|
| Realtek USB Bluetooth adapter | 0BDA:A728 | RTL8761BU | Used during development | Legacy HCI-over-USB transport. Results may vary between adapter firmware revisions and phone USB-host implementations. |

No adapter serial numbers or Bluetooth device addresses are intentionally published here.

## Requirements and troubleshooting

- The phone must support USB host/OTG mode.
- Use a data-capable USB-C OTG adapter. Some hubs may need external power.
- Grant NSSC Player permission to access the USB device.
- Keep the adapter connected during pairing and playback.
- If the adapter is not detected, try reconnecting it, a different OTG adapter, or a powered USB hub.
- If pairing succeeds but SSC streaming does not, capture the app diagnostics and include a redacted log in a GitHub issue.

## Compatibility status

The project has primarily been exercised with a REDMAGIC 11S Pro, the Realtek RTL8761BU adapter above, and Galaxy Buds4 Pro. Other phone models, adapters and earbuds should be considered unverified until tested and reported with diagnostics.
