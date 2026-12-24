package com.zj.linkrescue

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.preferences by preferencesDataStore("terminal")
private val profile = stringPreferencesKey("profile")

private val AlertKind.soundKey get() = booleanPreferencesKey("alert_${name}_sound")
private val AlertKind.vibrationKey get() = booleanPreferencesKey("alert_${name}_vibration")

internal fun Context.savedAlerts() = preferences.data.map { prefs ->
    AlertKind.entries.associateWith { kind ->
        AlertOptions(prefs[kind.soundKey] ?: true, prefs[kind.vibrationKey] ?: true)
    }
}

internal suspend fun Context.storeAlert(kind: AlertKind, sound: Boolean?, vibration: Boolean?) {
    preferences.edit { prefs ->
        sound?.let { prefs[kind.soundKey] = it }
        vibration?.let { prefs[kind.vibrationKey] = it }
    }
}

private val qualityKey = stringPreferencesKey("quality")

fun Context.savedQuality() = preferences.data.map { prefs ->
    Quality.entries.find { it.name == prefs[qualityKey] } ?: Quality.STANDARD
}

suspend fun Context.storeQuality(mode: Quality) {
    preferences.edit { it[qualityKey] = mode.name }
}

data class Config(
    val id: String = "A01",
    val dispatch: Boolean = false,
    val host: String = "127.0.0.1",
    val port: String = "8000",
    val media: String = "8554"
) {
    val role get() = if (dispatch) "COMMAND" else "FIELD"
    val address get() = "$host:$port"
    val owner get() = "$address/$role/$id"
    val valid get() = id.matches(Regex("[A-Za-z0-9_-]{1,32}")) &&
        id !in listOf("SERVER", "COMMAND") && host.matches(Regex("[A-Za-z0-9.-]+")) &&
        listOf(port, media).all { (it.toIntOrNull() ?: 0) in 1..65535 }

    suspend fun save(context: Context) {
        context.preferences.edit {
            it[profile] = JSONObject().put("id", id).put("dispatch", dispatch)
                .put("host", host).put("port", port).put("media", media).toString()
        }
    }
}

fun Context.savedConfig() = preferences.data.map { prefs ->
    prefs[profile]?.let {
        val json = JSONObject(it)
        Config(json.getString("id"), json.getBoolean("dispatch"), json.getString("host"),
            json.getString("port"), json.getString("media"))
    }
}

@Entity
data class Pending(
    @PrimaryKey val mid: String,
    val owner: String,
    val body: String,
    val expires: Long
)

@Dao
interface Outbox {
    @Insert suspend fun add(item: Pending)
    @Query("SELECT * FROM Pending WHERE owner=:owner ORDER BY rowid")
    suspend fun pending(owner: String): List<Pending>
    @Query("DELETE FROM Pending WHERE mid=:mid AND owner=:owner")
    suspend fun remove(mid: String, owner: String)
}

@Database(entities = [Pending::class], version = 1, exportSchema = false)
abstract class RescueDb : RoomDatabase() {
    abstract fun outbox(): Outbox
    companion object {
        private var instance: RescueDb? = null
        @Synchronized fun get(context: Context) = instance ?: Room.databaseBuilder(
            context.applicationContext, RescueDb::class.java, "rescue.db"
        ).build().also { instance = it }
    }
}
