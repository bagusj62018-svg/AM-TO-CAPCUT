package com.amcapcut.bridge;

interface IFileService {
    String listDrafts();
    String readFile(String path);
    boolean writeFileWithBackup(String path, String content);
    void destroy() = 16777114;
}
