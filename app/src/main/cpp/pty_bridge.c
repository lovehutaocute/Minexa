#define _XOPEN_SOURCE 600
#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

#define LOG_TAG "MinexaPty"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static char **copy_string_array(JNIEnv *env, jobjectArray arr, int *out_len) {
    int len = arr ? (*env)->GetArrayLength(env, arr) : 0;
    char **vec = (char **) calloc((size_t) (len + 1), sizeof(char *));
    if (!vec) return NULL;
    for (int i = 0; i < len; i++) {
        jstring item = (jstring) (*env)->GetObjectArrayElement(env, arr, i);
        if (item) {
            const char *utf = (*env)->GetStringUTFChars(env, item, NULL);
            vec[i] = utf ? strdup(utf) : strdup("");
            if (utf) (*env)->ReleaseStringUTFChars(env, item, utf);
            (*env)->DeleteLocalRef(env, item);
        } else {
            vec[i] = strdup("");
        }
        if (!vec[i]) {
            for (int j = 0; j < i; j++) free(vec[j]);
            free(vec);
            return NULL;
        }
    }
    vec[len] = NULL;
    if (out_len) *out_len = len;
    return vec;
}

static void free_string_array(char **vec, int len) {
    if (!vec) return;
    for (int i = 0; i < len; i++) free(vec[i]);
    free(vec);
}

JNIEXPORT jint JNICALL
Java_com_mineserve_mobile_runtime_PtyNative_createSubprocess(
    JNIEnv *env,
    jobject thiz,
    jstring cmdPath,
    jobjectArray jArgs,
    jobjectArray jEnv,
    jstring cwdPath,
    jint cols,
    jint rows,
    jintArray jOutPid
) {
    (void) thiz;
    if (!cmdPath || !jOutPid || (*env)->GetArrayLength(env, jOutPid) < 1) {
        return -1;
    }

    int master_fd = posix_openpt(O_RDWR | O_NOCTTY);
    if (master_fd < 0) {
        LOGE("posix_openpt failed: %s", strerror(errno));
        return -1;
    }
    fcntl(master_fd, F_SETFD, FD_CLOEXEC);
    if (grantpt(master_fd) != 0 || unlockpt(master_fd) != 0) {
        LOGE("grantpt/unlockpt failed: %s", strerror(errno));
        close(master_fd);
        return -1;
    }

    char pts_name[128];
    if (ptsname_r(master_fd, pts_name, sizeof(pts_name)) != 0) {
        LOGE("ptsname_r failed: %s", strerror(errno));
        close(master_fd);
        return -1;
    }

    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_col = (unsigned short) (cols > 0 ? cols : 80);
    ws.ws_row = (unsigned short) (rows > 0 ? rows : 24);
    ioctl(master_fd, TIOCSWINSZ, &ws);

    int argc = 0;
    int envc = 0;
    char **argv = copy_string_array(env, jArgs, &argc);
    char **envp = copy_string_array(env, jEnv, &envc);
    if (!argv || !envp) {
        free_string_array(argv, argc);
        free_string_array(envp, envc);
        close(master_fd);
        return -1;
    }

    const char *c_cmd = (*env)->GetStringUTFChars(env, cmdPath, NULL);
    const char *c_cwd = cwdPath ? (*env)->GetStringUTFChars(env, cwdPath, NULL) : NULL;

    pid_t pid = fork();
    if (pid < 0) {
        LOGE("fork failed: %s", strerror(errno));
        (*env)->ReleaseStringUTFChars(env, cmdPath, c_cmd);
        if (c_cwd) (*env)->ReleaseStringUTFChars(env, cwdPath, c_cwd);
        free_string_array(argv, argc);
        free_string_array(envp, envc);
        close(master_fd);
        return -1;
    }

    if (pid == 0) {
        close(master_fd);
        setsid();

        int slave_fd = open(pts_name, O_RDWR);
        if (slave_fd < 0) _exit(126);

#ifdef TIOCSCTTY
        ioctl(slave_fd, TIOCSCTTY, 0);
#endif
        struct termios tio;
        if (tcgetattr(slave_fd, &tio) == 0) {
            tio.c_iflag |= IUTF8;
            tio.c_lflag |= (ICANON | ECHO | ISIG);
            tcsetattr(slave_fd, TCSANOW, &tio);
        }

        dup2(slave_fd, STDIN_FILENO);
        dup2(slave_fd, STDOUT_FILENO);
        dup2(slave_fd, STDERR_FILENO);
        if (slave_fd > STDERR_FILENO) close(slave_fd);

        sigset_t empty_mask;
        sigemptyset(&empty_mask);
        sigprocmask(SIG_SETMASK, &empty_mask, NULL);
        signal(SIGPIPE, SIG_DFL);

        if (c_cwd && c_cwd[0] != '\0') {
            if (chdir(c_cwd) != 0) _exit(126);
        }

        execve(c_cmd, argv, envp);
        _exit(127);
    }

    (*env)->ReleaseStringUTFChars(env, cmdPath, c_cmd);
    if (c_cwd) (*env)->ReleaseStringUTFChars(env, cwdPath, c_cwd);
    free_string_array(argv, argc);
    free_string_array(envp, envc);

    jint pid_val = (jint) pid;
    (*env)->SetIntArrayRegion(env, jOutPid, 0, 1, &pid_val);
    return (jint) master_fd;
}

