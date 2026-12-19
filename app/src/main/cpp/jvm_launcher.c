/*
 * liblaunch.so —— PIE JVM 启动器（dlopen FCL/Pojav JRE 的 libjli.so）
 *
 * 借鉴 EdgeCube / FoldCraftLauncher 设计：
 *   Android targetSdk >= 29 起不允许直接 execve app_data_file 中的 ELF，
 *   但 nativeLibraryDir 下的可执行 PIE 文件可以运行，并 dlopen filesDir 里的 libjli.so。
 *   本文件编译为可执行 ELF 并命名为 liblaunch.so 随 APK 打入 lib/<abi>/。
 *
 * 与 Kotlin 侧的约定：
 *   env JAVA_HOME        必填。JRE home；argv[0] 设为 "$JAVA_HOME/bin/java"
 *   env LD_LIBRARY_PATH  JRE 的 lib 与 lib/server 目录
 *   env EC_LIBJLI        选填。libjli.so 绝对路径
 *   argv[1..]            已展开 @argfile 的 JVM/服务端参数
 */

#include <android/log.h>
#include <dirent.h>
#include <dlfcn.h>
#include <limits.h>
#include <malloc.h>
#include <signal.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define TAG "MinexaJvmLaunch"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...)                                                    \
    do {                                                             \
        __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__);    \
        fprintf(stderr, "[liblaunch] ");                             \
        fprintf(stderr, __VA_ARGS__);                                \
        fputc('\n', stderr);                                         \
        fflush(stderr);                                              \
    } while (0)

#ifndef M_BIONIC_SET_HEAP_TAGGING_LEVEL
#define M_BIONIC_SET_HEAP_TAGGING_LEVEL (-204)
#endif
#ifndef M_HEAP_TAGGING_LEVEL_NONE
#define M_HEAP_TAGGING_LEVEL_NONE 0
#endif
#define ANDROID_MALLOPT_SET_HEAP_TAGGING_LEVEL 8

static int g_heap_tag_attempted = 0;
static int g_heap_tag_disabled = 0;
static int g_heap_tag_mallopt_ret = -1;
static int g_heap_tag_android_ret = -1;

/*
 * 在任何堆分配之前（.init_array 构造函数阶段）关闭 bionic 堆指针标签（TBI / MTE）：
 *   1. Android 12+（API 31+）：公开 mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL=-204, 0)，返回 1 表示成功
 *   2. Android 11（API 30）：私有 android_mallopt(8, &level, sizeof(level))，返回 true 表示成功
 * 构造函数中不调用 LOGI / fprintf，避免在关标签之前触发堆分配。
 */
__attribute__((constructor))
static void disable_heap_tagging_early(void) {
    if (g_heap_tag_attempted) return;
    g_heap_tag_attempted = 1;
    int r = mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, M_HEAP_TAGGING_LEVEL_NONE);
    g_heap_tag_mallopt_ret = r;
    if (r != 0) {
        g_heap_tag_disabled = 1;
        return;
    }
    bool (*android_mp)(int, void *, size_t) =
        (bool (*)(int, void *, size_t)) dlsym(RTLD_DEFAULT, "android_mallopt");
    if (android_mp) {
        int lv = M_HEAP_TAGGING_LEVEL_NONE;
        bool ok = android_mp(ANDROID_MALLOPT_SET_HEAP_TAGGING_LEVEL, &lv, sizeof(lv));
        g_heap_tag_android_ret = ok ? 1 : 0;
        if (ok) {
            g_heap_tag_disabled = 1;
        }
    }
}

static void disable_heap_tagging(void) {
    if (!g_heap_tag_attempted) {
        disable_heap_tagging_early();
    }
    LOGI("disable_heap_tagging: disabled=%d mallopt(%d, %d)=%d android_mallopt(%d)=%d",
         g_heap_tag_disabled,
         M_BIONIC_SET_HEAP_TAGGING_LEVEL,
         M_HEAP_TAGGING_LEVEL_NONE,
         g_heap_tag_mallopt_ret,
         ANDROID_MALLOPT_SET_HEAP_TAGGING_LEVEL,
         g_heap_tag_android_ret);
}

