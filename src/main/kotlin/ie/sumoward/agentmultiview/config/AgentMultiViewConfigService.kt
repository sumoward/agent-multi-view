package ie.sumoward.agentmultiview.config

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchService
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Project-scoped service managing `.idea/agent-multi-view.json` with live hot-reload.
 *
 * Designed so AI agents (GitHub Copilot, Claude, etc.) can read and edit the JSON file
 * directly on disk and see the JetBrains Tool Window update immediately without restarting
 * running terminal sessions.
 */
@Service(Service.Level.PROJECT)
class AgentMultiViewConfigService(private val project: Project) : Disposable {

    private val logger = Logger.getInstance(AgentMultiViewConfigService::class.java)
    private val listeners = CopyOnWriteArrayList<(AgentMultiViewConfig) -> Unit>()
    private val currentConfig = AtomicReference(AgentMultiViewConfig.default())
    private val lastWrittenJson = AtomicReference<String?>(null)
    private val disposed = AtomicBoolean(false)

    private val ioExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "AgentMultiView-ConfigIO").apply { isDaemon = true }
    }
    private var pendingWrite: ScheduledFuture<*>? = null
    private var watchService: WatchService? = null
    private var watchThread: Thread? = null

    val configPath: Path?
        get() = project.basePath?.let { Path.of(it, ".idea", CONFIG_FILENAME) }

    val schemaPath: Path?
        get() = project.basePath?.let { Path.of(it, ".idea", SCHEMA_FILENAME) }

    init {
        ensureFilesInitialized()
        loadFromDisk(notify = false)
        subscribeToVfsChanges()
        startExternalFileWatcher()
    }

    fun getConfig(): AgentMultiViewConfig = currentConfig.get()

    fun addListener(listener: (AgentMultiViewConfig) -> Unit): Disposable {
        listeners.add(listener)
        return Disposable { listeners.remove(listener) }
    }

    /**
     * Updates in-memory configuration immediately, notifies listeners on the EDT,
     * and persists pretty-printed JSON to `.idea/agent-multi-view.json` (debounced).
     */
    fun update(debounceMs: Long = 120L, transform: (AgentMultiViewConfig) -> AgentMultiViewConfig): AgentMultiViewConfig {
        val next = transform(currentConfig.get()).normalized()
        if (next == currentConfig.get()) return next
        currentConfig.set(next)
        notifyListeners(next)
        scheduleWriteToDisk(next, debounceMs)
        return next
    }

    fun reloadFromDisk(): AgentMultiViewConfig {
        loadFromDisk(notify = true)
        return currentConfig.get()
    }

    private fun ensureFilesInitialized() {
        val cfg = configPath ?: return
        val schema = schemaPath ?: return
        try {
            Files.createDirectories(cfg.parent)
            if (!Files.exists(schema)) {
                val schemaBytes = javaClass.getResourceAsStream("/schemas/$SCHEMA_FILENAME")?.readAllBytes()
                if (schemaBytes != null) {
                    Files.write(schema, schemaBytes)
                }
            }
            if (!Files.exists(cfg)) {
                val json = AgentMultiViewConfig.default().toJson()
                lastWrittenJson.set(json)
                Files.writeString(cfg, json, StandardCharsets.UTF_8)
            }
        } catch (t: Throwable) {
            logger.warn("Could not initialize Agent Multi-View config files", t)
        }
    }

    private fun loadFromDisk(notify: Boolean) {
        val cfg = configPath ?: return
        if (!Files.exists(cfg)) return
        try {
            val raw = Files.readString(cfg, StandardCharsets.UTF_8)
            if (raw == lastWrittenJson.get()) return
            val parsed = AgentMultiViewConfig.fromJson(raw)
            val prev = currentConfig.getAndSet(parsed)
            if (notify && parsed != prev) {
                notifyListeners(parsed)
            }
        } catch (t: Throwable) {
            logger.warn("Failed to read $cfg; keeping current config", t)
        }
    }

    private fun scheduleWriteToDisk(config: AgentMultiViewConfig, debounceMs: Long) {
        val cfg = configPath ?: return
        pendingWrite?.cancel(false)
        pendingWrite = ioExecutor.schedule({
            if (disposed.get()) return@schedule
            try {
                Files.createDirectories(cfg.parent)
                val json = config.toJson()
                lastWrittenJson.set(json)
                Files.writeString(cfg, json, StandardCharsets.UTF_8)
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(cfg)
            } catch (t: Throwable) {
                logger.warn("Failed to write $cfg", t)
            }
        }, debounceMs, TimeUnit.MILLISECONDS)
    }

    private fun subscribeToVfsChanges() {
        project.messageBus.connect(this).subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: MutableList<out VFileEvent>) {
                    val target = configPath?.toString()?.replace('\\', '/') ?: return
                    val touched = events.any { it.path.replace('\\', '/') == target }
                    if (touched) {
                        ioExecutor.schedule({ loadFromDisk(notify = true) }, 60, TimeUnit.MILLISECONDS)
                    }
                }
            }
        )
    }

    private fun startExternalFileWatcher() {
        val dir = configPath?.parent ?: return
        if (!Files.isDirectory(dir)) return
        try {
            val ws = FileSystems.getDefault().newWatchService()
            dir.register(
                ws,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_CREATE
            )
            watchService = ws
            watchThread = Thread({
                while (!disposed.get()) {
                    val key = try {
                        ws.take()
                    } catch (_: Throwable) {
                        break
                    }
                    var configChanged = false
                    for (event in key.pollEvents()) {
                        val changedName = event.context()?.toString()
                        if (changedName == CONFIG_FILENAME) {
                            configChanged = true
                        }
                    }
                    key.reset()
                    if (configChanged && !disposed.get()) {
                        ioExecutor.schedule({ loadFromDisk(notify = true) }, 80, TimeUnit.MILLISECONDS)
                    }
                }
            }, "AgentMultiView-FileWatcher").apply {
                isDaemon = true
                start()
            }
        } catch (t: Throwable) {
            logger.warn("External WatchService unavailable; relying on IntelliJ VFS events", t)
        }
    }

    private fun notifyListeners(config: AgentMultiViewConfig) {
        val app = ApplicationManager.getApplication()
        if (app != null && !app.isDispatchThread) {
            app.invokeLater {
                if (!disposed.get()) {
                    listeners.forEach { it(config) }
                }
            }
        } else {
            listeners.forEach { it(config) }
        }
    }

    override fun dispose() {
        disposed.set(true)
        pendingWrite?.cancel(false)
        try {
            watchService?.close()
        } catch (_: Throwable) {
        }
        watchThread?.interrupt()
        ioExecutor.shutdownNow()
        listeners.clear()
    }

    companion object {
        const val CONFIG_FILENAME = "agent-multi-view.json"
        const val SCHEMA_FILENAME = "agent-multi-view.schema.json"

        fun getInstance(project: Project): AgentMultiViewConfigService =
            project.getService(AgentMultiViewConfigService::class.java)
    }
}
