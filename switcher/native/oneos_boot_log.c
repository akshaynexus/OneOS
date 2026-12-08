/*
 * The boot log of an iOS session on the panel itself (oneios_switch.sh,
 * boot_status.sh "ios", docs/boot-status.md): the DRM presenter of bootmenu
 * (post-fs-data.sh stops the vendor composer so the panel can be taken), the
 * XNU console from session/xnuhost.log, error lines in red, the boot status
 * from control/bootui. It ends when iOS's first frame is ready (the display
 * helper then takes the screen) or on the stop flag, and it gives the display
 * back either way.
 */
#define _GNU_SOURCE
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdarg.h>
#include <unistd.h>
#include <fcntl.h>
#include <errno.h>
#include <time.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/wait.h>

#include "font.h"

#define COL_BG     0x050708
#define COL_TITLE  0xffffff
#define COL_STATUS 0x9fb3c8
#define COL_DIM    0x6b7a8c
#define COL_LOG    0xd8dee9
#define COL_ERROR  0xff5252
#define COL_HINT   0x8899a6
#define COL_BAR    0x3a3a40

struct bm_modeinfo {
    uint32_t clock;
    uint16_t hdisplay, hsync_start, hsync_end, htotal, hskew;
    uint16_t vdisplay, vsync_start, vsync_end, vtotal, vscan;
    uint32_t vrefresh, flags, type;
    char name[32];
};
struct bm_card_res {
    uint64_t fb_id_ptr, crtc_id_ptr, connector_id_ptr, encoder_id_ptr;
    uint32_t count_fbs, count_crtcs, count_connectors, count_encoders;
    uint32_t min_width, max_width, min_height, max_height;
};
struct bm_get_connector {
    uint64_t encoders_ptr, modes_ptr, props_ptr, prop_values_ptr;
    uint32_t count_modes, count_props, count_encoders;
    uint32_t encoder_id, connector_id, connector_type, connector_type_id;
    uint32_t connection, mm_width, mm_height, subpixel;
};
struct bm_get_encoder {
    uint32_t encoder_id, encoder_type, crtc_id, possible_crtcs, possible_clones;
};
struct bm_create_dumb {
    uint32_t height, width, bpp, flags, handle, pitch;
    uint64_t size;
};
struct bm_map_dumb { uint64_t handle, offset; };
struct bm_mode_get_property {
    uint64_t values_ptr, enum_blob_ptr;
    uint32_t prop_id, flags;
    char name[32];
    uint32_t count_values, count_enum_blobs;
};
struct bm_set_property { uint64_t value; uint32_t prop_id, connector_id; };
struct bm_fb_dirty {
    uint32_t fb_id, flags, color, num_clips;
    uint64_t clips_ptr;
};
struct bm_fb_cmd {
    uint32_t fb_id, width, height, pitch, bpp, depth, handle;
};
struct bm_crtc {
    uint64_t set_connectors_ptr;
    uint32_t count_connectors, crtc_id, fb_id, x, y, gamma_size;
    uint32_t mode_valid;
    struct bm_modeinfo mode;
};
struct bm_page_flip {
    uint32_t crtc_id, fb_id, flags, reserved;
    uint64_t user_data;
};

#define DRM_SET_MASTER   _IO('d', 0x1e)
#define DRM_DROP_MASTER  _IO('d', 0x1f)
#define DRM_GETRESOURCES _IOWR('d', 0xA0, struct bm_card_res)
#define DRM_GETCRTC      _IOWR('d', 0xA1, struct bm_crtc)
#define DRM_SETCRTC      _IOWR('d', 0xA2, struct bm_crtc)
#define DRM_GETENCODER   _IOWR('d', 0xA6, struct bm_get_encoder)
#define DRM_GETCONNECTOR _IOWR('d', 0xA7, struct bm_get_connector)
#define DRM_GETPROPERTY  _IOWR('d', 0xAA, struct bm_mode_get_property)
#define DRM_SETPROPERTY  _IOWR('d', 0xAB, struct bm_set_property)
#define DRM_ADDFB        _IOWR('d', 0xAE, struct bm_fb_cmd)
#define DRM_PAGE_FLIP    _IOWR('d', 0xB0, struct bm_page_flip)
#define DRM_DIRTYFB      _IOWR('d', 0xB1, struct bm_fb_dirty)
#define DRM_CREATE_DUMB  _IOWR('d', 0xB2, struct bm_create_dumb)
#define DRM_MAP_DUMB     _IOWR('d', 0xB3, struct bm_map_dumb)

