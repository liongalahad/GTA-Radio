package app.frequencymobile.radio;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static app.frequencymobile.radio.PreloadPolicy.Profile.*;

public class PreloadPolicyTest {
    @Test public void balancedAdaptsAtBoundaries() {
        assertEquals(PreloadPolicy.Mode.ACTIVE, PreloadPolicy.mode(BALANCED,true,true,119999));
        assertEquals(PreloadPolicy.Mode.NEXT_ONLY, PreloadPolicy.mode(BALANCED,true,true,120000));
        assertEquals(PreloadPolicy.Mode.NEXT_ONLY, PreloadPolicy.mode(BALANCED,true,true,299999));
        assertEquals(PreloadPolicy.Mode.URL_ONLY, PreloadPolicy.mode(BALANCED,true,true,300000));
        assertEquals(PreloadPolicy.Mode.ACTIVE, PreloadPolicy.mode(BALANCED,true,true,0));
    }
    @Test public void highRemainsFullEvenAfterLongListening() {
        assertEquals(PreloadPolicy.Mode.FULL, PreloadPolicy.mode(HIGH,true,true,Long.MAX_VALUE));
        assertEquals(PreloadPolicy.Mode.FULL, PreloadPolicy.mode(HIGH,true,false,0));
    }
    @Test public void lowAlwaysUsesUrlsOnlyWhileHealthy() {
        for (long listening : new long[] { 0, 119999, 120000, 300000, Long.MAX_VALUE }) {
            assertEquals(PreloadPolicy.Mode.URL_ONLY, PreloadPolicy.mode(LOW,true,true,listening));
        }
    }
    @Test public void pausedOrUnhealthySuspendConservativeProfiles() {
        for (PreloadPolicy.Profile profile : PreloadPolicy.Profile.values()) {
            assertEquals(PreloadPolicy.Mode.SUSPENDED, PreloadPolicy.mode(profile,false,true,0));
        }
        assertEquals(PreloadPolicy.Mode.SUSPENDED, PreloadPolicy.mode(BALANCED,true,false,0));
        assertEquals(PreloadPolicy.Mode.SUSPENDED, PreloadPolicy.mode(LOW,true,false,0));
    }
    @Test public void defaultsAndInvalidValuesAreNetworkSpecific() {
        assertEquals(HIGH, PreloadPolicy.Profile.selected(false,null));
        assertEquals(BALANCED, PreloadPolicy.Profile.selected(true,null));
        assertEquals(HIGH, PreloadPolicy.Profile.selected(false,"bad"));
        assertEquals(BALANCED, PreloadPolicy.Profile.selected(true,"bad"));
        assertEquals(PreloadPolicy.WIFI_KEY, PreloadPolicy.Profile.key(false));
        assertEquals(PreloadPolicy.METERED_KEY, PreloadPolicy.Profile.key(true));
    }
    @Test public void allProfilesCanBeSelectedOnEitherNetwork() {
        for (boolean metered : new boolean[] {false,true}) {
            for (PreloadPolicy.Profile profile : PreloadPolicy.Profile.values()) {
                assertEquals(profile, PreloadPolicy.Profile.selected(metered,profile.name()));
            }
        }
    }
}
