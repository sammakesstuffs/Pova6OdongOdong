/*
 * povaled - direct driver for the Tecno Pova 6 back mini-LED (Awinic AW20216)
 * Talks to /dev/aw20216_i2c the same way /vendor/bin/lighteffect does
 * (i2c-dev style ioctls, slave 0x20, page-4 interleaved PWM/scale buffer).
 *
 * CLI:
 *   povaled init                 reset + init chip
 *   povaled off                  all LEDs off
 *   povaled all <0-255>          all LEDs to a level
 *   povaled led <idx> [level]    light a single LED (0..110), others off
 *   povaled gccr <0-255>         global current (overall brightness)
 *   povaled sweep [ms]           light LEDs one by one in path order
 *   povaled record [ms] [every]  sample the LEDs while a stock effect plays
 *   povaled stream               binary frames on stdin:
 *        'F' + 111 bytes   frame (one level per LED)
 *        'G' + 1 byte      global current
 *        'Z'               off
 *        'I'               re-init
 *        'Q'               quit (turns off)
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <stdint.h>
#include <sys/ioctl.h>
#include <time.h>
#include <poll.h>
#include "ledmap.h"

#define DEV "/dev/aw20216_i2c"
#define ADDR 0x20
#define I2C_RETRIES 0x0701
#define I2C_TIMEOUT 0x0702
#define I2C_RDWR    0x0707
#define BUFLEN 432

struct i2c_msg { uint16_t addr, flags, len; uint8_t *buf; };
struct i2c_rdwr { struct i2c_msg *msgs; uint32_t nmsgs; };

static int fd = -1;
static uint8_t gccr = 0x18;

static int xfer(uint8_t reg, const uint8_t *data, int n) {
    uint8_t b[BUFLEN + 1];
    b[0] = reg;
    if (n) memcpy(b + 1, data, n);
    struct i2c_msg m = { ADDR, 0, (uint16_t)(n + 1), b };
    struct i2c_rdwr r = { &m, 1 };
    return ioctl(fd, I2C_RDWR, &r);
}
static int w1(uint8_t reg, uint8_t v) { return xfer(reg, &v, 1); }
static void page(int p) { w1(0xF0, 0xC0 | p); }
static void msleep(int ms) { struct timespec t = { ms / 1000, (ms % 1000) * 1000000L }; nanosleep(&t, 0); }

static int open_dev(void) {
    fd = open(DEV, O_RDWR);
    if (fd < 0) { perror(DEV); return -1; }
    ioctl(fd, I2C_TIMEOUT, 2);
    ioctl(fd, I2C_RETRIES, 1);
    return 0;
}

/* same sequence as the stock init (ops+0x10 in lighteffect) */
static void chip_init(void) {
    page(0);
    w1(0x2F, 0xAE);      /* soft reset */
    msleep(2);
    w1(0x00, 0xB7);      /* GCR: 12 SW lines, chip enable */
    w1(0x46, 0x04);
    w1(0x01, gccr);      /* global current */
    w1(0x00, 0xB0);
    w1(0x81, 0x11);
    w1(0x82, 0x2B);
    w1(0x00, 0xB7);
    w1(0x46, 0x04);
    page(4);
}

static void set_gccr(uint8_t v) { gccr = v; page(0); w1(0x01, gccr); page(4); }

static int lo_off = BUFLEN, hi_off = 0;
static void frame(const uint8_t *lv) {
    uint8_t buf[BUFLEN];
    if (lo_off > hi_off) {
        for (int i = 0; i < LED_COUNT; i++) for (int k = 0; k < 2; k++) {
            if (LEDMAP[i][k] < lo_off) lo_off = LEDMAP[i][k];
            if (LEDMAP[i][k] > hi_off) hi_off = LEDMAP[i][k];
        }
    }
    memset(buf, 0, sizeof buf);
    for (int i = 0; i < LED_COUNT; i++) {
        buf[LEDMAP[i][0]] = lv[i];
        buf[LEDMAP[i][1]] = lv[i] ? 0xFF : 0;
    }
    /* page 4 is selected: interleaved PWM/scale. Always write the whole page from
     * register 0 like the stock player does (partial writes missed some LEDs). */
    xfer(0x00, buf, BUFLEN);
}

/* read `n` bytes starting at register `reg` of the currently selected page */
static int rd(uint8_t reg, uint8_t *out, int n) {
    struct i2c_msg m[2] = { { ADDR, 0, 1, &reg }, { ADDR, 1 /* I2C_M_RD */, (uint16_t)n, out } };
    struct i2c_rdwr r = { m, 2 };
    return ioctl(fd, I2C_RDWR, &r);
}

static long now_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000L + t.tv_nsec / 1000000L;
}

/* Sample what another program (the stock lighteffect) is showing, without touching
 * the chip state: assumes page 4 is selected, as the stock player leaves it. */
