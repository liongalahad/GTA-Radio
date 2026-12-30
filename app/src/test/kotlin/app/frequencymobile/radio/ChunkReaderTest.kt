package app.frequencymobile.radio

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class ChunkReaderTest {
    private fun block(start: Long, size: Int, init: Boolean = false) =
        AudioBlock(ByteArray(size) { (start + it).toByte() },start,init)

    @Test fun verifiesMediaAndStopsAfterFirstPayload() = runBlocking {
        flow {
            emit(block(0,4,true))
            emit(block(4,4))
            error("Verification should have stopped")
        }.verifyMedia()
    }
    @Test fun setupOnlyAndPayloadOnlyCannotPass() {
        for (data in listOf(block(0,4,true),block(4,4))) {
            assertThrows(IOException::class.java) { runBlocking { flowOf(data).verifyMedia() } }
        }
    }
    @Test fun partialReadsOverlapAndLimit() {
        val reader=ChunkReader(0,9,20,500) { flowOf(block(0,5,true),block(3,9)) }
        try {
            val dest=ByteArray(12)
            assertEquals(0,reader.read(dest,1,0))
            assertEquals(2,reader.read(dest,1,2))
            assertEquals(3,reader.read(dest,3,7))
            assertEquals(4,reader.read(dest,6,6))
            assertEquals(-1,reader.read(dest,0,1))
            assertArrayEquals(ByteArray(9){it.toByte()},dest.copyOfRange(1,10))
        } finally { reader.close() }
    }
    @Test fun seekUsesEstimatedTimeThenCorrectsByByte() {
        val times=mutableListOf<Long>()
        val reader=ChunkReader(2700,4,3600,3600000) { ms ->
            times.add(ms)
            flowOf(block(0,8,true),block(if(ms>2690000)2701 else 2698,10))
        }
        try {
            val dest=ByteArray(4)
            assertEquals(4,reader.read(dest,0,4))
            assertEquals(listOf(2695000L,2665000L),times)
            assertArrayEquals(block(2700,4).bytes,dest)
        } finally {reader.close()}
    }
    @Test fun missingRangeOrTruncationFails() {
        for (stream in listOf(flowOf(block(0,2),block(5,5)),flowOf(block(0,2)))) {
            val reader=ChunkReader(0,10,10,500){stream}
            try {
                val dest=ByteArray(10)
                assertEquals(2,reader.read(dest,0,10))
                assertThrows(IOException::class.java) {reader.read(dest,0,8)}
            } finally {reader.close()}
        }
    }
    @Test fun closingStationCancelsProducer() {
        val done=CountDownLatch(1)
        val reader=ChunkReader(0,-1,-1,0) { flow {
            try { emit(block(0,4)); awaitCancellation() } finally {done.countDown()}
        } }
        assertEquals(4,reader.read(ByteArray(4),0,4))
        reader.close()
        assertTrue(done.await(3,TimeUnit.SECONDS))
    }
}
