# Clean-room protocol spec: winpreexec + winhandler.exe

Derived **only** from the Java side in `dreamplay-repo` (read 2026-12-31):
`app/app/src/main/java/com/winlator/winhandler/{WinHandler,RequestCodes,GamepadHandler,MIDIHandler,MouseEventFlags,WinEnums,ProcessInfo,OnPreExecListener}.java`,
`core/Win32AppWorkarounds.java`, `core/WineUtils.java:114`,
`XServerDisplayActivity.java:985` (`getWineStartCommand`),
`app/app/src/main/assets/box64/default.box64rc:4,110,113`.
No binary was copied, inspected, or decompiled. Anything not provable from
that Java is marked **UNKNOWN** below and must be device-tested.

## Transport

- UDP, loopback only in practice. All multi-byte integers little-endian,
  written sequentially with **no alignment padding** (Java `ByteBuffer`
  `LITTLE_ENDIAN`).
- Java server (`WinHandler.start`) binds **7947** (`SERVER_PORT`), reuse-addr,
  receive buffer 64 bytes, send buffer 256 bytes. It records only the sender
  *port* of each datagram (`receivePacket.getPort()`), not the address.
- The in-Wine agent (winhandler.exe) listens on **7946** (`CLIENT_PORT`):
  Java sends unsolicited commands there. Replies that Java addresses to the
  *sender port* instead: `GET_GAMEPAD`, `PRE_EXEC` verdict, MIDI-in short
  messages. So a client that wants those must send from a socket it also
  receives on.
- MIDI-out data goes to a separate Java socket on **7950**.
- Java queues outbound actions and only drains the queue after it has
  received `INIT`; `mouseEvent`/`keyboardEvent`/gamepad-state/MIDI-in are
  additionally dropped before `INIT`. Therefore the agent **must send
  `INIT` (code 1, 1-byte datagram) to 7947 on startup** or nothing flows.
- Framing is inconsistent in the original Java and is reproduced exactly:
  some messages carry an int32 payload-length after the code, some carry a
  string length, some neither. Two messages (`OPEN_URL`,
  `GET_EXECUTABLE_PATH` reply, `PRE_EXEC`) send a header datagram
  `[code][int32 length]` followed by a **second datagram** containing only
  the payload bytes; Java blocks receiving that second datagram from any
  sender (no source check). A clean-room client must send the two datagrams
  back-to-back from the same socket.
- Java string encoding is mostly the platform default charset
  (`String.getBytes()` / `new String(bytes)`), except `PRE_EXEC` payload
  (UTF-8) and `GET_EXECUTABLE_PATH` reply payload (UTF-16LE). On Android
  the default is UTF-8; clients should send UTF-8/ANSI-compatible bytes.

## Request codes (RequestCodes.java, exhaustive)

| Code | Name | Direction |
|---:|---|---|
| 0 | EXIT | never sent/handled by Java — reserved, semantics UNKNOWN |
| 1 | INIT | agent → Java |
| 2 | EXEC | Java → agent (7946) |
| 3 | KILL_PROCESS | Java → agent |
| 4 | LIST_PROCESSES | Java → agent; agent replies GET_PROCESS ×N |
| 5 | GET_PROCESS | agent → Java |
| 6 | SET_PROCESS_AFFINITY | Java → agent |
| 7 | MOUSE_EVENT | Java → agent; agent may reply CURSOR_POS_FEEDBACK |
| 8 | GET_GAMEPAD | agent → Java; Java replies same code to sender port |
| 9 | GET_GAMEPAD_STATE | Java → gamepad client ports |
| 10 | RELEASE_GAMEPAD | agent → Java |
| 11 | KEYBOARD_EVENT | Java → agent |
| 12 | BRING_TO_FRONT | Java → agent |
| 13 | CURSOR_POS_FEEDBACK | agent → Java |
| 14 | SET_CLIPBOARD_DATA | Java → agent |
| 15 | OPEN_URL | agent → Java (+ payload datagram) |
| 16 | MIDI_OPEN | agent → Java |
| 17 | MIDI_CLOSE | agent → Java |
| 18 | SHOW_DESKTOP | Java → agent |
| 19 | SET_GAMEPAD_STATE | agent → Java (rumble) |
| 20 | SHOW_WINDOW | Java → agent |
| 21 | GET_EXECUTABLE_PATH | Java → agent; agent replies same code + payload datagram |
| 22 | PRE_EXEC | winpreexec → Java (+ payload datagram); Java replies 1 verdict byte to sender port |

## Message layouts (offset: type, all LE)

### Agent → Java (to 7947 unless noted)

