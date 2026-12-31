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

import android.content.res.AssetFileDescriptor;
import android.content.res.Resources;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.EditorInfo;

import com.android.inputmethod.compat.EditorInfoCompatUtils;
import com.android.inputmethod.event.Event;
import com.android.inputmethod.latin.AudioAndHapticFeedbackManager;
import com.android.inputmethod.latin.LatinIME;
import com.android.inputmethod.latin.R;
import com.android.inputmethod.latin.RichInputConnection;
import com.android.inputmethod.latin.RichInputMethodSubtype;
import com.android.inputmethod.latin.common.Constants;
import com.android.inputmethod.latin.settings.SettingsValues;

import java.io.File;
import java.io.IOException;

/**
 * Simplified Chinese input with Pinyin. While it is active it handles letters, choices and
 * punctuation. Everything else goes on to the logic for alphabetic languages.
 */
public final class PinyinInput {
    private static final String TAG = PinyinInput.class.getSimpleName();
    private static final String USER_DICTIONARY = "pinyin_user.dict";
    private static final int MAX_PREDICTIONS = 30;
    private static final int QUOTE_CONTEXT_LENGTH = 64;

    private final LatinIME mLatinIme;
    private final RichInputConnection mConnection;

    /** Null until Chinese is used, so that other languages do not load the engine. */
    private PinyinDecoder mDecoder;
    private PinyinComposer mComposer;
    private boolean mActive;
    private boolean mWebAddress;
    private boolean mPredictionEnabled;
    private String[] mPredictions = {};
    private PinyinCandidateBar mCandidateBar;

    public PinyinInput(final LatinIME latinIme, final RichInputConnection connection) {
        mLatinIme = latinIme;
        mConnection = connection;
    }

    public static boolean isPinyinSubtype(final RichInputMethodSubtype subtype) {
        return "zh".equals(subtype.getLocale().getLanguage())
                && "CN".equals(subtype.getLocale().getCountry());
    }

    /** Whether Chinese can be entered: not in passwords, e-mail addresses and terminals. */
    public static boolean isFieldSupported(final EditorInfo editorInfo) {
        if (editorInfo == null || EditorInfoCompatUtils.hasFlagForceAscii(editorInfo.imeOptions)
                || (editorInfo.inputType & InputType.TYPE_MASK_CLASS)
                        != InputType.TYPE_CLASS_TEXT) {
            return false;
        }
        switch (editorInfo.inputType & InputType.TYPE_MASK_VARIATION) {
        case InputType.TYPE_TEXT_VARIATION_PASSWORD:
        case InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD:
        case InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD:
        case InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS:
        case InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS:
            return false;
        default:
            return true;
        }
    }

    public boolean isActive() {
        return mActive;
    }

    boolean isComposing() {
        return mActive && mComposer.isComposing();
    }

    /** Called when the keyboard views are created. */
    public void setInputView(final View inputView) {
        mCandidateBar = inputView.findViewById(R.id.pinyin_candidate_bar);
        if (mCandidateBar != null) mCandidateBar.setInput(this, inputView);
        updateCandidates();
    }

    /** Called when another text field, another language or other settings are used. */
    public void update(final EditorInfo editorInfo, final RichInputMethodSubtype subtype,
            final SettingsValues settings) {
        if (mComposer != null) mComposer.clear();
        mPredictions = new String[0];
        mActive = isPinyinSubtype(subtype) && isFieldSupported(editorInfo) && open();
        if (mActive) {
            mWebAddress = (editorInfo.inputType & InputType.TYPE_MASK_VARIATION)
                    == InputType.TYPE_TEXT_VARIATION_URI;
            mDecoder.setLearning(settings.isPersonalizedLearningEnabled()
                    && settings.mUsePersonalizedDicts);
            mPredictionEnabled = settings.mBigramPredictionEnabled && !mWebAddress;
        }
        updateCandidates();
    }

    private boolean open() {
        if (mDecoder != null) return mDecoder.isOpened();
        mDecoder = new PinyinDecoder();
        mComposer = new PinyinComposer(mDecoder);
        try (AssetFileDescriptor file =
                mLatinIme.getResources().openRawResourceFd(R.raw.dict_pinyin)) {
            final File userDictionary = new File(mLatinIme.getFilesDir(), USER_DICTIONARY);
            if (!mDecoder.open(file.getParcelFileDescriptor().getFd(), file.getStartOffset(),
                    file.getLength(), userDictionary.getPath())) {
                Log.e(TAG, "Could not load the Pinyin dictionary");
            }
        } catch (IOException | Resources.NotFoundException e) {
            Log.e(TAG, "Could not open the Pinyin dictionary", e);
        }
        return mDecoder.isOpened();
    }

    /** @return whether the event is handled. */
    public boolean onEvent(final Event event) {
        if (!mActive) return false;
        final int codePoint = event.mCodePoint;
        if (codePoint == Event.NOT_A_CODE_POINT) return onFunctionalKey(event.mKeyCode);
        if (PinyinComposer.isLetter(codePoint)
                || (codePoint == Constants.CODE_SINGLE_QUOTE && isComposing())) {
            mPredictions = new String[0];
            mComposer.add((char) codePoint);
            showComposingText();
            return true;
        }
        if (isComposing()) {
            if (codePoint == Constants.CODE_ENTER) {
                finishComposing();
                return true;
            }
            if (codePoint == Constants.CODE_SPACE) {
                choose(0);
                return true;
            }
            commit(mComposer.takeBest(), false /* predict */);
        }
        clearPredictions();
        final String text = codePoint == Constants.CODE_SPACE ? " " : getPunctuation(codePoint);
        if (text == null) return false;
        commit(text, false /* predict */);
        return true;
    }

