package com.jotapeveloper.fision.chords;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;

import com.jotapeveloper.fision.R;

/**
 * Capo fret stepper with the look of [SlidingChipSelector]: an outlined pill
 * with "−" on the left, "+" on the right and the fret in the middle. With a
 * capo on, the pill fills white like the selected chip. Holding the middle
 * takes the capo off.
 */
public class CapoStepper extends View {

    public interface OnFretChangedListener { void onFretChanged(int fret); }

    public static final int MAX_FRET = 11;

    private int fret = 0;
    @Nullable private OnFretChangedListener listener;

    private final int touchSlop;
    private float downX, downY;
    /** The current touch already reset the capo; its release does nothing. */
    private boolean resetDone;
    private final Runnable resetOnHold = () -> {
        resetDone = true;
        changeFret(0, HapticFeedbackConstants.LONG_PRESS);
    };

    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sign = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Typeface regular;
    private final Typeface bold;

    public CapoStepper(Context c) { this(c, null); }

    public CapoStepper(Context c, @Nullable AttributeSet a) {
        super(c, a);
        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        float d = getResources().getDisplayMetrics().density;
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(1f * d);
        outline.setColor(Color.argb(90, 255, 255, 255));
        fill.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(12f * getResources().getDisplayMetrics().scaledDensity);
        sign.setStyle(Paint.Style.STROKE);
        sign.setStrokeWidth(1.4f * d);
        sign.setStrokeCap(Paint.Cap.ROUND);
        Typeface tf = null;
        try { tf = ResourcesCompat.getFont(c, R.font.noto_sans_regular); } catch (Exception ignored) {}
        regular = tf != null ? tf : Typeface.DEFAULT;
        bold = Typeface.create(regular, Typeface.BOLD);
        updateDescription();
    }

    public void setOnFretChangedListener(@Nullable OnFretChangedListener l) { listener = l; }

    public int getFret() { return fret; }

    /** Shows [fret] without a callback. */
    public void setFret(int fret) {
        int f = Math.max(0, Math.min(MAX_FRET, fret));
        if (f == this.fret) return;
        this.fret = f;
        updateDescription();
        invalidate();
    }

    private void updateDescription() {
        setContentDescription(getContext().getString(R.string.chord_capo, fret));
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        float d = getResources().getDisplayMetrics().density;
        int h = (int) (30 * d);
        setMeasuredDimension(resolveSize((int) (112 * d), wSpec), resolveSize(h, hSpec));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                resetDone = false;
                downX = e.getX();
                downY = e.getY();
                // The label area: between the "−" and "+" ends of the pill.
                if (fret > 0 && downX > getHeight() && downX < getWidth() - getHeight()) {
                    postDelayed(resetOnHold, ViewConfiguration.getLongPressTimeout());
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(e.getX() - downX, e.getY() - downY) > touchSlop) {
                    removeCallbacks(resetOnHold);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(resetOnHold);
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(resetOnHold);
                if (resetDone) return true;
                // Left half steps down, right half steps up.
                changeFret(fret + (e.getX() < getWidth() / 2f ? -1 : 1),
                        HapticFeedbackConstants.CLOCK_TICK);
                performClick();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    /** Applies a fret picked by the user, with haptics and callback. */
    private void changeFret(int target, int haptic) {
        int next = Math.max(0, Math.min(MAX_FRET, target));
        if (next == fret) return;
        performHapticFeedback(haptic);
        fret = next;
        updateDescription();
        invalidate();
        if (listener != null) listener.onFretChanged(fret);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(resetOnHold);
        super.onDetachedFromWindow();
    }

    @Override
    public boolean performClick() { return super.performClick(); }

    @Override
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float left = getPaddingLeft(), top = getPaddingTop();
        float w = getWidth() - left - getPaddingRight();
        float h = getHeight() - top - getPaddingBottom();
        float rad = h / 2f;
        boolean on = fret > 0;
        if (on) {
            r.set(left, top, left + w, top + h);
            c.drawRoundRect(r, rad, rad, fill);
        } else {
            float inset = outline.getStrokeWidth() / 2f;
            r.set(left + inset, top + inset, left + w - inset, top + h - inset);
            c.drawRoundRect(r, rad, rad, outline);
        }
        int ink = on ? Color.BLACK : Color.argb(210, 255, 255, 255);
        float cy = top + h / 2f;
        float arm = 4f * d;
        sign.setColor(ink);
        sign.setAlpha(fret < MAX_FRET ? Color.alpha(ink) : 90);
        float px = left + w - rad;
        c.drawLine(px - arm, cy, px + arm, cy, sign);
        c.drawLine(px, cy - arm, px, cy + arm, sign);
        sign.setAlpha(fret > 0 ? Color.alpha(ink) : 90);
        float mx = left + rad;
        c.drawLine(mx - arm, cy, mx + arm, cy, sign);
        text.setTypeface(on ? bold : regular);
        text.setColor(ink);
        float ty = cy - (text.descent() + text.ascent()) / 2f;
        c.drawText(getContext().getString(R.string.chord_capo, fret), left + w / 2f, ty, text);
    }
}
