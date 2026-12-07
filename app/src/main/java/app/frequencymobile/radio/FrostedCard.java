package app.frequencymobile.radio;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import java.util.Random;

final class FrostedCard extends Drawable {
    private static final int HUE_BANDS = 12;
    private static final int CHARCOAL = 0xff17151a;
    private static final LruCache<String, Tints> TINTS = new LruCache<>(224);
    private static final Bitmap GRAIN = makeGrain();

    private record Tints(int first, int second) {}

    private final Paint paint = new Paint();
    private final BitmapShader grain = new BitmapShader(GRAIN, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
    private final Tints tints;
    private final boolean hasArtwork;
    private LinearGradient surface;
    private RadialGradient firstGlow;
    private RadialGradient secondGlow;
    private int alpha = 255;

    private FrostedCard(Tints tints, boolean hasArtwork) {
        this.tints = tints;
        this.hasArtwork = hasArtwork;
    }

    static FrostedCard game(int tint) {
        return new FrostedCard(new Tints(tint, tint), true);
    }

    static FrostedCard station(String id, Bitmap logo, int gameTint) {
        Tints tints = TINTS.get(id);
        if (tints == null) {
            tints = readTints(logo, gameTint);
            TINTS.put(id, tints);
        }
        return new FrostedCard(tints, false);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        float width = bounds.width();
        float height = bounds.height();
        if (width <= 0 || height <= 0) return;
        if (hasArtwork) {
            int tintedShadow = blend(0xff171320, tints.first, .21f);
            surface = new LinearGradient(0, 0, 0, height,
                    new int[]{transparent(tintedShadow, 92), 0x7515101a, 0xd6131016},
                    new float[]{0, .48f, 1}, Shader.TileMode.CLAMP);
        } else {
            int highlight = blend(0xff302a30, tints.first, .17f);
            surface = new LinearGradient(0, 0, 0, height, highlight, CHARCOAL, Shader.TileMode.CLAMP);
            float radius = Math.max(width, height);
            firstGlow = glow(width * .10f, height * .09f, radius * .72f, tints.first, 122);
            secondGlow = glow(width * .91f, height * .88f, radius * .63f, tints.second, 99);
        }
    }

    @Override public void draw(Canvas canvas) {
        if (surface == null || getBounds().isEmpty()) return;
        int save = canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        paint.setAlpha(alpha);
        drawLayer(canvas, surface);
        if (!hasArtwork) {
            drawLayer(canvas, firstGlow);
            drawLayer(canvas, secondGlow);
        }
        drawLayer(canvas, grain);
        canvas.restoreToCount(save);
    }

    private void drawLayer(Canvas canvas, Shader shader) {
        paint.setShader(shader);
        canvas.drawRect(0, 0, getBounds().width(), getBounds().height(), paint);
    }

    @Override public void setAlpha(int value) {
        alpha = value;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    private static RadialGradient glow(float x, float y, float radius, int color, int opacity) {
        return new RadialGradient(x, y, radius,
                new int[]{transparent(color, opacity), transparent(color, 25), transparent(color, 0)},
                new float[]{0, .50f, 1}, Shader.TileMode.CLAMP);
    }

    private static int transparent(int color, int alpha) {
        return (color & 0x00ffffff) | (alpha << 24);
    }

    private static int blend(int base, int tint, float amount) {
        float keep = 1 - amount;
        return Color.rgb(Math.round(Color.red(base) * keep + Color.red(tint) * amount),
                Math.round(Color.green(base) * keep + Color.green(tint) * amount),
                Math.round(Color.blue(base) * keep + Color.blue(tint) * amount));
    }

    private static Tints readTints(Bitmap logo, int fallback) {
        if (logo == null) return new Tints(fallback, fallback);
        float[] weights = new float[HUE_BANDS];
        float[] hsv = new float[3];
        int stepX = Math.max(1, logo.getWidth() / 32);
        int stepY = Math.max(1, logo.getHeight() / 32);
        for (int y = stepY / 2; y < logo.getHeight(); y += stepY) {
            for (int x = stepX / 2; x < logo.getWidth(); x += stepX) {
                int pixel = logo.getPixel(x, y);
                if (Color.alpha(pixel) < 140) continue;
                Color.colorToHSV(pixel, hsv);
                if (hsv[1] < .28f || hsv[2] < .32f) continue;
                int band = Math.round(hsv[0] / 30) % HUE_BANDS;
                weights[band] += hsv[1] * hsv[2];
            }
        }
        int primary = 0;
        for (int i = 1; i < HUE_BANDS; i++) {
            if (weights[i] > weights[primary]) primary = i;
        }
        if (weights[primary] == 0) return new Tints(fallback, fallback);
        int secondary = primary;
        float nextWeight = weights[primary] * .18f;
        for (int i = 0; i < HUE_BANDS; i++) {
            int distance = Math.abs(primary - i);
            if (distance < 2 || distance == HUE_BANDS - 1 || weights[i] < nextWeight) continue;
            secondary = i;
            nextWeight = weights[i];
        }
        int first = Color.HSVToColor(new float[]{primary * 30, .54f, .72f});
        int second = secondary == primary ? blend(first, fallback, .42f)
                : Color.HSVToColor(new float[]{secondary * 30, .48f, .66f});
        return new Tints(first, second);
    }

    private static Bitmap makeGrain() {
        int size = 64;
        int[] pixels = new int[size * size];
        Random noise = new Random(793);
        for (int i = 0; i < pixels.length; i++) {
            int value = noise.nextBoolean() ? 255 : 0;
            pixels[i] = Color.argb(1 + noise.nextInt(13), value, value, value);
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }
}
