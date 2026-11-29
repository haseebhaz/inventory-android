@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.haseeb.inventory.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.haseeb.inventory.data.Dates
import com.haseeb.inventory.data.Product
import com.haseeb.inventory.data.fmtQty
import com.haseeb.inventory.print.PrintTarget
import com.haseeb.inventory.print.Report
import com.haseeb.inventory.print.Section
import com.haseeb.inventory.ui.theme.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// ------------------------------------------------------------------ layout
@Composable
fun BlueTopBar(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(Blue).statusBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
        else Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) Text(subtitle, color = Color.White.copy(alpha = .8f), fontSize = 12.sp, maxLines = 1)
        }
        actions()
    }
}

@Composable
fun PageScaffold(title: String, subtitle: String? = null, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {},
         bottom: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Page)) {
        BlueTopBar(title, subtitle, onBack, actions)
        Column(Modifier.weight(1f).fillMaxWidth()) { content() }
        bottom()
    }
}

@Composable
fun VCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).clip(RoundedCornerShape(12.dp))
            .background(Color.White).then(if (onClick != null) Modifier.clickable { onClick() } else Modifier).padding(12.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
fun Chip(text: String, fg: Color, bg: Color) {
    Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp))
}

fun statusColors(status: String): Pair<Color, Color> = when {
    status.startsWith("NEW") || status.startsWith("Sent") -> Blue to BlueLight
    status.startsWith("LATE") || status.startsWith("Balance") || status.startsWith("balance") -> Orange to OrangeLight
    status.startsWith("Draft") || status.startsWith("Pending") -> Color(0xFF8A6100) to YellowLight
    status.startsWith("Issued") || status.startsWith("Received") || status.startsWith("Accepted") || status.startsWith("To Do") -> Green to GreenLight
    status.startsWith("Cancel") || status.startsWith("SHORT") -> Red to Color(0xFFFDE4E4)
    else -> Muted to Page
}

@Composable
fun StatusChip(status: String) { val (f, b) = statusColors(status); Chip(status, f, b) }

/** The big rounded red action button at the bottom (Vyapar "+ Add New Sale" style). */
@Composable
fun PillButton(text: String, icon: ImageVector = Icons.Default.Add, color: Color = Red, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(onClick = onClick, shape = RoundedCornerShape(50), colors = ButtonDefaults.buttonColors(containerColor = color),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp), modifier = modifier) {
        Icon(icon, null); Spacer(Modifier.width(6.dp)); Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
fun BottomActions(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
fun SummaryTile(label: String, value: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).clickable { onClick() }.padding(12.dp)) {
        Text(label, color = Muted, fontSize = 12.sp, maxLines = 1)
        Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 22.sp)
    }
}

