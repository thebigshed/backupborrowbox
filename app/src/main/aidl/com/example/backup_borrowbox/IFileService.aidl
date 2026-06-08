package com.example.backup_borrowbox;

interface IFileService {
    List<String> listDir(in String path);
    ParcelFileDescriptor openFile(in String path);
}
