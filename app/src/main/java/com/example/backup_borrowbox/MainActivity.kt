package com.example.backup_borrowbox

import android.content.ComponentName
import android.content.ContentResolver
import android.content.ContentValues
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.backup_borrowbox.ui.theme.BackupborrowboxTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val BORROWBOX_ROOT = "/sdcard/Android/data/com.bolindadigital.BorrowBoxLibrary/files"
private const val SHIZUKU_REQUEST_CODE = 42

class MainActivity : ComponentActivity() {
    private val backupTool by lazy {
        BorrowBoxBackupTool(contentResolver = contentResolver)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BackupborrowboxTheme {
                BorrowBoxBackupScreen(backupTool = backupTool)
            }
        }
    }
}

@Composable
private fun BorrowBoxBackupScreen(backupTool: BorrowBoxBackupTool) {
    var storageState by remember { mutableStateOf<StorageState>(StorageState.Checking) }
    var running by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf(listOf<String>()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshKey++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        val onBinder = Shizuku.OnBinderReceivedListener { refreshKey++ }
        val onPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> refreshKey++ }
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addRequestPermissionResultListener(onPermission)
        onDispose {
            Shizuku.removeBinderReceivedListener(onBinder)
            Shizuku.removeRequestPermissionResultListener(onPermission)
        }
    }

    LaunchedEffect(refreshKey) {
        storageState = backupTool.checkStorage()
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .padding(20.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "BorrowBox Backup",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )

            StorageSummary(storageState)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        running = true
                        log = listOf("Starting backup…")
                        scope.launch {
                            val messages = backupTool.backUpBooks { message ->
                                withContext(Dispatchers.Main) { log = log + message }
                            }
                            log = messages
                            storageState = backupTool.checkStorage()
                            running = false
                        }
                    },
                    enabled = storageState is StorageState.Ready && !running,
                ) {
                    Text("Back up")
                }

                if (storageState is StorageState.NeedsShizukuPermission) {
                    OutlinedButton(onClick = { Shizuku.requestPermission(SHIZUKU_REQUEST_CODE) }) {
                        Text("Allow access")
                    }
                }
            }

            if (running) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Text("Backing up books…")
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                log.forEach { message ->
                    Text(text = message, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun StorageSummary(storageState: StorageState) {
    val (title, detail) = when (storageState) {
        StorageState.Checking -> "Checking" to "Checking Shizuku and BorrowBox storage…"
        StorageState.NeedsShizuku -> "Shizuku required" to
            "Install Shizuku from the Play Store, open it, and start it via \"Wireless debugging\" (no PC needed). Then return here."
        StorageState.NeedsShizukuPermission -> "Permission needed" to
            "Shizuku is running. Tap \"Allow access\" to grant this app permission to read BorrowBox files."
        is StorageState.Ready -> "Ready" to
            "Found ${storageState.bookCount} downloaded audiobook(s). Output goes to Downloads."
        is StorageState.Unavailable -> "Unavailable" to storageState.reason
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(text = detail, style = MaterialTheme.typography.bodyMedium)
    }
}

private sealed interface StorageState {
    data object Checking : StorageState
    data object NeedsShizuku : StorageState
    data object NeedsShizukuPermission : StorageState
    data class Ready(val bookCount: Int) : StorageState
    data class Unavailable(val reason: String) : StorageState
}

// ---------------------------------------------------------------------------
// Shizuku UserService connection — FileService runs as shell user in Shizuku's process
// ---------------------------------------------------------------------------

private object ShizukuFileOps {
    @Volatile private var fileService: IFileService? = null

    private val serviceArgs = Shizuku.UserServiceArgs(
        ComponentName("com.example.backup_borrowbox", FileService::class.java.name)
    ).daemon(false).processNameSuffix("file_service").version(1)

    // Blocks (on IO thread) until the service is connected or times out
    fun connect(): Boolean {
        if (fileService != null) return true
        val latch = CountDownLatch(1)
        Shizuku.bindUserService(serviceArgs, object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                fileService = IFileService.Stub.asInterface(binder)
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                fileService = null
            }
        })
        return latch.await(10, TimeUnit.SECONDS) && fileService != null
    }

    fun listDir(path: String): List<String>? {
        // Reconnect if the service dropped since last use
        if (fileService == null) connect()
        return runCatching { fileService?.listDir(path) }.getOrNull()
    }

    fun readBytes(path: String): ByteArray {
        if (fileService == null) connect()
        val svc = fileService ?: error("File service not connected")
        val pfd = svc.openFile(path)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
    }
}

