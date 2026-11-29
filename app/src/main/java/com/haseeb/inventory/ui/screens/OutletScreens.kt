@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.haseeb.inventory.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haseeb.inventory.data.*
import com.haseeb.inventory.print.Reports
import com.haseeb.inventory.ui.*
import com.haseeb.inventory.ui.theme.*

// ================================================================= REQUEST
@Composable
fun RequestEditorScreen(vm: AppViewModel) {
    val ed = vm.editing
    var picker by remember { mutableStateOf(false) }
    var qtyFor by remember { mutableStateOf<Product?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf(false) }
    val ro = vm.readonly

    fun onScan(code: String) {
        val t = code.trim()
        val p = vm.catalog.firstOrNull { it.barcode == t } ?: vm.catalog.firstOrNull { it.code.equals(t, true) }
        if (p != null) { qtyFor = p; return }
        val hits = vm.catalog.filter { it.name.contains(t, true) }
        if (hits.size == 1) qtyFor = hits[0] else { vm.message = if (hits.isEmpty()) "No shop product for '$t'." else "${hits.size} products match - pick one."; if (hits.isNotEmpty()) picker = true }
    }

    PageScaffold(
        title = ed?.name ?: "New request",
        subtitle = vm.cfg.outletName(vm.myOutlet) + (ed?.let { "  ·  " + it.shopStatus() } ?: ""),
        onBack = { vm.back() },
        actions = {
            PrintButton(vm, "") { vm.requestSlip() }
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null, tint = Color.White) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("New request") }, onClick = { menu = false; vm.startNew() })
                DropdownMenuItem(text = { Text("My requests") }, onClick = { menu = false; vm.go(Screen.MyRequests) })
                if (ed != null) DropdownMenuItem(text = { Text("Shortage report") }, onClick = { menu = false; vm.go(Screen.Reports("shortage")) })
                if (ed != null && !ro) DropdownMenuItem(text = { Text("Cancel this request", color = Red) }, onClick = { menu = false; confirmCancel = true })
            }
        },
        bottom = {
            BottomActions {
                if (ro) {
                    Text("Locked: the store accepted this request (To Do).", Modifier.weight(1f), color = Muted, fontSize = 13.sp)
                    PillButton("New", Icons.Default.Add, Blue) { vm.startNew() }
                } else {
                    OutlinedButton(onClick = { vm.saveDraft() }, Modifier.weight(1f)) { Text("Save draft") }
                    PillButton("Submit to store", Icons.Default.Send, modifier = Modifier.weight(1.6f)) {
                        if (vm.reqItems.none { it.qty > 0 }) { vm.message = "Enter at least one quantity." } else { vm.go(Screen.Review) }
                    }
                }
            }
        },
    ) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                VCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DateField("Required", vm.required, Modifier.weight(1f), enabled = !ro) { vm.required = it }
                    }
                    if (vm.lateWarning) Text("After the ${vm.cfg.cutoffTime} cut-off: required date set to the day after tomorrow. " +
                        "Choosing tomorrow marks the request LATE.", color = Orange, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    if (ed?.isSent == true && !ro) Text("Sent ${Dates.fmt(ed.sentAtUtc)} - you can still change it until the store marks it To Do.",
                        color = Blue, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    OutlinedTextField(vm.note, { vm.note = it }, label = { Text("Note") }, enabled = !ro, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                }
            }
            if (!ro) item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { vm.loadFavourites() }, label = { Text("★ Load favourites") })
                    AssistChip(onClick = { vm.repeatLast() }, label = { Text("Repeat last request") })
                    AssistChip(onClick = { picker = true }, label = { Text("Categories / search") }, leadingIcon = { Icon(Icons.Default.Category, null) })
                }
            }
            if (!ro) item { ScanField(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { onScan(it) } }
            item {
                val n = vm.reqItems.count { it.qty > 0 }
                SectionTitle("Items ($n)  ·  total ${fmtQty(vm.reqItems.sumOf { it.qty })}")
            }
            if (vm.reqItems.isEmpty()) item { Empty("Load favourites, repeat the last request,\nor scan / search products.") }
            itemsIndexed(vm.reqItems, key = { _, it -> it.product.id }) { _, it ->
                VCard(onClick = if (ro) null else ({ qtyFor = it.product })) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(it.product.name, fontWeight = FontWeight.SemiBold, color = if (it.qty > 0) Ink else Muted)
                            Text("${it.product.code.ifEmpty { "-" }}  ·  ${vm.svc?.departmentOf(it.product) ?: ""}", color = Muted, fontSize = 12.sp)
                        }
                        Text(if (it.qty > 0) fmtQty(it.qty) else "0", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (it.qty > 0) Blue else Muted)
                        Text(" ${it.product.uom}", color = Muted, fontSize = 12.sp)
                    }
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }
    if (picker) ProductPicker(vm.catalog, { vm.svc?.categoryPath(it) ?: emptyList() }, { vm.qtyOf(it) },
        onPick = { qtyFor = it }, onDismiss = { picker = false })
    qtyFor?.let { p ->
        QtyDialog(p, vm.qtyOf(p), vm.isFav(p), onFav = { vm.toggleFav(p, it) }, onDismiss = { qtyFor = null }) { q ->
            vm.setQty(p, q); qtyFor = null
        }
    }
    if (confirmCancel) ConfirmDialog("Cancel request", "Cancel ${ed?.name}? The store will not see it any more.", "Cancel request",
        { confirmCancel = false }) { vm.cancelEditing() }
    PendingConflictDialog(vm)
}

