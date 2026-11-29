package com.haseeb.inventory.print

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import com.haseeb.inventory.data.AppConfig
import com.haseeb.inventory.data.AppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** Where a report goes. Mirrors the Windows app's print targets. */
enum class PrintTarget(val label: String) {
    THERMAL("80mm thermal (Bluetooth)"),
    A4("A4 printer / PDF"),
    PDF80("80mm PDF"),
    SHARE("Share as text (WhatsApp...)"),
}

object Printer {
    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val keepAlive = mutableListOf<WebView>()

    @SuppressLint("MissingPermission")
    fun bondedPrinters(ctx: Context): List<Pair<String, String>> {
        val ad = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            ?: throw AppError("This phone has no Bluetooth.")
        if (!ad.isEnabled) throw AppError("Turn Bluetooth on, then try again.")
        return ad.bondedDevices.map { (it.name ?: it.address) to it.address }
    }

    @SuppressLint("MissingPermission")
    suspend fun sendBluetooth(ctx: Context, address: String, data: ByteArray) = withContext(Dispatchers.IO) {
        if (address.isBlank()) throw AppError("Choose the Bluetooth printer in Menu > Printer settings.")
        val ad = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            ?: throw AppError("This phone has no Bluetooth.")
        if (!ad.isEnabled) throw AppError("Turn Bluetooth on, then try again.")
        ad.cancelDiscovery()
        val dev = ad.getRemoteDevice(address)
        val sock = dev.createRfcommSocketToServiceRecord(SPP)
        try {
            sock.connect()
            val os = sock.outputStream
            data.toList().chunked(512).forEach { os.write(it.toByteArray()); os.flush(); Thread.sleep(15) }
            Thread.sleep(400)
        } catch (e: Exception) {
            throw AppError("Printer not reachable: ${e.message}. Is it on and paired?")
        } finally {
            try { sock.close() } catch (_: Exception) {}
        }
    }

    /** Android print dialog (any printer, or "Save as PDF"). */
    fun printHtml(activity: Activity, html: String, jobName: String, a4: Boolean) {
        val wv = WebView(activity)
        keepAlive += wv
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                val pm = activity.getSystemService(Context.PRINT_SERVICE) as PrintManager
                val media = if (a4) PrintAttributes.MediaSize.ISO_A4
                            else PrintAttributes.MediaSize("R80", "80mm roll", 3150, 11690)
                val attrs = PrintAttributes.Builder().setMediaSize(media)
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()
                pm.print(jobName, view.createPrintDocumentAdapter(jobName), attrs)
                view.postDelayed({ keepAlive.remove(view) }, 120_000)
            }
        }
        wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    fun shareText(activity: Activity, text: String, title: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text)
        activity.startActivity(Intent.createChooser(i, "Share $title"))
    }

    suspend fun print(activity: Activity, rep: Report, target: PrintTarget, cfg: AppConfig) {
        when (target) {
            PrintTarget.THERMAL -> {
                val data = if (cfg.escposMode == "image") withContext(Dispatchers.Default) { EscPos.image(rep, cfg.thermalDots) }
                           else EscPos.text(rep, cfg.thermalChars)
                sendBluetooth(activity, cfg.btPrinterAddress, data)
            }
            PrintTarget.A4 -> printHtml(activity, HtmlRender.html(rep, true), rep.title, true)
            PrintTarget.PDF80 -> printHtml(activity, HtmlRender.html(rep, false), rep.title, false)
            PrintTarget.SHARE -> shareText(activity, "```\n" + EscPos.plain(rep, 32).joinToString("\n\n") + "```", rep.title)
        }
    }
}
