#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <sstream>
#include "whisper.h"

#define LOG_TAG "GalleryWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static std::string jsonEscape(const std::string &s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (static_cast<unsigned char>(c) < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += c;
                }
        }
    }
    return out;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_cjy_gallery_subtitle_WhisperJni_transcribe(
        JNIEnv *env, jobject /*thiz*/,
        jstring modelPath, jfloatArray pcm, jint nThreads, jstring language) {
    const char *modelPathC = env->GetStringUTFChars(modelPath, nullptr);
    const char *langC = env->GetStringUTFChars(language, nullptr);
    std::string modelPathStr(modelPathC);
    std::string langStr(langC);
    env->ReleaseStringUTFChars(modelPath, modelPathC);
    env->ReleaseStringUTFChars(language, langC);

    jsize n = env->GetArrayLength(pcm);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(pcm, 0, n, samples.data());

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = true;

    whisper_context *ctx = whisper_init_from_file_with_params(modelPathStr.c_str(), cparams);
    if (ctx == nullptr) {
        LOGE("failed to init whisper context");
        return env->NewStringUTF("[]");
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.language = langStr.c_str();
    params.detect_language = (langStr == "auto");
    params.n_threads = nThreads;
    params.no_context = false;
    params.single_segment = false;
    params.max_len = 0;
    params.token_timestamps = false;
    params.temperature = 0.0f;
    params.temperature_inc = 0.2f;

    int rc = whisper_full(ctx, params, samples.data(), (int) samples.size());
    if (rc != 0) {
        LOGE("whisper_full failed rc=%d", rc);
        whisper_free(ctx);
        return env->NewStringUTF("[]");
    }

    std::ostringstream oss;
    oss << "[";
    int nSeg = whisper_full_n_segments(ctx);
    for (int i = 0; i < nSeg; i++) {
        int64_t t0 = whisper_full_get_segment_t0(ctx, i); // centiseconds
        int64_t t1 = whisper_full_get_segment_t1(ctx, i);
        const char *text = whisper_full_get_segment_text(ctx, i);
        if (i > 0) oss << ",";
        oss << "{\"startMs\":" << (t0 * 10)
            << ",\"endMs\":" << (t1 * 10)
            << ",\"text\":\"" << jsonEscape(text ? text : "") << "\"}";
    }
    oss << "]";
    whisper_free(ctx);
    return env->NewStringUTF(oss.str().c_str());
}
