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

import java.util.ArrayList;

/**
 * The text that is being composed: characters that are settled, the letters that the engine holds
 * and letters that wait because the engine only takes nine syllables at a time.
 */
final class PinyinComposer {
    private final PinyinDecoder mDecoder;

    /** Characters of finished parts of a long sentence. */
    private final StringBuilder mPrefix = new StringBuilder();
    /** The letters in the engine. */
    private String mLetters = "";
    /** The words that were chosen for the first of these letters. */
    private final ArrayList<String> mChoices = new ArrayList<>();
    /** Letters after those in the engine, or everything when {@link #mLiteral} is set. */
    private final StringBuilder mTail = new StringBuilder();
    /** Set when a capital letter was typed: the text is not Pinyin. */
    private boolean mLiteral;

    private int mCandidateCount;
    private int mDecodedLength;
    private int mFixedLength;
    private int[] mSyllables = { 0 };
    private String mSentence = "";

    PinyinComposer(final PinyinDecoder decoder) {
        mDecoder = decoder;
    }

    boolean isComposing() {
        return mPrefix.length() > 0 || !mLetters.isEmpty() || mTail.length() > 0;
    }

    void clear() {
        mPrefix.setLength(0);
        mTail.setLength(0);
        mLiteral = false;
        clearEngine();
    }

    private void clearEngine() {
        mDecoder.reset();
        mChoices.clear();
        mLetters = "";
        mCandidateCount = 0;
        mDecodedLength = 0;
        mFixedLength = 0;
        mSyllables = new int[] { 0 };
        mSentence = "";
    }

    static boolean isLetter(final int codePoint) {
        return (codePoint >= 'a' && codePoint <= 'z') || (codePoint >= 'A' && codePoint <= 'Z');
    }

    /** Adds a Latin letter, or an apostrophe between two syllables. */
    void add(final char letter) {
        if (letter == '\'') {
            final CharSequence last = mTail.length() > 0 ? mTail : mLetters;
            if (last.length() == 0 || last.charAt(last.length() - 1) == '\'') return;
        }
        if (letter >= 'A' && letter <= 'Z' && !mLiteral) {
            final String typed = getLiteral();
            clear();
            mTail.append(typed);
            mLiteral = true;
        }
        if (mLiteral || mTail.length() > 0) {
            mTail.append(letter);
            return;
        }
        search(mLetters + letter);
    }

    /** Decodes the letters again and repeats the choices that were made for them. */
    private void search(final String letters) {
        if (mFixedLength > 0) mDecoder.reset();
        final String head = letters.substring(0,
                Math.min(letters.length(), PinyinDecoder.MAX_LETTERS));
        mCandidateCount = mDecoder.search(head);
        for (int i = 0; i < mChoices.size(); i++) {
            final int candidate = findCandidate(i);
            if (candidate < 0) {
                mChoices.subList(i, mChoices.size()).clear();
                break;
            }
            mCandidateCount = mDecoder.chooseAgain(candidate);
        }
        update();
        mTail.insert(0, letters.substring(mLetters.length()));
    }

    private int findCandidate(final int choice) {
        final String text = mChoices.get(choice);
        for (int i = 1; i < mCandidateCount; i++) {
            if (text.equals(mDecoder.getCandidate(i))) return i;
        }
        // Candidate 0 settles all letters. The engine leaves out a word that is equal to it.
        return choice == mChoices.size() - 1 && mCandidateCount > 0
                && String.join("", mChoices).equals(mDecoder.getCandidate(0)) ? 0 : -1;
    }

    private void update() {
        mLetters = mDecoder.getPinyin();
        mDecodedLength = mDecoder.getDecodedLength();
        mSyllables = mDecoder.getSyllables();
        mFixedLength = Math.min(mDecoder.getFixedLength(), mSyllables.length - 1);
        mSentence = mCandidateCount > 0 ? mDecoder.getCandidate(0) : "";
    }

    /** Takes back the last letter, or the last choice when no letter is left after it. */
    void deleteLast() {
        if (mTail.length() > 0) {
            mTail.setLength(mTail.length() - 1);
            if (mTail.length() == 0) mLiteral = false;
        } else if (!mLetters.isEmpty()) {
            String letters = mLetters;
            if (!mChoices.isEmpty() && mSyllables[mFixedLength] >= letters.length()) {
                mChoices.remove(mChoices.size() - 1);
            } else {
                letters = letters.substring(0, letters.length() - 1);
            }
            if (letters.isEmpty()) clearEngine(); else search(letters);
        } else if (mPrefix.length() > 0) {
            mPrefix.setLength(mPrefix.offsetByCodePoints(mPrefix.length(), -1));
        }
    }

    /** Whether the letters as typed are offered before the characters. */
    private boolean isLiteralFirst() {
        return isComposing()
                && (mLiteral || mCandidateCount == 0 || mDecodedLength < mLetters.length());
    }

    int getCandidateCount() {
        return mCandidateCount + (isLiteralFirst() ? 1 : 0);
    }

    String getCandidate(final int index) {
        final int candidate = isLiteralFirst() ? index - 1 : index;
        if (candidate < 0) return getLiteral();
        // Do not repeat the characters that are already chosen.
        return candidate == 0 && mFixedLength < mSentence.length()
                ? mSentence.substring(mFixedLength) : mDecoder.getCandidate(candidate);
    }

    /** @return the text to enter, or null when some letters are still to be converted. */
    String choose(final int index) {
        int candidate = index;
        if (isLiteralFirst()) {
            if (index == 0) return takeLiteral();
            candidate--;
        }
        mChoices.add(mDecoder.getCandidate(candidate));
        mCandidateCount = mDecoder.choose(candidate);
        update();
        if (mFixedLength < mSyllables.length - 1) return null;
        // The engine is done with its letters. Continue with those that it could not take.
        mPrefix.append(mSentence);
        final String rest = mLetters.substring(
                Math.min(mSyllables[mFixedLength], mLetters.length())) + mTail;
        mTail.setLength(0);
        clearEngine();
        final int start = rest.startsWith("'") ? 1 : 0;
        if (rest.length() > start) {
            search(rest.substring(start));
            return null;
        }
        final String text = mPrefix.toString();
        clear();
        return text;
    }

    /** Ends the composition with the best candidates. */
    String takeBest() {
        String text = null;
        while (text == null && isComposing()) text = choose(0);
        return text == null ? "" : text;
    }

    /** Ends the composition with the letters as typed. */
    String takeLiteral() {
        final String text = getLiteral();
        clear();
        return text;
    }

    private String getFixedText() {
        return mPrefix + mSentence.substring(0, Math.min(mFixedLength, mSentence.length()));
    }

    private String getLiteral() {
        return getFixedText() + mLetters.substring(
                Math.min(mSyllables[mFixedLength], mLetters.length())) + mTail;
    }

    /** The text to show in the editor, with spaces between the syllables. */
    String getDisplayText() {
        if (mLiteral || mDecodedLength < mLetters.length()) return getLiteral();
        final StringBuilder text = new StringBuilder(getFixedText());
        for (int i = mFixedLength; i < mSyllables.length - 1; i++) {
            final String syllable = mLetters.substring(mSyllables[i], mSyllables[i + 1]);
            text.append(syllable);
            if (i < mSyllables.length - 2 && !syllable.endsWith("'")) text.append(' ');
        }
        return text.append(mTail).toString();
    }
}
