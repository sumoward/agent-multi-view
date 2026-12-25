package ie.sumoward.agentmultiview.config

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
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
 * Writes atomically via temp file + rename and uses [AgentMultiViewConfig.tryParseJson]
 * on reload so transient mid-save truncations or syntax typos never reset a running
 * layout back to factory defaults.
 */
@Service(Service.Level.PROJECT)
class AgentMultiViewConfigService(private val project: Project) : Disposable {

    private val logger = Logger.getInstance(AgentMultiViewConfigService::class.java)
    private val listeners = CopyOnWriteArrayList<(AgentMultiViewConfig) -> Unit>()
    private val currentConfig = AtomicReference(AgentMultiViewConfig.default())
    private val disposed = AtomicBoolean(false)
    private val lock = Any()
    private val diskLock = Any()
    private val configFile = AgentMultiViewConfigFile()

    private val ioExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "AgentMultiView-ConfigIO").apply { isDaemon = true }
    }
    private var pendingWrite: ScheduledFuture<*>? = null
    private var pendingReload: ScheduledFuture<*>? = null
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
     * Thread-safely updates in-memory configuration, notifies UI listeners on the EDT,
     * and persists pretty-printed JSON atomically to `.idea/agent-multi-view.json` (debounced).
     */
    fun update(debounceMs: Long = 120L, transform: (AgentMultiViewConfig) -> AgentMultiViewConfig): AgentMultiViewConfig {
        val next: AgentMultiViewConfig
        synchronized(lock) {
            val prev = currentConfig.get()
            next = transform(prev).normalized()
            if (next == prev) return next
            currentConfig.set(next)
            scheduleWriteToDiskLocked(next, debounceMs)
        }
        notifyListeners(next)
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
            val schemaBytes = javaClass.getResourceAsStream("/schemas/$SCHEMA_FILENAME")?.use { it.readAllBytes() }
            if (schemaBytes != null) {
                val existing = if (Files.exists(schema)) runCatching { Files.readAllBytes(schema) }.getOrNull() else null
                if (existing == null || !existing.contentEquals(schemaBytes)) {
                    writeAtomically(schema, schemaBytes)
                }
            }
            if (!Files.exists(cfg)) {
                configFile.writeIfUnchanged(cfg, currentConfig.get())
            }
        } catch (t: Throwable) {
            logger.warn("Could not initialize Agent Multi-View config files", t)
        }
    }

    private fun loadFromDisk(notify: Boolean) {
        if (disposed.get() || project.isDisposed) return
        val cfg = configPath ?: return
        try {
            val changed = synchronized(diskLock) {
                val parsed = configFile.reload(cfg)?.getOrElse { err ->
                    logger.debug("Ignoring incomplete or invalid $CONFIG_FILENAME on reload: ${err.message}")
                    return
                } ?: return
                synchronized(lock) {
                    pendingWrite?.cancel(false)
                    pendingWrite = null
                    if (parsed == currentConfig.get()) null else {
                        currentConfig.set(parsed)
                        parsed
                    }
                }
            }
            if (notify && changed != null) notifyListeners(changed)
        } catch (t: Throwable) {
            logger.warn("Failed to read $cfg; keeping current config", t)
        }
    }

    private fun scheduleWriteToDiskLocked(config: AgentMultiViewConfig, debounceMs: Long) {
        val cfg = configPath ?: return
        pendingWrite?.cancel(false)
        pendingWrite = ioExecutor.schedule({
            try {
                val written = synchronized(diskLock) {
                    if (disposed.get() || project.isDisposed || currentConfig.get() !== config) return@schedule
                    Files.createDirectories(cfg.parent)
                    configFile.writeIfUnchanged(cfg, config)
                }
                if (written) VfsUtil.markDirtyAndRefresh(true, false, false, cfg.toFile())
                else loadFromDisk(notify = true)
            } catch (t: Throwable) {
                logger.warn("Failed to write $cfg", t)
            }
        }, debounceMs, TimeUnit.MILLISECONDS)
    }

    private fun scheduleReloadDebounced(delayMs: Long) {
        synchronized(lock) {
            if (disposed.get()) return
            pendingReload?.cancel(false)
            pendingReload = ioExecutor.schedule({ loadFromDisk(notify = true) }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun subscribeToVfsChanges() {
        project.messageBus.connect(this).subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(events: MutableList<out VFileEvent>) {
                    val target = configPath?.toString()?.replace('\\', '/') ?: return
                    val touched = events.any { it.path.replace('\\', '/') == target }
                    if (touched) {
                        scheduleReloadDebounced(75L)
                    }
                }
            }
        )
    }

    private fun startExternalFileWatcher() {
        val dir = configPath?.parent ?: return
        if (!Files.isDirectory(dir)) return
        var watcher: WatchService? = null
        try {
            val ws = FileSystems.getDefault().newWatchService().also { watcher = it }
            dir.register(
                ws,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE
            )
            watchService = ws
            watchThread = Thread({
                ws.use {
                    while (!disposed.get()) {
                        val key = try {
                            ws.take()
                        } catch (_: ClosedWatchServiceException) {
                            break
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                        val configChanged = key.pollEvents().any { event ->
                            event.kind() == StandardWatchEventKinds.OVERFLOW ||
                                event.context()?.toString() == CONFIG_FILENAME
                        }
                        if (configChanged) scheduleReloadDebounced(90L)
                        if (!key.reset()) break
                    }
                }
            }, "AgentMultiView-FileWatcher").apply {
                isDaemon = true
                start()
            }
        } catch (t: Throwable) {
            runCatching { watcher?.close() }
            logger.warn("External WatchService unavailable; relying on IntelliJ VFS events", t)
        }
    }

    private fun notifyListeners(config: AgentMultiViewConfig) {
        val app = ApplicationManager.getApplication()
        if (app != null && !app.isDispatchThread) {
            app.invokeLater {
                if (!disposed.get() && !project.isDisposed && currentConfig.get() === config) {
                    listeners.forEach { it(config) }
                }
            }
        } else if (!disposed.get() && !project.isDisposed && currentConfig.get() === config) {
            listeners.forEach { it(config) }
        }
    }

    override fun dispose() {
        disposed.set(true)
        synchronized(lock) {
            pendingWrite?.cancel(false)
            pendingReload?.cancel(false)
        }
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

internal class AgentMultiViewConfigFile {
    private var lastObservedJson: String? = null

    fun reload(path: Path): Result<AgentMultiViewConfig>? {
        val raw = read(path)
        if (raw == lastObservedJson) return null
        if (raw == null) {
            lastObservedJson = null
            return null
        }
        return AgentMultiViewConfig.tryParseJson(raw).onSuccess { lastObservedJson = raw }
    }

    fun writeIfUnchanged(path: Path, config: AgentMultiViewConfig): Boolean {
        val raw = read(path)
        if (raw != null && raw != lastObservedJson) return false
        val json = config.toJson()
        writeAtomically(path, json.toByteArray(StandardCharsets.UTF_8))
        lastObservedJson = json
        return true
    }

    private fun read(path: Path): String? =
        if (Files.notExists(path)) null else Files.readString(path, StandardCharsets.UTF_8)
}

internal fun writeAtomically(target: Path, bytes: ByteArray) {
    val tmp = Files.createTempFile(target.parent, target.fileName.toString(), ".tmp")
    try {
        Files.write(tmp, bytes)
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        Files.deleteIfExists(tmp)
    }
}
