package app.frequencymobile.radio;

import androidx.media3.common.C;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.MediaSource;
import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class BufferTest {
    private LoadControl.Parameters parameters(long ms, boolean recovery) {
        return new LoadControl.Parameters(PlayerId.UNSET, Timeline.EMPTY,
                new MediaSource.MediaPeriodId("radio"), 0, ms * 1000, 1f, true,
                recovery, C.TIME_UNSET, C.TIME_UNSET);
    }

    @Test public void media3LimitsLoadingAndCanRecoverAtLowTarget() {
        AdaptiveLoadControl control = new AdaptiveLoadControl();
        control.onPrepared(PlayerId.UNSET);
        try {
            assertTrue(control.shouldContinueLoading(parameters(3999, false)));
            assertFalse(control.shouldContinueLoading(parameters(4000, false)));
            assertFalse(control.shouldStartPlayback(parameters(349, false)));
            assertTrue(control.shouldStartPlayback(parameters(350, false)));
            assertFalse(control.shouldStartPlayback(parameters(1999, true)));
            assertTrue(control.shouldStartPlayback(parameters(2000, true)));
            control.target.profile(PreloadPolicy.Profile.BALANCED);
            assertFalse(control.shouldStartPlayback(parameters(2000, true)));
            assertTrue(control.shouldContinueLoading(parameters(7999, false)));
            assertFalse(control.shouldContinueLoading(parameters(8000, false)));
            control.target.profile(PreloadPolicy.Profile.HIGH);
            assertTrue(control.shouldContinueLoading(parameters(14999, false)));
            assertFalse(control.shouldContinueLoading(parameters(15000, false)));
        } finally {
            control.onReleased(PlayerId.UNSET);
        }
    }
}
