// A shell on a pseudo-terminal, which Android offers to native code only.
// Una shell en un pseudoterminal, que Android solo ofrece a código nativo.
#include <jni.h>
#include <pty.h>
#include <signal.h>
#include <stdio.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <unistd.h>

// Returns {master descriptor, process id}, or null. / Devuelve {descriptor maestro, proceso}, o null.
JNIEXPORT jintArray JNICALL
Java_com_meshcentral_agent_Terminal_open(JNIEnv *env, jclass clazz, jstring home, jint rows, jint cols) {
    (void) clazz;
    const char *dir = (*env)->GetStringUTFChars(env, home, NULL);
    if (dir == NULL) return NULL;
    char homeVar[1024], tmpVar[1024];
    snprintf(homeVar, sizeof(homeVar), "HOME=%s", dir);
    snprintf(tmpVar, sizeof(tmpVar), "TMPDIR=%s", dir);
    // Everything is built before the fork: after it only async-signal-safe calls are allowed.
    // Todo se prepara antes del fork: después solo valen llamadas seguras.
    char *argv[] = {"sh", "-i", NULL};
    char *envp[] = {homeVar, "TERM=xterm-256color", "LANG=en_US.UTF-8", tmpVar,
                    "PATH=/product/bin:/apex/com.android.runtime/bin:/system_ext/bin:/system/bin:/system/xbin:/vendor/bin",
                    "ANDROID_ROOT=/system", "ANDROID_DATA=/data", "EXTERNAL_STORAGE=/sdcard", NULL};
    struct winsize size = {.ws_row = (unsigned short) rows, .ws_col = (unsigned short) cols};
    int master = -1;
    pid_t pid = forkpty(&master, NULL, NULL, &size);
    if (pid == 0) {
        for (int fd = 3; fd < 1024; fd++) close(fd);
        if (chdir(dir) != 0 && chdir("/") != 0) _exit(1);
        execve("/system/bin/sh", argv, envp);
        _exit(127);
    }
    (*env)->ReleaseStringUTFChars(env, home, dir);
    if (pid < 0) return NULL;
    jint values[2] = {master, pid};
    jintArray result = (*env)->NewIntArray(env, 2);
    if (result != NULL) (*env)->SetIntArrayRegion(env, result, 0, 2, values);
    return result;
}

JNIEXPORT void JNICALL
Java_com_meshcentral_agent_Terminal_resize(JNIEnv *env, jclass clazz, jint fd, jint rows, jint cols) {
    (void) env; (void) clazz;
    struct winsize size = {.ws_row = (unsigned short) rows, .ws_col = (unsigned short) cols};
    ioctl(fd, TIOCSWINSZ, &size);
}

// Ends the shell and everything it started. / Acaba con la shell y con todo lo que arrancó.
JNIEXPORT void JNICALL
Java_com_meshcentral_agent_Terminal_kill(JNIEnv *env, jclass clazz, jint pid) {
    (void) env; (void) clazz;
    kill(-pid, SIGHUP);
    kill(-pid, SIGKILL);
    waitpid(pid, NULL, 0);
}
