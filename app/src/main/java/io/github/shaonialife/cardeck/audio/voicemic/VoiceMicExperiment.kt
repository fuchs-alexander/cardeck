package io.github.shaonialife.cardeck.audio.voicemic

import android.net.Network
import android.os.SystemClock
import io.github.shaonialife.cardeck.airplay.AirPlayLink
import io.github.shaonialife.cardeck.input.AssistantVoicePresence
import io.github.shaonialife.cardeck.input.AssistantVoiceTask
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/** One connection snapshot; no global audio, UI, app-op or microphone-routing changes. */
internal class VoiceMicExperiment(
    private val files: File,
    private val session: Long,
    private val client: AirPlayLink,
    private val network: Network,
    private val active: () -> Boolean,
    private val presence: (AssistantVoiceTask) -> AssistantVoicePresence,
    private val fallback: () -> Boolean,
    private val log: (String) -> Unit,
) : AutoCloseable {
    private val lease = VoiceMicOwnership(session)
    private val speech = VoiceMicSpeech(active, { presence(it) == AssistantVoicePresence.PRESENT }, ::open)

    fun voiceStarted(task: AssistantVoiceTask?) = speech.voiceStarted(task)

    fun endCurrent() = speech.endCurrent()

    private fun open(
        generation: Long,
        task: AssistantVoiceTask,
    ): AutoCloseable {
        if (!lease.start(session, generation)) return AutoCloseable {}
        val id = client.reserveVoiceMicId()
        if (id == null) {
            log("HUMIC: unavailable connection-ID/Main100 ownership")
            lease.finish(session, generation)
            return AutoCloseable {}
        }
        val worker =
            VoiceMicWorker(
                open = {
                    check(active())
                    check(presence(task) == AssistantVoicePresence.PRESENT)
                    val host = checkNotNull(client.activeHost)
                    val secret = checkNotNull(client.lastKeys?.sharedSecret)
                    VoiceMicResources.open(
                        files,
                        network,
                        InetAddress.getByName(host),
                        secret,
                        id,
                        session,
                        generation,
                        active,
                        { presence(task) },
                        log,
                    )
                },
                setup = { port, attempted ->
                    val tx = VoiceMicTransaction(id, port)
                    if (presence(task) != AssistantVoicePresence.PRESENT) {
                        false
                    } else {
                        client.setupVoiceMic(tx, active) {
                            lease.requestAttempted(session, generation)
                            attempted()
                        }
                    }
                },
                fallback = {
                    lease.fallback(session, generation) {
                        // Losing the network/run predicate does not revoke the remote
                        // cleanup obligation. The host checks captured session+client
                        // ownership atomically, independently of this receive predicate.
                        log(
                            "HUMIC: global-retention-fallback session=$session speech=$generation; interrupts video/music; HU reconnect not guaranteed",
                        )
                        val stopped = fallback()
                        log("HUMIC: global-retention-fallback control-session-closed=$stopped (not reconnect evidence)")
                        stopped
                    }
                },
                log = log,
                ended = { lease.finish(session, generation) },
            )
        log("HUMIC: own-voice session=$session speech=$generation (Claude still uses phone microphone)")
        worker.start()
        return worker
    }

    override fun close() {
        lease.retire()
        speech.close()
    }

    companion object {
        fun readProperty(): String =
            Class
                .forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
                .invoke(null, "debug.cardeck.voice_mic_probe") as? String ?: ""
    }
}

