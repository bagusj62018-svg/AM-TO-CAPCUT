package com.amcapcut.bridge;

interface IFileService {
    String listDrafts() = 1;
    String readFile(String path) = 2;
    boolean writeFileWithBackup(String path, String content) = 3;
    void destroy() = 16777114;
}
