/* Separate translation unit: references to libc must be redirected by the final
 * linker, exactly as in TDLib. Compare resolved addresses without doing I/O. */
#include <netdb.h>
#include <sys/socket.h>

extern int __wrap_socket(int, int, int);
extern int __wrap_connect(int, const struct sockaddr *, socklen_t);
extern int __wrap_getaddrinfo(const char *, const char *, const struct addrinfo *, struct addrinfo **);

static int routes_linked(void) {
    /* Volatile loads prevent folding comparisons of different declarations. */
    int (*volatile open_fn)(int, int, int) = socket;
    int (*volatile connect_fn)(int, const struct sockaddr *, socklen_t) = connect;
    int (*volatile resolve_fn)(const char *, const char *, const struct addrinfo *, struct addrinfo **) = getaddrinfo;
    return open_fn == __wrap_socket && connect_fn == __wrap_connect && resolve_fn == __wrap_getaddrinfo;
}

#ifdef ROUTE_HOST_TEST
int main(void) { return routes_linked() ? 0 : 1; }
#else
#include <jni.h>
JNIEXPORT jboolean JNICALL Java_org_linkigram_lite_transport_NativeRoute_routesLinked(
        JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    return routes_linked() ? JNI_TRUE : JNI_FALSE;
}
#endif
