package com.mineserve.mobile.ai

import android.os.StatFs
import android.util.Log
import com.mineserve.ai.api.AiAgentSettings
import com.mineserve.ai.api.AiApprovalDecision
import com.mineserve.ai.api.AiApprovalRequest
import com.mineserve.ai.api.AiAttachment
import com.mineserve.ai.api.AiAuditEntry
import com.mineserve.ai.api.AiChatMessage
import com.mineserve.ai.api.AiConnectionTestResult
import com.mineserve.ai.api.AiContextCompactionRequest
import com.mineserve.ai.api.AiContextCompactionResult
import com.mineserve.ai.api.AiContextMessagePreview
import com.mineserve.ai.api.AiContextSnapshot
import com.mineserve.ai.api.AiDiagnosticReportInfo
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.ai.api.AiExecutionState
import com.mineserve.ai.api.AiHostBridge
import com.mineserve.ai.api.AiJobSnapshot
import com.mineserve.ai.api.AiMessageRole
import com.mineserve.ai.api.AiOperationMode
import com.mineserve.ai.api.AiPermissionMode
import com.mineserve.ai.api.AiProviderProfile
import com.mineserve.ai.api.AiReasoningEffort
import com.mineserve.ai.api.AiRemoteMcpServer
import com.mineserve.ai.api.AiSearchBackendProbeResult
import com.mineserve.ai.api.AiSession
import com.mineserve.ai.api.AiToolDefinition
import com.mineserve.ai.api.AiToolPack
import com.mineserve.ai.api.AiToolResult
import com.mineserve.ai.api.AiTurnCallbacks
import com.mineserve.ai.api.AiTurnRequest
import com.mineserve.ai.api.AiWebSearchDepth
import com.mineserve.ai.api.AiWebSearchProvider
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerPort
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.Tls13Compat
import com.mineserve.mobile.mcp.McpServerManager
import com.mineserve.mobile.server.PowerNukkitXConfigManager
import com.mineserve.mobile.server.ServerPropertiesManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * 应用级 AI Agent 管理器（挂在 [McApplication] 上）。
 *
 * 切页或旋转屏幕不会中断进行中的多步 Agent 任务；
 * 仅在进入 AI 页面或后台恢复时才按需加载磁盘状态与动态 DEX 运行时，冷启动零阻塞。
 */
