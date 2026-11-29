@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.haseeb.inventory.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haseeb.inventory.data.*
import com.haseeb.inventory.print.Report
import com.haseeb.inventory.print.Reports
import com.haseeb.inventory.ui.*
import com.haseeb.inventory.ui.theme.*
import java.time.LocalDate

@Composable
fun RunSelector(vm: AppViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Vehicle run", fontWeight = FontWeight.SemiBold)
        (1..3).forEach { r ->
            FilterChip(selected = vm.issueRun == r, onClick = { vm.issueRun = r }, label = { Text("$r") })
        }
    }
}

// =================================================================== ISSUE
@Composable
fun IssueListScreen(vm: AppViewModel, asTab: Boolean = false) {
    var from by remember { mutableStateOf(LocalDate.now()) }
    var to by remember { mutableStateOf(LocalDate.now().plusDays(1)) }
    var list by remember { mutableStateOf<List<Picking>?>(null) }
    var chooseShop by remember { mutableStateOf(false) }
    fun load() = vm.work("Loading requests") { list = vm.io { issueList(from, to) } }
    LaunchedEffect(Unit) { load() }
    val news = list?.filter { it.isNew } ?: emptyList()
    Column(Modifier.fillMaxSize().background(Page)) {
        BlueTopBar("Issue to shops", "Required ${Dates.fmtDate(from)} – ${Dates.fmtDate(to)}", onBack = if (asTab) null else ({ vm.back() })) {
            IconButton(onClick = { load() }) { Icon(Icons.Default.Sync, null, tint = Color.White) }
        }
        VCard {
            RunSelector(vm)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                DateField("From", from, Modifier.weight(1f)) { from = it }
                DateField("To", to, Modifier.weight(1f)) { to = it }
            }
            Button(onClick = { load() }, Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("Load requests") }
        }
        if (news.isNotEmpty()) VCard {
            Text("${news.size} NEW request(s) - shops can still change them.", color = Blue, fontWeight = FontWeight.SemiBold)
            Button(onClick = { vm.work("Marking To Do") { vm.io { markTodo(news.map { it.id }) }; list = vm.io { issueList(from, to) } } },
                colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("Mark all NEW as To Do") }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (list?.isEmpty() == true) item { Empty("No requests for these dates.") }
            items(list ?: emptyList(), key = { it.id }) { p ->
                PickingCard(vm, p) { vm.go(Screen.IssueDetail(p.id, p.outletId ?: 0)) }
            }
            item { Spacer(Modifier.height(70.dp)) }
        }
        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
            PillButton("Issue without request", Icons.Default.PlaylistAdd) { chooseShop = true }
        }
    }
    if (chooseShop) AlertDialog(onDismissRequest = { chooseShop = false }, title = { Text("Which shop?") },
        text = {
            LazyColumn {
                items(vm.cfg.outlets) { o ->
                    Text(o.name, Modifier.fillMaxWidth().clickable { chooseShop = false; vm.go(Screen.IssueDetail(null, o.locationId)) }.padding(12.dp))
                }
            }
        }, confirmButton = { TextButton(onClick = { chooseShop = false }) { Text("Cancel") } })
}

private class IssueLine(val product: Product, val toDeliver: Double, val extra: Boolean)

