package com.fgcine.core.monitor

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * O fio entre o FG Cine e o FG Launcher. Este arquivo é o mesmo nos dois aplicativos, só muda o pacote: quem mexer num
 * precisa mexer no outro.
 *
 * O celular liga para a TV pela rede da casa. Cada conversa começa com uma troca de chaves (ECDH na curva P-256) e, a
 * partir daí, tudo viaja cifrado (AES-256-GCM). Na primeira vez, os dois mostram o mesmo número de seis dígitos: se um
 * terceiro estivesse no meio, os números seriam diferentes. O celular se compromete com a chave dele antes de ver a da TV,
 * e por isso ninguém consegue procurar uma chave que dê o mesmo número. Depois do primeiro sim, os dois guardam um segredo
 * e se reconhecem sozinhos.
 */

/** Os números combinados entre os dois aplicativos. */
object TvLink {
    const val VERSION = 1
    const val PORT = 8767
    const val SERVICE = "_fglauncher._tcp"

    /** Quanto pode ficar guardado na saída do celular e na entrada da TV: juntos, uns dois décimos de segundo de imagem. */
    const val SEND_ROOM = 64 * 1024
    const val RECEIVE_ROOM = 128 * 1024

    /** A pergunta que o celular grita na rede e o começo da resposta da TV. */
    const val CALL = "FGCINE1?"
    const val ANSWER = "FGTV1"

    fun answer(tv: Peer, port: Int): String = "$ANSWER\t${tv.id}\t$port\t${tv.name}"

    fun readAnswer(text: String): Pair<Peer, Int>? {
        val parts = text.split('\t')
        if (parts.size < 4 || parts[0] != ANSWER) return null
        return Peer(parts[1].take(64), parts[3].take(60)) to (parts[2].toIntOrNull()?.takeIf { it in 1..65_535 } ?: return null)
    }

    fun newId(): String = ByteArray(8).also { SecureRandom().nextBytes(it) }.hex()
}

/** Um endereço da própria rede: é só com eles que os dois aplicativos conversam. */
fun InetAddress.atHome(): Boolean = isSiteLocalAddress || isLinkLocalAddress || isLoopbackAddress || (address.size == 16 && address[0].toInt() and 0xFE == 0xFC)

/** Um dos lados: um nome para as pessoas e um número sorteado na instalação. */
data class Peer(val id: String, val name: String)

/** Um recado curto: um tipo e campos de texto. */
class Note(val kind: String, private val fields: Map<String, String> = emptyMap()) {
    operator fun get(name: String): String? = fields[name]
    fun int(name: String, otherwise: Int = 0): Int = fields[name]?.toIntOrNull() ?: otherwise
    fun long(name: String, otherwise: Long = 0L): Long = fields[name]?.toLongOrNull() ?: otherwise
    fun flag(name: String): Boolean = fields[name] == "1"

    fun encode(): ByteArray = buildString {
        append(escape(kind))
        fields.forEach { (name, value) -> append('\n').append(escape(name)).append('\t').append(escape(value)) }
    }.toByteArray()

    override fun equals(other: Any?): Boolean = other is Note && other.kind == kind && other.fields == fields
    override fun hashCode(): Int = kind.hashCode() * 31 + fields.hashCode()
    override fun toString(): String = "$kind $fields"

    companion object {
        fun of(kind: String, vararg fields: Pair<String, Any?>): Note = Note(kind, fields.filter { it.second != null }.associate { (name, value) -> name to if (value is Boolean) (if (value) "1" else "0") else value.toString() })

        fun decode(bytes: ByteArray, from: Int = 0, count: Int = bytes.size - from): Note {
            val lines = String(bytes, from, count).split('\n')
            return Note(unescape(lines[0]), lines.drop(1).mapNotNull { line -> line.indexOf('\t').takeIf { it > 0 }?.let { unescape(line.take(it)) to unescape(line.drop(it + 1)) } }.toMap())
        }

        private fun escape(text: String) = text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")

        private fun unescape(text: String): String {
            if ('\\' !in text) return text
            val out = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i++]
                if (c != '\\' || i >= text.length) out.append(c) else when (val next = text[i++]) { 'n' -> out.append('\n'); 't' -> out.append('\t'); else -> out.append(next) }
            }
            return out.toString()
        }
    }
}

/** O que viaja no fio. */
object Parcel {
    /** Um [Note]. */
    const val NOTE = 1

    /** Como abrir o vídeo: largura, altura e os cabeçalhos do H.264. */
    const val SETUP = 2

    /** Um quadro: inteiro ou não, o instante em microssegundos e o H.264. */
    const val FRAME = 3

    /** Som: PCM de 16 bits, estéreo, 48 kHz. */
    const val SOUND = 4

    const val SOUND_RATE = 48_000