- **INIT (1)**: `[0:u8=1]` only. Sets `initReceived`, unblocks send queue.
- **GET_PROCESS (5)**, one datagram per process, ≤64 B:
  `[0:u8=5][1:i32 skipped by Java — presumed payload length 53][5:i16 numProcesses][7:i16 index][9:i32 pid][13:i64 memoryUsage][21:i32 affinityMask][25:u8 wow64 (1=yes)][26:32 bytes NUL-padded ANSI name]`
  Total 58 bytes. Java reads name up to first NUL. `index`/`numProcesses`
  drive the task-manager list; a reply to LIST_PROCESSES with zero
  processes is signalled Java-side only on send failure, so the agent
  should send at least the processes it finds (empty-list behaviour
  UNKNOWN).
- **GET_GAMEPAD (8)**: `[0:u8=8]`; sender port is registered as a gamepad
  client if any pad is connected, deregistered if none. Reply below.
- **RELEASE_GAMEPAD (10)**: `[0:u8=10]`; deregisters sender port.
- **CURSOR_POS_FEEDBACK (13)**: `[0:u8=13][1:i16 x][3:i16 y]` — absolute
  cursor position after a MOUSE_EVENT with feedback byte = 1.
- **OPEN_URL (15)**: `[0:u8=15][1:i32 length]`, then payload datagram of
  `length` bytes, default charset. Java opens it as an Android intent.
  This is the `/url` browser-handler mode (see launch contract).
- **MIDI_OPEN (16)**: `[0:u8=16][1:u8 isMidiOut]`. `1` = guest MIDI-out:
  Java opens its synth and listens on 7950 for data (below). `0` = guest
  MIDI-in: sender port is registered for MIDI-in short messages.
- **MIDI_CLOSE (17)**: `[0:u8=17]`.
- **SET_GAMEPAD_STATE (19)** (rumble): `[0:u8=19][1:u8 slot 0..3][2:i32 leftMotor][6:i32 rightMotor][10:i32 durationMs]`.
- **GET_EXECUTABLE_PATH reply (21)**: `[0:u8=21][1:i32 length]`, then
  payload datagram of `length` bytes **UTF-16LE** (a DOS path; Java waits
  ≤2000 ms). Length 0 = not found, no second datagram.
- **PRE_EXEC (22)**: `[0:u8=22][1:i32 length]`, then payload datagram of
  `length` bytes **UTF-8 DOS path** of the executable about to run. Java
  replies to the sender port with a **1-byte datagram**: `1` = should-exit
  (a workaround substituted another executable; do not launch the
  original), `0` = proceed. Length 0 ⇒ verdict 0.
- **MIDI-out data (to 7950, no code byte)**: `[0:u8 isShort][1:u8 status][2:u8 param1][3:u8 param2]`
  in a ≤16-byte datagram. Java reads `isShort==1` but processes the 3
  bytes regardless; status high nibble selects note on/off, key pressure,
  control/program change, pitch bend (`param1 + (param2<<7)`).

### Java → agent (to 7946 unless noted)

- **EXEC (2)**: `[0:u8=2][1:i32 filenameLen][5:filename][i32 paramsLen][params]`
  (default charset; paramsLen 0 if none). No total-length field. Java's
  256-byte send buffer overflows (exception in queue thread) if
  filename+params > 246 bytes — agent need not handle longer.
- **KILL_PROCESS (3)**: `[0:u8=3][1:i32 nameLen ≤247][5:name][i32 pid]`.
  Name may be empty (len 0) when pid is given; pid 0 when name is given.
- **LIST_PROCESSES (4)**: `[0:u8=4][1:i32=0]`. Reply: GET_PROCESS ×N.
- **SET_PROCESS_AFFINITY (6)**: `[0:u8=6][1:i32 total=9+nameLen][5:i32 pid][9:i32 affinityMask][13:u8 nameLen][14:name]`.
  pid 0 + name, or pid + nameLen 0.
- **MOUSE_EVENT (7)**: `[0:u8=7][1:i32=10][5:i32 flags][9:i16 dx][11:i16 dy][13:i16 wheelDelta][15:u8 cursorFeedback]`.
  Flags are Win32 `MOUSEEVENTF_*` values (`MouseEventFlags.java`:
  MOVE 0x0001, LEFTDOWN 0x0002, LEFTUP 0x0004, RIGHTDOWN 0x0008,
  RIGHTUP 0x0010, MIDDLEDOWN 0x0020, MIDDLEUP 0x0040, XDOWN 0x0080,
  XUP 0x0100, WHEEL 0x0800, VIRTUALDESK 0x4000, ABSOLUTE 0x8000).
  Feedback byte is 1 exactly when MOVE is set; agent should then reply
  CURSOR_POS_FEEDBACK with the new absolute position.
- **GET_GAMEPAD reply (8, to sender port)**: `[0:u8=8]` then 4 slots at
  fixed 60-byte stride starting offset 1 (slot *i* at `1+60i`):
  `[u8 present][u8 buttonCount][u8 axisMode][u8 vibration][i16 vendorId][i16 productId][u8 nameLen ≤48][name bytes]`.
  Empty slot: present/buttonCount/axisMode/vibration/vid/pid/nameLen all 0
  (9 bytes written; remaining stride bytes are **stale buffer content in
  the original Java** — a clean-room reader must not read past nameLen).
  Packet length is variable: it ends after the last slot's written bytes,
  so it can be as short as 190 bytes. buttonCount/axisMode: XInput mapper
  ⇒ 10 buttons, axisMode 1 (X/Y/RX/RY/Z/RZ); standard ⇒ 12, axisMode 0
  (X/Y/Z/RZ).
