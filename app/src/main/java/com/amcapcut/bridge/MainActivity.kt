package com.amcapcut.bridge

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import rikka.shizuku.Shizuku
import java.io.File

class MainActivity : AppCompatActivity() {

    private var fileService: IFileService? = null
    private var parsedLayers: List<ParsedLayer> = emptyList()
    private var draftPaths: List<String> = emptyList()

    private lateinit var statusText: TextView
    private lateinit var layerSpinner: Spinner
    private lateinit var draftSpinner: Spinner
    private lateinit var clipIndexInput: EditText

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName("com.amcapcut.bridge", FileUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("fileservice")
        .debuggable(false)
        .version(1)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            fileService = IFileService.Stub.asInterface(service)
            statusText.text = "Status: Terhubung ke Shizuku"
            refreshDraftList()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            fileService = null
            statusText.text = "Status: Koneksi Shizuku terputus"
        }
    }

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                bindShizukuService()
            } else {
                statusText.text = "Status: Izin Shizuku ditolak"
            }
        }

    private val xmlPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                val xmlText = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: return@registerForActivityResult
                parsedLayers = XmlToCapcutConverter.extractLayers(xmlText)
                val labels = parsedLayers.map { "${it.label} (${it.keyframes.length()} properti)" }
                layerSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
                Toast.makeText(this, "Ketemu ${parsedLayers.size} layer XML", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal baca XML: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        statusText = TextView(this).apply {
            text = "Status: Mengecek Shizuku..."
            textSize = 16f
        }

        val btnConnect = Button(this).apply {
            text = "1. Hubungkan Izin Shizuku"
            setOnClickListener { checkAndConnectShizuku() }
        }

        val btnPickXml = Button(this).apply {
            text = "2. Pilih File XML Alight Motion"
            setOnClickListener { xmlPicker.launch("text/xml") }
        }

        val lblLayer = TextView(this).apply { text = "\nPilih Layer XML:" }
        layerSpinner = Spinner(this)

        val lblDraft = TextView(this).apply { text = "\nPilih Proyek Draft CapCut:" }
        draftSpinner = Spinner(this)

        val btnRefreshDraft = Button(this).apply {
            text = "Muat Ulang Daftar Draft CapCut"
            setOnClickListener { refreshDraftList() }
        }

        val lblClip = TextView(this).apply { text = "\nUrutan Klip di Timeline Utama (mulai dari 0):" }
        clipIndexInput = EditText(this).apply {
            setText("0")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }

        val btnApply = Button(this).apply {
            text = "3. Pasang Keyframe ke Draft CapCut"
            setOnClickListener { applyConversion() }
        }

        root.addView(statusText)
        root.addView(btnConnect)
        root.addView(btnPickXml)
        root.addView(lblLayer)
        root.addView(layerSpinner)
        root.addView(lblDraft)
        root.addView(draftSpinner)
        root.addView(btnRefreshDraft)
        root.addView(lblClip)
        root.addView(clipIndexInput)
        root.addView(btnApply)

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        Shizuku.addRequestPermissionResultListener(permissionListener)
        checkAndConnectShizuku()
    }

    private fun checkAndConnectShizuku() {
        if (!Shizuku.pingBinder()) {
            statusText.text = "Status: Aplikasi Shizuku belum aktif"
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindShizukuService()
        } else {
            Shizuku.requestPermission(1001)
        }
    }

    private fun bindShizukuService() {
        if (fileService == null) {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }
    }

    private fun refreshDraftList() {
        val svc = fileService ?: return
        val rawPaths = svc.listDrafts()
        draftPaths = if (rawPaths.isBlank()) emptyList() else rawPaths.split("\n")
        val displayNames = if (draftPaths.isEmpty()) {
            listOf("Draft CapCut tidak ditemukan")
        } else {
            draftPaths.map { File(it).parentFile?.name ?: it }
        }
        draftSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, displayNames)
    }

    private fun applyConversion() {
        val svc = fileService
        if (svc == null) {
            Toast.makeText(this, "Hubungkan Shizuku dulu.", Toast.LENGTH_SHORT).show()
            return
        }
        if (parsedLayers.isEmpty() || draftPaths.isEmpty()) {
            Toast.makeText(this, "Pilih file XML dan pastikan draft CapCut terbaca.", Toast.LENGTH_SHORT).show()
            return
        }

        val selectedLayer = parsedLayers[layerSpinner.selectedItemPosition]
        val selectedDraftPath = draftPaths[draftSpinner.selectedItemPosition]
        val clipIdx = clipIndexInput.text.toString().toIntOrNull() ?: 0

        try {
            val draftRaw = svc.readFile(selectedDraftPath).trim()
            if (!draftRaw.startsWith("{")) {
                Toast.makeText(this, "Draft terenkripsi, gunakan versi CapCut dengan JSON terbuka.", Toast.LENGTH_LONG).show()
                return
            }
            val updatedJson = XmlToCapcutConverter.applyToDraft(draftRaw, selectedLayer.keyframes, clipIdx)
            val ok = svc.writeFileWithBackup(selectedDraftPath, updatedJson)
            if (ok) {
                Toast.makeText(this, "Berhasil pasang keyframe ke klip #$clipIdx!", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Gagal menyimpan perubahan file.", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        if (fileService != null) {
            Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
        }
    }
}
