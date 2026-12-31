/* test_core.c - byte-exact tests for the winhandler core against
 * layouts hand-derived from the Java side (../SPEC.md). MIT. */
#include <stdio.h>
#include <string.h>
#include "../winhandler/winhandler_core.h"

static int failures, checks;
#define CHECK(cond) do { checks++; if (!(cond)) { \
    failures++; printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); } } while (0)

/* Recording backend + captured replies. */
static uint8_t sent[8][600];
static size_t sent_len[8];
static int sent_count;
static char last_exec[256], last_params[256], last_name[256];
static long last_a, last_b, last_c, last_d;

static void rec_send(void *ctx, const uint8_t *data, size_t length) {
    (void)ctx;
    if (sent_count < 8) {
        memcpy(sent[sent_count], data, length);
        sent_len[sent_count] = length;
        sent_count++;
    }
}
static void rec_exec(void *ctx, const char *f, const char *p) {
    (void)ctx; strcpy(last_exec, f); strcpy(last_params, p);
}
static void rec_kill(void *ctx, const char *n, int32_t pid) {
    (void)ctx; strcpy(last_name, n); last_a = pid;
}
static int rec_list(void *ctx, wh_process *out, int max) {
    (void)ctx; (void)max;
    memset(out, 0, 2 * sizeof(*out));
    out[0].pid = 4242; out[0].memory_usage = 0x0102030405LL;
    out[0].affinity_mask = 0xF0; out[0].wow64 = 1;
    strcpy(out[0].name, "game.exe");
    out[1].pid = 7; strcpy(out[1].name, "winhandler.exe");
    return 2;
}
static void rec_affinity(void *ctx, int32_t pid, int32_t mask,
                         const char *name) {
    (void)ctx; last_a = pid; last_b = mask; strcpy(last_name, name);
}
static void rec_mouse(void *ctx, int32_t flags, int dx, int dy, int wheel,
                      int feedback, int *cx, int *cy) {
    (void)ctx; last_a = flags; last_b = dx; last_c = dy; last_d = wheel;
    if (feedback) { *cx = 640; *cy = 360; }
}
static void rec_keyboard(void *ctx, unsigned vkey, int32_t flags) {
    (void)ctx; last_a = (long)vkey; last_b = flags;
}
static void rec_front(void *ctx, const char *name, int64_t handle) {
    (void)ctx; strcpy(last_name, name); last_a = (long)handle;
}
static void rec_clipboard(void *ctx, const uint8_t *data, size_t length) {
    (void)ctx; memcpy(last_name, data, length); last_name[length] = 0;
}
static void rec_desktop(void *ctx) { (void)ctx; last_a = 99; }
static void rec_window(void *ctx, int64_t handle, int32_t cmd) {
    (void)ctx; last_a = (long)handle; last_b = cmd;
}
static size_t rec_exe_path(void *ctx, int32_t pid, uint8_t *out,
                           size_t capacity) {
    (void)ctx; last_a = pid;
    const char *path = "C:\\game.exe"; /* emit as UTF-16LE */
    size_t n = strlen(path);
    if (2 * n > capacity) return 0;
    for (size_t i = 0; i < n; i++) { out[2*i] = (uint8_t)path[i]; out[2*i+1] = 0; }
    return 2 * n;
}

static wh_backend backend = {
    .send = rec_send, .exec = rec_exec, .kill_process = rec_kill,
    .list_processes = rec_list, .set_affinity = rec_affinity,
    .mouse_event = rec_mouse, .keyboard_event = rec_keyboard,
    .bring_to_front = rec_front, .set_clipboard = rec_clipboard,
    .show_desktop = rec_desktop, .show_window = rec_window,
    .get_executable_path = rec_exe_path,
};

static void reset(void) { sent_count = 0; last_a = last_b = last_c = last_d = 0;
                           last_name[0] = last_exec[0] = last_params[0] = 0; }