#define MODE_CONNECTED 1
#define MODE_PREFERRED (1 << 6)

typedef struct { int w, h; uint32_t *px; } canvas;

static int g_drm_fd = -1;
static int g_conn, g_crtc;
static struct bm_modeinfo g_mode;
static uint32_t g_fb[2];
static uint8_t *g_map[2];
static size_t g_maplen[2];
static uint32_t g_pitch;
static int g_front, g_master;
static int g_w, g_h;
static int g_probe;
static char g_composer[128];

static long long now_ms(void)
{
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static void logmsg(const char *fmt, ...)
{
    va_list ap;
    va_start(ap, fmt);
    vfprintf(stderr, fmt, ap);
    va_end(ap);
    fputc('\n', stderr);
}

static void cnv_fill(canvas *c, uint32_t rgb)
{
    size_t n = (size_t)c->w * c->h;
    for (size_t i = 0; i < n; i++) c->px[i] = rgb;
}

static void cnv_rect(canvas *c, int x, int y, int w, int h, uint32_t rgb)
{
    for (int j = y; j < y + h; j++)
        for (int i = x; i < x + w; i++)
            if (i >= 0 && j >= 0 && i < c->w && j < c->h)
                c->px[j * (size_t)c->w + i] = rgb;
}

static void cnv_char(canvas *c, int x, int y, int scale, uint32_t rgb, unsigned ch)
{
    if (ch < BM_FONT_FIRST || ch >= BM_FONT_FIRST + BM_FONT_N) return;
    const unsigned char *g = bm_font[ch - BM_FONT_FIRST];
    for (int gy = 0; gy < BM_FONT_H; gy++)
        for (int gx = 0; gx < g[0]; gx++) {
            int byte = 2 + gy * BM_FONT_ROW_BYTES + gx / 8;
            int bit = 7 - gx % 8;
            if (g[byte] & (1 << bit))
                cnv_rect(c, x + gx * scale, y + gy * scale, scale, scale, rgb);
        }
}

static void cnv_text(canvas *c, int x, int y, int scale, uint32_t rgb, const char *s)
{
    int cx = x;
    for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
        if (*p < BM_FONT_FIRST || *p >= BM_FONT_FIRST + BM_FONT_N) continue;
        cnv_char(c, cx, y, scale, rgb, *p);
        cx += bm_font[*p - BM_FONT_FIRST][1] * scale;
    }
}

/* ---- the composer and the panel --------------------------------------------------------------------------------- */

static void run(const char *fmt, ...)
{
    char cmd[512];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(cmd, sizeof(cmd), fmt, ap);
    va_end(ap);
    int rc = system(cmd);
    if (rc != 0) logmsg("boot log: %s -> %d", cmd, rc);
}

static int svc_state(const char *svc)
{
    char cmd[256], buf[64] = "";
    snprintf(cmd, sizeof(cmd), "getprop init.svc.%s", svc);
    FILE *f = popen(cmd, "r");
    if (!f) return -1;
    if (!fgets(buf, sizeof(buf), f)) buf[0] = 0;
    pclose(f);
    buf[strcspn(buf, "\r\n")] = 0;
    return strcmp(buf, "running") == 0;
}

/* post-fs-data.sh's list: the vendor composer keeps DRM master, so it is
 * stopped before SET_MASTER and started again before the display helper. */
static const char *const COMPOSERS[] = {
    "composer3-service.exynos", "vendor.hwcomposer-3", "vendor.hwcomposer-2-4",
    "vendor.hwcomposer-2-3", NULL
};

static void composer_find(void)
{
    for (int i = 0; COMPOSERS[i]; i++)
        if (svc_state(COMPOSERS[i]) == 1) {
            snprintf(g_composer, sizeof(g_composer), "%s", COMPOSERS[i]);
            return;
        }
    /* The phone's own name, as oneios_return.sh's fallback. */
    FILE *f = popen("getprop | sed -n 's/^\\[init\\.svc\\.\\([^]]*\\)\\]: \\[running\\]$/\\1/p' | grep -m1 -E 'hwcomposer|display\\.composer|graphics\\.composer'", "r");
    if (f) {
        if (fgets(g_composer, sizeof(g_composer), f)) g_composer[strcspn(g_composer, "\r\n")] = 0;
        pclose(f);
    }
}

