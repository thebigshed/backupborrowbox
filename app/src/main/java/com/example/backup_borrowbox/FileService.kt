package com.example.backup_borrowbox

import android.os.ParcelFileDescriptor
import java.io.File

// Runs inside Shizuku's shell process, which has read access to Android/data/<other-app>
class FileService : IFileService.Stub() {
    override fun listDir(path: String): List<String> =
        File(path).listFiles()?.map { it.name } ?: emptyList()

    override fun openFile(path: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
}
