package com.haseeb.inventory.ui

import android.app.Activity
import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.haseeb.inventory.data.AppConfig
import com.haseeb.inventory.data.AppError
import com.haseeb.inventory.data.Dates
import com.haseeb.inventory.data.Favourite
import com.haseeb.inventory.data.OdooClient
import com.haseeb.inventory.data.PendingRequestExists
import com.haseeb.inventory.data.Picking
import com.haseeb.inventory.data.Product
import com.haseeb.inventory.data.SettingsStore
import com.haseeb.inventory.data.StockService
import com.haseeb.inventory.data.shopStatus
import com.haseeb.inventory.print.PrintTarget
import com.haseeb.inventory.print.Printer
import com.haseeb.inventory.print.Report
import com.haseeb.inventory.print.Reports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Screens on top of the bottom-bar tabs (simple back stack). */
sealed class Screen {
    data object RequestEditor : Screen()
    data object Review : Screen()
    data object MyRequests : Screen()
    data class RequestDetail(val id: Int) : Screen()
    data object Favourites : Screen()
    data object Receive : Screen()
    data class ReceiveDetail(val id: Int) : Screen()
    data object IssueList : Screen()
    data class IssueDetail(val pickingId: Int?, val outletId: Int) : Screen()
    data object Production : Screen()
    data class Reports(val kind: String = "shortage") : Screen()
    data object Settings : Screen()
    data object PrinterSettings : Screen()
    data object About : Screen()
    data class Preview(val report: Report) : Screen()
}

