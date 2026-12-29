/*
 * Root keyboard grab helper for HyperWin.
 *
 * Android's PhoneWindowManager handles some reserved shortcuts (Win+D, Win+L, ...)
 * before an accessibility key filter or an activity sees them. A root process can
 * take an exclusive EVIOCGRAB on the keyboard evdev nodes instead: Android's
 * InputReader then receives nothing from those devices and this helper streams the
 * raw key codes to the app, which forwards them to the Windows guest.
 *
 * Only devices that look like a normal keyboard are grabbed. Devices with EV_REL or
 * EV_ABS (touchscreens, touchpads, mice) are deliberately left to Android, so
 * touch, pointer and gesture handling are not changed.
 *
 * Protocol on stdout, one line per record:
 *   READY <count>
 *   K <linux key code> <0 release | 1 press | 2 repeat>
 * Anything else is a diagnostic line. Closing stdin makes the helper exit and
 * closing its evdev file descriptors releases the kernel grabs.
 */
#define _GNU_SOURCE

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

#define MAX_DEVICES 32
#define BITS(field) (((field) + 7) / 8)

static volatile sig_atomic_t stopped = 0;

static void stop_signal(int sig) {
    (void)sig;
    stopped = 1;
}

static bool bit_set(const unsigned char *bits, unsigned int bit) {
    return (bits[bit / 8] & (1u << (bit % 8))) != 0;
}

/* Returns a grabbed, non-blocking evdev fd, or -1 when the node is not a keyboard. */
static int open_keyboard(const char *path) {
    int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) return -1;

    unsigned char evbits[BITS(EV_MAX)];
    unsigned char keybits[BITS(KEY_MAX)];
    memset(evbits, 0, sizeof evbits);
    memset(keybits, 0, sizeof keybits);

    if (ioctl(fd, EVIOCGBIT(0, sizeof evbits), evbits) < 0) {
        close(fd);
        return -1;
    }
    if (!bit_set(evbits, EV_KEY)) {
        close(fd);
        return -1;
    }
    /* Touchscreens, touchpads and mice usually expose EV_ABS/EV_REL. Keep them on
     * Android; this helper only takes the keyboard. */
    if (bit_set(evbits, EV_REL) || bit_set(evbits, EV_ABS)) {
        close(fd);
        return -1;
    }
    if (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof keybits), keybits) < 0) {
        close(fd);
        return -1;
    }
    /* Normal typing keys identify a keyboard; power/consumer-only nodes do not. */
    if (!bit_set(keybits, KEY_A) || !bit_set(keybits, KEY_Z) || !bit_set(keybits, KEY_ENTER)) {
        close(fd);
        return -1;
    }

    char name[128];
    memset(name, 0, sizeof name);
    if (ioctl(fd, EVIOCGNAME(sizeof name - 1), name) >= 0) {
        if (strstr(name, "WakeUp") || strstr(name, "gpio-keys")) {
            close(fd);
            return -1;
        }
    }

    if (ioctl(fd, EVIOCGRAB, (void *)1) < 0) {
        dprintf(2, "# EVIOCGRAB %s failed: %s\n", path, strerror(errno));
        close(fd);
        return -1;
    }
    dprintf(2, "# grabbed %s (%s)\n", path, name[0] ? name : "keyboard");
    return fd;
}

int main(void) {
    signal(SIGINT, stop_signal);
    signal(SIGTERM, stop_signal);
    signal(SIGPIPE, SIG_IGN);

    int fds[MAX_DEVICES];
    int count = 0;
    DIR *dir = opendir("/dev/input");
    if (!dir) {
        dprintf(2, "# open /dev/input failed: %s\n", strerror(errno));
        return 1;
    }
    struct dirent *entry;
    while ((entry = readdir(dir)) != NULL && count < MAX_DEVICES) {
        if (strncmp(entry->d_name, "event", 5) != 0) continue;
        char path[64];
        snprintf(path, sizeof path, "/dev/input/%s", entry->d_name);
        int fd = open_keyboard(path);
        if (fd >= 0) fds[count++] = fd;
    }
    closedir(dir);

    if (count == 0) {
        dprintf(2, "# no keyboard device could be grabbed\n");
        return 1;
    }
    dprintf(1, "READY %d\n", count);

    while (!stopped) {
        struct pollfd pfds[MAX_DEVICES + 1];
        int map[MAX_DEVICES + 1];
        nfds_t nfds = 0;
        /* stdin: app holds the write end; EOF/hangup means the app is gone. */
        pfds[nfds].fd = STDIN_FILENO;
        pfds[nfds].events = POLLIN;
        map[nfds++] = -1;
        for (int i = 0; i < count; i++) {
            pfds[nfds].fd = fds[i];
            pfds[nfds].events = POLLIN;
            pfds[nfds].revents = 0;
            map[nfds++] = i;
        }
        int ready = poll(pfds, nfds, 1000);
        if (ready < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (ready == 0) continue;

        if (pfds[0].revents & (POLLIN | POLLHUP | POLLERR | POLLNVAL)) {
            char buf[64];
            ssize_t n = read(STDIN_FILENO, buf, sizeof buf);
            if (n <= 0) break;
            if (memchr(buf, 'q', (size_t)n) || memchr(buf, 'Q', (size_t)n)) break;
        }

        for (nfds_t p = 1; p < nfds; p++) {
            int idx = map[p];
            if (pfds[p].revents == 0) continue;
            if (pfds[p].revents & (POLLHUP | POLLERR | POLLNVAL)) {
                close(fds[idx]);
                fds[idx] = -1;
                continue;
            }
            if (!(pfds[p].revents & POLLIN)) continue;
            while (true) {
                struct input_event ev;
                ssize_t n = read(fds[idx], &ev, sizeof ev);
                if (n < 0) {
                    if (errno == EINTR) continue;
                    break;
                }
                if (n == 0) break;
                if (n != (ssize_t)sizeof ev) continue;
                if (ev.type == EV_KEY && (ev.value == 0 || ev.value == 1 || ev.value == 2)) {
                    dprintf(1, "K %u %d\n", (unsigned)ev.code, ev.value);
                }
            }
        }

        /* Drop closed devices; if none remain, end the session so the app can report it. */
        int kept = 0;
        for (int i = 0; i < count; i++) {
            if (fds[i] < 0) continue;
            if (kept != i) fds[kept] = fds[i];
            kept++;
        }
        count = kept;
        if (count == 0) break;
    }

    for (int i = 0; i < count; i++) {
        if (fds[i] >= 0) close(fds[i]);
    }
    return 0;
}