int main(void) {
    /* EXEC: [2][i32 8]"game.exe"[i32 3]"-x "  (Java WinHandler.exec) */
    reset();
    const uint8_t exec_msg[] = {2, 8,0,0,0, 'g','a','m','e','.','e','x','e',
                                3,0,0,0, '-','x',' '};
    CHECK(wh_dispatch(&backend, exec_msg, sizeof(exec_msg)) == 0);
    CHECK(strcmp(last_exec, "game.exe") == 0);
    CHECK(strcmp(last_params, "-x ") == 0);

    /* KILL_PROCESS by name + pid 0; and empty name + pid. */
    reset();
    const uint8_t kill_msg[] = {3, 4,0,0,0, 'a','.','e','x', 0,0,0,0};
    CHECK(wh_dispatch(&backend, kill_msg, sizeof(kill_msg)) == 0);
    CHECK(strcmp(last_name, "a.ex") == 0 && last_a == 0);
    const uint8_t kill_pid[] = {3, 0,0,0,0, 0x39,0x30,0,0}; /* pid 12345 */
    CHECK(wh_dispatch(&backend, kill_pid, sizeof(kill_pid)) == 0);
    CHECK(last_a == 12345);

    /* LIST_PROCESSES -> two GET_PROCESS datagrams, 58 bytes each,
     * fields at Java's offsets (code, skip4, i16 count, i16 index,
     * i32 pid, i64 mem, i32 affinity, u8 wow64, 32B name). */
    reset();
    const uint8_t list_msg[] = {4, 0,0,0,0};
    CHECK(wh_dispatch(&backend, list_msg, sizeof(list_msg)) == 0);
    CHECK(sent_count == 2 && sent_len[0] == 58 && sent_len[1] == 58);
    CHECK(sent[0][0] == 5 && wh_get_i32(sent[0] + 1) == 53);
    CHECK(wh_get_i16(sent[0] + 5) == 2 && wh_get_i16(sent[0] + 7) == 0);
    CHECK(wh_get_i32(sent[0] + 9) == 4242);
    CHECK(wh_get_i64(sent[0] + 13) == 0x0102030405LL);
    CHECK(wh_get_i32(sent[0] + 21) == 0xF0 && sent[0][25] == 1);
    CHECK(memcmp(sent[0] + 26, "game.exe\0", 9) == 0);
    CHECK(wh_get_i16(sent[1] + 7) == 1 && sent[1][25] == 0);

    /* SET_PROCESS_AFFINITY by pid: [6][i32 9][pid][mask][u8 0] */
    reset();
    const uint8_t aff_msg[] = {6, 9,0,0,0, 0x39,0x30,0,0, 0xF0,0,0,0, 0};
    CHECK(wh_dispatch(&backend, aff_msg, sizeof(aff_msg)) == 0);
    CHECK(last_a == 12345 && last_b == 0xF0 && last_name[0] == 0);
    /* ... and by name: total = 9 + 4 */
    const uint8_t aff_name[] = {6, 13,0,0,0, 0,0,0,0, 3,0,0,0, 4,
                                'g','.','e','x'};
    CHECK(wh_dispatch(&backend, aff_name, sizeof(aff_name)) == 0);
    CHECK(last_a == 0 && last_b == 3 && strcmp(last_name, "g.ex") == 0);

    /* MOUSE_EVENT with MOVE+feedback -> CURSOR_POS_FEEDBACK reply. */
    reset();
    const uint8_t mouse_msg[] = {7, 10,0,0,0, 1,0,0,0,
                                 5,0, (uint8_t)0xFB,(uint8_t)0xFF, /* dy=-5 */
                                 0,0, 1};
    CHECK(wh_dispatch(&backend, mouse_msg, sizeof(mouse_msg)) == 0);
    CHECK(last_a == 1 && last_b == 5 && last_c == -5 && last_d == 0);
    CHECK(sent_count == 1 && sent_len[0] == 5 && sent[0][0] == 13);
    CHECK(wh_get_i16(sent[0] + 1) == 640 && wh_get_i16(sent[0] + 3) == 360);
    /* No feedback byte -> no reply. */
    reset();
    uint8_t mouse2[sizeof(mouse_msg)];
    memcpy(mouse2, mouse_msg, sizeof(mouse_msg)); mouse2[15] = 0;
    CHECK(wh_dispatch(&backend, mouse2, sizeof(mouse2)) == 0);
    CHECK(sent_count == 0);

    /* KEYBOARD_EVENT, BRING_TO_FRONT, CLIPBOARD, DESKTOP, SHOW_WINDOW */
    reset();
    const uint8_t key_msg[] = {11, 0x41, 2,0,0,0};
    CHECK(wh_dispatch(&backend, key_msg, sizeof(key_msg)) == 0);
    CHECK(last_a == 0x41 && last_b == 2);
    const uint8_t front_msg[] = {12, 4,0,0,0, 'g','.','e','x',
                                 0x78,0x56,0x34,0x12,0,0,0,0};
    CHECK(wh_dispatch(&backend, front_msg, sizeof(front_msg)) == 0);
    CHECK(strcmp(last_name, "g.ex") == 0 && last_a == 0x12345678L);
    const uint8_t clip_msg[] = {14, 5,0,0,0, 'h','e','l','l','o'};
    CHECK(wh_dispatch(&backend, clip_msg, sizeof(clip_msg)) == 0);
    CHECK(strcmp(last_name, "hello") == 0);
    const uint8_t desk_msg[] = {18, 0,0,0,0};
    CHECK(wh_dispatch(&backend, desk_msg, sizeof(desk_msg)) == 0);
    CHECK(last_a == 99);
    const uint8_t show_msg[] = {20, 0x78,0x56,0x34,0x12,0,0,0,0, 9,0,0,0};
    CHECK(wh_dispatch(&backend, show_msg, sizeof(show_msg)) == 0);
    CHECK(last_a == 0x12345678L && last_b == 9);

    /* GET_EXECUTABLE_PATH: header [21][i32 len] + UTF-16LE payload. */
    reset();
    const uint8_t path_req[] = {21, 0x39,0x30,0,0};
    CHECK(wh_dispatch(&backend, path_req, sizeof(path_req)) == 0);
    CHECK(last_a == 12345 && sent_count == 2);
    CHECK(sent[0][0] == 21 && wh_get_i32(sent[0] + 1) == 22);
    CHECK(sent_len[1] == 22 && sent[1][0] == 'C' && sent[1][1] == 0 &&
          sent[1][20] == 'e' && sent[1][21] == 0);

    /* Malformed / unknown input is rejected, never crashes. */
    reset();
    const uint8_t bad_code[] = {99, 0,0,0,0};
    CHECK(wh_dispatch(&backend, bad_code, sizeof(bad_code)) == -1);
    const uint8_t truncated[] = {2, 100,0,0,0, 'x'};
    CHECK(wh_dispatch(&backend, truncated, sizeof(truncated)) == -1);
    const uint8_t negative[] = {14, (uint8_t)0xFF,(uint8_t)0xFF,
                                (uint8_t)0xFF,(uint8_t)0xFF};
    CHECK(wh_dispatch(&backend, negative, sizeof(negative)) == -1);
    CHECK(wh_dispatch(&backend, exec_msg, 0) == -1);
    CHECK(wh_dispatch(NULL, exec_msg, sizeof(exec_msg)) == -1);

    /* Agent -> Java encoders, byte-exact. */
    reset(); wh_send_init(rec_send, NULL);
    CHECK(sent_count == 1 && sent_len[0] == 1 && sent[0][0] == 1);
    reset(); wh_send_open_url(rec_send, NULL, "https://x.y/");
    CHECK(sent_count == 2 && sent[0][0] == 15 &&
          wh_get_i32(sent[0] + 1) == 12 && sent_len[1] == 12 &&
          memcmp(sent[1], "https://x.y/", 12) == 0);
    reset(); wh_send_midi_open(rec_send, NULL, 1);
    CHECK(sent_len[0] == 2 && sent[0][0] == 16 && sent[0][1] == 1);
    reset(); wh_send_midi_out(rec_send, NULL, 0x90, 60, 127);
    CHECK(sent_len[0] == 4 && sent[0][0] == 1 && sent[0][1] == 0x90 &&
          sent[0][2] == 60 && sent[0][3] == 127);
    reset(); wh_send_gamepad_rumble(rec_send, NULL, 2, 1000, 2000, 300);
    CHECK(sent_len[0] == 14 && sent[0][0] == 19 && sent[0][1] == 2 &&
          wh_get_i32(sent[0] + 2) == 1000 &&
          wh_get_i32(sent[0] + 6) == 2000 &&
          wh_get_i32(sent[0] + 10) == 300);
    reset(); wh_send_get_gamepad(rec_send, NULL);
    CHECK(sent_len[0] == 1 && sent[0][0] == 8);
    reset(); wh_send_release_gamepad(rec_send, NULL);
    CHECK(sent_len[0] == 1 && sent[0][0] == 10);
    reset(); wh_send_midi_close(rec_send, NULL);
    CHECK(sent_len[0] == 1 && sent[0][0] == 17);

    /* GET_GAMEPAD reply parse: slot0 present (XInput), slots 1-3
     * empty, stale padding bytes must be ignored. */
    uint8_t reply[1 + 3 * 60 + 9];
    memset(reply, 0xAA, sizeof(reply));
    reply[0] = 8;
    reply[1] = 1; reply[2] = 10; reply[3] = 1; reply[4] = 1;
    wh_put_i16(reply + 5, 0x045E); wh_put_i16(reply + 7, 0x028E);
    reply[9] = 4; memcpy(reply + 10, "Pad1", 4);
    for (int i = 1; i < 4; i++) memset(reply + 1 + i * 60, 0, 9);
    wh_gamepad_slot slots[4];
    CHECK(wh_parse_gamepad_reply(reply, sizeof(reply), slots) == 4);
    CHECK(slots[0].present && slots[0].button_count == 10 &&
          slots[0].axis_mode == 1 && slots[0].vibration == 1 &&
          slots[0].vendor_id == 0x045E && slots[0].product_id == 0x028E &&
          strcmp(slots[0].name, "Pad1") == 0);
    CHECK(!slots[1].present && !slots[3].present);
    CHECK(wh_parse_gamepad_reply(reply, 0, slots) == 0);

    /* GET_GAMEPAD_STATE parse, both layouts. */
    uint8_t state[17] = {0};
    state[0] = 9; state[1] = 2;
    wh_put_i16(state + 2, 0x1234); state[4] = 3;
    wh_put_i16(state + 5, -1000); wh_put_i16(state + 7, 1000);
    wh_put_i16(state + 9, -2000); wh_put_i16(state + 11, 2000);
    wh_put_i16(state + 13, 16000); wh_put_i16(state + 15, 32000);
    wh_gamepad_state parsed;
    CHECK(wh_parse_gamepad_state(state, sizeof(state), 1, &parsed) == 0);
    CHECK(parsed.slot == 2 && parsed.buttons == 0x1234 &&
          parsed.pov_hat == 3 && parsed.thumb_lx == -1000 &&
          parsed.thumb_ry == 2000 && parsed.trigger_l == 16000 &&
          parsed.trigger_r == 32000);
    CHECK(wh_parse_gamepad_state(state, 13, 0, &parsed) == 0);
    CHECK(parsed.trigger_l == 0 && parsed.thumb_rx == -2000);
    CHECK(wh_parse_gamepad_state(state, 5, 1, &parsed) == -1);

    printf("%d checks, %d failures\n", checks, failures);
    return failures ? 1 : 0;
}