static void composer_stop(void)
{
    composer_find();
    if (!g_composer[0]) { logmsg("boot log: no composer service is running"); return; }
    run("setprop ctl.stop %s", g_composer);
    for (int i = 0; i < 20 && svc_state(g_composer) == 1; i++) usleep(100000);
    logmsg("boot log: composer %s stopped", g_composer);
}

static void composer_restore(void)
{
    if (!g_composer[0]) return;
    run("setprop ctl.start %s", g_composer);
    for (int i = 0; i < 30 && svc_state(g_composer) != 1; i++) usleep(100000);
    /* SurfaceFlinger was the stopped composer's client: the return restarts
     * it too (oneios_return.sh Gate B). */
    run("setprop ctl.restart surfaceflinger");
    logmsg("boot log: composer %s and surfaceflinger restarted", g_composer);
}

/* ---- DRM (bootmenu's dumb-buffer presenter) -------------------------------------------------------------------- */

static int setup_crtc(struct bm_card_res *res, uint32_t *crtc_ids, uint32_t *conn_ids)
{
    for (uint32_t ci = 0; ci < res->count_connectors; ci++) {
        struct bm_get_connector conn;
        memset(&conn, 0, sizeof(conn));
        conn.connector_id = conn_ids[ci];
        if (ioctl(g_drm_fd, DRM_GETCONNECTOR, &conn) < 0 || conn.count_modes == 0) continue;
        uint32_t total = conn.count_modes > 256 ? 256 : conn.count_modes;
        struct bm_modeinfo *modes = calloc(total, sizeof(*modes));
        if (!modes) continue;
        conn.modes_ptr = (uint64_t)(uintptr_t)modes;
        conn.count_modes = total;
        conn.props_ptr = conn.prop_values_ptr = 0;
        conn.count_props = conn.count_encoders = 0;
        conn.encoders_ptr = 0;
        if (ioctl(g_drm_fd, DRM_GETCONNECTOR, &conn) < 0 || conn.count_modes == 0) {
            free(modes);
            continue;
        }
        uint32_t n = conn.count_modes > total ? total : conn.count_modes;
        struct bm_modeinfo best = modes[0];
        for (uint32_t m = 0; m < n; m++)
            if ((modes[m].type & MODE_PREFERRED) && modes[m].hdisplay) { best = modes[m]; break; }
        free(modes);
        if (!best.hdisplay) continue;

        uint32_t crtc_id = 0;
        struct bm_get_encoder enc;
        memset(&enc, 0, sizeof(enc));
        enc.encoder_id = conn.encoder_id;
        if (conn.encoder_id && ioctl(g_drm_fd, DRM_GETENCODER, &enc) == 0) {
            if (enc.crtc_id) crtc_id = enc.crtc_id;
            else for (uint32_t k = 0; k < res->count_crtcs; k++)
                if (enc.possible_crtcs & (1u << k)) { crtc_id = crtc_ids[k]; break; }
        }
        if (!crtc_id && res->count_crtcs) crtc_id = crtc_ids[0];
        g_conn = conn.connector_id;
        g_crtc = crtc_id;
        g_mode = best;
        g_w = best.hdisplay;
        g_h = best.vdisplay;
        logmsg("boot log: connector %u crtc %u mode %dx%d", g_conn, g_crtc, g_w, g_h);
        return 1;
    }
    return 0;
}

