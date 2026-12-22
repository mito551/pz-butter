/*
 * casefs.so: case-insensitive file names for a process on a case-sensitive file system (C-319, native Linux).
 * Mods name their files for Windows, where "Smoltvnew.png" finds smoltvnew.png. Load it with LD_PRELOAD and name the folders it applies
 * to in PZB_CASEFS_ROOTS (colon separated, e.g. the Workshop content folder, the game folder and ~/Zomboid); without that variable it
 * does nothing. Only when the real call fails with ENOENT is the path looked at again: each missing component is replaced by the ONE
 * entry of its folder that matches ignoring case (none or several: the call fails as before). Only reads are retried (open without
 * O_CREAT/O_WRONLY/O_RDWR, fopen "r", stat, access, opendir, realpath), so nothing is ever created or overwritten under a different
 * name. Everything that calls libc is covered: Java (java.io, java.nio), FMOD, LWJGL. PZB_CASEFS_LOG=<file> appends every fix.
 * Not covered: static binaries and direct syscalls.
 */
#define _GNU_SOURCE
#include <ctype.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define NEXT(ret, name, args) static ret(*real_##name) args; if (!real_##name) real_##name = dlsym(RTLD_NEXT, #name)

static char *roots[16];
static size_t nroots;
static int logfd = -1;
static pthread_once_t once = PTHREAD_ONCE_INIT;
static __thread int busy;

/* paths found to have no match: a program probes the same missing files again and again (the game does, by the thousand), so each is looked
 * up once. Only the retry is skipped: the real call always runs first, so a file that appears later under its exact name is still found. */
#define NEG_SLOTS (1u << 16)
static unsigned long long neg[NEG_SLOTS];
static unsigned long long hash_path(const char *s) {
    unsigned long long h = 1469598103934665603ULL;
    for (; *s; s++) h = (h ^ (unsigned char)*s) * 1099511628211ULL;
    return h | 1;
}

