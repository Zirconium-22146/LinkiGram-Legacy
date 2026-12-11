package app.exteraless.player;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

public class WavySeekBar extends View {

    public interface Delegate {
        void onSeekStart();

        void onSeekMove(float progress);

        void onSeekEnd(float progress, boolean commit);
    }

    private static final float TAU = (float) (Math.PI * 2);

    private int activeColor;
    private int inactiveColor;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final app.nimarkogram.messenger.appearance.Md3ProgressTrack md3Track =
            new app.nimarkogram.messenger.appearance.Md3ProgressTrack();
    private final RectF rect = new RectF();
    private Delegate delegate;
    private float progress;
    private float dragProgress;
    private boolean dragging;
    private boolean playing;
    private float amplitude;
    private float phase;
    private long lastFrame;
    private boolean frozen;
    private float buffered;
    private float bufferedTarget;
    private final SpringAnimation bufferSpring = new SpringAnimation(new FloatValueHolder())
            .setSpring(new SpringForce(0f).setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY).setStiffness(350f));
    private float maxAmplitude = dp(4);

    public WavySeekBar(Context context) {
        super(context);
        bufferSpring.setMinimumVisibleChange(0.001f);
        bufferSpring.addUpdateListener((animation, value, velocity) -> {
            buffered = value;
            invalidate();
        });
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    public void setDelegate(Delegate delegate) {
        this.delegate = delegate;
    }

    public void setColors(int active, int inactive) {
        activeColor = active;
        inactiveColor = inactive;
        fillPaint.setColor(active);
        invalidate();
    }

    public void setFrozen(boolean value) {
        if (frozen == value) return;
        frozen = value;
        lastFrame = 0;
        if (!value) invalidate();
    }

    public void setMaxAmplitude(float px) {
        maxAmplitude = px;
        invalidate();
    }

    public void setProgress(float value) {
        if (!dragging && progress != value) {
            progress = value;
            invalidate();
        }
    }

    public void setBufferedProgress(float value) {
        float next = Float.isFinite(value) ? Math.max(0f, Math.min(1f, value)) : 0f;
        if (bufferedTarget == next) {
            return;
        }
        bufferedTarget = next;
        if (next < buffered || !isAttachedToWindow()
                || (android.os.Build.VERSION.SDK_INT >= 26 && !android.animation.ValueAnimator.areAnimatorsEnabled())) {
            bufferSpring.cancel();
            buffered = next;
            invalidate();
        } else {
            if (!bufferSpring.isRunning()) {
                bufferSpring.setStartValue(buffered);
            }
            bufferSpring.animateToFinalPosition(next);
        }
    }

    public void resetBufferedProgress() {
        bufferSpring.cancel();
        buffered = bufferedTarget = 0f;
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        bufferSpring.cancel();
        buffered = bufferedTarget;
    }

    public float getProgress() {
        return dragging ? dragProgress : progress;
    }

    public void setPlaying(boolean value) {
        if (playing != value) {
            playing = value;
            lastFrame = 0;
            invalidate();
        }
    }

    public boolean isDragging() {
        return dragging;
    }

    private float left() {
        return dp(3);
    }

    private float right() {
        return getWidth() - dp(3);
    }

    private float progressAt(float x) {
        float w = right() - left();
        if (w <= 0) {
            return 0;
        }
        return Math.max(0f, Math.min(1f, (x - left()) / w));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                dragProgress = progressAt(event.getX());
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if (delegate != null) {
                    delegate.onSeekStart();
                    delegate.onSeekMove(dragProgress);
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) {
                    dragProgress = progressAt(event.getX());
                    if (delegate != null) {
                        delegate.onSeekMove(dragProgress);
                    }
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    dragging = false;
                    progress = dragProgress;
                    if (delegate != null) {
                        delegate.onSeekEnd(progress, true);
                    }
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    dragging = false;
                    if (delegate != null) {
                        delegate.onSeekEnd(progress, false);
                    }
                    invalidate();
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final boolean you = app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled();
        if (!you && app.nimarkogram.messenger.appearance.ColorOs17Theme.isEnabled()) {
            float cy = getHeight() / 2f;
            float start = left(), end = right();
            float value = Math.max(0, Math.min(1, dragging ? dragProgress : progress));
            float x = start + value * (end - start);
            int oldColor = fillPaint.getColor();
            fillPaint.setColor(app.nimarkogram.messenger.appearance.ColorOs17Theme.controlTrackColor());
            rect.set(start, cy - dp(6), end, cy + dp(6));
            canvas.drawRoundRect(rect, dp(6), dp(6), fillPaint);
            fillPaint.setColor(app.nimarkogram.messenger.appearance.ColorOs17Theme.accentColor());
            rect.right = x;
            canvas.drawRoundRect(rect, dp(6), dp(6), fillPaint);
            fillPaint.setColor(0xFFFFFFFF);
            canvas.drawCircle(x, cy, dp(dragging ? 11 : 10), fillPaint);
            fillPaint.setColor(oldColor);
            lastFrame = 0;
            return;
        }
        final boolean motion = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled();
        final long now = SystemClock.elapsedRealtime();
        final float dt = frozen ? 0f : lastFrame == 0L ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = frozen ? 0L : now;
        final float target = motion && (playing || dragging) ? Math.min(maxAmplitude, dpf2(3)) : 0f;
        amplitude = motion ? amplitude + (target - amplitude) * (1f - (float) Math.exp(-dt * 9f)) : 0f;
        if (Math.abs(amplitude - target) < dpf2(0.05f)) {
            amplitude = target;
        }
        if (amplitude > 0f) {
            phase = (phase + 4.5f * dt) % TAU;
        }

        final float start = left(), end = right();
        final float position = start + Math.max(0f, Math.min(1f, getProgress())) * (end - start);
        final int primary = you
                ? app.nimarkogram.messenger.appearance.ClientTheme.color(app.nimarkogram.messenger.appearance.ClientTheme.PRIMARY)
                : activeColor;
        final int track = you
                ? app.nimarkogram.messenger.appearance.ClientTheme.color(app.nimarkogram.messenger.appearance.ClientTheme.TRACK)
                : inactiveColor;
        final int buffer = androidx.core.graphics.ColorUtils.blendARGB(track, primary, 0.48f);
        md3Track.drawLine(canvas, start, end, getHeight() / 2f, position, buffered, amplitude, phase, primary, track, buffer);
        if (!frozen && (amplitude > 0f || target != amplitude)) {
            postInvalidateOnAnimation();
        } else {
            lastFrame = 0L;
        }
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.SeekBar");
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0, 100, getProgress() * 100f));
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        float target;
        if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId() &&
                arguments != null && arguments.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)) {
            target = arguments.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) / 100f;
        } else if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            target = progress + (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? 0.05f : -0.05f);
        } else {
            return super.performAccessibilityAction(action, arguments);
        }
        if (delegate == null || !Float.isFinite(target)) return false;
        progress = Math.max(0f, Math.min(1f, target));
        delegate.onSeekEnd(progress, true);
        invalidate();
        return true;
    }
}