typedef int JLI_Launch_t(
    int argc, char **argv,
    int jargc, const char **jargv,
    int appclassc, const char **appclassv,
    const char *fullversion,
    const char *dotversion,
    const char *pname,
    const char *lname,
    unsigned char javaargs,
    unsigned char cpwildcard,
    unsigned char javaw,
    int ergo
);

static void preload_jre_libs(const char *java_home) {
    char lib_root[PATH_MAX];
    snprintf(lib_root, sizeof(lib_root), "%s/lib", java_home);
    const char *targets[] = {
        "libjvm.so", "libverify.so", "libjava.so",
        "libnet.so", "libnio.so", "libzip.so",
        NULL
    };
    char stack[64][PATH_MAX];
    int top = 0;
    snprintf(stack[top++], sizeof(stack[0]), "%s", lib_root);
    while (top > 0) {
        char *dir = stack[--top];
        DIR *d = opendir(dir);
        if (!d) continue;
        struct dirent *e;
        while ((e = readdir(d)) != NULL) {
            if (strcmp(e->d_name, ".") == 0 || strcmp(e->d_name, "..") == 0) continue;
            char full[PATH_MAX];
            snprintf(full, sizeof(full), "%s/%s", dir, e->d_name);
            if (e->d_type == DT_DIR) {
                if (top < 64) snprintf(stack[top++], sizeof(stack[0]), "%s", full);
            } else if (e->d_type == DT_REG || e->d_type == DT_LNK || e->d_type == DT_UNKNOWN) {
                for (int t = 0; targets[t] != NULL; t++) {
                    if (strcmp(e->d_name, targets[t]) == 0) {
                        void *h = dlopen(full, RTLD_NOW | RTLD_GLOBAL);
                        if (h) LOGI("preloaded %s", full);
                        else LOGI("preload skipped %s: %s", full, dlerror());
                        break;
                    }
                }
            }
        }
        closedir(d);
    }
}

static int find_jvm_dir(const char *java_home, char *out_jvm_dir, size_t out_size,
                        char *out_lib_root, size_t lib_root_size) {
    static const char *const jvm_rel[] = {
        "lib/server/libjvm.so",
        "lib/client/libjvm.so",
        "lib/aarch64/server/libjvm.so",
        "lib/aarch64/client/libjvm.so",
        "jre/lib/aarch64/server/libjvm.so",
        "jre/lib/aarch64/client/libjvm.so",
        NULL
    };
    static const char *const lib_rel[] = {
        "lib",
        "lib/aarch64",
        "jre/lib/aarch64",
        NULL
    };
    out_jvm_dir[0] = '\0';
    out_lib_root[0] = '\0';
    for (int i = 0; jvm_rel[i] != NULL; i++) {
        char probe[PATH_MAX];
        snprintf(probe, sizeof(probe), "%s/%s", java_home, jvm_rel[i]);
        if (access(probe, F_OK) == 0) {
            snprintf(out_jvm_dir, out_size, "%s", probe);
            char *slash = strrchr(out_jvm_dir, '/');
            if (slash) *slash = '\0';
            break;
        }
    }
    for (int i = 0; lib_rel[i] != NULL; i++) {
        char probe[PATH_MAX];
        snprintf(probe, sizeof(probe), "%s/%s", java_home, lib_rel[i]);
        if (access(probe, F_OK) == 0) {
            snprintf(out_lib_root, lib_root_size, "%s", probe);
            break;
        }
    }
    return out_jvm_dir[0] != '\0';
}