    private boolean onFunctionalKey(final int keyCode) {
        switch (keyCode) {
        case Constants.CODE_DELETE:
            if (isComposing()) {
                mComposer.deleteLast();
                showComposingText();
                return true;
            }
            clearPredictions();
            return false;
        case Constants.CODE_SHIFT_ENTER:
            if (!isComposing()) return false;
            finishComposing();
            return true;
        case Constants.CODE_SHIFT:
        case Constants.CODE_CAPSLOCK:
        case Constants.CODE_SWITCH_ALPHA_SYMBOL:
        case Constants.CODE_SYMBOL_SHIFT:
        case Constants.CODE_EMOJI:
        case Constants.CODE_ALPHA_FROM_EMOJI:
        case Constants.CODE_UNSPECIFIED:
            return false;
        default:
            finishComposing();
            return false;
        }
    }

    /** Called before text of another source, for example an emoji, is entered. */
    public void onTextInput() {
        if (isComposing()) commit(mComposer.takeBest(), false /* predict */);
        clearPredictions();
    }

    /** @return whether the change of the cursor is handled. */
    public boolean onUpdateSelection(final int oldSelStart, final int oldSelEnd,
            final int newSelStart, final int newSelEnd) {
        if (!mActive || mConnection.isBelatedExpectedUpdate(
                oldSelStart, newSelStart, oldSelEnd, newSelEnd)) {
            return isComposing();
        }
        clearPredictions();
        if (!isComposing()) return false;
        // The cursor was moved away. Leave the text as it is.
        mComposer.clear();
        mConnection.resetCachesUponCursorMoveAndReturnSuccess(newSelStart, newSelEnd,
                true /* shouldFinishComposition */);
        updateCandidates();
        return true;
    }

    /** Ends the composition with the letters as typed. */
    public void finishComposing() {
        if (isComposing()) commit(mComposer.takeLiteral(), false /* predict */);
        clearPredictions();
    }

    /** Called when the keyboard is hidden. */
    public void onFinishInputView() {
        finishComposing();
        if (mActive) mDecoder.flush();
    }

    int getCandidateCount() {
        if (!mActive) return 0;
        return mPredictions.length > 0 ? mPredictions.length : mComposer.getCandidateCount();
    }

    String getCandidate(final int index) {
        return mPredictions.length > 0 ? mPredictions[index] : mComposer.getCandidate(index);
    }

    void onCandidateClicked(final int index, final View view) {
        AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(
                Constants.CODE_UNSPECIFIED, view);
        if (index < 0 || index >= getCandidateCount()) return;
        if (mPredictions.length > 0) commit(mPredictions[index], true /* predict */);
        else choose(index);
    }

    private void choose(final int index) {
        final String text = mComposer.choose(index);
        if (text == null) showComposingText();
        else commit(text, true /* predict */);
    }

    private void showComposingText() {
        mConnection.beginBatchEdit();
        mConnection.setComposingText(mComposer.getDisplayText(), 1);
        mConnection.endBatchEdit();
        updateCandidates();
    }

    private void commit(final String text, final boolean predict) {
        mConnection.beginBatchEdit();
        mConnection.commitText(text, 1);
        mConnection.endBatchEdit();
        mPredictions = predict && mPredictionEnabled
                ? mDecoder.predict(text, MAX_PREDICTIONS) : new String[0];
        updateCandidates();
    }

    private void clearPredictions() {
        if (mPredictions.length == 0) return;
        mPredictions = new String[0];
        updateCandidates();
    }

    private void updateCandidates() {
        if (mCandidateBar != null) mCandidateBar.update();
    }

    /** @return the text for a punctuation key, or null when the key has no Chinese form. */
    private String getPunctuation(final int codePoint) {
        if (mWebAddress) {
            switch (codePoint) {
            case '。': return ".";
            case '，': return ",";
            case '？': return "?";
            case '；': return ";";
            case '￥': return "$";
            default: return null;
            }
        }
        switch (codePoint) {
        // Numbers such as 3.14 and times such as 12:30 keep the narrow form.
        case '.':
        case '。': return isAfterDigit() ? "." : "。";
        case ':': return isAfterDigit() ? ":" : "：";
        case ',': return "，";
        case '?': return "？";
        case '!': return "！";
        case ';': return "；";
        case '(': return "（";
        case ')': return "）";
        case '<': return "《";
        case '>': return "》";
        case '[': return "【";
        case ']': return "】";
        case '\\': return "、";
        case '^': return "……";
        case '_': return "——";
        case '`': return "·";
        case '"': return isQuoteOpen('“', '”') ? "”" : "“";
        case '\'': return isQuoteOpen('‘', '’') ? "’" : "‘";
        default: return null;
        }
    }

    private boolean isAfterDigit() {
        final int before = mConnection.getCodePointBeforeCursor();
        return before >= '0' && before <= '9';
    }

    private boolean isQuoteOpen(final char opening, final char closing) {
        final CharSequence text = mConnection.getTextBeforeCursor(QUOTE_CONTEXT_LENGTH, 0);
        return text != null && TextUtils.lastIndexOf(text, opening)
                > TextUtils.lastIndexOf(text, closing);
    }
}
