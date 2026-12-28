#pragma once

#include <cstddef>
#include <cstdio>
#include <vector>

struct lame_global_struct;

/**
 * Streams float PCM to an MP3 file (constant bitrate, LAME). ID3v2 tag first,
 * then the audio, whose leading Info frame carries the exact length and the
 * encoder delay so players can cut the padding.
 */
class Mp3Writer {
public:
    /** Optional tags. Text is null-terminated UTF-16 starting with a BOM. */
    struct Tags {
        const unsigned short* title = nullptr;
        const unsigned short* artist = nullptr;
        const char* cover = nullptr;   // JPEG or PNG bytes
        size_t coverSize = 0;
    };

    Mp3Writer() = default;
    ~Mp3Writer();
    Mp3Writer(const Mp3Writer&) = delete;
    Mp3Writer& operator=(const Mp3Writer&) = delete;

    bool open(const char* path, int sampleRate, int channels, int kbps,
              unsigned long totalFrames, const Tags& tags);

    /** Interleaved samples in [-1, 1]. */
    bool write(const float* pcm, int frames);

    /** Flushes the encoder and completes the Info frame. */
    bool finish();

private:
    bool put(const unsigned char* data, size_t size);

    lame_global_struct* mLame = nullptr;
    FILE* mFile = nullptr;
    int mChannels = 2;
    long mInfoOffset = 0;
    std::vector<unsigned char> mOut;
};
