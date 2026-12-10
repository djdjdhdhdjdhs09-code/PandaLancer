package com.panda.lancer.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

class MojangDownloader(private val gameDir: File, private val log: (String) -> Unit) {

    companion object {
        const val MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
        const val ASSET_BASE = "https://resources.download.minecraft.net/"
        private const val FABRIC_META = "https://meta.fabricmc.net/v2/versions/loader"
    }

    private val librariesDir = File(gameDir, "libraries")
    private val assetsDir = File(gameDir, "assets")
    private val versionsDir = File(gameDir, "versions")

    suspend fun fetchManifest(): List<VersionEntry> = withContext(Dispatchers.IO) {
        log("GET version_manifest_v2.json")
        val arr = JSONObject(Http.getText(MANIFEST_URL)).getJSONArray("versions")
        val list = List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            VersionEntry(o.getString("id"), o.getString("type"), o.getString("url"), o.optString("sha1"), o.optString("releaseTime"))
        }
        log("[OK] Manifest loaded: ${list.size} versions")
        list
    }

    suspend fun fetchVersionJson(e: VersionEntry): JSONObject = withContext(Dispatchers.IO) {
        val f = File(versionsDir, "${e.id}/${e.id}.json")
        if (f.isFile && (e.sha1.isBlank() || sha1Of(f).equals(e.sha1, true))) {
            log("Version JSON cached: ${e.id}")
        } else {
            log("Downloading ${e.id}.json")
            fetchFile(DownloadItem(e.url, f, e.sha1.ifBlank { null }, 0, "${e.id}.json")) {}
        }
        JSONObject(f.readText())
    }

    suspend fun resolveFabric(mc: String): FabricProfile = withContext(Dispatchers.IO) {
        log("Resolving Fabric loader for $mc")
        val list = JSONArray(Http.getText("$FABRIC_META/$mc"))
        check(list.length() > 0) { "Fabric has no loader for Minecraft $mc yet" }
        var pick = list.getJSONObject(0)
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            if (o.getJSONObject("loader").optBoolean("stable")) { pick = o; break }
        }
        val lv = pick.getJSONObject("loader").getString("version")
        val p = JSONObject(Http.getText("$FABRIC_META/$mc/$lv/profile/json"))
        val libs = p.getJSONArray("libraries")
        val items = List(libs.length()) { i ->
            val l = libs.getJSONObject(i)
            val name = l.getString("name")
            val base = l.optString("url", "https://maven.fabricmc.net/").let { if (it.endsWith("/")) it else "$it/" }
            val path = mavenPath(name)
            DownloadItem(base + path, File(librariesDir, path), l.optString("sha1").ifBlank { null }, l.optLong("size", 0), name, classpath = true)
        }
        val args = p.optJSONObject("arguments")
        log("[OK] Fabric loader $lv (${items.size} libs)")
        FabricProfile(lv, p.getString("mainClass"), items, stringArgs(args?.optJSONArray("jvm")), stringArgs(args?.optJSONArray("game")))
    }

    suspend fun planDownloads(v: JSONObject, extra: List<DownloadItem>, id: String): List<DownloadItem> = withContext(Dispatchers.IO) {
        val items = ArrayList<DownloadItem>()
        val client = v.getJSONObject("downloads").getJSONObject("client")
        items += DownloadItem(client.getString("url"), File(versionsDir, "$id/$id.jar"), client.getString("sha1"), client.getLong("size"), "client $id.jar", strict = true)
        items += libraryItems(v)
        items += extra

        val ai = v.getJSONObject("assetIndex")
        val idxFile = File(assetsDir, "indexes/${ai.getString("id")}.json")
        val idxItem = DownloadItem(ai.getString("url"), idxFile, ai.getString("sha1"), ai.optLong("size", 0), "asset index", strict = true)
        if (!isValid(idxItem)) {
            log("Downloading asset index ${ai.getString("id")}")
            fetchFile(idxItem) {}
        }
        val objects = JSONObject(idxFile.readText()).getJSONObject("objects")
        val keys = objects.keys()
        while (keys.hasNext()) {
            val o = objects.getJSONObject(keys.next())
            val hash = o.getString("hash")
            val pre = hash.substring(0, 2)
            items += DownloadItem("$ASSET_BASE$pre/$hash", File(assetsDir, "objects/$pre/$hash"), hash, o.getLong("size"), "asset $hash")
        }
        items
    }

    fun libraryItems(v: JSONObject): List<DownloadItem> {
        val out = ArrayList<DownloadItem>()
        val libs = v.optJSONArray("libraries") ?: return out
        for (i in 0 until libs.length()) {
            val lib = libs.getJSONObject(i)
            if (!rulesAllow(lib.optJSONArray("rules"))) continue
            if (lib.getString("name").startsWith("org.lwjgl")) continue
            val art = lib.optJSONObject("downloads")?.optJSONObject("artifact") ?: continue
            val path = art.getString("path")
            out += DownloadItem(art.getString("url"), File(librariesDir, path), art.optString("sha1").ifBlank { null }, art.optLong("size", 0), lib.getString("name"), strict = true, classpath = true)
        }
        return out
    }

    suspend fun downloadAll(items: List<DownloadItem>, onProgress: (done: Long, total: Long) -> Unit) {
        fun est(i: DownloadItem) = if (i.size > 0) i.size else 150_000L
        val total = items.sumOf { est(it) }
        val done = AtomicLong(0)
        val fetched = AtomicInteger(0)
        val skipped = AtomicInteger(0)
        val sem = Semaphore(8)
        log("Checking ${items.size} files (~${total / 1048576} MB)")
        coroutineScope {
            items.map { item ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        if (isValid(item)) {
                            skipped.incrementAndGet()
                            onProgress(done.addAndGet(est(item)), total)
                        } else {
                            fetchFile(item) { b -> onProgress(done.addAndGet(b), total) }
                            fetched.incrementAndGet()
                        }
                    }
                }
            }.awaitAll()
        }
        log("[OK] Files ready: ${fetched.get()} downloaded, ${skipped.get()} already valid")
    }

    private fun isValid(i: DownloadItem): Boolean {
        val f = i.file
        if (!f.isFile || f.length() == 0L) return false
        if (i.size > 0 && f.length() != i.size) return false
        if (i.strict && i.sha1 != null && !sha1Of(f).equals(i.sha1, true)) return false
        return true
    }

    private suspend fun fetchFile(item: DownloadItem, onBytes: (Long) -> Unit) {
        var last: Throwable? = null
        for (attempt in 0 until 3) {
            try {
                item.file.parentFile?.mkdirs()
                val tmp = File(item.file.path + ".part")
                val c = Http.open(item.url, 30_000)
                try {
                    check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
                    val md = MessageDigest.getInstance("SHA-1")
                    c.inputStream.use { ins ->
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(65536)
                            while (true) {
                                coroutineContext.ensureActive()
                                val r = ins.read(buf)
                                if (r < 0) break
                                out.write(buf, 0, r)
                                md.update(buf, 0, r)
                                onBytes(r.toLong())
                            }
                        }
                    }
                    val got = md.digest().toHex()
                    if (item.sha1 != null && !got.equals(item.sha1, true)) {
                        tmp.delete()
                        error("SHA1 mismatch for ${item.label}")
                    }
                    if (!tmp.renameTo(item.file)) { tmp.copyTo(item.file, overwrite = true); tmp.delete() }
                    return
                } finally {
                    c.disconnect()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                last = e
                log("[W] ${item.label}: ${e.message} (try ${attempt + 1}/3)")
                delay(500L * (attempt + 1))
            }
        }
        throw IllegalStateException("Failed to download ${item.label}: ${last?.message}")
    }

    private fun rulesAllow(rules: JSONArray?): Boolean {
        if (rules == null) return true
        var allowed = false
        for (i in 0 until rules.length()) {
            val r = rules.getJSONObject(i)
            val os = r.optJSONObject("os")
            val matches = r.optJSONObject("features") == null && (os == null || osMatches(os))
            if (matches) allowed = r.getString("action") == "allow"
        }
        return allowed
    }

    private fun osMatches(os: JSONObject): Boolean {
        val name = os.optString("name")
        val arch = os.optString("arch")
        return (name.isBlank() || name == "linux") && (arch.isBlank() || arch != "x86")
    }

    private fun stringArgs(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.opt(it) as? String }

    private fun mavenPath(name: String): String {
        val p = name.split(":")
        val (g, a, ver) = Triple(p[0], p[1], p[2])
        val cls = p.getOrNull(3)?.let { "-$it" } ?: ""
        return "${g.replace('.', '/')}/$a/$ver/$a-$ver$cls.jar"
    }

    private fun sha1Of(f: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        f.inputStream().use { ins ->
            val buf = ByteArray(65536)
            while (true) { val r = ins.read(buf); if (r < 0) break; md.update(buf, 0, r) }
        }
        return md.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
