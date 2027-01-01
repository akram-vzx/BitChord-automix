// JNI bridge for the song speed renderer (native/loopmix/speed_fx.h). Every call is made
// from a background thread, one song at a time.
//
// GPL-3.0-or-later, with the rest of BitChord.
#include <jni.h>

#include <new>
#include <vector>

#include "loopmix/speed_fx.h"

using bitchord::speed::SongRenderer;

namespace {

SongRenderer* From(jlong handle) { return reinterpret_cast<SongRenderer*>(handle); }

jshortArray ToArray(JNIEnv* env, const std::vector<int16_t>& samples) {
  jshortArray result = env->NewShortArray(jsize(samples.size()));
  if (result != nullptr && !samples.empty()) {
    env->SetShortArrayRegion(result, 0, jsize(samples.size()), samples.data());
  }
  return result;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_music_bitchord_mixed_SpeedStretch_nativeCreate(JNIEnv*, jclass, jint sampleRate, jdouble rate,
                                                        jboolean keepPitch, jboolean reverb) {
  if (sampleRate <= 0 || !(rate > 0.25 && rate < 4.0)) return 0;
  return reinterpret_cast<jlong>(
      new (std::nothrow) SongRenderer(sampleRate, rate, keepPitch == JNI_TRUE, reverb == JNI_TRUE));
}

JNIEXPORT jshortArray JNICALL
Java_com_music_bitchord_mixed_SpeedStretch_nativePush(JNIEnv* env, jclass, jlong handle, jshortArray samples,
                                                      jint frames) {
  std::vector<int16_t> out;
  if (handle != 0 && samples != nullptr && frames > 0 && frames * 2 <= env->GetArrayLength(samples)) {
    std::vector<int16_t> in(size_t(frames) * 2);
    env->GetShortArrayRegion(samples, 0, frames * 2, in.data());
    From(handle)->push(in.data(), frames, out);
  }
  return ToArray(env, out);
}

JNIEXPORT jshortArray JNICALL
Java_com_music_bitchord_mixed_SpeedStretch_nativeFinish(JNIEnv* env, jclass, jlong handle) {
  std::vector<int16_t> out;
  if (handle != 0) From(handle)->finish(out);
  return ToArray(env, out);
}

JNIEXPORT void JNICALL
Java_com_music_bitchord_mixed_SpeedStretch_nativeDestroy(JNIEnv*, jclass, jlong handle) {
  delete From(handle);
}

}  // extern "C"