class AiAgentManager(
    private val app: McApplication,
    private val repo: ServerRepository,
    private val mcp: McpServerManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val vault = AiCredentialVault(app)
    val configStore = AiConfigStore(app)
    val sessionStore = AiSessionStore(app)
    val installer = AiComponentInstaller(app)
    val runtimeLoader = AiRuntimeLoader(app, installer)
    val attachmentManager = AiAttachmentManager(app)
    val diagnosticReporter = AiDiagnosticReporter(app)
    val uiController = InAppUiController()

    val componentStatus: StateFlow<AiComponentStatus> = installer.status

    private val _settings = MutableStateFlow(AiAgentSettings())
    val settings: StateFlow<AiAgentSettings> = _settings.asStateFlow()

    private val _uiPrefs = MutableStateFlow(AiHostUiPrefs())
    val uiPrefs: StateFlow<AiHostUiPrefs> = _uiPrefs.asStateFlow()

    private val _profiles = MutableStateFlow<List<AiProviderProfile>>(emptyList())
    val profiles: StateFlow<List<AiProviderProfile>> = _profiles.asStateFlow()

    private val _toolPack = MutableStateFlow(AiToolPack())
    val toolPack: StateFlow<AiToolPack> = _toolPack.asStateFlow()

    private val _sessions = MutableStateFlow<List<AiSession>>(emptyList())
    val sessions: StateFlow<List<AiSession>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow("")
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()

    private val _activeSession = MutableStateFlow<AiSession?>(null)
    val activeSession: StateFlow<AiSession?> = _activeSession.asStateFlow()

    private val _pendingApproval = MutableStateFlow<AiApprovalRequest?>(null)
    val pendingApproval: StateFlow<AiApprovalRequest?> = _pendingApproval.asStateFlow()

    private val _auditLog = MutableStateFlow<List<AiAuditEntry>>(emptyList())
    val auditLog: StateFlow<List<AiAuditEntry>> = _auditLog.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isCompacting = MutableStateFlow(false)
    val isCompacting: StateFlow<Boolean> = _isCompacting.asStateFlow()

    /** 统一实时执行态快照：同时驱动应用内悬浮 UI 与应用外系统悬浮窗。 */
    val liveExecution: StateFlow<AiLiveExecutionSnapshot> = combine(
        _activeSession,
        _isBusy,
        _pendingApproval,
        _isCompacting
    ) { session, busy, approval, compacting ->
        AiExecutionSnapshotMapper.from(
            session = session,
            isBusy = busy,
            pendingApproval = approval,
            isCompacting = compacting
        )
    }.stateIn(scope, SharingStarted.Eagerly, AiLiveExecutionSnapshot())

    private val _credentialRevision = MutableStateFlow(0)
    val credentialRevision: StateFlow<Int> = _credentialRevision.asStateFlow()

    private val _vaultError = MutableStateFlow<String?>(null)
    val vaultError: StateFlow<String?> = _vaultError.asStateFlow()

    fun clearVaultError() {
        _vaultError.value = null
    }

    private fun putSecretSafely(keyId: String, value: String) {
        runCatching {
            vault.putSecret(keyId, value)
            _vaultError.value = null
        }.onFailure { e ->
            _vaultError.value = e.message ?: "设备密钥库不可用，密钥保存失败"
        }
    }

    private val stateLock = Any()
    private val sessionLock = Any()

    @Volatile
    private var initialized = false
    @Volatile
    private var initJob: Job? = null
    @Volatile
    private var settingsMutatedBeforeInit = false
    @Volatile
    private var uiPrefsMutatedBeforeInit = false
    @Volatile
    private var profilesMutatedBeforeInit = false
    @Volatile
    private var activeRunJob: Job? = null
    @Volatile
    private var activeInstallJob: Job? = null
    private val activeRunToken = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var approvalDeferred: CompletableDeferred<AiApprovalDecision>? = null

    /** 按需初始化磁盘配置、会话检查点与已安装组件状态（幂等，IO 线程执行）。 */
    fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            initJob = scope.launch {
                val snap = configStore.load()
                synchronized(stateLock) {
                    if (!settingsMutatedBeforeInit) {
                        _settings.value = snap.settings
                    }
                    if (!uiPrefsMutatedBeforeInit) {
                        _uiPrefs.value = snap.uiPrefs
                    }
                    if (!profilesMutatedBeforeInit) {
                        _profiles.value = snap.profiles
                    }
                }
                installer.refreshLocalStatus()
                _toolPack.value = installer.loadToolPack()
                _auditLog.value = sessionStore.loadAuditLog()
                val loadedSessions = sessionStore.listSessionsRecoveringInterrupted()
                synchronized(sessionLock) {
                    val existing = _sessions.value
                    if (loadedSessions.isEmpty() && existing.isEmpty()) {
                        val fresh = newEmptySession()
                        sessionStore.saveSession(fresh)
                        _sessions.value = listOf(fresh)
                        selectSessionInternal(fresh.id)
                    } else if (existing.isEmpty()) {
                        _sessions.value = loadedSessions
                        selectSessionInternal(loadedSessions.first().id)
                    } else {
                        val merged = (existing + loadedSessions).distinctBy { it.id }
                            .sortedByDescending { it.updatedAtMs }
                        _sessions.value = merged
                        if (_activeSession.value == null && merged.isNotEmpty()) {
                            selectSessionInternal(merged.first().id)
                        }
                    }
                }
            }
        }
    }

    // ── 组件联网下载 / 更新 / 导入 / 卸载 ─────────────────────────

    fun installOrUpdateComponents() {
        ensureInitialized()
        if (installer.status.value.installing) return
        activeInstallJob = scope.launch {
            initJob?.join()
            val mirror = repo.currentConfig().downloadMirror
            val res = installer.installOrUpdate(mirror, _settings.value.customManifestUrl)
            if (res.isSuccess) {
                runtimeLoader.invalidate()
                _toolPack.value = installer.loadToolPack()
            }
            activeInstallJob = null
        }
    }

    fun cancelComponentInstall() {
        activeInstallJob?.cancel()
        activeInstallJob = null
        installer.cancelOngoingInstall()
    }

    fun checkComponentUpdate() {
        ensureInitialized()
        if (installer.status.value.checkingUpdate) return
        scope.launch {
            initJob?.join()
            installer.checkForUpdate(repo.currentConfig().downloadMirror, _settings.value.customManifestUrl)
        }
    }

    fun importLocalDex(input: InputStream, versionLabel: String = "local", onDone: (Result<Unit>) -> Unit = {}) {
        ensureInitialized()
        scope.launch {
            val res = installer.importLocalDex(input, versionLabel)
            if (res.isSuccess) {
                runtimeLoader.invalidate()
                _toolPack.value = installer.loadToolPack()
            }
            onDone(res)
        }
    }

    fun importLocalToolPack(input: InputStream, onDone: (Result<AiToolPack>) -> Unit = {}) {
        ensureInitialized()
        scope.launch {
            val res = installer.importLocalToolPack(input)
            if (res.isSuccess) {
                _toolPack.value = res.getOrDefault(AiToolPack())
            }
            onDone(res)
        }
    }

    fun uninstallComponents() {
        ensureInitialized()
        stopActiveRun()
        scope.launch {
            runtimeLoader.invalidate()
            installer.uninstallComponents()
            _toolPack.value = AiToolPack()
        }
    }

    // ── 配置与多供应商密钥管理 ────────────────────────────────────

    fun activeProfile(): AiProviderProfile? {
        val list = _profiles.value
        val activeId = _settings.value.activeProfileId
        return list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
    }

    fun hasApiKey(profileId: String): Boolean = vault.hasSecret(profileKeyId(profileId))

    fun maskedApiKey(profileId: String): String = vault.maskedSecret(profileKeyId(profileId))

    fun saveProfile(profile: AiProviderProfile, newApiKey: String?, setActive: Boolean = true) {
        ensureInitialized()
        val snapToSave = synchronized(stateLock) {
            profilesMutatedBeforeInit = true
            val updatedList = _profiles.value.let { list ->
                val idx = list.indexOfFirst { it.id == profile.id }
                if (idx >= 0) list.toMutableList().also { it[idx] = profile } else list + profile
            }
            val nextSettings = if (setActive || _settings.value.activeProfileId.isBlank()) {
                settingsMutatedBeforeInit = true
                _settings.value.copy(activeProfileId = profile.id)
            } else {
                _settings.value
            }
            _profiles.value = updatedList
            _settings.value = nextSettings
            AiConfigStore.Snapshot(nextSettings, updatedList, _uiPrefs.value)
        }
        scope.launch {
            initJob?.join()
            if (newApiKey != null) {
                putSecretSafely(profileKeyId(profile.id), newApiKey.trim())
                _credentialRevision.value++
            }
            configStore.save(snapToSave)
        }
    }

    fun selectProfile(profileId: String) {
        ensureInitialized()
        if (_profiles.value.none { it.id == profileId }) return
        updateSettings { it.copy(activeProfileId = profileId) }
    }

    fun deleteProfile(profileId: String) {
        ensureInitialized()
        val snapToSave = synchronized(stateLock) {
            profilesMutatedBeforeInit = true
            settingsMutatedBeforeInit = true
            val remaining = _profiles.value.filterNot { it.id == profileId }
            val nextActive = if (_settings.value.activeProfileId == profileId) {
                remaining.firstOrNull()?.id.orEmpty()
            } else {
                _settings.value.activeProfileId
            }
            val nextSettings = _settings.value.copy(activeProfileId = nextActive)
            _profiles.value = remaining
            _settings.value = nextSettings
            AiConfigStore.Snapshot(nextSettings, remaining, _uiPrefs.value)
        }
        scope.launch {
            initJob?.join()
            vault.deleteSecret(profileKeyId(profileId))
            _credentialRevision.value++
            configStore.save(snapToSave)
        }
    }

    fun updateSettings(transform: (AiAgentSettings) -> AiAgentSettings) {
        ensureInitialized()
        val snapToSave = synchronized(stateLock) {
            settingsMutatedBeforeInit = true
            val next = transform(_settings.value)
            _settings.value = next
            AiConfigStore.Snapshot(next, _profiles.value, _uiPrefs.value)
        }
        scope.launch {
            initJob?.join()
            configStore.save(snapToSave)
        }
    }

    fun updateUiPrefs(transform: (AiHostUiPrefs) -> AiHostUiPrefs) {
        ensureInitialized()
        val snapToSave = synchronized(stateLock) {
            uiPrefsMutatedBeforeInit = true
            val next = transform(_uiPrefs.value)
            _uiPrefs.value = next
            AiConfigStore.Snapshot(_settings.value, _profiles.value, next)
        }
        scope.launch {
            initJob?.join()
            configStore.save(snapToSave)
        }
    }

    fun setAmbientGlowEnabled(enabled: Boolean) {
        updateUiPrefs { it.copy(ambientGlowEnabled = enabled) }
    }

    fun setBackgroundOverlayEnabled(enabled: Boolean) {
        updateUiPrefs { it.copy(backgroundOverlayEnabled = enabled) }
    }

    fun saveRemoteMcpServer(server: AiRemoteMcpServer, bearerToken: String?) {
        ensureInitialized()
        updateSettings { cfg ->
            val list = cfg.remoteMcpServers.toMutableList()
            val idx = list.indexOfFirst { it.id == server.id }
            if (idx >= 0) list[idx] = server else list.add(server)
            cfg.copy(remoteMcpServers = list)
        }
        if (bearerToken != null) {
            scope.launch {
                putSecretSafely(remoteMcpKeyId(server.id), bearerToken.trim())
                _credentialRevision.value++
            }
        }
    }

    fun deleteRemoteMcpServer(serverId: String) {
        ensureInitialized()
        updateSettings { cfg ->
            cfg.copy(remoteMcpServers = cfg.remoteMcpServers.filterNot { it.id == serverId })
        }
        scope.launch {
            vault.deleteSecret(remoteMcpKeyId(serverId))
            _credentialRevision.value++
        }
    }

    fun hasWebSearchApiKey(provider: AiWebSearchProvider = _settings.value.webSearchProvider): Boolean =
        vault.hasSecret(webSearchKeyId(provider)) || vault.hasSecret(WEB_SEARCH_KEY_ID)

    fun maskedWebSearchApiKey(provider: AiWebSearchProvider = _settings.value.webSearchProvider): String {
        val scoped = vault.maskedSecret(webSearchKeyId(provider))
        return scoped.ifEmpty { vault.maskedSecret(WEB_SEARCH_KEY_ID) }
    }

    fun saveWebSearchApiKey(newKey: String, provider: AiWebSearchProvider = _settings.value.webSearchProvider) {
        ensureInitialized()
        val trimmed = newKey.trim()
        val keyId = webSearchKeyId(provider)
        scope.launch {
            if (trimmed.isEmpty()) {
                vault.deleteSecret(keyId)
                vault.deleteSecret(WEB_SEARCH_KEY_ID)
            } else {
                putSecretSafely(keyId, trimmed)
            }
            _credentialRevision.value++
        }
    }

    private fun resolveWebSearchApiKey(provider: AiWebSearchProvider): String {
        val scoped = vault.getSecret(webSearchKeyId(provider))
        if (scoped.isNotBlank()) return scoped
        return vault.getSecret(WEB_SEARCH_KEY_ID)
    }

    fun setOperationMode(mode: AiOperationMode) {
        updateSettings { it.copy(operationMode = mode) }
    }

    fun setPermissionMode(mode: AiPermissionMode) {
        updateSettings { it.copy(permissionMode = mode) }
    }

    fun setWebSearchProvider(provider: AiWebSearchProvider) {
        updateSettings { it.copy(webSearchProvider = provider) }
    }

    fun setWebSearchDepth(depth: AiWebSearchDepth) {
        updateSettings { it.copy(webSearchDepth = depth) }
    }

    fun setWebSearchReaderFallback(enabled: Boolean) {
        updateSettings { it.copy(webSearchReaderFallback = enabled) }
    }

    fun setVisionEnabled(enabled: Boolean) {
        updateSettings { it.copy(visionEnabled = enabled) }
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        updateSettings { it.copy(webSearchEnabled = enabled) }
    }

    fun setReasoningEffort(effort: AiReasoningEffort) {
        updateSettings { it.copy(reasoningEffort = effort) }
    }

    suspend fun probeWebSearchBackends(): List<AiSearchBackendProbeResult> {
        ensureInitialized()
        val ep = runCatching { runtimeLoader.loadOrThrow() }.getOrNull() ?: return emptyList()
        val cfg = _settings.value
        val profile = activeProfile()
        val (wsKey, llmKey) = withContext(Dispatchers.IO) {
            resolveWebSearchApiKey(cfg.webSearchProvider) to
                profile?.let { vault.getSecret(profileKeyId(it.id)) }.orEmpty()
        }
        return ep.probeWebSearchBackends(
            settings = cfg,
            webSearchApiKey = wsKey,
            profile = profile,
            llmApiKey = llmKey,
            bridge = hostBridge
        )
    }

    fun importAttachment(uri: android.net.Uri, onResult: (Result<AiAttachment>) -> Unit) {
        ensureInitialized()
        scope.launch {
            val res = attachmentManager.importFromUri(uri)
            withContext(Dispatchers.Main) { onResult(res) }
        }
    }

    fun removeAttachmentFile(att: AiAttachment) {
        scope.launch { attachmentManager.deleteAttachmentFile(att) }
    }

    suspend fun testConnection(profile: AiProviderProfile, overrideApiKey: String? = null): AiConnectionTestResult {
        val ep = runCatching { runtimeLoader.loadOrThrow() }.getOrElse {
            return AiConnectionTestResult(ok = false, message = it.message ?: "请先下载 AI 运行时组件")
        }
        val key = overrideApiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: withContext(Dispatchers.IO) { vault.getSecret(profileKeyId(profile.id)) }
        return ep.testConnection(profile, key, hostBridge)
    }

    suspend fun fetchModels(profile: AiProviderProfile, overrideApiKey: String? = null): Result<List<String>> {
        val ep = runCatching { runtimeLoader.loadOrThrow() }.getOrElse {
            return Result.failure(it)
        }
        val key = overrideApiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: withContext(Dispatchers.IO) { vault.getSecret(profileKeyId(profile.id)) }
        return ep.fetchModels(profile, key, hostBridge)
    }

    // ── 多会话管理与 Markdown 导出 ────────────────────────────────

    fun createSession(): AiSession {
        ensureInitialized()
        val fresh = synchronized(sessionLock) {
            newEmptySession().also { created ->
                _sessions.value = listOf(created) + _sessions.value
                selectSessionInternal(created.id)
            }
        }
        scope.launch { sessionStore.saveSession(fresh) }
        return fresh
    }

    fun selectSession(sessionId: String) {
        ensureInitialized()
        synchronized(sessionLock) {
            selectSessionInternal(sessionId)
        }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        val clean = newTitle.trim().take(60)
        if (clean.isEmpty()) return
        updateSessionById(sessionId, persist = true) { it.copy(title = clean, updatedAtMs = System.currentTimeMillis()) }
    }

    fun deleteSession(sessionId: String) {
        if (_activeSessionId.value == sessionId && _isBusy.value) {
            stopActiveRun()
        }
        val toRemove = synchronized(sessionLock) {
            val found = _sessions.value.firstOrNull { it.id == sessionId }
            val remaining = _sessions.value.filterNot { it.id == sessionId }
            if (remaining.isEmpty()) {
                val fresh = newEmptySession()
                _sessions.value = listOf(fresh)
                selectSessionInternal(fresh.id)
                scope.launch { sessionStore.saveSession(fresh) }
            } else {
                _sessions.value = remaining
                if (_activeSessionId.value == sessionId) {
                    selectSessionInternal(remaining.first().id)
                }
            }
            found
        }
        scope.launch {
            toRemove?.messages?.flatMap { it.attachments }?.forEach { attachmentManager.deleteAttachmentFile(it) }
            sessionStore.deleteSession(sessionId)
        }
    }

    fun clearAuditLog() {
        _auditLog.value = emptyList()
        scope.launch { sessionStore.clearAuditLog() }
    }

    fun exportActiveSessionMarkdown(): String {
        val session = _activeSession.value ?: return ""
        val ep = runtimeLoader.loadOrNull()
        if (ep != null) return ep.exportSessionMarkdown(session)
        return buildFallbackMarkdown(session)
    }

    // ── 上下文查看 / 压缩 / 工具组重置与基础对话操作 ────────────────

    fun inspectActiveContext(): AiContextSnapshot {
        val session = _activeSession.value ?: return AiContextSnapshot(charBudget = _settings.value.contextCharBudget)
        val settingsSnap = _settings.value
        val ep = runtimeLoader.loadOrNull()
        if (ep != null) {
            val req = AiTurnRequest(
                session = session,
                profile = activeProfile() ?: AiProviderProfile(id = "none", name = "未配置"),
                apiKey = "",
                settings = settingsSnap,
                toolPack = _toolPack.value
            )
            runCatching { return ep.inspectContext(req, hostBridge) }
        }
        return buildFallbackContextSnapshot(session, settingsSnap)
    }

    fun compactActiveContext(
        focusHint: String = "",
        localOnly: Boolean = false,
        onDone: (AiContextCompactionResult) -> Unit = {}
    ) {
        if (_isBusy.value || _isCompacting.value) return
        val session = _activeSession.value ?: return
        ensureInitialized()
        _isCompacting.value = true
        _isBusy.value = true
        scope.launch {
            val result = try {
                initJob?.join()
                val ep = runtimeLoader.loadOrNull()
                if (ep != null) {
                    val profile = activeProfile() ?: AiProviderProfile(id = "none", name = "未配置", baseUrl = "", model = "")
                    val apiKey = if (profile.id != "none") vault.getSecret(profileKeyId(profile.id)) else ""
                    val req = AiContextCompactionRequest(
                        session = session,
                        profile = profile,
                        apiKey = apiKey,
                        settings = _settings.value,
                        toolPack = _toolPack.value,
                        focusHint = focusHint.trim(),
                        keepRecentMessages = 4,
                        localOnly = localOnly || profile.baseUrl.isBlank() || profile.model.isBlank()
                    )
                    ep.compactContext(req, hostBridge)
                } else {
                    AiContextCompactionResult(
                        ok = false,
                        session = session,
                        errorMessage = "AI 运行时组件尚未下载，请先安装运行时组件后再压缩上下文"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AiContextCompactionResult(
                    ok = false,
                    session = session,
                    errorMessage = t.message ?: t.javaClass.simpleName
                )
            } finally {
                _isCompacting.value = false
                _isBusy.value = false
            }
            if (result.ok) {
                applySessionUpdate(result.session, persist = true)
            }
            withContext(Dispatchers.Main) { onDone(result) }
        }
    }

    fun clearCompaction() {
        if (_isBusy.value) return
        val current = _activeSession.value ?: return
        if (current.compactedSummary.isBlank() && current.compactedBeforeMessageId.isBlank()) return
        val now = System.currentTimeMillis()
        val notice = AiChatMessage(
            id = "uncompact-${UUID.randomUUID().toString().take(8)}",
            role = AiMessageRole.SystemNotice,
            content = "已撤销上下文压缩，后续对话将恢复携带完整历史记录。",
            timestampMs = now
        )
        val updated = current.copy(
            updatedAtMs = now,
            compactedSummary = "",
            compactedBeforeMessageId = "",
            compactedMessageCount = 0,
            messages = current.messages + notice
        )
        applySessionUpdate(updated, persist = true)
    }

    fun resetLoadedToolGroups() {
        if (_isBusy.value) return
        val current = _activeSession.value ?: return
        if (current.loadedToolGroups.isEmpty()) return
        val updated = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            loadedToolGroups = emptyList()
        )
        applySessionUpdate(updated, persist = true)
    }

    fun regenerateLastResponse() {
        if (_isBusy.value) return
        val current = _activeSession.value ?: return
        val lastUserIdx = current.messages.indexOfLast { it.role == AiMessageRole.User }
        if (lastUserIdx < 0) return
        val kept = current.messages.take(lastUserIdx + 1)
        val now = System.currentTimeMillis()
        val updated = reconcileCompactionBoundary(
            current.copy(
                updatedAtMs = now,
                messages = kept,
                executionState = AiExecutionState(
                    phase = AiExecutionPhase.Thinking,
                    currentStep = 1,
                    maxSteps = _settings.value.maxStepsPerTurn.coerceIn(5, 50),
                    startedAtMs = now,
                    message = "正在重新生成回应…"
                )
            )
        )
        applySessionUpdate(updated, persist = true)
        launchAgentTurn(updated, resumeFromCheckpoint = false)
    }

    fun editAndResendUserMessage(messageId: String, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty() || _isBusy.value) return
        val current = _activeSession.value ?: return
        val idx = current.messages.indexOfFirst { it.id == messageId && it.role == AiMessageRole.User }
        if (idx < 0) return
        val now = System.currentTimeMillis()
        val editedMsg = current.messages[idx].copy(content = clean, timestampMs = now)
        val kept = current.messages.take(idx) + editedMsg
        val updated = reconcileCompactionBoundary(
            current.copy(
                updatedAtMs = now,
                messages = kept,
                executionState = AiExecutionState(
                    phase = AiExecutionPhase.Thinking,
                    currentStep = 1,
                    maxSteps = _settings.value.maxStepsPerTurn.coerceIn(5, 50),
                    startedAtMs = now,
                    message = "正在思考与规划…"
                )
            )
        )
        applySessionUpdate(updated, persist = true)
        launchAgentTurn(updated, resumeFromCheckpoint = false)
    }

    fun deleteMessage(messageId: String) {
        if (_isBusy.value) return
        val current = _activeSession.value ?: return
        val remaining = current.messages.filterNot { it.id == messageId }
        if (remaining.size == current.messages.size) return
        val updated = reconcileCompactionBoundary(
            current.copy(
                updatedAtMs = System.currentTimeMillis(),
                messages = remaining,
                executionState = if (remaining.isEmpty()) AiExecutionState() else current.executionState
            )
        )
        applySessionUpdate(updated, persist = true)
    }

    fun clearActiveSessionMessages() {
        if (_isBusy.value) {
            stopActiveRun()
        }
        val current = _activeSession.value ?: return
        val attachmentsToDelete = current.messages.flatMap { it.attachments }
        val cleared = current.copy(
            updatedAtMs = System.currentTimeMillis(),
            messages = emptyList(),
            loadedToolGroups = emptyList(),
            trustedTools = emptyList(),
            executionState = AiExecutionState(),
            totalInputTokens = 0L,
            totalOutputTokens = 0L,
            lastPromptTokens = 0L,
            compactedSummary = "",
            compactedBeforeMessageId = "",
            compactedMessageCount = 0
        )
        applySessionUpdate(cleared, persist = true)
        if (attachmentsToDelete.isNotEmpty()) {
            scope.launch {
                attachmentsToDelete.forEach { attachmentManager.deleteAttachmentFile(it) }
            }
        }
    }

    private fun reconcileCompactionBoundary(session: AiSession): AiSession {
        if (session.compactedBeforeMessageId.isBlank()) return session
        val relevant = session.messages.filter { it.role == AiMessageRole.User || it.role == AiMessageRole.Assistant }
        val idx = relevant.indexOfFirst { it.id == session.compactedBeforeMessageId }
        return if (idx <= 0) {
            session.copy(compactedSummary = "", compactedBeforeMessageId = "", compactedMessageCount = 0)
        } else {
            session.copy(compactedMessageCount = idx)
        }
    }

    private fun buildFallbackContextSnapshot(session: AiSession, settings: AiAgentSettings): AiContextSnapshot {
        val relevant = session.messages.filter { it.role == AiMessageRole.User || it.role == AiMessageRole.Assistant }
        val boundaryIdx = if (session.compactedSummary.isNotBlank() && session.compactedBeforeMessageId.isNotBlank()) {
            relevant.indexOfFirst { it.id == session.compactedBeforeMessageId }.coerceAtLeast(0)
        } else 0
        val activeMsgs = relevant.drop(boundaryIdx)
        val historyChars = activeMsgs.sumOf { it.content.length }
        val toolChars = activeMsgs.sumOf { m -> m.toolCalls.sumOf { it.argumentsJson.length + minOf(it.resultText.length, 6000) } }
        val summaryChars = if (boundaryIdx > 0) session.compactedSummary.length else 0
        val sysApprox = 1_800 + settings.customSystemPrompt.length
        val totalChars = sysApprox + summaryChars + historyChars + toolChars
        val estTokens = (totalChars * 0.55).toLong().coerceAtLeast(0L)
        val previews = relevant.mapIndexed { idx, m ->
            val rawChars = m.content.length + m.toolCalls.sumOf { it.argumentsJson.length + it.resultText.length }
            AiContextMessagePreview(
                id = m.id,
                role = m.role,
                charCount = rawChars,
                toolCallCount = m.toolCalls.size,
                isCompacted = idx < boundaryIdx,
                preview = m.content.replace('\n', ' ').trim().take(90)
                    .ifBlank { if (m.toolCalls.isNotEmpty()) "工具调用 ×${m.toolCalls.size}" else "（空消息）" }
            )
        }
        return AiContextSnapshot(
            charBudget = settings.contextCharBudget.coerceIn(24_000, 512_000),
            effectiveTotalChars = totalChars,
            estimatedTokens = estTokens,
            lastPromptTokens = session.lastPromptTokens,
            totalInputTokens = session.totalInputTokens,
            totalOutputTokens = session.totalOutputTokens,
            systemPromptChars = sysApprox,
            historyTextChars = historyChars,
            toolOutputChars = toolChars,
            compactedSummaryChars = summaryChars,
            totalMessageCount = relevant.size,
            activeMessageCount = activeMsgs.size,
            compactedMessageCount = boundaryIdx,
            loadedToolGroups = session.loadedToolGroups,
            compactedSummary = if (boundaryIdx > 0) session.compactedSummary else "",
            messages = previews
        )
    }

    // ── 对话发送 / 中断 / 恢复 / 审批决策 ──────────────────────────

    fun sendUserMessage(text: String, attachments: List<AiAttachment> = emptyList()) {
        val clean = text.trim()
        if ((clean.isEmpty() && attachments.isEmpty()) || _isBusy.value) return
        ensureInitialized()

        val current = _activeSession.value ?: createSession()
        val now = System.currentTimeMillis()
        val effectiveContent = clean.ifBlank {
            "请分析我上传的 ${attachments.size} 个附件：${attachments.joinToString(", ") { it.displayName }}"
        }
        val userMsg = AiChatMessage(
            id = "msg-${UUID.randomUUID().toString().take(8)}",
            role = AiMessageRole.User,
            content = effectiveContent,
            timestampMs = now,
            attachments = attachments
        )
        val autoTitle = if (current.messages.none { it.role == AiMessageRole.User }) {
            effectiveContent.lineSequence().firstOrNull()?.trim()?.take(28).orEmpty().ifBlank { current.title }
        } else {
            current.title
        }
        val updated = current.copy(
            title = autoTitle,
            updatedAtMs = now,
            messages = current.messages + userMsg,
            executionState = AiExecutionState(
                phase = AiExecutionPhase.Thinking,
                currentStep = 1,
                maxSteps = _settings.value.maxStepsPerTurn.coerceIn(5, 50),
                startedAtMs = now,
                message = "正在思考与规划…"
            )
        )
        applySessionUpdate(updated, persist = true)
        launchAgentTurn(updated, resumeFromCheckpoint = false)
    }

    /** 中断或达到步数上限后，从最新检查点一键恢复继续执行。 */
    fun resumeActiveSession() {
        if (_isBusy.value) return
        val current = _activeSession.value ?: return
        val now = System.currentTimeMillis()
        val resumed = current.copy(
            updatedAtMs = now,
            executionState = current.executionState.copy(
                phase = AiExecutionPhase.Thinking,
                maxSteps = _settings.value.maxStepsPerTurn.coerceIn(5, 50),
                startedAtMs = now,
                pendingApprovalCallId = null,
                message = "正在从检查点恢复执行…"
            )
        )
        applySessionUpdate(resumed, persist = true)
        launchAgentTurn(resumed, resumeFromCheckpoint = true)
    }

    /** 随时中止当前多步执行，并立即落盘为 Interrupted 状态以便后续恢复。 */
    fun stopActiveRun() {
        activeRunToken.incrementAndGet()
        val pending = approvalDeferred
        if (pending != null && !pending.isCompleted) {
            pending.complete(AiApprovalDecision.Deny)
        }
        _pendingApproval.value = null
        activeRunJob?.cancel()
        activeRunJob = null
        _isBusy.value = false
        val current = _activeSession.value ?: return
        val now = System.currentTimeMillis()
        val cleanedMessages = cancelInFlightToolCalls(current.messages, now)
        if (current.executionState.phase != AiExecutionPhase.Idle || cleanedMessages != current.messages) {
            val stopped = current.copy(
                updatedAtMs = now,
                messages = cleanedMessages,
                executionState = current.executionState.copy(
                    phase = AiExecutionPhase.Interrupted,
                    activeToolName = "",
                    activeToolDisplayName = "",
                    activeJobId = null,
                    pendingApprovalCallId = null,
                    message = "已手动停止执行，可点击「继续恢复」"
                )
            )
            applySessionUpdate(stopped, persist = true)
        }
    }

    /** 用户在对话流审批卡片中点击「允许一次 / 本次会话信任 / 拒绝」。 */
    fun resolveApproval(decision: AiApprovalDecision) {
        _pendingApproval.value = null
        approvalDeferred?.complete(decision)
        approvalDeferred = null
    }

    private fun launchAgentTurn(initialSession: AiSession, resumeFromCheckpoint: Boolean) {
        _isBusy.value = true
        // 若用户已开启应用外 AI 悬浮窗且当前处于前台，预先确保前台保活服务已拉起，
        // 避免 Android 12+ 切至后台后进程迅速被冻结导致长链路推理与悬浮窗状态停更。
        if (_uiPrefs.value.backgroundOverlayEnabled && app.isAppForeground.value &&
            !com.mineserve.mobile.service.McForegroundService.isRunning
        ) {
            runCatching {
                app.startForegroundService(
                    android.content.Intent(app, com.mineserve.mobile.service.McForegroundService::class.java)
                        .setAction(com.mineserve.mobile.service.McForegroundService.ACTION_START)
                )
            }
        }
        val runToken = activeRunToken.incrementAndGet()
        activeRunJob = scope.launch {
            try {
                initJob?.join()
                val profile = activeProfile()
                if (profile == null) {
                    if (activeRunToken.get() == runToken) {
                        markSessionError(initialSession, "尚未配置 AI 模型与 API Key，请先点击右上角「配置」添加供应商。")
                    }
                    return@launch
                }
                val ep = runCatching { runtimeLoader.loadOrThrow() }.getOrElse { err ->
                    if (activeRunToken.get() == runToken) {
                        markSessionError(initialSession, err.message ?: "AI 运行时组件尚未下载，请先联网安装。")
                    }
                    return@launch
                }
                val apiKey = vault.getSecret(profileKeyId(profile.id))
                val webSearchApiKey = resolveWebSearchApiKey(_settings.value.webSearchProvider)
                val remoteTokens = _settings.value.remoteMcpServers.associate { srv ->
                    srv.id to vault.getSecret(remoteMcpKeyId(srv.id))
                }
                val req = AiTurnRequest(
                    session = initialSession,
                    profile = profile,
                    apiKey = apiKey,
                    settings = _settings.value,
                    toolPack = _toolPack.value,
                    remoteMcpTokens = remoteTokens,
                    resumeFromCheckpoint = resumeFromCheckpoint,
                    webSearchApiKey = webSearchApiKey
                )
                val callbacks = object : AiTurnCallbacks {
                    override fun onSessionUpdated(session: AiSession, persist: Boolean) {
                        if (activeRunToken.get() != runToken) return
                        applySessionUpdate(session, persist = persist)
                    }

                    override suspend fun requestApproval(request: AiApprovalRequest): AiApprovalDecision {
                        if (activeRunToken.get() != runToken) return AiApprovalDecision.Deny
                        val deferred = CompletableDeferred<AiApprovalDecision>()
                        approvalDeferred = deferred
                        _pendingApproval.value = request
                        return try {
                            deferred.await()
                        } finally {
                            _pendingApproval.value = null
                            approvalDeferred = null
                        }
                    }

                    override fun onAuditEntry(entry: AiAuditEntry) {
                        val safeEntry = entry.copy(
                            argumentsSummary = SensitiveDataRedactor.redact(entry.argumentsSummary).first,
                            resultSummary = SensitiveDataRedactor.redact(entry.resultSummary).first
                        )
                        val updated = sessionStore.appendAuditEntry(safeEntry)
                        _auditLog.value = updated
                    }
                }
                val outcome = ep.runTurn(req, hostBridge, callbacks)
                if (activeRunToken.get() == runToken) {
                    applySessionUpdate(outcome.session, persist = true)
                }
            } catch (_: CancellationException) {
                // stopActiveRun 已落盘 Interrupted 并收敛所有运行中工具状态
            } catch (t: Throwable) {
                Log.e(TAG, "AI turn failed", t)
                if (activeRunToken.get() == runToken) {
                    val latest = _sessions.value.firstOrNull { it.id == initialSession.id } ?: initialSession
                    markSessionError(latest, t.message ?: t.javaClass.simpleName)
                }
            } finally {
                if (activeRunToken.get() == runToken) {
                    _pendingApproval.value = null
                    approvalDeferred = null
                    _isBusy.value = false
                    activeRunJob = null
                }
            }
        }
    }

    private fun markSessionError(session: AiSession, reason: String) {
        val now = System.currentTimeMillis()
        val safeReason = SensitiveDataRedactor.redact(
            reason.replace(Regex("""([?&]key=)[^&\s]+""", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        ).first
        val updated = session.copy(
            updatedAtMs = now,
            messages = cancelInFlightToolCalls(session.messages, now) + AiChatMessage(
                id = "err-${UUID.randomUUID().toString().take(8)}",
                role = AiMessageRole.SystemNotice,
                content = safeReason,
                timestampMs = now,
                errorMessage = safeReason
            ),
            executionState = session.executionState.copy(
                phase = AiExecutionPhase.Error,
                activeToolName = "",
                activeToolDisplayName = "",
                activeJobId = null,
                pendingApprovalCallId = null,
                message = safeReason
            )
        )
        applySessionUpdate(updated, persist = true)
    }

    private fun cancelInFlightToolCalls(messages: List<AiChatMessage>, now: Long): List<AiChatMessage> =
        messages.map { msg ->
            val updatedCalls = msg.toolCalls.map { tc ->
                if (tc.status == com.mineserve.ai.api.AiToolCallStatus.Running ||
                    tc.status == com.mineserve.ai.api.AiToolCallStatus.PendingApproval
                ) {
                    val elapsed = if (tc.durationMs > 0L) {
                        tc.durationMs
                    } else if (tc.startedAtMs > 0L) {
                        (now - tc.startedAtMs).coerceAtLeast(1L)
                    } else 0L
                    tc.copy(
                        status = com.mineserve.ai.api.AiToolCallStatus.Cancelled,
                        finishedAtMs = now,
                        durationMs = elapsed,
                        resultText = tc.resultText.ifBlank {
                            "任务已被用户手动中止（可能耗时过长或方式不当；切勿原样重试同一慢速命令，请改用更快的原生工具或先向用户说明调整方案）"
                        }
                    )
                } else tc
            }
            if (msg.isStreaming || updatedCalls != msg.toolCalls) {
                msg.copy(isStreaming = false, toolCalls = updatedCalls)
            } else msg
        }

    private fun selectSessionInternal(sessionId: String) {
        _activeSessionId.value = sessionId
        _activeSession.value = _sessions.value.firstOrNull { it.id == sessionId }
    }

    private fun updateSessionById(sessionId: String, persist: Boolean, transform: (AiSession) -> AiSession) {
        val current = _sessions.value.firstOrNull { it.id == sessionId } ?: return
        applySessionUpdate(transform(current), persist)
    }

    private fun applySessionUpdate(updated: AiSession, persist: Boolean) {
        synchronized(sessionLock) {
            val list = _sessions.value.toMutableList()
            val idx = list.indexOfFirst { it.id == updated.id }
            if (idx >= 0) list[idx] = updated else list.add(0, updated)
            val sorted = list.sortedByDescending { it.updatedAtMs }
            _sessions.value = sorted
            if (_activeSessionId.value == updated.id) {
                _activeSession.value = updated
            }
        }
        if (persist) {
            sessionStore.saveSession(updated)
        }
    }

    private fun newEmptySession(): AiSession {
        val now = System.currentTimeMillis()
        return AiSession(
            id = "s-${UUID.randomUUID().toString().take(8)}",
            title = "新对话",
            createdAtMs = now,
            updatedAtMs = now
        )
    }

    private fun buildFallbackMarkdown(session: AiSession): String = buildString {
        appendLine("# ${session.title}")
        appendLine()
        session.messages.forEach { msg ->
            appendLine("## ${msg.role.name}")
            if (msg.content.isNotBlank()) appendLine(msg.content)
            msg.toolCalls.forEach { tc ->
                appendLine("- Tool `${tc.toolName}` (${tc.status.name}, ${tc.durationMs}ms): ${tc.resultText.take(400)}")
            }
            appendLine()
        }
    }

    // ── 宿主桥接实现（复用 McpServerManager 真实能力，零重复开发） ──

    private val hostBridge: AiHostBridge = object : AiHostBridge {
        override fun toolDefinitions(): List<AiToolDefinition> =
            mcp.toolDefinitions().map { def ->
                AiToolDefinition(
                    name = def.name,
                    description = def.description,
                    categoryId = def.category.id,
                    inputSchemaJson = def.inputSchema.toString()
                )
            }

        override suspend fun executeLocalTool(name: String, argumentsJson: String): AiToolResult {
            val parsedArgs = runCatching {
                if (argumentsJson.isBlank()) null
                else json.parseToJsonElement(argumentsJson) as? JsonObject
            }.getOrNull()
            val res = mcp.invokeToolDirect(name, parsedArgs)
            return AiToolResult(text = res.text, isError = res.isError)
        }

        override fun jobProgress(jobId: String, tailLines: Int): AiJobSnapshot? {
            val d = mcp.jobProgress(jobId, tailLines) ?: return null
            return AiJobSnapshot(
                id = d.id,
                action = d.action,
                state = d.state,
                isFinished = d.isFinished,
                elapsedMs = d.elapsedMs,
                summary = d.summary,
                lineCount = d.lineCount,
                tailLines = d.tailLines
            )
        }

        override fun serverFileExists(relPath: String, serverName: String?): Boolean =
            mcp.serverFileExists(relPath, serverName)

        override fun buildEnvironmentSnapshot(): String {
            val cfg = repo.currentConfig()
            val st = repo.serverState.value
            val active = cfg.installedCores.firstOrNull { it.name == cfg.activeCoreName }
            val port = active?.let { core ->
                val props = if (core.core == ServerCore.PowerNukkitX) {
                    PowerNukkitXConfigManager(app.termuxRuntime).read(core.dirName)
                } else {
                    ServerPropertiesManager(app.termuxRuntime).readProperties(core.dirName)
                }
                ServerPort.resolve(props["server-port"], core.core, cfg.localPort)
            } ?: cfg.localPort
            val freeMb = runCatching {
                StatFs(app.termuxRuntime.serversDir.absolutePath).availableBytes / (1024L * 1024L)
            }.getOrDefault(-1L)
            val serverList = cfg.installedCores.joinToString(", ") { c ->
                val mark = if (c.name == cfg.activeCoreName) "*" else ""
                "$mark${c.name}(${c.core.displayName} ${c.version})"
            }.ifEmpty { "无" }

            return buildString {
                appendLine("活动服务器: ${active?.let { "${it.name} (${it.core.displayName} ${it.version}, dir=${it.dirName})" } ?: "未选择"}")
                appendLine("运行状态: ${if (st.isRunning) "运行中 (${st.startupPhase.name})" else "已停止"}, 在线=${st.onlinePlayers}/${st.maxPlayers}, 端口=$port")
                appendLine("运行环境: ${cfg.runtimeKind.name} / ${cfg.selectedJavaVendor.name} ${cfg.selectedJavaVersion.displayName} (PRoot=${cfg.prootDistro.name}), 堆上限=${cfg.maxHeapMb}MB")
                appendLine("已安装服务器: $serverList")
                if (freeMb >= 0) appendLine("服务器目录可用空间: ${freeMb}MB")
            }.trimEnd()
        }

        override fun openHttpConnection(url: String): HttpURLConnection {
            val conn = URL(url).openConnection() as HttpURLConnection
            Tls13Compat.configure(conn)
            return conn
        }

        override fun logDebug(tag: String, message: String) {
            Log.d(tag, message)
        }

        override fun readAttachmentImageBase64(localPath: String, maxDimensionPx: Int): Pair<String, String>? {
            if (!_settings.value.visionEnabled) return null
            return attachmentManager.encodeImageBase64(localPath, maxDimensionPx)
        }

        override suspend fun executeUiAction(action: String, argumentsJson: String): AiToolResult =
            uiController.executeAction(action, argumentsJson)

        override fun getCurrentScreenSummary(): String =
            uiController.currentScreenSummary()

        override suspend fun generateDiagnosticReport(argumentsJson: String): AiDiagnosticReportInfo =
            withContext(Dispatchers.IO) {
                diagnosticReporter.generateReport(
                    argumentsJson = argumentsJson,
                    settings = _settings.value,
                    runtimeVersion = installer.status.value.runtimeVersionName.ifBlank { "unknown" },
                    envSnapshot = buildEnvironmentSnapshot(),
                    recentAudit = _auditLog.value
                )
            }
    }

    companion object {
        private const val TAG = "AiAgentManager"
        private const val WEB_SEARCH_KEY_ID = "web_search:api_key"
        private fun webSearchKeyId(provider: AiWebSearchProvider) = "web_search:key:${provider.name.lowercase()}"
        private fun profileKeyId(profileId: String) = "profile:$profileId"
        private fun remoteMcpKeyId(serverId: String) = "mcp:$serverId"
    }
}
