package ai.quenderin.core

/** Device facts the recommender needs. On Android these come from `ActivityManager.MemoryInfo`. */
data class DeviceProfile(val totalRamGB: Double, val freeRamGB: Double)

/** First-run lifecycle. A sealed type so the Compose layer can `when`-exhaust it. */
sealed interface OnboardingPhase {
    object Idle : OnboardingPhase
    object Probing : OnboardingPhase
    data class Recommended(val model: ModelEntry, val fitness: MemoryCheckResult) : OnboardingPhase
    data class Downloading(val model: ModelEntry, val fraction: Double) : OnboardingPhase
    data class Verifying(val model: ModelEntry, val checkedFiles: Int, val totalFiles: Int) : OnboardingPhase
    data class Loading(val model: ModelEntry) : OnboardingPhase
    data class Ready(val model: ModelEntry) : OnboardingPhase
    data class Failed(val reason: String) : OnboardingPhase
}

/**
 * Drives M1 onboarding: probe hardware → recommend a model → check it fits → download
 * → load into the engine → ready. Pure Kotlin and dependency-free (it pushes state to
 * an [onChange] listener rather than a StateFlow) so it unit-tests on the JVM; the
 * Compose layer maps [onChange] into `mutableStateOf` and runs the blocking steps off
 * the main thread. Twin of Swift `OnboardingModel` (probe → recommend → download →
 * load → ready).
 */
