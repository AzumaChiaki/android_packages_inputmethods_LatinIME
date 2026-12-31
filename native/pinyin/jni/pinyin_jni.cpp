/*
 * Copyright (C) 2009 The Android Open Source Project
 * Copyright (C) 2026 The ArkUI Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <vector>

#include "../include/pinyinime.h"

using namespace ime_pinyin;

namespace {

// The longest result is a whole sentence, one Hanzi for each letter at most.
const size_t kMaxResultLength = 256;

jstring newString(JNIEnv *env, const char16 *text) {
  return env->NewString(reinterpret_cast<const jchar *>(text),
                        static_cast<jsize>(utf16_strlen(text)));
}

jboolean open(JNIEnv *env, jclass, jint fd, jlong offset, jlong length,
              jstring userDictionary) {
  const char *path = env->GetStringUTFChars(userDictionary, nullptr);
  if (path == nullptr) return JNI_FALSE;
  // The engine closes the descriptor that it is given.
  const bool opened = im_open_decoder_fd(dup(fd), static_cast<long>(offset),
                                         static_cast<long>(length), path);
  env->ReleaseStringUTFChars(userDictionary, path);
  if (!opened) im_close_decoder();
  return opened ? JNI_TRUE : JNI_FALSE;
}

void close(JNIEnv *, jclass) { im_close_decoder(); }

void flush(JNIEnv *, jclass) { im_flush_cache(); }

void setLearning(JNIEnv *, jclass, jboolean enable) {
  im_set_learning(enable == JNI_TRUE);
}

jint search(JNIEnv *env, jclass, jbyteArray pinyin) {
  const jsize length = env->GetArrayLength(pinyin);
  // The engine reads one byte past the letters.
  std::vector<jbyte> letters(static_cast<size_t>(length) + 1, 0);
  env->GetByteArrayRegion(pinyin, 0, length, letters.data());
  return static_cast<jint>(im_search(
      reinterpret_cast<const char *>(letters.data()), static_cast<size_t>(length)));
}

void reset(JNIEnv *, jclass) { im_reset_search(); }

jstring getPinyin(JNIEnv *env, jclass) {
  size_t decoded = 0;
  const char *pinyin = im_get_sps_str(&decoded);
  return env->NewStringUTF(pinyin == nullptr ? "" : pinyin);
}

jint getDecodedLength(JNIEnv *, jclass) {
  size_t decoded = 0;
  return im_get_sps_str(&decoded) == nullptr ? 0 : static_cast<jint>(decoded);
}

// The start of each syllable, followed by the end of the last one.
jintArray getSyllables(JNIEnv *env, jclass) {
  const unsigned short *starts = nullptr;
  const size_t count = im_get_spl_start_pos(starts);
  std::vector<jint> values(count + 1, 0);
  if (starts != nullptr) std::copy(starts, starts + count + 1, values.begin());
  const jintArray result = env->NewIntArray(static_cast<jsize>(values.size()));
  if (result != nullptr) {
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(values.size()), values.data());
  }
  return result;
}

jint getFixedLength(JNIEnv *, jclass) {
  return static_cast<jint>(im_get_fixed_len());
}

jstring getCandidate(JNIEnv *env, jclass, jint index) {
  char16 text[kMaxResultLength];
  if (index < 0 || im_get_candidate(static_cast<size_t>(index), text,
                                    kMaxResultLength) == nullptr) {
    text[0] = 0;
  }
  return newString(env, text);
}

jint choose(JNIEnv *, jclass, jint index) {
  return static_cast<jint>(im_choose(static_cast<size_t>(index)));
}

jobjectArray predict(JNIEnv *env, jclass, jstring history, jint limit) {
  char16 text[kMaxPredictSize + 1];
  const jsize length = env->GetStringLength(history);
  const jsize used = std::min(length, static_cast<jsize>(kMaxPredictSize));
  env->GetStringRegion(history, length - used, used, reinterpret_cast<jchar *>(text));
  text[used] = 0;
  char16 (*items)[kMaxPredictSize + 1] = nullptr;
  const jsize count = std::min(static_cast<jsize>(im_get_predicts(text, items)), limit);
  const jclass stringClass = env->FindClass("java/lang/String");
  const jobjectArray result = env->NewObjectArray(count, stringClass, nullptr);
  for (jsize i = 0; result != nullptr && i < count; i++) {
    const jstring item = newString(env, items[i]);
    env->SetObjectArrayElement(result, i, item);
    env->DeleteLocalRef(item);
  }
  return result;
}

const JNINativeMethod kMethods[] = {
    {"nativeOpen", "(IJJLjava/lang/String;)Z", reinterpret_cast<void *>(open)},
    {"nativeClose", "()V", reinterpret_cast<void *>(close)},
    {"nativeFlush", "()V", reinterpret_cast<void *>(flush)},
    {"nativeSetLearning", "(Z)V", reinterpret_cast<void *>(setLearning)},
    {"nativeSearch", "([B)I", reinterpret_cast<void *>(search)},
    {"nativeReset", "()V", reinterpret_cast<void *>(reset)},
    {"nativeGetPinyin", "()Ljava/lang/String;", reinterpret_cast<void *>(getPinyin)},
    {"nativeGetDecodedLength", "()I", reinterpret_cast<void *>(getDecodedLength)},
    {"nativeGetSyllables", "()[I", reinterpret_cast<void *>(getSyllables)},
    {"nativeGetFixedLength", "()I", reinterpret_cast<void *>(getFixedLength)},
    {"nativeGetCandidate", "(I)Ljava/lang/String;", reinterpret_cast<void *>(getCandidate)},
    {"nativeChoose", "(I)I", reinterpret_cast<void *>(choose)},
    {"nativePredict", "(Ljava/lang/String;I)[Ljava/lang/String;",
     reinterpret_cast<void *>(predict)},
};

}  // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *) {
  JNIEnv *env = nullptr;
  if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
  const jclass decoder = env->FindClass("com/android/inputmethod/pinyin/PinyinDecoder");
  if (decoder == nullptr) return JNI_ERR;
  if (env->RegisterNatives(decoder, kMethods,
                           sizeof(kMethods) / sizeof(kMethods[0])) != JNI_OK) {
    return JNI_ERR;
  }
  return JNI_VERSION_1_6;
}
