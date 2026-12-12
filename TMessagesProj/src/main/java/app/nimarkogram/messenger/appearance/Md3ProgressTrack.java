package app.nimarkogram.messenger.appearance;

import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

public final class Md3ProgressTrack {
    private static final double TAU = 2 * Math.PI;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public void drawLine(Canvas canvas, float start, float end, float center, float position,
                         float buffered, float amplitude, float phase, int active, int track, int buffer) {
        if (end <= start) {
            return;
        }
        final float gap = dpf2(8);
        final float stop = end - dpf2(2);
        final float rest = position + gap;
        final float bufferedEnd = Math.min(stop, start + buffered * (end - start));
        setStroke();
        if (rest < end) {
            paint.setColor(track);
            canvas.drawLine(rest, center, end, center, paint);
        }
        if (rest < bufferedEnd) {
            paint.setColor(buffer);
            canvas.drawLine(rest, center, bufferedEnd, center, paint);
        }

        paint.setColor(active);
        final float played = position - gap;
        if (played > start) {
            final float length = played - start;
            path.rewind();
            path.moveTo(start, center);
            for (float x = dpf2(2); x < length; x += dpf2(2)) {
                path.lineTo(start + x, center + offset(x, length, amplitude, phase));
            }
            path.lineTo(played, center);
            canvas.drawPath(path, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(stop, center, dpf2(2), paint);
        canvas.drawRoundRect(position - dpf2(1.5f), center - dpf2(12),
                position + dpf2(1.5f), center + dpf2(12), dpf2(1.5f), dpf2(1.5f), paint);
    }

    public void drawRing(Canvas canvas, RectF bounds, float progress, float amplitude, float phase,
                         int active, int track, float handleScale, boolean showTrack) {
        final float radius = Math.min(bounds.width(), bounds.height()) / 2f;
        if (radius <= dpf2(8)) {
            return;
        }
        final float circumference = (float) (TAU * radius);
        final float position = Math.max(0f, Math.min(1f, progress)) * circumference;
        final float gap = dpf2(8);
        final float end = circumference - dpf2(4);
        setStroke();
        if (showTrack && position + gap < end) {
            paint.setColor(track);
            canvas.drawArc(bounds, -90 + 360 * (position + gap) / circumference,
                    360 * (end - position - gap) / circumference, false, paint);
        }

        paint.setColor(active);
        final float played = Math.min(end, position - gap);
        final float start = dpf2(2);
        if (played > start) {
            path.rewind();
            addRingPoint(bounds, radius, start, true);
            for (float x = start + dpf2(2); x < played; x += dpf2(2)) {
                addRingPoint(bounds, radius + offset(x - start, played - start, amplitude, phase), x, false);
            }
            addRingPoint(bounds, radius, played, false);
            canvas.drawPath(path, paint);
        }
        if (showTrack) {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(bounds.centerX(), bounds.centerY() - radius, dpf2(2), paint);
            canvas.save();
            canvas.rotate(360 * progress, bounds.centerX(), bounds.centerY());
            final float y = bounds.centerY() - radius;
            final float halfHeight = dpf2(5) + dpf2(5) * handleScale;
            canvas.drawRoundRect(bounds.centerX() - dpf2(1.5f), y - halfHeight,
                    bounds.centerX() + dpf2(1.5f), y + halfHeight, dpf2(1.5f), dpf2(1.5f), paint);
            canvas.restore();
        }
    }

    private void setStroke() {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dpf2(4));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    private static float offset(float x, float length, float amplitude, float phase) {
        final float fade = dpf2(8);
        final float envelope = Math.min(1f, x / fade) * Math.min(1f, (length - x) / fade);
        return amplitude * envelope * (float) Math.sin(TAU * x / dpf2(24) - phase);
    }

    private void addRingPoint(RectF bounds, float distance, float x, boolean first) {
        final double angle = x / (Math.min(bounds.width(), bounds.height()) / 2f);
        final float px = bounds.centerX() + distance * (float) Math.sin(angle);
        final float py = bounds.centerY() - distance * (float) Math.cos(angle);
        if (first) {
            path.moveTo(px, py);
        } else {
            path.lineTo(px, py);
        }
    }
}
