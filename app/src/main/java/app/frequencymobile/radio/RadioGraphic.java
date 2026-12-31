package app.frequencymobile.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

final class RadioGraphic extends View {
    enum Icon { DOWN, PLAY, PAUSE, PREVIOUS, NEXT, HEART, HEART_FILLED, GRID, UP, CLOSE, CHECK, SHUFFLE,
        SETTINGS, BACK, GAMEPAD, LEVELS, SORT_GAMES }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Icon icon;
    private boolean sequential;

    void setSequential(boolean value) {
        if (sequential == value) return;
        sequential = value;
        invalidate();
    }
    private final int color;
    private final float iconSize;

    RadioGraphic(Context context, Icon icon, int color, float iconSize) {
        super(context);
        this.icon = icon;
        this.color = color;
        this.iconSize = iconSize;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = iconSize * getResources().getDisplayMetrics().density;
        canvas.save();
        canvas.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
        canvas.scale(size / 24, size / 24);
        drawIcon(canvas);
        canvas.restore();
    }

    private void drawIcon(Canvas canvas) {
        paint.setColor(color);
        paint.setStrokeWidth(1.65f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        Path path = new Path();
        switch (icon) {
            case SORT_GAMES -> {
                canvas.drawLine(6, 4, 6, 20, paint);
                canvas.drawLine(2.5f, 16, 6, 20, paint);
                canvas.drawLine(9.5f, 16, 6, 20, paint);
                canvas.drawLine(13, 6, 21, 6, paint);
                canvas.drawLine(13, 12, 18.5f, 12, paint);
                canvas.drawLine(13, 18, 16, 18, paint);
            }
            case SETTINGS -> {
                canvas.drawCircle(12, 12, 3, paint);
                for (int tooth = 0; tooth < 8; tooth++) {
                    canvas.drawLine(10.5f, 3.1f, 13.5f, 3.1f, paint);
                    canvas.drawLine(10.5f, 3.1f, 10.2f, 5.7f, paint);
                    canvas.drawLine(13.5f, 3.1f, 13.8f, 5.7f, paint);
                    canvas.drawArc(5.5f, 5.5f, 18.5f, 18.5f, -74, 13, false, paint);
                    canvas.rotate(45, 12, 12);
                }
            }
            case DOWN, UP -> {
                float outer = icon == Icon.DOWN ? 9 : 15;
                path.moveTo(6, outer);
                path.lineTo(12, 24 - outer);
                path.lineTo(18, outer);
            }
            case PLAY -> {
                path.moveTo(8, 5.4f);
                path.quadTo(8, 4, 9.5f, 4.8f);
                path.lineTo(19, 11);
                path.quadTo(20.6f, 12, 19, 13);
                path.lineTo(9.5f, 19.2f);
                path.quadTo(8, 20, 8, 18.6f);
                path.close();
                paint.setStyle(Paint.Style.FILL);
            }
            case PAUSE -> {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(7, 4.8f, 10.4f, 19.2f, 1.5f, 1.5f, paint);
                canvas.drawRoundRect(13.6f, 4.8f, 17, 19.2f, 1.5f, 1.5f, paint);
            }
            case PREVIOUS, NEXT -> {
                if (icon == Icon.PREVIOUS) {
                    canvas.translate(24, 0);
                    canvas.scale(-1, 1);
                }
                canvas.drawLine(18, 6, 18, 18, paint);
                path.moveTo(6, 6);
                path.lineTo(15, 12);
                path.lineTo(6, 18);
                path.close();
                paint.setStyle(Paint.Style.FILL);
            }
            case HEART, HEART_FILLED -> {
                path.moveTo(12, 20);
                path.cubicTo(9.5f, 18, 3.5f, 14.3f, 3.5f, 9.6f);
                path.cubicTo(3.5f, 5.1f, 9.2f, 3.5f, 12, 7.5f);
                path.cubicTo(14.8f, 3.5f, 20.5f, 5.1f, 20.5f, 9.6f);
                path.cubicTo(20.5f, 14.3f, 14.5f, 18, 12, 20);
                path.close();
                if (icon == Icon.HEART_FILLED) paint.setStyle(Paint.Style.FILL);
            }
            case GRID -> {
                for (int x : new int[]{4, 14}) {
                    for (int y : new int[]{4, 14}) canvas.drawRoundRect(x, y, x + 6, y + 6, 1.2f, 1.2f, paint);
                }
            }
            case CLOSE -> {
                canvas.drawLine(6, 6, 18, 18, paint);
                canvas.drawLine(18, 6, 6, 18, paint);
            }
            case SHUFFLE -> {
                if (sequential) {
                    for (int y : new int[]{6, 18}) {
                        canvas.drawLine(3, y, 21, y, paint);
                        canvas.drawLine(18, y - 3, 21, y, paint);
                        canvas.drawLine(18, y + 3, 21, y, paint);
                    }
                    return;
                }
                path.moveTo(3, 6);
                path.lineTo(6, 6);
                path.lineTo(9, 9);
                path.moveTo(3, 18);
                path.lineTo(6, 18);
                path.lineTo(17, 6);
                path.lineTo(21, 6);
                path.moveTo(18, 3);
                path.lineTo(21, 6);
                path.lineTo(18, 9);
                path.moveTo(14, 15);
                path.lineTo(17, 18);
                path.lineTo(21, 18);
                path.moveTo(18, 15);
                path.lineTo(21, 18);
                path.lineTo(18, 21);
            }
            case CHECK -> {
                path.moveTo(5, 12);
                path.lineTo(10, 17);
                path.lineTo(19, 7);
            }
            case BACK -> {
                path.moveTo(15, 5);
                path.lineTo(8, 12);
                path.lineTo(15, 19);
            }
            case GAMEPAD -> {
                path.moveTo(7, 6);
                path.lineTo(17, 6);
                path.cubicTo(20, 6, 22, 12, 22, 15);
                path.quadTo(22, 20, 17, 17);
                path.lineTo(15, 15);
                path.lineTo(9, 15);
                path.lineTo(7, 17);
                path.quadTo(2, 20, 2, 15);
                path.cubicTo(2, 12, 4, 6, 7, 6);
                path.close();
                canvas.drawLine(5.5f, 11, 10.5f, 11, paint);
                canvas.drawLine(8, 8.5f, 8, 13.5f, paint);
                canvas.drawCircle(16, 10, .65f, paint);
                canvas.drawCircle(18.5f, 12.5f, .65f, paint);
            }
            case LEVELS -> {
                canvas.drawLine(5, 10, 5, 14, paint);
                canvas.drawLine(9.5f, 6, 9.5f, 18, paint);
                canvas.drawLine(14, 8, 14, 16, paint);
                canvas.drawLine(18.5f, 10, 18.5f, 14, paint);
            }
        }
        canvas.drawPath(path, paint);
    }

}
