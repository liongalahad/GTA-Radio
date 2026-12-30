package app.frequencymobile.radio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

final class RadioFaceplate {
    private static final String LCD_FONT = "font/DotGothic16-Regular.ttf";

    private record Palette(int[] rim, int[] metal, int[] display, int[] key,
            int displayText, int detailText, int keyText, int accent, int grainOpacity) {}

    private static final Palette CLASSIC = new Palette(
            new int[]{0xffe5b981, 0xff76614d, 0xff211c19, 0xff86654c},
            new int[]{0xff68605a, 0xff403a35, 0xff282522},
            new int[]{0xff89a458, 0xffbfce80, 0xff8da45b},
            new int[]{0xff494037, 0xff28241f, 0xff151311, 0xff2a2520},
            0xff132014, 0xff263821, 0xffffdfac, 0xffffd38f, 108);
    private static final Palette MODERN = new Palette(
            new int[]{0xffafbac5, 0xff50565f, 0xff191c21, 0xff737b86},
            new int[]{0xff4b4e53, 0xff2c2f34, 0xff202227},
            new int[]{0xff1b222a, 0xff101419, 0xff090b0e},
            new int[]{0xff363b43, 0xff23282f, 0xff171a20, 0xff1c2026},
            0xfff2f8ff, 0xffbbcedc, 0xffe6f1fb, 0xffbdeaff, 44);
    private static final Palette SYNTHPOP = new Palette(
            new int[]{0xffff809e, 0xffe32579, 0xff79084e, 0xffbc2666},
            new int[]{0xff4f143c, 0xff351027, 0xff250d24},
            new int[]{0xff2b1029, 0xff1e0a22, 0xff150817},
            new int[]{0xffffecbf, 0xfffbd396, 0xffe7a474, 0xfff4c88f},
            0xffffdda0, 0xfff4bf91, 0xff331329, 0xffff6aa4, 28);

    private static Bitmap grain;
    private static Typeface lcdTypeface;

    final NowPlayingSkin skin;
    final Typeface typeface;
    private final Palette colors;
    private final float density;

    RadioFaceplate(Context context, NowPlayingSkin skin) {
        this.skin = skin;
        density = context.getResources().getDisplayMetrics().density;
        if (grain == null) {
            grain = BitmapFactory.decodeResource(context.getResources(), R.drawable.radio_brushed_metal);
        }
        colors = switch (skin) {
            case RETRO -> CLASSIC;
            case MODERN -> MODERN;
            case SYNTHPOP -> SYNTHPOP;
            case CAROUSEL, WHEEL -> throw new IllegalArgumentException("Station pickers have no faceplate");
        };
        if (skin == NowPlayingSkin.MODERN) {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        } else {
            if (lcdTypeface == null) lcdTypeface = Typeface.createFromAsset(context.getAssets(), LCD_FONT);
            typeface = lcdTypeface;
        }
    }

    int displayText() { return colors.displayText; }
    int detailText() { return colors.detailText; }
    int keyText() { return colors.keyText; }
    int accent() { return colors.accent; }
    Drawable fascia() { return new Surface(Part.FASCIA); }
    Drawable lcd() { return new Surface(Part.DISPLAY); }
    Drawable transport() { return new Surface(Part.CONTROL_WELL); }
    Drawable key() { return new Surface(Part.KEY); }

    Shader brushedMetal(float left, float top, float width, float height) {
        BitmapShader shader = new BitmapShader(grain, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix matrix = new Matrix();
        matrix.setScale(width / grain.getWidth(), height / grain.getHeight());
        matrix.postTranslate(left, top);
        shader.setLocalMatrix(matrix);
        return shader;
    }

    private enum Part { FASCIA, DISPLAY, CONTROL_WELL, KEY }

    private final class Surface extends Drawable {
        private final Part part;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF frame = new RectF();
        private Shader edge, fill, detail;
        private int opacity = 255;

        Surface(Part part) {
            this.part = part;
        }

        @Override protected void onBoundsChange(Rect bounds) {
            frame.set(bounds);
            if (bounds.isEmpty()) return;
            switch (part) {
                case FASCIA -> {
                    edge = shade(colors.rim);
                    fill = shade(colors.metal);
                    detail = brushedMetal(frame.left, frame.top, frame.width(), frame.height());
                }
                case DISPLAY -> {
                    edge = shade(skin == NowPlayingSkin.SYNTHPOP
                            ? new int[]{0xffb64277, 0xff321725, 0xffb64277}
                            : new int[]{0xff0f1215, 0xff0c0e11, 0xff737274});
                    fill = shade(colors.display);
                }
                case CONTROL_WELL -> {
                    edge = shade(new int[]{0xff131017, 0xff151219, 0xff69616d});
                    fill = shade(skin == NowPlayingSkin.SYNTHPOP ? new int[]{0xff231221, 0xff331831}
                            : new int[]{0xff121216, 0xff242425});
                    detail = brushedMetal(frame.left, frame.top, frame.width(), frame.height());
                }
                case KEY -> {
                    edge = shade(skin == NowPlayingSkin.SYNTHPOP
                            ? new int[]{0xff6f1f47, 0xffbc3876, 0xff291324}
                            : new int[]{0xff101014, 0xff101014, 0xff645e5e});
                    fill = shade(colors.key);
                }
            }
        }

        private Shader shade(int[] stops) {
            return new LinearGradient(0, frame.top, 0, frame.bottom, stops, null, Shader.TileMode.CLAMP);
        }

        @Override public void draw(Canvas canvas) {
            if (frame.isEmpty()) return;
            float radius = part == Part.FASCIA ? 17 : part == Part.KEY ? 8 : 11;
            float depth = part == Part.DISPLAY ? 3 : part == Part.FASCIA ? 1.6f : 1.1f;
            rounded(canvas, 0, 0, radius, edge, opacity);
            rounded(canvas, depth, depth + (part == Part.KEY ? 1.4f : .5f), radius - depth, fill, opacity);
            if (detail != null) {
                int grainOpacity = part == Part.FASCIA ? colors.grainOpacity : 19;
                rounded(canvas, depth, depth + .5f, radius - depth, detail, opacity * grainOpacity / 255);
            }
            if (part == Part.KEY || part == Part.FASCIA) {
                paint.setColor(part == Part.KEY ? 0x55ffffff : colors.accent);
                paint.setAlpha(opacity * (part == Part.KEY ? 45 : 92) / 255);
                paint.setStrokeWidth(Math.max(1, density * .6f));
                float y = frame.top + density * (depth + 1);
                float padding = radius * density;
                canvas.drawLine(frame.left + padding, y, frame.right - padding, y, paint);
            }
        }

        private void rounded(Canvas canvas, float inset, float bottom, float radius,
                Shader shader, int alpha) {
            paint.setShader(shader);
            paint.setColor(0xff000000);
            paint.setAlpha(alpha);
            float x = inset * density;
            float r = radius * density;
            canvas.drawRoundRect(frame.left + x, frame.top + x, frame.right - x,
                    frame.bottom - bottom * density, r, r, paint);
            paint.setShader(null);
        }

        @Override public void setColorFilter(ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }

        @Override public void setAlpha(int alpha) {
            opacity = alpha;
            invalidateSelf();
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
