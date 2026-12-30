package app.frequencymobile.radio;

import android.os.SystemClock;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.upstream.DefaultAllocator;

@UnstableApi
final class AdaptiveLoadControl extends DefaultLoadControl {
    final ListeningBuffer target = new ListeningBuffer();

    AdaptiveLoadControl() {
        super(new DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
                50_000, 50_000, 350, 4_000, DEFAULT_TARGET_BUFFER_BYTES, true, 0, false);
    }

    int seconds() { return target.seconds(SystemClock.elapsedRealtime()); }

    @Override public boolean shouldContinueLoading(Parameters p) {
        return super.shouldContinueLoading(p) && p.bufferedDurationUs < seconds() * 1_000_000L;
    }

    @Override public boolean shouldStartPlayback(Parameters p) {
        // Keep headroom for recovery when the normal rebuffer threshold equals the cap.
        return super.shouldStartPlayback(p)
                || (p.rebuffering && seconds() == 4 && p.bufferedDurationUs >= 2_000_000L);
    }
}
