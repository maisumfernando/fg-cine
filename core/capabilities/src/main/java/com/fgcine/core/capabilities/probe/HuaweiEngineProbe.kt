package com.fgcine.core.capabilities.probe

import android.content.Context
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Examina o motor de câmera da Huawei. O relatório real mostrou `com.huawei.camerakit.impl` como
 * biblioteca do sistema, que o app declara como opcional no manifesto. Assim dá para listar as
 * classes e tentar ler os modos sem incluir o SDK da Huawei no app.
 */
internal class HuaweiEngineProbe(private val context: Context) {
    data class Result(val libraries: List<String>, val classes: List<String>, val modes: List<String>, val raw: JsonElement)

    private val engineLibrary = Regex("camerakit|hwpostcamera|hwPartCamera", RegexOption.IGNORE_CASE)
    private val keyClass = Regex("""(^|\.)(CameraKit\w*|\w*CameraKit|Mode\w*|\w*ModeImpl)$""")
    private val classLoader get() = context.classLoader

    fun probe(): Result {
        val libraries = context.applicationInfo.sharedLibraryFiles.orEmpty().filter { engineLibrary.containsMatchIn(it) }
        val classes = LinkedHashSet<String>()
        val listing = buildJsonObject {
            for (path in libraries) {
                val names = runCatching { classNames(path) }
                put(path, names.fold({ JsonPrimitive(it.size) }, { JsonPrimitive(it.describe()) }))
                classes += names.getOrDefault(emptyList())
            }
        }
        val interesting = classes.filter { it.contains("camerakit", ignoreCase = true) && '$' !in it }.take(MAX_CLASSES)
        val keys = classes.filter { keyClass.containsMatchIn(it) }.take(MAX_KEY_CLASSES)
        val methods = buildJsonObject {
            for (name in keys) put(name, describeClass(name))
        }
        val (modes, modesRaw) = readModes(keys, classes)
        val raw = buildJsonObject {
            putJsonArray("bibliotecas") { libraries.forEach { add(JsonPrimitive(it)) } }
            put("classes_por_biblioteca", listing)
            putJsonArray("classes") { interesting.forEach { add(JsonPrimitive(it)) } }
            put("metodos", methods)
            put("leitura_de_modos", modesRaw)
        }
        return Result(libraries, interesting, modes, raw)
    }

    @Suppress("DEPRECATION")
    private fun classNames(path: String): List<String> {
        val dex = dalvik.system.DexFile(path)
        try {
            return dex.entries().toList()
        } finally {
            dex.close()
        }
    }

    private fun describeClass(name: String): JsonElement = runCatching {
        val cls = Class.forName(name, false, classLoader)
        buildJsonArray {
            for (method in cls.declaredMethods.filter { Modifier.isPublic(it.modifiers) }.take(MAX_METHODS)) {
                add(JsonPrimitive(method.signature()))
            }
        }
    }.getOrElse { JsonPrimitive("<não carregou: ${it.describe()}>") }

    private fun Method.signature(): String =
        "${if (Modifier.isStatic(modifiers)) "static " else ""}${returnType.simpleName} $name(${parameterTypes.joinToString { it.simpleName }})"

    /** A biblioteca não tem CameraKit.getInstance: a entrada real é a classe ModeManager, vista no relatório. */
    private fun readViaModeManager(): Pair<List<String>, JsonElement> {
        val cls = Class.forName(MODE_MANAGER, true, classLoader)
        val constructors = cls.constructors.map { it.toGenericString() }
        val manager = cls.constructors.firstOrNull { it.parameterTypes.singleOrNull() == Context::class.java }?.newInstance(context)
            ?: throw ProbeFailure("sem construtor com Context: $constructors")
        val ids = cls.getMethod("getCameraIdList").invoke(manager) as Array<*>
        val supported = cls.getMethod("getSupportedModes", String::class.java)
        val characteristics = cls.methods.firstOrNull { it.name == "getModeCharacteristics" && it.parameterCount == 2 }
        val labels = ArrayList<String>()
        val raw = buildJsonObject {
            for (id in ids) {
                val modes = supported.invoke(manager, id) as IntArray
                modes.forEach { labels += "câmera $id: modo $it" }
                put(id.toString(), buildJsonObject {
                    put("modos", JsonValues.toJson(modes))
                    val first = modes.firstOrNull()
                    val modeInfo = if (first != null) runCatching { characteristics?.invoke(manager, id, first) }.getOrNull() else null
                    if (modeInfo != null) {
                        for (method in modeInfo.javaClass.methods) {
                            if (method.parameterCount != 0 || !method.name.startsWith("getSupported")) continue
                            put(method.name, runCatching { JsonValues.toJson(method.invoke(modeInfo)) }.getOrElse { JsonPrimitive(it.describe()) })
                        }
                    }
                })
            }
        }
        return labels to raw
    }

