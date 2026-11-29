package com.gptscreenshotpack

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gptscreenshotpack.core.PackSettings
import com.gptscreenshotpack.core.OutputContainer
import com.gptscreenshotpack.core.OutputFormat
import com.gptscreenshotpack.core.ResolutionMode
import com.gptscreenshotpack.core.OutputNaming
import com.gptscreenshotpack.core.PdfCompressionMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SharePhase { LOADING, NAMING, PREPARING, PERMISSION, PROCESSING, CANCELLING, SAVED, ERROR, CLOSED }

data class ShareUiState(
    val phase: SharePhase = SharePhase.LOADING,
    val naming: OutputNaming = OutputNaming(), val inputCount: Int = 0, val done: Int = 0,
    val error: String? = null, val askStoragePermission: Boolean = false,
    val result: PackResult? = null, val canRetry: Boolean = false,
    val resolutionMode: ResolutionMode = ResolutionMode.ORIGINAL, val reducedScalePercent: Int = 100,
    val format: OutputFormat = OutputFormat.HEIC,
    val container: OutputContainer = OutputContainer.ZIP, val pdfQuality: Int = 85,
    val pdfCompressionMethod: PdfCompressionMethod = PdfCompressionMethod.JPEG2000, val pdfCompareFlate: Boolean = false,
    val scalePercentB: Int = 75, val targetWidth: String = "1080", val widthError: String? = null,
)

/** Separate request lifetime: launching from Sharesheet never constructs the main screen/model. */
class ShareViewModel(application: Application, private val savedState: SavedStateHandle) : AndroidViewModel(application) {
    private val store = SettingsStore(application)
    private val mutable = MutableStateFlow(ShareUiState())
    val state: StateFlow<ShareUiState> = mutable
    private var prepared = false
    private var inputs: List<Uri> = emptyList()
    private var settings = PackSettings()
    private var fileName: String? = null
    private var job: Job? = null