static int record(int dur_ms, int every_ms) {
    uint8_t buf[BUFLEN];
    int lo = BUFLEN, hi = 0;
    for (int i = 0; i < LED_COUNT; i++) for (int k = 0; k < 2; k++) {
        if (LEDMAP[i][k] < lo) lo = LEDMAP[i][k];
        if (LEDMAP[i][k] > hi) hi = LEDMAP[i][k];
    }
    long t0 = now_ms();
    while (now_ms() - t0 < dur_ms) {
        long t = now_ms() - t0;
        if (rd((uint8_t)lo, buf + lo, hi - lo + 1) >= 0) {
            printf("%ld", t);
            for (int i = 0; i < LED_COUNT; i++) {
                int v = buf[LEDMAP[i][0]] * buf[LEDMAP[i][1]] / 255;
                printf(" %d", v);
            }
            printf("\n");
            fflush(stdout);
        }
        msleep(every_ms);
    }
    return 0;
}

/* Screen-off watchdog: the kernel LED driver may power the chip down (hwen=0) or reset it
 * when the phone sleeps. Once a second, make sure it is enabled and still configured. */
#define HWEN "/sys/class/leds/aw20216_led/hwen"
static long last_check;
static int watchdog(void) {
    long t = now_ms();
    if (t - last_check < 1000) return 0;
    last_check = t;
    int fixed = 0;
    char b[32] = {0};
    int h = open(HWEN, O_RDONLY);
    if (h >= 0) {
        read(h, b, sizeof b - 1);
        close(h);
        if (strstr(b, "= 0") || b[0] == '0') {
            h = open(HWEN, O_WRONLY);
            if (h >= 0) { write(h, "1", 1); close(h); }
            msleep(5);
            fixed = 1;
        }
    }
    uint8_t gcr = 0;
    page(0);
    if (rd(0x00, &gcr, 1) >= 0 && gcr != 0xB7 && gcr != 0) fixed = 1;   /* only trust a successful read */
    if (fixed) chip_init();
    else page(4);
    return fixed;
}

static int input_ready(void) {
    struct pollfd p = { 0, POLLIN, 0 };
    return poll(&p, 1, 0) > 0 && (p.revents & POLLIN);
}

static void fill(uint8_t v) { uint8_t l[LED_COUNT]; memset(l, v, sizeof l); frame(l); }

static int readn(uint8_t *p, int n) {
    while (n > 0) { ssize_t r = read(0, p, n); if (r <= 0) return -1; p += r; n -= r; }
    return 0;
}

int main(int argc, char **argv) {
    if (argc < 2) { fprintf(stderr, "usage: povaled init|off|all N|led I [N]|gccr N|sweep [ms]|stream|count\n"); return 2; }
    const char *c = argv[1];
    if (!strcmp(c, "count")) { printf("%d\n", LED_COUNT); return 0; }
    if (open_dev()) return 1;
    if (!strcmp(c, "record"))
        return record(argc > 2 ? atoi(argv[2]) : 8000, argc > 3 ? atoi(argv[3]) : 25);
    if (!strcmp(c, "stream")) {
        chip_init();
        fill(0);
        uint8_t cmd, lv[LED_COUNT];
        while (read(0, &cmd, 1) == 1) {
            if (cmd == 'F') {
                if (readn(lv, LED_COUNT)) break;
                /* if newer frames are already waiting, skip this one so we never lag behind */
                if (input_ready()) continue;
                watchdog();
                frame(lv);
            }
            else if (cmd == 'G') { uint8_t v; if (readn(&v, 1)) break; set_gccr(v); }
            else if (cmd == 'Z') fill(0);
            else if (cmd == 'I') { chip_init(); fill(0); }
            else if (cmd == 'Q') break;
        }
        fill(0);
        return 0;
    }
    chip_init();
    if (!strcmp(c, "init")) return 0;
    if (!strcmp(c, "off")) { fill(0); return 0; }
    if (!strcmp(c, "gccr") && argc > 2) { set_gccr(atoi(argv[2])); fill(255); return 0; }
    if (!strcmp(c, "all")) { fill(argc > 2 ? atoi(argv[2]) : 255); return 0; }
    if (!strcmp(c, "led") && argc > 2) {
        uint8_t l[LED_COUNT] = {0};
        int i = atoi(argv[2]);
        if (i >= 0 && i < LED_COUNT) l[i] = argc > 3 ? atoi(argv[3]) : 255;
        frame(l);
        return 0;
    }
    if (!strcmp(c, "sweep")) {
        int ms = argc > 2 ? atoi(argv[2]) : 60;
        uint8_t l[LED_COUNT];
        for (int i = 0; i < LED_COUNT; i++) {
            memset(l, 0, sizeof l); l[i] = 255; frame(l);
            printf("%d\n", i); fflush(stdout);
            msleep(ms);
        }
        fill(0);
        return 0;
    }
    fprintf(stderr, "bad command\n");
    return 2;
}
