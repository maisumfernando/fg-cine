package com.fgcine.core.monitor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TvWireTest {
    private val phone = Peer("celular1", "Pura 80 Pro")
    private val tv = Peer("tv1", "TV da sala")

    private fun sockets(): Pair<Socket, Socket> = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
        val near = Socket(server.inetAddress, server.localPort)
        near to server.accept()
    }

    private fun meet(phoneSecret: ByteArray? = null, tvSecret: ByteArray? = null): Pair<Meeting, Meeting> {
        val (a, b) = sockets()
        val far = CompletableFuture.supplyAsync { Greeting.asTv(b, tv) { tvSecret } }
        val near = Greeting.asPhone(a, phone) { phoneSecret }
        return near to far.get(5, TimeUnit.SECONDS)
    }

    @Test fun naPrimeiraVezOsDoisMostramOMesmoNumero() {
        val (a, b) = meet()
        assertFalse(a.trusted)
        assertFalse(b.trusted)
        assertEquals(a.code, b.code)
        assertTrue(a.code.matches(Regex("\\d{6}")))
        assertEquals("TV da sala", a.peer.name)
        assertEquals("Pura 80 Pro", b.peer.name)
        assertArrayEquals(a.secret, b.secret)
    }

    @Test fun quemJaSeConheceNaoPerguntaNada() {
        val (first, _) = meet()
        val (a, b) = meet(first.secret, first.secret)
        assertTrue(a.trusted)
        assertTrue(b.trusted)
        assertNotEquals("cada conversa tem as próprias chaves", first.code, a.code)
    }

    @Test fun seUmLadoEsqueceuVoltaParaOComeco() {
        val (first, _) = meet()
        val (a, b) = meet(first.secret, null)
        assertFalse(a.trusted)
        assertFalse(b.trusted)
        assertEquals(a.code, b.code)
    }

    @Test fun segredoErradoNaoPassa() {
        val (first, _) = meet()
        val (other, _) = meet()
        val (a, b) = sockets()
        val far = CompletableFuture.supplyAsync { runCatching { Greeting.asTv(b, tv) { other.secret } }.exceptionOrNull().also { b.close() } }
        val near = runCatching { Greeting.asPhone(a, phone) { first.secret } }.exceptionOrNull()
        a.close()
        assertTrue("$near", near is IOException)
        assertTrue("${far.get(5, TimeUnit.SECONDS)}", far.get() is WrongPeer)
    }

    /** Alguém no meio do caminho, trocando as chaves dos dois lados: os números precisam sair diferentes. */
    @Test fun quemFicaNoMeioMudaONumero() {
        val (a, middleOfPhone) = sockets()
        val (middleOfTv, b) = sockets()
        val fakeTv = CompletableFuture.supplyAsync { Greeting.asTv(middleOfPhone, tv) { null } }
        val fakePhone = CompletableFuture.supplyAsync { Greeting.asPhone(middleOfTv, phone) { null } }
        val realTv = CompletableFuture.supplyAsync { Greeting.asTv(b, tv) { null } }
        val realPhone = Greeting.asPhone(a, phone) { null }
        assertNotEquals(realPhone.code, realTv.get(5, TimeUnit.SECONDS).code)
        fakeTv.get()
        fakePhone.get()
    }

    @Test fun osPacotesChegamInteiros() {
        val (a, b) = meet()
        val big = ByteArray(700_000) { (it * 31).toByte() }
        thread { a.wire.send(Parcel.FRAME, Parcel.frame(true, 123_456_789_012L, ByteBuffer.wrap(big))) ; a.wire.send(Note.of("state", "look" to "Noite\tazul\n\\ fim", "ready" to true, "ms" to 42)) }
        val frame = b.wire.receive()
        assertEquals(Parcel.FRAME, frame.type)
        val content = frame.buffer()
        assertEquals(1, content.get().toInt())
        assertEquals(123_456_789_012L, content.long)
        assertArrayEquals(big, ByteArray(content.remaining()).also { content.get(it) })
        val note = b.wire.receive().note()
        assertEquals("Noite\tazul\n\\ fim", note["look"])
        assertTrue(note.flag("ready"))
        assertEquals(42, note.int("ms"))
        b.wire.send(Note("play"))
        assertEquals("play", a.wire.receive().note().kind)
    }

    /** Um bit trocado no caminho derruba a conversa em vez de virar imagem errada. */
    @Test fun pacoteAdulteradoNaoAbre() {
        val (a, relayIn) = sockets()
        val (relayOut, b) = sockets()
        val hellos = java.util.concurrent.atomic.AtomicInteger()
        fun pump(from: InputStream, to: OutputStream, spoil: Boolean) = thread(isDaemon = true) {
            runCatching {
                val buffer = ByteArray(65_536)
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    if (spoil && hellos.get() == 1) buffer[n - 1] = (buffer[n - 1].toInt() xor 1).toByte()
                    to.write(buffer, 0, n)
                }
            }
        }
        pump(relayIn.getInputStream(), relayOut.getOutputStream(), spoil = true)
        pump(relayOut.getInputStream(), relayIn.getOutputStream(), spoil = false)
        val far = CompletableFuture.supplyAsync { Greeting.asTv(b, tv) { null } }
        val near = Greeting.asPhone(a, phone) { null }
        val meeting = far.get(5, TimeUnit.SECONDS)
        hellos.set(1)
        near.wire.send(Note("record"))
        try {
            meeting.wire.receive()
            fail("O pacote adulterado passou")
        } catch (e: WrongPeer) {
            // É o esperado.
        }
    }

    @Test fun soConversaComAparelhosDaCasa() {
        for (home in listOf("192.168.1.20", "10.0.0.5", "172.16.4.1", "169.254.1.1", "127.0.0.1", "fe80::1", "fd12:3456::1")) assertTrue(home, InetAddress.getByName(home).atHome())
        for (away in listOf("8.8.8.8", "172.32.0.1", "100.64.0.1", "2800:3f0::1")) assertFalse(away, InetAddress.getByName(away).atHome())
    }

    @Test fun aRespostaDaTvSeLe() {
        val (peer, port) = checkNotNull(TvLink.readAnswer(TvLink.answer(tv, 8767)))
        assertEquals(tv, peer)
        assertEquals(8767, port)
        assertEquals(null, TvLink.readAnswer("outra coisa"))
        assertEquals(null, TvLink.readAnswer("FGTV1\tx\t99999\tnome"))
    }

    @Test fun aFilaJogaForaOQueEnvelheceu() {
        val (a, b) = meet()
        var clock = 0L
        var asked = 0
        // A TV não lê: depois de encher o caminho, a fila começa a envelhecer.
        val outbox = Outbox(a.wire, { clock }, onBehind = { asked++ }, onLost = {})
        val block = ByteArray(4_000_000)
        assertFalse("sem quadro inteiro não começa", outbox.frame(ByteArray(10), key = false))
        assertTrue(outbox.frame(block, key = true))
        assertTrue(outbox.frame(block, key = false))
        assertTrue(outbox.frame(block, key = false))
        Thread.sleep(300)
        clock = 1_000
        assertFalse(outbox.frame(ByteArray(10), key = false))
        assertEquals(1, asked)
        assertEquals(1, outbox.takeCleaned())
        assertEquals(0, outbox.takeCleaned())
        assertTrue(outbox.frame(ByteArray(10), key = true))
        b.wire.close()
        outbox.finish()
    }
}