class ReqItem(val product: Product, qty: Double) { var qty by mutableStateOf(qty) }

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val store = SettingsStore(app)
    var cfg by mutableStateOf(store.load())
        private set
    var svc: StockService? by mutableStateOf(null)
        private set
    var loggedIn by mutableStateOf(false)
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var stack by mutableStateOf(listOf<Screen>())
        private set
    var tab by mutableStateOf(0)
    var catalog by mutableStateOf(listOf<Product>())
        private set
    var issueRun by mutableStateOf(1)

    // ---------------------------------------------------------- navigation
    fun go(s: Screen) { stack = stack + s }
    fun back(): Boolean { if (stack.isEmpty()) return false; stack = stack.dropLast(1); return true }
    fun replaceTop(s: Screen) { stack = stack.dropLast(1) + s }

    fun saveConfig(c: AppConfig) {
        cfg = c; store.save(c); svc?.cfg = c
    }

    /** Settings screen: new service so cached lookups (Shop Product field) are re-read, then reload products. */
    fun applySettings(c: AppConfig) {
        saveConfig(c)
        svc = svc?.let { StockService(it.c, c) }
        refreshCatalog()
        message = "Settings saved."
    }

    /** Runs Odoo work off the main thread with a busy indicator; errors become a message. */
    fun work(label: String, block: suspend StockService.() -> Unit) {
        val s = svc
        if (s == null) {
            message = "Not signed in."
            return
        }
        viewModelScope.launch {
            busy = label
            try {
                block(s)
            } catch (e: PendingRequestExists) {
                message = e.message
            } catch (e: AppError) {
                message = e.message
            } catch (e: Exception) {
                message = "${e.javaClass.simpleName}: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    // --------------------------------------------------------------- login
    fun tryAutoLogin() {
        if (loggedIn || !cfg.staySignedIn) return
        val secret = store.loadSecret() ?: return
        if (cfg.url.isBlank() || cfg.login.isBlank()) return
        login(cfg.url, cfg.db, cfg.login, secret, true)
    }

    fun login(url: String, db: String, login: String, secret: String, stay: Boolean) {
        viewModelScope.launch {
            busy = "Signing in"
            try {
                val client = OdooClient(url, db.trim(), login.trim(), secret)
                withContext(Dispatchers.IO) { client.authenticate() }
                val c = cfg.copy(url = client.url, db = db.trim(), login = login.trim(), staySignedIn = stay)
                saveConfig(c)
                if (stay) store.saveSecret(secret) else store.clearSecret()
                svc = StockService(client, c)
                loggedIn = true
                refreshCatalog()
            } catch (e: Exception) { message = e.message ?: "Login failed" } finally { busy = null }
        }
    }

    fun signOut() {
        store.clearSecret(); svc = null; loggedIn = false; stack = emptyList(); tab = 0
        catalog = emptyList(); reqItems.clear(); editing = null
    }

    fun refreshCatalog() = work("Loading products") {
        if (cfg.pickingTypeId == 0) return@work   // settings first
        this@AppViewModel.catalog = io { loadCatalog(force = true) }
    }

    // ---------------------------------------------------- outlet: request
    val reqItems = mutableStateListOf<ReqItem>()
    var editing by mutableStateOf<Picking?>(null)
        private set
    var required by mutableStateOf(LocalDate.now().plusDays(1))
    var lateWarning by mutableStateOf(false)
        private set
    var note by mutableStateOf("")
    val readonly get() = editing?.let { it.state != "draft" } ?: false
    var pendingConflict by mutableStateOf<Picking?>(null)

    val myOutlet get() = cfg.myOutletId

    fun qtyOf(p: Product) = reqItems.firstOrNull { it.product.id == p.id }?.qty ?: 0.0

    fun setQty(p: Product, q: Double) {
        val i = reqItems.indexOfFirst { it.product.id == p.id }
        when {
            q <= 0 && i >= 0 -> reqItems.removeAt(i)
            q > 0 && i >= 0 -> reqItems[i].qty = q
            q > 0 -> reqItems.add(ReqItem(p, q))
        }
    }

    private fun newRequest() {
        editing = null; reqItems.clear(); note = ""
        val (d, after) = Dates.defaultRequired(cfg); required = d; lateWarning = after
    }

    private fun loadInto(p: Picking) {
        editing = p; reqItems.clear()
        p.lines.forEach { reqItems.add(ReqItem(it.product, it.requested)) }
        required = Dates.localDate(p.scheduledUtc) ?: LocalDate.now().plusDays(1)
        note = p.note.replace(Regex("<[^>]*>"), "").trim(); lateWarning = false
    }

    /** Request page opens the shop's pending (Draft / Sent) request if there is one. */
    fun openRequestPage(after: (() -> Unit)? = null) = work("Opening request") {
        if (myOutlet == 0) throw AppError("Choose this phone's shop in Menu > Settings.")
        if (this@AppViewModel.catalog.isEmpty()) this@AppViewModel.catalog = io { loadCatalog() }
        val pend = io { pendingRequest(myOutlet) }
        if (pend != null) loadInto(pend) else if (editing != null || reqItems.isEmpty()) newRequest()
        if (stack.lastOrNull() != Screen.RequestEditor) go(Screen.RequestEditor)
        after?.invoke()
    }

    fun openExisting(id: Int) = work("Opening") {
        val p = io { request(id) } ?: throw AppError("Request not found.")
        loadInto(p); go(Screen.RequestEditor)
    }

    fun repeatLast() = work("Loading last request") {
        val ch = io { lastRequest(myOutlet) } ?: throw AppError("No earlier request for this shop.")
        if (readonly) newRequest()
        io { chainRequested(ch) }.values.forEach { (p, q) -> setQty(p, q) }
        message = "Loaded ${ch.root.name}. Change the numbers, lines at 0 are skipped."
    }

    fun loadFavourites() {
        if (readonly) newRequest()
        val byId = catalog.associateBy { it.id }
        var n = 0
        favourites().forEach { f ->
            val p = byId[f.productId] ?: return@forEach
            if (reqItems.none { it.product.id == p.id }) { reqItems.add(ReqItem(p, f.defaultQty)); n++ }
        }
        message = "Favourites loaded ($n). Enter the quantities - lines left at 0 are skipped."
    }

    private fun lines() = reqItems.filter { it.qty > 0 }.map { StockService.ReqLine(it.product, it.qty) }

    fun saveDraft() = work("Saving") {
        val ed = editing
        if (ed == null) {
            val id = io { createRequest(myOutlet, required, note, lines(), submit = false) }
            editing = io { request(id) }
        } else { io { updateDraftRequest(ed.id, required, note, lines(), submit = ed.isSent) }; editing = io { request(ed.id) } }
        message = "Saved ${editing?.name ?: ""}"
    }

    fun confirmAndSend() = work("Sending to store") {
        val ed = editing
        try {
            if (ed == null) {
                val id = io { createRequest(myOutlet, required, note, lines(), submit = true) }
                editing = io { request(id) }
            } else { io { updateDraftRequest(ed.id, required, note, lines(), submit = true) }; editing = io { request(ed.id) } }
            message = "Request ${editing?.name} sent to the store. You can still change it until the store marks it To Do."
            stack = stack.filter { it != Screen.Review }
        } catch (e: PendingRequestExists) { pendingConflict = e.pending }
    }

    fun addToPending(send: Boolean) = work("Adding to pending request") {
        val p = pendingConflict ?: return@work
        io { addLinesToPending(p, lines(), send) }
        pendingConflict = null
        loadInto(io { request(p.id) }!!)
        message = "Your lines were added to ${p.name}."
    }

    fun cancelEditing() = work("Cancelling") {
        val ed = editing ?: return@work
        io { cancelRequest(ed.id) }; newRequest(); message = "Request ${ed.name} cancelled."; back()
    }

    fun startNew() = newRequest()

    // ------------------------------------------------------ favourites
    var favVersion by mutableStateOf(0)
        private set
    fun favourites(): List<Favourite> { favVersion; return store.loadFavourites(myOutlet) }
    fun isFav(p: Product) = favourites().any { it.productId == p.id }
    fun setFavourites(list: List<Favourite>) { store.saveFavourites(myOutlet, list); favVersion++ }
    fun toggleFav(p: Product, on: Boolean) {
        val l = favourites().toMutableList()
        if (on && l.none { it.productId == p.id }) l += Favourite(p.id, p.displayName, p.code, 0.0)
        if (!on) l.removeAll { it.productId == p.id }
        setFavourites(l)
    }

    // ------------------------------------------------------------ printing
    fun print(activity: Activity, rep: Report, target: PrintTarget) {
        viewModelScope.launch {
            busy = "Printing"
            try { Printer.print(activity, rep, target, cfg) } catch (e: Exception) { message = e.message } finally { busy = null }
        }
    }

    fun requestSlip(): Report {
        val ed = editing
        val status = when { ed == null -> "NOT YET SENT"; else -> ed.shopStatus() }
        return Reports.requestSlip(cfg.company, cfg.outletName(myOutlet), required,
            reqItems.filter { it.qty > 0 }.map { it.product to it.qty }, ed?.name, status, note)
    }
}