// ---------------------------------------------------------------------------
// Backup tool
// ---------------------------------------------------------------------------

private class BorrowBoxBackupTool(private val contentResolver: ContentResolver) {

    suspend fun checkStorage(): StorageState = withContext(Dispatchers.IO) {
        when {
            !Shizuku.pingBinder() -> StorageState.NeedsShizuku
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                StorageState.NeedsShizukuPermission
            !ShizukuFileOps.connect() ->
                StorageState.Unavailable("Could not connect to file service. Try restarting Shizuku.")
            else -> {
                val books = findBookDirs()
                if (books.isEmpty()) StorageState.Unavailable(noBooksReason())
                else StorageState.Ready(books.size)
            }
        }
    }

    suspend fun backUpBooks(onProgress: suspend (String) -> Unit): List<String> = withContext(Dispatchers.IO) {
        val messages = mutableListOf<String>()
        suspend fun report(msg: String) { messages += msg; onProgress(msg) }

        if (!ShizukuFileOps.connect()) {
            report("Cannot start: Shizuku file service unavailable.")
            return@withContext messages
        }

        findBookDirs().forEach { bookDir ->
            val partNames = (ShizukuFileOps.listDir(bookDir) ?: emptyList())
                .filter { it.endsWith(".mp3package", ignoreCase = true) }
                .sortedBy { it.substringBeforeLast(".").toIntOrNull() ?: Int.MAX_VALUE }

            if (partNames.isEmpty()) {
                report("Skipped ${bookDir.substringAfterLast("/")}: no audio parts.")
                return@forEach
            }

            val firstTags = runCatching {
                Mp3Part.readTags(ShizukuFileOps.readBytes("$bookDir/${partNames.first()}"))
            }.getOrDefault(Mp3Tags())

            val title = firstTags.album.ifBlank {
                firstTags.title.removePrefix("001 - ").ifBlank { "BorrowBox-${bookDir.substringAfterLast("/")}" }
            }
            val artist = firstTags.artist
            val outputFilename = "${safeFileName(title)}.mp3"

            if (existsInDownloads(outputFilename)) {
                report("Skipped \"$title\": already exists.")
                return@forEach
            }

            report("Joining \"$title\" (${partNames.size} parts)…")
            runCatching {
                Mp3BookWriter.writeBook(
                    title = title,
                    artist = artist,
                    partPaths = partNames.map { "$bookDir/$it" },
                    filename = outputFilename,
                    contentResolver = contentResolver,
                )
            }.onSuccess {
                report("Backed up \"$title\".")
            }.onFailure { e ->
                report("Failed \"$title\": ${e.message ?: "unknown error"}")
            }
        }

        if (messages.none { it.startsWith("Backed up") }) report("No new books to back up.")
        messages
    }

    private fun existsInDownloads(filename: String): Boolean {
        val cursor = contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.IS_PENDING} = 0",
            arrayOf(filename),
            null,
        )
        return cursor?.use { it.count > 0 } ?: false
    }

    private fun findBookDirs(): List<String> {
        val accounts = ShizukuFileOps.listDir(BORROWBOX_ROOT) ?: return emptyList()
        return accounts.flatMap { account ->
            val audiobooksPath = "$BORROWBOX_ROOT/$account/audiobooks"
            (ShizukuFileOps.listDir(audiobooksPath) ?: emptyList()).map { "$audiobooksPath/$it" }
        }.sorted()
    }

    private fun noBooksReason(): String {
        val accounts = ShizukuFileOps.listDir(BORROWBOX_ROOT)
        return when {
            accounts == null -> "Could not list BorrowBox data. Make sure Shizuku is running."
            accounts.isEmpty() -> "BorrowBox has no account data on this device."
            else -> "No downloaded audiobooks found. Open BorrowBox and download a book first."
        }
    }

    private fun safeFileName(value: String): String =
        value.replace('/', '-').replace(Regex("[\\u0000-\\u001f]"), "").trim().ifBlank { "BorrowBox audiobook" }
}

// ---------------------------------------------------------------------------
// MP3 joining
// ---------------------------------------------------------------------------

