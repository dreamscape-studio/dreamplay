/* winhandler_core.c - see winhandler_core.h and ../SPEC.md. MIT. */
#include "winhandler_core.h"

/* Copy a length-prefixed wire string into a NUL-terminated buffer.
 * Returns bytes consumed (4 + length) or -1 if it does not fit. */
static int read_string(const uint8_t *data, size_t length, size_t offset,
                       char *out, size_t capacity) {
    if (offset + 4 > length) return -1;
    int32_t count = wh_get_i32(data + offset);
    if (count < 0 || offset + 4 + (size_t)count > length ||
        (size_t)count >= capacity)
        return -1;
    memcpy(out, data + offset + 4, (size_t)count);
    out[count] = '\0';
    return 4 + (int)count;
}

static void send_get_process(const wh_backend *b, const wh_process *proc,
                             int index, int count) {
    uint8_t msg[58];
    memset(msg, 0, sizeof(msg));
    wh_put_u8(msg, WH_GET_PROCESS);
    wh_put_i32(msg + 1, 53); /* field Java skips; presumed payload length */
    wh_put_i16(msg + 5, count);
    wh_put_i16(msg + 7, index);
    wh_put_i32(msg + 9, proc->pid);
    wh_put_i64(msg + 13, proc->memory_usage);
    wh_put_i32(msg + 21, proc->affinity_mask);
    wh_put_u8(msg + 25, proc->wow64 ? 1 : 0);
    size_t name_len = strlen(proc->name);
    if (name_len > WH_PROCESS_NAME_LEN) name_len = WH_PROCESS_NAME_LEN;
    memcpy(msg + 26, proc->name, name_len);
    b->send(b->ctx, msg, sizeof(msg));
}

int wh_dispatch(const wh_backend *b, const uint8_t *data, size_t length) {
    if (!b || !data || length < 1) return -1;
    char name[256], extra[256];
    int used;
    switch (data[0]) {
    case WH_EXEC:
        used = read_string(data, length, 1, name, sizeof(name));
        if (used < 0 ||
            read_string(data, length, 1 + (size_t)used, extra,
                        sizeof(extra)) < 0)
            return -1;
        if (b->exec) b->exec(b->ctx, name, extra);
        return 0;
    case WH_KILL_PROCESS:
        used = read_string(data, length, 1, name, sizeof(name));
        if (used < 0 || 1 + (size_t)used + 4 > length) return -1;
        if (b->kill_process)
            b->kill_process(b->ctx, name, wh_get_i32(data + 1 + used));
        return 0;
    case WH_LIST_PROCESSES: {
        if (length < 5 || !b->list_processes || !b->send) return -1;
        static wh_process processes[WH_MAX_PROCESSES];
        int count = b->list_processes(b->ctx, processes, WH_MAX_PROCESSES);
        if (count < 0) count = 0;
        if (count > WH_MAX_PROCESSES) count = WH_MAX_PROCESSES;
        for (int i = 0; i < count; i++)
            send_get_process(b, &processes[i], i, count);
        return 0;
    }
    case WH_SET_PROCESS_AFFINITY: {
        /* [code][i32 total][i32 pid][i32 mask][u8 nameLen][name] */
        if (length < 14) return -1;
        size_t name_len = data[13];
        if (14 + name_len > length || name_len >= sizeof(name)) return -1;
        memcpy(name, data + 14, name_len);
        name[name_len] = '\0';
        if (b->set_affinity)
            b->set_affinity(b->ctx, wh_get_i32(data + 5),
                            wh_get_i32(data + 9), name);
        return 0;
    }
    case WH_MOUSE_EVENT: {
        if (length < 16) return -1;
        int feedback = data[15] != 0, cursor_x = 0, cursor_y = 0;
        if (b->mouse_event)
            b->mouse_event(b->ctx, wh_get_i32(data + 5),
                           wh_get_i16(data + 9), wh_get_i16(data + 11),
                           wh_get_i16(data + 13), feedback,
                           &cursor_x, &cursor_y);
        if (feedback && b->send)
            wh_send_cursor_feedback(b->send, b->ctx, cursor_x, cursor_y);
        return 0;
    }
    case WH_KEYBOARD_EVENT:
        if (length < 6) return -1;
        if (b->keyboard_event)
            b->keyboard_event(b->ctx, data[1], wh_get_i32(data + 2));
        return 0;
    case WH_BRING_TO_FRONT:
        used = read_string(data, length, 1, name, sizeof(name));
        if (used < 0 || 1 + (size_t)used + 8 > length) return -1;
        if (b->bring_to_front)
            b->bring_to_front(b->ctx, name,
                              wh_get_i64(data + 1 + used));
        return 0;
    case WH_SET_CLIPBOARD_DATA: {
        if (length < 5) return -1;
        int32_t count = wh_get_i32(data + 1);
        if (count < 0 || 5 + (size_t)count > length) return -1;
        if (b->set_clipboard)
            b->set_clipboard(b->ctx, data + 5, (size_t)count);
        return 0;
    }
    case WH_SHOW_DESKTOP:
        if (b->show_desktop) b->show_desktop(b->ctx);
        return 0;
    case WH_SHOW_WINDOW:
        if (length < 13) return -1;
        if (b->show_window)
            b->show_window(b->ctx, wh_get_i64(data + 1),
                           wh_get_i32(data + 9));
        return 0;
    case WH_GET_EXECUTABLE_PATH: {
        if (length < 5 || !b->send) return -1;
        uint8_t path[1024];
        size_t path_len = b->get_executable_path
            ? b->get_executable_path(b->ctx, wh_get_i32(data + 1),
                                     path, sizeof(path))
            : 0;
        if (path_len > sizeof(path)) path_len = sizeof(path);
        uint8_t header[5];
        wh_put_u8(header, WH_GET_EXECUTABLE_PATH);
        wh_put_i32(header + 1, (int32_t)path_len);
        b->send(b->ctx, header, sizeof(header));
        if (path_len > 0) b->send(b->ctx, path, path_len);
        return 0;
    }
    default:
        return -1;
    }
}