    fun setup(width: Int, height: Int, headers: ByteArray): ByteArray = ByteBuffer.allocate(4 + headers.size).putShort(width.toShort()).putShort(height.toShort()).put(headers).array()

    fun frame(key: Boolean, timeUs: Long, data: ByteBuffer): ByteArray = ByteBuffer.allocate(9 + data.remaining()).put(if (key) 1 else 0).putLong(timeUs).put(data).array()
}

/** Um pacote que chegou. O conteúdo começa em [at]. */
class Received(val type: Int, private val bytes: ByteArray, private val at: Int) {
    val size: Int get() = bytes.size - at
    fun note(): Note = Note.decode(bytes, at)
    fun buffer(): ByteBuffer = ByteBuffer.wrap(bytes, at, size).slice()
}

/** O outro lado não é quem diz ser, ou perdeu o segredo combinado. */
class WrongPeer(message: String) : IOException(message)

/** A conversa cifrada. Uma thread pode escrever enquanto outra lê. */
class TvWire internal constructor(private val socket: Socket, sendKey: ByteArray, receiveKey: ByteArray) : Closeable {
    private val out = socket.getOutputStream()
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 128 * 1024))
    private val sealing = Cipher.getInstance(CIPHER)
    private val opening = Cipher.getInstance(CIPHER)
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val receiveKey = SecretKeySpec(receiveKey, "AES")
    private var sent = 0L
    private var received = 0L
    private var plain = ByteArray(64 * 1024)
    private var packed = ByteArray(64 * 1024 + 32)

    fun send(note: Note) = send(Parcel.NOTE, note.encode())

    @Synchronized
    fun send(type: Int, content: ByteArray, count: Int = content.size) {
        val size = count + 1
        if (plain.size < size) {
            plain = ByteArray(size * 3 / 2)
            packed = ByteArray(plain.size + 32)
        }
        plain[0] = type.toByte()
        System.arraycopy(content, 0, plain, 1, count)
        sealing.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(TAG_BITS, nonce(sent++)))
        val length = sealing.doFinal(plain, 0, size, packed, 4)
        ByteBuffer.wrap(packed).putInt(length)
        out.write(packed, 0, 4 + length)
        out.flush()
    }

    /** Espera o próximo pacote. @throws IOException se a conversa acabou ou alguém mexeu nela. */
    fun receive(): Received {
        val length = input.readInt()
        if (length !in TAG_BITS / 8 + 1..MAX_PACKET) throw IOException("Pacote de tamanho impossível: $length")
        val sealed = ByteArray(length)
        input.readFully(sealed)
        opening.init(Cipher.DECRYPT_MODE, receiveKey, GCMParameterSpec(TAG_BITS, nonce(received++)))
        val content = try {
            opening.doFinal(sealed)
        } catch (e: GeneralSecurityException) {
            throw WrongPeer("O pacote não abriu com a chave combinada.")
        }
        if (content.isEmpty()) throw IOException("Pacote vazio")
        return Received(content[0].toInt(), content, 1)
    }

    /** Quanto tempo sem ouvir nada conta como conversa perdida. */
    fun patience(ms: Int) { socket.soTimeout = ms }

    override fun close() { runCatching { socket.close() } }

    private fun nonce(count: Long): ByteArray = ByteBuffer.allocate(12).putInt(0).putLong(count).array()

    private companion object {
        const val CIPHER = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val MAX_PACKET = 6 * 1024 * 1024
    }
}

/**
 * Duas pontas que acabaram de se conhecer.
 * @param trusted já tinham um segredo em comum: não é preciso perguntar nada a ninguém.
 * @param code o número que as duas telas mostram na primeira vez.
 * @param secret o que guardar se a pessoa confirmar.
 */
class Meeting(val wire: TvWire, val peer: Peer, val trusted: Boolean, val code: String, val secret: ByteArray)

/** O começo da conversa. As duas funções esperam pela rede: não chame da thread da tela. */
object Greeting {
    private const val PATIENCE_MS = 8_000
    private const val MAX_HELLO = 4_096
    private val random = SecureRandom()

    /** @param secretOf o segredo guardado para aquele aparelho, ou nulo se é a primeira vez. */
    fun asPhone(socket: Socket, me: Peer, secretOf: (String) -> ByteArray?): Meeting {
        prepare(socket)
        val keys = newKeys()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val first = Note.of("fgcine", "v" to TvLink.VERSION, "id" to me.id, "name" to me.name, "seal" to sha256(keys.public.encoded, salt).hex()).encode()
        write(socket, first)
        val second = read(socket)
        val tv = Note.decode(second)
        if (tv.kind != "fglauncher") throw IOException("Quem respondeu não é o FG Launcher.")
        val peer = Peer(tv["id"].orEmpty().take(64), tv["name"].orEmpty().take(60))
        val old = secretOf(peer.id)
        val trusted = old != null && tv.flag("known")
        val third = Note.of("open", "key" to keys.public.encoded.hex(), "salt" to salt.hex(), "known" to trusted).encode()
        write(socket, third)
        return meet(socket, keys, publicKey(tv["key"]), peer, if (trusted) old else null, first, second, third, phone = true)
    }

