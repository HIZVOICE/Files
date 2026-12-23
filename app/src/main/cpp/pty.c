// V1.5.22 PTY for Files terminal: posix_openpt + fork + setsid,
// slave as controlling terminal, exec shell. Own code.
#define _XOPEN_SOURCE 600
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <signal.h>
#include <termios.h>
#include <sys/ioctl.h>
#include <sys/types.h>

JNIEXPORT jintArray JNICALL
Java_com_hizvoice_filemanger_ui_terminal_PtyNative_createPty(
    JNIEnv *env, jobject thiz, jobjectArray cmd, jobjectArray envp, jstring cwd) {
    int master = posix_openpt(O_RDWR | O_NOCTTY);
    if (master < 0) return NULL;
    if (grantpt(master) != 0 || unlockpt(master) != 0) { close(master); return NULL; }
    char *slaveName = ptsname(master);
    if (!slaveName) { close(master); return NULL; }
    char slaveCopy[128]; strncpy(slaveCopy, slaveName, sizeof(slaveCopy)-1); slaveCopy[127]=0;
    int argc = (*env)->GetArrayLength(env, cmd);
    char **argv = calloc(argc + 1, sizeof(char*));
    for (int i = 0; i < argc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, cmd, i);
        const char *c = (*env)->GetStringUTFChars(env, s, NULL);
        argv[i] = strdup(c);
        (*env)->ReleaseStringUTFChars(env, s, c);
    }
    int envc = envp ? (*env)->GetArrayLength(env, envp) : 0;
    char **envv = calloc(envc + 1, sizeof(char*));
    for (int i = 0; i < envc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, envp, i);
        const char *c = (*env)->GetStringUTFChars(env, s, NULL);
        envv[i] = strdup(c);
        (*env)->ReleaseStringUTFChars(env, s, c);
    }
    const char *cwdC = cwd ? (*env)->GetStringUTFChars(env, cwd, NULL) : NULL;
    char *cwdCopy = cwdC ? strdup(cwdC) : NULL;
    if (cwdC) (*env)->ReleaseStringUTFChars(env, cwd, cwdC);
    struct winsize ws; memset(&ws,0,sizeof(ws)); ws.ws_col=100; ws.ws_row=40;
    ioctl(master, TIOCSWINSZ, &ws);
    pid_t pid = fork();
    if (pid == 0) {
        setsid();
        int slave = open(slaveCopy, O_RDWR);
        if (slave < 0) _exit(127);
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, 0); dup2(slave, 1); dup2(slave, 2);
        if (slave > 2) close(slave);
        close(master);
        if (cwdCopy) chdir(cwdCopy);
        execve(argv[0], argv, envv);
        _exit(127);
    }
    for (int i=0;i<argc;i++) free(argv[i]); free(argv);
    for (int i=0;i<envc;i++) free(envv[i]); free(envv);
    free(cwdCopy);
    if (pid < 0) { close(master); return NULL; }
    jintArray out = (*env)->NewIntArray(env, 2);
    jint vals[2] = { master, (jint)pid };
    (*env)->SetIntArrayRegion(env, out, 0, 2, vals);
    return out;
}
JNIEXPORT void JNICALL
Java_com_hizvoice_filemanger_ui_terminal_PtyNative_setWinsize(
    JNIEnv *env, jobject thiz, jint fd, jint rows, jint cols) {
    struct winsize ws; memset(&ws,0,sizeof(ws));
    ws.ws_row = rows; ws.ws_col = cols;
    ioctl(fd, TIOCSWINSZ, &ws);
}
JNIEXPORT void JNICALL
Java_com_hizvoice_filemanger_ui_terminal_PtyNative_killPid(
    JNIEnv *env, jobject thiz, jint pid, jint sig) {
    if (pid > 0) { kill(-pid, sig); kill(pid, sig); }
}
JNIEXPORT jint JNICALL
Java_com_hizvoice_filemanger_ui_terminal_PtyNative_writeFd(
    JNIEnv *env, jobject thiz, jint fd, jbyteArray data) {
    jsize len = (*env)->GetArrayLength(env, data);
    jbyte *buf = (*env)->GetByteArrayElements(env, data, NULL);
    ssize_t n = write(fd, buf, len);
    (*env)->ReleaseByteArrayElements(env, data, buf, JNI_ABORT);
    return (jint)n;
}
