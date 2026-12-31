/*
 * winhandler_win32.c - Win32 backend + entry point for the clean-room
 * winhandler.exe. Original code (MIT), written from ../SPEC.md only.
 *
 * Launch contract (from Java): 
 *   winhandler.exe /dir <dosDir> "<filename>"<args>   agent mode
 *   winhandler.exe /url <url>                          browser mode
 * Agent mode launches the target, binds UDP 7946, sends INIT to the
 * Java server on 7947, then dispatches commands forever.
 *
 * Build (mingw-w64): x86_64-w64-mingw32-gcc -O2 -o winhandler.exe
 *   winhandler_win32.c winhandler_core.c -lws2_32 -lpsapi
 * NOT compiled in the staging lane (no mingw toolchain there);
 * the portable core it drives is unit-tested on Linux.
 */
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#define _WIN32_WINNT 0x0601
#define WINVER 0x0601
#include <winsock2.h>
#include <windows.h>
#include <psapi.h>
#include <tlhelp32.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "winhandler_core.h"

static SOCKET g_socket = INVALID_SOCKET;

/* _stricmp/_strdup are hidden by mingw headers under -std=c11. */
static int ascii_stricmp(const char *a, const char *b) {
    for (;; a++, b++) {
        int ca = *a >= 'A' && *a <= 'Z' ? *a + ('a' - 'A') : *a;
        int cb = *b >= 'A' && *b <= 'Z' ? *b + ('a' - 'A') : *b;
        if (ca != cb || ca == '\0') return ca - cb;
    }
}

static char *dup_string(const char *text) {
    size_t length = strlen(text) + 1;
    char *copy = (char *)malloc(length);
    if (copy) memcpy(copy, text, length);
    return copy;
}

static void send_to_java(void *ctx, const uint8_t *data, size_t length) {
    (void)ctx;
    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons(WH_SERVER_PORT);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    sendto(g_socket, (const char *)data, (int)length, 0,
           (struct sockaddr *)&addr, sizeof(addr));
}

static DWORD find_pid_by_name(const char *name) {
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snap == INVALID_HANDLE_VALUE) return 0;
    PROCESSENTRY32 entry = {.dwSize = sizeof(entry)};
    DWORD pid = 0;
    if (Process32First(snap, &entry)) {
        do {
            if (ascii_stricmp(entry.szExeFile, name) == 0) {
                pid = entry.th32ProcessID;
                break;
            }
        } while (Process32Next(snap, &entry));
    }
    CloseHandle(snap);
    return pid;
}

static void launch(const char *command_line, const char *directory) {
    STARTUPINFOA si = {.cb = sizeof(si)};
    PROCESS_INFORMATION pi;
    char *copy = dup_string(command_line);
    if (copy && CreateProcessA(NULL, copy, NULL, NULL, FALSE, 0, NULL,
                       directory && directory[0] ? directory : NULL,
                       &si, &pi)) {
        CloseHandle(pi.hThread);
        CloseHandle(pi.hProcess);
    }
    free(copy);
}

static void be_exec(void *ctx, const char *filename, const char *params) {
    (void)ctx;
    char command[1024];
    if (params && params[0])
        snprintf(command, sizeof(command), "\"%s\" %s", filename, params);
    else
        snprintf(command, sizeof(command), "\"%s\"", filename);
    launch(command, NULL);
}

static void be_kill(void *ctx, const char *name, int32_t pid) {
    (void)ctx;
    DWORD target = pid > 0 ? (DWORD)pid : find_pid_by_name(name);
    if (!target) return;
    HANDLE process = OpenProcess(PROCESS_TERMINATE, FALSE, target);
    if (process) {
        TerminateProcess(process, 0);
        CloseHandle(process);
    }
}

static int be_list(void *ctx, wh_process *out, int max) {
    (void)ctx;
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snap == INVALID_HANDLE_VALUE) return 0;
    PROCESSENTRY32 entry = {.dwSize = sizeof(entry)};
    int count = 0;
    if (Process32First(snap, &entry)) {
        do {
            if (count >= max) break;
            wh_process *proc = &out[count];
            memset(proc, 0, sizeof(*proc));
            proc->pid = (int32_t)entry.th32ProcessID;
            size_t name_len = strlen(entry.szExeFile);
            if (name_len > sizeof(proc->name) - 1)
                name_len = sizeof(proc->name) - 1;
            memcpy(proc->name, entry.szExeFile, name_len);
            HANDLE process = OpenProcess(
                PROCESS_QUERY_INFORMATION | PROCESS_VM_READ, FALSE,
                entry.th32ProcessID);
            if (process) {
                PROCESS_MEMORY_COUNTERS counters = {.cb = sizeof(counters)};
                if (GetProcessMemoryInfo(process, &counters,
                                         sizeof(counters)))
                    proc->memory_usage = (int64_t)counters.WorkingSetSize;
                DWORD_PTR process_mask = 0, system_mask = 0;
                if (GetProcessAffinityMask(process, &process_mask,
                                           &system_mask))
                    proc->affinity_mask = (int32_t)process_mask;
                BOOL wow64 = FALSE;
                if (IsWow64Process(process, &wow64)) proc->wow64 = wow64;
                CloseHandle(process);
            }
            count++;
        } while (Process32Next(snap, &entry));
    }
    CloseHandle(snap);
    return count;
}

static void be_affinity(void *ctx, int32_t pid, int32_t mask,
                        const char *name) {
    (void)ctx;
    DWORD target = pid > 0 ? (DWORD)pid : find_pid_by_name(name);
    if (!target) return;
    HANDLE process = OpenProcess(PROCESS_SET_INFORMATION, FALSE, target);
    if (process) {
        SetProcessAffinityMask(process, (DWORD_PTR)(uint32_t)mask);
        CloseHandle(process);
    }
}