    fun asTv(socket: Socket, me: Peer, secretOf: (String) -> ByteArray?): Meeting {
        prepare(socket)
        val keys = newKeys()
        val first = read(socket)
        val phone = Note.decode(first)
        if (phone.kind != "fgcine") throw IOException("Quem chamou não é o FG Cine.")
        val peer = Peer(phone["id"].orEmpty().take(64), phone["name"].orEmpty().take(60))
        val old = secretOf(peer.id)
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val second = Note.of("fglauncher", "v" to TvLink.VERSION, "id" to me.id, "name" to me.name, "key" to keys.public.encoded.hex(), "salt" to salt.hex(), "known" to (old != null)).encode()
        write(socket, second)
        val third = read(socket)
        val open = Note.decode(third)
        val key = open["key"].orEmpty().unhex()
        if (!MessageDigest.isEqual(sha256(key, open["salt"].orEmpty().unhex()), phone["seal"].orEmpty().unhex())) throw WrongPeer("O celular trocou de chave no meio da apresentação.")
        val trusted = old != null && open.flag("known")
        return meet(socket, keys, publicKey(open["key"]), peer, if (trusted) old else null, first, second, third, phone = false)
    }

    private fun meet(socket: Socket, mine: KeyPair, theirs: PublicKey, peer: Peer, old: ByteArray?, first: ByteArray, second: ByteArray, third: ByteArray, phone: Boolean): Meeting {
        val shared = KeyAgreement.getInstance("ECDH").run { init(mine.private); doPhase(theirs, true); generateSecret() }
        // Tudo o que foi dito até aqui entra na conta: mudar uma letra no caminho muda todas as chaves.
        val root = hmac(sha256(first, second, third), shared + (old ?: ByteArray(0)))
        fun derive(use: String) = hmac(root, "FG $use".toByteArray() + 1)
        val up = derive("celular para a TV")
        val down = derive("TV para o celular")
        val number = (ByteBuffer.wrap(derive("numero")).int and 0x7FFFFFFF) % 1_000_000
        val wire = TvWire(socket, if (phone) up else down, if (phone) down else up)
        // Cada lado prova que chegou às mesmas chaves antes de qualquer outra coisa.
        wire.send(Note("ok"))
        if (wire.receive().note().kind != "ok") throw WrongPeer("A apresentação não terminou.")
        return Meeting(wire, peer, old != null, String.format(Locale.ROOT, "%06d", number), derive("segredo"))
    }

    private fun prepare(socket: Socket) {
        socket.tcpNoDelay = true
        socket.soTimeout = PATIENCE_MS
        // O sistema guardaria megabytes à espera da rede, que chegariam atrasados. O que não cabe aqui, a fila do celular descarta.
        runCatching { socket.sendBufferSize = TvLink.SEND_ROOM }
    }

    private fun newKeys(): KeyPair = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }

    private fun publicKey(hex: String?): PublicKey = try {
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(hex.orEmpty().unhex()))
    } catch (e: GeneralSecurityException) {
        throw WrongPeer("A chave recebida não serve.")
    }

    private fun write(socket: Socket, content: ByteArray) {
        socket.getOutputStream().apply { write(ByteBuffer.allocate(4 + content.size).putInt(content.size).put(content).array()); flush() }
    }

    private fun read(socket: Socket): ByteArray {
        // Sem reserva: o que vier depois disto já é da conversa cifrada, e outra pessoa é quem lê.
        val input = socket.getInputStream()
        fun take(count: Int): ByteArray = ByteArray(count).also { bytes -> var at = 0; while (at < count) { val n = input.read(bytes, at, count - at); if (n < 0) throw EOFException("A conversa acabou."); at += n } }
        val size = ByteBuffer.wrap(take(4)).int
        if (size !in 1..MAX_HELLO) throw IOException("Apresentação de tamanho impossível: $size")
        return take(size)
    }
}

private fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
    parts.forEach { update(ByteBuffer.allocate(4).putInt(it.size).array()); update(it) }
    digest()
}

private fun hmac(key: ByteArray, content: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(content) }

fun ByteArray.hex(): String = joinToString("") { "%02x".format(Locale.ROOT, it) }

fun String.unhex(): ByteArray {
    if (length % 2 != 0 || any { it !in "0123456789abcdef" }) throw IOException("Texto que não é número: ${take(12)}")
    return ByteArray(length / 2) { (Character.digit(this[it * 2], 16) shl 4 or Character.digit(this[it * 2 + 1], 16)).toByte() }
}
