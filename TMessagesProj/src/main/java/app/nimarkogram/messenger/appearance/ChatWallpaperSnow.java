package app.nimarkogram.messenger.appearance;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.Utilities;

import java.util.ArrayList;

import app.nimarkogram.messenger.NimarkoConfig;

/** Particles drawn over the wallpaper, before the chat renders its children. */
public final class ChatWallpaperSnow {
    // AyuGram4A's full-screen snowfall uses round points with two stroke widths.
    // https://github.com/AyuGram/AyuGram4A/blob/rewrite/TMessagesProj/src/main/java/org/telegram/ui/Components/SnowflakesEffect.java
    private static final int MAX_FLAKES = 300;
    private static final float FRAME_DURATION = 1000f / 60f;
    private static final int FRAME_DELAY = 16;

    private static final class Flake {
        float x;
        float y;
        float vx;
        float vy;
        float age;
        float lifetime;
        boolean thin;
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<Flake> flakes = new ArrayList<>();
    private final ArrayList<Flake> spareFlakes = new ArrayList<>();
    private long lastFrame;
    private float spawnFrames;

    public ChatWallpaperSnow() {
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStyle(Paint.Style.STROKE);
    }

    private void spawnFlake(View view) {
        final float top = Math.min(AndroidUtilities.statusBarHeight, view.getHeight());
        final float bottom = Math.max(top, view.getHeight() - AndroidUtilities.dp(20));
        final Flake flake = spareFlakes.isEmpty()
                ? new Flake() : spareFlakes.remove(spareFlakes.size() - 1);
        flake.x = Utilities.random.nextFloat() * view.getWidth();
        flake.y = top + Utilities.random.nextFloat() * (bottom - top);
        final double angle = Math.toRadians(70 + Utilities.random.nextInt(40));
        final float speed = (20 + Utilities.random.nextFloat() * 4) / 500f;
        flake.vx = (float) Math.cos(angle) * speed;
        flake.vy = (float) Math.sin(angle) * speed;
        flake.age = 0;
        flake.lifetime = 3000 + Utilities.random.nextInt(2000);
        flake.thin = Utilities.random.nextBoolean();
        flakes.add(flake);
    }

    public void draw(View view, Canvas canvas) {
        if (!NimarkoConfig.drawSnowEverywhere || !view.isShown() || view.getWidth() <= 0 || view.getHeight() <= 0) {
            lastFrame = 0;
            return;
        }
        if (!LiteMode.isEnabled(LiteMode.FLAG_CHAT_BACKGROUND)) {
            lastFrame = 0;
            return;
        }
        final long now = SystemClock.uptimeMillis();
        final float delta = lastFrame == 0 ? FRAME_DURATION : Math.min(32, now - lastFrame);
        lastFrame = now;
        paint.setColor(0xffe6e6e6);
        for (int i = flakes.size() - 1; i >= 0; i--) {
            final Flake flake = flakes.get(i);
            flake.age += delta;
            if (flake.age >= flake.lifetime) {
                flakes.remove(i);
                spareFlakes.add(flake);
                continue;
            }
            flake.x += flake.vx * delta;
            flake.y += flake.vy * delta;
            final float alpha = flake.age < 200f
                    ? AndroidUtilities.accelerateInterpolator.getInterpolation(flake.age / 200f)
                    : AndroidUtilities.decelerateInterpolator.getInterpolation(Math.min(1f, (flake.lifetime - flake.age) / 2000f));
            paint.setStrokeWidth(AndroidUtilities.dp(flake.thin ? 1f : 2.5f));
            paint.setAlpha(Math.round(255 * alpha));
            canvas.drawPoint(flake.x, flake.y, paint);
        }

        spawnFrames += delta / FRAME_DURATION;
        while (spawnFrames >= 1f) {
            spawnFrames -= 1f;
            for (int i = 0; i < 10 && flakes.size() < MAX_FLAKES; i++) {
                if (Utilities.random.nextFloat() > 0.7f) {
                    spawnFlake(view);
                }
            }
        }
        view.postInvalidateDelayed(FRAME_DELAY);
    }
}
