/*
 * protocol.h - clean-room wire constants for the DreamPlay/Winlator
 * winhandler UDP protocol. Original code (MIT), derived only from the
 * Java side; see ../SPEC.md for layouts, direction and unknowns.
 */
#ifndef WINHANDLER_PROTOCOL_H
#define WINHANDLER_PROTOCOL_H

#include <stddef.h>
#include <stdint.h>
#include <string.h>

#define WH_SERVER_PORT 7947 /* Java WinHandler listens here */
#define WH_CLIENT_PORT 7946 /* in-Wine agent (winhandler.exe) listens here */
#define WH_MIDI_DATA_PORT 7950 /* Java MIDI-out data socket */

enum wh_code {
    WH_EXIT = 0,               /* reserved; never used by Java */
    WH_INIT = 1,               /* agent -> Java */
    WH_EXEC = 2,               /* Java -> agent */
    WH_KILL_PROCESS = 3,       /* Java -> agent */
    WH_LIST_PROCESSES = 4,     /* Java -> agent */
    WH_GET_PROCESS = 5,        /* agent -> Java, one per process */
    WH_SET_PROCESS_AFFINITY = 6,
    WH_MOUSE_EVENT = 7,
    WH_GET_GAMEPAD = 8,        /* agent -> Java, reply same code */
    WH_GET_GAMEPAD_STATE = 9,  /* Java -> gamepad clients */
    WH_RELEASE_GAMEPAD = 10,   /* agent -> Java */
    WH_KEYBOARD_EVENT = 11,
    WH_BRING_TO_FRONT = 12,
    WH_CURSOR_POS_FEEDBACK = 13, /* agent -> Java */
    WH_SET_CLIPBOARD_DATA = 14,
    WH_OPEN_URL = 15,          /* agent -> Java + payload datagram */
    WH_MIDI_OPEN = 16,
    WH_MIDI_CLOSE = 17,
    WH_SHOW_DESKTOP = 18,
    WH_SET_GAMEPAD_STATE = 19, /* agent -> Java (rumble) */
    WH_SHOW_WINDOW = 20,
    WH_GET_EXECUTABLE_PATH = 21, /* both directions */
    WH_PRE_EXEC = 22           /* winpreexec -> Java + payload datagram */
};

/* Win32 MOUSEEVENTF_* values, as used by MouseEventFlags.java. */
enum wh_mouse_flags {
    WH_MOUSE_MOVE = 0x0001, WH_MOUSE_LEFTDOWN = 0x0002,
    WH_MOUSE_LEFTUP = 0x0004, WH_MOUSE_RIGHTDOWN = 0x0008,
    WH_MOUSE_RIGHTUP = 0x0010, WH_MOUSE_MIDDLEDOWN = 0x0020,
    WH_MOUSE_MIDDLEUP = 0x0040, WH_MOUSE_XDOWN = 0x0080,
    WH_MOUSE_XUP = 0x0100, WH_MOUSE_WHEEL = 0x0800,
    WH_MOUSE_VIRTUALDESK = 0x4000, WH_MOUSE_ABSOLUTE = 0x8000
};

/* Little-endian field access; the wire format has no padding. */
static inline void wh_put_u8(uint8_t *p, unsigned v) { p[0] = (uint8_t)v; }
static inline void wh_put_i16(uint8_t *p, int v) {
    uint16_t u = (uint16_t)v;
    p[0] = (uint8_t)u; p[1] = (uint8_t)(u >> 8);
}
static inline void wh_put_i32(uint8_t *p, int32_t v) {
    uint32_t u = (uint32_t)v;
    for (int i = 0; i < 4; i++) p[i] = (uint8_t)(u >> (8 * i));
}
static inline void wh_put_i64(uint8_t *p, int64_t v) {
    uint64_t u = (uint64_t)v;
    for (int i = 0; i < 8; i++) p[i] = (uint8_t)(u >> (8 * i));
}
static inline int wh_get_i16(const uint8_t *p) {
    return (int)(int16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
}
static inline int32_t wh_get_i32(const uint8_t *p) {
    uint32_t u = 0;
    for (int i = 3; i >= 0; i--) u = (u << 8) | p[i];
    return (int32_t)u;
}
static inline int64_t wh_get_i64(const uint8_t *p) {
    uint64_t u = 0;
    for (int i = 7; i >= 0; i--) u = (u << 8) | p[i];
    return (int64_t)u;
}

#endif
