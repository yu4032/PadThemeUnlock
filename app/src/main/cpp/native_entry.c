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

static int install_resident_hook(const struct native_api *api, uintptr_t site,
                                 void *replacement, void **original);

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

/* LiquidDock and this module share RLIMIT_MEMLOCK. Cold boot can exhaust the
 * allowance before BigIcon is loaded. Keep the normal hook install path and
 * explicitly track any pages that still need locking instead of disabling all
 * BigIcon hooks. A single background worker retries outside the render path. */
#define PTU_PATCH_CAPACITY 16u
static struct ptu_patch_record g_patch_records[PTU_PATCH_CAPACITY];
static size_t g_patch_count;
static int g_pin_worker_running;

static void log_pin_result(const struct ptu_patch_record *record)
{
    if (record->state == PTU_PIN_LOCKED) {
        ld_blog("bigicon hook page locked site=0x%lx", (unsigned long)record->site);
    } else if (record->state == PTU_PIN_CHANGED) {
        ld_blog("bigicon hook bytes changed before repin site=0x%lx; restart launcher",
                (unsigned long)record->site);
    } else {
        const int error = errno;
        struct rlimit lim = {0};
        (void)getrlimit(RLIMIT_MEMLOCK, &lim);
        ld_blog("bigicon hook installed with deferred pin site=0x%lx errno=%d soft=%llu hard=%llu",
                (unsigned long)record->site, error,
                (unsigned long long)lim.rlim_cur, (unsigned long long)lim.rlim_max);
    }
}

static void *pin_retry_worker(void *unused)
{
    (void)unused;
    unsigned seconds = 1;
    for (;;) {
        sleep(seconds);
        pthread_mutex_lock(&g_install_lock);
        ptu_raise_memlock_soft();
        int pending = 0;
        for (size_t i = 0; i < g_patch_count; ++i) {
            struct ptu_patch_record *record = &g_patch_records[i];
            if (record->state != PTU_PIN_PENDING) continue;
            /* These libraries are process-lifetime mappings. If a target is
             * no longer mapped/executable, do not dereference its address. */
            FILE *maps = fopen("/proc/self/maps", "r");
            if (!maps) {
                pending = 1;
                continue;
            }
            const int mapped = ld_executable_maps(maps, record->site, PTU_HOOK_PATCH_BYTES);
            fclose(maps);
            if (!mapped) {
                record->state = PTU_PIN_CHANGED;
            } else {
                (void)ptu_retry_patch(record);
            }
            if (record->state == PTU_PIN_PENDING) pending = 1;
            else log_pin_result(record);
        }
        if (!pending) {
            g_pin_worker_running = 0;
            pthread_mutex_unlock(&g_install_lock);
            return NULL;
        }
        pthread_mutex_unlock(&g_install_lock);
        if (seconds < 10) seconds = seconds < 5 ? seconds * 2 : 10;
    }
}

static void start_pin_retry_if_needed(void)
{
    if (g_pin_worker_running) return;
    for (size_t i = 0; i < g_patch_count; ++i) {
        if (g_patch_records[i].state != PTU_PIN_PENDING) continue;
        pthread_t worker;
        const int error = pthread_create(&worker, NULL, pin_retry_worker, NULL);
        if (error != 0) {
            ld_blog("bigicon pin retry worker create failed errno=%d", error);
            return;
        }
        g_pin_worker_running = 1;
        (void)pthread_detach(worker);
        return;
    }
}

static int install_resident_hook(const struct native_api *api, uintptr_t site,
                                 void *replacement, void **original)
{
    ptu_raise_memlock_soft();
    /* Try first, but quota failure must not suppress the feature. */
    (void)ptu_pin_hook_site(site);
    uint8_t original_bytes[PTU_HOOK_PATCH_BYTES];
    memcpy(original_bytes, (const void *)site, sizeof original_bytes);
    const int rc = api->hook((void *)site, replacement, original);
    if (rc != 0 || !*original) return rc;
    if (g_patch_count >= PTU_PATCH_CAPACITY) {
        ld_blog("bigicon unexpected pin registry overflow");
        return rc;
    }
    /* Recheck after the native backend has changed executable memory. */
    struct ptu_patch_record *record = &g_patch_records[g_patch_count++];
    if (memcmp((const void *)site, original_bytes, sizeof original_bytes) == 0) {
        record->site = site;
        record->state = PTU_PIN_CHANGED;
    } else {
        (void)ptu_record_patch(record, site);
    }
    log_pin_result(record);
    return rc;
}

static void install_big_icon_hooks(const struct native_api *api)
{
    pthread_mutex_lock(&g_install_lock);
    ld_big_icon_unlock_install(api, ld_launcher_apk_substr());
    start_pin_retry_if_needed();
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