static void init(void) {
    const char *r = getenv("PZB_CASEFS_ROOTS");
    if (!r || !*r) return;
    char *copy = strdup(r), *save = NULL;
    for (char *t = strtok_r(copy, ":", &save); t && nroots < 16; t = strtok_r(NULL, ":", &save)) {
        size_t n = strlen(t);
        while (n > 1 && t[n - 1] == '/') t[--n] = 0;
        if (n) roots[nroots++] = strdup(t);
    }
    free(copy);
    const char *l = getenv("PZB_CASEFS_LOG");
    if (l && *l) {
        NEXT(int, open64, (const char *, int, ...));
        if (real_open64) logfd = real_open64(l, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
    }
}

static int under_roots(const char *abs) {
    for (size_t i = 0; i < nroots; i++) {
        size_t n = strlen(roots[i]);
        if (!strncmp(abs, roots[i], n) && (abs[n] == '/' || abs[n] == 0)) return 1;
    }
    return 0;
}

/* ---- folder listings, one per folder, valid while the folder's modification time is unchanged ---- */
struct listing { char dir[PATH_MAX]; struct timespec mtime; char **names; size_t n; int used; };
static struct listing cache[64];
static size_t next_slot;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

static void drop(struct listing *l) {
    for (size_t i = 0; i < l->n; i++) free(l->names[i]);
    free(l->names);
    l->names = NULL; l->n = 0; l->used = 0;
}

/* the entries of dir that equal name ignoring case: returns the count, the first in out */
static int match(const char *dir, const char *name, char *out, size_t outn) {
    NEXT(int, stat64, (const char *, struct stat64 *));
    NEXT(DIR *, opendir, (const char *));
    NEXT(struct dirent64 *, readdir64, (DIR *));
    NEXT(int, closedir, (DIR *));
    struct stat64 st;
    if (!real_stat64 || !real_opendir || !real_readdir64 || !real_closedir || real_stat64(dir, &st) != 0) return 0;
    int count = 0;
    pthread_mutex_lock(&lock);
    struct listing *l = NULL;
    for (size_t i = 0; i < 64; i++)
        if (cache[i].used && !strcmp(cache[i].dir, dir)) { l = &cache[i]; break; }
    if (l && (l->mtime.tv_sec != st.st_mtim.tv_sec || l->mtime.tv_nsec != st.st_mtim.tv_nsec)) { drop(l); l = NULL; }
    if (!l) {
        DIR *d = real_opendir(dir);
        if (!d) { pthread_mutex_unlock(&lock); return 0; }
        l = &cache[next_slot++ % 64];
        drop(l);
        snprintf(l->dir, sizeof l->dir, "%s", dir);
        l->mtime = st.st_mtim;
        size_t cap = 64;
        l->names = malloc(cap * sizeof *l->names);
        struct dirent64 *e;
        while ((e = real_readdir64(d))) {
            if (l->n == cap) { cap *= 2; l->names = realloc(l->names, cap * sizeof *l->names); }
            l->names[l->n++] = strdup(e->d_name);
        }
        real_closedir(d);
        l->used = 1;
    }
    for (size_t i = 0; i < l->n; i++)
        if (!strcasecmp(l->names[i], name)) { if (!count) snprintf(out, outn, "%s", l->names[i]); count++; }
    pthread_mutex_unlock(&lock);
    return count;
}

/*
 * The existing path that path (relative to dirfd, AT_FDCWD for the working folder) means ignoring case, in out; 1 when it differs from
 * the path as given. Only paths under a root are looked at.
 */
static int fix_path(int dirfd, const char *path, char *out, size_t outn) {
    pthread_once(&once, init);
    if (!nroots || !path || !*path || busy) return 0;
    NEXT(int, lstat64, (const char *, struct stat64 *));
    NEXT(ssize_t, readlink, (const char *, char *, size_t));
    if (!real_lstat64 || !real_readlink) return 0;
    busy = 1;
    int found = 0;
    char abs[PATH_MAX], cur[PATH_MAX], comp[NAME_MAX + 1];
    if (path[0] == '/') snprintf(abs, sizeof abs, "%s", path);
    else {
        char base[PATH_MAX];
        if (dirfd == AT_FDCWD) { if (!getcwd(base, sizeof base)) goto done; }
        else {
            char link[64];
            snprintf(link, sizeof link, "/proc/self/fd/%d", dirfd);
            ssize_t n = real_readlink(link, base, sizeof base - 1);
            if (n <= 0) goto done;
            base[n] = 0;
        }
        if (snprintf(abs, sizeof abs, "%s/%s", base, path) >= (int)sizeof abs) goto done;
    }
    if (!under_roots(abs)) goto done;
    unsigned long long h = hash_path(abs);
    if (__atomic_load_n(&neg[h & (NEG_SLOTS - 1)], __ATOMIC_RELAXED) == h) goto done;
    cur[0] = 0;
    for (const char *p = abs; *p;) {
        while (*p == '/') p++;
        if (!*p) break;
        size_t n = strcspn(p, "/");
        if (n > NAME_MAX) goto done;
        memcpy(comp, p, n); comp[n] = 0;
        p += n;
        if (!strcmp(comp, ".")) continue;
        if (!strcmp(comp, "..")) { char *s = strrchr(cur, '/'); if (s) *s = 0; continue; }
        size_t len = strlen(cur);
        if (len + 1 + n >= sizeof cur) goto done;
        snprintf(cur + len, sizeof cur - len, "/%s", comp);
        struct stat64 st;
        if (real_lstat64(cur, &st) == 0) continue;
        cur[len] = 0;
        char hit[NAME_MAX + 1];
        if (match(len ? cur : "/", comp, hit, sizeof hit) != 1) { __atomic_store_n(&neg[h & (NEG_SLOTS - 1)], h, __ATOMIC_RELAXED); goto done; }
        snprintf(cur + len, sizeof cur - len, "/%s", hit);
    }
    if (cur[0] && strcmp(cur, abs) && strlen(cur) < outn) {
        snprintf(out, outn, "%s", cur);
        found = 1;
        if (logfd >= 0) { NEXT(ssize_t, write, (int, const void *, size_t)); char b[2 * PATH_MAX + 8]; int k = snprintf(b, sizeof b, "%s -> %s\n", abs, cur); if (real_write && k > 0) (void)real_write(logfd, b, (size_t)k); }
    }
done:
    busy = 0;
    return found;
}

static int readonly(int flags) {
    return (flags & O_ACCMODE) == O_RDONLY && !(flags & (O_CREAT | O_TRUNC | O_TMPFILE));
}

int open64(const char *path, int flags, ...) {
    NEXT(int, open64, (const char *, int, ...));
    mode_t mode = 0;
    if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, mode_t); va_end(ap); }
    int r = real_open64(path, flags, mode);
    if (r < 0 && errno == ENOENT && readonly(flags)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(AT_FDCWD, path, fx, sizeof fx)) { r = real_open64(fx, flags, mode); if (r >= 0) return r; }
        errno = e;
    }
    return r;
}
int open(const char *path, int flags, ...) {
    NEXT(int, open, (const char *, int, ...));
    mode_t mode = 0;
    if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, mode_t); va_end(ap); }
    int r = real_open(path, flags, mode);
    if (r < 0 && errno == ENOENT && readonly(flags)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(AT_FDCWD, path, fx, sizeof fx)) { r = real_open(fx, flags, mode); if (r >= 0) return r; }
        errno = e;
    }
    return r;
}
int openat64(int dirfd, const char *path, int flags, ...) {
    NEXT(int, openat64, (int, const char *, int, ...));
    mode_t mode = 0;
    if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, mode_t); va_end(ap); }
    int r = real_openat64(dirfd, path, flags, mode);
    if (r < 0 && errno == ENOENT && readonly(flags)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(dirfd, path, fx, sizeof fx)) { r = real_openat64(AT_FDCWD, fx, flags, mode); if (r >= 0) return r; }
        errno = e;
    }
    return r;
}
int openat(int dirfd, const char *path, int flags, ...) {
    NEXT(int, openat, (int, const char *, int, ...));
    mode_t mode = 0;
    if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = va_arg(ap, mode_t); va_end(ap); }
    int r = real_openat(dirfd, path, flags, mode);
    if (r < 0 && errno == ENOENT && readonly(flags)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(dirfd, path, fx, sizeof fx)) { r = real_openat(AT_FDCWD, fx, flags, mode); if (r >= 0) return r; }
        errno = e;
    }
    return r;
}

