@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.haseeb.inventory.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haseeb.inventory.BuildConfig
import com.haseeb.inventory.data.Dates
import com.haseeb.inventory.data.Picking
import com.haseeb.inventory.data.shopStatus
import com.haseeb.inventory.ui.screens.*
import com.haseeb.inventory.ui.theme.*
import java.time.LocalDate

@Composable
fun AppRoot(vm: AppViewModel) {
    InventoryTheme(vm.cfg.fontScale) {
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(vm.message) { vm.message?.let { snack.showSnackbar(it, withDismissAction = true); vm.message = null } }
        Box(Modifier.fillMaxSize().background(Page)) {
            if (!vm.loggedIn) LoginScreen(vm)
            else {
                BackHandler(enabled = vm.stack.isNotEmpty()) { vm.back() }
                when (val top = vm.stack.lastOrNull()) {
                    null -> MainTabs(vm)
                    Screen.RequestEditor -> RequestEditorScreen(vm)
                    Screen.Review -> ReviewScreen(vm)
                    Screen.MyRequests -> MyRequestsScreen(vm)
                    is Screen.RequestDetail -> RequestDetailScreen(vm, top.id)
                    Screen.Favourites -> FavouritesScreen(vm)
                    Screen.Receive -> ReceiveScreen(vm)
                    is Screen.ReceiveDetail -> ReceiveDetailScreen(vm, top.id)
                    Screen.IssueList -> IssueListScreen(vm)
                    is Screen.IssueDetail -> IssueDetailScreen(vm, top.pickingId, top.outletId)
                    Screen.Production -> ProductionScreen(vm)
                    is Screen.Reports -> ReportsScreen(vm, top.kind)
                    Screen.Settings -> SettingsScreen(vm)
                    Screen.PrinterSettings -> PrinterSettingsScreen(vm)
                    Screen.About -> AboutScreen(vm)
                    is Screen.Preview -> PageScaffold(top.report.title, onBack = { vm.back() }, actions = {
                        PrintButton(vm, "") { top.report }
                    }) { ReportView(top.report) }
                }
            }
            vm.busy?.let { label ->
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .25f)), contentAlignment = Alignment.Center) {
                    Row(Modifier.background(Color.White, RoundedCornerShape(14.dp)).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(26.dp)); Spacer(Modifier.width(14.dp)); Text("$label…")
                    }
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 70.dp))
        }
    }
}

