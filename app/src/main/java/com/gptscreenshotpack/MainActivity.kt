package com.gptscreenshotpack

import android.content.ClipData
import android.content.Intent
import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gptscreenshotpack.core.OutputContainer
import com.gptscreenshotpack.core.OutputFormat
import com.gptscreenshotpack.core.PackPresets
import com.gptscreenshotpack.core.PdfCompressionMethod
import com.gptscreenshotpack.core.ResolutionMode
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val model: PackViewModel by viewModels()
    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        model.storagePermissionResult(it)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val state by model.state.collectAsStateWithLifecycle()
                LaunchedEffect(state.askStoragePermission) {
                    if (state.askStoragePermission) {
                        model.permissionDialogLaunching()
                        storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    }
                }
                PackScreen(state, model) { share(it) }
            }
        }
    }

    private fun share(output: PackOutput) {
        try {
            contentResolver.openFileDescriptor(output.uri, "r")?.use { } ?: error("文件已被删除")
            val uri = output.uri
            val label = "截图 ${output.container}"
            val send = Intent(Intent.ACTION_SEND).apply {
                type = output.container.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(label, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "分享$label"))
        } catch (e: Exception) { model.message("无法分享：${e.message}") }
    }
}

@Composable
private fun PackScreen(state: PackUiState, model: PackViewModel, share: (PackOutput) -> Unit) {
    var diagnosticPage by remember { mutableStateOf(false) }
    var confirmCleanOutput by remember { mutableStateOf<Boolean?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) model.start(it)
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("GPT Screenshot Pack", style = MaterialTheme.typography.headlineSmall)
            if (state.busy) {
                Text(state.busyLabel + if (state.total > 0) "  ${state.done} / ${state.total}" else "")
                if (state.total > 0) LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(onClick = model::cancel) { Text("取消") }
            }
            state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            if (diagnosticPage) {
                OutlinedButton(onClick = { diagnosticPage = false }) { Text("返回") }
                Text(state.diagnostics ?: "正在查询编码器…", style = MaterialTheme.typography.bodySmall)
            } else {
                val settings = state.settings
                val enabled = state.ready && !state.busy && !state.awaitingStoragePermission
                ResolutionOptions(settings.resolutionMode, settings.scalePercent, settings.scalePercentB,
                    onChange = { model.setSettings(settings.copy(resolutionMode = it)) }, enabled = enabled)
                ScaleControl("默认缩放比例 A", settings.scalePercent, enabled) {
                    model.setSettings(settings.copy(scalePercent = it))
                }
                ScaleControl("缩放比例 B", settings.scalePercentB, enabled) {
                    model.setSettings(settings.copy(scalePercentB = it))
                }
                var width by rememberSaveable { mutableStateOf(settings.targetWidth.toString()) }
                LaunchedEffect(settings.targetWidth) { width = settings.targetWidth.toString() }
                val widthValue = width.toIntOrNull()?.takeIf { it > 0 }
                TargetWidthField(width, onChange = {
                    width = it
                    it.toIntOrNull()?.takeIf { value -> value > 0 }?.let { value ->
                        model.setSettings(settings.copy(targetWidth = value))
                    }
                }, enabled = enabled, error = if (widthValue == null) "请输入有效的正整数宽度（px）" else null)
                Text("各参数仅用于对应模式；按宽度缩放时高度保持比例。分享小窗也可修改宽度。",
                    style = MaterialTheme.typography.bodySmall)
                QualityControl("HEIC 质量", settings.heicQuality, enabled) {
                    model.setSettings(settings.copy(heicQuality = it))
                }
                QualityControl("JPEG 质量", settings.jpegQuality, enabled) {
                    model.setSettings(settings.copy(jpegQuality = it))
                }
                QualityControl("PDF 图片质量", settings.pdfQuality, enabled) {
                    model.setSettings(settings.copy(pdfQuality = it))
                }
                Text("PDF 压缩方法")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfCompressionMethod.entries.forEach { method ->
                        FilterChip(selected = settings.pdfCompressionMethod == method, enabled = enabled,
                            onClick = { model.setSettings(settings.copy(pdfCompressionMethod = method)) },
                            label = { Text(method.label) })
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("自动比较 Flate")
                        Text("每张图片保留体积较小的版本", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = settings.pdfCompareFlate, enabled = enabled,
                        onCheckedChange = { model.setSettings(settings.copy(pdfCompareFlate = it)) })
                }
                Text("编码器：自动 · CQ：自动 · Grid：自动")
                Text("ZIP 图片超过 16384 px 自动均匀切片\n文件名前缀：resized_\nHEIC 编码失败时回退 PNG", style = MaterialTheme.typography.bodySmall)
                val testOutput = if (settings.container == OutputContainer.PDF) "PDF" else "ZIP · ${settings.format}"
                Text("输出方式在分享小窗选择。测试使用最近选择：$testOutput", style = MaterialTheme.typography.bodySmall)
                val testEnabled = enabled && (settings.resolutionMode != ResolutionMode.WIDTH || widthValue != null)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { picker.launch(arrayOf("image/*")) }, enabled = testEnabled,
                        modifier = Modifier.weight(1.4f)) { Text("选择图片并测试") }
                    OutlinedButton(onClick = model::retest, enabled = testEnabled && state.selectedInputCount > 0,
                        modifier = Modifier.weight(1f)) { Text("再次测试") }
                }
                if (state.selectedInputCount > 0)
                    Text("复用最近选择的 ${state.selectedInputCount} 张原图，使用当前参数再次测试。",
                        style = MaterialTheme.typography.bodySmall)
                state.result?.let { result ->
                    HorizontalDivider()
                    Text("成功：${result.successCount} · 失败：${result.errors.size} · 输入：${result.inputCount} · 输出：${result.outputCount}")
                    Text("原始已知大小：${bytes(result.inputBytes)}" + if (result.unknownInputSizes > 0) "（${result.unknownInputSizes} 张大小未知）" else "")
                    val pdf = result.settings.container == OutputContainer.PDF
                    val container = result.settings.container
                    val format = result.settings.format
                    val formatLabel = if (pdf) result.settings.pdfCompressionMethod.label else format.name
                    Text("输出图片：${bytes(result.outputBytes)} · $container：${bytes(result.output?.size ?: 0)}")
                    Text("耗时：${result.elapsedMs} ms · ${result.settings.resolutionSummary()} · 格式：$formatLabel" +
                        if (pdf || format != OutputFormat.PNG) " · 质量：${result.settings.quality}" else "")
                    if (!pdf && format == OutputFormat.HEIC)
                        Text("实际 codec / 硬件加速 / bitrate mode：Unknown", style = MaterialTheme.typography.bodySmall)
                    result.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    result.errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    result.output?.let { output ->
                        Text("已保存：${output.directory}${output.name}", style = MaterialTheme.typography.bodySmall)
                        result.pdfCompressionCounts?.let { Text(it.summary, style = MaterialTheme.typography.bodySmall) }
                        Button(onClick = { share(output) }, enabled = !state.busy) { Text("分享 $container") }
                    }
                    if (result.output == null) Text("所有输入均失败，未生成 $container")
                }
                HorizontalDivider()
                OutlinedButton(onClick = { diagnosticPage = true; model.diagnostics() }) { Text("编码器信息") }
                OutlinedButton(onClick = { confirmCleanOutput = false }, enabled = enabled) { Text("清理临时文件") }
                OutlinedButton(onClick = { confirmCleanOutput = true }, enabled = enabled) { Text("清理生成文件") }
                Text("公共输出目录：${PackStorage.OUTPUT_PATH}\n在 ChatGPT 上传文件时，从“下载”进入 GPT Screenshot Pack → Output 选择 ZIP 或 PDF。\nTemp 过期 24 小时可在启动时清理，Output 永不自动删除。\n全部处理在本地完成，不申请网络权限。\n${BuildConfig.VERSION_NAME} · Android 9+", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (confirmCleanOutput != null) {
        val output = confirmCleanOutput == true
        AlertDialog(onDismissRequest = { confirmCleanOutput = null },
            title = { Text(if (output) "清理生成文件？" else "清理临时文件？") },
            text = { Text(if (output) "删除本应用在公共 Output 中生成的 ZIP 和 PDF，已有分享链接将失效。原始图片保留。"
                else "清理本应用公共 Temp 中的中间文件。Output 中的文件和原始图片保留。") },
            confirmButton = { TextButton(onClick = {
                confirmCleanOutput = null
                if (output) model.cleanOutput() else model.cleanTemp()
            }) { Text("清理") } },
            dismissButton = { TextButton(onClick = { confirmCleanOutput = null }) { Text("取消") } })
    }
}

private fun bytes(value: Long): String = String.format(Locale.getDefault(), "%.2f MiB", value / 1048576.0)

@Composable
private fun QualityControl(label: String, value: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Text("$label：$value")
    Slider(value = value.toFloat(), onValueChange = { onChange(it.roundToInt()) },
        valueRange = 1f..100f, steps = 98, enabled = enabled)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        PackPresets.qualities.forEach { quality ->
            TextButton(onClick = { onChange(quality) }, enabled = enabled,
                contentPadding = PaddingValues(4.dp), modifier = Modifier.weight(1f)) { Text("$quality") }
        }
    }
}

@Composable
private fun ScaleControl(label: String, percent: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Column {
        Text("$label：$percent%")
        Slider(value = percent.toFloat(), onValueChange = { onChange(it.roundToInt()) },
            valueRange = 25f..100f, steps = 74, enabled = enabled)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PackPresets.scales.forEach { value ->
                TextButton(onClick = { onChange(value) }, enabled = enabled,
                    contentPadding = PaddingValues(4.dp), modifier = Modifier.weight(1f)) { Text("$value") }
            }
        }
    }
}