static void power_on(void)
{
    if (!g_conn) return;
    struct bm_get_connector conn;
    uint32_t ids[64];
    uint64_t vals[64];
    memset(&conn, 0, sizeof(conn));
    memset(ids, 0, sizeof(ids));
    memset(vals, 0, sizeof(vals));
    conn.connector_id = g_conn;
    conn.count_props = 64;
    conn.props_ptr = (uint64_t)(uintptr_t)ids;
    conn.prop_values_ptr = (uint64_t)(uintptr_t)vals;
    if (ioctl(g_drm_fd, DRM_GETCONNECTOR, &conn) < 0) return;
    uint32_t n = conn.count_props > 64 ? 64 : conn.count_props;
    for (uint32_t i = 0; i < n; i++) {
        struct bm_mode_get_property p;
        memset(&p, 0, sizeof(p));
        p.prop_id = ids[i];
        if (ioctl(g_drm_fd, DRM_GETPROPERTY, &p) < 0) continue;
        if (strcmp(p.name, "DPMS") != 0) continue;
        struct bm_set_property sp;
        memset(&sp, 0, sizeof(sp));
        sp.prop_id = ids[i];
        sp.connector_id = g_conn;
        ioctl(g_drm_fd, DRM_SETPROPERTY, &sp);
        return;
    }
}

static int add_fb(int idx)
{
    struct bm_create_dumb dumb;
    memset(&dumb, 0, sizeof(dumb));
    dumb.width = (uint32_t)g_w;
    dumb.height = (uint32_t)g_h;
    dumb.bpp = 32;
    if (ioctl(g_drm_fd, DRM_CREATE_DUMB, &dumb) < 0) {
        logmsg("boot log: create dumb: %s", strerror(errno));
        return 0;
    }
    struct bm_map_dumb md;
    memset(&md, 0, sizeof(md));
    md.handle = dumb.handle;
    if (ioctl(g_drm_fd, DRM_MAP_DUMB, &md) < 0) {
        logmsg("boot log: map dumb: %s", strerror(errno));
        return 0;
    }
    uint8_t *map = mmap(NULL, dumb.size, PROT_READ | PROT_WRITE, MAP_SHARED, g_drm_fd, (off_t)md.offset);
    if (map == MAP_FAILED) {
        logmsg("boot log: mmap: %s", strerror(errno));
        return 0;
    }
    struct bm_fb_cmd fb;
    memset(&fb, 0, sizeof(fb));
    fb.width = dumb.width;
    fb.height = dumb.height;
    fb.pitch = dumb.pitch;
    fb.bpp = 32;
    fb.depth = 24;
    fb.handle = dumb.handle;
    if (ioctl(g_drm_fd, DRM_ADDFB, &fb) < 0) {
        logmsg("boot log: addfb: %s", strerror(errno));
        munmap(map, dumb.size);
        return 0;
    }
    g_map[idx] = map;
    g_maplen[idx] = dumb.size;
    g_fb[idx] = fb.fb_id;
    g_pitch = dumb.pitch;
    return 1;
}

static int set_mode(uint32_t fb_id)
{
    struct bm_crtc set;
    memset(&set, 0, sizeof(set));
    set.set_connectors_ptr = (uint64_t)(uintptr_t)&g_conn;
    set.count_connectors = 1;
    set.crtc_id = g_crtc;
    set.fb_id = fb_id;
    set.mode_valid = 1;
    set.mode = g_mode;
    for (int i = 0; i < 8; i++) {
        if (ioctl(g_drm_fd, DRM_SETCRTC, &set) == 0) return 1;
        usleep(250000);
    }
    return 0;
}

