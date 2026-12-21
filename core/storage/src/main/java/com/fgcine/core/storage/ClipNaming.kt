package com.fgcine.core.storage

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Nome de clipe no padrão de cinema da seção 21.1: rolo, clipe e data. */
object ClipNaming {
    private val dateFormat = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT)
    private val photoFormat = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT)
    private val PHOTO_TIME = Regex("IMG_\\d{8}_\\d{6}_\\d{3}")

    fun baseName(roll: Int, clip: Int, date: LocalDate): String =
        "A%03d_C%03d_%s_FG".format(Locale.ROOT, roll, clip, date.format(dateFormat))

    /** O nome de uma foto diz o instante dela, até os milésimos. */
    fun photoName(at: LocalDateTime): String = "IMG_" + at.format(photoFormat) + "_FG"

    /**
     * Quando a captura foi feita. O nome da foto vale mais que as datas do sistema: ao passar do álbum privado para a
     * galeria do celular, o Android conta o arquivo como novo, e uma foto da semana passada apareceria em "Hoje".
     * @param takenMs a data que o Android leu do arquivo; zero se não leu.
     * @param addedMs quando o arquivo entrou na galeria.
     */
    fun takenAt(name: String, takenMs: Long, addedMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val named = PHOTO_TIME.find(name)?.let { runCatching { LocalDateTime.parse(it.value.removePrefix("IMG_"), photoFormat).atZone(zone).toInstant().toEpochMilli() }.getOrNull() }
        return named ?: takenMs.takeIf { it > 0 } ?: addedMs
    }

    /** Nome de pasta seguro para o projeto. */
    fun folder(project: String): String {
        val clean = project.trim().replace(Regex("""[\\/:*?"<>|]+"""), "-").trim('-', ' ', '.')
        return clean.ifEmpty { "Geral" }
    }

    fun videoRelativePath(project: String): String = "DCIM/FGCine/${folder(project)}"

    /** Fotos sem projeto ficam em DCIM/FGCine/Fotos (como sempre); com projeto, dentro da pasta dele. */
    fun photoRelativePath(project: String): String =
        if (project.isBlank()) "DCIM/FGCine/Fotos" else "DCIM/FGCine/${folder(project)}/Fotos"

    /**
     * O nome do projeto na frente do nome padrão (data e contador continuam, então nada colide):
     * "TV TCL" e A001_C003_20261104_FG viram TV_TCL_A001_C003_20261104_FG.
     */
    fun withProject(base: String, project: String): String {
        val prefix = project.trim().replace(Regex("\\s+"), "_").replace(Regex("[^\\p{L}\\p{N}_-]+"), "").take(MAX_PREFIX)
        return if (prefix.isEmpty()) base else "${prefix}_$base"
    }

    /** O álbum de um arquivo da galeria, pela pasta: "TV TCL/Fotos" e "TV TCL" são o álbum TV TCL; "Fotos" e "Geral", o Geral. */
    fun albumOf(folderUnderFgCine: String): String {
        val first = folderUnderFgCine.trim('/').substringBefore('/')
        return if (first.isEmpty() || first == "Fotos" || first == "Geral") "Geral" else first
    }

    private const val MAX_PREFIX = 40

    fun metadataRelativePath(project: String): String = "Documents/FGCine/${folder(project)}"
}

/** Contas de armazenamento mostradas no HUD. */
object StorageMath {
    private const val AUDIO_BPS = 320_000L

    fun bytesPerSecond(videoBps: Int): Long = (videoBps + AUDIO_BPS) / 8

    fun megabytesPerMinute(videoBps: Int): Long = bytesPerSecond(videoBps) * 60 / 1_000_000

    fun remainingSeconds(freeBytes: Long, videoBps: Int): Long {
        val rate = bytesPerSecond(videoBps)
        return if (rate > 0) (freeBytes.coerceAtLeast(0) / rate) else 0
    }

    /** Tempo no formato do HUD: 1h42m, 7m ou 45s. */
    fun formatRemaining(seconds: Long): String = when {
        seconds >= 3_600 -> "${seconds / 3_600}h${"%02d".format(Locale.ROOT, seconds % 3_600 / 60)}m"
        seconds >= 60 -> "${seconds / 60}m"
        else -> "${seconds.coerceAtLeast(0)}s"
    }
}
