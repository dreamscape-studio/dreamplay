/*
 * udp_shim.c - LD_PRELOAD test double for the Java UDP server.
 * The staging sandbox forbids UDP sendto (EPERM), so winpreexec's
 * socket calls are intercepted here instead: datagrams are appended
 * (uint32 LE length + bytes) to $WINPREEXEC_CAPTURE, and recv()
 * returns the verdict byte from $WINPREEXEC_VERDICT (unset = timeout).
 * Test-only code, MIT.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

static int fake_fd = -1;

int socket(int domain, int type, int protocol) {
    if (domain == AF_INET && (type & SOCK_DGRAM)) {
        fake_fd = open("/dev/null", O_RDWR);
        return fake_fd;
    }
    static int (*real_socket)(int, int, int);
    if (!real_socket) real_socket = dlsym(RTLD_NEXT, "socket");
    return real_socket(domain, type, protocol);
}

int setsockopt(int fd, int level, int name, const void *value,
               socklen_t length) {
    if (fd == fake_fd) return 0;
    static int (*real_setsockopt)(int, int, int, const void *, socklen_t);
    if (!real_setsockopt) real_setsockopt = dlsym(RTLD_NEXT, "setsockopt");
    return real_setsockopt(fd, level, name, value, length);
}

ssize_t sendto(int fd, const void *buffer, size_t length, int flags,
               const struct sockaddr *addr, socklen_t addr_len) {
    if (fd != fake_fd) {
        static ssize_t (*real_sendto)(int, const void *, size_t, int,
                                      const struct sockaddr *, socklen_t);
        if (!real_sendto) real_sendto = dlsym(RTLD_NEXT, "sendto");
        return real_sendto(fd, buffer, length, flags, addr, addr_len);
    }
    /* Verify destination is the Java server, 127.0.0.1:7947. */
    const struct sockaddr_in *in = (const struct sockaddr_in *)addr;
    if (!in || in->sin_port != htons(7947) ||
        in->sin_addr.s_addr != htonl(INADDR_LOOPBACK)) {
        errno = EINVAL;
        return -1;
    }
    const char *capture = getenv("WINPREEXEC_CAPTURE");
    if (capture) {
        int out = open(capture, O_WRONLY | O_CREAT | O_APPEND, 0600);
        if (out >= 0) {
            uint32_t len32 = (uint32_t)length;
            (void)!write(out, &len32, 4);
            (void)!write(out, buffer, length);
            close(out);
        }
    }
    return (ssize_t)length;
}

ssize_t recv(int fd, void *buffer, size_t length, int flags) {
    if (fd != fake_fd) {
        static ssize_t (*real_recv)(int, void *, size_t, int);
        if (!real_recv) real_recv = dlsym(RTLD_NEXT, "recv");
        return real_recv(fd, buffer, length, flags);
    }
    const char *verdict = getenv("WINPREEXEC_VERDICT");
    if (!verdict || length < 1) {
        errno = EAGAIN; /* simulated SO_RCVTIMEO expiry */
        return -1;
    }
    ((uint8_t *)buffer)[0] = (uint8_t)atoi(verdict);
    return 1;
}