@Composable
fun IssueDetailScreen(vm: AppViewModel, pickingId: Int?, outletId: Int) {
    var pk by remember { mutableStateOf<Picking?>(null) }
    var trip by remember { mutableIntStateOf(1) }
    var rootRef by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf<IssueLine>() }
    val issued: SnapshotStateMap<Int, String> = remember { mutableStateMapOf() }
    var setMode by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf("1") }
    var picker by remember { mutableStateOf(false) }
    var askQty by remember { mutableStateOf<Product?>(null) }
    var askExtra by remember { mutableStateOf<Product?>(null) }
    var shortAsk by remember { mutableStateOf(false) }
    var confirmFull by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<Report?>(null) }
    var confirmClose by remember { mutableStateOf(false) }

    fun reload() {
        if (pickingId == null) { rootRef = "(no request)"; return }
        vm.work("Loading") {
            if (vm.catalog.isEmpty()) vm.refreshCatalog()
            val p = vm.io { request(pickingId) } ?: throw AppError("Request not found.")
            val ch = vm.io { chainOf(p) }
            pk = p; trip = ch.tripOf(p.id); rootRef = ch.root.name
            lines.clear(); issued.clear()
            p.lines.filter { it.openDemand > 0 }.forEach { lines.add(IssueLine(it.product, it.openDemand, false)) }
        }
    }
    LaunchedEffect(pickingId) { reload() }

    fun qtyOf(id: Int) = parseQty(issued[id] ?: "") ?: 0.0
    fun addQty(p: Product, q: Double, set: Boolean) {
        if (lines.none { it.product.id == p.id }) lines.add(IssueLine(p, 0.0, true))
        val v = if (set) q else qtyOf(p.id) + q
        issued[p.id] = if (v <= 0) "" else fmtQty(v)
    }
    fun onScan(code: String) {
        val t = code.trim()
        val p = vm.catalog.firstOrNull { it.barcode == t } ?: vm.catalog.firstOrNull { it.code.equals(t, true) }
            ?: vm.catalog.filter { it.name.contains(t, true) }.singleOrNull()
        if (p == null) { vm.message = "No single shop product for '$t' - use Find / add product."; return }
        when {
            lines.none { it.product.id == p.id } -> askExtra = p
            setMode -> askQty = p
            else -> addQty(p, parseQty(step) ?: 1.0, false)
        }
    }
    val readOnly = pk?.let { !(it.isOpen || it.isNew) } ?: false
    val outletName = vm.cfg.outletName(pk?.outletId ?: outletId)

    fun validate(keepBalance: Boolean) = vm.work("Validating issue") {
        val run = vm.issueRun
        val extras = lines.filter { it.extra }.mapNotNull { l -> qtyOf(l.product.id).takeIf { it > 0 }?.let { StockService.ReqLine(l.product, it) } }
        val issuedId: Int
        if (pickingId == null) {
            if (extras.isEmpty()) throw AppError("Add products and quantities first.")
            val (rid, _) = vm.io { issueWithoutRequest(outletId, extras, run) }
            issuedId = rid?.let { vm.io { request(it) } }?.ref?.let { ref ->
                vm.io { pickings(dom(arrayOf("name", "=", ref))) }.firstOrNull()?.id } ?: throw AppError("Issued, but the delivery could not be read back.")
        } else {
            val map = lines.filter { !it.extra }.associate { it.product.id to qtyOf(it.product.id) }
            val (_, bo) = vm.io { issue(pickingId, map, extras, keepBalance, run) }
            issuedId = pickingId
            if (bo != null) vm.message = "Balance kept for the next trip."
        }
        val ip = vm.io { request(issuedId) }!!
        val ch = vm.io { chainOf(ip) }
        done = Reports.deliverySlip(cfg.company, ip, ch.root.name, ch.tripOf(ip.id), run)
        pk = ip
    }

    PageScaffold(outletName, "${pk?.name ?: "Issue without request"}  ·  ${rootRef.ifEmpty { "" }}  ·  trip $trip",
        onBack = { vm.back() },
        actions = {
            if (pk?.backorderId != null && pk?.isOpen == true)
                TextButton(onClick = { confirmClose = true }) { Text("Close balance", color = Color.White) }
        },
        bottom = {
            if (!readOnly) BottomActions {
                OutlinedButton(onClick = { lines.filter { !it.extra }.forEach { issued[it.product.id] = fmtQty(it.toDeliver) } }, Modifier.weight(1f)) {
                    Text("Issued = To deliver (all)", fontSize = 12.sp)
                }
                PillButton("Validate", Icons.Default.CheckCircle, Green, Modifier.weight(1f)) {
                    val short = lines.any { !it.extra && qtyOf(it.product.id) < it.toDeliver }
                    if (lines.sumOf { qtyOf(it.product.id) } <= 0) { vm.message = "Nothing to issue: all quantities are 0." }
                    else if (short && pickingId != null) { shortAsk = true } else { confirmFull = true }
                }
            }
        }) {
        LazyColumn {
            item {
                VCard {
                    RunSelector(vm)
                    pk?.let { p ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                            if (p.isNew) StatusChip("NEW") else if (p.isOpen) StatusChip("To Do") else StatusChip(p.shopStatus())
                            if (!p.noRequest && Dates.isLate(vm.cfg, p.sentAtUtc, p.scheduledUtc)) StatusChip("LATE")
                            if (p.backorderId != null) StatusChip("balance - trip $trip")
                        }
                        Text("Required ${Dates.fmt(p.scheduledUtc, false)}" + (if (p.note.isNotBlank()) "  ·  ${p.note.replace(Regex("<[^>]*>"), "")}" else ""),
                            color = Muted, fontSize = 12.sp)
                        if (p.isNew) TextButton(onClick = { vm.work("Marking To Do") { vm.io { markTodo(listOf(p.id)) }; pk = vm.io { request(p.id) } } }) {
                            Text("Mark as To Do (shop can't edit any more)")
                        }
                    }
                }
            }
            if (!readOnly) item {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    ScanField { onScan(it) }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        FilterChip(!setMode, { setMode = false }, label = { Text("Each scan adds") })
                        Spacer(Modifier.width(4.dp))
                        OutlinedTextField(step, { step = it }, singleLine = true, modifier = Modifier.width(70.dp), label = { Text("Qty") })
                        Spacer(Modifier.width(4.dp))
                        FilterChip(setMode, { setMode = true }, label = { Text("Scan asks qty") })
                        Spacer(Modifier.width(4.dp))
                        AssistChip(onClick = { picker = true }, label = { Text("Find / add product") }, leadingIcon = { Icon(Icons.Default.Search, null) })
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("Product", Modifier.weight(1f), color = Muted, fontSize = 12.sp)
                    Text("To deliver", Modifier.width(70.dp), color = Muted, fontSize = 12.sp)
                    Text("Issued", Modifier.width(92.dp), color = Muted, fontSize = 12.sp)
                }
            }
            if (lines.isEmpty() && !readOnly) item { Empty(if (pickingId == null) "Scan or find products to issue." else "Nothing left to deliver on this request.") }
            items(lines, key = { it.product.id }) { l ->
                val q = qtyOf(l.product.id)
                val bg = when { issued[l.product.id].isNullOrBlank() -> Color.White; l.extra || q > l.toDeliver -> OrangeLight
                    q == l.toDeliver -> GreenLight; else -> YellowLight }
                VCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(l.product.name + if (l.extra) "  (extra)" else "", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("${l.product.code.ifEmpty { "-" }}  ·  ${l.product.uom}", color = Muted, fontSize = 12.sp)
                        }
                        Text(if (l.extra) "-" else fmtQty(l.toDeliver), Modifier.width(70.dp), fontWeight = FontWeight.Bold)
                        if (readOnly) Text("") else QtyCell(issued[l.product.id] ?: "", bg) { issued[l.product.id] = it }
                    }
                }
            }
            pk?.takeIf { readOnly }?.let { p ->
                item { SectionTitle("Issued on this trip") }
                items(p.lines, key = { "d${it.productId}" }) { l ->
                    VCard { Row { Text(l.product.name, Modifier.weight(1f)); Text("${fmtQty(l.issued)} / ${fmtQty(l.requested)}", fontWeight = FontWeight.Bold) } }
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }

    if (picker) ProductPicker(vm.catalog, { vm.svc?.categoryPath(it) ?: emptyList() }, { qtyOf(it.id) },
        onPick = { p -> picker = false; if (lines.none { it.product.id == p.id }) askExtra = p else askQty = p }, onDismiss = { picker = false })
    askExtra?.let { p ->
        ConfirmDialog("Not requested", "${p.name} is not on this request. Add it as an extra?", "Add extra", { askExtra = null }) { askQty = p }
    }
    askQty?.let { p ->
        QtyDialog(p, qtyOf(p.id), isFav = null, title = "Issued", onDismiss = { askQty = null }) { q -> addQty(p, q, true); askQty = null }
    }
    if (shortAsk) AlertDialog(onDismissRequest = { shortAsk = false }, title = { Text("Some items are short") },
        text = { Text("What should happen to the quantity not loaded now?") },
        confirmButton = { Button(onClick = { shortAsk = false; validate(true) }) { Text("Keep balance for next trip") } },
        dismissButton = { TextButton(onClick = { shortAsk = false; validate(false) }) { Text("Close request short", color = Red) } })
    if (confirmFull) ConfirmDialog("Validate issue", "Validate this trip for $outletName on vehicle run ${vm.issueRun}?", "Validate",
        { confirmFull = false }) { validate(false) }
    if (confirmClose) ConfirmDialog("Close balance", "Cancel the open balance of ${pk?.name}? It will show as SHORT.", "Close balance",
        { confirmClose = false }) { vm.work("Closing") { vm.io { closeBalance(pickingId!!) }; vm.message = "Balance closed."; vm.back() } }
    done?.let { rep ->
        AlertDialog(onDismissRequest = { done = null; vm.back() }, title = { Text("Issued ✓") },
            text = { Text("Print the delivery slip for the driver (${rep.meta.firstOrNull()?.second ?: ""}).") },
            confirmButton = { PrintButton(vm, "Print slip") { rep } },
            dismissButton = { TextButton(onClick = { done = null; vm.back() }) { Text("Done") } })
    }
}

