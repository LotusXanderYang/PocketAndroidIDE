#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <unistd.h>

/* MIT. Resolve GCC subprocess names to APK-installed executable libraries. */
static const char *mapped(const char *name) {
    const char *base = strrchr(name, '/');
    base = base ? base + 1 : name;
    if (!strcmp(base, "cc1")) return "libesp_cc1.so";
    if (!strcmp(base, "cc1plus")) return "libesp_cc1plus.so";
    if (!strcmp(base, "collect2")) return "libesp_collect2.so";
    if (!strcmp(base, "as") || !strcmp(base, "xtensa-esp32s3-elf-as")) return "libesp_as.so";
    if (!strcmp(base, "ld") || !strcmp(base, "xtensa-esp32s3-elf-ld")) return "libesp_ld.so";
    if (!strcmp(base, "libesp_gpp.so")) return "libesp_gpp.so";
    if (!strcmp(base, "libesp_gcc.so")) return "libesp_gcc.so";
    if (!strcmp(base, "libesp_ld.so")) return "libesp_ld.so";
    return NULL;
}
int main(int argc, char **argv) {
    if (argc == 3 && !strcmp(argv[1], "--kill")) {
        char *end = NULL;
        long number = strtol(argv[2], &end, 10);
        if (!end || *end || number < 2 || number > INT_MAX) return 2;
        pid_t pid = (pid_t)number;
        if (getpgid(pid) != pid) return errno == ESRCH ? 0 : 3;
        return kill(-pid, SIGKILL) == 0 || errno == ESRCH ? 0 : 4;
    }
    int program = 2;
    const char *dir;
    if (argc >= 6 && !strcmp(argv[1], "--driver")) {
        dir = argv[2]; program = 4;
        if (setsid() < 0) { perror("setsid"); return 5; }
        int fd = open(argv[3], O_WRONLY | O_CREAT | O_EXCL, 0600);
        if (fd < 0) { perror("pid file"); return 6; }
        char pid[32]; int size = snprintf(pid, sizeof(pid), "%d", getpid());
        if (write(fd, pid, (size_t)size) != size) { close(fd); return 7; }
        close(fd);
    } else if (argc >= 3) dir = argv[1];
    else return 2;
    const char *cancel = getenv("POCKET_ESP_CANCEL_FILE");
    if (cancel && access(cancel, F_OK) == 0) return 130;
    const char *name = mapped(argv[program]);
    if (!name || dir[0] != '/') { fprintf(stderr, "Unsupported compiler subprocess\n"); return 8; }
    char executable[PATH_MAX];
    if (snprintf(executable, sizeof(executable), "%s/%s", dir, name) >= (int)sizeof(executable)) return 9;
    argv[program] = executable;
    const char *emulator = getenv("POCKET_ESP_EMULATOR");
    if (emulator && !strcmp(emulator, "/usr/bin/qemu-aarch64")) {
        char **forwarded = calloc((size_t)(argc - program + 2), sizeof(char *));
        if (!forwarded) return 10;
        forwarded[0] = (char *)emulator;
        for (int i = program; i < argc; i++) forwarded[i - program + 1] = argv[i];
        execv(emulator, forwarded);
        perror("emulated compiler exec");
        return 127;
    }
    execv(executable, argv + program);
    perror("compiler exec");
    return 127;
}
