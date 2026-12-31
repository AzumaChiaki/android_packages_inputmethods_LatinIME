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

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.inputmethod.latin.AudioAndHapticFeedbackManager;
import com.android.inputmethod.latin.R;
import com.android.inputmethod.latin.common.Constants;

/**
 * The row of candidates above the keyboard, and the panel over the keyboard with those that have no
 * room in the row.
 */
public final class PinyinCandidateBar extends LinearLayout {
    private static final int TEXT_SIZE_SP = 20;
    private static final int TEXT_PADDING_DP = 13;
    private static final int MIN_WIDTH_DP = 44;
    private static final int PANEL_ROW_HEIGHT_DP = 48;
    private static final int PANEL_SPAN_DP = 31;
    private static final int BUTTON_WIDTH_DP = 44;

    private final RecyclerView mRow;
    private final ImageButton mExpandButton;
    private final Adapter mRowAdapter = new Adapter(false /* inPanel */);
    private final Adapter mPanelAdapter = new Adapter(true /* inPanel */);
    private final int mFirstColor;
    private final int mColor;
    private final TextPaint mPaint = new TextPaint();

    private PinyinInput mInput;
    private View mKeyboard;
    private View mPanel;
    private RecyclerView mPanelGrid;
    private GridLayoutManager mPanelLayout;
    private int mFirstInPanel;

