package com.ssc.transmitter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class PlaybackQueueTest {
    private data class TestTrack(val id: String, val folder: String)

    private val tracks = listOf(
        TestTrack("a1", "Playlist A"),
        TestTrack("a2", "Playlist A"),
        TestTrack("a3", "Playlist A"),
        TestTrack("b1", "Playlist B"),
        TestTrack("b2", "Playlist B"),
        TestTrack("c1", "Playlist C"),
        TestTrack("nested1", "Playlist A/Live"),
        TestTrack("sibling", "Playlist AB")
    )

    private fun queue() = PlaybackQueue<TestTrack>({ it.id }, { it.folder })

    @Test fun shuffleAllStartsWithOneRandomTrackThenHonoursManualQueue() {
        val queue = queue()
        val first = queue.start(tracks, 0, ShuffleScope.LIBRARY, Random(41))
            ?: throw AssertionError("Shuffle All should select a track")

        val automaticBeforeQueue = queue.upcomingSnapshot().map { it.id }.toSet()
        val manualA = tracks.first { it.id != first!!.id }
        val manualB = tracks.first { it.id != first.id && it.id != manualA.id }
        queue.enqueue(manualA)
        queue.enqueue(manualB)

        assertEquals(listOf(manualA.id, manualB.id),
            queue.upcomingSnapshot().take(2).map { it.id })
        assertEquals(2, queue.manualUpcomingCount())
        assertEquals(false, queue.upcomingSnapshot().drop(2)
            .any { it.id == manualA.id || it.id == manualB.id })

        val played = mutableListOf(first.id)
        while (true) played += queue.next()?.id ?: break
        assertEquals(tracks.size, played.size)
        assertEquals(tracks.map { it.id }.toSet(), played.toSet())
        assertEquals(automaticBeforeQueue - setOf(manualA.id, manualB.id),
            played.drop(1).drop(2).toSet())
        assertNull(queue.next())
    }

    @Test fun manualQueueCountSurvivesRestoreAndDecrementsAsItemsPlay() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.LIBRARY, Random(12))
        queue.enqueue(tracks[3])
        queue.enqueue(tracks[5])
        val saved = queue.snapshot()
        val cursor = queue.currentIndex()
        val manualCount = queue.manualUpcomingCount()

        val restored = queue()
        restored.restore(saved, cursor, ShuffleScope.LIBRARY, manualCount)
        assertEquals(2, restored.manualUpcomingCount())
        assertEquals("b1", restored.next()?.id)
        assertEquals(1, restored.manualUpcomingCount())
        assertEquals("c1", restored.next()?.id)
        assertEquals(0, restored.manualUpcomingCount())
    }

    @Test fun shuffleAllPreservesItemsQueuedBeforeShuffleIsEnabled() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.OFF)
        queue.enqueue(tracks[3])
        queue.enqueue(tracks[5])
        assertEquals(listOf("b1", "c1", "a2", "a3", "b2", "nested1", "sibling"),
            queue.upcomingSnapshot().map { it.id })

        val first = queue.start(tracks, 0, ShuffleScope.LIBRARY, Random(91))
        assertNotNull(first)
        assertEquals(listOf("b1", "c1"), queue.upcomingSnapshot().take(2).map { it.id })
        assertEquals(false, queue.upcomingSnapshot().drop(2)
            .any { it.id == "b1" || it.id == "c1" })
    }

    @Test fun shuffleNeverRepeatsAQueuedTrackAsTheRandomCurrentTrack() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.OFF)
        queue.enqueue(tracks[3])
        queue.enqueue(tracks[5])

        val current = queue.start(tracks, 0, ShuffleScope.LIBRARY, Random(91))!!
        assertNotEquals("b1", current.id)
        assertNotEquals("c1", current.id)
        assertEquals(listOf("b1", "c1"), queue.upcomingSnapshot().take(2).map { it.id })
        assertEquals(tracks.size, queue.snapshot().map { it.id }.toSet().size)
    }

    @Test fun previousFromAutomaticTrackDoesNotReclassifyHistoryAsManual() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.LIBRARY, Random(7))
        val first = queue.current()!!
        val manualA = tracks.first { it.id != first.id }
        val manualB = tracks.first { it.id != first.id && it.id != manualA.id }
        queue.enqueue(manualA)
        queue.enqueue(manualB)

        assertEquals(manualA.id, queue.next()?.id)
        assertEquals(manualB.id, queue.next()?.id)
        assertNotNull(queue.next())
        assertEquals(0, queue.manualUpcomingCount())

        assertEquals(manualB.id, queue.previous()?.id)
        assertEquals(0, queue.manualUpcomingCount())
        assertEquals(manualA.id, queue.previous()?.id)
        assertEquals(1, queue.manualUpcomingCount())
        assertEquals(manualB.id, queue.next()?.id)
        assertEquals(0, queue.manualUpcomingCount())
    }

    @Test fun folderShuffleIncludesNestedTracksAndExcludesSiblingFolders() {
        val queue = queue()
        val first = queue.startFolder(tracks, "Playlist A", shuffle = true, random = Random(9))

        val expected = tracks.filter {
            it.folder == "Playlist A" || it.folder.startsWith("Playlist A/")
        }.map { it.id }.toSet()
        val actual = queue.snapshot().map { it.id }

        assertNotNull(first)
        assertEquals(expected, actual.toSet())
        assertEquals(expected.size, actual.size)
        assertEquals(false, actual.contains("sibling"))
        assertEquals(ShuffleScope.FOLDER, queue.shuffleScope)
    }

    @Test fun folderShuffleDoesNotAlwaysPinFirstScannedTrack() {
        val folderTracks = tracks.filter { it.folder == "Playlist A" }
        val firstIds = (0 until 20).map { seed ->
            queue().startFolder(folderTracks, "Playlist A", true, Random(seed))!!.id
        }.toSet()

        assertNotEquals(setOf(folderTracks.first().id), firstIds)
    }

    @Test fun normalFolderPlaybackKeepsScanOrder() {
        val queue = queue()
        val first = queue.startFolder(tracks, "Playlist A", shuffle = false)

        assertEquals("a1", first?.id)
        assertEquals(listOf("a1", "a2", "a3", "nested1"),
            queue.snapshot().map { it.id })
        assertEquals(ShuffleScope.OFF, queue.shuffleScope)
    }
    @Test fun enqueueAppendsAfterCurrentAndExistingUpcomingTracks() {
        val queue = queue()
        queue.start(tracks, 1, ShuffleScope.OFF)
        queue.enqueue(tracks[5])
        assertEquals(listOf("c1", "a3", "b1", "b2", "nested1", "sibling"),
            queue.upcomingSnapshot().map { it.id })
        assertEquals(listOf("c1"), queue.manualUpcomingSnapshot().map { it.id })
    }

    @Test fun explicitQueueCanBeRemovedAndReorderedWithoutChangingCurrentTrack() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.OFF)
        queue.enqueue(tracks[5])
        queue.enqueue(tracks[7])
        assertEquals("a1", queue.current()?.id)
        assertEquals(true, queue.moveUpcoming(1, 0))
        assertEquals(listOf("sibling", "c1"), queue.manualUpcomingSnapshot().map { it.id })
        assertEquals("c1", queue.removeUpcoming(1)?.id)
        assertEquals(listOf("sibling"), queue.manualUpcomingSnapshot().map { it.id })
        assertEquals(listOf("sibling", "a2", "a3", "b1", "b2", "c1", "nested1"),
            queue.upcomingSnapshot().map { it.id })
        assertEquals("a1", queue.current()?.id)
    }

    @Test fun removingMultipleQueuedTracksRestoresAutomaticOrder() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.OFF)
        queue.enqueue(tracks[5])
        queue.enqueue(tracks[7])

        assertEquals("c1", queue.removeUpcoming(0)?.id)
        assertEquals("sibling", queue.removeUpcoming(0)?.id)
        assertEquals(listOf("a2", "a3", "b1", "b2", "c1", "nested1", "sibling"),
            queue.upcomingSnapshot().map { it.id })
    }

    @Test fun queueCanBeBuiltBeforePlaybackStarts() {
        val queue = queue()
        queue.enqueue(tracks[3])
        queue.enqueue(tracks[4])
        assertEquals(listOf("b1", "b2"), queue.upcomingSnapshot().map { it.id })
        assertEquals("b1", queue.removeUpcoming(0)?.id)
        assertEquals(listOf("b2"), queue.upcomingSnapshot().map { it.id })
    }


    @Test fun manualQueuePlaysBeforeAutomaticTracksInNormalPlayback() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.OFF)
        queue.enqueue(tracks[5])
        queue.enqueue(tracks[3])
        assertEquals(listOf("c1", "b1"), queue.manualUpcomingSnapshot().map { it.id })
        assertEquals("c1", queue.next()?.id)
        assertEquals("b1", queue.next()?.id)
        assertEquals("a2", queue.next()?.id)
        assertEquals(emptyList<String>(), queue.manualUpcomingSnapshot().map { it.id })
    }

    @Test fun queueUiContainsOnlyExplicitlyAddedTracks() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.OFF)
        assertEquals(emptyList<String>(), queue.manualUpcomingSnapshot().map { it.id })
        queue.enqueue(tracks[5])
        assertEquals(listOf("c1"), queue.manualUpcomingSnapshot().map { it.id })
    }

    @Test fun explicitQueueCanBeReorderedAndRemovedWithoutTouchingAutomaticOrder() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.OFF)
        queue.enqueue(tracks[5])
        queue.enqueue(tracks[3])
        assertEquals(true, queue.moveUpcoming(1, 0))
        assertEquals(listOf("b1", "c1"), queue.manualUpcomingSnapshot().map { it.id })
        assertEquals("c1", queue.removeUpcoming(1)?.id)
        assertEquals(listOf("b1"), queue.manualUpcomingSnapshot().map { it.id })
        assertEquals("b1", queue.next()?.id)
        assertEquals("a2", queue.next()?.id)
    }

    @Test fun shuffleQueueResumesTheOriginalShuffledSequenceAfterManualTracks() {
        val queue = queue()
        queue.start(tracks, 0, ShuffleScope.LIBRARY, Random(137))
        val first = queue.current()!!.id
        val manual = tracks.first { it.id != first }
        val automaticRemainder = queue.upcomingSnapshot().map { it.id }.filterNot { it == manual.id }
        queue.enqueue(manual)
        assertEquals(listOf(manual.id), queue.manualUpcomingSnapshot().map { it.id })
        assertEquals(manual.id, queue.next()?.id)
        assertEquals(emptyList<String>(), queue.manualUpcomingSnapshot().map { it.id })
        assertEquals(automaticRemainder, queue.upcomingSnapshot().map { it.id })
    }

}