class OnboardingModel(
    private val engine: InferenceEngine,
    private val downloader: ModelDownloader,
    var onChange: (OnboardingPhase) -> Unit = {},
    // Persistence of the last successfully-loaded model id across launches (SharedPreferences in
    // the app layer; injectable for tests). Without it, every cold launch replayed first-run
    // onboarding even though the model was sitting on disk — the app forgot your model. The core
    // is file-system-free, so "is the remembered model's file still on disk?" is a seam too.
    // Twin of the Swift UserDefaults seam (same key, see ACTIVE_MODEL_PREFS_KEY).
    private val recallActiveModelID: () -> String? = { null },
    private val rememberActiveModelID: (String?) -> Unit = {},
    private val activeModelFileExists: (ModelEntry) -> Boolean = { false },
    // Network gate for the live download (Q-271, twin of Swift OnboardingModel). The core is
    // Android-framework-free, so status is a seam the app fills from ConnectivityManager; the default
    // keeps JVM/tests unmetered. downloadPolicy defaults to the safe WIFI_ONLY.
    private val networkStatus: () -> NetworkStatus = { NetworkStatus.WIFI },
    private val downloadPolicy: () -> DownloadPolicy = { DownloadPolicy.WIFI_ONLY },
    // Free bytes on the volume that holds the models (StatFs in the app layer), for the
    // download disk preflight. The core is filesystem-free, so this is a seam; the null
    // default skips the check on the JVM/tests. Twin of Swift `availableDiskBytes(modelsDir)`.
    private val availableDiskBytes: () -> Long? = { null },
    /** Offline verifier: must return null on absence or hash drift and must never start a download. */
    private val verifiedInstalledPath: (ModelEntry) -> String? = { null },
) {
    companion object {
        /** Preferences key for the remembered model id — same string as Swift's
         *  `activeModelDefaultsKey` so the two platforms document each other. */
        const val ACTIVE_MODEL_PREFS_KEY = "quenderin.activeModelID"
    }

    @Volatile var phase: OnboardingPhase = OnboardingPhase.Idle
        private set(value) {
            field = value
            if (value is OnboardingPhase.Recommended) lastRecommended = value
            onChange(value)
        }

    /** The most recent recommendation — where a CANCELLED download returns (a change of mind is
     *  not a failure). Kept by the phase setter so both start() paths feed it. */
    private var lastRecommended: OnboardingPhase.Recommended? = null
    private var lastDeviceProfile: DeviceProfile? = null

    /** Serializes [acceptAndPrepare] (Q-336, twin of Swift `isInstalling`): a concurrent accept —
     *  double-tap, or a model-picker switch overlapping an in-flight download/load — would race
     *  `phase` and `engine.load()`. @Volatile + the check-and-set under `this` keeps it a no-op. */
    @Volatile
    private var isInstalling = false
    private val activationLock = Any()

    /**
     * The full selector result (rationale + heat/battery + alternatives) when the pick
     * came from [AndroidModelSelector]. Null on the simple RAM-band path.
     */
    var selection: ModelSelection? = null
        private set

    /**
     * World-class path: a full device profile → [AndroidModelSelector] (native-heap
     * budget + chip + disk + heat/battery aware). The app builds the profile from the
     * framework (`Build.SOC_MODEL`, `ActivityManager.MemoryInfo`, `StatFs`). Twin of the
     * iOS onboarding's selector path.
     */
    fun start(profile: AndroidDeviceProfile) {
        phase = OnboardingPhase.Probing
        val sel = AndroidModelSelector.select(profile)
        selection = sel
        if (sel.confidence == SelectionConfidence.UNSUPPORTED) {
            // Even the smallest model can't run here — fail honestly, don't push a doomed download.
            phase = OnboardingPhase.Failed(sel.rationale)
            return
        }
        val severity = when (sel.confidence) {
            SelectionConfidence.COMFORTABLE -> MemorySeverity.SAFE
            SelectionConfidence.TIGHT -> MemorySeverity.WARNING
            SelectionConfidence.FORCED -> MemorySeverity.CRITICAL
            SelectionConfidence.UNSUPPORTED -> MemorySeverity.CRITICAL   // handled above; here for exhaustiveness
        }
        phase = OnboardingPhase.Recommended(
            sel.model,
            MemoryCheckResult(
                canLoad = true,
                severity = severity,
                requiredGB = sel.estimatedRuntimeGb,
                availableGB = sel.usableMemoryGb,
                message = sel.rationale,
            ),
        )
    }

    /**
     * Probe + recommend. [probe] is injected (not read from the OS here) so tests are
     * deterministic. Lands on [OnboardingPhase.Recommended], or [OnboardingPhase.Failed]
     * if even the recommended model can't fit.
     */
    fun start(probe: () -> DeviceProfile) {
        phase = OnboardingPhase.Probing
        val device = probe()
        lastDeviceProfile = device
        // Fitness-aware, not just the RAM band: the band can pick a model the memory gate then
        // blocks (a 12–16 GB device band-picks the 14B → over the 85% budget), which used to land
        // first-run straight on Failed. Offer the largest model that actually loads instead.
        val model = ModelRecommender.bestInstallableModel(device.totalRamGB, device.freeRamGB)
        val fitness = MemoryFitness.check(model, device.totalRamGB, device.freeRamGB)
        phase = if (fitness.canLoad) {
            OnboardingPhase.Recommended(model, fitness)
        } else {
            OnboardingPhase.Failed(fitness.message)
        }
    }

    /**
     * Relaunch fast-path: a model that loaded successfully before, and whose file is still on
     * disk, goes straight back to [OnboardingPhase.Ready] — no first-run onboarding replay. Only
     * from the pristine [OnboardingPhase.Idle] (an explicit retry must show the choice), and
     * [acceptAndPrepare] re-runs the download integrity gate before trusting the file, so a
     * corrupted leftover still falls back to normal first-run onboarding. Blocking; call off-main
     * at launch. Twin of the fast-path at the top of Swift `start()`.
     */
    fun restoreAtLaunch(explicitModel: Boolean = false): Boolean {
        if (phase !is OnboardingPhase.Idle) return false
        val recalled = recallActiveModelID()?.trim().orEmpty()
        if (explicitModel && recalled.isNotEmpty()) {
            val entry = ModelCatalog.entry(recalled)
            val availability = when {
                entry == null -> ModelAvailability.UNREADABLE
                !activeModelFileExists(entry) -> ModelAvailability.MISSING
                !ModelRuntimeSupport.supports(entry) -> ModelAvailability.INCOMPATIBLE
                else -> ModelAvailability.PRESENT
            }
            if (availability != ModelAvailability.PRESENT) {
                val decision = ModelSelectionHold.decide(recalled, availability, ModelSelectionHold.evidenceFor(entry))
                if (decision is ModelHoldDecision.Wait) {
                    phase = OnboardingPhase.Failed(decision.message)
                    return false
                }
            }
        }
        val remembered = recalled.let { ModelCatalog.entry(it) } ?: return false
        if (!activeModelFileExists(remembered)) return false
        acceptAndPrepare(remembered)
        if (phase is OnboardingPhase.Ready) return true
        // An explicit choice keeps the failure. An unpinned relaunch can still recommend.
        if (explicitModel) return false
        phase = OnboardingPhase.Idle
        return false
    }

    /** Proceed from Recommended → download → load → ready for [model]. Blocking; call off-main. */
    fun acceptAndPrepare(model: ModelEntry): Unit = synchronized(activationLock) {
        // Q-336: serialize — a concurrent accept (double-tap, or the model picker overlapping a prior
        // download/load) would race `phase` + engine.load(). Twin of Swift install()'s isInstalling
        // guard. Sequential calls still work: the flag is cleared in the finally below.
        synchronized(this) {
            if (isInstalling || engine.isSuspendedForSpecialist) return
            isInstalling = true
        }
        try {
            try { ModelArtifacts.validate(model) } catch (t: IllegalArgumentException) {
                phase = OnboardingPhase.Failed(t.message ?: "Invalid model artifacts.")
                return
            }
            if (!ModelRuntimeSupport.supports(model)) {
                phase = OnboardingPhase.Failed(ModelRuntimeSupport.unavailableMessage(model))
                return
            }
            if (ModelRuntimeSupport.requiresMemoryGate(model)) {
                val fitness = selection?.device?.let { AndroidModelSelector.fitness(model, it) }
                    ?: lastDeviceProfile?.let { MemoryFitness.check(model, it.totalRamGB, it.freeRamGB) }
                if (fitness == null || !fitness.canLoad) {
                    phase = OnboardingPhase.Failed(fitness?.message
                        ?: "Check this device's memory budget before downloading this experimental model.")
                    return
                }
            }
            // Preflights guard the DOWNLOAD, not the load: a model already integrity-verified on
            // disk needs no network and no free space, so gating it was a spurious block — on
            // cellular, a Settings switch to an on-disk model failed with "connect to Wi-Fi"
            // while iOS loaded it (twin-drift fix: Swift runs both gates inside `if !fileExists`).
            // needsFetch() is the downloader's own verified-file check, so a corrupt leftover
            // still takes the gated download path; its fail-safe default is true (gates run).
            if (downloader.needsFetch(model)) {
                // Disk preflight: refuse to START a download that cannot finish — a 9 GB pull that
                // dies at 95% full is exactly the failure DiskSpace exists to prevent (twin of
                // Swift install()'s storageCheck; previously Android only checked in the UI layer).
                val freeBytes = availableDiskBytes()
                if (freeBytes != null) {
                    val storage = DiskSpace.check(model, freeBytes,
                        remainingDownloadBytes = downloader.remainingDownloadBytes(model))
                    if (!storage.hasRoom) {
                        phase = OnboardingPhase.Failed(storage.message)
                        return
                    }
                }
                // Network preflight (Q-271, twin of Swift): don't burn multi-GB of cellular under a
                // Wi-Fi-only policy. Race-free — a POSITIVE cellular reading only, so a warming-up monitor
                // (WIFI/NONE default) never falsely blocks. The reason tells the user how to proceed.
                if (networkStatus() == NetworkStatus.CELLULAR && !downloadPolicy().allows(NetworkStatus.CELLULAR)) {
                    phase = OnboardingPhase.Failed(
                        downloadPolicy().reason(NetworkStatus.CELLULAR)
                            ?: "You're on cellular. Connect to Wi-Fi to download this model."
                    )
                    return
                }
            }
            // The model we'll fall back to if this one fails to load (a model SWITCH from Settings) — so
            // a bad pick can't strand the user with no model (H1). null on first-run onboarding.
            val previousId = engine.loadedModelId

            val path = try {
                phase = if (model.artifacts.isNotEmpty()) OnboardingPhase.Verifying(model, 0, model.artifacts.size)
                    else OnboardingPhase.Downloading(model, 0.0)
                downloader.downloadWithProgress(model) { progress ->
                    phase = when (progress) {
                        is ModelDownloadProgress.Downloading -> OnboardingPhase.Downloading(model, progress.fraction)
                        is ModelDownloadProgress.Verifying -> OnboardingPhase.Verifying(model, progress.checkedFiles, progress.totalFiles)
                    }
                }
            } catch (c: DownloadCancelledException) {
                // User cancel → back to the recommendation screen, not a Failed dead end. The engine
                // kept the .part, so a retry resumes. (Twin of the Apple install() cancel path.)
                phase = lastRecommended ?: OnboardingPhase.Failed("Download cancelled.")
                return
            } catch (t: Throwable) {
                phase = OnboardingPhase.Failed("Download failed: ${t.message}")
                return
            }
            try {
                // Interrupt any in-flight generation so the switch's load() isn't blocked behind it (M3).
                engine.requestCancel()
                phase = OnboardingPhase.Loading(model)
                engine.load(model, path)
            } catch (t: Throwable) {
                // load() already freed the previously-loaded model before failing (free-before-reassign),
                // so on a failed SWITCH restore the prior model rather than leaving the engine empty (H1).
                val previous = previousId
                    ?.takeIf { it != model.id }
                    ?.let { id -> ModelCatalog.models.firstOrNull { it.id == id } }
                if (previous != null && restore(previous)) {
                    phase = OnboardingPhase.Ready(previous)
                    rememberActiveModelID(previous.id)
                } else {
                    phase = OnboardingPhase.Failed("Couldn't load ${model.label}: ${t.message}")
                }
                return
            }
            phase = OnboardingPhase.Ready(model)
            rememberActiveModelID(model.id)   // next cold launch restores this model directly
        } finally {
            isInstalling = false
        }
    }

    /** Between-turn Automatic activation. This path cannot call a downloader, even on hash drift.
     * Keep Ready visible so an awaiting send retains its draft, attachments and conversation owner.
     * A manual choice invalidates [isCurrent] immediately and is serialized after recovery. */
    fun activateInstalled(model: ModelEntry, expectedProfile: AutomaticExecutionProfile? = null, request: AutomaticChatRequest? = null,
                          isCurrent: () -> Boolean = { true }): Boolean = synchronized(activationLock) {
        if (!isCurrent() || isInstalling || engine.isSuspendedForSpecialist || !ModelRuntimeSupport.supports(model)) return false
        val previous = engine.loadedModelId?.let(ModelCatalog::entry)
        if (previous?.id == model.id) return isCurrent() && (request == null || engine.pendingChatFits(model, request))
        isInstalling = true
        try {
            val path = verifiedInstalledPath(model) ?: return false
            if (!isCurrent()) return false
            val previousPath = previous?.let(verifiedInstalledPath)
            if (!isCurrent()) return false
            if (engine.activateInstalledIfIdle(model, path, previousPath, expectedProfile, request, isCurrent)) {
                phase = OnboardingPhase.Ready(model)
                rememberActiveModelID(model.id)
                return true
            }
            if (previous != null && engine.loadedModelId == previous.id) {
                phase = OnboardingPhase.Ready(previous)
                rememberActiveModelID(previous.id)
            } else if (engine.loadedModelId == null) phase = OnboardingPhase.Failed("Couldn't restore the previous local model. Choose a model to continue.")
            false
        } finally { isInstalling = false }
    }

    /** Best-effort reload of a previously-working model after a failed switch. Its file is still on
     *  disk (download() returns the existing path without re-fetching). Returns true on success. */
    private fun restore(model: ModelEntry): Boolean = try {
        engine.load(model, downloader.download(model) {})
        true
    } catch (t: Throwable) {
        false
    }
}
