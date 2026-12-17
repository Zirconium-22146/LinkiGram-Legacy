#define ROUTE_HOST_TEST
#include "route_guard.c"
#include <assert.h>

static int calls;
int __real_socket(int domain, int type, int protocol) {
    assert(domain == AF_INET && type == SOCK_STREAM && protocol == IPPROTO_TCP);
    ++calls;
    return 23;
}
int __real_connect(int fd, const struct sockaddr *address, socklen_t length) {
    assert(fd == 23 && address && length == sizeof(struct sockaddr_in));
    ++calls;
    return 0;
}
int __real_getaddrinfo(const char *host, const char *service, const struct addrinfo *hints,
                       struct addrinfo **result) {
    assert(hints && (hints->ai_flags & AI_NUMERICHOST) && (hints->ai_flags & AI_NUMERICSERV));
    return getaddrinfo(host, service, hints, result);
}

int main(void) {
    struct sockaddr_in peer = {.sin_family = AF_INET, .sin_port = htons(31000)};
    peer.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    struct sockaddr *addr = (struct sockaddr *)&peer;
    assert(__wrap_connect(23, addr, sizeof(peer)) == -1);
    assert(__wrap_socket(AF_INET, SOCK_STREAM, IPPROTO_TCP) == -1);
    assert(select_port(0, 0) && !select_port(0, 443) && !select_port(0, 65536));
    assert(select_port(0, 31000) && !select_port(0, 31001));
    assert(__wrap_socket(AF_INET6, SOCK_STREAM, IPPROTO_TCP) == -1);
    assert(__wrap_socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP) == -1);
    assert(__wrap_connect(23, addr, 1) == -1);
    peer.sin_addr.s_addr = htonl(0xc0000201);
    assert(__wrap_connect(23, addr, sizeof(peer)) == -1);
    peer.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    peer.sin_port = htons(31001);
    assert(__wrap_connect(23, addr, sizeof(peer)) == -1);
    assert(!calls && !select_port(31001, 0) && !select_port(0, 0));
    peer.sin_port = htons(31000);
    assert(__wrap_socket(AF_INET, SOCK_STREAM, IPPROTO_TCP) == 23);
    assert(__wrap_connect(23, addr, sizeof(peer)) == 0);
    assert(select_port(31000, 0));
    assert(__wrap_connect(23, addr, sizeof(peer)) == -1 && calls == 2);
    struct addrinfo *info = NULL;
    assert(__wrap_getaddrinfo("localhost", "443", NULL, &info) == EAI_NONAME);
    assert(__wrap_getaddrinfo("127.0.0.1", "31000", NULL, &info) == 0);
    freeaddrinfo(info);
    return 0;
}
