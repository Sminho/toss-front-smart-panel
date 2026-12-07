# Card reader (SP) protocol notes — Toss Front PLF01WH on LineageOS 23.2

Verified experimentally on the device (2026-12-06) by analysing the stock
firmware in `C:\toss\RKDevTool_Release_v2.96\Output\super.img` and probing
the live terminal over ADB. **Detection only**: this app intentionally does
not read, store, or display payment card numbers / track data. The demo app
only needs a card-present event to play its payment animation.

## Hardware path

- Secure peripheral (SP, LiteOS coprocessor) link is UART **ttyS3**
  (RK3399 `ff1b0000.serial`), exposed in stock firmware as `/dev/ttyMT1`
  (symlink created by stock vendor init; not present under Lineage).
- Kernel sunmi base driver (`/sys/class/sunmi/base/`) exposes:
  `sp_event`, `sp_misc`, `sp_reset`, `sp_buzzer`, `ap_pm_status`, `version`
  (V2.0.9 in the LineageOS 20 kernel). There is **no `sp_wakeup` node** in
  this driver version, and no SunmiPayHardwareService on the GSI system.
- SELinux (Enforcing) blocks normal apps from `serial_device` and from the
  sunmi sysfs nodes. A root helper (Magisk) must first add live policy
  rules, e.g.:

  ```
  magiskpolicy --live "allow magisk sysfs file { read open getattr write }"
  magiskpolicy --live "allow magisk serial_device chr_file { read write open getattr }"
  ```

## Link parameters

- Baud **921600**, raw 8N1, no flow control (model default in libbase;
  also the fallback when `ro.sunmi.devicecode` is absent).
- Wake the SP by writing `1` to `/sys/class/sunmi/base/sp_reset`;
  `sp_event` then transitions `0 -> 1` when the SP is ready.
- Handshake: host sends byte `Q` (0x51), SP replies `A` (0x41).
  (`D`/`A` is the bootloader variant.)

## Frame format

```
[0]    0xDE sync
[1]    seq        (starts at 0 after handshake, increments per frame)
[2]    cmdHi
[3]    cmdLo
[4..5] payload length, little-endian u16
[6..]  payload
[last] checksum = XOR of all preceding bytes
```

Total frame size = payload length + 7.

Verified commands (cmdHi cmdLo):

| Command | Bytes | Payload |
|---|---|---|
| GetEvent | `91 11` | `01 04 <param32 LE>` |
| SmartCardPoll | `12 02` | `01 <len16> <string+NUL>` |
| SmartCardGetCardStatus | `12 0A` | `01 <len16> <string+NUL>` |
| MagStripRead | `12 01` | `03 <len16=4><int32 LE> x3` (79, 40, 107) |
| SmartCardActive | `12 03` | `02 <len16> <string+NUL> 04 <int32>` |
| WakeupSource set | `11 0A` | `02 <len16> "WAKE_SOURCE\0" <len16> <value\0>` (values `icc_on`, `msr_on`, `key_on`) |
| Init query | `11 01` | empty |

Device-id strings (from stock `n0.a` enum): IC card = `SCC0`,
NFC = `SCCL0`, magnetic = `MAG`, SAM = `SAM0`.

## Observed responses

- Every valid frame gets a framed ACK echoing seq + cmd, e.g.
  `DE 00 12 0A 08 00 00 01 04 00 00 00 00 00 CB`.
- Poll (`12 02`, arg `SCC0`) response payload ends with
  `1f d1 ff ff` = signed -12001 (`CARD_ERR_NOCARD` in stock error table).
- GetCardStatus (`12 0A`, arg `SCC0`) response payload word
  (payload bytes 4-7) is the presence signal, confirmed by A/B test:
  - card inserted: `00 00 00 00`
  - card removed: `1f d1 ff ff` = -12001 (`CARD_ERR_NOCARD`)
- MagStripRead (`12 01`) is a *polling* command: it returns immediately with
  the currently latched swipe result instead of blocking for a swipe. The
  response payload is TLV-like: `01 07` then 7 fields
  (`<len16 LE><value>`), alternating int32 status / variable track data.
  - no swipe: fixed payload length 32, return field = 0,
    field lengths `[4, 4, 0, 4, 0, 4, 0]`
  - swipe read: return field != 0 (bit 24 set when track 1 is absent) and
    payload length > 32 with non-zero track field lengths
  - confirmed experimentally: repeated polling while swiping produced
    multiple hit responses (return != 0, payload 46-173 bytes); identical
    control runs without swiping always returned the fixed 32-byte zero
    response. The int32 argument encoding matters — bytes must be decimal
    79/40/107 (beware shell `printf` octal escapes: `\117`/`\050`/`\153`).
- `sp_event` sysfs read returns `1` when the SP is ready/alive; it did not
  change on IC insert/remove in passive polling. The `spevent-eint` IRQ
  count in `/proc/interrupts` also did not change on insert/remove cycles
  when wake sources had not been armed through the SP protocol.

## Integration plan (bypass, no SunmiPayHardwareService)

1. Magisk root helper (module service script):
   - apply the magiskpolicy rules above,
   - reset SP, wait until `sp_event == 1`, set 921600 raw on `/dev/ttyS3`,
   - `Q` handshake, send WakeupSource frames (seq 0,1,2),
   - loop SmartCardPoll/GetCardStatus frames with incrementing seq,
   - when a present-result is observed, broadcast
     `com.minho.tossfacewake.CARD_DETECTED` (extra `method`) and debounce.
2. App: `MainActivity` already registers a receiver for that action and
   starts the demo processing screen when it fires while waiting.
   Manual gestures (drag card down = IC insert, drag right = MS swipe)
   and keyboard-wedge bursts also trigger the same path as fallback.
