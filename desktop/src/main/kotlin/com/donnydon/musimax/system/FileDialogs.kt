package com.donnydon.musimax.system

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.UIManager
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.plaf.nimbus.NimbusLookAndFeel

/** What a file dialog is for. */
enum class Ask { FOLDER, OPEN, SAVE }

/** The desktop's own file dialogs. */
object FileDialogs {
    /** [types] is a name and patterns, as in "Playlists|*.m3u8;*.m3u"; the first is what a new file gets. Null if nothing was chosen. */
    suspend fun pick(ask: Ask, window: Long, title: String, name: String = "", types: String = "", folder: String = ""): File? {
        if (NativeSystem.windows) return withContext(Dispatchers.IO) { WindowsNative.nativePick(ask.ordinal, window, title, name, types, folder)?.let(::File) }
        val patterns = types.substringAfter('|', "").split(';').filter { it.isNotEmpty() }
        val file = try {
            withContext(Dispatchers.IO) { portal(ask, window, title, name, types.substringBefore('|'), patterns, folder) }
        } catch (e: Exception) {
            System.err.println("No file dialogs from the desktop: $e")
            withContext(Dispatchers.Swing) { swing(ask, title, name, types.substringBefore('|'), patterns, folder) }
        }
        return if (ask == Ask.SAVE && file != null && file.extension.isEmpty() && patterns.isNotEmpty()) File(file.path + patterns[0].removePrefix("*")) else file
    }

    /** Linux desktops show their own dialog when asked over the message bus. */
    private suspend fun portal(ask: Ask, window: Long, title: String, name: String, type: String, patterns: List<String>, folder: String): File? {
        val bus = checkNotNull(LinuxBus.connection) { "no message bus" }
        val chooser = bus.getRemoteObject("org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop", FileChooser::class.java)
        val token = "musimax${System.nanoTime()}"
        val options: Options = hashMapOf("handle_token" to Variant(token), "modal" to Variant(true))
        if (ask == Ask.FOLDER) options["directory"] = Variant(true)
        if (name.isNotEmpty()) options["current_name"] = Variant(name)
        if (folder.isNotEmpty()) options["current_folder"] = Variant(folder.toByteArray() + 0, "ay")
        if (patterns.isNotEmpty()) options["filters"] = Variant(
            listOf(FileFilter(type, patterns.mapTo(ArrayList()) { FileRule(UInt32(0), it) }), FileFilter("All files", arrayListOf(FileRule(UInt32(0), "*")))),
            "a(sa(us))",
        )
        val answer = CompletableDeferred<PortalRequest.Response>()
        // The answer's address is known beforehand, so it can't be missed.
        val address = "/org/freedesktop/portal/desktop/request/${bus.uniqueName.removePrefix(":").replace('.', '_')}/$token"
        val listening = bus.addSigHandler(PortalRequest.Response::class.java, DBusSigHandler { if (it.path == address) answer.complete(it) })
        try {
            val parent = if (window != 0L) "x11:${window.toString(16)}" else ""
            if (ask == Ask.SAVE) chooser.SaveFile(parent, title, options) else chooser.OpenFile(parent, title, options)
            val chosen = answer.await()
            if (chosen.response.toInt() != 0) return null
            return (chosen.results["uris"]?.value as? List<*>)?.firstOrNull()?.let { File(URI(it.toString())) }
        } finally {
            listening.close()
        }
    }

    /** Java's own dialog, for desktops that have none to offer. */
    private fun swing(ask: Ask, title: String, name: String, type: String, patterns: List<String>, folder: String): File? {
        // Java's imitation of GTK can't choose the folder it shows.
        runCatching { UIManager.setLookAndFeel(NimbusLookAndFeel()) }
        // Without buttons to delete and rename files.
        UIManager.put("FileChooser.readOnly", true)
        val dialog = object : JFileChooser(folder.ifEmpty { null }) {
            override fun approveSelection() {
                val sure = ask != Ask.SAVE || !selectedFile.exists() || JOptionPane.showConfirmDialog(this, "Replace “${selectedFile.name}”?", title, JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION
                if (sure) super.approveSelection()
            }
        }
        dialog.dialogTitle = title
        if (ask == Ask.FOLDER) {
            dialog.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            dialog.selectedFile = dialog.currentDirectory
        }
        if (patterns.isNotEmpty()) dialog.fileFilter = FileNameExtensionFilter(type, *patterns.map { it.substringAfterLast('.') }.toTypedArray())
        if (name.isNotEmpty()) dialog.selectedFile = File(dialog.currentDirectory, name)
        val answer = when (ask) { Ask.SAVE -> dialog.showSaveDialog(null); Ask.OPEN -> dialog.showOpenDialog(null); Ask.FOLDER -> dialog.showDialog(null, "Choose") }
        return dialog.selectedFile.takeIf { answer == JFileChooser.APPROVE_OPTION }
    }
}