- **GET_GAMEPAD_STATE (9, to registered client ports)**:
  `[0:u8=9][1:u8 slot]` then, XInput mode:
  `[i16 buttons][u8 povHat][i16 thumbLX][i16 thumbLY][i16 thumbRX][i16 thumbRY][i16 triggerL][i16 triggerR]` (17 B total);
  standard mode: `[i16 buttons][u8 povHat][i16 thumbLX][i16 thumbLY][i16 thumbRX][i16 thumbRY]`
  (13 B total, triggers folded into button bits). Axis values are
  `float * 32767` truncated to i16. Sent on change only, and only after
  INIT with ≥1 registered client.
- **KEYBOARD_EVENT (11)**: `[0:u8=11][1:u8 vkey][2:i32 flags]`.
  vkey is a Win32 virtual-key code; flags semantics are not defined in
  Java (presumed `KEYEVENTF_*`: EXTENDEDKEY 0x0001, KEYUP 0x0002 —
  **UNKNOWN**, device-test).
- **BRING_TO_FRONT (12)**: `[0:u8=12][1:i32 nameLen ≤242][5:name][i64 windowHandle]`.
  Handle may be 0 (resolve by process name) — resolution rule UNKNOWN.
- **SET_CLIPBOARD_DATA (14)**: `[0:u8=14][1:i32 len ≤251][5:bytes]`
  (default charset, truncated by Java at 251 bytes).
- **SHOW_DESKTOP (18)**: `[0:u8=18][1:i32=0]`.
- **SHOW_WINDOW (20)**: `[0:u8=20][1:i64 windowHandle][9:i32 nCmdShow]`
  (`WinEnums` = Win32 `SW_*` values 0..11).
- **GET_EXECUTABLE_PATH request (21)**: `[0:u8=21][1:i32 pid]`. Reply as
  above within Java's 2000 ms wait.
- **MIDI-in short message (to MIDI_OPEN isMidiOut=0 sender ports)**:
  8-byte datagram, `[0:u8 status|channel][1:u8 param1][2:u8 param2]`,
  bytes 3..7 zero. No code byte — distinguishable only by port/context.

## Launch contracts (from Java, not from the binaries)

- **winhandler.exe** is the first guest process:
  `C:\windows\winhandler.exe /dir <dosDir> "<filename>"<execArgs>`
  (default target `wfm.exe` in `C:\windows`; a `.lnk`/shortcut path is
  passed quoted without `/dir`). So it must: parse optional `/dir <dir>`,
  launch the quoted target with trailing args in that directory, then stay
  resident as the UDP agent above. It is also registered as the Wine
  browser handler: `C:\windows\winhandler.exe /url` with the URL appended
  by Wine (`WineUtils.java:114`); in that mode it forwards the URL via
  OPEN_URL and exits (exact argv shape from Wine is UNKNOWN).
- **winpreexec** is named by the `WINPREEXEC=winpreexec` environment
  variable set per-app in `default.box64rc` (steam.exe, CNC3.exe,
  Launcher.exe — exactly the apps with `PreExecWorkaround`s in
  `Win32AppWorkarounds.java`). Inference (marked as such): Wine/box64
  invokes `winpreexec <dosPath>` before executing a guest binary; it asks
  Java via PRE_EXEC and its exit status tells the caller whether to
  proceed. The Java verdict byte is literally named `shouldExit`, so
  exit code = verdict (1 = abort original launch) is the only reading
  consistent with the workaround code (e.g. `launcher.exe` substitutes a
  different exe via EXEC and returns true; `cnc3.exe`/`steam.exe` do a
  side effect and return false). **The argv shape and exit-code contract
  are not provable from Java and are the #1 device-test item.** If no
  Java server answers, winpreexec must fail open (exit 0) so games still
  launch — a design decision, not observed behaviour.

## Known Java-side quirks a rebuild must tolerate

1. Send buffer 256 B / receive buffer 64 B: oversize Java→agent strings
   are truncated per-message (caps above) or throw (EXEC).
2. GET_GAMEPAD stride padding contains stale bytes; packet length varies.
3. Payload datagrams (OPEN_URL/PRE_EXEC/GET_EXECUTABLE_PATH) are accepted
   from any sender; lengths are trusted (`new byte[requestLength]`).
4. `getExecutablePath` races: a single shared callback, 2000 ms timeout,
   empty string on timeout/send-failure.
5. MIDI-in datagram is always 8 bytes with a zero tail; MIDI-out
   `isShort` byte is read but ignored.
6. No authentication, no sequence numbers, no retransmission: UDP loss =
   lost command. Loopback-only assumption throughout.
