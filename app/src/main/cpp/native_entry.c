#include "native_api.h"
#include "process_gate.h"
#include "bootlog.h"
#include "lib_base.h"
#include "executable_range.h"

#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define LOG_TAG "PadThemeUnlock-BigIcon"
#define BLOG_MAX_BYTES (128 * 1024)

#include "hook_page_pin.h"

static int pin_hook_sites(const uintptr_t *sites, size_t count);

#include "big_icon_unlock.h"

static const struct native_api *g_api = NULL;
static pthread_mutex_t g_install_lock = PTHREAD_MUTEX_INITIALIZER;

static int open_capped_log(const char *path, const char *prev_path, mode_t mode,
                           off_t *bytes_out)
{
    struct stat st;
    if (stat(path, &st) == 0 && st.st_size >= BLOG_MAX_BYTES) {
        (void)rename(path, prev_path);
    }
    int fd = open(path, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, mode);
    if (fd >= 0 && fstat(fd, &st) == 0) {
        *bytes_out = st.st_size;
    } else {
        *bytes_out = 0;
    }
    return fd;
}

void ld_blog(const char *fmt, ...)
{
    static pthread_mutex_t log_lock = PTHREAD_MUTEX_INITIALIZER;
    static int fd = -2;
    static off_t fd_bytes = 0;
    static const char *const path =
        "/data/user_de/0/com.miui.home/files/padthemeunlock-bigicon.log";
    static const char *const prev_path =
        "/data/user_de/0/com.miui.home/files/padthemeunlock-bigicon.log.prev";

    char msg[512];
    va_list ap;
    va_start(ap, fmt);
    int m = vsnprintf(msg, sizeof msg, fmt, ap);
    va_end(ap);
    if (m < 0) msg[0] = '\0';

    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "%s", msg);

    char line[560];
    int n = 0;
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) == 0) {
        n = snprintf(line, sizeof line - 2, "%ld.%03ld %s",
                     (long)ts.tv_sec, (long)(ts.tv_nsec / 1000000L), msg);
    } else {
        n = snprintf(line, sizeof line - 2, "%s", msg);
    }
    if (n < 0) n = 0;
    if (n > (int)sizeof line - 2) n = (int)sizeof line - 2;
    line[n++] = '\n';

    pthread_mutex_lock(&log_lock);
    if (fd == -2) {
        mkdir("/data/user_de/0/com.miui.home/files", 0700);
        fd = open_capped_log(path, prev_path, 0600, &fd_bytes);
    }
    if (fd >= 0 && fd_bytes + (off_t)n > BLOG_MAX_BYTES) {
        close(fd);
        (void)rename(path, prev_path);
        fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
        fd_bytes = 0;
    }
    if (fd >= 0) {
        ssize_t w = write(fd, line, (size_t)n);
        if (w > 0) fd_bytes += w;
    }
    pthread_mutex_unlock(&log_lock);
}

/* The hook installer is serialized. Refuse to install a group if even one
 * verified site cannot be locked. Do not munlock on failure: a page may also
 * contain another module's hook. The small set is released at process exit. */
static int pin_hook_sites(const uintptr_t *sites, size_t count)
{
    const uintptr_t failed = ptu_pin_hook_sites(sites, count);
    if (failed) {
        const int error = errno;
        struct rlimit lim;
        if (getrlimit(RLIMIT_MEMLOCK, &lim) == 0) {
            ld_blog("bigicon hook pin failed site=0x%lx errno=%d memlock_soft=%llu hard=%llu; restart after raising limit",
                    (unsigned long)failed, error,
                    (unsigned long long)lim.rlim_cur, (unsigned long long)lim.rlim_max);
        } else {
            ld_blog("bigicon hook pin failed site=0x%lx errno=%d; restart after raising limit",
                    (unsigned long)failed, error);
        }
        return 0;
    }
    size_t locked = 0;
    for (size_t i = 0; i < count; ++i) if (sites[i]) ++locked;
    ld_blog("bigicon hook pages locked sites=%zu", locked);
    return 1;
}

static void install_big_icon_hooks(const struct native_api *api)
{
    pthread_mutex_lock(&g_install_lock);
    ld_big_icon_unlock_install(api, ld_launcher_apk_substr());
    pthread_mutex_unlock(&g_install_lock);
}

static void on_library_loaded(const char *name, void *handle)
{
    (void)handle;
    if (!name || !g_api) return;
    const char *base = strrchr(name, '/');
    base = base ? base + 1 : name;
    if (strcmp(base, "libapp.so") == 0 || strcmp(base, "libapp_launcher.so") == 0) {
        install_big_icon_hooks(g_api);
    }
}

__attribute__((visibility("default"), used))
on_library_loaded_t native_init(struct native_api *api)
{
    if (!os4_is_launcher_process()) return NULL;
    if (!api || api->version != 2 || !api->hook) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "unsupported native_api");
        return NULL;
    }
    g_api = api;
    ld_blog("native_init enter pid=%d", (int)getpid());
    install_big_icon_hooks(g_api);
    return on_library_loaded;
}