// ------------------------------------------------------------------ login
@Composable
fun LoginScreen(vm: AppViewModel) {
    var url by remember { mutableStateOf(vm.cfg.url.ifEmpty { "https://" }) }
    var db by remember { mutableStateOf(vm.cfg.db) }
    var user by remember { mutableStateOf(vm.cfg.login) }
    var key by remember { mutableStateOf("") }
    var stay by remember { mutableStateOf(vm.cfg.staySignedIn) }
    Column(Modifier.fillMaxSize().background(Page).verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().background(Blue).statusBarsPadding().padding(28.dp)) {
            Icon(Icons.Default.Inventory2, null, tint = Color.White, modifier = Modifier.size(44.dp))
            Text("Inventory", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Stock requests · Odoo 18", color = Color.White.copy(alpha = .8f))
        }
        VCard(Modifier.padding(top = 12.dp)) {
            Text("Sign in with your own Odoo user", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(url, { url = it }, label = { Text("Odoo URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(db, { db = it }, label = { Text("Database") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(user, { user = it }, label = { Text("User (email / login)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(key, { key = it }, label = { Text("API key (or password)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(stay, { stay = it }); Text("Stay signed in on this phone")
            }
            Text("Tip: create an API key in Odoo (Preferences → Account Security) and use it instead of the password. " +
                "It is kept encrypted with the phone's Keystore.", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            PillButton("Sign in", Icons.Default.Login, Blue, Modifier.fillMaxWidth()) {
                if (key.isBlank()) { vm.message = "Enter the API key or password." } else { vm.login(url, db, user, key, stay) }
            }
        }
        Text("Version ${BuildConfig.VERSION_NAME}  ·  Developed by: HASEEB KAKKODI", color = Muted, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp))
    }
}

// ------------------------------------------------------------- main tabs
private data class TabDef(val label: String, val icon: ImageVector)

@Composable
fun MainTabs(vm: AppViewModel) {
    val store = vm.cfg.isStore
    val tabs = if (store) listOf(TabDef("Home", Icons.Default.Home), TabDef("Issue", Icons.Default.LocalShipping),
        TabDef("Production", Icons.Default.Factory), TabDef("Menu", Icons.Default.Menu))
    else listOf(TabDef("Home", Icons.Default.Home), TabDef("Requests", Icons.AutoMirrored.Filled.ReceiptLong),
        TabDef("Items", Icons.Default.Star), TabDef("Menu", Icons.Default.Menu))
    val setupMissing = vm.cfg.pickingTypeId == 0 || vm.cfg.transitLocationId == 0 || (!store && vm.cfg.myOutletId == 0)
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (vm.tab.coerceIn(0, 3)) {
                0 -> HomeScreen(vm, setupMissing)
                1 -> if (store) IssueListScreen(vm, asTab = true) else MyRequestsScreen(vm, asTab = true)
                2 -> if (store) ProductionScreen(vm, asTab = true) else FavouritesScreen(vm, asTab = true)
                else -> MenuScreen(vm)
            }
        }
        NavigationBar(containerColor = Color.White, tonalElevation = 4.dp) {
            tabs.forEachIndexed { i, t ->
                NavigationBarItem(selected = vm.tab == i, onClick = { vm.tab = i }, icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = Blue, selectedTextColor = Blue, indicatorColor = BlueLight))
            }
        }
    }
}

@Composable
fun HomeScreen(vm: AppViewModel, setupMissing: Boolean) {
    val store = vm.cfg.isStore
    var recent by remember { mutableStateOf(listOf<Picking>()) }
    var pending by remember { mutableStateOf<Picking?>(null) }
    var toReceive by remember { mutableIntStateOf(0) }
    var counts by remember { mutableStateOf(IntArray(4)) }    // store: NEW, To Do, balances, LATE
    var loaded by remember { mutableStateOf(false) }
    fun load() {
        if (setupMissing) return
        vm.work("Loading") {
            if (store) {
                val list = vm.io { issueList(LocalDate.now().minusDays(1), LocalDate.now().plusDays(2)) }
                counts = intArrayOf(list.count { it.isNew }, list.count { it.isOpen && it.backorderId == null },
                    list.count { it.isOpen && it.backorderId != null }, list.count { Dates.isLate(cfg, it.sentAtUtc, it.scheduledUtc) && !it.noRequest })
                recent = list.take(15)
                toReceive = vm.io { receipts(states = listOf("confirmed", "waiting", "assigned")).size }
            } else {
                pending = vm.io { pendingRequest(cfg.myOutletId) }
                toReceive = vm.io { receipts(listOf(cfg.myOutletId), listOf("confirmed", "waiting", "assigned")).size }
                recent = vm.io { myRequests(cfg.myOutletId, 10) }.take(10)
            }
            loaded = true
        }
    }
    LaunchedEffect(store, setupMissing) { load() }
    Column(Modifier.fillMaxSize().background(Page)) {
        BlueTopBar("Inventory", if (store) "Central store · ${vm.cfg.login}" else vm.cfg.outletName(vm.cfg.myOutletId)) {
            IconButton(onClick = { load(); vm.refreshCatalog() }) { Icon(Icons.Default.Sync, "Refresh", tint = Color.White) }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (setupMissing) item {
                VCard(onClick = { vm.go(Screen.Settings) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Settings, null, tint = Orange); Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Finish the setup", fontWeight = FontWeight.Bold)
                            Text("Open Settings: choose Store / Outlet, operation type, locations and shops.", color = Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (store) {
                        SummaryTile("NEW requests", "${counts[0]}", Blue, Modifier.weight(1f)) { vm.tab = 1 }
                        SummaryTile("To Do", "${counts[1]}", Green, Modifier.weight(1f)) { vm.tab = 1 }
                        SummaryTile("Balances", "${counts[2]}", Orange, Modifier.weight(1f)) { vm.tab = 1 }
                    } else {
                        SummaryTile("Pending request", pending?.let { if (it.isSent) "Sent" else "Draft" } ?: "None",
                            if (pending?.isSent == true) Blue else Muted, Modifier.weight(1f)) { vm.openRequestPage() }
                        SummaryTile("To receive", "$toReceive", if (toReceive > 0) Red else Green, Modifier.weight(1f)) { vm.go(Screen.Receive) }
                    }
                }
            }
            if (store) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SummaryTile("LATE", "${counts[3]}", Orange, Modifier.weight(1f)) { vm.tab = 1 }
                    SummaryTile("On vehicles (not accepted)", "$toReceive", Red, Modifier.weight(2f)) { vm.go(Screen.Reports("shortage")) }
                }
            }
            item {
                VCard(Modifier.padding(top = 4.dp)) {
                    Text("Quick links", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        if (store) {
                            QuickTile(Icons.Default.LocalShipping, "Issue") { vm.tab = 1 }
                            QuickTile(Icons.Default.Factory, "Production", Green) { vm.tab = 2 }
                            QuickTile(Icons.Default.DirectionsCar, "Dispatch note", Orange) { vm.go(Screen.Reports("dispatch")) }
                            QuickTile(Icons.Default.WarningAmber, "Shortage", Red) { vm.go(Screen.Reports("shortage")) }
                        } else {
                            QuickTile(Icons.Default.AddShoppingCart, "Request") { vm.openRequestPage() }
                            QuickTile(Icons.Default.Inventory, "Receive", Green) { vm.go(Screen.Receive) }
                            QuickTile(Icons.Default.Star, "Favourites", Yellow) { vm.tab = 2 }
                            QuickTile(Icons.Default.WarningAmber, "Shortage", Red) { vm.go(Screen.Reports("shortage")) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        QuickTile(Icons.Default.BarChart, "Reports", Blue) { vm.go(Screen.Reports(if (store) "shop" else "shop")) }
                        QuickTile(Icons.Default.Print, "Printer", Muted) { vm.go(Screen.PrinterSettings) }
                        QuickTile(Icons.Default.Settings, "Settings", Muted) { vm.go(Screen.Settings) }
                        if (store) QuickTile(Icons.Default.PlaylistAdd, "Issue w/o request", Red) { vm.go(Screen.IssueList) }
                        else QuickTile(Icons.Default.History, "My requests", Blue) { vm.tab = 1 }
                    }
                }
            }
            item { SectionTitle(if (store) "Requests today / tomorrow" else "Recent requests", "See all") { vm.tab = 1 } }
            if (loaded && recent.isEmpty()) item { Empty("Nothing yet.") }
            items(recent, key = { it.id }) { p -> PickingCard(vm, p) {
                if (store) vm.go(Screen.IssueDetail(p.id, p.outletId ?: 0)) else vm.go(Screen.RequestDetail(p.id))
            } }
            item { Spacer(Modifier.height(80.dp)) }
        }
        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
            if (store) PillButton("Issue requests", Icons.Default.LocalShipping) { vm.tab = 1 }
            else PillButton("New Request") { vm.openRequestPage() }
        }
    }
}

/** Transaction card (Vyapar-like): shop / ref on the left, chips and qty on the right. */
@Composable
fun PickingCard(vm: AppViewModel, p: Picking, onClick: () -> Unit) {
    val store = vm.cfg.isStore
    VCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (store) p.outletName else p.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text((if (store) p.name + "  ·  " else "") + "Required ${Dates.fmt(p.scheduledUtc, false)}", color = Muted, fontSize = 12.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${p.lines.size} items", fontWeight = FontWeight.SemiBold)
                Text(Dates.fmt(p.sentAtUtc ?: p.createUtc), color = Muted, fontSize = 11.sp)
            }
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (store) {
                when {
                    p.isNew -> StatusChip("NEW")
                    p.isOpen && p.backorderId != null -> StatusChip("balance - next trip")
                    p.isOpen -> StatusChip("To Do")
                    else -> StatusChip(p.shopStatus())
                }
                if (!p.noRequest && Dates.isLate(vm.cfg, p.sentAtUtc, p.scheduledUtc)) StatusChip("LATE")
                if (p.noRequest) Chip("no request", Muted, Page)
            } else StatusChip(p.shopStatus())
        }
    }
}

// -------------------------------------------------------------------- menu
@Composable
fun MenuScreen(vm: AppViewModel) {
    val store = vm.cfg.isStore
    var confirmOut by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Page)) {
        BlueTopBar("Menu", if (store) "Central store" else vm.cfg.outletName(vm.cfg.myOutletId))
        LazyColumn {
            item { SectionTitle("Work") }
            if (store) {
                item { MenuRow(Icons.Default.LocalShipping, "Issue to shops") { vm.tab = 1 } }
                item { MenuRow(Icons.Default.Factory, "Production sheet") { vm.tab = 2 } }
            } else {
                item { MenuRow(Icons.Default.AddShoppingCart, "Request") { vm.openRequestPage() } }
                item { MenuRow(Icons.Default.Inventory, "Receive deliveries") { vm.go(Screen.Receive) } }
                item { MenuRow(Icons.Default.Star, "Favourites") { vm.tab = 2 } }
            }
            item { SectionTitle("Reports") }
            item { MenuRow(Icons.Default.Store, "Shop-wise requests") { vm.go(Screen.Reports("shop")) } }
            item { MenuRow(Icons.Default.Summarize, "Total-wise requests") { vm.go(Screen.Reports("total")) } }
            if (store) {
                item { MenuRow(Icons.Default.GridOn, "Product × shop matrix") { vm.go(Screen.Reports("matrix")) } }
                item { MenuRow(Icons.Default.CompareArrows, "Issue: requested vs issued") { vm.go(Screen.Reports("issue_shop")) } }
                item { MenuRow(Icons.Default.DirectionsCar, "Driver dispatch note") { vm.go(Screen.Reports("dispatch")) } }
            }
            item { MenuRow(Icons.Default.WarningAmber, "Shortage report") { vm.go(Screen.Reports("shortage")) } }
            item { SectionTitle("Setup") }
            item { MenuRow(Icons.Default.Settings, "Settings") { vm.go(Screen.Settings) } }
            item { MenuRow(Icons.Default.Print, "Printer settings") { vm.go(Screen.PrinterSettings) } }
            item { MenuRow(Icons.Default.Info, "About") { vm.go(Screen.About) } }
            item { MenuRow(Icons.AutoMirrored.Filled.Logout, "Sign out", Red) { confirmOut = true } }
            item { Spacer(Modifier.height(30.dp)) }
        }
    }
    if (confirmOut) ConfirmDialog("Sign out", "The saved API key is removed from this phone.", "Sign out", { confirmOut = false }) { vm.signOut() }
}

@Composable
fun MenuRow(icon: ImageVector, text: String, tint: Color = Blue, onClick: () -> Unit) {
    VCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint); Spacer(Modifier.width(14.dp))
            Text(text, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Icon(Icons.Default.ChevronRight, null, tint = Muted)
        }
    }
}

@Composable
fun AboutScreen(vm: AppViewModel) {
    PageScaffold("About", onBack = { vm.back() }) {
        VCard {
            Icon(Icons.Default.Inventory2, null, tint = Blue, modifier = Modifier.size(48.dp))
            Text("Inventory", fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Text("Stock request app for Odoo 18 Community (Android)")
            Spacer(Modifier.height(8.dp))
            Text("Version ${BuildConfig.VERSION_NAME}")
            Text("Build date ${BuildConfig.BUILD_DATE}")
            Spacer(Modifier.height(8.dp))
            Text("Developed by: HASEEB KAKKODI", fontWeight = FontWeight.Bold)
        }
    }
}
