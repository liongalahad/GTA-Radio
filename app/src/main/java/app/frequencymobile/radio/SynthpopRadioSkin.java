package app.frequencymobile.radio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;

final class SynthpopRadioSkin {
    static final int SKY = 0xff1a0636;
    static final int LCD_TEXT = 0xffffdda0;
    static final int KEY_ACTIVE = 0xffad064c;
    static final int PINK = 0xffff1789;

    private final Context context;

    SynthpopRadioSkin(Context context) {
        this.context = context;
    }

    View backdrop() {
        Bitmap image = ((BitmapDrawable) context.getDrawable(R.drawable.radio_synthpop_sunset)).getBitmap();
        View backdrop = new View(context) {
            // Extend the edge colours to fill tall or wide screens without stretching the sunset.
            private final BitmapShader shader = new BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

            @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
                float scale = Math.min((float) width / image.getWidth(), (float) height / image.getHeight());
                Matrix transform = new Matrix();
                transform.setScale(scale, scale);
                transform.postTranslate((width - scale * image.getWidth()) / 2,
                        (height - scale * image.getHeight()) / 2);
                shader.setLocalMatrix(transform);
                paint.setShader(shader);
            }

            @Override protected void onDraw(Canvas canvas) {
                canvas.drawPaint(paint);
            }
        };
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return backdrop;
    }

    Drawable logoWell() {
        return new StationBadge();
    }

    private static final class StationBadge extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float cx = bounds.exactCenterX(), cy = bounds.exactCenterY();
            float radius = Math.min(bounds.width(), bounds.height()) / 2f;
            paint.setColor(0xff230719);
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setColor(LCD_TEXT);
            canvas.drawCircle(cx, cy, radius * .94f, paint);
            paint.setColor(0xff4e0f41);
            canvas.drawCircle(cx, cy, radius * .84f, paint);
            paint.setColor(PINK);
            canvas.drawCircle(cx, cy, radius * .78f, paint);
            paint.setColor(0xff380821);
            for (int i = 0; i < 24; i++) {
                double angle = 2 * Math.PI * i / 24;
                float x = cx + (float) Math.cos(angle) * radius * .71f;
                float y = cy + (float) Math.sin(angle) * radius * .71f;
                canvas.drawCircle(x, y, radius * .037f, paint);
            }
            paint.setColor(0xff1a0d26);
            canvas.drawCircle(cx, cy, radius * .63f, paint);
        }

        @Override public void getOutline(Outline outline) { outline.setOval(getBounds()); }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
