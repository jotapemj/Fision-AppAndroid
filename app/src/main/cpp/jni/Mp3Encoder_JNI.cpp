#include <jni.h>

#include <vector>

#include "Mp3Writer.h"

namespace {

struct Session {
    Mp3Writer writer;
    std::vector<float> pcm;
};

Session* asSession(jlong h) { return reinterpret_cast<Session*>(h); }

// UTF-16 with a leading BOM and a terminator; empty when the string is null.
std::vector<unsigned short> toTagText(JNIEnv* env, jstring s) {
    std::vector<unsigned short> out;
    if (!s) return out;
    const jsize len = env->GetStringLength(s);
    out.resize((size_t) len + 2, 0);
    out[0] = 0xFEFF;
    env->GetStringRegion(s, 0, len, out.data() + 1);
    return out;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_jotapeveloper_fision_Mp3Encoder_nativeOpen(
        JNIEnv* env, jclass, jstring path_, jint sampleRate, jint channels, jint kbps,
        jint totalFrames, jstring title_, jstring artist_, jbyteArray cover_) {
    const std::vector<unsigned short> title = toTagText(env, title_);
    const std::vector<unsigned short> artist = toTagText(env, artist_);
    std::vector<jbyte> cover;
    if (cover_) {
        cover.resize((size_t) env->GetArrayLength(cover_));
        env->GetByteArrayRegion(cover_, 0, (jsize) cover.size(), cover.data());
    }
    Mp3Writer::Tags tags;
    if (!title.empty()) tags.title = title.data();
    if (!artist.empty()) tags.artist = artist.data();
    tags.cover = reinterpret_cast<const char*>(cover.data());
    tags.coverSize = cover.size();

    auto* session = new Session();
    const char* path = env->GetStringUTFChars(path_, nullptr);
    const bool ok = session->writer.open(path, sampleRate, channels, kbps,
                                         (unsigned long) totalFrames, tags);
    env->ReleaseStringUTFChars(path_, path);
    if (!ok) { delete session; return 0; }
    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jotapeveloper_fision_Mp3Encoder_nativeWrite(
        JNIEnv* env, jclass, jlong h, jfloatArray pcm_, jint offset, jint samples, jint frames) {
    if (h == 0) return JNI_FALSE;
    Session* session = asSession(h);
    session->pcm.resize((size_t) samples);
    env->GetFloatArrayRegion(pcm_, offset, samples, session->pcm.data());
    if (env->ExceptionCheck()) return JNI_FALSE;
    return session->writer.write(session->pcm.data(), frames) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jotapeveloper_fision_Mp3Encoder_nativeFinish(JNIEnv*, jclass, jlong h) {
    return h != 0 && asSession(h)->writer.finish() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_jotapeveloper_fision_Mp3Encoder_nativeClose(JNIEnv*, jclass, jlong h) {
    delete asSession(h);
}