JNIEXPORT void JNICALL
Java_com_mineserve_mobile_runtime_PtyNative_setWindowSize(
    JNIEnv *env,
    jobject thiz,
    jint masterFd,
    jint cols,
    jint rows
) {
    (void) env;
    (void) thiz;
    if (masterFd < 0 || cols <= 0 || rows <= 0) return;
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_col = (unsigned short) cols;
    ws.ws_row = (unsigned short) rows;
    ioctl(masterFd, TIOCSWINSZ, &ws);
}

JNIEXPORT jint JNICALL
Java_com_mineserve_mobile_runtime_PtyNative_sendSignalGroup(
    JNIEnv *env,
    jobject thiz,
    jint pid,
    jint sig
) {
    (void) env;
    (void) thiz;
    if (pid <= 0) return -1;
    if (kill((pid_t) (-pid), sig) == 0) return 0;
    if (kill((pid_t) pid, sig) == 0) return 0;
    return -errno;
}

static jint decode_wait_status(int status) {
    if (WIFEXITED(status)) return (jint) WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return (jint) (128 + WTERMSIG(status));
    return -1;
}

JNIEXPORT jint JNICALL
Java_com_mineserve_mobile_runtime_PtyNative_waitForProcess(
    JNIEnv *env,
    jobject thiz,
    jint pid
) {
    (void) env;
    (void) thiz;
    if (pid <= 0) return -1;
    int status = 0;
    for (;;) {
        pid_t r = waitpid((pid_t) pid, &status, 0);
        if (r == -1) {
            if (errno == EINTR) continue;
            return -1;
        }
        break;
    }
    return decode_wait_status(status);
}

JNIEXPORT jint JNICALL
Java_com_mineserve_mobile_runtime_PtyNative_pollProcessExit(
    JNIEnv *env,
    jobject thiz,
    jint pid
) {
    (void) env;
    (void) thiz;
    if (pid <= 0) return -1;
    int status = 0;
    for (;;) {
        pid_t r = waitpid((pid_t) pid, &status, WNOHANG);
        if (r == 0) return -2; /* STILL_RUNNING */
        if (r == -1) {
            if (errno == EINTR) continue;
            return -1;
        }
        return decode_wait_status(status);
    }
}

JNIEXPORT void JNICALL
Java_com_mineserve_mobile_runtime_PtyNative_closeFd(
    JNIEnv *env,
    jobject thiz,
    jint masterFd
) {
    (void) env;
    (void) thiz;
    if (masterFd >= 0) close(masterFd);
}
