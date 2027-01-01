// The rest of what a song's sound can be changed to: its pitch moving with its speed, as a record
// played faster or slower, and a room around it. Like speed_stretch.h it works a block at a time,
// and output frame n holds what the source has at frame n * rate.
//
// GPL-3.0-or-later, with the rest of BitChord.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <memory>
#include <vector>

#include "speed_stretch.h"

namespace bitchord::speed {

// Band-limited resampling (a Blackman-windowed sinc), so speed and pitch move together.
class Resampler {
 public:
  explicit Resampler(double rate) : rate_(rate), cutoff_(std::min(1.0, 1.0 / rate) * 0.95) {
    half_ = int(std::ceil(kZeros / cutoff_));
    table_.resize(size_t(half_) * kPhases + 2, 0.0f);
    const double pi = 3.14159265358979323846;
    for (size_t i = 0; i < table_.size(); ++i) {
      const double x = double(i) / kPhases;
      if (x >= half_) continue;
      const double a = pi * cutoff_ * x;
      const double sinc = x == 0.0 ? 1.0 : std::sin(a) / a;
      const double w = 0.42 + 0.5 * std::cos(pi * x / half_) + 0.08 * std::cos(2 * pi * x / half_);
      table_[i] = float(cutoff_ * sinc * w);
    }
  }

  void push(const int16_t* samples, int frames, std::vector<int16_t>& out) {
    if (frames <= 0) return;
    pending_.insert(pending_.end(), samples, samples + size_t(frames) * 2);
    received_ += frames;
    emit(out, received_ - half_ - 1, INT64_MAX);
  }

  // Writes what is left, so the result is received / rate frames long.
  void finish(std::vector<int16_t>& out) { emit(out, INT64_MAX, std::llround(received_ / rate_)); }

 private:
  static constexpr int kZeros = 16;
  static constexpr int kPhases = 512;

  void emit(std::vector<int16_t>& out, int64_t lastReady, int64_t wanted) {
    while (produced_ < wanted) {
      // From the start every time, so rounding never adds up over a song.
      const double at = produced_ * rate_;
      const int64_t base = int64_t(at);
      if (base > lastReady) break;
      float left = 0.0f;
      float right = 0.0f;
      const int64_t from = std::max<int64_t>(first_, base - half_ + 1);
      const int64_t to = std::min<int64_t>(received_ - 1, base + half_);
      for (int64_t i = from; i <= to; ++i) {
        const double p = std::abs(at - i) * kPhases;
        const size_t k = size_t(p);
        if (k + 1 >= table_.size()) continue;
        const float w = table_[k] + (table_[k + 1] - table_[k]) * float(p - k);
        const size_t s = size_t(i - first_) * 2;
        left += w * pending_[s];
        right += w * pending_[s + 1];
      }
      out.push_back(int16_t(std::lrint(std::max(-32768.0f, std::min(32767.0f, left)))));
      out.push_back(int16_t(std::lrint(std::max(-32768.0f, std::min(32767.0f, right)))));
      ++produced_;
    }
    const int64_t keep = std::max<int64_t>(first_, int64_t(produced_ * rate_) - half_ - 1);
    const int64_t drop = std::min<int64_t>(keep - first_, int64_t(pending_.size() / 2));
    if (drop > 0) {
      pending_.erase(pending_.begin(), pending_.begin() + size_t(drop) * 2);
      first_ += drop;
    }
  }

  double rate_;
  double cutoff_;
  int half_ = 0;
  int64_t first_ = 0;
  int64_t received_ = 0;
  int64_t produced_ = 0;
  std::vector<float> table_;
  std::vector<int16_t> pending_;
};

// A medium room after Freeverb (public domain): eight damped combs into four all-passes a side. It
// adds nothing to the song's length and leaves the dry signal where it was, so beats do not move.
class Reverb {
 public:
  explicit Reverb(int sampleRate) {
    const double scale = sampleRate / 44100.0;
    const int combs[] = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617};
    const int passes[] = {556, 441, 341, 225};
    for (int c = 0; c < 2; ++c) {
      for (int length : combs) combs_[c].emplace_back(int((length + c * 23) * scale));
      for (int length : passes) passes_[c].emplace_back(int((length + c * 23) * scale));
    }
  }

