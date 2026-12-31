/*
 * winpreexec - clean-room reimplementation (original code, MIT).
 *
 * Contract inferred from the Java side only (see ../SPEC.md):
 *   winpreexec <dos-path-of-executable-about-to-run>
 * Sends PRE_EXEC (code 22) to the Java WinHandler server on UDP
 * 127.0.0.1:7947 as two datagrams: [22][int32 LE length], then the
 * UTF-8 DOS path. Java replies with one byte: 1 = should-exit (a
 * workaround substituted another executable, abort this launch),
 * 0 = proceed. Exit status mirrors the verdict.
 *
 * Fail-open by design: any error (no argument, no server, timeout)
 * exits 0 so a missing agent never blocks a game launch.
 * POSIX sockets; builds for Linux/Android (bionic) unchanged.
 */
#include <arpa/inet.h>
#include <stdint.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

#define SERVER_PORT 7947
#define CODE_PRE_EXEC 22
#define REPLY_TIMEOUT_MS 2000

int main(int argc, char **argv) {
    if (argc < 2 || argv[1][0] == '\0') return 0;

    const char *path = argv[1];
    size_t length = strlen(path);
    if (length > 60000) return 0; /* stay within one UDP datagram */

    int sock = socket(AF_INET, SOCK_DGRAM, 0);
    if (sock < 0) return 0;

    struct timeval timeout = {REPLY_TIMEOUT_MS / 1000,
                              (REPLY_TIMEOUT_MS % 1000) * 1000};
    setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));

    struct sockaddr_in server;
    memset(&server, 0, sizeof(server));
    server.sin_family = AF_INET;
    server.sin_port = htons(SERVER_PORT);
    server.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

    uint8_t header[5];
    header[0] = CODE_PRE_EXEC;
    uint32_t len32 = (uint32_t)length;
    for (int i = 0; i < 4; i++) header[1 + i] = (uint8_t)(len32 >> (8 * i));
    if (sendto(sock, header, sizeof(header), 0,
               (struct sockaddr *)&server, sizeof(server)) < 0 ||
        sendto(sock, path, length, 0,
               (struct sockaddr *)&server, sizeof(server)) < 0) {
        close(sock);
        return 0;
    }

    uint8_t verdict = 0;
    ssize_t received = recv(sock, &verdict, 1, 0);
    close(sock);
    return (received == 1 && verdict == 1) ? 1 : 0;
}
