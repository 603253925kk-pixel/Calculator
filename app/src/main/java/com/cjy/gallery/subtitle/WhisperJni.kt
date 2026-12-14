package com.cjy.gallery.subtitle

/** JNI bridge to whisper.cpp (libgallerywhisper.so). */
object WhisperJni {
    init {
        System.loadLibrary("gallerywhisper")
    }

    /**
     * Transcribes 16kHz mono float PCM. Returns JSON array of
     * {"startMs":..,"endMs":..,"text":".."} segments (relative to chunk start).
     */
    external fun transcribe(
        modelPath: String,
        pcm: FloatArray,
        nThreads: Int,
        language: String
    ): String
}
