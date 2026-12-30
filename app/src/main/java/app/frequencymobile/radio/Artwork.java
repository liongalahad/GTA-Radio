package app.frequencymobile.radio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import java.io.IOException;
import java.io.InputStream;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Artwork {
    private static final LruCache<String, Bitmap> LOGOS = new LruCache<>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
    };
    private static final LruCache<String, Bitmap> COVERS = new LruCache<>(16);
    private static final ExecutorService COVER_DECODER = Executors.newSingleThreadExecutor();

    private Artwork() {}

    static Bitmap bitmap(Context context, String path) {
        try (InputStream input = context.getAssets().open(path)) {
            return BitmapFactory.decodeStream(input);
        } catch (IOException error) {
            return null;
        }
    }

    static Bitmap logo(Context context, String path) {
        Bitmap image = LOGOS.get(path);
        if (image == null) {
            image = bitmap(context, path);
            if (image != null) LOGOS.put(path, image);
        }
        return image;
    }

    static ImageView image(Context context, String path) {
        ImageView view = new ImageView(context);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setImageBitmap(logo(context, path));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private static String coverScene(Catalog.Game game) {
        return switch (game.id) {
            case "gta1" -> "05";
            case "london" -> "03";
            case "gta2" -> "02";
            case "gta3" -> "06";
            case "vc" -> "23";
            case "sa" -> "07";
            case "lcs" -> "06";
            case "vcs" -> "01";
            case "iv" -> "04";
            case "ctw" -> "02";
            case "v" -> "02";
            case "vi" -> "12";
            default -> game.artwork.isEmpty() ? "logo" : game.artwork.get(0);
        };
    }

    static ImageView frostedCover(Context context, Catalog.Game game) {
        String scene = coverScene(game);
        String path = game.art(scene + "-glow");
        ImageView view = new ImageView(context);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        Bitmap cached = COVERS.get(path);
        if (cached != null) {
            view.setImageBitmap(cached);
        } else {
            Context application = context.getApplicationContext();
            COVER_DECODER.execute(() -> {
                Bitmap frosted = coverBitmap(application, path);
                Bitmap image = frosted != null ? frosted : coverBitmap(application, game.art(scene));
                view.post(() -> {
                    if (image != null) view.setImageBitmap(image);
                });
            });
        }
        return view;
    }

    private static Bitmap coverBitmap(Context context, String path) {
        Bitmap cached = COVERS.get(path);
        if (cached != null) return cached;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = context.getAssets().open(path)) {
            BitmapFactory.decodeStream(input, null, options);
        } catch (IOException ignored) {
            return null;
        }
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (options.outWidth / options.inSampleSize >= 960) options.inSampleSize *= 2;
        try (InputStream input = context.getAssets().open(path)) {
            Bitmap image = BitmapFactory.decodeStream(input, null, options);
            if (image != null) COVERS.put(path, image);
            return image;
        } catch (IOException ignored) {
            return null;
        }
    }

    static final class Slideshow extends View {
        private static final long SLIDE_MS = 18000;
        private static final long FADE_MS = 2300;
        private static final long TITLE_MS = 950;
        private static final ExecutorService DECODER = Executors.newSingleThreadExecutor();

        private record Slide(Catalog.Game game, Bitmap image, Bitmap blur, int direction) {}

        private Catalog.Game game;
        private final boolean picker;
        private final boolean moving;
        private final Bitmap logo;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF bounds = new RectF();
        private View glass;
        private int index;
        private volatile int request;
        private Slide current;
        private Slide previous;
        private long shownAt;
        private long previousShownAt;
        private long revealAt;
        private boolean loading;
        private long fadeDuration;

        Slideshow(Context context, Catalog.Game game, boolean showGameTitle, BackgroundMode mode) {
            this(context, game, showGameTitle, false, mode);
        }

        static Slideshow forPicker(Context context, Catalog.Game game, BackgroundMode mode) {
            // The carousel and wheel already draw the game title in their foreground.
            return new Slideshow(context, game, false, true, mode);
        }

        private Slideshow(Context context, Catalog.Game game, boolean showGameTitle, boolean picker, BackgroundMode mode) {
            super(context);
            this.game = game;
            this.picker = picker;
            moving = mode == BackgroundMode.MOVING;
            this.logo = showGameTitle ? Artwork.logo(context, game.art("logo")) : null;
            index = picker || !moving ? coverIndex(game) : new Random().nextInt(game.artwork.size());
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        private static int coverIndex(Catalog.Game game) {
            return Math.max(0, game.artwork.indexOf(coverScene(game)));
        }

        // Keep drawing the last decoded scene while the new game's artwork loads.
        void switchGame(Catalog.Game next) {
            if (game == next) return;
            game = next;
            index = coverIndex(game);
            if (isAttachedToWindow()) requestSlide();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (current == null || current.game() != game) requestSlide();
        }

        @Override protected void onDetachedFromWindow() {
            request++;
            loading = false;
            previous = null;
            super.onDetachedFromWindow();
        }

        private void requestSlide() {
            int serial = ++request;
            loading = true;
            Catalog.Game target = game;
            String entry = target.artwork.get(index);
            boolean needBlur = glass != null;
            int direction = current == null ? 1 : -current.direction();
            Context context = getContext().getApplicationContext();
            DECODER.execute(() -> {
                if (serial != request) return;
                Bitmap image = bitmap(context, target.art(entry));
                Bitmap blur = needBlur ? bitmap(context, target.art(entry + "-glow")) : null;
                if (serial != request) return;
                if (image != null) image.prepareToDraw();
                if (blur != null) blur.prepareToDraw();
                post(() -> {
                    if (serial != request || !isAttachedToWindow()) return;
                    loading = false;
                    long now = SystemClock.uptimeMillis();
                    if (current == null) revealAt = picker ? now : now + TITLE_MS;
                    // Use the tuning fade between games and the longer radio fade within a game.
                    fadeDuration = current == null ? (picker ? 0 : 650)
                            : current.game() == target ? FADE_MS : TuningSound.SHUFFLE_MS;
                    previous = current;
                    previousShownAt = shownAt;
                    current = new Slide(target, image, blur, direction);
                    shownAt = Math.max(now, revealAt);
                    invalidate();
                });
            });
        }

        private long frameTime(Canvas canvas) {
            // Both the background and the frosted panel use the same display frame.
            return canvas.isHardwareAccelerated() ? getDrawingTime() : SystemClock.uptimeMillis();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            long now = frameTime(canvas);
            boolean motion = ValueAnimator.areAnimatorsEnabled();
            if (current == null || (motion && now < revealAt)) {
                drawTitle(canvas);
                if (glass != null) glass.invalidate();
                if (current != null) postInvalidateDelayed(revealAt - now);
                return;
            }
            long age = now - shownAt;
            if (motion && moving && age >= SLIDE_MS && !loading && game.artwork.size() > 1) {
                index = (index + 1) % game.artwork.size();
                requestSlide();
            }
            drawScene(canvas, now, motion, false);
            if (!motion || age >= fadeDuration) previous = null;
            if (glass != null) glass.invalidate();

            if (motion && (age < fadeDuration || (moving && (age < SLIDE_MS + FADE_MS || loading)))
                    && isShown() && getWindowVisibility() == VISIBLE) {
                postInvalidateOnAnimation();
            }
        }

        View glassBackdrop() {
            glass = new View(getContext()) {
                private final int[] sceneOrigin = new int[2];
                private final int[] glassOrigin = new int[2];

                @Override protected void onDraw(Canvas canvas) {
                    boolean motion = ValueAnimator.areAnimatorsEnabled();
                    long now = frameTime(canvas);
                    if (current == null || (motion && now < revealAt)) return;
                    Slideshow.this.getLocationInWindow(sceneOrigin);
                    getLocationInWindow(glassOrigin);
                    int save = canvas.save();
                    canvas.translate(sceneOrigin[0] - glassOrigin[0], sceneOrigin[1] - glassOrigin[1]);
                    drawScene(canvas, now, motion, true);
                    canvas.restoreToCount(save);
                }
            };
            glass.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            return glass;
        }

        private void drawScene(Canvas canvas, long now, boolean motion, boolean frosted) {
            long age = now - shownAt;
            float fade = motion && fadeDuration > 0 ? ease(progress(age, fadeDuration)) : 1;
            if (fade < 1) {
                if (previous != null) drawSlide(canvas, previous, now - previousShownAt, 255, moving && motion, frosted);
                else if (!frosted) drawTitle(canvas);
            }
            drawSlide(canvas, current, age, Math.round(fade * 255), moving && motion, frosted);
        }

        @Override public void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == VISIBLE) invalidate();
        }

        private void drawTitle(Canvas canvas) {
            if (logo == null) return;
            float w = getWidth(), h = getHeight();
            float scale = Math.min(w * .53f / logo.getWidth(), h * .55f / logo.getHeight());
            drawImage(canvas, logo, logo.getWidth() * scale, logo.getHeight() * scale, w / 2, h / 2, 255);
        }

        private void drawSlide(Canvas canvas, Slide slide, long age, int alpha, boolean motion,
                               boolean frosted) {
            Bitmap image = slide.image();
            if (image == null) {
                if (!frosted && alpha == 255) drawTitle(canvas);
                return;
            }
            float w = getWidth(), h = getHeight();
            float base = Math.max(w / image.getWidth(), h / image.getHeight());
            float time = motion ? progress(age, SLIDE_MS + FADE_MS) : 0;
            float phase = motion ? slide.direction() * (2 * ease(time) - 1) : 0;
            // Pan along the cropped axis while staying within the image at every position.
            float x = w / 2 + phase * Math.min(w * .95f, Math.max(0, image.getWidth() * base - w) * .40f);
            float y = h / 2 + phase * Math.min(h * .95f, Math.max(0, image.getHeight() * base - h) * .40f);
            float scale = base * (1 + .045f * time);
            Bitmap layer = frosted && slide.blur() != null ? slide.blur() : image;
            drawImage(canvas, layer, image.getWidth() * scale, image.getHeight() * scale, x, y, alpha);
        }

        private void drawImage(Canvas canvas, Bitmap image, float width, float height, float x, float y, int alpha) {
            float halfWidth = width / 2, halfHeight = height / 2;
            bounds.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight);
            paint.setAlpha(alpha);
            canvas.drawBitmap(image, null, bounds, paint);
        }

        private static float progress(long age, long duration) {
            return Math.max(0f, Math.min(1f, (float) age / duration));
        }

        private static float ease(float progress) {
            return progress * progress * (3 - 2 * progress);
        }
    }

    static final class TuningGrain extends View {
        private static final int WIDTH = 96;
        private static final int HEIGHT = 40;
        private final Bitmap grain = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        private final int[] pixels = new int[WIDTH * HEIGHT];
        private final RectF bounds = new RectF();
        private final Paint paint = new Paint();
        private final Random random = new Random();
        private long started;
        private int duration;

        TuningGrain(Context context) {
            super(context);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void flash(int durationMillis) {
            if (!ValueAnimator.areAnimatorsEnabled()) return;
            duration = durationMillis;
            started = SystemClock.uptimeMillis();
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            long elapsed = SystemClock.uptimeMillis() - started;
            if (started == 0 || elapsed >= duration) return;
            for (int i = 0; i < pixels.length; i++) {
                int gray = random.nextInt(256);
                pixels[i] = Color.rgb(gray, gray, gray);
            }
            grain.setPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT);
            paint.setAlpha(55 - (int) (55 * elapsed / duration));
            bounds.set(0, 0, getWidth(), getHeight());
            canvas.drawBitmap(grain, null, bounds, paint);
            postInvalidateDelayed(46);
        }
    }
}