// ============================================================== PRODUCTION
@Composable
fun ProductionScreen(vm: AppViewModel, asTab: Boolean = false) {
    var from by remember { mutableStateOf(LocalDate.now().plusDays(1)) }
    var to by remember { mutableStateOf(LocalDate.now().plusDays(1)) }
    var openReqs by remember { mutableStateOf<List<Picking>?>(null) }
    var news by remember { mutableStateOf(listOf<Picking>()) }
    val chosen = remember { mutableStateMapOf<String, Boolean>() }
    fun load() = vm.work("Loading") {
        val (o, n) = vm.io { productionData(from, to) }; openReqs = o; news = n
        o.flatMap { it.lines }.map { it.department }.distinct().forEach { if (chosen[it] == null) chosen[it] = true }
    }
    val depts = openReqs?.flatMap { p -> p.lines.filter { it.openDemand > 0 } }?.groupBy { it.department }?.toSortedMap() ?: sortedMapOf()
    fun rep(a4: Boolean) = openReqs?.let { Reports.production(vm.cfg.company, it, from, to, chosen.filterValues { v -> v }.keys, a4) }
    Column(Modifier.fillMaxSize().background(Page)) {
        BlueTopBar("Production sheet", "By required date and department", onBack = if (asTab) null else ({ vm.back() }))
        VCard {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DateField("From", from, Modifier.weight(1f)) { from = it }
                DateField("To", to, Modifier.weight(1f)) { to = it }
            }
            Button(onClick = { load() }, Modifier.fillMaxWidth()) { Text("Load") }
        }
        if (news.isNotEmpty()) VCard {
            Text("⚠ ${news.size} request(s) still waiting Mark as To Do - not counted below.", color = Orange, fontWeight = FontWeight.SemiBold)
            Button(onClick = { vm.work("Marking To Do") {
                vm.io { markTodo(news.map { it.id }) }
                val (o, n) = vm.io { productionData(from, to) }; openReqs = o; news = n
            } }) { Text("Mark all as To Do") }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (openReqs?.isEmpty() == true) item { Empty("No To Do requests for these dates.") }
            depts.forEach { (d, ls) ->
                item(key = d) {
                    VCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(chosen[d] ?: true, { chosen[d] = it })
                            Text(d, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            Text("${ls.map { it.productId }.distinct().size} products", color = Muted, fontSize = 12.sp)
                        }
                        ls.groupBy { it.productId }.values.sortedBy { it.first().product.name }.forEach { g ->
                            Row(Modifier.padding(start = 12.dp, top = 2.dp)) {
                                Text(g.first().product.name, Modifier.weight(1f), fontSize = 13.sp)
                                Text("${fmtQty(g.sumOf { it.openDemand })} ${g.first().product.uom}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
        BottomActions {
            PrintButton(vm, "A4 sheet") { rep(true) }
            PrintButton(vm, "80mm slips") { rep(false) }
        }
    }
}
