package app.frequencymobile.radio

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningBufferTest {
    @Test fun stagesUseActualListeningTime() {
        for ((profile, targets) in mapOf(
            PreloadPolicy.Profile.LOW to listOf(4, 10, 20),
            PreloadPolicy.Profile.BALANCED to listOf(8, 20, 35),
            PreloadPolicy.Profile.HIGH to listOf(15, 30, 50)
        )) {
            val timer = ListeningBuffer()
            timer.profile(profile)
            assertEquals(targets[0], timer.seconds(85_000))
            timer.playing(true, 90_000)
            timer.playing(true, 92_000)
            assertEquals(targets[0], timer.seconds(99_999))
            assertEquals(targets[1], timer.seconds(100_000))
            timer.playing(false, 101_000)
            assertEquals(targets[1], timer.seconds(200_000))
            timer.playing(true, 201_000)
            assertEquals(targets[1], timer.seconds(219_999))
            assertEquals(targets[2], timer.seconds(220_000))
            timer.tune()
            assertEquals(targets[0], timer.seconds(300_000))
        }
    }

    @Test fun changingProfileKeepsElapsedListeningTime() {
        val timer = ListeningBuffer()
        timer.playing(true, 0)
        timer.profile(PreloadPolicy.Profile.HIGH)
        assertEquals(30, timer.seconds(14_000))
        timer.profile(PreloadPolicy.Profile.LOW)
        assertEquals(10, timer.seconds(14_000))
    }
}