static int drm_open_path(const char *path)
{
    g_drm_fd = open(path, O_RDWR | O_CLOEXEC);
    if (g_drm_fd < 0) { logmsg("boot log: open %s: %s", path, strerror(errno)); return 0; }
    uint32_t fb_ids[64], crtc_ids[64], conn_ids[64], enc_ids[64];
    memset(fb_ids, 0, sizeof(fb_ids));
    memset(crtc_ids, 0, sizeof(crtc_ids));
    memset(conn_ids, 0, sizeof(conn_ids));
    memset(enc_ids, 0, sizeof(enc_ids));
    struct bm_card_res res;
    memset(&res, 0, sizeof(res));
    res.fb_id_ptr = (uint64_t)(uintptr_t)fb_ids;
    res.crtc_id_ptr = (uint64_t)(uintptr_t)crtc_ids;
    res.connector_id_ptr = (uint64_t)(uintptr_t)conn_ids;
    res.encoder_id_ptr = (uint64_t)(uintptr_t)enc_ids;
    res.count_fbs = res.count_crtcs = res.count_connectors = res.count_encoders = 64;
    if (ioctl(g_drm_fd, DRM_GETRESOURCES, &res) < 0) {
        logmsg("boot log: getresources: %s", strerror(errno));
        return 0;
    }
    if (res.count_fbs > 64 || res.count_crtcs > 64 || res.count_connectors > 64 || res.count_encoders > 64) {
        logmsg("boot log: too many resources");
        return 0;
    }
    if (!setup_crtc(&res, crtc_ids, conn_ids)) { logmsg("boot log: no connected connector"); return 0; }
    if (g_probe) return 1;

    for (int i = 0; i < 8; i++) {
        if (ioctl(g_drm_fd, DRM_SET_MASTER) == 0) { g_master = 1; break; }
        usleep(250000);
    }
    if (!g_master) logmsg("boot log: no DRM master: %s", strerror(errno));

    struct bm_crtc off;
    memset(&off, 0, sizeof(off));
    off.crtc_id = g_crtc;
    ioctl(g_drm_fd, DRM_SETCRTC, &off);   /* the composer's teardown can leave planes off */

    for (int i = 0; i < 2; i++)
        if (!add_fb(i)) return 0;
    if (!set_mode(g_fb[0])) { logmsg("boot log: setcrtc failed: %s", strerror(errno)); return 0; }
    power_on();
    return 1;
}

/* The panel is not always card0 (the A55's DSI connector is card1): try
 * each card, as bootmenu does. */
static int drm_open(void)
{
    for (int i = 0; i < 6; i++) {
        char path[32];
        snprintf(path, sizeof(path), "/dev/dri/card%d", i);
        if (drm_open_path(path)) return 1;
        if (g_drm_fd >= 0) { close(g_drm_fd); g_drm_fd = -1; }
        for (int b = 0; b < 2; b++)
            if (g_map[b]) { munmap(g_map[b], g_maplen[b]); g_map[b] = NULL; }
        g_master = 0;
    }
    logmsg("boot log: no DRM card with a connected panel");
    return 0;
}

static void drm_commit(canvas *c)
{
    for (int b = 0; b < 2; b++) {
        if (!g_map[b]) continue;
        for (int y = 0; y < c->h; y++) {
            size_t off = (size_t)y * g_pitch;
            if (off + (size_t)c->w * 4 > g_maplen[b]) break;
            memcpy(g_map[b] + off, c->px + (size_t)y * c->w, (size_t)c->w * 4);
        }
    }
    struct bm_fb_dirty dirty;
    memset(&dirty, 0, sizeof(dirty));
    dirty.fb_id = g_fb[g_front];
    ioctl(g_drm_fd, DRM_DIRTYFB, &dirty);
}

/* The DPU self-refreshes 50 ms after the last commit; flip between the two
 * buffers while the log waits. */
static void drm_keepalive(void)
{
    static long long last;
    long long now = now_ms();
    if (last && now - last < 30) return;
    last = now;
    int next = 1 - g_front;
    struct bm_page_flip flip;
    memset(&flip, 0, sizeof(flip));
    flip.crtc_id = g_crtc;
    flip.fb_id = g_fb[next];
    if (ioctl(g_drm_fd, DRM_PAGE_FLIP, &flip) == 0) { g_front = next; return; }
    if (errno == EINVAL) set_mode(g_fb[g_front]);
}

static void drm_close(void)
{
    if (g_drm_fd < 0) return;
    if (g_master) ioctl(g_drm_fd, DRM_DROP_MASTER);
    g_master = 0;
    for (int i = 0; i < 2; i++)
        if (g_map[i]) { munmap(g_map[i], g_maplen[i]); g_map[i] = NULL; }
    close(g_drm_fd);
    g_drm_fd = -1;
}

/* ---- the screen ------------------------------------------------------------------------------------------------- */

typedef struct {
    char line[256];
    int error;
} log_line;

#define LOG_LINES 512

static int read_text(const char *dir, const char *name, char *out, size_t n)
{
    char path[512];
    snprintf(path, sizeof(path), "%s/%s", dir, name);
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    size_t r = fread(out, 1, n - 1, f);
    fclose(f);
    out[r] = 0;
    out[strcspn(out, "\r\n")] = 0;
    return 1;
}