    /** O jeito público do SDK: CameraKit.getInstance(context), depois getCameraIdList e getSupportedModes. */
    private fun readModes(keys: List<String>, classes: Set<String>): Pair<List<String>, JsonElement> {
        val attempts = LinkedHashMap<String, JsonElement>()
        runCatching { readViaModeManager() }.fold(
            { (labels, raw) ->
                attempts[MODE_MANAGER] = raw
                if (labels.isNotEmpty()) return labels to JsonObject(attempts)
            },
            { attempts[MODE_MANAGER] = JsonPrimitive(it.describe()) },
        )
        val modeNames = constantsOf(classes)
        for (name in keys.filter { it.contains("CameraKit") } + SDK_CLASSES) {
            val found = runCatching {
                val cls = Class.forName(name, true, classLoader)
                val factory = cls.methods.firstOrNull {
                    it.name == "getInstance" && Modifier.isStatic(it.modifiers) &&
                        it.parameterTypes.singleOrNull() == Context::class.java
                } ?: throw ProbeFailure("sem getInstance(Context)")
                val kit = factory.invoke(null, context) ?: throw ProbeFailure("getInstance devolveu nulo")
                val ids = kit.javaClass.methods.first { it.name == "getCameraIdList" && it.parameterCount == 0 }.invoke(kit) as Array<*>
                val modes = kit.javaClass.methods.first { it.name == "getSupportedModes" && it.parameterCount == 1 }
                ids.associate { id -> id.toString() to (modes.invoke(kit, id) as IntArray).toList() }
            }
            found.fold(
                { result ->
                    val json = JsonObject(result.mapValues { (_, values) -> JsonValues.toJson(values) })
                    attempts[name] = json
                    val labels = result.flatMap { (id, values) -> values.map { "câmera $id: ${modeNames[it] ?: "modo $it"}" } }
                    return labels to JsonObject(attempts + ("nomes_dos_modos" to JsonValues.toJson(modeNames.map { "${it.key}=${it.value}" })))
                },
                { attempts[name] = JsonPrimitive(it.describe()) },
            )
        }
        return emptyList<String>() to JsonObject(attempts)
    }

    /** Traduz o número dos modos pelas constantes das classes Mode$Type. */
    private fun constantsOf(classes: Set<String>): Map<Int, String> {
        val out = HashMap<Int, String>()
        for (name in classes.filter { it.endsWith("Mode\$Type") } + SDK_MODE_TYPES) {
            runCatching {
                for (field in Class.forName(name, true, classLoader).fields) {
                    if (Modifier.isStatic(field.modifiers) && field.type == Int::class.javaPrimitiveType) {
                        out[field.getInt(null)] = field.name
                    }
                }
            }
        }
        return out
    }

    private companion object {
        const val MAX_CLASSES = 300
        const val MAX_KEY_CLASSES = 12
        const val MAX_METHODS = 60
        const val MODE_MANAGER = "com.huawei.camerakit.impl.ModeManager"
        val SDK_CLASSES = listOf("com.huawei.camerakit.api.CameraKit", "com.huawei.camera.camerakit.CameraKit")
        val SDK_MODE_TYPES = listOf("com.huawei.camerakit.api.Mode\$Type", "com.huawei.camera.camerakit.Mode\$Type")
    }
}