    fun prepare(uris: List<Uri>) {
        if (prepared) return // The same ViewModel survives rotation, including permission requests.
        prepared = true
        inputs = uris.toList()
        mutable.update { it.copy(inputCount = inputs.size) }
        if (savedState.get<Boolean>("submitted") == true) {
            fail("处理流程已被系统中断，请关闭后重新分享，已保存的文件保留在 Output")
            return // Never reprocess a request after process death and create a duplicate archive.
        }
        if (inputs.isEmpty()) { fail("没有收到可读取的图片，请关闭后重新分享"); return }
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { PackStorage(getApplication()).cleanTemp(expiredOnly = true) }
                val settings = store.settings.first()
                val saved = store.outputNaming.first()
                val naming = saved.copy(
                    base = savedState.get<String>("base") ?: saved.base,
                    appendDateTime = savedState.get<Boolean>("dateTime") ?: saved.appendDateTime,
                )
                val mode = savedState.get<String>("resolutionMode")?.let { name ->
                    ResolutionMode.entries.firstOrNull { it.name == name }
                } ?: settings.resolutionMode
                val format = savedState.get<String>("format")?.let { name ->
                    OutputFormat.entries.firstOrNull { it.name == name }
                } ?: settings.format
                val container = savedState.get<String>("container")?.let { name ->
                    OutputContainer.entries.firstOrNull { it.name == name }
                } ?: settings.container
                mutable.update { it.copy(phase = SharePhase.NAMING, naming = naming,
                    resolutionMode = mode, reducedScalePercent = settings.scalePercent, format = format,
                    container = container, pdfQuality = settings.pdfQuality,
                    pdfCompressionMethod = settings.pdfCompressionMethod, pdfCompareFlate = settings.pdfCompareFlate,
                    scalePercentB = settings.scalePercentB,
                    targetWidth = savedState.get<String>("targetWidth") ?: settings.targetWidth.toString()) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail("无法读取设置：${e.message}") }
        }
    }

    fun editName(base: String) {
        if (mutable.value.phase != SharePhase.NAMING) return
        savedState["base"] = base
        mutable.update { it.copy(naming = it.naming.copy(base = base), error = null) }
    }
    fun editDateTime(enabled: Boolean) {
        if (mutable.value.phase != SharePhase.NAMING) return
        savedState["dateTime"] = enabled
        mutable.update { it.copy(naming = it.naming.copy(appendDateTime = enabled), error = null) }
    }
    fun editResolutionMode(mode: ResolutionMode) {
        if (mutable.value.phase != SharePhase.NAMING) return
        savedState["resolutionMode"] = mode.name
        mutable.update { it.copy(resolutionMode = mode, widthError = null) }
    }
    fun editWidth(value: String) {
        if (mutable.value.phase != SharePhase.NAMING) return
        savedState["targetWidth"] = value
        mutable.update { it.copy(targetWidth = value, widthError = null) }
    }
    fun editFormat(format: OutputFormat) {
        if (mutable.value.phase != SharePhase.NAMING) return
        savedState["format"] = format.name
        mutable.update { it.copy(format = format) }
    }
    fun editContainer(container: OutputContainer) {
        if (mutable.value.phase != SharePhase.NAMING) return
        savedState["container"] = container.name
        mutable.update { it.copy(container = container, error = null) }
    }

    fun confirm() {
        if (mutable.value.phase != SharePhase.NAMING) return
        val container = mutable.value.container
        val naming = try { mutable.value.naming.validated(container) }
        catch (e: IllegalArgumentException) { mutable.update { it.copy(error = e.message) }; return }
        val mode = mutable.value.resolutionMode
        val format = mutable.value.format
        val width = if (mode == ResolutionMode.WIDTH) mutable.value.targetWidth.toIntOrNull()?.takeIf { it > 0 } else null
        if (mode == ResolutionMode.WIDTH && width == null) {
            mutable.update { it.copy(widthError = "请输入有效的正整数宽度（px）") }
            return
        }
        fileName = naming.fileName(container = container) // Device-local time at confirmation, fixed for this request.
        mutable.update { it.copy(phase = SharePhase.PREPARING, naming = naming, error = null) }
        job = viewModelScope.launch {
            try {
                val latest = store.settings.first()
                settings = latest.copy(resolutionMode = mode, format = format, targetWidth = width ?: latest.targetWidth,
                    container = container)
                store.saveShareOptions(naming, mode, format, width, container)
                if (PackStorage.hasPermission(getApplication())) process()
                else mutable.update { it.copy(phase = SharePhase.PERMISSION, askStoragePermission = true) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail("处理失败：${e.message}") }
        }
    }

    fun permissionDialogLaunching() { mutable.update { it.copy(askStoragePermission = false) } }
    fun storagePermissionResult(granted: Boolean) {
        if (mutable.value.phase != SharePhase.PERMISSION) return
        if (!granted) { fail("Android 9 需要存储权限才能保存到公共 Downloads，可重新命名后重试"); return }
        job = viewModelScope.launch {
            try { process() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail("处理失败：${e.message}") }
        }
    }

    private suspend fun process() {
        savedState["submitted"] = true
        mutable.update { it.copy(phase = SharePhase.PROCESSING, done = 0) }
        val result = PackProcessor(getApplication()).process(inputs, settings, checkNotNull(fileName)) { done, _ ->
            mutable.update { it.copy(done = done) }
        }
        if (result.output == null) {
            fail("所有图片均失败，未生成 ${settings.container}。\n" + result.errors.joinToString("\n"))
        } else mutable.update { it.copy(phase = SharePhase.SAVED, result = result) }
    }

    private fun fail(message: String) {
        mutable.update { it.copy(phase = SharePhase.ERROR, error = message, askStoragePermission = false,
            canRetry = inputs.isNotEmpty() && fileName != null) }
    }
    fun retry() {
        if (mutable.value.phase != SharePhase.ERROR || inputs.isEmpty() || fileName == null) return
        savedState["submitted"] = false
        mutable.update { it.copy(phase = SharePhase.NAMING, error = null) }
    }
    fun close() {
        if (mutable.value.phase in setOf(SharePhase.CANCELLING, SharePhase.CLOSED, SharePhase.SAVED)) return
        mutable.update { it.copy(phase = SharePhase.CANCELLING, askStoragePermission = false) }
        val running = job
        viewModelScope.launch {
            running?.cancelAndJoin() // Wait for Temp cleanup before returning to the sending app.
            mutable.update { it.copy(phase = SharePhase.CLOSED) }
        }
    }
}