@Composable
fun QuickTile(icon: ImageVector, label: String, tint: Color = Blue, onClick: () -> Unit) {
    Column(Modifier.width(78.dp).clickable { onClick() }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(tint.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint)
        }
        Text(label, fontSize = 11.sp, textAlign = TextAlign.Center, color = Ink, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
fun Empty(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { Text(text, color = Muted, textAlign = TextAlign.Center) }
}

// ------------------------------------------------------------------ inputs
@Composable
fun DateField(label: String, date: LocalDate, modifier: Modifier = Modifier, enabled: Boolean = true, onChange: (LocalDate) -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { show = true }, enabled = enabled, modifier = modifier, shape = RoundedCornerShape(10.dp)) {
        Icon(Icons.Default.CalendarMonth, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
        Text("$label ${Dates.fmtDate(date)}", maxLines = 1)
    }
    if (show) {
        val st = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(onDismissRequest = { show = false },
            confirmButton = { TextButton(onClick = {
                st.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; show = false
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { show = false }) { Text("Cancel") } }) { DatePicker(st) }
    }
}

/** Scan box: hardware scanner (types + Enter), keyboard, or camera button. */
@Composable
fun ScanField(hint: String = "Scan barcode / item code / name", modifier: Modifier = Modifier, onCode: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    fun submit() { val t = text.trim(); if (t.isNotEmpty()) { onCode(t); text = "" } }
    OutlinedTextField(
        value = text, onValueChange = { text = it }, singleLine = true, placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = {
            IconButton(onClick = {
                GmsBarcodeScanning.getClient(ctx).startScan().addOnSuccessListener { b -> b.rawValue?.let(onCode) }
            }) { Icon(Icons.Default.QrCodeScanner, "Camera scan", tint = Blue) }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(10.dp))
            .onPreviewKeyEvent { if (it.key == Key.Enter && it.type == KeyEventType.KeyUp) { submit(); true } else it.key == Key.Enter },
    )
}

fun parseQty(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

/** Pop-up with unit and quantity (0 removes) and a favourite tick. */
@Composable
fun QtyDialog(product: Product, initial: Double, isFav: Boolean?, title: String = "Quantity", onFav: (Boolean) -> Unit = {},
              onDismiss: () -> Unit, onOk: (Double) -> Unit) {
    var t by remember { mutableStateOf(if (initial > 0) fmtQty(initial) else "") }
    var fav by remember { mutableStateOf(isFav ?: false) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(product.displayName, fontSize = 17.sp) },
        text = {
            Column {
                Text("${product.code.ifEmpty { "-" }}   ·   Unit: ${product.uom}", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(t, { t = it }, label = { Text("$title (${product.uom})") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onOk(parseQty(t) ?: 0.0) }))
                Text("0 removes the line", color = Muted, fontSize = 12.sp)
                if (isFav != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { fav = !fav; onFav(fav) }) {
                    Checkbox(fav, { fav = it; onFav(it) }); Text("★ Favourite")
                }
            }
        },
        confirmButton = { Button(onClick = { onOk(parseQty(t) ?: 0.0) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun ConfirmDialog(title: String, text: String, ok: String = "OK", onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { Button(onClick = { onDismiss(); onOk() }) { Text(ok) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

// --------------------------------------------------------- product picker
/**
 * Full-screen product search: "Scan / Search" (filters as you type) and "Categories" tree.
 * Every row shows code, name, UoM and how much is already in the request.
 */
@Composable
fun ProductPicker(products: List<Product>, categoryPath: (Product) -> List<String>, inRequest: (Product) -> Double,
                  onPick: (Product) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var tab by remember { mutableIntStateOf(0) }
        var q by remember { mutableStateOf("") }
        var path by remember { mutableStateOf(listOf<String>()) }
        Column(Modifier.fillMaxSize().background(Page)) {
            BlueTopBar("Add product", "${products.size} shop products", onBack = onDismiss)
            TabRow(selectedTabIndex = tab, containerColor = Color.White) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Scan / Search") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Categories") })
            }
            OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("Filter: name, code or barcode") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    val ctx = LocalContext.current
                    IconButton(onClick = { GmsBarcodeScanning.getClient(ctx).startScan().addOnSuccessListener { b -> b.rawValue?.let { q = it } } }) {
                        Icon(Icons.Default.QrCodeScanner, "Camera", tint = Blue)
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(10.dp).background(Color.White, RoundedCornerShape(10.dp)), shape = RoundedCornerShape(10.dp))
            val filtered = remember(q, products) {
                val t = q.trim()
                if (t.isEmpty()) products else products.filter { it.name.contains(t, true) || it.code.contains(t, true) || it.barcode.contains(t) }
            }
            if (tab == 0 || q.isNotBlank()) {
                ProductList(filtered, inRequest, onPick)
            } else {
                // category tree: drill down level by level
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { path = emptyList() }) { Text("All") }
                    path.forEachIndexed { i, s -> Text(" ▸ "); TextButton(onClick = { path = path.take(i + 1) }) { Text(s) } }
                }
                val here = products.filter { categoryPath(it).take(path.size) == path }
                val subs = here.mapNotNull { categoryPath(it).getOrNull(path.size) }.distinct().sorted()
                val direct = here.filter { categoryPath(it).size == path.size }
                LazyColumn {
                    items(subs) { s ->
                        VCard(onClick = { path = path + s }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Folder, null, tint = Yellow); Spacer(Modifier.width(10.dp))
                                Text(s, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                Text("${here.count { categoryPath(it).getOrNull(path.size) == s }}", color = Muted)
                                Icon(Icons.Default.ChevronRight, null, tint = Muted)
                            }
                        }
                    }
                    items(direct, key = { it.id }) { p -> ProductRow(p, inRequest(p)) { onPick(p) } }
                }
            }
        }
    }
}

@Composable
fun ProductList(list: List<Product>, inRequest: (Product) -> Double, onPick: (Product) -> Unit) {
    if (list.isEmpty()) Empty("No product found.\nOnly products with Shop Product ticked are listed.")
    LazyColumn { items(list, key = { it.id }) { p -> ProductRow(p, inRequest(p)) { onPick(p) } } }
}

@Composable
fun ProductRow(p: Product, inReq: Double, trailing: String? = null, onClick: () -> Unit) {
    VCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${p.code.ifEmpty { "-" }}  ·  ${p.uom}", color = Muted, fontSize = 12.sp)
            }
            if (inReq > 0) Chip("In request ${fmtQty(inReq)}", Green, GreenLight)
            trailing?.let { Text(it, fontWeight = FontWeight.Bold) }
        }
    }
}