static int read_file(const char *path, char *buf, size_t n)
{
    FILE *f = fopen(path, "r");
    if (!f) return 0;
    size_t r = fread(buf, 1, n - 1, f);
    fclose(f);
    buf[r] = 0;
    return (int)r;
}

static int is_error(const char *s)
{
    return strstr(s, " E ") || strstr(s, "error") || strstr(s, "Error") ||
           strstr(s, "panic") || strstr(s, "Panic") || strstr(s, "denied") ||
           strstr(s, "Denied") || strstr(s, "failed") || strstr(s, "Failed") ||
           strstr(s, "!!") || strstr(s, "fault") || strstr(s, "Fault");
}

/* The last lines of xnuhost's log, wrapped to the screen: the XNU console. */
static int load_log(const char *path, log_line *out, int cols)
{
    static char buf[98304];
    int r = read_file(path, buf, sizeof(buf));
    if (r <= 0) return 0;
    /* Start at a line boundary unless the file is smaller than the buffer. */
    char *p = buf;
    if (r == (int)sizeof(buf) - 1) {
        char *nl = strchr(buf, '\n');
        if (nl) p = nl + 1;
    }
    int nlines = 0;
    char *save;
    for (char *line = strtok_r(p, "\n", &save); line; line = strtok_r(NULL, "\n", &save)) {
        int len = (int)strlen(line), err = is_error(line);
        if (!len) continue;
        for (int off = 0; off < len; off += cols) {
            int take = len - off > cols ? cols : len - off;
            if (nlines == LOG_LINES) {
                memmove(out, out + 1, sizeof(out[0]) * (LOG_LINES - 1));
                nlines--;
            }
            memcpy(out[nlines].line, line + off, (size_t)take);
            out[nlines].line[take] = 0;
            out[nlines].error = err;
            nlines++;
        }
    }
    return nlines;
}

