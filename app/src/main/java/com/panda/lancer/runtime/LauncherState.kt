package com.panda.lancer.runtime

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.panda.lancer.data.DeviceCode
import com.panda.lancer.data.Loader
import com.panda.lancer.data.MicrosoftAuth
import com.panda.lancer.data.MojangDownloader
import com.panda.lancer.data.OfflineAccount
import com.panda.lancer.data.VersionEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LaunchPhase(val busy: Boolean) {
    Idle(false), FetchingManifest(true), Downloading(true), CheckingRuntime(true), Launching(true),
    Running(false), Blocked(false), Error(false),
}

data class UiState(
    val username: String,
    val uuid: String,
    val accessToken: String = "0",
    val microsoftLinked: Boolean = false,
    val msDeviceCode: DeviceCode? = null,
    val versions: List<VersionEntry> = emptyList(),
    val selectedVersion: String = "1.21.11",
    val loader: Loader = Loader.FABRIC,
    val showSnapshots: Boolean = false,
    val showVersionPicker: Boolean = false,
    val ramMb: Int = 2048,
    val minRamMb: Int = 1024,
    val maxRamMb: Int = 4096,
    val deviceRamMb: Int = 0,
    val renderer: Renderer = Renderer.GL4ES,
    val server: String = "",
    val autoConnect: Boolean = false,
    val phase: LaunchPhase = LaunchPhase.Idle,
    val progress: Float = 0f,
    val statusText: String = "Ready to play",
    val logs: List<String> = emptyList(),
    val showLogs: Boolean = false,
)

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app.applicationContext
    private val prefs = ctx.getSharedPreferences("panda_lancer", Context.MODE_PRIVATE)
    private val gameDir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "game")
    private val bridge = GameLaunchBridge(ctx, gameDir)
    private val logFile = File(gameDir, "logs/launcher.log")
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _state = MutableStateFlow(loadInitial())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var job: Job? = null
    private var lastProgressAt = 0L

    init {
        bridge.ensureDirs()
        log("Panda Lancer ready")
        log("Game dir: ${gameDir.path}")
        log("Runtime import dir: ${bridge.importDir.path}")
        refreshVersions()
    }

    private fun loadInitial(): UiState {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val totalMb = (mi.totalMem / 1048576L).toInt()
        val maxMb = ((totalMb * 0.65).toInt() / 256 * 256).coerceIn(1024, 8192)
        val name = prefs.getString("username", "Steve") ?: "Steve"
        return UiState(
            username = name,
            uuid = OfflineAccount.uuidFor(name),
            accessToken = prefs.getString("ms_token", null) ?: "0",
            microsoftLinked = prefs.getString("ms_token", null) != null,
            selectedVersion = prefs.getString("version", "1.21.11") ?: "1.21.11",
            loader = runCatching { Loader.valueOf(prefs.getString("loader", "FABRIC")!!) }.getOrDefault(Loader.FABRIC),
            ramMb = prefs.getInt("ram", 2048).coerceIn(1024, maxMb),
            maxRamMb = maxMb, deviceRamMb = totalMb,
            renderer = runCatching { Renderer.valueOf(prefs.getString("renderer", "GL4ES")!!) }.getOrDefault(Renderer.GL4ES),
            server = prefs.getString("server", "") ?: "",
            autoConnect = prefs.getBoolean("autoconnect", false),
        )
    }

    fun log(msg: String) {
        val line = "${timeFmt.format(Date())}  $msg"
        _state.update { it.copy(logs = (it.logs + line).takeLast(600)) }
        runCatching { logFile.parentFile?.mkdirs(); logFile.appendText(line + "\n") }
    }
    fun clearLogs() = _state.update { it.copy(logs = emptyList()) }
    fun setShowLogs(v: Boolean) = _state.update { it.copy(showLogs = v) }

    fun setUsername(raw: String) {
        val n = raw.filter { it.isLetterOrDigit() || it == '_' }.take(16)
        prefs.edit().putString("username", n).apply()
        _state.update { it.copy(username = n, uuid = if (it.microsoftLinked) it.uuid else OfflineAccount.uuidFor(n)) }
    }
    fun setVersion(id: String) { prefs.edit().putString("version", id).apply(); _state.update { it.copy(selectedVersion = id, showVersionPicker = false) } }
    fun setLoader(l: Loader) { prefs.edit().putString("loader", l.name).apply(); _state.update { it.copy(loader = l) } }
    fun setRam(mb: Int) { prefs.edit().putInt("ram", mb).apply(); _state.update { it.copy(ramMb = mb) } }
    fun setRenderer(r: Renderer) { prefs.edit().putString("renderer", r.name).apply(); _state.update { it.copy(renderer = r) } }
    fun setServer(s: String) { prefs.edit().putString("server", s).apply(); _state.update { it.copy(server = s) } }
    fun setAutoConnect(b: Boolean) { prefs.edit().putBoolean("autoconnect", b).apply(); _state.update { it.copy(autoConnect = b) } }
    fun setShowSnapshots(b: Boolean) = _state.update { it.copy(showSnapshots = b) }
    fun setVersionPicker(b: Boolean) = _state.update { it.copy(showVersionPicker = b) }

    fun refreshVersions() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val list = MojangDownloader(gameDir, ::log).fetchManifest()
                _state.update { it.copy(versions = list) }
            } catch (e: Throwable) { log("[W] Could not load version list: ${e.message}") }
        }
    }

    fun startMicrosoftLogin() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val auth = MicrosoftAuth()
                val dc = auth.requestDeviceCode()
                _state.update { it.copy(msDeviceCode = dc) }
                log("Microsoft sign-in: open ${dc.verificationUri} and enter code ${dc.userCode}")
                val s = auth.pollForSession(dc)
                prefs.edit().putString("ms_token", s.accessToken).putString("username", s.name).apply()
                _state.update { it.copy(msDeviceCode = null, microsoftLinked = true, username = s.name, uuid = s.uuid, accessToken = s.accessToken) }
                log("[OK] Signed in as ${s.name}")
            } catch (e: Throwable) {
                _state.update { it.copy(msDeviceCode = null) }
                log("[E] ${e.message}")
                setShowLogs(true)
            }
        }
    }

    fun signOutMicrosoft() {
        prefs.edit().remove("ms_token").apply()
        val n = prefs.getString("username", "Steve") ?: "Steve"
        _state.update { it.copy(microsoftLinked = false, accessToken = "0", uuid = OfflineAccount.uuidFor(n)) }
    }

    fun cancel() { job?.cancel() }

    fun launch() {
        if (_state.value.phase.busy) return
        job = viewModelScope.launch(Dispatchers.IO) {
            try {
                runLaunch()
            } catch (e: CancellationException) {
                setPhase(LaunchPhase.Idle, "Cancelled", 0f); log("Cancelled by user"); throw e
            } catch (e: Throwable) {
                log("[E] ${e.message ?: e.javaClass.simpleName}")
                setPhase(LaunchPhase.Error, e.message ?: "Launch failed", 0f)
                setShowLogs(true)
            }
        }
    }

    private suspend fun runLaunch() {
        val st = _state.value
        val dl = MojangDownloader(gameDir, ::log)

        setPhase(LaunchPhase.FetchingManifest, "Reading Mojang manifest…", 0f)
        val versions = st.versions.ifEmpty { dl.fetchManifest().also { l -> _state.update { it.copy(versions = l) } } }
        val entry = versions.firstOrNull { it.id == st.selectedVersion } ?: error("Version ${st.selectedVersion} not found in Mojang manifest")
        val vjson = dl.fetchVersionJson(entry)
        val fabric = if (st.loader == Loader.FABRIC) dl.resolveFabric(entry.id) else null

        setPhase(LaunchPhase.Downloading, "Preparing downloads…", 0f)
        val items = dl.planDownloads(vjson, fabric?.libraries.orEmpty(), entry.id)
        dl.downloadAll(items) { done, total ->
            val now = System.currentTimeMillis()
            if (now - lastProgressAt > 120 || done >= total) {
                lastProgressAt = now
                val p = (done.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
                setPhase(LaunchPhase.Downloading, "Downloading ${(p * 100).toInt()}%", p)
            }
        }

        setPhase(LaunchPhase.CheckingRuntime, "Checking runtime…", 1f)
        bridge.importRuntimeZips(::log)
        val settings = LaunchSettings(
            st.username, st.uuid, st.accessToken, if (st.microsoftLinked) "msa" else "legacy",
            st.ramMb, st.renderer, st.loader, st.server, st.autoConnect,
        )
        val plan = bridge.buildPlan(settings, vjson, entry, fabric, items)
        val report = bridge.inspectRuntime(plan.javaMajor, st.renderer)
        report.lines().forEach(::log)
        log("Launch plan saved: ${bridge.writePlan(plan).path}")
        log("JVM: -Xmx${st.ramMb}M | main: ${plan.mainClass} | renderer: ${st.renderer.short}")

        setPhase(LaunchPhase.Launching, "Handing off to runtime…", 1f)
        when (val r = bridge.handoff.start(plan, report, ::log)) {
            is HandoffResult.Launched -> setPhase(LaunchPhase.Running, "Game is running", 1f)
            is HandoffResult.Blocked -> {
                r.reasons.forEach { log("[W] $it") }
                setPhase(LaunchPhase.Blocked, "Game files ready • native runtime missing", 1f)
                setShowLogs(true)
            }
            is HandoffResult.Failed -> error(r.message)
        }
    }

    private fun setPhase(p: LaunchPhase, text: String, progress: Float) =
        _state.update { it.copy(phase = p, statusText = text, progress = progress) }
}