private object Mp3BookWriter {
    fun writeBook(title: String, artist: String, partPaths: List<String>, filename: String, contentResolver: ContentResolver) {
        val parts = partPaths.map { Mp3Part.parse(ShizukuFileOps.readBytes(it)) }

        val chapters = parts.runningFold(0L) { acc, p -> acc + p.durationMs }
            .zipWithNext()
            .mapIndexed { i, (s, e) -> Chapter(i + 1, s, e) }

        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, filename)
            put(MediaStore.Downloads.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri: Uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create file in Downloads via MediaStore.")

        try {
            contentResolver.openOutputStream(uri)!!.use { out ->
                out.write(Id3Writer.createTag(title = title, artist = artist, chapters = chapters))
                parts.forEach { part -> out.write(part.bytes, part.audioStart, part.audioLength) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            throw e
        }
    }
}

private data class Chapter(val index: Int, val startMs: Long, val endMs: Long)

private data class Mp3Tags(val title: String = "", val album: String = "", val artist: String = "")

private data class Mp3Part(
    val bytes: ByteArray,
    val audioStart: Int,
    val audioLength: Int,
    val durationMs: Long,
) {
    companion object {
        fun parse(bytes: ByteArray): Mp3Part {
            val audioStart = id3v2Size(bytes)
            val audioEnd = if (hasId3v1(bytes)) bytes.size - 128 else bytes.size
            return Mp3Part(bytes, audioStart, audioEnd - audioStart, readDurationMs(bytes, audioStart, audioEnd))
        }

        fun readTags(bytes: ByteArray): Mp3Tags {
            val tagSize = id3v2Size(bytes)
            if (tagSize <= 10) return Mp3Tags()
            var title = ""; var album = ""; var artist = ""
            var offset = 10
            val version = bytes.getOrNull(3)?.toInt() ?: 4
            while (offset + 10 <= tagSize) {
                val id = bytes.toString(offset, offset + 4, StandardCharsets.ISO_8859_1)
                val size = if (version == 4) syncSafeToInt(bytes, offset + 4)
                           else ByteBuffer.wrap(bytes, offset + 4, 4).order(ByteOrder.BIG_ENDIAN).int
                if (id.isBlank() || size <= 0 || offset + 10 + size > tagSize) break
                val value = decodeTextFrame(bytes.copyOfRange(offset + 10, offset + 10 + size))
                when (id) { "TIT2" -> title = value; "TALB" -> album = value; "TPE1" -> artist = value }
                offset += 10 + size
            }
            return Mp3Tags(title = title, album = album, artist = artist)
        }

        private fun readDurationMs(bytes: ByteArray, start: Int, end: Int): Long {
            var offset = start; var samples = 0L; var sampleRate = 44_100
            while (offset + 4 <= end) {
                val header = ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.BIG_ENDIAN).int
                val frame = Mp3Frame.fromHeader(header)
                if (frame == null || offset + frame.size > end) { offset += 1; continue }
                samples += frame.samplesPerFrame; sampleRate = frame.sampleRate; offset += frame.size
            }
            return if (samples == 0L) 0L else (samples * 1000L) / sampleRate
        }
    }
}

private data class Mp3Frame(val size: Int, val sampleRate: Int, val samplesPerFrame: Int) {
    companion object {
        fun fromHeader(header: Int): Mp3Frame? {
            if (header and 0xFFE00000.toInt() != 0xFFE00000.toInt()) return null
            val versionBits = (header ushr 19) and 0x3
            val layerBits = (header ushr 17) and 0x3
            val bitrateIndex = (header ushr 12) and 0xF
            val sampleRateIndex = (header ushr 10) and 0x3
            val padding = (header ushr 9) and 0x1
            if (versionBits == 1 || layerBits != 1 || bitrateIndex == 0 || bitrateIndex == 15 || sampleRateIndex == 3) return null
            val version = when (versionBits) { 3 -> 1; 2 -> 2; else -> 25 }
            val bitrates = if (version == 1) intArrayOf(0,32,40,48,56,64,80,96,112,128,160,192,224,256,320)
                           else intArrayOf(0,8,16,24,32,40,48,56,64,80,96,112,128,144,160)
            val baseRates = intArrayOf(44_100, 48_000, 32_000)
            val sampleRate = when (version) { 1 -> baseRates[sampleRateIndex]; 2 -> baseRates[sampleRateIndex] / 2; else -> baseRates[sampleRateIndex] / 4 }
            val bitrate = bitrates[bitrateIndex] * 1000
            val samples = if (version == 1) 1152 else 576
            val coefficient = if (version == 1) 144 else 72
            return Mp3Frame(coefficient * bitrate / sampleRate + padding, sampleRate, samples)
        }
    }
}

private object Id3Writer {
    fun createTag(title: String, artist: String, chapters: List<Chapter>): ByteArray {
        val frames = ByteArrayOutputStream()
        frames.writeFrame("TIT2", textPayload(title))
        frames.writeFrame("TALB", textPayload(title))
        if (artist.isNotBlank()) frames.writeFrame("TPE1", textPayload(artist))
        frames.writeFrame("CTOC", ctocPayload(chapters))
        chapters.forEach { frames.writeFrame("CHAP", chapterPayload(it)) }
        val body = frames.toByteArray()
        return ByteArrayOutputStream().apply {
            write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0))
            write(syncSafe(body.size)); write(body)
        }.toByteArray()
    }

    private fun ctocPayload(chapters: List<Chapter>): ByteArray = ByteArrayOutputStream().apply {
        write("toc".toByteArray(StandardCharsets.ISO_8859_1)); write(0); write(0x03); write(chapters.size)
        chapters.forEach { write(it.id().toByteArray(StandardCharsets.ISO_8859_1)); write(0) }
        writeFrame("TIT2", textPayload("Chapters"))
    }.toByteArray()

    private fun chapterPayload(chapter: Chapter): ByteArray = ByteArrayOutputStream().apply {
        write(chapter.id().toByteArray(StandardCharsets.ISO_8859_1)); write(0)
        writeInt(chapter.startMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        writeInt(chapter.endMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        writeInt(-1); writeInt(-1)
        writeFrame("TIT2", textPayload("Chapter ${"%03d".format(Locale.US, chapter.index)}"))
    }.toByteArray()

    private fun textPayload(value: String): ByteArray = byteArrayOf(3) + value.toByteArray(StandardCharsets.UTF_8)
    private fun Chapter.id(): String = "ch${"%03d".format(Locale.US, index)}"

    private fun ByteArrayOutputStream.writeFrame(id: String, payload: ByteArray) {
        write(id.toByteArray(StandardCharsets.ISO_8859_1)); write(syncSafe(payload.size)); write(byteArrayOf(0, 0)); write(payload)
    }
    private fun ByteArrayOutputStream.writeInt(value: Int) {
        write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array())
    }
}

