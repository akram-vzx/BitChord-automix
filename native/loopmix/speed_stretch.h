// Renders a whole song at another tempo, at its own pitch, a block at a time.
//
// Output frame n holds what the source has at frame n * rate, so beat times measured on the
// source are found on the result by dividing them by the rate.
//
// GPL-3.0-or-later, with the rest of BitChord. Signalsmith Stretch is MIT.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

#include "signalsmith-stretch/signalsmith-stretch.h"

namespace bitchord::speed {

class SpeedStretch {
 public:
  SpeedStretch(int sampleRate, double rate) : rate_(rate), stretch_(1234) {
    stretch_.presetDefault(kChannels, float(sampleRate));
    seekLength_ = stretch_.outputSeekLength(float(rate_));
  }

  // Takes interleaved stereo and appends whatever is ready to `out`, interleaved.
  void push(const int16_t* samples, int frames, std::vector<int16_t>& out) {
    if (frames <= 0) return;
    for (int c = 0; c < kChannels; ++c) {
      auto& pending = pending_[c];
      const size_t at = pending.size();
      pending.resize(at + frames);
      for (int i = 0; i < frames; ++i) pending[at + i] = samples[i * kChannels + c] / 32768.0f;
    }
    received_ += frames;
    drain(out);
  }

  // Writes what is left, so the result is received / rate frames long.
  void finish(std::vector<int16_t>& out) {
    const int64_t wanted = std::llround(received_ / rate_);
    if (!started_) {
      // Too short to stretch: silence of the right length.
      out.insert(out.end(), size_t(std::max<int64_t>(0, wanted)) * kChannels, 0);
      return;
    }
    const int tail = int(std::max<int64_t>(0, wanted - produced_));
    if (tail == 0) return;
    std::vector<float> block[kChannels];
    float* outputs[kChannels];
    for (int c = 0; c < kChannels; ++c) {
      block[c].assign(tail, 0.0f);
      outputs[c] = block[c].data();
    }
    stretch_.flush(outputs, tail, float(rate_));
    append(outputs, tail, out);
    produced_ += tail;
  }

 private:
  static constexpr int kChannels = 2;
  static constexpr int kBlock = 4096;

  void drain(std::vector<int16_t>& out) {
    int used = 0;
    const int available = int(pending_[0].size());
    if (!started_) {
      if (available < seekLength_) return;
      float* inputs[kChannels] = {pending_[0].data(), pending_[1].data()};
      stretch_.outputSeek(inputs, seekLength_);
      used = seekLength_;
      started_ = true;
    }
    while (available - used > 0) {
      const int take = std::min(kBlock, available - used);
      consumed_ += take;
      // Counted from the start, so rounding never adds up over a song.
      const int64_t due = std::llround(consumed_ / rate_);
      const int give = int(due - produced_);
      float* inputs[kChannels] = {pending_[0].data() + used, pending_[1].data() + used};
      std::vector<float> block[kChannels];
      float* outputs[kChannels];
      for (int c = 0; c < kChannels; ++c) {
        block[c].assign(std::max(give, 1), 0.0f);
        outputs[c] = block[c].data();
      }
      stretch_.process(inputs, take, outputs, std::max(give, 0));
      append(outputs, give, out);
      produced_ += std::max(give, 0);
      used += take;
    }
    for (auto& pending : pending_) pending.erase(pending.begin(), pending.begin() + used);
  }

  static void append(float* const* channels, int frames, std::vector<int16_t>& out) {
    for (int i = 0; i < frames; ++i) {
      for (int c = 0; c < kChannels; ++c) {
        const float s = std::max(-1.0f, std::min(1.0f, channels[c][i]));
        out.push_back(int16_t(std::lrint(s * 32767.0f)));
      }
    }
  }

  double rate_;
  signalsmith::stretch::SignalsmithStretch<float> stretch_;
  int seekLength_ = 0;
  bool started_ = false;
  int64_t received_ = 0;
  int64_t consumed_ = 0;
  int64_t produced_ = 0;
  std::vector<float> pending_[kChannels];
};

}  // namespace bitchord::speed
