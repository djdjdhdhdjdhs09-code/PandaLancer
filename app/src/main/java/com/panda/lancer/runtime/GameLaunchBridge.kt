package com.panda.lancer.runtime

import android.content.Context
import com.panda.lancer.data.FabricProfile
import com.panda.lancer.data.Loader
import com.panda.lancer.data.DownloadItem
import com.panda.lancer.data.VersionEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

enum class Renderer(
    val label: String,
    val short: String,
    val note: String,
    val requiredLibs: List<String>,
    val env: Map<String, String>,
) {
    GL4ES(
        "GL4ES (OpenGL -> GLES)", "GL4ES", "Fastest and most compatible. Best default for 1.21.x.",
        listOf("libgl4es_114.so"),
        mapOf("POJAV_RENDERER" to "opengles2", "LIBGL_ES" to "3", "LIBGL_MIPMAP" to "3", "LIBGL_NORMALIZE" to "1", "LIBGL_VSYNC" to "1"),
    ),
    ZINK(
        "Zink (OpenGL on Vulkan)", "Zink", "Needs Vulkan 1.1+. Higher GL version, heavier on the GPU.",
        listOf("libOSMesa_8.so"),
        mapOf("POJAV_RENDERER" to "vulkan_zink", "GALLIUM_DRIVER" to "zink", "MESA_GL_VERSION_OVERRIDE" to "4.6", "MESA_GLSL_VERSION_OVERRIDE" to "460"),
    ),
    ANGLE(
        "ANGLE (GLES -> Vulkan)", "ANGLE", "Modern GLES translation layer. Good on recent Adreno/Mali.",
        listOf("libEGL_angle.so", "libGLESv2_angle.so"),
        mapOf("POJAV_RENDERER" to "opengles3_desktopgl_angle_vulkan"),
    ),
}

object RuntimeSpec {
    val requiredNative = listOf("libpojavexec.so", "libopenal.so")
}

data class LaunchSettings(
    val username: String,
    val uuid: String,
    val accessToken: String,
    val userType: String,
    val ramMb: Int,
    val renderer: Renderer,
    val loader: Loader,
    val server: String,
    val autoConnect: Boolean,
)

data class LaunchPlan(
    val versionId: String,
    val javaMajor: Int,
    val javaHome: String,
    val mainClass: String,
    val jvmArgs: List<String>,
    val classpath: List<String>,
    val gameArgs: List<String>,
    val env: Map<String, String>,
    val workDir: String,
) {
    fun commandLine(): List<String> =
        listOf("$javaHome/bin/java") + jvmArgs + listOf("-cp", classpath.joinToString(":"), mainClass) + gameArgs

    fun toJson(): JSONObject = JSONObject()
        .put("versionId", versionId).put("javaMajor", javaMajor).put("javaHome", javaHome)
        .put("mainClass", mainClass).put("workDir", workDir)
        .put("jvmArgs", JSONArray(jvmArgs)).put("classpath", JSONArray(classpath))
        .put("gameArgs", JSONArray(gameArgs)).put("env", JSONObject(env))
}

data class RuntimeReport(
    val javaMajor: Int,
    val jreDir: File,
    val jreOk: Boolean,
    val lwjglDir: File,
    val lwjglOk: Boolean,
    val missingNative: List<String>,
    val missingRenderer: List<String>,
    val importDir: File,
) {
    val ready get() = jreOk && lwjglOk && missingNative.isEmpty() && missingRenderer.isEmpty()

    fun lines(): List<String> = buildList {
        add(if (jreOk) "[OK] JRE $javaMajor found: ${jreDir.path}" else "[W] JRE $javaMajor missing: expected ${jreDir.path}/lib/server/libjvm.so")
        add(if (lwjglOk) "[OK] LWJGL3 jars found: ${lwjglDir.path}" else "[W] LWJGL3 (ARM64 build) missing: put jars in ${lwjglDir.path}")
        if (missingNative.isEmpty()) add("[OK] Core native libs present") else add("[W] Missing in jniLibs/arm64-v8a: ${missingNative.joinToString()}")
        if (missingRenderer.isEmpty()) add("[OK] Renderer libs present") else add("[W] Renderer libs missing: ${missingRenderer.joinToString()}")
        if (!ready) add("[W] Drop runtime ZIPs into: ${importDir.path} (jre$javaMajor.zip, lwjgl3.zip)")
    }
}