/* A JVM built against glibc before 2.33 (the game's own JRE, Temurin) calls stat and lstat through these, with a version argument.
 * glibc keeps them as old-version symbols only, so plain dlsym does not find them. */
#define OLD_STAT(name, type) \
    int name(int ver, const char *path, type *st) { \
        static int (*real)(int, const char *, type *); \
        if (!real) real = dlvsym(RTLD_NEXT, #name, "GLIBC_2.2.5"); \
        if (!real) real = dlsym(RTLD_NEXT, #name); \
        if (!real) { errno = ENOSYS; return -1; } \
        int r = real(ver, path, st); \
        if (r != 0 && errno == ENOENT) { \
            int e = errno; char fx[PATH_MAX]; \
            if (fix_path(AT_FDCWD, path, fx, sizeof fx) && (r = real(ver, fx, st)) == 0) return 0; \
            errno = e; r = -1; \
        } \
        return r; \
    }
OLD_STAT(__xstat, struct stat)
OLD_STAT(__xstat64, struct stat64)
OLD_STAT(__lxstat, struct stat)
OLD_STAT(__lxstat64, struct stat64)

static int read_mode(const char *m) { return m && (m[0] == 'r') && !strchr(m, '+'); }
FILE *fopen64(const char *path, const char *mode) {
    NEXT(FILE *, fopen64, (const char *, const char *));
    FILE *f = real_fopen64(path, mode);
    if (!f && errno == ENOENT && read_mode(mode)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(AT_FDCWD, path, fx, sizeof fx) && (f = real_fopen64(fx, mode))) return f;
        errno = e;
    }
    return f;
}
FILE *fopen(const char *path, const char *mode) {
    NEXT(FILE *, fopen, (const char *, const char *));
    FILE *f = real_fopen(path, mode);
    if (!f && errno == ENOENT && read_mode(mode)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(AT_FDCWD, path, fx, sizeof fx) && (f = real_fopen(fx, mode))) return f;
        errno = e;
    }
    return f;
}

