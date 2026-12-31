package aeeL.swl.container

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlayTimeTrackerTest {

    private lateinit var directory: File
    private lateinit var store: PlayStatsStore
    private var elapsed = 0L
    private var wall = 1_700_000_000_000L

    @Before
    fun setUp() {
        directory = File.createTempFile("playtime", "test").apply { delete(); mkdirs() }
        store = PlayStatsStore(File(directory, "play_stats.txt"))
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    private fun tracker() = PlayTimeTracker(store, { elapsed }, { wall })

    @Test
    fun resumedTimeIsCountedUntilPause() {
        val tracker = tracker()
        tracker.onResumed()
        elapsed += 120_000L
        tracker.onPaused()
        assertEquals(PlayStats(120_000L, wall), store.read())
    }

    @Test
    fun pausedTimeAddsNothing() {
        val tracker = tracker()
        tracker.onResumed()
        elapsed += 60_000L
        tracker.onPaused()
        elapsed += 120_000L
        tracker.flush()
        assertEquals(60_000L, store.read()?.totalMillis)
        tracker.onResumed()
        elapsed += 30_000L
        tracker.onPaused()
        assertEquals(90_000L, store.read()?.totalMillis)
    }

    @Test
    fun flushCheckpointsWithoutEndingSession() {
        val tracker = tracker()
        tracker.onResumed()
        elapsed += 30_000L
        tracker.flush()
        assertEquals(30_000L, store.read()?.totalMillis)
        elapsed += 30_000L
        tracker.flush()
        assertEquals(60_000L, store.read()?.totalMillis)
        elapsed += 15_000L
        tracker.onPaused()
        assertEquals(75_000L, store.read()?.totalMillis)
    }

    @Test
    fun sinceIsSetOnceWhenTrackingFirstRuns() {
        val tracker = tracker()
        assertNull(store.read())
        tracker.onResumed()
        elapsed += 10_000L
        tracker.onPaused()
        assertEquals(PlayStats(10_000L, wall), store.read())

        wall += 86_400_000L
        val next = tracker()
        next.onResumed()
        elapsed += 20_000L
        next.onPaused()
        assertEquals(PlayStats(30_000L, 1_700_000_000_000L), store.read())
    }

    @Test
    fun totalAndSinceSurviveRestartFromCheckpoint() {
        val first = tracker()
        first.onResumed()
        elapsed += 30_000L
        first.flush()
        // Process is killed here: no pause, only the last checkpoint survives.
        val second = tracker()
        elapsed += 5_000L
        second.onResumed()
        elapsed += 25_000L
        second.flush()
        assertEquals(PlayStats(55_000L, wall), store.read())
    }

    @Test
    fun repeatedResumeDoesNotRestartSession() {
        val tracker = tracker()
        tracker.onResumed()
        elapsed += 20_000L
        tracker.onResumed()
        elapsed += 20_000L
        tracker.onPaused()
        assertEquals(40_000L, store.read()?.totalMillis)
    }

    @Test
    fun backwardsClockNeverSubtractsTime() {
        val tracker = tracker()
        tracker.onResumed()
        elapsed += 15_000L
        elapsed -= 30_000L
        tracker.flush()
        tracker.onPaused()
        assertEquals(0L, store.read()?.totalMillis)
    }

    @Test
    fun corruptRecordIsTreatedAsMissing() {
        store.write(PlayStats(5_000L, wall))
        File(directory, "play_stats.txt").writeText("not a record")
        val tracker = tracker()
        tracker.onResumed()
        elapsed += 1_000L
        tracker.onPaused()
        assertEquals(PlayStats(1_000L, wall), store.read())
    }

    @Test
    fun storeRoundTripsAndRejectsInvalidValues() {
        store.write(PlayStats(123_456L, 1_700_000_000_000L))
        assertEquals(PlayStats(123_456L, 1_700_000_000_000L), store.read())
        assertTrue(PlayStatsStore(File(directory, "missing.txt")).read() == null)
    }
}