int main(int argc, char **argv)
{
    const char *dir = argc > 1 ? argv[1] : getenv("ONEOS_BOOT_DIR");
    const char *log = argc > 2 ? argv[2] : getenv("ONEOS_BOOT_LOG_FILE");
    if (dir && strcmp(dir, "--probe") == 0) {
        g_probe = 1;
        if (!drm_open()) return 1;
        drm_close();
        return 0;
    }
    if (!dir || !log) { fprintf(stderr, "usage: oneos_boot_log DIR LOG\n"); return 2; }
    char sess[384];
    snprintf(sess, sizeof(sess), "%s", log);
    char *sl = strrchr(sess, '/');
    if (sl) *sl = 0;

    char gen[128] = "";
    read_text(dir, "generation", gen, sizeof(gen));

    signal(SIGPIPE, SIG_IGN);
    setenv("PATH", "/system/bin:/system/xbin:/vendor/bin:/sbin:/bin:/usr/bin:/usr/sbin", 1);
    composer_stop();
    if (!drm_open()) { composer_restore(); return 1; }

    canvas c = { g_w, g_h, calloc((size_t)g_w * (size_t)g_h, sizeof(uint32_t)) };
    if (!c.px) { drm_close(); composer_restore(); return 1; }

    const int scale = 2;
    const int adv = BM_FONT_ADVANCE * scale;
    const int lh = BM_FONT_H * scale;
    const int cols = g_w / adv;
    const int rows = (g_h - 6 * lh) / lh;
    static log_line lines[LOG_LINES];
    int nlines = 0;
    int dirty = 1, published = 0;
    long long last_log = 0, last_status = 0, log_sig = -1;
    char status[256] = "", title[128] = "", hint[256] = "", prog[64] = "";
    char prev_status[256] = "", prev_title[128] = "", prev_hint[256] = "", prev_prog[64] = "";

    while (1) {
        char path[512];
        snprintf(path, sizeof(path), "%s/stop", dir);
        if (access(path, F_OK) == 0) break;
        if (gen[0]) {
            char now_gen[128] = "";
            if (read_text(dir, "generation", now_gen, sizeof(now_gen)) && strcmp(now_gen, gen) != 0) break;
        }
        snprintf(path, sizeof(path), "%s/ready", sess);   /* iOS's first frame */
        if (access(path, F_OK) == 0) break;

        long long now = now_ms();
        if (now - last_log >= 200) {
            last_log = now;
            struct stat ls;
            if (stat(log, &ls) == 0) {
                long long sig = (long long)ls.st_size ^ ((long long)ls.st_mtime << 20);
                if (sig != log_sig) {
                    log_sig = sig;
                    nlines = load_log(log, lines, cols);
                    dirty = 1;
                }
            }
        }
        if (now - last_status >= 500) {
            last_status = now;
            read_text(dir, "status", status, sizeof(status));
            read_text(dir, "title", title, sizeof(title));
            read_text(dir, "hint", hint, sizeof(hint));
            read_text(dir, "progress", prog, sizeof(prog));
            if (strcmp(status, prev_status) || strcmp(title, prev_title) ||
                strcmp(hint, prev_hint) || strcmp(prog, prev_prog)) {
                snprintf(prev_status, sizeof(prev_status), "%s", status);
                snprintf(prev_title, sizeof(prev_title), "%s", title);
                snprintf(prev_hint, sizeof(prev_hint), "%s", hint);
                snprintf(prev_prog, sizeof(prev_prog), "%s", prog);
                dirty = 1;
            }
        }
        if (dirty) {
            dirty = 0;
            cnv_fill(&c, COL_BG);
            cnv_text(&c, adv, lh, scale, COL_TITLE, title[0] ? title : "Starting iOS 27");
            cnv_text(&c, adv, lh * 2, scale, COL_STATUS, status);
            if (prog[0]) {
                unsigned step = 0, steps = 0;
                double frac = 0;
                if (sscanf(prog, "%u %u %lf", &step, &steps, &frac) == 3 && steps) {
                    int by = lh * 3 + lh / 3;
                    int bw = g_w - 4 * adv;
                    cnv_rect(&c, 2 * adv, by, bw, 6 * scale, COL_BAR);
                    int fill = (int)(bw * (frac < 0 ? 0 : frac > 1 ? 1 : frac));
                    if (fill > 0) cnv_rect(&c, 2 * adv, by, fill, 6 * scale, COL_TITLE);
                    char ln[96];
                    snprintf(ln, sizeof(ln), "Step %u of %u", step, steps);
                    cnv_text(&c, 2 * adv, by + 14 * scale, scale, COL_DIM, ln);
                }
            }
            int top = 6 * lh;
            int first = nlines > rows ? nlines - rows : 0;
            for (int i = first; i < nlines; i++)
                cnv_text(&c, adv / 2, top + (i - first) * lh, scale,
                         lines[i].error ? COL_ERROR : COL_LOG, lines[i].line);
            if (hint[0])
                cnv_text(&c, adv / 2, g_h - lh - lh / 2, scale, COL_HINT, hint);
            drm_commit(&c);
        }
        drm_keepalive();
        if (!published) {
            char tmp[512], rd[512];
            snprintf(tmp, sizeof(tmp), "%s/ready.%d", dir, (int)getpid());
            snprintf(rd, sizeof(rd), "%s/ready", dir);
            FILE *f = fopen(tmp, "w");
            if (f) {
                fprintf(f, "%d %s\n", (int)getpid(), gen);
                if (fclose(f) == 0 && rename(tmp, rd) == 0) published = 1;
                else unlink(tmp);
            }
        }
        usleep(100000);
    }

    drm_close();
    free(c.px);
    char rd[512];
    snprintf(rd, sizeof(rd), "%s/ready", dir);
    if (published) {
        char have[256] = "";
        if (read_text(dir, "ready", have, sizeof(have))) {
            char want[160];
            snprintf(want, sizeof(want), "%d %s", (int)getpid(), gen);
            if (strcmp(have, want) == 0) unlink(rd);
        }
    }
    composer_restore();
    {
        char tmp[512];
        snprintf(tmp, sizeof(tmp), "%s/handoff.%d", dir, (int)getpid());
        FILE *f = fopen(tmp, "w");
        if (f) {
            fprintf(f, "%d\n", (int)getpid());
            if (fclose(f) != 0) unlink(tmp);
            else {
                char hf[512];
                snprintf(hf, sizeof(hf), "%s/handoff", dir);
                rename(tmp, hf);
            }
        }
    }
    return 0;
}
