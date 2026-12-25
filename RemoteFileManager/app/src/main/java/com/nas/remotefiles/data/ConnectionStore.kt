package com.nas.remotefiles.data

import android.content.Context
import com.nas.remotefiles.model.Connection
import com.nas.remotefiles.model.Protocol
import org.json.JSONArray
import org.json.JSONObject

/**
 * 连接配置的本地保存（JSON 经 SecureStore 加密后存 SharedPreferences，不引入数据库）。
 * 旧版明文文件 rfs_connections 只在迁移时读一次：读出 → 加密落盘 → 清除明文。
 */
class ConnectionStore(context: Context) {

    private val appContext = context.applicationContext
    private val legacySp = appContext
        .getSharedPreferences("rfs_connections", Context.MODE_PRIVATE)

    fun load(): List<Connection> {
        val secureRaw = SecureStore.get(appContext, SECURE_FILE, KEY)
        val legacyRaw = if (secureRaw == null) legacySp.getString(KEY, null) else null
        val raw = secureRaw ?: legacyRaw
        if (raw.isNullOrBlank()) {
            val seed = Connection.seeds()
            save(seed)
            return seed
        }
        val list = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i -> parse(arr.getJSONObject(i)) }
        }.getOrElse {
            // ★ 配置损坏时不能「每次 load() 都现造一批随机 UUID 的种子」——
            //   UI 与 StreamProvider 各自 load() 一次会拿到两套不同的 id，
            //   content:// URI 里的 connId 永远匹配不上 → 播放器报「无法播放」且零日志。
            //   修法：损坏时现造种子「立即落盘」，让所有调用方共享同一批稳定 id。
            val seed = Connection.seeds()
            save(seed)
            return seed
        }
        val result = migrate(list)
        if (legacyRaw != null) {
            // 旧明文已迁移：加密落盘后清除明文文件
            save(result)
            legacySp.edit().clear().apply()
        }
        return result
    }

    /**
     * 迁移连接列表：
     * - 预置连接（seeds，公开版为空）各自去重到一条、缺失时补齐，
     *   保留用户已填的账号密码；
     * - 用户手动添加的 WebDAV / SMB 项原样保留。
     * 只有真的发生变动时才 save，避免每次启动都写盘。
     */
    private fun migrate(list: List<Connection>): List<Connection> {
        var out: List<Connection> = list
        for (seed in Connection.seeds()) {
            val same = { c: Connection -> c.host.trim().equals(seed.host, ignoreCase = true) }
            val idx = out.mapIndexedNotNull { i, c -> if (same(c)) i else null }
            if (idx.size > 1) {
                val keep = idx.first()
                out = out.filterIndexed { i, _ -> i == keep || i !in idx }
            }
            if (out.none(same)) {
                val old = list.firstOrNull(same)
                out = out + (if (old != null) seed.copy(id = old.id) else seed)
            }
        }
        if (out != list) save(out)
        return out
    }

    fun save(list: List<Connection>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        runCatching { SecureStore.put(appContext, SECURE_FILE, KEY, arr.toString()) }
        // 任何一次保存都顺带清掉旧明文，避免密码残留在旧文件里
        if (legacySp.contains(KEY)) legacySp.edit().clear().apply()
    }

    private fun toJson(c: Connection) = JSONObject().apply {
        put("id", c.id)
        put("name", c.name)
        put("protocol", c.protocol.name)
        put("host", c.host)
        put("port", c.port)
        put("share", c.share)
        put("user", c.user)
        put("password", c.password)
        put("useSmb1", c.useSmb1)
        put("domain", c.domain)
        put("https", c.https)
        put("trustSelfSigned", c.trustSelfSigned)
    }

    private fun parse(o: JSONObject) = Connection(
        id = o.optString("id", "").ifBlank { java.util.UUID.randomUUID().toString() },
        name = o.optString("name", ""),
        protocol = runCatching { Protocol.valueOf(o.optString("protocol", "WEBDAV")) }.getOrDefault(Protocol.WEBDAV),
        host = o.optString("host", ""),
        port = o.optInt("port", 5005),
        share = o.optString("share", ""),
        user = o.optString("user", ""),
        password = o.optString("password", ""),
        useSmb1 = o.optBoolean("useSmb1", false),
        domain = o.optString("domain", ""),
        https = o.optBoolean("https", false),
        trustSelfSigned = o.optBoolean("trustSelfSigned", false)
    )

    private companion object {
        const val KEY = "list"
        const val SECURE_FILE = "rfs_connections_secure"
    }
}
