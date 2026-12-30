package app.frequencymobile.radio;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Full-screen tuner. The playback service owns the selection and queue. */
final class StationPicker extends FrameLayout {
    private final boolean wheel;
    private final Consumer<Catalog.Station> select;
    private final Consumer<Boolean> step;
    private final Consumer<Catalog.Station> chooseSource;
    private final ImageView header;
    private final TextView title, status;
    private final List<ImageView> tiles = new ArrayList<>();
    private List<Catalog.Station> stations = new ArrayList<>();
    private Catalog.Station current;
    private final int slop;
    private float downX, downY;
    private boolean dragging;
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reflection = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float reflectionTop, cardSize;
    private int accent;
    private final List<ImageView> strip = new ArrayList<>();
    private ValueAnimator sweep;
    private float progress;
    private int sweepDirection = 1;
    private List<Catalog.Station> previousPool = java.util.Collections.emptyList();
    private StationPicker outgoing;
    private boolean movingHighlight;
    private float blend;
    private final android.view.animation.DecelerateInterpolator ease =
            new android.view.animation.DecelerateInterpolator(1.15f);
    private final android.animation.ArgbEvaluator colors = new android.animation.ArgbEvaluator();
    private final Paint selector = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float startTurn, endTurn, wheelX, wheelY, radiusX, radiusY, markerRadius;
    private final ColorMatrixColorFilter monochrome = greyFilter();

    private static ColorMatrixColorFilter greyFilter() {
        ColorMatrix grey = new ColorMatrix();
        grey.setSaturation(0);
        return new ColorMatrixColorFilter(grey);
    }

    StationPicker(Context context, boolean wheel, Consumer<Catalog.Station> select, Consumer<Boolean> step,
                  Consumer<Catalog.Station> chooseSource) {
        super(context);
        this.wheel = wheel;
        this.select = select;
        this.step = step;
        this.chooseSource = chooseSource;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setWillNotDraw(wheel);
        header = new ImageView(context);
        addView(header);
        title = label(wheel ? 21 : 28, 0xffffffff);
        status = label(14, 0xffffffff);
        status.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private TextView label(int size, int color) {
        // Draw the outline and fill from the same baseline so condensed lettering stays crisp.
        TextView label = new TextView(getContext()) {
            private final TextPaint ink = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                CharSequence value = getText();
                if (value.length() == 0) return;
                ink.setTypeface(getTypeface());
                ink.setTextAlign(Paint.Align.CENTER);
                ink.setTextSize(Math.min(getTextSize(), getHeight() * .88f));
                float width = ink.measureText(value, 0, value.length());
                if (width > getWidth() - dp(6)) {
                    ink.setTextSize(Math.max(dp(10), ink.getTextSize() * (getWidth() - dp(6)) / width));
                    value = android.text.TextUtils.ellipsize(value, ink, Math.max(0, getWidth() - dp(6)),
                            android.text.TextUtils.TruncateAt.END);
                }
                float x = getWidth() / 2f, y = (getHeight() - ink.ascent() - ink.descent()) / 2;
                ink.setStyle(Paint.Style.STROKE);
                ink.setStrokeJoin(Paint.Join.ROUND);
                ink.setStrokeWidth(ink.getTextSize() * .16f);
                ink.setColor(0xee07060a);
                canvas.drawText(value, 0, value.length(), x, y, ink);
                ink.setStyle(Paint.Style.FILL);
                ink.setColor(getCurrentTextColor());
                canvas.drawText(value, 0, value.length(), x, y, ink);
            }
        };
        label.setTypeface(Typeface.create(wheel ? "sans-serif-condensed" : "sans-serif-black", Typeface.BOLD));
        label.setTextColor(color);
        label.setTextSize(size);
        label.setSingleLine();
        addView(label);
        return label;
    }

