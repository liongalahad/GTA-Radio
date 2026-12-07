package app.frequencymobile.radio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

final class TuningDial extends View {
    private static final float NOTCH = 30f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RadioFaceplate faceplate;
    private ValueAnimator turn;
    private float angle;
    private float target;
    private float radius;
    private Shader ring;
    private Shader face;
    private Shader knurl;
    private Shader metal;

    TuningDial(Context context, RadioFaceplate faceplate) {
        super(context);
        this.faceplate = faceplate;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private boolean isTurning() {
        return turn != null && turn.isRunning();
    }

    void turn(int direction, boolean scanning) {
        float destination = (isTurning() ? target : angle) + direction * NOTCH * (scanning ? 6 : 1);
        if (turn != null) turn.cancel();
        target = destination;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            angle = target % 360f;
            invalidate();
            return;
        }
        turn = ValueAnimator.ofFloat(angle, target);
        turn.setDuration(scanning ? TuningSound.SHUFFLE_MS : TuningSound.STEP_MS);
        turn.setInterpolator(new DecelerateInterpolator(scanning ? 1.65f : 1.3f));
        turn.addUpdateListener(value -> {
            angle = (float) value.getAnimatedValue();
            if (value.getAnimatedFraction() >= 1f) angle %= 360f;
            invalidate();
        });
        turn.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (turn != null) turn.cancel();
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        radius = Math.min(width, height) * .48f;
        if (radius <= 0) return;
        if (faceplate.skin == NowPlayingSkin.SYNTHPOP) {
            ring = new LinearGradient(0, -radius, 0, radius,
                    new int[]{0xffffce87, 0xffff4291, 0xff97115b, 0xffff1e91},
                    new float[]{0, .27f, .65f, 1}, Shader.TileMode.CLAMP);
            face = new SweepGradient(0, 0,
                    new int[]{0xff7f465a, 0xfff5ba79, 0xffffe4af, 0xff986065, 0xfff6b97f, 0xff7f465a},
                    new float[]{0f, .19f, .36f, .60f, .85f, 1f});
            return;
        }
        if (faceplate.skin == NowPlayingSkin.RETRO) {
            ring = new LinearGradient(-radius * .4f, -radius, radius * .6f, radius,
                    new int[]{0xffcec1b3, 0xff73695e, 0xff24211f, 0xff6c6258},
                    new float[]{0, .29f, .72f, 1}, Shader.TileMode.CLAMP);
            knurl = new LinearGradient(0, -radius, 0, radius,
                    new int[]{0xff636562, 0xff353735, 0xff141514, 0xff383936},
                    new float[]{0, .30f, .76f, 1}, Shader.TileMode.CLAMP);
            face = new RadialGradient(-radius * .30f, -radius * .44f, radius * 1.13f,
                    new int[]{0xff939590, 0xff535552, 0xff202221},
                    new float[]{0, .54f, 1}, Shader.TileMode.CLAMP);
            float diameter = radius * 1.30f;
            metal = faceplate.brushedMetal(-diameter / 2, -diameter / 2, diameter, diameter);
            return;
        }
        ring = new RadialGradient(-radius * .45f, -radius * .65f, radius * 1.7f,
                new int[]{0xff8593ab, 0xff3d475a, 0xff141b2a},
                new float[]{0, .55f, 1}, Shader.TileMode.CLAMP);
        face = new SweepGradient(0, 0,
                new int[]{0xff45494d, 0xff646b72, 0xff9da4a9, 0xff484d53, 0xff8d949a, 0xff45494d},
                new float[]{0, .22f, .39f, .62f, .86f, 1});
    }

