package org.tunnelfinch.android

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.*
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Route(val label: String) { ALL("All apps"), ONLY("Only selected apps"), EXCEPT("Exclude selected apps") }
enum class Theme(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }
data class Prefs(
    val profiles: List<Profile> = emptyList(),
    val selected: String = "",
    val theme: Theme = Theme.SYSTEM,
    val introSeen: Boolean = false,
    val route: Route = Route.ALL,
    val packages: Set<String> = emptySet(),
    val checkProxy: Boolean = true,
    val retention: Int = 7,
    val wallpaper: Boolean = false,
    val dns: Dns = Dns.PROXY,
    val udp: Boolean = true
) {
    val effectiveDns get() = current?.dnsOverride ?: dns
    val current get() = profiles.find { it.id == selected } ?: profiles.firstOrNull()
    fun save(profile: Profile, default: Boolean): Prefs {
        val list = if (profiles.any { it.id == profile.id })
            profiles.map { if (it.id == profile.id) profile else it } else profiles + profile
        return copy(profiles = list, selected = if (default || current == null) profile.id else current!!.id)
    }
    fun remove(profile: Profile): Prefs {
        val list = profiles.filterNot { it.id == profile.id }
        return copy(profiles = list, selected = if (selected == profile.id) list.firstOrNull()?.id.orEmpty() else selected)
    }

    fun json(): String = JSONObject().apply {
        put("profiles", JSONArray(profiles.map {
            JSONObject().put("id", it.id).put("name", it.name).put("type", it.type.name)
                .put("host", it.host).put("port", it.port).put("user", it.user).put("password", it.password)
                .put("dnsOverride", it.dnsOverride?.name)
        }))
        put("selected", selected)
        put("theme", theme.name)
        put("intro", introSeen)
        put("route", route.name)
        put("packages", JSONArray(packages))
        put("check", checkProxy)
        put("days", retention)
        put("wallpaper", wallpaper)
        put("dns", dns.name)
        put("udp", udp)
    }.toString()

    companion object {
        fun parse(data: String): Prefs = with(JSONObject(data)) {
            val list = getJSONArray("profiles")
            val apps = getJSONArray("packages")
            Prefs(
                List(list.length()) { i ->
                    with(list.getJSONObject(i)) {
                        Profile(getString("id"), getString("name"), Protocol.valueOf(getString("type")),
                            getString("host"), getInt("port"), getString("user"), getString("password"),
                            Dns.entries.firstOrNull { it.name == optString("dnsOverride") })
                    }
                }, getString("selected"), Theme.valueOf(getString("theme")), getBoolean("intro"),
                Route.valueOf(getString("route")), List(apps.length()) { apps.getString(it) }.toSet(),
                getBoolean("check"), getInt("days"), optBoolean("wallpaper", false),
                Dns.entries.firstOrNull { it.name == optString("dns") } ?: Dns.PROXY, optBoolean("udp", true)
            )
        }
    }
}

class TunnelFinchApp : Application() {
    val settings = MutableStateFlow<Prefs?>(null)
    val storageError = MutableStateFlow<String?>(null)
    val journal by lazy { Journal(this) }
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val store by lazy { getSharedPreferences("tunnelfinch", MODE_PRIVATE) }
    private val key by lazy {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.getKey("profiles", null) as? SecretKey ?: KeyGenerator.getInstance(KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder("profiles", PURPOSE_DECRYPT or PURPOSE_ENCRYPT)
                .setBlockModes(BLOCK_MODE_GCM).setEncryptionPaddings(ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    override fun onCreate() {
        super.onCreate()
        observeWidgets()
        writer.launch {
            try {
                val prefs = store.getString("config", null)?.let {
                    val blob = Base64.decode(it, Base64.NO_WRAP)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12))
                    Prefs.parse(String(cipher.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8))
                } ?: Prefs()
                settings.value = prefs
                journal.prune(prefs.retention)
            } catch (_: Exception) {
                storageError.value = "Couldn’t open local storage. Restart TunnelFinch. If the device key was lost, clear app data to start over."
            }
        }
    }

    fun save(next: Prefs) {
        settings.value = next
        writer.launch {
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val encoded = Base64.encodeToString(cipher.iv + cipher.doFinal(next.json().toByteArray()), Base64.NO_WRAP)
                check(store.edit().putString("config", encoded).commit())
                storageError.value = null
                journal.prune(next.retention)
            } catch (_: Exception) {
                storageError.value = "Couldn’t save changes to device storage. Check free space and try again."
            }
        }
    }
}

data class Event(val id: Long, val time: Long, val kind: String, val message: String)
data class Session(val id: String, val start: Long, val end: Long, val count: Int)

fun timestamp(time: Long, pattern: String = "HH:mm:ss.SSS"): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(time))

class Journal(context: Context) : SQLiteOpenHelper(context, "sessions.db", null, 1) {
    val revision = MutableStateFlow(0L)
    init { setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT, session TEXT, time INTEGER, kind TEXT, message TEXT)")
        db.execSQL("CREATE INDEX by_session ON events(session, id)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    fun record(session: String, type: String, message: String) {
        writableDatabase.execSQL("INSERT INTO events(session,time,kind,message) VALUES(?,?,?,?)",
            arrayOf(session, System.currentTimeMillis(), type, message))
        revision.update { it + 1 }
    }
    fun prune(days: Int) {
        val cutoff = System.currentTimeMillis() - days * 86400000L
        writableDatabase.delete("events", "session IN (SELECT session FROM events GROUP BY session HAVING MAX(time) < CAST(? AS INTEGER)) AND session != ?",
            arrayOf(cutoff.toString(), Connection.state.value.session))
        revision.update { it + 1 }
    }
    fun clear() {
        writableDatabase.delete("events", "session != ?", arrayOf(Connection.state.value.session))
        revision.update { it + 1 }
    }
    fun sessions() = readableDatabase.rawQuery(
        "SELECT session, MIN(time), MAX(time), COUNT(*) FROM events GROUP BY session ORDER BY MIN(id) DESC", null
    ).use { rows -> buildList {
        while (rows.moveToNext()) add(Session(rows.getString(0), rows.getLong(1), rows.getLong(2), rows.getInt(3)))
    } }
    fun events(id: String, filter: String, search: String, limit: Int) = readableDatabase.rawQuery(
        "SELECT id,time,kind,message FROM events WHERE session=? AND (?='' OR kind=?) AND instr(lower(message),lower(?))>0 ORDER BY id DESC LIMIT ?",
        arrayOf(id, filter, filter, search, limit.toString())
    ).use { rows -> buildList {
        while (rows.moveToNext()) add(Event(rows.getLong(0), rows.getLong(1), rows.getString(2), rows.getString(3)))
    } }
    fun export(id: String, out: java.io.Writer) {
        readableDatabase.rawQuery("SELECT time,kind,message FROM events WHERE session=? ORDER BY id", arrayOf(id)).use {
            while (it.moveToNext()) out.write("${timestamp(it.getLong(0), "yyyy-MM-dd HH:mm:ss.SSS Z")} [${it.getString(1)}] ${it.getString(2)}\n")
        }
    }
}