    void show(Catalog.Station station, List<Catalog.Station> pool, String state) {
        if (!state.contentEquals(status.getText())) status.setText(state);
        if (current == station && stations.equals(pool)) return;
        if (sweep != null && current == station) {
            stations = pool;
            return;
        }
        if (sweep != null) sweep.cancel();
        if (current == null || current.game != station.game) {
            accent = MainActivity.galleryAccent(station.game);
            title.setTextColor(accent);
            status.setTextColor(accent);
            header.setImageBitmap(Artwork.logo(getContext(), station.game.art("badge")));
            header.setContentDescription(station.game.name);
        }
        if (wheel && current != null && current != station) {
            previousPool = stations;
            startTurn = stations.indexOf(current) / (float) Math.max(1, stations.size());
        }
        int old = pool.indexOf(current);
        int index = pool.indexOf(station);
        current = station;
        stations = pool;
        title.setText(wheel ? station.name.toUpperCase(Locale.ROOT) : station.name);
        rebuild(index, old);
    }

    private void rebuild(int index, int old) {
        var pool = stations;
        var station = current;
        for (ImageView tile : tiles) removeView(tile);
        tiles.clear();
        if (wheel) {
            for (Catalog.Station entry : pool) addTile(entry, entry == station, false);
        } else if (pool.size() > 1) {
            addTile(pool.get(Math.floorMod(index - 1, pool.size())), false, false);
            addTile(pool.get((index + 1) % pool.size()), false, false);
        }
        ImageView hero = addTile(station, true, true);
        if (old >= 0 && old != index && isLaidOut()) {
            if (!wheel) {
                int direction = (old + 1) % pool.size() == index ? 1 : -1;
                for (ImageView tile : tiles) {
                    tile.setTranslationX(direction * getWidth() * .39f);
                    tile.animate().translationX(0).setDuration(220).start();
                }
            }
            hero.setScaleX(.82f);
            hero.setScaleY(.82f);
            hero.animate().scaleX(1).scaleY(1).setDuration(220).start();
        }
    }

    private int alpha(int opacity) { return (accent & 0xffffff) | (opacity << 24); }

    private int tint(int target, float amount) {
        return (int) new android.animation.ArgbEvaluator().evaluate(amount, accent, target);
    }

    private ImageView addTile(Catalog.Station station, boolean selected, boolean hero) {
        ImageView tile = makeTile(station, selected, hero);
        tiles.add(tile);
        return tile;
    }

