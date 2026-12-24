package com.zj.linkrescue

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import com.pedro.library.base.recording.RecordController
import com.pedro.library.rtsp.RtspStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

object Clips {
    val revision = MutableStateFlow(0)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun directory(context: Context, owner: String) =
        File(context.noBackupFilesDir, "clips/${UUID.nameUUIDFromBytes(owner.toByteArray())}")

    fun finish(file: File, done: (Boolean) -> Unit) = io.launch {
        val valid = runCatching {
            MediaMetadataRetriever().use { reader ->
                reader.setDataSource(file.absolutePath)
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes" &&
                    (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) > 0
            }
        }.getOrDefault(false)
        val saved = valid && file.renameTo(File(file.parentFile, file.nameWithoutExtension + ".mp4"))
        if (!valid) file.delete()
        if (saved) revision.update { it + 1 }
        withContext(Dispatchers.Main) { done(saved) }
    }
}

class ClipRecorder(private val notify: (String) -> Unit) {
    private var file: File? = null
    private val main = Handler(Looper.getMainLooper())
    var active by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set

    fun start(stream: RtspStream, folder: File, failed: () -> Unit) {
        if (active) return
        check(folder.isDirectory || folder.mkdirs()) { "录像目录不可用" }
        val output = File(folder, "${System.currentTimeMillis()}-${UUID.randomUUID()}.part")
        file = output
        active = true
        status = "等待录像关键帧"
        stream.startRecord(output.absolutePath, listener = object : RecordController.Listener {
            override fun onStatusChange(state: RecordController.Status) {
                main.post {
                    if (file === output && state == RecordController.Status.RECORDING) status = "正在录像"
                }
            }
            override fun onError(e: Exception) {
                main.post {
                    if (file === output) {
                        notify("录像写入异常，请检查可用空间")
                        failed()
                    }
                }
            }
        })
    }

    fun stop(stream: RtspStream) {
        val output = file ?: return
        file = null
        active = false
        status = "正在检查录像"
        runCatching { if (stream.isRecording) stream.stopRecord() }
            .onFailure { notify("停止录像异常") }
        Clips.finish(output) { saved ->
            val result = if (saved) "录像已保存至本机" else "未能保存有效录像，请检查时长与空间"
            if (!active) status = result
            notify(result)
        }
    }
}

@Composable
fun ClipLibrary(owner: String, notice: (String) -> Unit) {
    val context = LocalContext.current
    val revision by Clips.revision.collectAsState()
    var reload by remember { mutableIntStateOf(0) }
    val files by produceState<List<File>>(emptyList(), owner, revision, reload) {
        value = withContext(Dispatchers.IO) {
            Clips.directory(context, owner).listFiles()?.filter { it.extension == "mp4" }
                ?.sortedByDescending { it.name }.orEmpty()
        }
    }
    var playing by remember { mutableStateOf<File?>(null) }
    var removing by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    Text("本机录像 · ${files.size}", style = MaterialTheme.typography.titleMedium)
    files.forEach { file ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ playing = file }) { Text("播放  " + localStamp(file.name.substringBefore('-').toLong())) }
            TextButton({ removing = file }) { Text("删除") }
        }
    }
    playing?.let { file ->
        val view = remember(file) { VideoView(context) }
        LifecycleStartEffect(view) {
            view.setVideoPath(file.absolutePath)
            view.setMediaController(MediaController(context))
            view.setOnErrorListener { _, _, _ -> playing = null; notice("录像无法播放"); true }
            view.start()
            onStopOrDispose { view.stopPlayback() }
        }
        AlertDialog(onDismissRequest = { playing = null },
            text = { AndroidView({ view }, Modifier.fillMaxWidth().height(320.dp)) },
            confirmButton = { TextButton({ playing = null }) { Text("关闭") } })
    }
    removing?.let { file ->
        AlertDialog(onDismissRequest = { removing = null }, text = { Text("永久删除选中的本机录像？") },
            confirmButton = { TextButton({
                removing = null
                scope.launch {
                    if (withContext(Dispatchers.IO) { file.delete() }) reload++ else notice("删除失败")
                }
            }) { Text("删除") } },
            dismissButton = { TextButton({ removing = null }) { Text("取消") } })
    }
}