sealed class HandoffResult {
    object Launched : HandoffResult()
    data class Blocked(val reasons: List<String>) : HandoffResult()
    data class Failed(val message: String) : HandoffResult()
}

fun interface NativeHandoff {
    fun start(plan: LaunchPlan, report: RuntimeReport, log: (String) -> Unit): HandoffResult
}

class PojavStyleHandoff : NativeHandoff {
    override fun start(plan: LaunchPlan, report: RuntimeReport, log: (String) -> Unit): HandoffResult {
        if (!report.ready) {
            return HandoffResult.Blocked(report.lines().filter { it.startsWith("[W]") }.map { it.removePrefix("[W] ") })
        }
        return try {
            System.loadLibrary("pojavexec")
            HandoffResult.Blocked(
                listOf(
                    "libpojavexec loaded, but the JNI bridge class matching that .so is not part of this APK.",
                    "Add the Kotlin/Java class whose package/name matches the .so's exported symbols and call it from a NativeHandoff.",
                ),
            )
        } catch (e: UnsatisfiedLinkError) {
            HandoffResult.Blocked(listOf("libpojavexec.so could not be loaded: ${e.message}"))
        }
    }
}

class GameLaunchBridge(private val ctx: Context, private val gameDir: File) {

    var handoff: NativeHandoff = PojavStyleHandoff()