    private ImageView makeTile(Catalog.Station station, boolean selected, boolean hero) {
        ImageView tile = Artwork.image(getContext(), station.logo());
        tile.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        tile.setContentDescription(station.name);
        tile.setSelected(selected);
        if (wheel && chooseSource != null) {
            tile.setFocusable(true);
            tile.setOnLongClickListener(v -> {
                if (sweep == null) chooseSource.accept(station);
                return true;
            });
        }
        if (!selected) {
            tile.setFocusable(true);
            tile.setOnClickListener(v -> select.accept(station));
        }
        GradientDrawable rim = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{accent, tint(0xffffffff, .22f), accent});
        GradientDrawable well = new GradientDrawable();
        if (wheel) {
            well.setShape(GradientDrawable.OVAL);
            boolean light = station.darkLogo || station.id.equals("v/radio-los-santos");
            well.setColor(light ? 0xffcdd2d0 : 0xee1a1d20);
            if (selected && !hero) well.setStroke(dp(3), accent);
            if (!selected) {
                tile.setColorFilter(monochrome);
                tile.setAlpha(.62f);
            }
            tile.setBackground(well);
        } else {
            well.setColor(station.darkLogo ? 0xffded6e5 : 0xff321f4c);
            android.graphics.drawable.LayerDrawable card = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{rim, well});
            int edge = dp(hero ? 6 : 4);
            card.setLayerInset(1, edge, edge, edge, edge);
            tile.setBackground(card);
            if (!hero) tile.setImageAlpha(115);
        }
        addView(tile);
        return tile;
    }

    // The strip is visual only. Never tune or preload its intermediate stations.
    void spin(Catalog.Station previous, List<Catalog.Station> candidates, int direction) {
        if (previous == current || !isLaidOut() || !ValueAnimator.areAnimatorsEnabled()) return;
        if (sweep != null) sweep.cancel();
        sweepDirection = direction < 0 ? -1 : 1;
        if (wheel) {
            int count = tiles.size() - 1;
            float target = stations.indexOf(current) / (float) count;
            endTurn = sweepDirection > 0 ? target + (target < startTurn ? 2 : 1)
                    : target - (target > startTurn ? 2 : 1);
            if (previous.game != current.game && previousPool.contains(previous)) {
                // A separate layer preserves the old ring's order and spacing as the new one fades in.
                outgoing = new StationPicker(getContext(), true, ignored -> {}, ignored -> {}, null);
                outgoing.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                outgoing.show(previous, previousPool, "");
                outgoing.prepareWheel();
                addView(outgoing, 0);
            }
            prepareWheel();
        } else {
            prepareStrip(previous, candidates);
        }
        startSweep();
    }

    private void prepareWheel() {
        movingHighlight = true;
        for (int i = 0; i < tiles.size(); i++) {
            ImageView tile = tiles.get(i);
            tile.animate().cancel();
            tile.setClickable(false);
            tile.setLongClickable(false);
            if (i < tiles.size() - 1) ((GradientDrawable) tile.getBackground()).setStroke(0, 0);
        }
        requestLayout();
    }

    private void prepareStrip(Catalog.Station previous, List<Catalog.Station> candidates) {
        for (ImageView tile : tiles) {
            tile.animate().cancel();
            tile.setVisibility(INVISIBLE);
        }
        List<Catalog.Station> path = new ArrayList<>(candidates);
        path.remove(current);
        path.remove(previous);
        if (stations.size() > 1) path.remove(stations.get(Math.floorMod(stations.indexOf(current) - sweepDirection, stations.size())));
        java.util.Collections.shuffle(path);
        // One neighbour on each end preserves the angled side cards at rest.
        int count = Math.min(7, path.size());
        int index = stations.indexOf(current);
        int n = stations.size();
        appendCard(count > 0 ? path.get(count - 1) : current);
        appendCard(previous);
        for (int i = 0; i < count; i++) appendCard(path.get(i));
        if (n > 1) appendCard(stations.get((index + n - sweepDirection) % n));
        appendCard(current);
        appendCard(n > 1 ? stations.get((index + n + sweepDirection) % n) : null);
    }

    private void startSweep() {
        progress = 0;
        sweep = ValueAnimator.ofFloat(0, 1);
        sweep.setDuration(TuningSound.SHUFFLE_MS);
        sweep.setInterpolator(new android.view.animation.LinearInterpolator());
        sweep.addUpdateListener(animation -> {
            float time = animation.getAnimatedFraction();
            progress = ease.getInterpolation(time);
            if (wheel) positionSelector(time);
            else positionStrip();
        });
        sweep.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                sweep = null;
                movingHighlight = false;
                if (outgoing != null) {
                    removeView(outgoing);
                    outgoing = null;
                }
                for (ImageView tile : strip) removeView(tile);
                strip.clear();
                title.setAlpha(1);
                status.setAlpha(1);
                header.setImageAlpha(255);
                rebuild(stations.indexOf(current), -1);
            }
        });
        sweep.start();
    }

    private void positionSelector(float time) {
        float turn = startTurn + progress * (endTurn - startTurn);
        // Hold the old game for the first quarter, then finish the handoff before braking.
        float t = Math.max(0, Math.min(1, (time - .24f) / .40f));
        blend = outgoing == null ? 1 : t * t * (3 - 2 * t);
        if (outgoing != null) {
            outgoing.setAlpha(1 - blend);
            outgoing.highlight(turn, 1, 1);
            outgoing.title.setAlpha(Math.max(0, 1 - time * 5));
        }
        float reveal = Math.max(0, Math.min(1, (time - .62f) / .34f));
        highlight(turn, blend, reveal);
        title.setAlpha(reveal);
        status.setAlpha(reveal);
        header.setImageAlpha(Math.round(blend * 255));
        invalidate();
    }

    private void highlight(float turn, float opacity, float reveal) {
        int count = tiles.size() - 1;
        float position = (turn - (float) Math.floor(turn)) * count;
        int nearest = Math.round(position) % count;
        for (int i = 0; i < count; i++) {
            ImageView tile = tiles.get(i);
            float distance = Math.abs(i - position % count);
            float focus = Math.max(0, 1 - Math.min(distance, count - distance));
            tile.setScaleX(1 + .32f * focus);
            tile.setScaleY(1 + .32f * focus);
            tile.setAlpha(opacity * (.62f + .38f * focus));
            tile.setColorFilter(i == nearest ? null : monochrome);
        }
        ImageView hero = tiles.get(count);
        hero.setScaleX(.84f + .16f * reveal);
        hero.setScaleY(.84f + .16f * reveal);
        hero.setAlpha(opacity * (.82f + .18f * reveal));
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!wheel || sweep == null) return;
        double angle = 2 * Math.PI * (startTurn + progress * (endTurn - startTurn));
        selector.setColor(outgoing == null ? accent : (int) colors.evaluate(blend, outgoing.accent, accent));
        float radius = outgoing == null ? markerRadius
                : outgoing.markerRadius + blend * (markerRadius - outgoing.markerRadius);
        selector.setStyle(Paint.Style.FILL);
        // A short fading trail keeps the direction visible between widely spaced stations.
        for (int i = 1; i <= 16; i++) {
            double trail = angle - sweepDirection * i * .033;
            selector.setAlpha(Math.round((17 - i) * 12 * (1 - progress)));
            canvas.drawCircle(wheelX + radiusX * (float) Math.sin(trail),
                    wheelY - radiusY * (float) Math.cos(trail), dp(2), selector);
        }
        float x = wheelX + radiusX * (float) Math.sin(angle);
        float y = wheelY - radiusY * (float) Math.cos(angle);
        x = Math.max(radius, Math.min(getWidth() - radius, x));
        selector.setStyle(Paint.Style.STROKE);
        selector.setAlpha(255);
        selector.setStrokeWidth(dp(3));
        canvas.drawCircle(x, y, Math.max(1, radius - dp(1.5f)), selector);
    }

    private void appendCard(Catalog.Station station) {
        ImageView card = makeTile(station == null ? current : station, true, true);
        card.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.setCameraDistance(dp(1100));
        if (station == null) card.setVisibility(INVISIBLE);
        strip.add(card);
    }

    private void positionStrip() {
        float center = 1 + progress * (strip.size() - 3);
        float reveal = Math.min(1, Math.max(0, (progress - .80f) * 5));
        title.setAlpha(reveal);
        status.setAlpha(reveal);
        header.setImageAlpha(Math.min(255, Math.round(progress * 357)));
        for (int i = 0; i < strip.size(); i++) {
            ImageView tile = strip.get(i);
            float offset = sweepDirection * (i - center);
            float focus = Math.max(0, 1 - Math.abs(offset));
            tile.setTranslationX(offset * cardSize * .83f);
            tile.setTranslationZ(dp(2) * focus);
            tile.setRotationY(-25 * Math.max(-1, Math.min(1, offset)));
            tile.setScaleX(.84f + .16f * focus);
            tile.setScaleY(.84f + .16f * focus);
            tile.setImageAlpha(115 + Math.round(140 * focus));
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (sweep != null) sweep.cancel();
        super.onDetachedFromWindow();
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private static void place(View view, float x, float y, float width, float height) {
        int w = Math.max(1, Math.round(width)), h = Math.max(1, Math.round(height));
        int l = Math.round(x - w / 2f), t = Math.round(y - h / 2f);
        view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        view.layout(l, t, l + w, t + h);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        if (tiles.isEmpty()) return;
        if (outgoing != null) place(outgoing, getWidth() / 2f, getHeight() / 2f, getWidth(), getHeight());
        float w = getWidth(), h = getHeight(), x = w / 2;
        boolean wide = w > h * 1.25f;
        float unit = Math.min(w, h * (wide ? 1.5f : .73f));
        float y = h * (wide ? .44f : wheel ? .59f : .50f);
        float side = Math.min(unit * (wheel ? .45f : .58f), h * (wide ? .60f : .39f));
        if (wide && wheel) {
            x = w * .60f;
            y = h * .50f;
            side = h * .31f;
        }
        place(header, wide ? w * .10f : x, wide ? h * .17f : h * .115f,
                wide ? w * .17f : unit * .35f, h * (wide ? .23f : .147f));
        if (!wheel) {
            cardSize = side;
            reflectionTop = y + side / 2 + dp(3);
            glow.setShader(new RadialGradient(x, y, side * .79f,
                    new int[]{alpha(237), alpha(208), alpha(0)},
                    new float[]{0, .56f, 1}, Shader.TileMode.CLAMP));
            reflection.setShader(new LinearGradient(0, reflectionTop, 0, reflectionTop + side * .18f,
                    0x982f183d, 0x002f183d, Shader.TileMode.CLAMP));
        }
        int count = tiles.size() - 1;
        float rx = wide ? Math.min(w * .32f, h * .74f) : unit * .43f;
        float ry = wide ? h * .423f : Math.min(h * .335f, unit * .68f);
        float diameter = Math.min(Math.min(rx,ry) * .245f,
                (float)(1.94 * Math.min(rx,ry) * Math.sin(Math.PI / Math.max(2, count))));
        if (wheel) {
            wheelX = x;
            wheelY = y;
            radiusX = rx;
            radiusY = ry;
            markerRadius = diameter * .66f;
        }
        for (int i = 0; i <= count; i++) {
            ImageView tile = tiles.get(i);
            boolean hero = i == count;
            float cx = x, cy = y, size = side;
            if (wheel && !hero) {
                double angle = 2 * Math.PI * i / count;
                cx += rx * Math.sin(angle);
                cy -= ry * Math.cos(angle);
                size = diameter * (!movingHighlight && tile.isSelected() ? 1.32f : 1);
                cx = Math.max(size / 2, Math.min(w - size / 2, cx));
            } else if (!wheel) {
                if (!hero) {
                    int sign = i == 0 ? -1 : 1;
                    size *= .84f;
                    cx += sign * side * .83f;
                    tile.setCameraDistance(dp(1100));
                    tile.setRotationY(-sign * 25);
                }
                var card = (android.graphics.drawable.LayerDrawable) tile.getBackground();
                ((GradientDrawable)card.getDrawable(0)).setCornerRadius(size * .16f);
                ((GradientDrawable)card.getDrawable(1)).setCornerRadius(size * .135f);
            }
            int p = Math.round(size * (wheel && hero ? .145f : .102f));
            if (tile.getPaddingLeft() != p) tile.setPadding(p,p,p,p);
            place(tile, cx, cy, size, size);
        }
        if (!strip.isEmpty()) {
            for (ImageView card : strip) {
                var frame = (android.graphics.drawable.LayerDrawable) card.getBackground();
                ((GradientDrawable) frame.getDrawable(0)).setCornerRadius(side * .16f);
                ((GradientDrawable) frame.getDrawable(1)).setCornerRadius(side * .135f);
                int pad = Math.round(side * .102f);
                if (card.getPaddingLeft() != pad) card.setPadding(pad, pad, pad, pad);
                place(card, x, y, side, side);
            }
            positionStrip();
        }
        float line = Math.min(unit * (wheel ? .061f : .085f), h * (wide ? .115f : .06f));
        float ty = y + side / 2 + line * (wheel ? .53f : wide ? .85f : 1.45f);
        float labelWidth = wheel ? rx * 1.42f : w * .94f;
        place(title, x, ty, labelWidth, line);
        place(status, x, ty + line * .84f, labelWidth, line * .70f);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (wheel || tiles.isEmpty()) return;
        canvas.drawPaint(glow);
        float left = (getWidth() - cardSize) / 2;
        canvas.drawRoundRect(left, reflectionTop, left + cardSize, reflectionTop + cardSize * .22f,
                cardSize * .07f, cardSize * .07f, reflection);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            dragging = false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            float dx = Math.abs(event.getX() - downX);
            dragging = dx > slop && dx > Math.abs(event.getY() - downY);
        }
        return dragging;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_UP && !stations.isEmpty()) {
            float dx = event.getX() - downX;
            if (Math.abs(dx) > Math.max(dp(32), Math.abs(event.getY() - downY))) step.accept(dx < 0);
        }
        return true;
    }
}