    @Override protected void onDraw(Canvas canvas) {
        if (ring == null || radius <= 0) return;
        float rim = radius - 1f;
        int save = canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        if (faceplate.skin == NowPlayingSkin.SYNTHPOP) {
            drawSynthpop(canvas, rim);
            canvas.restoreToCount(save);
            return;
        }
        if (faceplate.skin == NowPlayingSkin.RETRO) {
            drawRetro(canvas, rim);
            canvas.restoreToCount(save);
            return;
        }
        paint.setColor(0xff0e1625);
        canvas.drawCircle(0, 1.5f, radius, paint);
        paint.setShader(ring);
        canvas.drawCircle(0, 0, rim, paint);
        paint.setShader(null);
        paint.setColor(0xff7d8aa1);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        canvas.drawCircle(0, 0, rim, paint);
        paint.setStyle(Paint.Style.FILL);

        int rotated = canvas.save();
        canvas.rotate(angle);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(radius * .07f);
        paint.setColor(faceplate.accent());
        canvas.drawLine(0, -rim * .73f, 0, -rim * .95f, paint);
        canvas.restoreToCount(rotated);

        paint.setColor(0xff111929);
        canvas.drawCircle(0, 0, rim * .74f, paint);
        paint.setShader(face);
        canvas.drawCircle(0, 0, rim * .69f, paint);
        paint.setShader(null);
        canvas.restoreToCount(save);
    }

    private void drawRetro(Canvas canvas, float rim) {
        paint.setColor(0xff0b0c0c);
        canvas.drawCircle(0, rim * .04f, radius, paint);
        circle(canvas, rim * .96f, ring, 255);
        paint.setColor(0xff0e0f10);
        canvas.drawCircle(0, 0, rim * .91f, paint);
        circle(canvas, rim * .875f, knurl, 255);

        int save = canvas.save();
        canvas.rotate(angle);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStrokeWidth(Math.max(.75f, rim * .020f));
        for (int groove = 0; groove < 56; groove++) {
            paint.setColor(0x970c0d0e);
            canvas.drawLine(0, -rim * .84f, 0, -rim * .68f, paint);
            paint.setColor(0x5db7b8b3);
            canvas.drawLine(rim * .027f, -rim * .84f, rim * .022f, -rim * .68f, paint);
            canvas.rotate(360f / 56);
        }
        paint.setColor(0x56212a16);
        canvas.drawRoundRect(-rim * .065f, -rim * .925f, rim * .065f, -rim * .70f,
                rim * .04f, rim * .04f, paint);
        paint.setColor(faceplate.accent());
        canvas.drawRoundRect(-rim * .035f, -rim * .905f, rim * .035f, -rim * .735f,
                rim * .02f, rim * .02f, paint);
        canvas.restoreToCount(save);

        circle(canvas, rim * .707f, ring, 255);
        paint.setColor(0xff111211);
        canvas.drawCircle(0, 0, rim * .674f, paint);
        circle(canvas, rim * .63f, face, 255);
        save = canvas.save();
        canvas.rotate(angle);
        circle(canvas, rim * .63f, metal, 128);
        canvas.restoreToCount(save);
    }

    private void drawSynthpop(Canvas canvas, float rim) {
        paint.setColor(0xff1c071e);
        canvas.drawCircle(0, rim * .06f, radius, paint);
        circle(canvas, rim, ring, 255);
        paint.setColor(0xff400b37);
        canvas.drawCircle(0, 0, rim * .86f, paint);
        paint.setColor(SynthpopRadioSkin.LCD_TEXT);
        canvas.drawCircle(0, 0, rim * .79f, paint);
        circle(canvas, rim * .73f, face, 255);

        int save = canvas.save();
        canvas.rotate(angle);
        paint.setColor(0xff620743);
        canvas.drawRoundRect(-rim * .078f, -rim * .86f, rim * .078f, -rim * .47f,
                rim * .071f, rim * .071f, paint);
        paint.setColor(SynthpopRadioSkin.PINK);
        canvas.drawRoundRect(-rim * .057f, -rim * .87f, rim * .057f, -rim * .52f,
                rim * .057f, rim * .057f, paint);
        canvas.restoreToCount(save);
    }

    private void circle(Canvas canvas, float size, Shader shader, int opacity) {
        paint.setShader(shader);
        paint.setAlpha(opacity);
        canvas.drawCircle(0, 0, size, paint);
        paint.setShader(null);
        paint.setAlpha(255);
    }
}
