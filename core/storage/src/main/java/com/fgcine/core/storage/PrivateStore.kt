package com.fgcine.core.storage

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File

/**
 * O álbum privado do FG Cine: arquivos dentro da pasta do app, fora da galeria do celular (com .nomedia),
 * em `private_media/<álbum>/{Videos,Fotos}`. É a mesma pasta das versões 0.4.1 e 0.4.2, para nada gravado
 * nelas sumir. Não é cofre com senha: desinstalar o app ou limpar os dados dele apaga os privados.
 *
 * Nada aqui fica pela metade: tudo é escrito num arquivo oculto `.nome.pending` e só ganha o nome final
 * depois de conferido.
 */
class PrivateStore(private val context: Context) {
    /** As pastas possíveis: a do armazenamento do app (principal) e a interna (reserva, se a outra faltar). */
    val roots: List<File>
        get() = listOfNotNull(context.getExternalFilesDir(null)?.let { File(it, ROOT) }, File(context.filesDir, ROOT))

    private fun root(): File = (context.getExternalFilesDir(null)?.let { File(it, ROOT) } ?: File(context.filesDir, ROOT)).also {
        it.mkdirs()
        File(it, ".nomedia").let { marker -> if (!marker.exists()) runCatching { marker.createNewFile() } }
    }

    /** Todos os vídeos e fotos privados, de todas as pastas. Temporários (começam com ponto) ficam de fora. */
    fun list(): List<File> = roots.filter { it.isDirectory }.flatMap { base ->
        base.walkTopDown().filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() in MEDIA }.toList()
    }

    /** O álbum de um arquivo privado: a primeira pasta dentro de private_media. */
    fun albumOf(file: File): String {
        val base = roots.firstOrNull { file.absolutePath.startsWith(it.absolutePath + File.separator) } ?: return "Geral"
        return file.relativeTo(base).path.replace('\\', '/').substringBefore('/').ifBlank { "Geral" }
    }

    /** Destino de um arquivo privado novo, sem colidir com outro do mesmo nome. */
    fun destination(album: String, name: String, video: Boolean): File {
        val folder = File(File(root(), ClipNaming.folder(album)), if (video) "Videos" else "Fotos").apply { mkdirs() }
        var file = File(folder, name)
        var n = 2
        while (file.exists() || pendingOf(file).exists()) file = File(folder, "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.')}").also { n++ }
        return file
    }

    /** O temporário oculto de um destino: invisível na galeria e na lista até ser conferido. */
    fun pendingOf(target: File): File = File(target.parentFile, ".${target.name}.pending")

    /** Os vídeos que ficaram pela metade, cada um com o nome que teria. */
    fun pendingVideos(): List<Pair<File, File>> = roots.filter { it.isDirectory }.flatMap { base ->
        base.walkTopDown().filter { it.isFile && it.name.startsWith(".") && it.name.endsWith(".mp4.pending") }.toList()
    }.map { it to File(it.parentFile, it.name.removePrefix(".").removeSuffix(".pending")) }

    /** Foto nova direto no privado. */
    fun savePhoto(album: String, name: String, jpeg: ByteArray): File {
        val target = destination(album, name, video = false)
        val temp = pendingOf(target)
        try {
            temp.writeBytes(jpeg)
            check(temp.length() == jpeg.size.toLong() && opens(temp, video = false)) { "A foto privada não foi gravada inteira." }
            check(temp.renameTo(target)) { "Não foi possível guardar a foto privada." }
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
        return target
    }

    /**
     * Copia um arquivo (da galeria do celular) para o privado e confere: mesmo tamanho e abre de verdade.
     * Não apaga a origem: isso é decisão de quem chama, depois de receber o arquivo conferido.
     */
    fun copyIn(source: Uri, album: String, name: String, video: Boolean, expectedBytes: Long): File {
        val target = destination(album, name, video)
        val temp = pendingOf(target)
        try {
            val copied = context.contentResolver.openInputStream(source)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
                ?: error("Não foi possível ler o arquivo.")
            check(copied > 0 && (expectedBytes <= 0 || copied == expectedBytes) && opens(temp, video)) { "A cópia não conferiu; o arquivo continua onde estava." }
            check(temp.renameTo(target)) { "Não foi possível guardar a cópia." }
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
        return target
    }

    companion object {
        const val ROOT = "private_media"
        private val MEDIA = setOf("mp4", "jpg", "jpeg")

        /** O arquivo abre de verdade: vídeo com duração, foto com tamanho. */
        fun opens(file: File, video: Boolean): Boolean = runCatching {
            if (video) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) > 0L
                } finally {
                    runCatching { retriever.release() }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                bounds.outWidth > 0 && bounds.outHeight > 0
            }
        }.getOrDefault(false)
    }
}