    public PinyinCandidateBar(final Context context, final AttributeSet attrs) {
        super(context, attrs);
        final TypedArray style = context.obtainStyledAttributes(null,
                R.styleable.SuggestionStripView, R.attr.suggestionStripViewStyle, 0);
        mFirstColor = style.getColor(R.styleable.SuggestionStripView_colorAutoCorrect, 0);
        mColor = style.getColor(R.styleable.SuggestionStripView_colorSuggested, 0);
        style.recycle();
        mPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP,
                getResources().getDisplayMetrics()));

        mRow = new RecyclerView(context);
        mRow.setLayoutManager(
                new LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false));
        setUpList(mRow, mRowAdapter);
        addView(mRow, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));

        mExpandButton = new ImageButton(context, null, R.attr.suggestionWordStyle);
        mExpandButton.setImageResource(R.drawable.ic_pinyin_expand);
        mExpandButton.setColorFilter(mColor);
        mExpandButton.setScaleType(ImageView.ScaleType.CENTER);
        mExpandButton.setClickable(true);
        mExpandButton.setOnClickListener(view -> {
            AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(
                    Constants.CODE_UNSPECIFIED, view);
            setPanelShown(mPanel.getVisibility() != VISIBLE);
        });
        addView(mExpandButton, new LayoutParams(dp(BUTTON_WIDTH_DP), LayoutParams.MATCH_PARENT));
    }

    private static void setUpList(final RecyclerView list, final Adapter adapter) {
        list.setAdapter(adapter);
        list.setItemAnimator(null);
        list.setOverScrollMode(OVER_SCROLL_NEVER);
        list.setHapticFeedbackEnabled(false);
        list.setSoundEffectsEnabled(false);
        list.setFocusable(false);
    }

    private int dp(final int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    void setInput(final PinyinInput input, final View inputView) {
        mInput = input;
        mKeyboard = inputView.findViewById(R.id.keyboard_view);
        mPanel = inputView.findViewById(R.id.pinyin_candidate_panel);
        mPanelGrid = inputView.findViewById(R.id.pinyin_candidate_grid);
        mPanelLayout = new GridLayoutManager(getContext(), 1);
        mPanelLayout.setSpanSizeLookup(new SpanSizeLookup());
        mPanelGrid.setLayoutManager(mPanelLayout);
        setUpList(mPanelGrid, mPanelAdapter);
        // Both cover what is below them.
        setBackground(copyBackground(inputView.findViewById(R.id.suggestion_strip_view)));
        mPanel.setBackground(copyBackground(mKeyboard));
    }

    private Drawable copyBackground(final View view) {
        final Drawable background = view.getBackground();
        return background == null || background.getConstantState() == null ? null
                : background.getConstantState().newDrawable(getResources());
    }

    @SuppressLint("NotifyDataSetChanged")
    void update() {
        setVisibility(mInput.getCandidateCount() > 0 ? VISIBLE : GONE);
        // Keep the panel open only until all letters are converted.
        if (!mInput.isComposing()) setPanelShown(false);
        mRowAdapter.notifyDataSetChanged();
        mRow.scrollToPosition(0);
        if (mPanel.getVisibility() == VISIBLE) updatePanel();
    }

    private void setPanelShown(final boolean shown) {
        if (shown == (mPanel.getVisibility() == VISIBLE)) return;
        if (shown) updatePanel();
        mPanel.setVisibility(shown ? VISIBLE : GONE);
        mExpandButton.setRotation(shown ? 180 : 0);
        updateExpandDescription(shown);
    }

    private void updateExpandDescription(final boolean shown) {
        mExpandButton.setContentDescription(getResources().getString(shown
                ? R.string.spoken_pinyin_fewer_candidates : R.string.spoken_pinyin_more_candidates));
    }

    @SuppressLint("NotifyDataSetChanged")
    private void updatePanel() {
        final ViewGroup.LayoutParams params = mPanel.getLayoutParams();
        if (params.height != mKeyboard.getHeight()) {
            params.height = mKeyboard.getHeight();
            mPanel.setLayoutParams(params);
        }
        mFirstInPanel = countCandidatesInRow();
        mPanelLayout.setSpanCount(Math.max(4, mKeyboard.getWidth() / dp(PANEL_SPAN_DP)));
        mPanelLayout.getSpanSizeLookup().invalidateSpanIndexCache();
        mPanelAdapter.notifyDataSetChanged();
        mPanelGrid.scrollToPosition(0);
    }

    /** @return how many candidates are completely visible in the row while it is not scrolled. */
    private int countCandidatesInRow() {
        final int count = mInput.getCandidateCount();
        int left = getWidth() - dp(BUTTON_WIDTH_DP);
        for (int i = 0; i < count; i++) {
            left -= Math.max(dp(MIN_WIDTH_DP), Math.ceil(measure(mInput.getCandidate(i), i == 0)));
            if (left < 0) return i;
        }
        return count;
    }

    private float measure(final String text, final boolean first) {
        mPaint.setTypeface(first ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return mPaint.measureText(text) + 2 * dp(TEXT_PADDING_DP);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateExpandDescription(mPanel != null && mPanel.getVisibility() == VISIBLE);
    }

    /** Gives each candidate as many columns of the panel as its text needs. */
    private final class SpanSizeLookup extends GridLayoutManager.SpanSizeLookup {
        SpanSizeLookup() {
            setSpanIndexCacheEnabled(true);
        }

        @Override
        public int getSpanSize(final int position) {
            final int columns = mPanelLayout.getSpanCount();
            final float columnWidth = (float) mKeyboard.getWidth() / columns;
            final int index = mFirstInPanel + position;
            if (columnWidth <= 0 || index >= mInput.getCandidateCount()) return 1;
            final float width = measure(mInput.getCandidate(index), index == 0);
            return Math.max(1, Math.min(columns, (int) Math.ceil(width / columnWidth)));
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final TextView mText;

        Holder(final TextView text) {
            super(text);
            mText = text;
        }
    }

    private final class Adapter extends RecyclerView.Adapter<Holder> {
        private final boolean mInPanel;

        Adapter(final boolean inPanel) {
            mInPanel = inPanel;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
            final TextView text =
                    new TextView(parent.getContext(), null, R.attr.suggestionWordStyle);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE_SP);
            text.setGravity(Gravity.CENTER);
            text.setSingleLine(true);
            text.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            text.setPadding(dp(TEXT_PADDING_DP), 0, dp(TEXT_PADDING_DP), 0);
            text.setMinWidth(mInPanel ? 0 : dp(MIN_WIDTH_DP));
            text.setLayoutParams(mInPanel
                    ? new RecyclerView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(PANEL_ROW_HEIGHT_DP))
                    : new RecyclerView.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
            text.setClickable(true);
            final Holder holder = new Holder(text);
            text.setOnClickListener(view -> {
                final int position = holder.getBindingAdapterPosition();
                if (position != RecyclerView.NO_POSITION) {
                    mInput.onCandidateClicked(getFirst() + position, view);
                }
            });
            return holder;
        }

        private int getFirst() {
            return mInPanel ? mFirstInPanel : 0;
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position) {
            final int index = getFirst() + position;
            holder.mText.setText(mInput.getCandidate(index));
            holder.mText.setTextColor(index == 0 ? mFirstColor : mColor);
            holder.mText.setTypeface(index == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }

        @Override
        public int getItemCount() {
            return mInput == null ? 0 : Math.max(0, mInput.getCandidateCount() - getFirst());
        }
    }
}
