/*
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

package com.android.inputmethod.pinyin;

import java.nio.charset.StandardCharsets;

/** Java side of the Pinyin engine. There is one engine for the process, used on the main thread. */
final class PinyinDecoder {
    /** The engine keeps at most this many letters. */
    static final int MAX_LETTERS = 39;

    static {
        System.loadLibrary("jni_pinyinime");
    }

    private boolean mOpened;
    private boolean mLearning = true;

    /**
     * @param fd a file that holds the system dictionary; it stays open.
     * @param userDictionary the file that remembers the user's choices, created when missing.
     */
    boolean open(final int fd, final long offset, final long length, final String userDictionary) {
        close();
        mOpened = nativeOpen(fd, offset, length, userDictionary);
        setLearning(mLearning);
        return mOpened;
    }

    boolean isOpened() {
        return mOpened;
    }

    void close() {
        if (mOpened) nativeClose();
        mOpened = false;
    }

    /** Writes new words to the user dictionary. */
    void flush() {
        if (mOpened) nativeFlush();
    }

    /** Whether the user's choices are remembered. */
    void setLearning(final boolean enabled) {
        mLearning = enabled;
        if (mOpened) nativeSetLearning(enabled);
    }

    /** @return the number of candidates. */
    int search(final String letters) {
        if (!mOpened || letters.isEmpty()) return 0;
        return nativeSearch(letters.getBytes(StandardCharsets.US_ASCII));
    }

    void reset() {
        if (mOpened) nativeReset();
    }

    /** The letters that the engine holds. It drops letters beyond nine syllables. */
    String getPinyin() {
        return mOpened ? nativeGetPinyin() : "";
    }

    /** How many of the letters form syllables. */
    int getDecodedLength() {
        return mOpened ? nativeGetDecodedLength() : 0;
    }

    /** The start of each syllable, followed by the end of the last one. */
    int[] getSyllables() {
        return mOpened ? nativeGetSyllables() : new int[] { 0 };
    }

    /** How many syllables already have a chosen character. */
    int getFixedLength() {
        return mOpened ? nativeGetFixedLength() : 0;
    }

    /** Candidate 0 is the whole sentence, the others are words for the next syllables. */
    String getCandidate(final int index) {
        return mOpened ? nativeGetCandidate(index) : "";
    }

    int choose(final int index) {
        return mOpened ? nativeChoose(index) : 0;
    }

    /** Repeats an earlier choice after the letters changed, without counting it again. */
    int chooseAgain(final int index) {
        if (!mOpened) return 0;
        nativeSetLearning(false);
        final int candidates = nativeChoose(index);
        nativeSetLearning(mLearning);
        return candidates;
    }

    /** Words that often follow the text. */
    String[] predict(final String history, final int limit) {
        if (!mOpened || history.isEmpty()) return new String[0];
        return nativePredict(history, limit);
    }

    private static native boolean nativeOpen(int fd, long offset, long length,
            String userDictionary);
    private static native void nativeClose();
    private static native void nativeFlush();
    private static native void nativeSetLearning(boolean enabled);
    private static native int nativeSearch(byte[] letters);
    private static native void nativeReset();
    private static native String nativeGetPinyin();
    private static native int nativeGetDecodedLength();
    private static native int[] nativeGetSyllables();
    private static native int nativeGetFixedLength();
    private static native String nativeGetCandidate(int index);
    private static native int nativeChoose(int index);
    private static native String[] nativePredict(String history, int limit);
}