static void be_mouse(void *ctx, int32_t flags, int dx, int dy, int wheel,
                     int feedback, int *cursor_x, int *cursor_y) {
    (void)ctx;
    mouse_event((DWORD)flags, (DWORD)dx, (DWORD)dy, (DWORD)wheel, 0);
    if (feedback) {
        POINT point;
        if (GetCursorPos(&point)) {
            *cursor_x = (int)point.x;
            *cursor_y = (int)point.y;
        }
    }
}

static void be_keyboard(void *ctx, unsigned vkey, int32_t flags) {
    (void)ctx;
    /* flags presumed KEYEVENTF_* (SPEC.md: UNKNOWN, device-test). */
    keybd_event((BYTE)vkey, 0, (DWORD)flags, 0);
}

struct find_window_ctx { DWORD pid; HWND window; };
static BOOL CALLBACK find_window_cb(HWND window, LPARAM param) {
    struct find_window_ctx *ctx = (struct find_window_ctx *)param;
    DWORD pid = 0;
    GetWindowThreadProcessId(window, &pid);
    if (pid == ctx->pid && IsWindowVisible(window)) {
        ctx->window = window;
        return FALSE;
    }
    return TRUE;
}

static void be_bring_to_front(void *ctx, const char *name, int64_t handle) {
    (void)ctx;
    HWND window = (HWND)(intptr_t)handle;
    if (!window) {
        struct find_window_ctx find = {find_pid_by_name(name), NULL};
        if (find.pid) EnumWindows(find_window_cb, (LPARAM)&find);
        window = find.window;
    }
    if (window) {
        ShowWindow(window, SW_RESTORE);
        SetForegroundWindow(window);
    }
}

static void be_clipboard(void *ctx, const uint8_t *data, size_t length) {
    (void)ctx;
    if (!OpenClipboard(NULL)) return;
    EmptyClipboard();
    HGLOBAL memory = GlobalAlloc(GMEM_MOVEABLE, length + 1);
    if (memory) {
        char *text = (char *)GlobalLock(memory);
        memcpy(text, data, length);
        text[length] = '\0';
        GlobalUnlock(memory);
        SetClipboardData(CF_TEXT, memory);
    }
    CloseClipboard();
}

static BOOL CALLBACK minimise_cb(HWND window, LPARAM param) {
    (void)param;
    if (IsWindowVisible(window) && GetWindowTextLengthA(window) > 0)
        ShowWindow(window, SW_MINIMIZE);
    return TRUE;
}

static void be_show_desktop(void *ctx) {
    (void)ctx;
    EnumWindows(minimise_cb, 0);
}

static void be_show_window(void *ctx, int64_t handle, int32_t cmd_show) {
    (void)ctx;
    if (handle) ShowWindow((HWND)(intptr_t)handle, cmd_show);
}

static size_t be_exe_path(void *ctx, int32_t pid, uint8_t *out,
                          size_t capacity) {
    (void)ctx;
    HANDLE process = OpenProcess(PROCESS_QUERY_INFORMATION |
                                     PROCESS_VM_READ,
                                 FALSE, (DWORD)pid);
    if (!process) return 0;
    WCHAR path[MAX_PATH];
    DWORD length = GetModuleFileNameExW(process, NULL, path, MAX_PATH);
    CloseHandle(process);
    size_t bytes = (size_t)length * 2; /* UTF-16LE on x86/ARM Windows */
    if (bytes > capacity) bytes = capacity & ~(size_t)1;
    memcpy(out, path, bytes);
    return bytes;
}

int main(int argc, char **argv) {
    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) return 1;
    g_socket = socket(AF_INET, SOCK_DGRAM, 0);
    if (g_socket == INVALID_SOCKET) return 1;

    if (argc >= 3 && strcmp(argv[1], "/url") == 0) {
        wh_send_open_url(send_to_java, NULL, argv[2]);
        return 0;
    }

    /* Agent mode: optional /dir <dir>, then the target command line
     * is the remainder of argv re-joined (Java quotes the filename). */
    const char *directory = NULL;
    int first = 1;
    if (argc >= 4 && strcmp(argv[1], "/dir") == 0) {
        directory = argv[2];
        first = 3;
    }
    if (first < argc) {
        char command[2048] = "";
        for (int i = first; i < argc; i++) {
            if (i > first) strncat(command, " ", sizeof(command) - strlen(command) - 1);
            strncat(command, argv[i], sizeof(command) - strlen(command) - 1);
        }
        launch(command, directory);
    }

    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons(WH_CLIENT_PORT);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (bind(g_socket, (struct sockaddr *)&addr, sizeof(addr)) != 0)
        return 1;

    wh_backend backend;
    memset(&backend, 0, sizeof(backend));
    backend.send = send_to_java;
    backend.exec = be_exec;
    backend.kill_process = be_kill;
    backend.list_processes = be_list;
    backend.set_affinity = be_affinity;
    backend.mouse_event = be_mouse;
    backend.keyboard_event = be_keyboard;
    backend.bring_to_front = be_bring_to_front;
    backend.set_clipboard = be_clipboard;
    backend.show_desktop = be_show_desktop;
    backend.show_window = be_show_window;
    backend.get_executable_path = be_exe_path;

    wh_send_init(send_to_java, NULL);
    uint8_t buffer[512];
    for (;;) {
        int received = recv(g_socket, (char *)buffer, sizeof(buffer), 0);
        if (received > 0)
            wh_dispatch(&backend, buffer, (size_t)received);
    }
}
#endif /* _WIN32 */
