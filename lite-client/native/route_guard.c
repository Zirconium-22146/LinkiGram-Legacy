/* Linked only into tdjsonjava. The Java WSS transport lives outside this DSO. */
#include <arpa/inet.h>
#include <errno.h>
#include <netdb.h>
#include <pthread.h>
#include <string.h>
#include <sys/socket.h>

static int active_port;
static pthread_mutex_t route_lock = PTHREAD_MUTEX_INITIALIZER;

static int select_port(int expected, int next) {
    if (next < 0 || next > 65535 || (next && next < 1024)) return 0;
    if (expected && next) return 0;
    pthread_mutex_lock(&route_lock);
    int matches = active_port == expected;
    if (matches) active_port = next;
    pthread_mutex_unlock(&route_lock);
    return matches;
}

#ifndef ROUTE_HOST_TEST
#include <jni.h>
JNIEXPORT jboolean JNICALL Java_org_linkigram_lite_transport_NativeRoute_changePort(
        JNIEnv *env, jclass cls, jint expected, jint next) {
    (void)env;
    (void)cls;
    return select_port(expected, next) ? JNI_TRUE : JNI_FALSE;
}
#endif

int __real_socket(int, int, int);
int __real_connect(int, const struct sockaddr *, socklen_t);
int __real_getaddrinfo(const char *, const char *, const struct addrinfo *, struct addrinfo **);

int __wrap_socket(int domain, int type, int protocol) {
    if (domain != AF_INET || (type & ~(SOCK_CLOEXEC | SOCK_NONBLOCK)) != SOCK_STREAM ||
            (protocol != 0 && protocol != IPPROTO_TCP)) {
        errno = EACCES;
        return -1;
    }
    pthread_mutex_lock(&route_lock);
    int allowed = active_port != 0;
    pthread_mutex_unlock(&route_lock);
    if (allowed) return __real_socket(domain, type, protocol);
    errno = EACCES;
    return -1;
}

int __wrap_connect(int fd, const struct sockaddr *address, socklen_t length) {
    struct sockaddr_in peer;
    if (address && length == sizeof(peer)) {
        memcpy(&peer, address, sizeof(peer));
        pthread_mutex_lock(&route_lock);
        int port = active_port;
        if (port && peer.sin_family == AF_INET && peer.sin_addr.s_addr == htonl(INADDR_LOOPBACK) &&
                peer.sin_port == htons((unsigned short)port)) {
            int status = __real_connect(fd, (const struct sockaddr *)&peer, sizeof(peer));
            int saved_errno = errno;
            pthread_mutex_unlock(&route_lock);
            errno = saved_errno;
            return status;
        }
        pthread_mutex_unlock(&route_lock);
    }
    errno = EACCES;
    return -1;
}

/* Allow TDLib to parse numeric DC metadata, but never perform DNS via libc. */
int __wrap_getaddrinfo(const char *host, const char *service, const struct addrinfo *hints,
                       struct addrinfo **result) {
    if (!host) return EAI_NONAME;
    struct addrinfo numeric = {0};
    if (hints) numeric = *hints;
    numeric.ai_flags |= AI_NUMERICHOST | AI_NUMERICSERV;
    return __real_getaddrinfo(host, service, &numeric, result);
}