/*
 * OpenJDK libjli.so 的 RequiresSetenv() 要求 LD_LIBRARY_PATH 以 dirname(libjvm.so) 开头，
 * 否则会尝试 execve("$JAVA_HOME/bin/java") 重设环境变量（Android app_data_file 禁止 exec，
 * 会直接报 Permission denied）。在调 JLI_Launch 前保证前缀对齐。
 */
static void ensure_ld_library_path_prefix(const char *java_home) {
    char jvm_dir[PATH_MAX];
    char lib_root[PATH_MAX];
    if (!find_jvm_dir(java_home, jvm_dir, sizeof(jvm_dir), lib_root, sizeof(lib_root))) {
        return;
    }
    char desired[PATH_MAX * 2 + 4];
    if (lib_root[0] != '\0') {
        snprintf(desired, sizeof(desired), "%s:%s", jvm_dir, lib_root);
    } else {
        snprintf(desired, sizeof(desired), "%s", jvm_dir);
    }
    const char *cur = getenv("LD_LIBRARY_PATH");
    size_t desired_len = strlen(desired);
    if (cur && strncmp(cur, desired, desired_len) == 0 &&
        (cur[desired_len] == '\0' || cur[desired_len] == ':')) {
        return;
    }
    size_t cur_len = cur ? strlen(cur) : 0;
    size_t total = desired_len + 1 + cur_len + 1;
    char *updated = (char *) malloc(total);
    if (!updated) return;
    if (cur && cur[0] != '\0') {
        snprintf(updated, total, "%s:%s", desired, cur);
    } else {
        snprintf(updated, total, "%s", desired);
    }
    setenv("LD_LIBRARY_PATH", updated, 1);
    free(updated);
}

int main(int argc, char **argv) {
    disable_heap_tagging();

    const char *raw_java_home = getenv("JAVA_HOME");
    if (!raw_java_home || raw_java_home[0] == '\0') {
        LOGE("JAVA_HOME 未设置");
        return 1;
    }
    char real_java_home[PATH_MAX];
    const char *java_home = realpath(raw_java_home, real_java_home) ? real_java_home : raw_java_home;

    const char *libjli_path = getenv("EC_LIBJLI");
    if (!libjli_path || libjli_path[0] == '\0') {
        libjli_path = "libjli.so";
    }

    ensure_ld_library_path_prefix(java_home);
    preload_jre_libs(java_home);

    dlerror();
    void *libjli = dlopen(libjli_path, RTLD_LAZY | RTLD_GLOBAL);
    if (!libjli) {
        const char *err = dlerror();
        LOGE("dlopen(%s) 失败: %s", libjli_path, err ? err : "(unknown)");
        return 1;
    }

    JLI_Launch_t *JLI_Launch = (JLI_Launch_t *) dlsym(libjli, "JLI_Launch");
    if (!JLI_Launch) {
        const char *err = dlerror();
        LOGE("dlsym(JLI_Launch) 失败: %s", err ? err : "(unknown)");
        return 1;
    }

    char java_bin[PATH_MAX];
    snprintf(java_bin, sizeof(java_bin), "%s/bin/java", java_home);

    char **jli_argv = (char **) malloc(sizeof(char *) * (size_t) (argc + 1));
    if (!jli_argv) {
        LOGE("malloc 失败");
        return 1;
    }
    jli_argv[0] = java_bin;
    for (int i = 1; i < argc; i++) {
        jli_argv[i] = argv[i];
    }
    jli_argv[argc] = NULL;

    struct sigaction clean_sa;
    memset(&clean_sa, 0, sizeof(clean_sa));
    clean_sa.sa_handler = SIG_DFL;
    for (int sigid = SIGHUP; sigid < NSIG; sigid++) {
        if (sigid == SIGKILL || sigid == SIGSTOP) continue;
        sigaction(sigid, &clean_sa, NULL);
    }

    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);

    int ret = JLI_Launch(
        argc, jli_argv,
        0, NULL,
        0, NULL,
        "", "",
        "java", "openjdk",
        0, 0, 0, 0
    );

    free(jli_argv);
    return ret;
}
