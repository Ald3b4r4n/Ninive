// Ponte JNI do DjVuLibre para o Nínive. Copyright (C) 2026 Antonio Rafael. AGPL-3.0-or-later.
#include <jni.h>
#include <algorithm>
#include <cstdio>
#include <string>
#include <vector>
#include "ddjvuapi.h"
#include "miniexp.h"

namespace {
struct Doc {
    ddjvu_context_t *ctx = nullptr;
    ddjvu_document_t *doc = nullptr;
    std::string error;
};

void drain(Doc *d, bool wait) {
    if (wait) ddjvu_message_wait(d->ctx);
    const ddjvu_message_t *m;
    while ((m = ddjvu_message_peek(d->ctx))) {
        if (m->m_any.tag == DDJVU_ERROR && m->m_error.message) d->error = m->m_error.message;
        ddjvu_message_pop(d->ctx);
    }
}

void fail(JNIEnv *env, const std::string &msg) {
    env->ThrowNew(env->FindClass("java/io/IOException"), msg.empty() ? "Arquivo DjVu ilegivel" : msg.c_str());
}

std::string utf8(JNIEnv *env, jbyteArray a) {
    jsize n = env->GetArrayLength(a);
    std::string s(n, '\0');
    if (n) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

jbyteArray bytes(JNIEnv *env, const std::string &s) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
    if (a) env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

// Uma linha por palavra: "x0 y0 x1 y1 texto" (origem embaixo, como no DjVu). Linha vazia separa linhas de texto.
void words(miniexp_t e, std::string &out, int depth) {
    if (!miniexp_consp(e) || depth > 64) return;
    const char *kind = miniexp_symbolp(miniexp_car(e)) ? miniexp_to_name(miniexp_car(e)) : "";
    int box[4];
    miniexp_t r = miniexp_cdr(e);
    for (int i = 0; i < 4; i++, r = miniexp_cdr(r)) {
        if (!miniexp_consp(r) || !miniexp_numberp(miniexp_car(r))) return;
        box[i] = miniexp_to_int(miniexp_car(r));
    }
    for (; miniexp_consp(r); r = miniexp_cdr(r)) {
        miniexp_t c = miniexp_car(r);
        if (miniexp_stringp(c)) {
            char head[80];
            std::snprintf(head, sizeof head, "%d %d %d %d ", box[0], box[1], box[2], box[3]);
            out += head;
            for (const char *p = miniexp_to_str(c); *p; p++) out += (*p == '\n' || *p == '\r') ? ' ' : *p;
            out += '\n';
        } else {
            words(c, out, depth + 1);
        }
    }
    if (std::string(kind) == "line") out += '\n';
}

// Uma linha por item do sumario: "nivel<TAB>destino<TAB>titulo".
void outline(miniexp_t e, std::string &out, int depth) {
    for (; miniexp_consp(e) && depth < 32; e = miniexp_cdr(e)) {
        miniexp_t it = miniexp_car(e);
        if (!miniexp_consp(it) || !miniexp_stringp(miniexp_car(it))) continue;
        miniexp_t rest = miniexp_cdr(it);
        std::string title = miniexp_to_str(miniexp_car(it));
        std::string url = miniexp_consp(rest) && miniexp_stringp(miniexp_car(rest)) ? miniexp_to_str(miniexp_car(rest)) : "";
        for (char &c : title) if (c == '\n' || c == '\t' || c == '\r') c = ' ';
        out += std::to_string(depth) + "\t" + url + "\t" + title + "\n";
        if (miniexp_consp(rest)) outline(miniexp_cdr(rest), out, depth + 1);
    }
}
}  // namespace

#define D reinterpret_cast<Doc *>(h)

extern "C" JNIEXPORT jlong JNICALL Java_app_ninive_core_djvu_DjvuNative_open(JNIEnv *env, jclass, jbyteArray path) {
    Doc *d = new Doc;
    d->ctx = ddjvu_context_create("ninive");
    ddjvu_cache_set_size(d->ctx, 24UL << 20);
    d->doc = ddjvu_document_create_by_filename_utf8(d->ctx, utf8(env, path).c_str(), 0);
    if (d->doc) while (!ddjvu_document_decoding_done(d->doc)) drain(d, true);
    drain(d, false);
    if (!d->doc || ddjvu_document_decoding_error(d->doc)) {
        fail(env, d->error);
        if (d->doc) ddjvu_document_release(d->doc);
        ddjvu_context_release(d->ctx);
        delete d;
        return 0;
    }
    return reinterpret_cast<jlong>(d);
}

extern "C" JNIEXPORT void JNICALL Java_app_ninive_core_djvu_DjvuNative_close(JNIEnv *, jclass, jlong h) {
    if (!h) return;
    ddjvu_document_release(D->doc);
    ddjvu_context_release(D->ctx);
    delete D;
}

extern "C" JNIEXPORT jint JNICALL Java_app_ninive_core_djvu_DjvuNative_pageCount(JNIEnv *, jclass, jlong h) {
    return ddjvu_document_get_pagenum(D->doc);
}

// Largura, altura e dpi, ja considerando a rotacao gravada na pagina.
extern "C" JNIEXPORT jintArray JNICALL Java_app_ninive_core_djvu_DjvuNative_pageInfo(JNIEnv *env, jclass, jlong h, jint page) {
    ddjvu_pageinfo_t info;
    ddjvu_status_t s;
    while ((s = ddjvu_document_get_pageinfo(D->doc, page, &info)) < DDJVU_JOB_OK) drain(D, true);
    drain(D, false);
    if (s != DDJVU_JOB_OK) { fail(env, D->error); return nullptr; }
    jint v[3] = {info.width, info.height, info.dpi > 0 ? info.dpi : 300};
    if (info.rotation & 1) std::swap(v[0], v[1]);
    jintArray a = env->NewIntArray(3);
    if (a) env->SetIntArrayRegion(a, 0, 3, v);
    return a;
}

// Renderiza a regiao (x, y, w, h) da pagina escalada para fullW x fullH, em ARGB.
extern "C" JNIEXPORT jboolean JNICALL Java_app_ninive_core_djvu_DjvuNative_render(
    JNIEnv *env, jclass, jlong h, jint page, jint fullW, jint fullH, jint x, jint y, jint w, jint hh, jintArray out) {
    if (w <= 0 || hh <= 0 || env->GetArrayLength(out) < static_cast<jsize>(w) * hh) return JNI_FALSE;
    ddjvu_page_t *p = ddjvu_page_create_by_pageno(D->doc, page);
    if (!p) { fail(env, D->error); return JNI_FALSE; }
    while (!ddjvu_page_decoding_done(p)) drain(D, true);
    drain(D, false);
    if (ddjvu_page_decoding_error(p)) { ddjvu_page_release(p); fail(env, D->error); return JNI_FALSE; }
    unsigned int masks[4] = {0x00ff0000, 0x0000ff00, 0x000000ff, 0xff000000};
    ddjvu_format_t *fmt = ddjvu_format_create(DDJVU_FORMAT_RGBMASK32, 4, masks);
    ddjvu_format_set_row_order(fmt, 1);
    ddjvu_format_set_y_direction(fmt, 1);
    ddjvu_rect_t full = {0, 0, static_cast<unsigned>(fullW), static_cast<unsigned>(fullH)};
    ddjvu_rect_t part = {x, y, static_cast<unsigned>(w), static_cast<unsigned>(hh)};
    std::vector<unsigned int> buf(static_cast<size_t>(w) * hh, 0xffffffffu);
    int ok = ddjvu_page_render(p, DDJVU_RENDER_COLOR, &full, &part, fmt, static_cast<unsigned long>(w) * 4,
                               reinterpret_cast<char *>(buf.data()));
    ddjvu_format_release(fmt);
    ddjvu_page_release(p);
    // Sem dados para pintar (pagina em branco) ainda e uma pagina valida.
    if (!ok) std::fill(buf.begin(), buf.end(), 0xffffffffu);
    for (unsigned int &px : buf) px |= 0xff000000u;
    env->SetIntArrayRegion(out, 0, static_cast<jsize>(buf.size()), reinterpret_cast<const jint *>(buf.data()));
    return JNI_TRUE;
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_app_ninive_core_djvu_DjvuNative_text(JNIEnv *env, jclass, jlong h, jint page) {
    miniexp_t e;
    while ((e = ddjvu_document_get_pagetext(D->doc, page, "word")) == miniexp_dummy) drain(D, true);
    std::string s;
    words(e, s, 0);
    ddjvu_miniexp_release(D->doc, e);
    return bytes(env, s);
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_app_ninive_core_djvu_DjvuNative_outline(JNIEnv *env, jclass, jlong h) {
    miniexp_t e;
    while ((e = ddjvu_document_get_outline(D->doc)) == miniexp_dummy) drain(D, true);
    std::string s;
    if (miniexp_consp(e)) outline(miniexp_cdr(e), s, 0);
    ddjvu_miniexp_release(D->doc, e);
    return bytes(env, s);
}

// Pagina (base 0) de um destino como "#12" ou "#nome.djvu"; -1 se nao existir.
extern "C" JNIEXPORT jint JNICALL Java_app_ninive_core_djvu_DjvuNative_resolve(JNIEnv *env, jclass, jlong h, jbyteArray name) {
    std::string s = utf8(env, name);
    if (!s.empty() && s[0] == '#') s.erase(0, 1);
    return ddjvu_document_search_pageno(D->doc, s.c_str());
}
