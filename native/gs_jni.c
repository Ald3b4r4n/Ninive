/* Ponte JNI do Ghostscript para o Nínive: converte PS/EPS em PDF.
   Copyright (C) 2026 Antonio Rafael. AGPL-3.0-or-later. */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef _WIN32
#include <windows.h>
#undef ERROR
#else
#include <unistd.h>
#endif
#include "std.h"
#include "gp.h"
#include "iapi.h"
#include "gserrors.h"

/* O Ghostscript troca fopen/remove por nomes inválidos para forçar o uso de gp_fopen. */
#undef fopen
#undef remove

#define MAX_SCRATCH 64

typedef struct {
    char *in, *out, *tmp;
    int scratch;
    char log[4096];
    size_t len;
} job_t;

static FILE *open_utf8(const char *path, const char *mode) {
#ifdef _WIN32
    wchar_t w[4096], m[16];
    if (!MultiByteToWideChar(CP_UTF8, 0, path, -1, w, 4096)) return NULL;
    if (!MultiByteToWideChar(CP_UTF8, 0, mode, -1, m, 16)) return NULL;
    return _wfopen(w, m);
#else
    return (fopen)(path, mode);
#endif
}

static void remove_utf8(const char *path) {
#ifdef _WIN32
    wchar_t w[4096];
    if (MultiByteToWideChar(CP_UTF8, 0, path, -1, w, 4096)) _wremove(w);
#else
    (remove)(path);
#endif
}

static int wrap(const gs_memory_t *mem, FILE *f, gp_file **file) {
    if (!f) return gs_error_undefinedfilename;
    *file = gp_file_FILE_alloc(mem);
    if (!*file) { (fclose)(f); return gs_error_VMerror; }
    return gp_file_FILE_set(*file, f, NULL) ? gs_error_invalidfileaccess : 0;
}

/* "ninive.in", "ninive.out" e "ninive.tmpN" viram os arquivos reais, com qualquer acento no caminho. */
static int fs_open(const gs_memory_t *mem, void *secret, const char *fname, const char *mode, gp_file **file) {
    job_t *j = (job_t *)secret;
    char path[4200];
    if (!strcmp(fname, "ninive.in")) return wrap(mem, open_utf8(j->in, "rb"), file);
    if (!strcmp(fname, "ninive.out")) return wrap(mem, open_utf8(j->out, mode), file);
    if (!strncmp(fname, "ninive.tmp", 10)) {
        (snprintf)(path, sizeof path, "%s/%s", j->tmp, fname);
        return wrap(mem, open_utf8(path, mode), file);
    }
    return 0;
}

static int fs_scratch(const gs_memory_t *mem, void *secret, const char *prefix, char *rfname, const char *mode, int rm, gp_file **file) {
    job_t *j = (job_t *)secret;
    char path[4200];
    (void)prefix; (void)rm;
    if (j->scratch >= MAX_SCRATCH) return gs_error_limitcheck;
    (snprintf)(rfname, 64, "ninive.tmp%d", j->scratch++);
    (snprintf)(path, sizeof path, "%s/%s", j->tmp, rfname);
    return wrap(mem, open_utf8(path, mode), file);
}

static int on_text(void *handle, const char *s, int n) {
    job_t *j = (job_t *)handle;
    size_t room = sizeof j->log - 1 - j->len, k = (size_t)n < room ? (size_t)n : room;
    memcpy(j->log + j->len, s, k);
    j->len += k;
    return n;
}

static int no_input(void *handle, char *buf, int n) { (void)handle; (void)buf; (void)n; return 0; }

static char *copy(JNIEnv *env, jbyteArray a) {
    jsize n = (*env)->GetArrayLength(env, a);
    char *s = (char *)(malloc)((size_t)n + 1);
    if (!s) return NULL;
    (*env)->GetByteArrayRegion(env, a, 0, n, (jbyte *)s);
    s[n] = 0;
    return s;
}

/* Devolve null se deu certo, ou a mensagem de erro. */
JNIEXPORT jstring JNICALL Java_app_ninive_core_ps_GhostscriptNative_toPdf(JNIEnv *env, jclass cls, jbyteArray in, jbyteArray out, jbyteArray tmp, jboolean eps) {
    static const char *base[] = {"ninive", "-q", "-dNOPAUSE", "-dBATCH", "-dSAFER", "-sDEVICE=pdfwrite",
        "-dAutoRotatePages=/None", "-dCompatibilityLevel=1.7", "-sOutputFile=ninive.out"};
    const char *argv[12];
    int argc = 0, code, quit, i;
    void *gs = NULL;
    gsapi_fs_t fs = {0};
    job_t *j = (job_t *)(calloc)(1, sizeof *j);
    jstring result = NULL;
    (void)cls;
    if (!j) return (*env)->NewStringUTF(env, "sem memoria");
    j->in = copy(env, in); j->out = copy(env, out); j->tmp = copy(env, tmp);
    for (i = 0; i < (int)(sizeof base / sizeof *base); i++) argv[argc++] = base[i];
    if (eps) argv[argc++] = "-dEPSCrop";
    argv[argc++] = "ninive.in";
    fs.open_file = fs_open;
    fs.open_scratch = fs_scratch;

    code = gsapi_new_instance(&gs, j);
    if (code >= 0) {
        gsapi_set_stdio(gs, no_input, on_text, on_text);
        gsapi_set_arg_encoding(gs, GS_ARG_ENCODING_UTF8);
        code = gsapi_add_fs(gs, &fs, j);
        if (code >= 0) code = gsapi_init_with_args(gs, argc, (char **)argv);
        quit = gsapi_exit(gs);
        if (code >= 0 || code == gs_error_Quit) code = quit;
        if (code == gs_error_Quit) code = 0;
        gsapi_delete_instance(gs);
    }
    for (i = 0; i < j->scratch; i++) {
        char path[4200];
        (snprintf)(path, sizeof path, "%s/ninive.tmp%d", j->tmp, i);
        remove_utf8(path);
    }
    if (code < 0) {
        char msg[4200];
        for (i = 0; i < (int)j->len; i++) if ((unsigned char)j->log[i] > 126) j->log[i] = '?';
        (snprintf)(msg, sizeof msg, "PostScript invalido (%d) %s", code, j->log);
        result = (*env)->NewStringUTF(env, msg);
    }
    (free)(j->in); (free)(j->out); (free)(j->tmp); (free)(j);
    return result;
}
