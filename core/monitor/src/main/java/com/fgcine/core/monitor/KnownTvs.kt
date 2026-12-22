package com.fgcine.core.monitor

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit

/** Uma TV já autorizada: o segredo combinado e o último endereço em que ela respondeu. */
class KnownTv(val peer: Peer, val secret: ByteArray, val host: String, val port: Int)

/** As TVs autorizadas, guardadas só neste celular. */
class KnownTvs(context: Context) {
    private val app = context.applicationContext
    private val saved = app.getSharedPreferences("tvs", Context.MODE_PRIVATE)

    /** Este celular, como a TV o conhece. O nome é o que a pessoa deu a ele nos ajustes do Android. */
    val me: Peer
        get() {
            val id = saved.getString("eu", null) ?: TvLink.newId().also { new -> saved.edit { putString("eu", new) } }
            val name = runCatching { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL
            return Peer(id, name)
        }

    /** Procurar a TV sozinho quando o app abre. */
    var automatic: Boolean
        get() = saved.getBoolean("sozinho", true)
        set(value) = saved.edit { putBoolean("sozinho", value) }

    /** A imagem vai para a TV como num espelho. */
    var mirrored: Boolean
        get() = saved.getBoolean("espelho", false)
        set(value) = saved.edit { putBoolean("espelho", value) }

    fun all(): List<KnownTv> = saved.getStringSet("lista", emptySet()).orEmpty().mapNotNull { id ->
        val parts = saved.getString("tv.$id", null)?.split('\t') ?: return@mapNotNull null
        if (parts.size < 4) return@mapNotNull null
        runCatching { KnownTv(Peer(id, parts[3]), parts[0].unhex(), parts[1], parts[2].toInt()) }.getOrNull()
    }

    fun secretOf(id: String): ByteArray? = all().firstOrNull { it.peer.id == id }?.secret

    fun save(tv: KnownTv) = saved.edit {
        putStringSet("lista", saved.getStringSet("lista", emptySet()).orEmpty() + tv.peer.id)
        putString("tv.${tv.peer.id}", listOf(tv.secret.hex(), tv.host, tv.port, tv.peer.name.replace('\t', ' ')).joinToString("\t"))
    }

    fun forget(id: String) = saved.edit {
        putStringSet("lista", saved.getStringSet("lista", emptySet()).orEmpty() - id)
        remove("tv.$id")
    }
}