@Composable
fun PendingConflictDialog(vm: AppViewModel) {
    val p = vm.pendingConflict ?: return
    AlertDialog(onDismissRequest = { vm.pendingConflict = null },
        title = { Text("Pending request exists") },
        text = { Text("This shop already has ${p.name} (${p.shopStatus()}), probably from another phone or PC. " +
            "Only one request can be pending until the store marks it To Do.") },
        confirmButton = { Button(onClick = { vm.addToPending(true) }) { Text("Add my lines to it") } },
        dismissButton = { TextButton(onClick = { vm.pendingConflict = null }) { Text("Cancel") } })
}

@Composable
fun ReviewScreen(vm: AppViewModel) {
    val lines = vm.reqItems.filter { it.qty > 0 }
    PageScaffold("Review request", vm.cfg.outletName(vm.myOutlet), onBack = { vm.back() },
        bottom = {
            BottomActions {
                PrintButton(vm) { vm.requestSlip() }
                PillButton("Confirm and send", Icons.Default.Send, modifier = Modifier.weight(1f)) { vm.confirmAndSend() }
            }
        }) {
        LazyColumn {
            item {
                VCard {
                    Text("Required ${Dates.fmtDate(vm.required)}", fontWeight = FontWeight.Bold)
                    Text("${lines.size} items  ·  total ${fmtQty(lines.sumOf { it.qty })}", color = Muted)
                    if (vm.note.isNotBlank()) Text("Note: ${vm.note}", color = Muted)
                    val late = Dates.isLate(vm.cfg, Dates.nowUtc(), Dates.requiredUtc(vm.required))
                    if (late) Text("LATE: sent after the cut-off for this date. The store may bring it on the last run or the day after.",
                        color = Orange, fontSize = 13.sp)
                }
            }
            items(lines, key = { it.product.id }) {
                VCard {
                    Row {
                        Text(it.product.name, Modifier.weight(1f))
                        Text("${fmtQty(it.qty)} ${it.product.uom}", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    PendingConflictDialog(vm)
}

@Composable
fun MyRequestsScreen(vm: AppViewModel, asTab: Boolean = false) {
    var list by remember { mutableStateOf<List<Picking>?>(null) }
    LaunchedEffect(Unit) { vm.work("Loading") { list = vm.io { myRequests(cfg.myOutletId, 30) } } }
    Column(Modifier.fillMaxSize().background(Page)) {
        BlueTopBar("My requests", vm.cfg.outletName(vm.myOutlet), onBack = if (asTab) null else ({ vm.back() })) {
            IconButton(onClick = { vm.work("Loading") { list = vm.io { myRequests(cfg.myOutletId, 30) } } }) {
                Icon(Icons.Default.Sync, null, tint = Color.White)
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (list?.isEmpty() == true) item { Empty("No requests in the last 30 days.") }
            items(list ?: emptyList(), key = { it.id }) { p ->
                PickingCard(vm, p) { if (p.state == "draft") vm.openExisting(p.id) else vm.go(Screen.RequestDetail(p.id)) }
            }
        }
        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) { PillButton("New Request") { vm.openRequestPage() } }
    }
}

@Composable
fun RequestDetailScreen(vm: AppViewModel, id: Int) {
    var chain by remember { mutableStateOf<Chain?>(null) }
    var short by remember { mutableStateOf<ShortRequest?>(null) }
    LaunchedEffect(id) {
        vm.work("Loading") {
            val p = vm.io { request(id) } ?: throw AppError("Not found")
            val ch = vm.io { chainOf(p) }; chain = ch
            val d = Dates.localDate(ch.root.scheduledUtc) ?: java.time.LocalDate.now()
            short = vm.io { shortage(listOfNotNull(ch.root.outletId), d, d) }.firstOrNull { it.requestRef == ch.root.name }
        }
    }
    val ch = chain
    PageScaffold(ch?.root?.name ?: "Request", ch?.root?.let { "${it.outletName}  ·  required ${Dates.fmt(it.scheduledUtc, false)}" },
        onBack = { vm.back() }, actions = {
            PrintButton(vm, "") {
                val d = ch?.root?.let { Dates.localDate(it.scheduledUtc) } ?: java.time.LocalDate.now()
                short?.let { Reports.shortage(vm.cfg.company, listOf(it), d, d, false) }
            }
        }) {
        if (ch == null) return@PageScaffold
        LazyColumn {
            item {
                VCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { StatusChip(ch.pickings.last().shopStatus()) }
                    short?.trips?.forEach { Text(it, color = Muted, fontSize = 12.sp) }
                    if (ch.root.state == "draft") TextButton(onClick = { vm.openExisting(ch.root.id) }) { Text("Edit request") }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("Product", Modifier.weight(1f), color = Muted, fontSize = 12.sp)
                    listOf("Req", "Deliv", "Recv", "Short").forEach { Text(it, Modifier.width(52.dp), color = Muted, fontSize = 12.sp) }
                }
            }
            items(short?.lines ?: emptyList(), key = { it.product.id }) { l ->
                VCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(l.product.name, Modifier.weight(1f), fontSize = 14.sp)
                        listOf(l.requested, l.delivered, l.received, l.short).forEachIndexed { i, v ->
                            Text(fmtQty(v), Modifier.width(52.dp), fontWeight = FontWeight.SemiBold,
                                color = if (i == 3 && v > 0) Red else if (i == 1 && l.toDeliver > 0) Orange else Ink)
                        }
                    }
                }
            }
        }
    }
}

// ============================================================== FAVOURITES
@Composable
fun FavouritesScreen(vm: AppViewModel, asTab: Boolean = false) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var editQty by remember { mutableStateOf<Favourite?>(null) }
    var fast by remember { mutableStateOf<List<Triple<Product, Int, Double>>?>(null) }
    var addPicker by remember { mutableStateOf(false) }
    val favs = vm.favourites()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(SettingsStore.favouritesToJson(favs).toString(2).toByteArray()) }
            vm.message = "Exported ${favs.size} favourites." }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            try {
                val text = ctx.contentResolver.openInputStream(it)?.use { i -> i.readBytes().toString(Charsets.UTF_8) } ?: ""
                val imported = SettingsStore.favouritesFromJson(text)
                val merged = favs + imported.filter { f -> favs.none { it.productId == f.productId } }
                vm.setFavourites(merged); vm.message = "Imported ${imported.size} favourites."
            } catch (e: Exception) { vm.message = "Not a favourites file: ${e.message}" }
        }
    }
    fun move(from: Int, to: Int) {
        if (to !in favs.indices) return
        val l = favs.toMutableList(); val x = l.removeAt(from); l.add(to, x); vm.setFavourites(l)
    }
    Column(Modifier.fillMaxSize().background(Page)) {
        BlueTopBar("★ Favourites", vm.cfg.outletName(vm.myOutlet), onBack = if (asTab) null else ({ vm.back() })) {
            var m by remember { mutableStateOf(false) }
            IconButton(onClick = { m = true }) { Icon(Icons.Default.MoreVert, null, tint = Color.White) }
            DropdownMenu(m, { m = false }) {
                DropdownMenuItem(text = { Text("Add product") }, onClick = { m = false; addPicker = true })
                DropdownMenuItem(text = { Text("Export (copy to another phone / PC)") }, onClick = { m = false; export.launch("favourites_shop${vm.myOutlet}.json") })
                DropdownMenuItem(text = { Text("Import") }, onClick = { m = false; import.launch(arrayOf("application/json", "text/plain", "*/*")) })
            }
        }
        TabRow(selectedTabIndex = tab, containerColor = Color.White) {
            Tab(tab == 0, { tab = 0 }, text = { Text("My order") })
            Tab(tab == 1, { tab = 1 }, text = { Text("By category") })
            Tab(tab == 2, { tab = 2; if (fast == null) vm.work("Loading fast movers") { fast = vm.io { fastMoving(cfg.myOutletId) } } },
                text = { Text("Fast moving") })
        }
        LazyColumn(Modifier.weight(1f)) {
            when (tab) {
                0 -> {
                    if (favs.isEmpty()) item { Empty("No favourites yet.\nTick ★ Favourite in a product's quantity pop-up,\nor use Fast moving.") }
                    itemsIndexed(favs, key = { _, f -> f.productId }) { i, f ->
                        VCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${i + 1}.", color = Muted, modifier = Modifier.width(28.dp))
                                Column(Modifier.weight(1f).clickable { editQty = f }) {
                                    Text(f.name, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                    Text("${f.code.ifEmpty { "-" }}  ·  default qty ${fmtQty(f.defaultQty)}", color = Muted, fontSize = 12.sp)
                                }
                                IconButton(onClick = { move(i, 0) }, Modifier.size(34.dp)) { Icon(Icons.Default.VerticalAlignTop, "Top") }
                                IconButton(onClick = { move(i, i - 1) }, Modifier.size(34.dp)) { Icon(Icons.Default.KeyboardArrowUp, "Up") }
                                IconButton(onClick = { move(i, i + 1) }, Modifier.size(34.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Down") }
                                IconButton(onClick = { move(i, favs.size - 1) }, Modifier.size(34.dp)) { Icon(Icons.Default.VerticalAlignBottom, "Bottom") }
                            }
                        }
                    }
                }
                1 -> {
                    val byId = vm.catalog.associateBy { it.id }
                    favs.groupBy { f -> byId[f.productId]?.let { vm.svc?.departmentOf(it) } ?: "Not a shop product any more" }.toSortedMap().forEach { (dept, l) ->
                        item { SectionTitle("$dept (${l.size})") }
                        items(l, key = { "c${it.productId}" }) { f ->
                            VCard(onClick = { editQty = f }) {
                                Row { Text(f.name, Modifier.weight(1f)); Text(fmtQty(f.defaultQty), fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
                else -> {
                    item { Text("This shop's most requested products in the last 30 days (from Odoo).", color = Muted, fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                    items(fast ?: emptyList(), key = { "f${it.first.id}" }) { (p, times, qty) ->
                        val on = favs.any { it.productId == p.id }
                        VCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, fontWeight = FontWeight.SemiBold)
                                    Text("$times requests  ·  ${fmtQty(qty)} ${p.uom}", color = Muted, fontSize = 12.sp)
                                }
                                IconButton(onClick = { vm.toggleFav(p, !on) }) {
                                    Icon(if (on) Icons.Default.Star else Icons.Default.StarBorder, null, tint = if (on) Yellow else Muted)
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
            PillButton("Load ALL into request", Icons.Default.PlaylistAddCheck) { vm.openRequestPage { vm.loadFavourites() } }
        }
    }
    editQty?.let { f ->
        val p = vm.catalog.firstOrNull { it.id == f.productId } ?: Product(f.productId, f.name, f.name, f.code, "", 0, "", null, "", "none")
        QtyDialog(p, f.defaultQty, isFav = true, title = "Default qty", onFav = { if (!it) { vm.toggleFav(p, false) } },
            onDismiss = { editQty = null }) { q ->
            vm.setFavourites(vm.favourites().map { if (it.productId == f.productId) it.copy(defaultQty = q) else it }); editQty = null
        }
    }
    if (addPicker) ProductPicker(vm.catalog, { vm.svc?.categoryPath(it) ?: emptyList() }, { 0.0 },
        onPick = { vm.toggleFav(it, true); vm.message = "★ ${it.name} added" }, onDismiss = { addPicker = false })
}

// ================================================================= RECEIVE
@Composable
fun ReceiveScreen(vm: AppViewModel) {
    var list by remember { mutableStateOf<List<Picking>?>(null) }
    fun load() = vm.work("Loading deliveries") {
        list = vm.io { receipts(listOf(cfg.myOutletId), from = java.time.LocalDate.now().minusDays(7)) }
            .sortedWith(compareBy<Picking> { it.state == "done" }.thenByDescending { it.id })
    }
    LaunchedEffect(Unit) { load() }
    PageScaffold("Receive", vm.cfg.outletName(vm.myOutlet), onBack = { vm.back() }, actions = {
        IconButton(onClick = { load() }) { Icon(Icons.Default.Sync, null, tint = Color.White) }
    }) {
        LazyColumn {
            if (list?.isEmpty() == true) item { Empty("No deliveries in the last 7 days.") }
            items(list ?: emptyList(), key = { it.id }) { r ->
                VCard(onClick = { vm.go(Screen.ReceiveDetail(r.id)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, fontWeight = FontWeight.Bold)
                            Text("Issue ${r.ref}  ·  run ${r.run ?: "-"}  ·  ${Dates.fmt(r.scheduledUtc)}", color = Muted, fontSize = 12.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            StatusChip(r.receiptStatus()); Text("${r.lines.size} items", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReceiveDetailScreen(vm: AppViewModel, id: Int) {
    var rc by remember { mutableStateOf<Picking?>(null) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(id) { vm.work("Loading") { rc = vm.io { request(id) } } }
    val r = rc
    PageScaffold(r?.name ?: "Delivery", r?.let { "Issue ${it.ref}  ·  vehicle run ${it.run ?: "-"}" }, onBack = { vm.back() },
        actions = { PrintButton(vm, "") { r?.let { Reports.receiptNote(vm.cfg.company, it) } } },
        bottom = {
            if (r != null && r.state != "done") BottomActions {
                Text("Check the quantities. If something is missing, don't accept - call the store.", Modifier.weight(1f), fontSize = 12.sp, color = Muted)
                PillButton("Accept", Icons.Default.CheckCircle, Green) { confirm = true }
            }
        }) {
        if (r == null) return@PageScaffold
        LazyColumn {
            item { VCard { StatusChip(r.receiptStatus()); if (r.state == "done") Text("Received ${Dates.fmt(r.dateDoneUtc)}", color = Muted) } }
            items(r.lines, key = { it.productId }) { l ->
                VCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(l.product.name, fontWeight = FontWeight.SemiBold)
                            Text(l.product.code.ifEmpty { "-" }, color = Muted, fontSize = 12.sp)
                        }
                        Text("${fmtQty(l.requested)} ${l.product.uom}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                }
            }
        }
    }
    if (confirm && r != null) ConfirmDialog("Accept delivery", "Accept ${r.lines.size} items of ${r.name}? The stock moves into your shop.",
        "Accept", { confirm = false }) {
        vm.work("Accepting") { vm.io { acceptReceipt(r.id) }; rc = vm.io { request(r.id) }; vm.message = "${r.name} received." }
    }
}
