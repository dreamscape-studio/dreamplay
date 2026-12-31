/*
 * winhandler_core.h - portable clean-room core of winhandler.exe.
 * Original code (MIT). The core parses Java -> agent commands and
 * encodes agent -> Java messages exactly as ../SPEC.md describes;
 * all OS work is delegated to a backend (Win32 in production, a
 * recording fake in tests). No sockets in here.
 */
#ifndef WINHANDLER_CORE_H
#define WINHANDLER_CORE_H

#include "protocol.h"

#define WH_MAX_PROCESSES 256
#define WH_PROCESS_NAME_LEN 32 /* fixed field in GET_PROCESS */
#define WH_GAMEPAD_SLOTS 4
#define WH_GAMEPAD_SLOT_STRIDE 60

typedef struct {
    int32_t pid;
    int64_t memory_usage;
    int32_t affinity_mask;
    int wow64;
    char name[WH_PROCESS_NAME_LEN]; /* NUL-padded on the wire */
} wh_process;

/* Sends one datagram toward the Java server (7947). */
typedef void (*wh_send_fn)(void *ctx, const uint8_t *data, size_t length);

typedef struct {
    void *ctx;
    wh_send_fn send; /* replies (GET_PROCESS, cursor, exe path) */
    void (*exec)(void *ctx, const char *filename, const char *parameters);
    void (*kill_process)(void *ctx, const char *name, int32_t pid);
    /* Fill out[0..max), return count. */
    int (*list_processes)(void *ctx, wh_process *out, int max);
    void (*set_affinity)(void *ctx, int32_t pid, int32_t mask,
                         const char *name);
    /* If feedback is set, store the new absolute cursor position. */
    void (*mouse_event)(void *ctx, int32_t flags, int dx, int dy,
                        int wheel_delta, int feedback,
                        int *cursor_x, int *cursor_y);
    void (*keyboard_event)(void *ctx, unsigned vkey, int32_t flags);
    void (*bring_to_front)(void *ctx, const char *name, int64_t handle);
    void (*set_clipboard)(void *ctx, const uint8_t *data, size_t length);
    void (*show_desktop)(void *ctx);
    void (*show_window)(void *ctx, int64_t handle, int32_t cmd_show);
    /* Write UTF-16LE path bytes into out, return byte length (0=none). */
    size_t (*get_executable_path)(void *ctx, int32_t pid,
                                  uint8_t *out, size_t capacity);
} wh_backend;

/* Dispatch one Java -> agent datagram. Returns 0 if handled,
 * -1 if malformed or an unknown/unsupported code. String arguments
 * handed to the backend are NUL-terminated copies valid only for
 * the duration of the callback. */
int wh_dispatch(const wh_backend *backend, const uint8_t *data, size_t length);

/* Agent -> Java encoders; each emits via send(). */
void wh_send_init(wh_send_fn send, void *ctx);
void wh_send_cursor_feedback(wh_send_fn send, void *ctx, int x, int y);
void wh_send_open_url(wh_send_fn send, void *ctx, const char *url);
void wh_send_midi_open(wh_send_fn send, void *ctx, int is_midi_out);
void wh_send_midi_close(wh_send_fn send, void *ctx);
void wh_send_get_gamepad(wh_send_fn send, void *ctx);
void wh_send_release_gamepad(wh_send_fn send, void *ctx);
void wh_send_gamepad_rumble(wh_send_fn send, void *ctx, unsigned slot,
                            int32_t left_motor, int32_t right_motor,
                            int32_t duration_ms);
/* MIDI-out short message to WH_MIDI_DATA_PORT (no code byte). */
void wh_send_midi_out(wh_send_fn send, void *ctx, uint8_t status,
                      uint8_t param1, uint8_t param2);

/* Decoders for Java -> guest replies (consumed by guest input DLLs,
 * provided for completeness and tested against SPEC.md layouts). */
typedef struct {
    int present, button_count, axis_mode, vibration;
    int vendor_id, product_id;
    char name[49];
} wh_gamepad_slot;
/* Parse a GET_GAMEPAD reply; returns slot count parsed (0..4). */
int wh_parse_gamepad_reply(const uint8_t *data, size_t length,
                           wh_gamepad_slot slots[WH_GAMEPAD_SLOTS]);
typedef struct {
    unsigned slot;
    int buttons, pov_hat;
    int thumb_lx, thumb_ly, thumb_rx, thumb_ry;
    int trigger_l, trigger_r; /* XInput mode only, else 0 */
} wh_gamepad_state;
/* xinput != 0 selects the 17-byte layout, else 13-byte. 0 ok, -1 bad. */
int wh_parse_gamepad_state(const uint8_t *data, size_t length, int xinput,
                           wh_gamepad_state *out);

#endif
