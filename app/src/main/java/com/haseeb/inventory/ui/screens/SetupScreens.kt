@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.haseeb.inventory.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.haseeb.inventory.data.*
import com.haseeb.inventory.print.Col
import com.haseeb.inventory.print.PrintTarget
import com.haseeb.inventory.print.Printer
import com.haseeb.inventory.print.Report
import com.haseeb.inventory.print.Reports
import com.haseeb.inventory.print.Section
import com.haseeb.inventory.ui.*
import com.haseeb.inventory.ui.theme.*
import java.time.LocalDate

@Composable
fun <T> Picker(label: String, options: List<Pair<T, String>>, selected: T?, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded, { expanded = it }, modifier) {
        OutlinedTextField(options.firstOrNull { it.first == selected }?.second ?: "", {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(expanded, { expanded = false }) {
            options.forEach { (v, t) -> DropdownMenuItem(text = { Text(t) }, onClick = { expanded = false; onSelect(v) }) }
        }
    }
}

// ================================================================= REPORTS
private val STORE_KINDS = listOf("shop" to "Shop-wise requests", "total" to "Total-wise requests", "matrix" to "Product × shop matrix",
    "issue_shop" to "Issue: requested vs issued (shop-wise)", "issue_total" to "Issue: requested vs issued (total)",
    "dispatch" to "Driver dispatch note", "shortage" to "Shortage report")
private val OUTLET_KINDS = listOf("total" to "My requests (total)", "issue_total" to "Requested vs delivered", "shortage" to "Shortage report")

@Composable
fun ReportsScreen(vm: AppViewModel, initial: String) {
    val store = vm.cfg.isStore
    val kinds = if (store) STORE_KINDS else OUTLET_KINDS
    var kind by remember { mutableStateOf(kinds.firstOrNull { it.first == initial }?.first ?: kinds.first().first) }
    var from by remember { mutableStateOf(LocalDate.now()) }
    var to by remember { mutableStateOf(LocalDate.now()) }
    var shop by remember { mutableIntStateOf(if (store) 0 else vm.cfg.myOutletId) }
    var onlyProblems by remember { mutableStateOf(false) }
    var driver by remember { mutableStateOf("") }
    var vehicle by remember { mutableStateOf("") }
    var rep by remember { mutableStateOf<Report?>(null) }
    fun load() = vm.work("Building report") {
        val shops = if (shop == 0) null else listOf(shop)
        val co = cfg.company
        rep = when (kind) {
            "dispatch" -> Reports.dispatch(co, vm.io { dispatch(from, vm.issueRun) }, from, vm.issueRun, driver, vehicle)
            else -> {
                val data = vm.io { shortage(shops, from, to) }
                when (kind) {
                    "shop" -> Reports.requests(co, data, from, to, shopWise = true, issue = false)
                    "total" -> Reports.requests(co, data, from, to, shopWise = false, issue = false)
                    "matrix" -> Reports.matrix(co, data, from, to)
                    "issue_shop" -> Reports.requests(co, data, from, to, shopWise = true, issue = true)
                    "issue_total" -> Reports.requests(co, data, from, to, shopWise = false, issue = true)
                    else -> Reports.shortage(co, data, from, to, onlyProblems)
                }
            }
        }
    }
    PageScaffold("Reports", kinds.first { it.first == kind }.second, onBack = { vm.back() }, actions = {
        PrintButton(vm, "") { rep }
    }) {
        VCard {
            Picker("Report", kinds, kind) { kind = it; rep = null }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                DateField(if (kind == "dispatch") "Date" else "From", from, Modifier.weight(1f)) { from = it; if (to < it) to = it }
                if (kind != "dispatch") DateField("To", to, Modifier.weight(1f)) { to = it }
            }
            if (kind == "dispatch") {
                RunSelector(vm)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(driver, { driver = it }, label = { Text("Driver (optional)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(vehicle, { vehicle = it }, label = { Text("Vehicle") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            } else if (store) {
                Picker("Shop", listOf(0 to "All shops") + vm.cfg.outlets.map { it.locationId to it.name }, shop, Modifier.padding(top = 4.dp)) { shop = it }
            }
            if (kind == "shortage") Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onlyProblems = !onlyProblems }) {
                Checkbox(onlyProblems, { onlyProblems = it }); Text("Only lines with shortage / pending")
            }
            Text("Dates = required date of the request.", color = Muted, fontSize = 11.sp)
            Button(onClick = { load() }, Modifier.fillMaxWidth()) { Text("Show") }
        }
        rep?.let { Box(Modifier.weight(1f)) { ReportView(it) } }
    }
}

// ================================================================ SETTINGS
@Composable
fun SettingsScreen(vm: AppViewModel) {
    var c by remember { mutableStateOf(vm.cfg) }
    var types by remember { mutableStateOf(listOf<Pair<Int, String>>()) }
    var locs by remember { mutableStateOf(listOf<Pair<Int, String>>()) }
    var rename by remember { mutableStateOf<Outlet?>(null) }
    LaunchedEffect(Unit) { vm.work("Loading from Odoo") { types = vm.io { listPickingTypes() }; locs = vm.io { listLocations() } } }
    val internal = locs.filter { !it.second.endsWith("(transit)") }
    PageScaffold("Settings", "${vm.cfg.db} · ${vm.cfg.login}", onBack = { vm.back() },
        bottom = { BottomActions { PillButton("Save settings", Icons.Default.Save, Blue, Modifier.fillMaxWidth()) { vm.applySettings(c); vm.back() } } }) {
        LazyColumn {
            item {
                VCard {
                    Text("This phone is", fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(c.mode == "store", { c = c.copy(mode = "store") }); Text("Central store")
                        Spacer(Modifier.width(12.dp))
                        RadioButton(c.mode == "outlet", { c = c.copy(mode = "outlet") }); Text("Outlet")
                    }
                    if (c.mode == "outlet") Picker("This phone's shop", c.outlets.map { it.locationId to it.name }, c.myOutletId) { c = c.copy(myOutletId = it) }
                    Text("Outlet phones only see Request, Receive and reports of their own shop. Real security is Odoo's user rights.",
                        color = Muted, fontSize = 11.sp)
                }
            }
            item {
                VCard {
                    Text("Odoo", fontWeight = FontWeight.Bold)
                    Picker("Operation type (internal transfers)", types, c.pickingTypeId) { c = c.copy(pickingTypeId = it) }
                    Picker("Central store location", internal, c.storeLocationId) { c = c.copy(storeLocationId = it) }
                    Picker("Transit location", locs, c.transitLocationId) { c = c.copy(transitLocationId = it) }
                    Picker("Department level (product category)", listOf("top" to "Top category", "full" to "Full path", "last" to "Last level"),
                        c.departmentLevel) { c = c.copy(departmentLevel = it) }
                    OutlinedTextField(c.productFilterLabel, { c = c.copy(productFilterLabel = it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Only products with tick (label)") })
                    OutlinedTextField(c.productFilterField, { c = c.copy(productFilterField = it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("…or technical field name (optional)") })
                }
            }
            item {
                VCard {
                    Text("Outlets (shop locations) - tick, tap name to rename", fontWeight = FontWeight.Bold)
                    if (internal.isEmpty()) Text("Loading locations…", color = Muted)
                }
            }
            items(internal.filter { it.first != c.storeLocationId }, key = { it.first }) { (id, name) ->
                val o = c.outlets.firstOrNull { it.locationId == id }
                VCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(o != null, { on ->
                            c = c.copy(outlets = if (on) c.outlets + Outlet(id, name.substringAfterLast("/").trim()) else c.outlets.filter { it.locationId != id })
                        })
                        Column(Modifier.weight(1f).clickable(enabled = o != null) { rename = o }) {
                            Text(o?.name ?: name.substringAfterLast("/").trim(), fontWeight = if (o != null) FontWeight.Bold else FontWeight.Normal)
                            Text(name, color = Muted, fontSize = 11.sp)
                        }
                    }
                }
            }
            item {
                VCard {
                    Text("Prints and timing", fontWeight = FontWeight.Bold)
                    OutlinedTextField(c.company, { c = c.copy(company = it) }, label = { Text("Company name on prints") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(c.cutoffTime, { c = c.copy(cutoffTime = it) }, label = { Text("Evening cut-off (HH:MM)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Text size ${(c.fontScale * 100).toInt()}%", modifier = Modifier.padding(top = 8.dp))
                    Slider(c.fontScale, { c = c.copy(fontScale = (Math.round(it * 20) / 20f)) }, valueRange = 0.85f..1.5f)
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }
    rename?.let { o ->
        var t by remember(o) { mutableStateOf(o.name) }
        AlertDialog(onDismissRequest = { rename = null }, title = { Text("Name on prints") },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { Button(onClick = {
                c = c.copy(outlets = c.outlets.map { if (it.locationId == o.locationId) it.copy(name = t.trim().ifEmpty { o.name }) else it }); rename = null
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("Cancel") } })
    }
}

// ========================================================= PRINTER SETTINGS
@Composable
fun PrinterSettingsScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    var c by remember { mutableStateOf(vm.cfg) }
    var devices by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    fun scan() { try { devices = Printer.bondedPrinters(ctx) } catch (e: Exception) { vm.message = e.message } }
    val needPerm = Build.VERSION.SDK_INT >= 31
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { scan() } else { vm.message = "Bluetooth permission is needed for the thermal printer." }
    }
    fun listDevices() {
        if (needPerm && ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            perm.launch(Manifest.permission.BLUETOOTH_CONNECT)
        else scan()
    }
    LaunchedEffect(Unit) { listDevices() }
    PageScaffold("Printer settings", onBack = { vm.back() },
        bottom = { BottomActions {
            OutlinedButton(onClick = {
                vm.saveConfig(c)
                val test = Report("TEST PRINT", listOf("Printer" to c.btPrinterName, "Mode" to c.escposMode),
                    listOf(Section("", listOf(Col("Product", weight = 4), Col("Qty", true)), listOf(listOf("Croissant butter", "24"), listOf("خبز عربي", "10")))),
                    c.company, listOf("Signature"))
                vm.print(ctx as Activity, test, PrintTarget.THERMAL)
            }, Modifier.weight(1f)) { Text("Test thermal print") }
            PillButton("Save", Icons.Default.Save, Blue, Modifier.weight(1f)) { vm.saveConfig(c); vm.message = "Printer saved."; vm.back() }
        } }) {
        LazyColumn {
            item {
                VCard {
                    Text("80mm Bluetooth printer", fontWeight = FontWeight.Bold)
                    Text("Pair the printer first in Android Bluetooth settings (PIN usually 0000 or 1234), then pick it here.", color = Muted, fontSize = 12.sp)
                    TextButton(onClick = { listDevices() }) { Icon(Icons.Default.Bluetooth, null); Text(" Refresh paired devices") }
                }
            }
            items(devices, key = { it.second }) { (name, addr) ->
                VCard(onClick = { c = c.copy(btPrinterAddress = addr, btPrinterName = name) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(c.btPrinterAddress == addr, { c = c.copy(btPrinterAddress = addr, btPrinterName = name) })
                        Column { Text(name, fontWeight = FontWeight.SemiBold); Text(addr, color = Muted, fontSize = 11.sp) }
                    }
                }
            }
            item {
                VCard {
                    Text("ESC/POS mode", fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(c.escposMode == "text", { c = c.copy(escposMode = "text") }); Text("Text (fast, English only)")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(c.escposMode == "image", { c = c.copy(escposMode = "image") }); Text("Image (Arabic product names)")
                    }
                    Text("Paper", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(c.thermalChars == 48, { c = c.copy(thermalChars = 48, thermalDots = 576) }); Text("80mm (48 chars / 576 dots)")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(c.thermalChars == 32, { c = c.copy(thermalChars = 32, thermalDots = 384) }); Text("58mm (32 chars / 384 dots)")
                    }
                    Text("A4 and PDF use Android's print screen: choose any Wi-Fi printer or \"Save as PDF\".", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