private fun id3v2Size(bytes: ByteArray): Int {
    if (bytes.size < 10 || bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) return 0
    return 10 + syncSafeToInt(bytes, 6)
}

private fun hasId3v1(bytes: ByteArray): Boolean =
    bytes.size >= 128 && bytes[bytes.size - 128] == 'T'.code.toByte() &&
        bytes[bytes.size - 127] == 'A'.code.toByte() && bytes[bytes.size - 126] == 'G'.code.toByte()

private fun syncSafeToInt(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0x7F) shl 21) or ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
        ((bytes[offset + 2].toInt() and 0x7F) shl 7) or (bytes[offset + 3].toInt() and 0x7F)

private fun syncSafe(value: Int): ByteArray = byteArrayOf(
    ((value ushr 21) and 0x7F).toByte(), ((value ushr 14) and 0x7F).toByte(),
    ((value ushr 7) and 0x7F).toByte(), (value and 0x7F).toByte(),
)

private fun decodeTextFrame(payload: ByteArray): String {
    if (payload.isEmpty()) return ""
    val textBytes = payload.copyOfRange(1, payload.size)
    val charset = when (payload[0].toInt()) {
        0 -> StandardCharsets.ISO_8859_1; 1 -> Charset.forName("UTF-16")
        2 -> Charset.forName("UTF-16BE"); else -> StandardCharsets.UTF_8
    }
    return textBytes.toString(charset).trimEnd(' ').removePrefix("﻿").trim()
}

private fun ByteArray.toString(start: Int, end: Int, charset: java.nio.charset.Charset): String =
    copyOfRange(start, end).toString(charset)

@Preview(showBackground = true)
@Composable
private fun BorrowBoxBackupPreview() {
    BackupborrowboxTheme { StorageSummary(StorageState.Ready(bookCount = 3)) }
}
