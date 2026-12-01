package com.amcapcut.bridge

import java.io.File
import kotlin.system.exitProcess

class FileUserService : IFileService.Stub() {

    private val draftRoots = listOf(
        "/storage/emulated/0/Android/data/com.lemon.lvoverseas/files/VodDraft",
        "/storage/emulated/0/Android/data/com.lemon.lvoverseas/files/NewDraft",
        "/storage/emulated/0/Android/data/com.vega.edit/files/VodDraft",
        "/storage/emulated/0/Android/data/com.vega.edit/files/NewDraft"
    )

    override fun listDrafts(): String {
        val found = mutableListOf<File>()
        for (rootPath in draftRoots) {
            val root = File(rootPath)
            if (root.exists() && root.isDirectory) {
                root.walkTopDown()
                    .filter {
                        it.isFile &&
                        it.name == "draft_content.json" &&
                        !it.absolutePath.lowercase().contains("template")
                    }
                    .forEach { found.add(it) }
            }
        }
        return found
            .sortedByDescending { it.lastModified() }
            .joinToString("\n") { it.absolutePath }
    }

    override fun readFile(path: String): String {
        val file = File(path)
        return if (file.exists()) file.readText(Charsets.UTF_8) else ""
    }

    override fun writeFileWithBackup(path: String, content: String): Boolean {
        return try {
            val target = File(path)
            if (!target.exists()) return false
            val backup = File("$path.bak")
            target.copyTo(backup, overwrite = true)
            target.writeText(content, Charsets.UTF_8)
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun destroy() {
        exitProcess(0)
    }
}
  