static void send_simple(wh_send_fn send, void *ctx, uint8_t code) {
    send(ctx, &code, 1);
}

void wh_send_init(wh_send_fn send, void *ctx) {
    send_simple(send, ctx, WH_INIT);
}
void wh_send_get_gamepad(wh_send_fn send, void *ctx) {
    send_simple(send, ctx, WH_GET_GAMEPAD);
}
void wh_send_release_gamepad(wh_send_fn send, void *ctx) {
    send_simple(send, ctx, WH_RELEASE_GAMEPAD);
}
void wh_send_midi_close(wh_send_fn send, void *ctx) {
    send_simple(send, ctx, WH_MIDI_CLOSE);
}

void wh_send_cursor_feedback(wh_send_fn send, void *ctx, int x, int y) {
    uint8_t msg[5];
    wh_put_u8(msg, WH_CURSOR_POS_FEEDBACK);
    wh_put_i16(msg + 1, x);
    wh_put_i16(msg + 3, y);
    send(ctx, msg, sizeof(msg));
}

void wh_send_open_url(wh_send_fn send, void *ctx, const char *url) {
    uint8_t header[5];
    wh_put_u8(header, WH_OPEN_URL);
    wh_put_i32(header + 1, (int32_t)strlen(url));
    send(ctx, header, sizeof(header));
    send(ctx, (const uint8_t *)url, strlen(url));
}

void wh_send_midi_open(wh_send_fn send, void *ctx, int is_midi_out) {
    uint8_t msg[2] = {WH_MIDI_OPEN, (uint8_t)(is_midi_out ? 1 : 0)};
    send(ctx, msg, sizeof(msg));
}

void wh_send_gamepad_rumble(wh_send_fn send, void *ctx, unsigned slot,
                            int32_t left_motor, int32_t right_motor,
                            int32_t duration_ms) {
    uint8_t msg[14];
    wh_put_u8(msg, WH_SET_GAMEPAD_STATE);
    wh_put_u8(msg + 1, slot);
    wh_put_i32(msg + 2, left_motor);
    wh_put_i32(msg + 6, right_motor);
    wh_put_i32(msg + 10, duration_ms);
    send(ctx, msg, sizeof(msg));
}

void wh_send_midi_out(wh_send_fn send, void *ctx, uint8_t status,
                      uint8_t param1, uint8_t param2) {
    uint8_t msg[4] = {1, status, param1, param2}; /* isShort=1 */
    send(ctx, msg, sizeof(msg));
}

int wh_parse_gamepad_reply(const uint8_t *data, size_t length,
                           wh_gamepad_slot slots[WH_GAMEPAD_SLOTS]) {
    if (!data || length < 1 || data[0] != WH_GET_GAMEPAD) return 0;
    int parsed = 0;
    for (int i = 0; i < WH_GAMEPAD_SLOTS; i++) {
        size_t offset = 1 + (size_t)i * WH_GAMEPAD_SLOT_STRIDE;
        if (offset + 9 > length) break;
        const uint8_t *slot = data + offset;
        wh_gamepad_slot *out = &slots[i];
        memset(out, 0, sizeof(*out));
        out->present = slot[0] != 0;
        out->button_count = slot[1];
        out->axis_mode = slot[2];
        out->vibration = slot[3];
        out->vendor_id = wh_get_i16(slot + 4) & 0xffff;
        out->product_id = wh_get_i16(slot + 6) & 0xffff;
        size_t name_len = slot[8];
        if (name_len > 48) name_len = 48;
        if (offset + 9 + name_len > length)
            name_len = length - (offset + 9);
        memcpy(out->name, slot + 9, name_len);
        out->name[name_len] = '\0';
        parsed++;
    }
    return parsed;
}

int wh_parse_gamepad_state(const uint8_t *data, size_t length, int xinput,
                           wh_gamepad_state *out) {
    size_t needed = xinput ? 17 : 13;
    if (!data || !out || length < needed ||
        data[0] != WH_GET_GAMEPAD_STATE)
        return -1;
    memset(out, 0, sizeof(*out));
    out->slot = data[1];
    out->buttons = wh_get_i16(data + 2) & 0xffff;
    out->pov_hat = data[4];
    out->thumb_lx = wh_get_i16(data + 5);
    out->thumb_ly = wh_get_i16(data + 7);
    out->thumb_rx = wh_get_i16(data + 9);
    out->thumb_ry = wh_get_i16(data + 11);
    if (xinput) {
        out->trigger_l = wh_get_i16(data + 13);
        out->trigger_r = wh_get_i16(data + 15);
    }
    return 0;
}