// ------------------------------------------------------------------ print
@Composable
fun PrintButton(vm: AppViewModel, label: String = "Print", report: () -> Report?) {
    var expanded by remember { mutableStateOf(false) }
    val act = LocalContext.current as Activity
    Box {
        OutlinedButton(onClick = { expanded = true }, shape = RoundedCornerShape(50)) {
            Icon(Icons.Default.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(label)
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("Preview") }, leadingIcon = { Icon(Icons.Default.Visibility, null) },
                onClick = { expanded = false; report()?.let { vm.go(Screen.Preview(it)) } })
            PrintTarget.entries.forEach { t ->
                DropdownMenuItem(text = { Text(t.label) }, leadingIcon = {
                    Icon(when (t) { PrintTarget.THERMAL -> Icons.Default.Receipt; PrintTarget.SHARE -> Icons.Default.Share; else -> Icons.Default.PictureAsPdf }, null)
                }, onClick = { expanded = false; report()?.let { vm.print(act, it, t) } })
            }
        }
    }
}

@Composable
private fun ReportRow(sec: Section, cells: List<String>, bold: Boolean) {
    Row(Modifier.padding(vertical = 3.dp)) {
        sec.cols.forEachIndexed { i, c ->
            Text(cells.getOrElse(i) { "" }, fontSize = 13.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                textAlign = if (c.right) TextAlign.End else TextAlign.Start, maxLines = 2,
                modifier = Modifier.width(if (c.weight > 1) 170.dp else if (c.right) 64.dp else 70.dp).padding(end = 4.dp))
        }
    }
}

/** On-screen version of a printable report. */
@Composable
fun ReportView(rep: Report) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            VCard {
                if (rep.company.isNotBlank()) Text(rep.company, color = Muted)
                Text(rep.title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                rep.meta.forEach { (k, v) -> Text("$k: $v", fontSize = 13.sp, color = Muted) }
            }
        }
        if (rep.sections.isEmpty()) item { Empty("Nothing to show for this selection.") }
        rep.sections.forEach { sec ->
            item {
                VCard {
                    if (sec.heading.isNotBlank()) Text(sec.heading, fontWeight = FontWeight.Bold, color = Blue)
                    sec.meta.forEach { Text(it, fontSize = 12.sp, color = Muted) }
                    Column(Modifier.horizontalScroll(rememberScrollState())) {
                        ReportRow(sec, sec.cols.map { it.label }, true)
                        HorizontalDivider(color = LineGrey)
                        sec.rows.forEach { ReportRow(sec, it, false) }
                        sec.total?.let { HorizontalDivider(color = LineGrey); ReportRow(sec, it, true) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun QtyCell(value: String, color: Color, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = LocalTextStyle.current.copy(textAlign = TextAlign.End, fontWeight = FontWeight.Bold),
        modifier = modifier.width(92.dp).background(color, RoundedCornerShape(8.dp)).border(0.dp, Color.Transparent))
}