    val runtimeRoot = File(ctx.filesDir, "runtime")
    val importDir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "runtime-import")
    private val planFile = File(ctx.filesDir, "launch/launch_plan.json")

    fun ensureDirs() {
        importDir.mkdirs(); runtimeRoot.mkdirs(); gameDir.mkdirs()
        File(gameDir, "mods").mkdirs(); File(gameDir, "shaderpacks").mkdirs(); File(gameDir, "resourcepacks").mkdirs()
    }

    fun importRuntimeZips(log: (String) -> Unit) {
        importDir.listFiles { f -> f.isFile && f.name.endsWith(".zip") }?.forEach { zip ->
            val target = File(runtimeRoot, zip.name.removeSuffix(".zip"))
            log("Importing runtime archive ${zip.name} -> ${target.path}")
            target.deleteRecursively(); target.mkdirs()
            val canonicalTarget = target.canonicalPath
            ZipInputStream(zip.inputStream().buffered()).use { zin ->
                var e = zin.nextEntry
                while (e != null) {
                    val out = File(target, e.name)
                    check(out.canonicalPath.startsWith(canonicalTarget)) { "Blocked unsafe zip entry ${e!!.name}" }
                    if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { zin.copyTo(it) } }
                    e = zin.nextEntry
                }
            }
            File(target, "bin").listFiles()?.forEach { it.setExecutable(true, false) }
            zip.renameTo(File(zip.path + ".done"))
            log("[OK] Imported ${zip.name}")
        }
    }

    fun inspectRuntime(javaMajor: Int, renderer: Renderer): RuntimeReport {
        val jre = File(runtimeRoot, "jre$javaMajor")
        val lw = File(runtimeRoot, "lwjgl3")
        val nativeDir = File(ctx.applicationInfo.nativeLibraryDir)
        return RuntimeReport(
            javaMajor, jre, File(jre, "lib/server/libjvm.so").isFile,
            lw, lw.listFiles()?.any { it.name.startsWith("lwjgl") && it.name.endsWith(".jar") } == true,
            RuntimeSpec.requiredNative.filter { !File(nativeDir, it).exists() },
            renderer.requiredLibs.filter { !File(nativeDir, it).exists() },
            importDir,
        )
    }

    fun buildPlan(
        s: LaunchSettings,
        v: JSONObject,
        entry: VersionEntry,
        fabric: FabricProfile?,
        classpathItems: List<DownloadItem>,
    ): LaunchPlan {
        val javaMajor = v.optJSONObject("javaVersion")?.optInt("majorVersion", 17) ?: 17
        val javaHome = File(runtimeRoot, "jre$javaMajor").path
        val nativeDir = ctx.applicationInfo.nativeLibraryDir
        val lwjglDir = File(runtimeRoot, "lwjgl3")
        val cache = File(ctx.cacheDir, "jvm-tmp").apply { mkdirs() }

        val jars = classpathItems.filter { it.classpath }.map { it.file.path } +
            (lwjglDir.listFiles { f -> f.name.endsWith(".jar") }?.map { it.path }.orEmpty()) +
            File(gameDir, "versions/${entry.id}/${entry.id}.jar").path

        val xms = minOf(s.ramMb, 1024)
        val jvm = buildList {
            add("-Xms${xms}M"); add("-Xmx${s.ramMb}M"); add("-Xss1M")
            add("-XX:+UseSerialGC")
            add("-Djava.library.path=$nativeDir:$javaHome/lib")
            add("-Dorg.lwjgl.librarypath=$nativeDir")
            add("-Djava.io.tmpdir=${cache.path}")
            add("-Duser.home=${gameDir.path}")
            add("-Dos.name=Linux"); add("-Dfile.encoding=UTF-8")
            add("-Dminecraft.launcher.brand=PandaLancer"); add("-Dminecraft.launcher.version=1.0.0")
            fabric?.jvmArgs?.let { addAll(it) }
        }

        val ph = mapOf(
            "auth_player_name" to s.username, "version_name" to entry.id, "game_directory" to gameDir.path,
            "assets_root" to File(gameDir, "assets").path, "assets_index_name" to v.getJSONObject("assetIndex").getString("id"),
            "auth_uuid" to s.uuid.replace("-", ""), "auth_access_token" to s.accessToken, "user_type" to s.userType,
            "version_type" to "PandaLancer", "clientid" to "", "auth_xuid" to "", "user_properties" to "{}",
        )
        val replace = Regex("""\$\{([a-z_]+)\}""")
        val game = ArrayList<String>()
        gameTemplates(v).forEach { game += replace.replace(it) { m -> ph[m.groupValues[1]] ?: "" } }
        fabric?.gameArgs?.let { game += it }
        val server = s.server.trim()
        if (s.autoConnect && server.isNotEmpty()) {
            if (supportsQuickPlay(entry.id)) { game += "--quickPlayMultiplayer"; game += server }
            else {
                game += "--server"; game += server.substringBefore(":")
                game += "--port"; game += server.substringAfter(":", "25565")
            }
        }

        val env = LinkedHashMap<String, String>().apply {
            putAll(s.renderer.env)
            put("JAVA_HOME", javaHome); put("HOME", gameDir.path); put("POJAV_GAME_DIR", gameDir.path)
            put("LD_LIBRARY_PATH", "$javaHome/lib:$javaHome/lib/server:$nativeDir")
        }
        return LaunchPlan(entry.id, javaMajor, javaHome, fabric?.mainClass ?: v.getString("mainClass"), jvm, jars, game, env, gameDir.path)
    }

    fun writePlan(plan: LaunchPlan): File {
        planFile.parentFile?.mkdirs()
        planFile.writeText(plan.toJson().toString(2))
        return planFile
    }

    private fun gameTemplates(v: JSONObject): List<String> {
        val a = v.optJSONObject("arguments")?.optJSONArray("game")
        if (a != null) return (0 until a.length()).mapNotNull { a.opt(it) as? String }
        return v.optString("minecraftArguments").split(" ").filter { it.isNotBlank() }
    }

    private fun supportsQuickPlay(id: String): Boolean {
        val minor = Regex("""^1\.(\d+)""").find(id)?.groupValues?.get(1)?.toIntOrNull()
        return minor?.let { it >= 20 } ?: id.matches(Regex("""^\d\dw.*"""))
    }
}
