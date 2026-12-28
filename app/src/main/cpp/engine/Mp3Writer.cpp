#include "Mp3Writer.h"

#include "lame.h"

namespace {
// Worst case documented in lame.h: 1.25 * frames + 7200.
size_t encodedBound(int frames) { return (size_t) frames * 5 / 4 + 7200; }
}

Mp3Writer::~Mp3Writer() {
    if (mLame) lame_close(mLame);
    if (mFile) fclose(mFile);
}

bool Mp3Writer::put(const unsigned char* data, size_t size) {
    return size == 0 || fwrite(data, 1, size, mFile) == size;
}

bool Mp3Writer::open(const char* path, int sampleRate, int channels, int kbps,
                     unsigned long totalFrames, const Tags& tags) {
    if (mLame || channels < 1 || channels > 2) return false;
    mChannels = channels;
    mLame = lame_init();
    if (!mLame) return false;

    lame_set_in_samplerate(mLame, sampleRate);
    lame_set_num_channels(mLame, channels);
    lame_set_num_samples(mLame, totalFrames);
    if (channels == 1) lame_set_mode(mLame, MONO);
    lame_set_VBR(mLame, vbr_off);
    lame_set_brate(mLame, kbps);
    lame_set_bWriteVbrTag(mLame, 1);

    // The ID3 tag is written here, not by the encoder: the Info frame offset
    // must be known to complete it at the end.
    lame_set_write_id3tag_automatic(mLame, 0);
    id3tag_init(mLame);
    id3tag_v2_only(mLame);
    if (tags.title) id3tag_set_textinfo_utf16(mLame, "TIT2", tags.title);
    if (tags.artist) id3tag_set_textinfo_utf16(mLame, "TPE1", tags.artist);
    if (tags.cover && tags.coverSize > 0) id3tag_set_albumart(mLame, tags.cover, tags.coverSize);

    if (lame_init_params(mLame) < 0) return false;

    mFile = fopen(path, "wb");
    if (!mFile) return false;
    std::vector<unsigned char> id3(lame_get_id3v2_tag(mLame, nullptr, 0));
    if (!id3.empty()) {
        const size_t size = lame_get_id3v2_tag(mLame, id3.data(), id3.size());
        if (size > id3.size() || !put(id3.data(), size)) return false;
        mInfoOffset = (long) size;
    }
    return true;
}

bool Mp3Writer::write(const float* pcm, int frames) {
    if (!mLame || !mFile) return false;
    const size_t bound = encodedBound(frames);
    if (mOut.size() < bound) mOut.resize(bound);
    const int n = mChannels == 1
            ? lame_encode_buffer_ieee_float(mLame, pcm, pcm, frames, mOut.data(), (int) mOut.size())
            : lame_encode_buffer_interleaved_ieee_float(mLame, pcm, frames, mOut.data(), (int) mOut.size());
    return n >= 0 && put(mOut.data(), (size_t) n);
}

bool Mp3Writer::finish() {
    if (!mLame || !mFile) return false;
    mOut.resize(encodedBound(0));
    const int n = lame_encode_flush(mLame, mOut.data(), (int) mOut.size());
    bool ok = n >= 0 && put(mOut.data(), (size_t) n);
    if (ok) {
        const size_t size = lame_get_lametag_frame(mLame, mOut.data(), mOut.size());
        ok = size <= mOut.size()
                && (size == 0 || (fseek(mFile, mInfoOffset, SEEK_SET) == 0 && put(mOut.data(), size)));
    }
    // Closing flushes the last bytes, so its result counts (full storage).
    ok = fclose(mFile) == 0 && ok;
    mFile = nullptr;
    return ok;
}
