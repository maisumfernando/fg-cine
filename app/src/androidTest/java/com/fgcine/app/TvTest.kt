package com.fgcine.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fgcine.core.monitor.Greeting
import com.fgcine.core.monitor.Meeting
import com.fgcine.core.monitor.Note
import com.fgcine.core.monitor.Parcel
import com.fgcine.core.monitor.Peer
import com.fgcine.core.monitor.TvLink
import com.fgcine.feature.video.CameraMode
import com.fgcine.feature.video.CameraPanel
import com.fgcine.feature.video.TvStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs

/** O FG Cine com uma TV de mentira na mesma rede: achar, autorizar, ver a imagem, gravar pelo controle e reconhecer de novo. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class TvTest : NaTela() {
    /** O lado da TV, reduzido ao que o teste confere. */
    private class FakeTv(context: Context) {
        val me = Peer("tv-de-teste", "TV da sala")
        val secrets = ConcurrentHashMap<String, ByteArray>()
        val meetings = LinkedBlockingQueue<Meeting>()
        val notes = LinkedBlockingQueue<Note>()
        val pictures = LinkedBlockingQueue<Picture>(4)
        val frames = AtomicInteger()
        val sounds = AtomicInteger()
        @Volatile var size = 0 to 0
        @Volatile var talking: Meeting? = null

        /** Ler os pontos de um quadro demora no emulador; fora das conferências, eles só são decodificados. */
        @Volatile var looking = false
        private val server = ServerSocket().apply { reuseAddress = true; receiveBufferSize = TvLink.RECEIVE_ROOM; bind(InetSocketAddress(0)) }
        private val ear = DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(TvLink.PORT)) }
        private val services = context.getSystemService(NsdManager::class.java)
        private val sign = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) { Log.i(TAG, "anúncio recusado: $code") }
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
            override fun onServiceRegistered(info: NsdServiceInfo) { Log.i(TAG, "anunciada como ${info.serviceName}") }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        }

        init {
            thread(isDaemon = true) { runCatching { while (true) { val socket = server.accept(); thread(isDaemon = true) { runCatching { talk(Greeting.asTv(socket, me) { secrets[it] }) }.onFailure { Log.i(TAG, "conversa encerrada: $it") } } } } }
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val packet = DatagramPacket(ByteArray(64), 64)
                        ear.receive(packet)
                        if (String(packet.data, 0, packet.length) != TvLink.CALL) continue
                        val answer = TvLink.answer(me, server.localPort).toByteArray()
                        ear.send(DatagramPacket(answer, answer.size, packet.socketAddress))
                    }
                }
            }
            services.registerService(NsdServiceInfo().apply { serviceName = "FG de teste"; serviceType = TvLink.SERVICE; port = server.localPort; setAttribute("id", me.id); setAttribute("name", me.name) }, NsdManager.PROTOCOL_DNS_SD, sign)
        }

        private fun talk(meeting: Meeting) {
            talking = meeting
            meetings += meeting
            meeting.wire.patience(60_000)
            // Como a TV de verdade: um sinal de vida a cada dois segundos, senão o celular desiste da conversa.
            thread(isDaemon = true) { runCatching { while (talking === meeting) { meeting.wire.send(Note("ping")); Thread.sleep(2_000) } } }
            var decoder: Decoder? = null
            try {
                while (true) {
                    val packet = meeting.wire.receive()
                    when (packet.type) {
                        Parcel.NOTE -> packet.note().let { if (it.kind != "pong") { Log.i(TAG, "recado: $it".take(160)); notes += it } }
                        Parcel.SETUP -> packet.buffer().let { b ->
                            size = b.short.toInt() to b.short.toInt()
                            Log.i(TAG, "vídeo de ${size.first} por ${size.second}, cabeçalhos com ${b.remaining()} bytes")
                            decoder?.close()
                            decoder = Decoder(size.first, size.second, b, { looking }) { picture -> if (!pictures.offer(picture)) { pictures.poll(); pictures.offer(picture) } }
                        }
                        Parcel.FRAME -> packet.buffer().let { b ->
                            frames.incrementAndGet().let { if (it == 1 || it % 60 == 0) Log.i(TAG, "quadro $it, ${packet.size / 1024} kB") }
                            b.get()
                            decoder?.feed(b.long, b.slice())
                        }
                        Parcel.SOUND -> sounds.incrementAndGet()
                    }
                }
            } finally {
                decoder?.close()
                if (talking === meeting) talking = null
            }
        }

        fun say(kind: String, vararg fields: Pair<String, Any?>) = checkNotNull(talking) { "Ninguém na linha" }.wire.send(Note.of(kind, *fields))

        fun close() {
            runCatching { services.unregisterService(sign) }
            server.close()
            ear.close()
            talking?.wire?.close()
        }
    }

    class Picture(val bitmap: Bitmap, val colour: Float, val light: Float) {
        /** A diferença média, ponto a ponto, para outra imagem ou para o espelho dela. */
        fun unlike(other: Picture, flip: Boolean): Float {
            if (bitmap.width != other.bitmap.width || bitmap.height != other.bitmap.height) return Float.MAX_VALUE
            var sum = 0f
            for (y in 0 until 30) for (x in 0 until 30) {
                val px = (x + 0.5f) * bitmap.width / 30
                val py = ((y + 0.5f) * bitmap.height / 30).toInt()
                sum += abs(Color.green(bitmap.getPixel(px.toInt(), py)) - Color.green(other.bitmap.getPixel((if (flip) bitmap.width - 1 - px else px).toInt(), py)))
            }
            return sum / 900
        }
    }

    /** Decodifica como a TV faria, mas devolve os pontos em vez de mostrá-los. */
    private class Decoder(width: Int, height: Int, headers: ByteBuffer, private val looking: () -> Boolean, private val onPicture: (Picture) -> Unit) {
        // O decodificador do emulador que usa a placa de vídeo do computador não devolve os pontos: serve o do próprio Android.
        private val codec = runCatching { MediaCodec.createByCodecName("c2.android.avc.decoder") }.getOrElse { MediaCodec.createDecoderByType("video/avc") }.apply {
            configure(MediaFormat.createVideoFormat("video/avc", width, height).apply { setByteBuffer("csd-0", ByteBuffer.allocateDirect(headers.remaining()).apply { put(headers); flip() }); setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) }, null, null, 0)
            start()
        }

        fun feed(timeUs: Long, data: ByteBuffer) {
            val index = codec.dequeueInputBuffer(200_000)
            if (index >= 0) {
                val size = data.remaining()
                checkNotNull(codec.getInputBuffer(index)).put(data)
                codec.queueInputBuffer(index, 0, size, timeUs, 0)
            }
            val info = MediaCodec.BufferInfo()
            while (true) {
                val out = codec.dequeueOutputBuffer(info, 0)
                if (out < 0) { if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue else break }
                if (looking()) codec.getOutputImage(out)?.use { onPicture(picture(it)) }
                codec.releaseOutputBuffer(out, false)
            }
        }

        private fun picture(image: Image): Picture {
            val crop = image.cropRect
            val w = crop.width() / 4
            val h = crop.height() / 4
            val pixels = IntArray(w * h)
            var colour = 0f
            var light = 0f
            val planes = image.planes
            val bytes = Array(3) { i -> planes[i].buffer.let { b -> ByteArray(b.remaining()).also { b.duplicate().get(it) } } }
            val rows = IntArray(3) { planes[it].rowStride }
            val steps = IntArray(3) { planes[it].pixelStride }
            fun plane(i: Int, x: Int, y: Int) = bytes[i][y * rows[i] + x * steps[i]].toInt() and 0xFF
            for (y in 0 until h) for (x in 0 until w) {
                val l = (plane(0, x * 4, y * 4) - 16) * 1.164f
                val u = plane(1, x * 2, y * 2) - 128
                val v = plane(2, x * 2, y * 2) - 128
                colour += abs(u) + abs(v)
                light += l
                fun c(value: Float) = value.toInt().coerceIn(0, 255)
                pixels[y * w + x] = Color.rgb(c(l + 1.793f * v), c(l - 0.213f * u - 0.533f * v), c(l + 2.112f * u))
            }
            return Picture(Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888), colour / pixels.size, light / pixels.size)
        }

        fun close() { runCatching { codec.stop() }; codec.release() }
    }

    private fun <T : Any> until(what: String, limitMs: Long = 12_000, get: () -> T?): T {
        val end = System.currentTimeMillis() + limitMs
        while (System.currentTimeMillis() < end) {
            get()?.let { return it }
            Thread.sleep(60)
        }
        throw AssertionError("Não aconteceu a tempo: $what")
    }

    private fun picture(tv: FakeTv, what: String, accepts: (Picture) -> Boolean = { true }): Picture {
        tv.pictures.clear()
        tv.looking = true
        try {
            return until("imagem $what", 20_000) { tv.pictures.poll(200, TimeUnit.MILLISECONDS)?.takeIf(accepts) }
        } finally {
            tv.looking = false
        }
    }

    private fun keep(name: String, picture: Picture) = File(folder, "tv_$name.png").outputStream().use { picture.bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }

    @Test
    fun a_imagemNaTv() {
        val tv = FakeTv(context)
        try {
            mode(CameraMode.VIDEO)
            ui { camera.open(CameraPanel.TV) }
            shot("t1_antes", 900)
            tap("Procurar a TV")
            until("a TV aparece na lista") { camera.tv.state.value.found.firstOrNull { it.peer.id == tv.me.id } }
            shot("t2_achou")
            tap("TV da sala")
            val meeting = until("a TV atende") { tv.meetings.poll() }
            assertTrue("na primeira vez ninguém se conhece", !meeting.trusted)
            assertEquals("pair", until("pedido de autorização") { tv.notes.poll() }.kind)
            assertEquals("as duas telas mostram o mesmo número", meeting.code, until("número na tela") { camera.tv.state.value.code })
            shot("t3_numero")
            tap("É o mesmo")
            assertEquals("accept", until("o sim do celular") { tv.notes.poll() }.kind)
            shot("t4_falta_a_tv")
            tv.secrets[meeting.peer.id] = meeting.secret
            tv.say("accept")
            until("autorizada") { camera.tv.state.value.step.takeIf { it == TvStep.READY } }
            shot("t5_conectada")

            tv.say("play", "tall" to true)
            val first = picture(tv, "em pé")
            keep("1_em_pe", first)
            assertEquals("em pé", 1080 to 1920, tv.size)
            assertTrue("a imagem não é preta (${first.light})", first.light > 8f)
            until("aviso de que a imagem está saindo") { true.takeIf { camera.tv.state.value.watching } }
            shot("t6_mostrando")
            ui { camera.closePanel() }
            shot("t7_icone_na_camera")

            // O ritmo, e o que a tela do celular mede enquanto a TV recebe.
            val before = tv.frames.get()
            Thread.sleep(4_000)
            Log.i(TAG, "quadros por segundo na TV: ${(tv.frames.get() - before) / 4.0}; na câmera: ${camera.telemetry.value.realFps}")

            // O look vale na TV na mesma hora.
            ui { camera.updatePrefs { it.copy(lookId = GRAY_LOOK, lookStrength = 1f) } }
            val gray = picture(tv, "sem cor") { it.colour < first.colour * 0.35f + 1.2f }
            keep("2_preto_e_branco", gray)
            Log.i(TAG, "cor: natural ${first.colour}, preto e branco ${gray.colour}")
            // A zebra e o realce de foco são só do visor.
            ui { camera.updatePrefs { it.copy(peaking = true, zebra = true, grid = true) } }
            Thread.sleep(900)
            keep("3_sem_ferramentas", picture(tv, "limpa"))
            ui { camera.updatePrefs { it.copy(peaking = false, zebra = false, grid = false, lookId = null) } }

            turn(90)
            until("deitada") { true.takeIf { tv.size == 1920 to 1080 } }
            keep("4_deitado", picture(tv, "deitada"))
            val straight = picture(tv, "deitada e firme")
            tv.say("mirror", "on" to true)
            keep("5_espelhada", picture(tv, "espelhada") { it.unlike(straight, flip = true) < it.unlike(straight, flip = false) * 0.5f })
            tv.say("mirror", "on" to false)
            turn(0)

            // Gravar pelo controle da TV, com a imagem saindo.
            tv.notes.clear()
            tv.say("record")
            until("gravando") { true.takeIf { camera.state.value.recording } }
            until("a TV sabe que está gravando") { tv.notes.poll()?.takeIf { it.kind == "state" && it.flag("rec") } }
            picture(tv, "durante a gravação")
            Thread.sleep(2_500)
            shot("t8_gravando", 0, still = false)
            tv.say("record")
            waitFree()
            Log.i(TAG, "aviso da gravação: ${camera.state.value.notice?.text}")
            assertTrue("a gravação foi salva", camera.state.value.latestCapture != null)

            tv.say("sound", "on" to true)
            until("som na TV") { true.takeIf { tv.sounds.get() > 10 } }
            tv.say("sound", "on" to false)
            until("som parado") { true.takeIf { !camera.tv.state.value.listening } }
            tv.say("stop")
            until("imagem parada") { true.takeIf { !camera.tv.state.value.watching } }

            // Fechar e abrir: a TV reconhece o celular sozinha, sem perguntar nada.
            tv.meetings.clear()
            ui { camera.tv.onBackground() }
            until("a TV percebe a saída") { true.takeIf { tv.talking == null } }
            val asked = System.currentTimeMillis()
            ui { camera.tv.onForeground() }
            val again = until("a TV reconhece") { tv.meetings.poll() }
            assertTrue("já se conheciam", again.trusted)
            Log.i(TAG, "reconhecida em ${System.currentTimeMillis() - asked} ms")
            until("conectada de novo") { camera.tv.state.value.step.takeIf { it == TvStep.READY } }
            assertNotNull(camera.tv.state.value.tv)

            ui { camera.tv.forget(tv.me.id) }
            until("esquecida") { true.takeIf { camera.tv.state.value.known.isEmpty() } }
        } finally {
            tv.close()
        }
    }

    @Test
    fun b_retratoNaTv() {
        val tv = FakeTv(context)
        try {
            ui { camera.tv.search() }
            val found = until("a TV aparece") { camera.tv.state.value.found.firstOrNull { it.peer.id == tv.me.id } }
            ui { camera.tv.choose(found) }
            val meeting = until("a TV atende") { tv.meetings.poll() }
            until("pedido") { tv.notes.poll() }
            tv.secrets[meeting.peer.id] = meeting.secret
            ui { camera.tv.confirm(true) }
            tv.say("accept")
            until("autorizada") { camera.tv.state.value.step.takeIf { it == TvStep.READY } }
            tv.say("play", "tall" to true)
            for ((i, mode) in listOf(CameraMode.FOTO, CameraMode.RETRATO, CameraMode.LENTA, CameraMode.PROMPTER).withIndex()) {
                mode(mode)
                Thread.sleep(1_500)
                keep("6_${i}_${mode.name.lowercase()}", picture(tv, mode.name))
                turn(90)
                until("deitada em $mode") { true.takeIf { tv.size.first > tv.size.second } }
                keep("7_${i}_${mode.name.lowercase()}_deitado", picture(tv, "${mode.name} deitado"))
                turn(0)
                until("em pé em $mode") { true.takeIf { tv.size.first < tv.size.second } }
            }
        } finally {
            tv.close()
            ui { camera.tv.disconnect() }
        }
    }

    private companion object {
        const val TAG = "FGCineTeste"
        const val GRAY_LOOK = "pb_classico"
    }
}