  void process(int16_t* samples, int frames) {
    for (int i = 0; i < frames; ++i) {
      const float left = samples[i * 2] / 32768.0f;
      const float right = samples[i * 2 + 1] / 32768.0f;
      const float input = (left + right) * kInput;
      const float wetLeft = tail(0, input);
      const float wetRight = tail(1, input);
      samples[i * 2] = pack(left * kDry + wetLeft * kWet);
      samples[i * 2 + 1] = pack(right * kDry + wetRight * kWet);
    }
  }

 private:
  static constexpr float kInput = 0.015f;
  static constexpr float kFeedback = 0.84f;  // room size 0.5: a tail of about a second and a half
  static constexpr float kDamp = 0.2f;
  static constexpr float kDry = 0.85f;
  static constexpr float kWet = 0.65f;

  struct Line {
    explicit Line(int length) : buffer(size_t(std::max(length, 1)), 0.0f) {}
    std::vector<float> buffer;
    size_t at = 0;
    float store = 0.0f;
  };

  float tail(int channel, float input) {
    float sum = 0.0f;
    for (Line& comb : combs_[channel]) {
      const float out = comb.buffer[comb.at];
      comb.store = out * (1.0f - kDamp) + comb.store * kDamp;
      comb.buffer[comb.at] = input + comb.store * kFeedback;
      comb.at = (comb.at + 1) % comb.buffer.size();
      sum += out;
    }
    for (Line& pass : passes_[channel]) {
      const float buffered = pass.buffer[pass.at];
      const float out = buffered - sum;
      pass.buffer[pass.at] = sum + buffered * 0.5f;
      pass.at = (pass.at + 1) % pass.buffer.size();
      sum = out;
    }
    return sum;
  }

  // Peaks the room adds on a loud master are rounded off rather than clipped.
  static int16_t pack(float s) {
    const float size = std::abs(s);
    if (size > 0.9f) s = std::copysign(0.9f + 0.1f * std::tanh((size - 0.9f) / 0.1f), s);
    return int16_t(std::lrint(s * 32767.0f));
  }

  std::vector<Line> combs_[2];
  std::vector<Line> passes_[2];
};

// One song with its sound changed: its speed (keeping the pitch or not), then the room.
class SongRenderer {
 public:
  SongRenderer(int sampleRate, double rate, bool keepPitch, bool reverb) {
    if (rate != 1.0) {
      if (keepPitch) stretch_ = std::make_unique<SpeedStretch>(sampleRate, rate);
      else resampler_ = std::make_unique<Resampler>(rate);
    }
    if (reverb) reverb_ = std::make_unique<Reverb>(sampleRate);
  }

  void push(const int16_t* samples, int frames, std::vector<int16_t>& out) {
    if (frames <= 0) return;
    const size_t from = out.size();
    if (stretch_) stretch_->push(samples, frames, out);
    else if (resampler_) resampler_->push(samples, frames, out);
    else out.insert(out.end(), samples, samples + size_t(frames) * 2);
    wet(out, from);
  }

  void finish(std::vector<int16_t>& out) {
    const size_t from = out.size();
    if (stretch_) stretch_->finish(out);
    else if (resampler_) resampler_->finish(out);
    wet(out, from);
  }

 private:
  void wet(std::vector<int16_t>& out, size_t from) {
    if (reverb_ && out.size() > from) reverb_->process(out.data() + from, int((out.size() - from) / 2));
  }

  std::unique_ptr<SpeedStretch> stretch_;
  std::unique_ptr<Resampler> resampler_;
  std::unique_ptr<Reverb> reverb_;
};

}  // namespace bitchord::speed
