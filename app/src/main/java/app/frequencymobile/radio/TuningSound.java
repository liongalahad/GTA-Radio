package app.frequencymobile.radio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.Looper;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

final class TuningSound {
    static final int STEP_MS = 420;
    static final int SHUFFLE_MS = 850;
    private static final int DIAL_MIX_MS = 4_800;
    private static final int DIAL_OVERLAP_MS = 72;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SoundPool pool = new SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
            .build();
    private final int step;
    private final int shuffle;
    private final int[] staticBeds;
    private final int[] fmBeds;
    private final DialMixOrder dialMixes;
    private final int[] fmSteps;
    private final int[] fmShuffles;
    private final Set<Integer> ready = new HashSet<>();
    private int lastSweepSample;
    private int lastBedSample;
    private float bedLevel;
    private int sweepStream;
    private int bedStream;
    private int outgoingDialStream;
    private int playingBed;
    private boolean dialActive;
    private float mix;
    private final Runnable nextDialMix = this::playDialMix;

    TuningSound(Context context) {
        pool.setOnLoadCompleteListener((soundPool, sampleId, status) -> {
            if (status == 0) {
                ready.add(sampleId);
                if (sampleId == playingBed) startBed();
                if (dialActive && sweepStream == 0) playDialMix();
            }
        });
        step = pool.load(context, R.raw.tune_step, 1);
        shuffle = pool.load(context, R.raw.tune_shuffle, 1);
        staticBeds = load(context, R.raw.tune_static, R.raw.tune_static_bed_2, R.raw.tune_static_bed_3);
        fmBeds = load(context, R.raw.tune_fm_bed, R.raw.tune_fm_bed_2, R.raw.tune_fm_bed_3);
        dialMixes = new DialMixOrder(load(context, R.raw.tune_dial_mix_1, R.raw.tune_dial_mix_2,
                R.raw.tune_dial_mix_3, R.raw.tune_dial_mix_4, R.raw.tune_dial_mix_5, R.raw.tune_dial_mix_6));
        fmSteps = load(context, R.raw.tune_fm_step_1, R.raw.tune_fm_step_2, R.raw.tune_fm_step_3);
        fmShuffles = load(context, R.raw.tune_fm_shuffle_1, R.raw.tune_fm_shuffle_2, R.raw.tune_fm_shuffle_3);
    }

    private int[] load(Context context, int... resources) {
        int[] samples = new int[resources.length];
        for (int i = 0; i < resources.length; i++) samples[i] = pool.load(context, resources[i], 1);
        return samples;
    }

    void play(TuningEffect effect, boolean scanning) {
        if (effect == TuningEffect.RANDOM) {
            TuningEffect[] effects = {TuningEffect.STATIC, TuningEffect.DIAL, TuningEffect.FM};
            effect = effects[ThreadLocalRandom.current().nextInt(effects.length)];
        }
        if (effect == TuningEffect.DIAL) {
            stop();
            mix = 1f;
            dialActive = true;
            playDialMix();
            return;
        }
        if (dialActive) stop();
        if (sweepStream != 0) pool.stop(sweepStream);
        int bed = switch (effect) {
            case STATIC -> variedSample(staticBeds, lastBedSample);
            case FM -> variedSample(fmBeds, lastBedSample);
            case DIAL, OFF, RANDOM -> 0;
        };
        lastBedSample = bed;
        if (playingBed != bed) {
            if (bedStream != 0) pool.stop(bedStream);
            playingBed = bed;
            bedStream = 0;
        }
        mix = 1f;
        bedLevel = effect == TuningEffect.STATIC ? .68f : .60f;
        startBed();

        int sample = switch (effect) {
            case STATIC -> scanning ? shuffle : step;
            case FM -> variedSample(scanning ? fmShuffles : fmSteps, lastSweepSample);
            case DIAL, OFF, RANDOM -> 0;
        };
        float rate = effect == TuningEffect.STATIC
                ? 1f + (ThreadLocalRandom.current().nextFloat() - .5f) * .08f : 1f;
        sweepStream = ready.contains(sample) ? pool.play(sample, 1f, 1f, 1, 0, rate) : 0;
        if (sweepStream != 0) lastSweepSample = sample;
        setMix(1f);
    }

    private void playDialMix() {
        handler.removeCallbacks(nextDialMix);
        if (!dialActive) return;
        int sample = dialMixes.select(ready, ThreadLocalRandom.current());
        if (sample == 0) return;
        if (outgoingDialStream != 0) {
            pool.stop(outgoingDialStream);
            outgoingDialStream = 0;
        }
        int stream = pool.play(sample, mix, mix, 1, 0, 1f);
        if (stream == 0) {
            handler.postDelayed(nextDialMix, 40);
            return;
        }
        dialMixes.markPlayed(sample);
        outgoingDialStream = sweepStream;
        sweepStream = stream;
        handler.postDelayed(nextDialMix, DIAL_MIX_MS - DIAL_OVERLAP_MS);
    }

    private void startBed() {
        if (bedStream == 0 && ready.contains(playingBed)) {
            float volume = mix * bedLevel;
            bedStream = pool.play(playingBed, volume, volume, 2, -1, 1f);
        }
    }

    private int variedSample(int[] samples, int previous) {
        int start = ThreadLocalRandom.current().nextInt(samples.length);
        int repeat = samples[start];
        for (int i = 0; i < samples.length; i++) {
            int sample = samples[(start + i) % samples.length];
            if (!ready.contains(sample)) continue;
            if (sample != previous) return sample;
            repeat = sample;
        }
        return repeat;
    }

    void setMix(float volume) {
        mix = volume;
        if (sweepStream != 0) pool.setVolume(sweepStream, volume, volume);
        if (outgoingDialStream != 0) pool.setVolume(outgoingDialStream, volume, volume);
        if (bedStream != 0) pool.setVolume(bedStream, volume * bedLevel, volume * bedLevel);
    }

    void stop() {
        handler.removeCallbacks(nextDialMix);
        dialActive = false;
        if (sweepStream != 0) pool.stop(sweepStream);
        if (outgoingDialStream != 0) pool.stop(outgoingDialStream);
        if (bedStream != 0) pool.stop(bedStream);
        sweepStream = 0;
        outgoingDialStream = 0;
        bedStream = 0;
        playingBed = 0;
    }

    void release() {
        stop();
        pool.setOnLoadCompleteListener(null);
        pool.release();
    }
}