/** All work/release except socket-unblock stays on the probe worker. */
private class VoiceMicResources(
    private val socket: DatagramSocket,
    private val peer: InetAddress,
    private val packets: VoiceMicPackets,
    private val decoder: VoiceMicDecoder,
    private val wav: VoiceMicWav,
    private val active: () -> Boolean,
    private val presence: () -> AssistantVoicePresence,
    private val log: (String) -> Unit,
    private val stats: PcmStats,
) : VoiceMicWorker.Resources {
    override val port: Int get() = socket.localPort
    private val started = SystemClock.elapsedRealtime()

    override fun run(running: () -> Boolean) {
        val endProof = VoiceMicSpeech.EndProof()
        var observed = started
        var firstTs: Long? = null
        val bytes = ByteArray(VoiceMicPackets.MAX_PACKET + 1)
        val packet = DatagramPacket(bytes, bytes.size)
        while (running() && active() && SystemClock.elapsedRealtime() - started < 60_000) {
            val now = SystemClock.elapsedRealtime()
            val units =
                try {
                    packet.length = bytes.size
                    socket.receive(packet)
                    packets.accept(bytes.copyOf(packet.length), packet.address == peer && active(), now).orEmpty()
                } catch (_: SocketTimeoutException) {
                    packets.flush(now)
                }
            for (unit in units) {
                try {
                    if (firstTs == null) firstTs = unit.timestamp
                    val samples = (unit.timestamp - firstTs!!) and 0xffffffffL
                    decoder.decode(unit, samples * 1_000_000L / 24000L)
                } finally {
                    unit.bytes.fill(0)
                }
            }
            if (now - observed >= 1000) {
                observed = now
                log(
                    "HUMIC: authenticated-packets=${packets.authenticated} auth-errors=${packets.authErrors} drops=${packets.dropped} decoded-PCM-frames=${wav.pcmBytes / 2} peak=${stats.peak} rms=${stats.rms()}",
                )
                stats.reset()
                val voice = presence()
                if (voice == AssistantVoicePresence.CHANGED) {
                    log("HUMIC: voice-ownership-changed")
                    break
                }
                if (endProof.observe(voice)) {
                    log("HUMIC: own-voice-ended")
                    break
                }
            }
        }
        if (SystemClock.elapsedRealtime() - started >= 60_000) log("HUMIC: duration-limit")
    }

    override fun unblock() = socket.close()

    override fun close() {
        socket.close()
        try {
            decoder.close()
        } finally {
            try {
                wav.close()
                log("HUMIC: WAV-finalized path=voice-mic-probe/${wav.file.name} pcm-frames=${wav.pcmBytes / 2} (not BMW speech evidence)")
            } finally {
                packets.close()
            }
        }
    }

    companion object {
        fun open(
            files: File,
            network: Network,
            peer: InetAddress,
            secret: ByteArray,
            id: Long,
            session: Long,
            speech: Long,
            active: () -> Boolean,
            presence: () -> AssistantVoicePresence,
            log: (String) -> Unit,
        ): VoiceMicResources {
            val socket = DatagramSocket(null)
            var wav: VoiceMicWav? = null
            var decoder: VoiceMicDecoder? = null
            var packets: VoiceMicPackets? = null
            try {
                network.bindSocket(socket)
                socket.bind(InetSocketAddress(0))
                socket.soTimeout = 50
                socket.receiveBufferSize = 64 * 1024
                wav = VoiceMicWav.create(File(files, "voice-mic-probe"), "s${session}_v${speech}_${UUID.randomUUID()}")
                val sink = wav
                val stats = PcmStats()
                decoder =
                    VoiceMicDecoder { pcm ->
                        try {
                            sink.write(pcm)
                            stats.add(pcm)
                        } finally {
                            pcm.fill(0)
                        }
                    }
                val key = VoiceMicPackets.inputKey(secret, id)
                try {
                    packets = VoiceMicPackets(key)
                } finally {
                    key.fill(0)
                }
                return VoiceMicResources(socket, peer, packets, decoder, wav, active, presence, log, stats)
            } catch (error: Exception) {
                socket.close()
                runCatching { decoder?.close() }
                runCatching { wav?.close() }
                packets?.close()
                throw error
            }
        }
    }
}

private class PcmStats {
    var peak = 0
    private var sum = 0.0
    private var samples = 0

    fun add(pcm: ByteArray) {
        var i = 0
        while (i < pcm.size) {
            val sample = ((pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)).toShort().toInt()
            peak = maxOf(peak, abs(sample))
            sum += sample.toDouble() * sample
            samples++
            i += 2
        }
    }

    fun rms(): Int = if (samples == 0) 0 else sqrt(sum / samples).toInt()

    fun reset() {
        peak = 0
        sum = 0.0
        samples = 0
    }
}
