package com.fgcine.core.color

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Os looks do app e os importados pela pessoa (arquivos .cube, seção 28: LUTs de terceiros só por
 * importação). As tabelas são calculadas uma vez e guardadas.
 */
class LookLibrary(private val context: Context) {
    private val folder = File(context.filesDir, "luts")
    private val cache = ConcurrentHashMap<String, Lut>()

    fun all(): List<Look> = BuiltInLooks.all + imported()

    fun imported(): List<Look> =
        folder.listFiles { f -> f.extension.equals("cube", ignoreCase = true) }?.sortedBy { it.name.lowercase(Locale.ROOT) }?.map { file ->
            Look(USER_PREFIX + file.nameWithoutExtension, file.nameWithoutExtension, "Importado por você.", imported = true)
        }.orEmpty()

    fun find(id: String?): Look? = id?.let { wanted -> all().firstOrNull { it.id == wanted } }

    /** A tabela de um look, ou nula para o natural. */
    fun lut(id: String?): Lut? {
        if (id.isNullOrEmpty()) return null
        cache[id]?.let { return it }
        val lut = if (id.startsWith(USER_PREFIX)) {
            val file = File(folder, id.removePrefix(USER_PREFIX) + ".cube")
            runCatching { CubeFile.parse(file.readText()) }.getOrNull()
        } else {
            BuiltInLooks.byId(id)?.recipe?.let { Lut.fromRecipe(it) }
        } ?: return null
        cache[id] = lut
        return lut
    }

    /** Copia um .cube escolhido pela pessoa para dentro do app. @return o look criado. */
    fun import(uri: Uri, displayName: String?): Look {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw CubeFile.CubeException("Não foi possível ler o arquivo.")
        CubeFile.parse(text)
        folder.mkdirs()
        val base = (displayName ?: "LUT importada").substringBeforeLast('.').replace(Regex("""[\\/:*?"<>|]+"""), "-").take(40).ifBlank { "LUT importada" }
        var name = base
        var n = 2
        while (File(folder, "$name.cube").exists()) name = "$base ($n)".also { n++ }
        File(folder, "$name.cube").writeText(text)
        return Look(USER_PREFIX + name, name, "Importado por você.", imported = true)
    }

    fun delete(id: String) {
        if (!id.startsWith(USER_PREFIX)) return
        File(folder, id.removePrefix(USER_PREFIX) + ".cube").delete()
        cache.remove(id)
    }

    companion object {
        const val USER_PREFIX = "usuario:"
    }
}