#define STAT1(name, type) \
    int name(const char *path, type *st) { \
        NEXT(int, name, (const char *, type *)); \
        int r = real_##name(path, st); \
        if (r != 0 && errno == ENOENT) { int e = errno; char fx[PATH_MAX]; if (fix_path(AT_FDCWD, path, fx, sizeof fx) && (r = real_##name(fx, st)) == 0) return 0; errno = e; r = -1; } \
        return r; }
STAT1(stat, struct stat)
STAT1(stat64, struct stat64)
STAT1(lstat, struct stat)
STAT1(lstat64, struct stat64)

#define STATAT(name, type) \
    int name(int dirfd, const char *path, type *st, int flags) { \
        NEXT(int, name, (int, const char *, type *, int)); \
        int r = real_##name(dirfd, path, st, flags); \
        if (r != 0 && errno == ENOENT) { int e = errno; char fx[PATH_MAX]; if (fix_path(dirfd, path, fx, sizeof fx) && (r = real_##name(AT_FDCWD, fx, st, flags)) == 0) return 0; errno = e; r = -1; } \
        return r; }
STATAT(fstatat, struct stat)
STATAT(fstatat64, struct stat64)

int statx(int dirfd, const char *path, int flags, unsigned int mask, struct statx *stx) {
    NEXT(int, statx, (int, const char *, int, unsigned int, struct statx *));
    int r = real_statx(dirfd, path, flags, mask, stx);
    if (r != 0 && errno == ENOENT && path) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(dirfd, path, fx, sizeof fx) && (r = real_statx(AT_FDCWD, fx, flags, mask, stx)) == 0) return 0;
        errno = e; r = -1;
    }
    return r;
}

int access(const char *path, int mode) {
    NEXT(int, access, (const char *, int));
    int r = real_access(path, mode);
    if (r != 0 && errno == ENOENT && !(mode & W_OK)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(AT_FDCWD, path, fx, sizeof fx) && (r = real_access(fx, mode)) == 0) return 0;
        errno = e; r = -1;
    }
    return r;
}
int faccessat(int dirfd, const char *path, int mode, int flags) {
    NEXT(int, faccessat, (int, const char *, int, int));
    int r = real_faccessat(dirfd, path, mode, flags);
    if (r != 0 && errno == ENOENT && !(mode & W_OK)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(dirfd, path, fx, sizeof fx) && (r = real_faccessat(AT_FDCWD, fx, mode, flags)) == 0) return 0;
        errno = e; r = -1;
    }
    return r;
}

int euidaccess(const char *path, int mode) {
    NEXT(int, euidaccess, (const char *, int));
    int r = real_euidaccess(path, mode);
    if (r != 0 && errno == ENOENT && !(mode & W_OK)) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(AT_FDCWD, path, fx, sizeof fx) && (r = real_euidaccess(fx, mode)) == 0) return 0;
        errno = e; r = -1;
    }
    return r;
}
int eaccess(const char *path, int mode) { return euidaccess(path, mode); }

DIR *opendir(const char *path) {
    NEXT(DIR *, opendir, (const char *));
    DIR *d = real_opendir(path);
    if (!d && errno == ENOENT) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(AT_FDCWD, path, fx, sizeof fx) && (d = real_opendir(fx))) return d;
        errno = e;
    }
    return d;
}

char *realpath(const char *path, char *resolved) {
    NEXT(char *, realpath, (const char *, char *));
    char *r = real_realpath(path, resolved);
    if (!r && errno == ENOENT) {
        int e = errno; char fx[PATH_MAX];
        if (fix_path(AT_FDCWD, path, fx, sizeof fx) && (r = real_realpath(fx, resolved))) return r;
        errno = e;
    }
    return r;
}
