package io.github.wufei.yiqi.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WindowsAudioTest {

    private fun resolveSampleWav(): File =
        listOf(
            File("e2e/fixtures/sample-16k-mono.wav"),
            File("../e2e/fixtures/sample-16k-mono.wav"),
        ).firstOrNull { it.isFile }
            ?: error("Missing fixture sample-16k-mono.wav from workingDir=${File(".").absolutePath}")

    @Test
    fun `sample wav decodes pcm probes duration extracts 48-bar waveform and round-trips via writeWav`() {
        val wavFile = resolveSampleWav()
        val durationMs = WindowsAudio.probeDurationMs(wavFile)
        assertTrue(durationMs > 0L, "Expected positive duration for ${wavFile.absolutePath}, got $durationMs")

        val decoded = WindowsAudio.decodePcm(wavFile)
        assertNotNull(decoded, "decodePcm returned null for ${wavFile.absolutePath}")
        assertEquals(16000, decoded.sampleRate)
        assertEquals(1, decoded.channels)
        assertTrue(decoded.pcmBytes.isNotEmpty(), "Expected non-empty PCM bytes")
        assertTrue(decoded.durationMs > 0L, "Expected positive decoded duration")

        val waveform = WindowsAudio.extractWaveform(wavFile)
        assertEquals(WindowsAudio.WAVEFORM_BARS, waveform.size)
        assertTrue(waveform.all { it in 0f..1f }, "Waveform values out of [0, 1]: $waveform")
        assertTrue(waveform.any { it > 0f }, "Expected non-silent waveform bars")

        val tmpDir = File("build/test-tmp").apply { mkdirs() }
        val roundTripFile = File(tmpDir, "roundtrip-wav-${System.nanoTime()}.wav")
        try {
            WindowsAudio.writeWav(
                pcmBytes = decoded.pcmBytes,
                sampleRate = decoded.sampleRate,
                channels = decoded.channels,
                outFile = roundTripFile,
            )
            assertTrue(roundTripFile.isFile && roundTripFile.length() == 44L + decoded.pcmBytes.size)
            assertEquals(durationMs, WindowsAudio.probeDurationMs(roundTripFile))

            val reDecoded = WindowsAudio.decodePcm(roundTripFile)
            assertNotNull(reDecoded)
            assertEquals(decoded.sampleRate, reDecoded.sampleRate)
            assertEquals(decoded.channels, reDecoded.channels)
            assertEquals(decoded.pcmBytes.size, reDecoded.pcmBytes.size)

            val reWaveform = WindowsAudio.extractWaveform(roundTripFile)
            assertEquals(WindowsAudio.WAVEFORM_BARS, reWaveform.size)
            assertTrue(reWaveform.all { it in 0f..1f })
        } finally {
            roundTripFile.delete()
        }
    }

    @Test
    fun `m4a fixture decodes via Windows Media Foundation probes duration extracts waveform and writes wav`() {
        val isWindows = System.getProperty("os.name").orEmpty().contains("Windows", ignoreCase = true)
        assertTrue(isWindows, "WindowsAudioTest requires Windows Media Foundation")

        val tmpDir = File("build/test-tmp").apply { mkdirs() }
        val m4aFile = File(tmpDir, "test-tone-${System.nanoTime()}.m4a")
        val wavOut = File(tmpDir, "m4a-roundtrip-${System.nanoTime()}.wav")
        try {
            val stream = requireNotNull(WindowsAudioTest::class.java.getResourceAsStream("/test-tone.m4a")) {
                "Classpath resource /test-tone.m4a not found"
            }
            stream.use { input ->
                m4aFile.outputStream().use { output -> input.copyTo(output) }
            }
            assertTrue(m4aFile.isFile && m4aFile.length() > 0L)

            val durationMs = WindowsAudio.probeDurationMs(m4aFile)
            assertTrue(durationMs > 0L, "Expected positive duration for test-tone.m4a, got $durationMs")

            val decoded = WindowsAudio.decodePcm(m4aFile)
            assertNotNull(decoded, "Windows Media Foundation failed to decode test-tone.m4a")
            assertTrue(decoded.sampleRate > 0)
            assertTrue(decoded.channels >= 1)
            assertTrue(decoded.pcmBytes.isNotEmpty(), "Decoded .m4a PCM bytes must be non-empty")
            assertTrue(decoded.durationMs > 0L)

            val waveform = WindowsAudio.extractWaveform(m4aFile)
            assertEquals(WindowsAudio.WAVEFORM_BARS, waveform.size)
            assertTrue(waveform.all { it in 0f..1f }, "Waveform values out of [0, 1]: $waveform")

            WindowsAudio.writeWav(
                pcmBytes = decoded.pcmBytes,
                sampleRate = decoded.sampleRate,
                channels = decoded.channels,
                outFile = wavOut,
            )
            assertTrue(wavOut.isFile && wavOut.length() == 44L + decoded.pcmBytes.size)
            assertTrue(WindowsAudio.probeDurationMs(wavOut) > 0L)
            val wavWaveform = WindowsAudio.extractWaveform(wavOut)
            assertEquals(WindowsAudio.WAVEFORM_BARS, wavWaveform.size)
            assertTrue(wavWaveform.all { it in 0f..1f })
        } finally {
            m4aFile.delete()
            wavOut.delete()
        }
    }
}
